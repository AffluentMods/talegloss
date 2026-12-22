import uuid
from datetime import UTC, datetime
from pathlib import PurePosixPath

from fastapi import APIRouter, Depends, File, Form, HTTPException, Request, UploadFile, status
from fastapi.responses import FileResponse
from pydantic import BaseModel, Field
from sqlalchemy import func, select
from sqlalchemy.ext.asyncio import AsyncSession

from talegloss.ai.models import ModelRole
from talegloss.ai.prompts import quick_system
from talegloss.ai.schemas import QuickTranslation
from talegloss.api.deps import cache_key, claude, learner, require_budget
from talegloss.auth import current_user, get_session
from talegloss.books import catalog
from talegloss.books.key_words import key_words
from talegloss.books.model import ChapterContent
from talegloss.books.narrate import NARRATORS, NarrateRequest, book_cast, queue_book_narration
from talegloss.books.parsers import MAX_FILE_BYTES
from talegloss.books.segment import word_count
from talegloss.db.models import (
    AiResult,
    Book,
    Bookmark,
    CatalogEntry,
    Chapter,
    Job,
    ReadingProgress,
    StoryBible,
    User,
    UserPreferences,
)
from talegloss.jobs.queue import enqueue
from talegloss.languages import LANGUAGES, for_base

router = APIRouter(prefix="/api", tags=["books"])

ALLOWED_EXT = {".epub", ".pdf", ".txt"}


class ProgressOut(BaseModel):
    chapter_index: int
    sentence_id: str
    percent: float
    mode: str
    updated_at: datetime


class BookOut(BaseModel):
    id: uuid.UUID
    kind: str
    title: str
    author: str
    language: str
    description: str
    level: str
    status: str
    status_message: str
    has_cover: bool
    # Cover file under /api/books/{id}/files/. AI covers carry a seed in the name, so a new cover
    # gets a new URL and the app's image cache never shows the old one.
    cover_path: str | None = None
    word_count: int
    chapter_count: int
    has_translations: bool
    has_audio: bool
    has_illustrations: bool
    source_url: str
    license: str
    created_at: datetime
    progress: ProgressOut | None = None
    generation: dict = {}
    narration: dict = {}


class ChapterInfo(BaseModel):
    index: int
    title: str
    word_count: int


class BookmarkOut(BaseModel):
    id: uuid.UUID
    chapter_index: int
    sentence_id: str
    excerpt: str
    note: str
    created_at: datetime


class BookDetail(BookOut):
    chapters: list[ChapterInfo]
    bookmarks: list[BookmarkOut]
    level_detail: dict
    # Whether an audiobook can give each character their own voice.
    has_cast: bool = False


class ChapterOut(BaseModel):
    book_id: uuid.UUID
    index: int
    title: str
    content: ChapterContent
    has_next: bool
    study: dict = {}
    audio: dict = {}


class ExcerptOut(BaseModel):
    """The line to pick a book up from: where reading stopped, or the opening line."""

    chapter_index: int
    chapter_title: str
    text: str
    translation: str
    # Words from that line to the end of the chapter, to say how long is left.
    words_left: int
    started: bool


class ImportResponse(BaseModel):
    book: BookOut
    job_id: uuid.UUID


class JobOut(BaseModel):
    id: uuid.UUID
    kind: str
    status: str
    progress: float
    message: str
    error: str
    result: dict
    created_at: datetime
    finished_at: datetime | None


class ProgressIn(BaseModel):
    chapter_index: int = Field(ge=0)
    sentence_id: str = Field(default="", max_length=32)
    percent: float = Field(default=0, ge=0, le=1)
    mode: str = Field(default="read", pattern="^(read|listen|read_listen)$")


class BookmarkIn(BaseModel):
    chapter_index: int = Field(ge=0)
    sentence_id: str = Field(max_length=32)
    excerpt: str = Field(default="", max_length=500)
    note: str = Field(default="", max_length=2000)


class QuickRequest(BaseModel):
    text: str = Field(min_length=1, max_length=4000)
    context: str = Field(default="", max_length=4000)
    language: str | None = None


class CatalogItem(BaseModel):
    id: str
    title: str
    authors: str
    language: str
    subjects: str
    in_library: bool


class CatalogPage(BaseModel):
    items: list[CatalogItem]
    total: int
    catalog_size: int


EXCERPT_MIN_CHARS = 16


def _progress(p: ReadingProgress | None) -> ProgressOut | None:
    if p is None:
        return None
    return ProgressOut(
        chapter_index=p.chapter_index,
        sentence_id=p.sentence_id,
        percent=p.percent,
        mode=p.mode,
        updated_at=p.updated_at,
    )


def _cover_path(b: Book) -> str | None:
    prefix = f"books/{b.id}/"
    if not b.cover_key or not b.cover_key.startswith(prefix):
        return None
    return b.cover_key.removeprefix(prefix)


def _book_out(b: Book, p: ReadingProgress | None = None) -> BookOut:
    return BookOut(
        id=b.id,
        kind=b.kind,
        title=b.title,
        author=b.author,
        language=b.language,
        description=b.description,
        level=b.level,
        status=b.status,
        status_message=b.status_message,
        has_cover=bool(b.cover_key),
        cover_path=_cover_path(b),
        word_count=b.word_count,
        chapter_count=b.chapter_count,
        has_translations=b.has_translations,
        has_audio=b.has_audio,
        has_illustrations=b.has_illustrations,
        source_url=b.source_url,
        license=b.license,
        created_at=b.created_at,
        progress=_progress(p),
        generation=b.meta.get("generation", {}),
        narration={k: v for k, v in b.meta.get("narration", {}).items() if k != "voices"},
    )


async def _owned_book(session: AsyncSession, user: User, book_id: uuid.UUID) -> Book:
    book = await session.get(Book, book_id)
    if book is None or book.user_id != user.id:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Book not found")
    return book


# ---------- library ----------


@router.post("/books/import", response_model=ImportResponse, status_code=status.HTTP_202_ACCEPTED)
async def import_book(
    request: Request,
    file: UploadFile = File(...),
    language: str | None = Form(default=None),
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> ImportResponse:
    name = PurePosixPath(file.filename or "book.txt").name
    ext = PurePosixPath(name.lower()).suffix
    if ext not in ALLOWED_EXT:
        raise HTTPException(415, "Supported formats are EPUB, PDF and TXT.")
    data = await file.read(MAX_FILE_BYTES + 1)
    if len(data) > MAX_FILE_BYTES:
        raise HTTPException(413, "Files up to 80 MB are supported.")
    if not data:
        raise HTTPException(422, "The file is empty.")
    lang = (await learner(session, user, language)).language.code

    book = Book(
        user_id=user.id,
        kind="import",
        title=PurePosixPath(name).stem[:300],
        language=lang,
        status="processing",
    )
    session.add(book)
    await session.flush()
    book.original_key = f"books/{book.id}/original{ext}"
    request.app.state.storage.put(book.original_key, data)
    job = await enqueue(
        session,
        "import.book",
        {"book_id": str(book.id), "filename": name},
        user_id=user.id,
        max_attempts=2,
    )
    await session.commit()
    return ImportResponse(book=_book_out(book), job_id=job.id)


@router.get("/books", response_model=list[BookOut])
async def list_books(
    user: User = Depends(current_user), session: AsyncSession = Depends(get_session)
) -> list[BookOut]:
    books = list(await session.scalars(select(Book).where(Book.user_id == user.id)))
    progress = {
        p.book_id: p
        for p in await session.scalars(
            select(ReadingProgress).where(ReadingProgress.user_id == user.id)
        )
    }

    def recent(b: Book) -> datetime:
        """Most recently read first, then most recently added."""
        p = progress.get(b.id)
        t = p.updated_at if p else b.created_at
        return t if t.tzinfo else t.replace(tzinfo=UTC)

    return [_book_out(b, progress.get(b.id)) for b in sorted(books, key=recent, reverse=True)]


@router.get("/books/{book_id}", response_model=BookDetail)
async def get_book(
    book_id: uuid.UUID,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> BookDetail:
    book = await _owned_book(session, user, book_id)
    chapters = await session.execute(
        select(Chapter.index, Chapter.title, Chapter.word_count)
        .where(Chapter.book_id == book.id)
        .order_by(Chapter.index)
    )
    marks = await session.scalars(
        select(Bookmark)
        .where(Bookmark.book_id == book.id, Bookmark.user_id == user.id)
        .order_by(Bookmark.created_at)
    )
    p = await session.get(ReadingProgress, (user.id, book.id))
    return BookDetail(
        **_book_out(book, p).model_dump(),
        has_cast=bool(await book_cast(session, book)),
        chapters=[ChapterInfo(index=i, title=t, word_count=w) for i, t, w in chapters],
        bookmarks=[
            BookmarkOut(
                id=m.id,
                chapter_index=m.chapter_index,
                sentence_id=m.sentence_id,
                excerpt=m.excerpt,
                note=m.note,
                created_at=m.created_at,
            )
            for m in marks
        ],
        level_detail=book.level_detail,
    )


@router.delete("/books/{book_id}", status_code=status.HTTP_204_NO_CONTENT)
async def delete_book(
    book_id: uuid.UUID,
    request: Request,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> None:
    book = await _owned_book(session, user, book_id)
    await session.delete(book)
    await session.commit()
    request.app.state.storage.delete_prefix(f"books/{book_id}")


@router.get("/books/{book_id}/chapters/{index}", response_model=ChapterOut)
async def get_chapter(
    book_id: uuid.UUID,
    index: int,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> ChapterOut:
    book = await _owned_book(session, user, book_id)
    ch = await session.scalar(
        select(Chapter).where(Chapter.book_id == book.id, Chapter.index == index)
    )
    if ch is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Chapter not found")
    content = ChapterContent.model_validate(ch.content)
    return ChapterOut(
        book_id=book.id,
        index=ch.index,
        title=ch.title,
        content=content,
        has_next=index + 1 < book.chapter_count,
        study=ch.study or {"vocabulary": key_words(content, book.language, book.level)},
        audio=_audio_out(book.id, (ch.extra or {}).get("audio")),
    )


@router.get("/books/{book_id}/excerpt", response_model=ExcerptOut)
async def get_excerpt(
    book_id: uuid.UUID,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> ExcerptOut:
    book = await _owned_book(session, user, book_id)
    p = await session.get(ReadingProgress, (user.id, book.id))
    ch = await session.scalar(
        select(Chapter).where(
            Chapter.book_id == book.id, Chapter.index == (p.chapter_index if p else 0)
        )
    )
    sentences = (
        [
            s
            for para in ChapterContent.model_validate(ch.content).paragraphs
            if para.kind == "text"
            for s in para.sentences
            if s.text.strip()
        ]
        if ch
        else []
    )
    if ch is None or not sentences:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Nothing to read yet")
    at = next((i for i, s in enumerate(sentences) if p and s.id == p.sentence_id), 0)
    # A one-word line ("Sí.") says little on its own, so take the next fuller one close by.
    shown = next(
        (s for s in sentences[at : at + 4] if len(s.text) >= EXCERPT_MIN_CHARS), sentences[at]
    )
    return ExcerptOut(
        chapter_index=ch.index,
        chapter_title=ch.title,
        text=shown.text,
        translation=shown.translation,
        words_left=word_count(" ".join(s.text for s in sentences[at:])),
        started=p is not None,
    )


@router.get("/books/{book_id}/files/{path:path}")
async def book_file(
    book_id: uuid.UUID,
    path: str,
    request: Request,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> FileResponse:
    await _owned_book(session, user, book_id)
    if path.startswith("original"):
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Not found")
    storage = request.app.state.storage
    try:
        fs_path = storage.path(f"books/{book_id}/{path}")
    except ValueError as e:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Not found") from e
    if not fs_path.is_file():
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Not found")
    # Generated files never change in place (new versions get new names), so cache hard.
    return FileResponse(fs_path, headers={"Cache-Control": "private, max-age=31536000, immutable"})


@router.put("/books/{book_id}/progress", response_model=ProgressOut)
async def save_progress(
    book_id: uuid.UUID,
    body: ProgressIn,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> ProgressOut:
    await _owned_book(session, user, book_id)
    p = await session.get(ReadingProgress, (user.id, book_id))
    if p is None:
        p = ReadingProgress(user_id=user.id, book_id=book_id)
        session.add(p)
    p.chapter_index, p.sentence_id, p.percent, p.mode = (
        body.chapter_index,
        body.sentence_id,
        body.percent,
        body.mode,
    )
    p.updated_at = datetime.now(UTC)
    await session.commit()
    return _progress(p)


@router.post(
    "/books/{book_id}/bookmarks", response_model=BookmarkOut, status_code=status.HTTP_201_CREATED
)
async def add_bookmark(
    book_id: uuid.UUID,
    body: BookmarkIn,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> BookmarkOut:
    await _owned_book(session, user, book_id)
    m = Bookmark(user_id=user.id, book_id=book_id, **body.model_dump())
    session.add(m)
    await session.commit()
    return BookmarkOut(
        id=m.id,
        chapter_index=m.chapter_index,
        sentence_id=m.sentence_id,
        excerpt=m.excerpt,
        note=m.note,
        created_at=m.created_at,
    )


@router.delete("/books/{book_id}/bookmarks/{mark_id}", status_code=status.HTTP_204_NO_CONTENT)
async def delete_bookmark(
    book_id: uuid.UUID,
    mark_id: uuid.UUID,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> None:
    m = await session.get(Bookmark, mark_id)
    if m is None or m.user_id != user.id or m.book_id != book_id:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Not found")
    await session.delete(m)
    await session.commit()


# ---------- AI-written books ----------


class GenerateRequest(BaseModel):
    language: str | None = None
    level: str | None = Field(default=None, pattern="^(A1|A2|B1|B2|C1)$")
    genre: str = Field(default="adventure", max_length=60)
    format: str = Field(default="short_story", pattern="^(short_story|collection|novella|novel)$")
    chapters: int | None = Field(default=None, ge=1, le=15)
    prompt: str = Field(default="", max_length=2000)
    illustrate: bool = True
    narrate: bool = False
    sequel_of: uuid.UUID | None = None


@router.post("/books/generate", response_model=ImportResponse, status_code=status.HTTP_202_ACCEPTED)
async def generate_book(
    body: GenerateRequest,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> ImportResponse:
    ctx = await learner(session, user, body.language)
    await require_budget(session, user)
    if body.sequel_of is not None:
        prior = await _owned_book(session, user, body.sequel_of)
        if prior.kind != "original":
            raise HTTPException(422, "Only AI-written books can have sequels.")
    level = body.level or ctx.level
    book = Book(
        user_id=user.id,
        kind="original",
        title="Writing your book…",
        language=ctx.language.code,
        status="processing",
        level=level,
        license="Generated for you by TaleGloss",
        meta={"generation": {"stage": "queued"}, "request": body.model_dump(mode="json")},
    )
    session.add(book)
    await session.flush()
    session.add(
        StoryBible(
            book_id=book.id,
            request={**body.model_dump(mode="json"), "level": level, "language": ctx.language.code},
        )
    )
    job = await enqueue(
        session, "book.plan", {"book_id": str(book.id)}, user_id=user.id, max_attempts=3
    )
    await session.commit()
    return ImportResponse(book=_book_out(book), job_id=job.id)


@router.post("/books/{book_id}/resume", status_code=status.HTTP_202_ACCEPTED)
async def resume_generation(
    book_id: uuid.UUID,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> dict:
    """Restarts a generation that stopped (for example when the budget ran out)."""
    book = await _owned_book(session, user, book_id)
    gen = book.meta.get("generation", {})
    if book.kind != "original" or gen.get("stage") != "stopped":
        raise HTTPException(409, "Nothing to resume.")
    await require_budget(session, user)
    step = gen.get("failed_step", "book.chapter")
    payload = gen.get("failed_payload") or {
        "book_id": str(book.id),
        "index": int(gen.get("chapters_written", 0)),
    }
    if step == "book.plan":
        book.status = "processing"
    job = await enqueue(session, step, payload, user_id=user.id, max_attempts=3)
    book.meta = {**book.meta, "generation": {**gen, "stage": "writing", "error": ""}}
    await session.commit()
    return {"job_id": str(job.id)}


# ---------- narration ----------


def _audio_out(book_id: uuid.UUID, audio: dict | None) -> dict:
    if not audio or not audio.get("key"):
        return {}
    path = audio["key"].split(f"books/{book_id}/", 1)[-1]
    return {
        "url": f"/api/books/{book_id}/files/{path}",
        "duration": audio.get("duration", 0),
        "segments": audio.get("segments", []),
        "narrator": audio.get("narrator"),
        "mode": audio.get("mode"),
    }


class NarratorOut(BaseModel):
    id: str
    label: str
    language: str


@router.get("/narrators", response_model=list[NarratorOut])
async def narrators(user: User = Depends(current_user)) -> list[NarratorOut]:
    return [
        NarratorOut(id=k, label=v["label"], language=lang)
        for lang, vs in NARRATORS.items()
        for k, v in vs.items()
    ]


@router.post("/books/{book_id}/narrate", status_code=status.HTTP_202_ACCEPTED)
async def narrate_book(
    book_id: uuid.UUID,
    body: NarrateRequest,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> dict:
    """Queues narration for every chapter. Audio is made once on the PC's GPU and kept."""
    book = await _owned_book(session, user, book_id)
    if book.status != "ready":
        raise HTTPException(409, "The book isn't ready yet.")
    if body.mode == "dialogue":
        await require_budget(session, user)  # speaker labelling uses Claude
    try:
        n = await queue_book_narration(session, book, body)
    except ValueError as e:
        raise HTTPException(422, str(e)) from e
    await session.commit()
    return {"chapters": n}


# ---------- reader translation ----------


@router.post("/translate/quick", response_model=QuickTranslation)
async def quick_translate(
    body: QuickRequest,
    request: Request,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> QuickTranslation:
    """Cheap sentence or paragraph translation for the reader. Cached per user."""
    ctx = await learner(session, user, body.language)
    key = cache_key("quick", ctx.language.code, body.text, body.context)
    row = await session.scalar(
        select(AiResult).where(AiResult.user_id == user.id, AiResult.cache_key == key)
    )
    if row is not None:
        return QuickTranslation.model_validate(row.result)
    await require_budget(session, user)
    prompt = f"Learner level: {ctx.level}\n"
    if body.context.strip():
        prompt += f"Surrounding passage: {body.context.strip()}\n"
    prompt += f"Translate:\n{body.text.strip()}"
    result = await claude(request).structured(
        role=ModelRole.FAST,
        purpose="reader.translate",
        system=quick_system(ctx.language),
        messages=[{"role": "user", "content": prompt}],
        output_model=QuickTranslation,
        user_id=user.id,
        max_tokens=2000,
    )
    session.add(
        AiResult(
            user_id=user.id,
            kind="quick",
            language=ctx.language.code,
            input_text=body.text[:4000],
            cache_key=key,
            result=result.model_dump(),
            in_history=False,
        )
    )
    await session.commit()
    return result


# ---------- jobs ----------


@router.get("/jobs/{job_id}", response_model=JobOut)
async def get_job(
    job_id: uuid.UUID,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> JobOut:
    job = await session.get(Job, job_id)
    if job is None or job.user_id != user.id:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Job not found")
    return JobOut(
        id=job.id,
        kind=job.kind,
        status=job.status,
        progress=job.progress,
        message=job.message,
        error=job.error,
        result=job.result,
        created_at=job.created_at,
        finished_at=job.finished_at,
    )


@router.post("/jobs/{job_id}/cancel", status_code=status.HTTP_202_ACCEPTED)
async def cancel_job(
    job_id: uuid.UUID,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> dict:
    job = await session.get(Job, job_id)
    if job is None or job.user_id != user.id:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Job not found")
    job.cancel_requested = True
    if job.status == "queued":
        job.status = "cancelled"
        job.finished_at = datetime.now(UTC)
    await session.commit()
    return {"status": job.status}


# ---------- discover (public-domain catalog) ----------


@router.get("/discover", response_model=CatalogPage)
async def discover(
    language: str | None = None,
    q: str = "",
    offset: int = 0,
    user: User = Depends(current_user),
    session: AsyncSession = Depends(get_session),
) -> CatalogPage:
    if language and language not in LANGUAGES:
        raise HTTPException(status.HTTP_404_NOT_FOUND, f"Unsupported language {language}")
    entries, total = await catalog.search(
        session, language, q[:200], limit=50, offset=max(0, offset)
    )
    size = await session.scalar(select(func.count()).select_from(CatalogEntry)) or 0
    have = set(
        await session.scalars(
            select(Book.source_url).where(Book.user_id == user.id, Book.kind == "catalog")
        )
    )
    prefs = await session.get(UserPreferences, user.id)
    prefer = language or (prefs.current_language if prefs else None)

    def variant(code: str) -> str:
        lang = for_base(code.split("-")[0], prefer)
        return lang.code if lang else code

    return CatalogPage(
        items=[
            CatalogItem(
                id=e.id,
                title=e.title,
                authors=e.authors,
                language=variant(e.language),
                subjects=e.subjects[:300],
                in_library=catalog.BOOK_PAGE.format(id=e.source_id) in have,
            )
            for e in entries
        ],
        total=total,
        catalog_size=size,
    )


@router.post("/discover/refresh", status_code=status.HTTP_202_ACCEPTED)
async def refresh_catalog(
    user: User = Depends(current_user), session: AsyncSession = Depends(get_session)
) -> dict:
    job = await enqueue(session, "catalog.refresh", {}, user_id=user.id, max_attempts=3)
    await session.commit()
    return {"job_id": str(job.id)}


@router.post(
    "/discover/{entry_id}/add", response_model=ImportResponse, status_code=status.HTTP_202_ACCEPTED
)
async def add_from_catalog(
    entry_id: str, user: User = Depends(current_user), session: AsyncSession = Depends(get_session)
) -> ImportResponse:
    entry = await session.get(CatalogEntry, entry_id)
    if entry is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Not in the catalog")
    prefs = await session.get(UserPreferences, user.id)
    variant = for_base(entry.language.split("-")[0], prefs.current_language if prefs else None)
    book = Book(
        user_id=user.id,
        kind="catalog",
        title=entry.title[:300],
        author=entry.authors[:300],
        language=variant.code if variant else entry.language,
        status="processing",
        source_url=catalog.BOOK_PAGE.format(id=entry.source_id),
        license=catalog.LICENSE,
    )
    session.add(book)
    await session.flush()
    job = await enqueue(
        session,
        "catalog.add",
        {"book_id": str(book.id), "source_id": entry.source_id},
        user_id=user.id,
        max_attempts=5,
    )
    await session.commit()
    return ImportResponse(book=_book_out(book), job_id=job.id)
