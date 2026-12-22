"""AI-written books: plan, write chapter by chapter, review, gloss.

Each step is its own job so a book is readable as soon as its first chapter exists, a failed step
retries alone, and optional assets (illustrations, narration) never block reading.
"""

import logging
import uuid
from datetime import UTC, datetime
from decimal import Decimal

from sqlalchemy import func, select
from sqlalchemy.ext.asyncio import AsyncSession

from talegloss.ai.claude import ClaudeError
from talegloss.ai.models import ModelRole
from talegloss.books import clean
from talegloss.books import generation_prompts as P
from talegloss.books.difficulty import estimate
from talegloss.books.generation_schemas import (
    BookPlan,
    ChapterDraft,
    ContinuityReport,
    GlossBatch,
    SentenceGloss,
)
from talegloss.books.illustrate import chapters_without_images
from talegloss.books.level_gate import _measure, taught_words
from talegloss.books.model import (
    ChapterContent,
    ExpressionGloss,
    Paragraph,
    Sentence,
    WordGloss,
    sentence_id,
)
from talegloss.books.narrate import NARRATORS, default_narrator, narrate_missing
from talegloss.books.segment import split_sentences, word_count
from talegloss.books.state import (
    DRAWING,
    WRITING,
    enqueue_once,
    live_jobs,
    lock_book,
    missing_steps,
    narration_out,
    set_generation,
    set_narration,
    settle_generation,
)
from talegloss.db.models import AiUsage, Book, Chapter, Job, StoryBible, UserPreferences
from talegloss.jobs.queue import JobCancelled, JobPaused
from talegloss.languages import CEFR_LEVELS, get_language
from talegloss.validate_books import validate_text

log = logging.getLogger(__name__)

GLOSS_BATCH = 30  # sentences per gloss request
GLOSS_PASSES = 3  # first pass plus two retries for sentences the model skipped


class GenerationStopped(RuntimeError):
    """Not worth retrying (budget used up, book deleted, refused)."""


async def check_budget(session: AsyncSession, user_id: uuid.UUID) -> None:
    start = datetime.now(UTC).replace(day=1, hour=0, minute=0, second=0, microsecond=0)
    spent = await session.scalar(
        select(func.coalesce(func.sum(AiUsage.cost_usd), 0)).where(
            AiUsage.user_id == user_id, AiUsage.created_at >= start
        )
    )
    prefs = await session.get(UserPreferences, user_id)
    budget = prefs.monthly_budget_usd if prefs else Decimal("100")
    if Decimal(str(spent or 0)) >= budget:
        raise GenerationStopped(
            f"Paused: this month's AI budget (${budget}) is used up. Raise it in Profile and retry."
        )


async def may_continue(ctx, session: AsyncSession, book: Book, job: Job) -> None:
    """Called before every paid request: stops when the reader cancelled, deleted the book or ran
    out of budget, and when the server is restarting. Commits, so nothing stays locked while the
    model writes."""
    await session.commit()
    if ctx.stopping is not None and ctx.stopping.is_set():
        raise JobPaused
    if await session.scalar(select(Job.cancel_requested).where(Job.id == job.id)):
        raise JobCancelled
    if await session.scalar(select(Book.id).where(Book.id == book.id)) is None:
        raise GenerationStopped("The book was deleted.")
    await check_budget(session, book.user_id)
    await session.commit()


async def _locked(session: AsyncSession, book: Book) -> Book:
    fresh = await lock_book(session, book.id)
    if fresh is None:
        raise GenerationStopped("The book was deleted.")
    return fresh


async def _stage(session: AsyncSession, book: Book, **values) -> None:
    """Shows what is being worked on, unless the reader just stopped it. Commits."""
    book = await _locked(session, book)
    if (book.meta.get("generation") or {}).get("stage") != "cancelled":
        set_generation(book, **values)
    await session.commit()


async def _cancelled(session: AsyncSession, job: Job) -> bool:
    """Read while the book is locked: cancelling takes that lock first, so this can't be stale."""
    return bool(await session.scalar(select(Job.cancel_requested).where(Job.id == job.id)))


async def _chapter(session: AsyncSession, book: Book, index: int) -> Chapter | None:
    return await session.scalar(
        select(Chapter)
        .where(Chapter.book_id == book.id, Chapter.index == index)
        .execution_options(populate_existing=True)
    )


# ---------- sequels ----------

SEQUEL_TEXT = 18_000  # characters of a library book given to the planner


def sequel_problem(book: Book) -> str:
    """Why this book can't have a sequel, in words for the reader. Empty when it can."""
    if book.kind != "original":
        return "Only books written in TaleGloss can have a sequel."
    stage = (book.meta.get("generation") or {}).get("stage", "done")
    if book.status != "ready" or not book.chapter_count or stage != "done":
        return "Finish writing this book first, then ask for a sequel."
    return ""


async def sequel_prior(session: AsyncSession, book: Book) -> dict:
    """What the planner needs to know about the book before. Kept with the new book, so deleting
    the old one doesn't matter."""
    bible = await session.get(StoryBible, book.id)
    if bible is not None and bible.plan:
        return {
            "plan": bible.plan,
            "facts": bible.facts[-80:],
            "summaries": bible.summaries,
        }
    # Books from the bundled library have no story bible, but they are short: use the story.
    contents = await session.scalars(
        select(Chapter.content).where(Chapter.book_id == book.id).order_by(Chapter.index)
    )
    story = "\n\n".join(
        " ".join(s.text for s in p.sentences)
        for c in contents
        for p in ChapterContent.model_validate(c).paragraphs
        if p.sentences
    )
    if len(story) > SEQUEL_TEXT:
        story = f"{story[: SEQUEL_TEXT // 3]}\n[...]\n{story[-SEQUEL_TEXT * 2 // 3 :]}"
    return {
        "title": book.title,
        "description": book.description,
        "characters": [c.get("name") for c in book.meta.get("cast", [])],
        "story": story,
    }


def chapters_for(fmt: str, requested: int | None) -> int:
    defaults = {"short_story": 1, "collection": 6, "novella": 6, "novel": 10}
    limits = {"short_story": (1, 1), "collection": (5, 8), "novella": (5, 7), "novel": (8, 15)}
    lo, hi = limits[fmt]
    return max(lo, min(hi, requested or defaults[fmt]))


async def plan_book(ctx, session: AsyncSession, book: Book, job: Job) -> dict:
    bible = await session.get(StoryBible, book.id)
    req = bible.request
    lang = get_language(book.language)
    if not bible.plan:
        await _stage(session, book, stage="planning")
        await may_continue(ctx, session, book, job)
        n = chapters_for(req["format"], req.get("chapters"))
        plan = await ctx.claude.structured(
            role=ModelRole.WRITER,
            purpose="book.plan",
            before_retry=lambda: may_continue(ctx, session, book, job),
            system=P.writer_system(lang, req["level"]),
            messages=[
                {
                    "role": "user",
                    "content": P.plan_prompt(
                        req.get("prompt", ""),
                        req["format"],
                        req["genre"],
                        n,
                        req["level"],
                        req.get("prior"),
                    ),
                }
            ],
            output_model=BookPlan,
            user_id=book.user_id,
            max_tokens=12000,
            effort="high",
        )
        plan = clean.model(plan)
        plan.chapters = sorted(plan.chapters, key=lambda c: c.index)[:n]
        if not plan.chapters:
            raise GenerationStopped("The plan for this book came back empty. Try again.")
        for i, c in enumerate(plan.chapters):
            c.index = i
        book = await _locked(session, book)
        bible.plan = plan.model_dump()
        book.title = plan.title[:300]
        book.description = f"{plan.description}\n\n({plan.title_english})"
        book.meta = {**book.meta, "genre": plan.genre, "title_english": plan.title_english}
    book = await _locked(session, book)
    total = len(bible.plan["chapters"])
    stopped = await _cancelled(session, job)
    set_generation(
        book,
        stage="cancelled" if stopped else "writing",
        chapters_total=total,
        chapters_written=book.chapter_count,
        chapters_glossed=0,
    )
    if not stopped:
        await enqueue_once(session, book, "book.chapter", book.chapter_count)
    return {"chapters": total, "title": book.title}


def _segment(index: int, paragraphs: list[str], language: str) -> ChapterContent:
    out: list[Paragraph] = []
    for text in paragraphs:
        sents = split_sentences(text, language)
        if not sents:
            continue
        pi = len(out)
        out.append(
            Paragraph(
                id=f"c{index}p{pi}",
                sentences=[
                    Sentence(id=sentence_id(index, pi, si), text=s) for si, s in enumerate(sents)
                ],
            )
        )
    return ChapterContent(paragraphs=out)


def _level_gap(measured: str, target: str) -> int:
    if not measured:
        return 0
    return CEFR_LEVELS.index(measured) - CEFR_LEVELS.index(target)


def _names(plan: BookPlan) -> list[str]:
    return [c.name for c in plan.characters] + [loc.name for loc in plan.locations]


async def _keep_draft(session: AsyncSession, book: Book, draft: dict | None) -> None:
    """Saves the work in progress on a chapter, or clears it. A draft is paid for as soon as it is
    written, so a restart, a failed review or a used-up budget must not lose it."""
    book = await _locked(session, book)
    meta = {k: v for k, v in book.meta.items() if k != "draft"}
    book.meta = {**meta, "draft": draft} if draft else meta


async def _review(ctx, session, book, job, plan, facts, level, draft, attempt) -> dict:
    """What is wrong with a draft: measured here, and read by a second model when it answers."""
    index = int(job.payload["index"])
    content = _segment(index, draft.paragraphs, book.language)
    sentences = [s.text for p in content.paragraphs for s in p.sentences]
    names = _names(plan)
    structural = []
    if not sentences:
        structural.append("Write a chapter with at least one complete sentence.")
    try:
        validate_text(draft.paragraphs)
    except ValueError:
        structural.append("Replace damaged characters.")
    measured, detail = estimate(sentences, book.language, names)
    gap = _level_gap(measured, level) if detail.get("reliable") else 0

    report = None
    try:
        await may_continue(ctx, session, book, job)
        report = await ctx.claude.structured(
            role=ModelRole.STANDARD,
            purpose="book.review",
            before_retry=lambda: may_continue(ctx, session, book, job),
            system=P.review_system(get_language(book.language), level),
            messages=[
                {
                    "role": "user",
                    "content": P.review_prompt(plan, facts, "\n\n".join(draft.paragraphs)),
                }
            ],
            output_model=ContinuityReport,
            user_id=book.user_id,
            max_tokens=3000,
            effort="low",
        )
    except ClaudeError:
        # The review improves a chapter; without one the chapter is still good to read.
        log.warning("no review for chapter %s of book %s", index, book.id, exc_info=True)

    problems = [f"{i.problem} (fix: {i.fix})" for i in report.issues] if report else []
    problems.extend(structural)
    if book.language in {"es-MX", "de-DE"} and level in {"A1", "A2", "B1", "B2", "C1"}:
        taught = taught_words(sentences, names, book.language)
        problems.extend(
            _measure(f"chapter {index + 1}", sentences, book.language, level, names, taught).flags
        )
    if gap >= 2 or (report and not report.level_appropriate):
        problems += (report.level_issues if report else None) or []
        problems.append(
            f"The text measures as {measured} (average {detail.get('avg_sentence_words')} words per sentence); "
            f"target is {level}. Simplify sentences and vocabulary."
        )
    if report and not report.dialogue_natural:
        problems += report.dialogue_issues
    return {
        "attempt": attempt + 1,
        "reviewed": report is not None,
        "measured_level": measured,
        "measure": detail,
        "problems": problems,
        "unusable": bool(structural),
    }


async def _draft_chapter(
    ctx, session: AsyncSession, book: Book, job: Job, bible: StoryBible, plan: BookPlan
) -> tuple[ChapterDraft, dict]:
    """Writes a chapter, has it reviewed, and rewrites it once if the review found problems.
    Picks up where an earlier run of this job stopped."""
    index = int(job.payload["index"])
    req = bible.request
    level = req["level"]
    words = int(P.WORDS_PER_CHAPTER[level] * (1.5 if req["format"] == "short_story" else 1))
    previous_tail = ""
    if index > 0 and (prev := await _chapter(session, book, index - 1)) is not None:
        tail = [
            s["text"] for p in prev.content.get("paragraphs", []) for s in p.get("sentences", [])
        ]
        previous_tail = " ".join(tail[-6:])

    saved = book.meta.get("draft") or {}
    if saved.get("index") != index:
        saved = {}
    # The first draft and its review, once there is one: the fallback if the rewrite fails.
    first: tuple[ChapterDraft, dict] | None = None
    if saved.get("review"):
        first = ChapterDraft.model_validate(saved["draft"]), saved["review"]

    for attempt in range(1 if first else 0, 2):
        if not first and saved.get("draft"):
            draft = ChapterDraft.model_validate(saved["draft"])
        else:
            try:
                await may_continue(ctx, session, book, job)
                shared, this_chapter = P.chapter_prompt_parts(
                    plan,
                    index,
                    bible.facts,
                    bible.summaries,
                    previous_tail,
                    words,
                    first[1]["problems"] if first else None,
                )
                draft = await ctx.claude.structured(
                    role=ModelRole.WRITER,
                    purpose="book.chapter",
                    before_retry=lambda: may_continue(ctx, session, book, job),
                    system=P.writer_system(get_language(book.language), level),
                    messages=[
                        {
                            "role": "user",
                            "content": [
                                # The bible and outline are the same for every chapter and rewrite.
                                {
                                    "type": "text",
                                    "text": shared,
                                    "cache_control": {"type": "ephemeral"},
                                },
                                {"type": "text", "text": this_chapter},
                            ],
                        }
                    ],
                    output_model=ChapterDraft,
                    user_id=book.user_id,
                    # An A1 chapter took about 10k output tokens with thinking, and higher levels
                    # ask for up to five times the text, so leave room. A cap this size needs
                    # streaming.
                    max_tokens=64000,
                    effort="medium",
                    stream=True,
                )
            except ClaudeError:
                if first and not first[1]["unusable"]:
                    log.warning("rewrite failed; keeping the first draft of book %s", book.id)
                    return first
                raise
            draft = clean.model(draft, paragraphs="paragraphs")
            if not first:
                await _keep_draft(
                    session, book, {"index": index, "draft": draft.model_dump(mode="json")}
                )
                await session.commit()
        review = await _review(ctx, session, book, job, plan, bible.facts, level, draft, attempt)
        if not review["problems"]:
            return draft, review
        if attempt == 0:
            first = draft, review
            await _keep_draft(
                session,
                book,
                {"index": index, "draft": draft.model_dump(mode="json"), "review": review},
            )
            await session.commit()
            continue
        if review["unusable"]:
            if first and not first[1]["unusable"]:
                return first
            await _keep_draft(session, book, None)
            await session.commit()
            raise GenerationStopped("This chapter came back unreadable twice. Try again.")
        return draft, review
    raise AssertionError("unreachable")


async def write_chapter(ctx, session: AsyncSession, book: Book, job: Job) -> dict:
    index = int(job.payload["index"])
    bible = await session.get(StoryBible, book.id)
    level = bible.request["level"]
    plan = BookPlan.model_validate(bible.plan)
    total = len(plan.chapters)
    if index >= total:
        return {"skipped": True}
    if await _chapter(session, book, index) is not None:
        # Written by an earlier run of this step; only what follows it is left to do.
        book = await _locked(session, book)
        await _after_chapter(session, book, job, bible, index, total)
        return {"index": index, "already_written": True}

    await _stage(session, book, stage="writing", current_chapter=index)
    draft, review = await _draft_chapter(ctx, session, book, job, bible, plan)
    review.pop("unusable", None)

    book = await _locked(session, book)
    content = _segment(index, draft.paragraphs, book.language)
    wc = sum(word_count(s.text) for p in content.paragraphs for s in p.sentences)
    session.add(
        Chapter(
            book_id=book.id,
            index=index,
            title=draft.title[:300],
            summary=draft.summary,
            word_count=wc,
            content=content.model_dump(),
            study={
                "vocabulary": [v.model_dump() for v in draft.vocabulary],
                "grammar_notes": draft.grammar_notes,
                "questions": [q.model_dump() for q in draft.questions],
            },
            extra={
                "illustrations": [i.model_dump() for i in draft.illustrations],
                "review": review,
            },
        )
    )
    # A retried chapter must not repeat its facts in the bible.
    bible.facts = [*bible.facts, *(f for f in draft.new_facts if f not in bible.facts)]
    bible.open_threads = draft.open_threads
    bible.summaries = [*bible.summaries[:index], draft.summary]
    await _keep_draft(session, book, None)

    await session.flush()
    book.chapter_count = index + 1
    # Sum the saved chapters rather than adding, so rewriting a chapter can't count it twice.
    book.word_count = (
        await session.scalar(
            select(func.coalesce(func.sum(Chapter.word_count), 0)).where(Chapter.book_id == book.id)
        )
        or 0
    )
    if book.status != "ready":
        book.status, book.status_message = "ready", ""
        book.level = level
        book.level_detail = {**review.get("measure", {}), "target": level, "method": "generated"}
    await _after_chapter(session, book, job, bible, index, total)
    return {"index": index, "words": wc, "review": review}


async def _after_chapter(
    session: AsyncSession, book: Book, job: Job, bible: StoryBible, index: int, total: int
) -> None:
    """Queues what comes after a saved chapter, unless the reader stopped the book meanwhile."""
    set_generation(book, chapters_written=book.chapter_count, chapters_total=total)
    if await _cancelled(session, job):
        set_generation(book, stage="cancelled")
        return
    req = bible.request
    set_generation(book, stage="writing" if index + 1 < total else "finishing")
    await enqueue_once(session, book, "book.gloss", index)
    if req.get("illustrate"):
        await enqueue_once(session, book, "book.illustrations", index)
    if req.get("narrate") and book.language in NARRATORS:
        if not book.meta.get("narration"):
            set_narration(
                book,
                narrator=default_narrator(book.language),
                mode="dialogue",
                status="queued",
                with_book=True,
            )
        if narration_out(book)["status"] != "cancelled":
            await enqueue_once(session, book, "narration.plan", index)
    if index + 1 < total:
        await enqueue_once(session, book, "book.chapter", index + 1)


def _usable_words(glosses: list, sentence: str) -> list:
    """Word meanings that point at something in the sentence; the reader looks them up by text."""
    out = []
    for g in glosses:
        g = clean.model(g)
        g.text = g.text.strip()
        if g.text and g.text in sentence and g.meaning.strip():
            out.append(g)
    return out


async def gloss_chapter(ctx, session: AsyncSession, book: Book, job: Job) -> dict:
    index = int(job.payload["index"])
    lang = get_language(book.language)

    async def untranslated() -> list[Sentence] | None:
        chapter = await _chapter(session, book, index)
        if chapter is None:
            return None
        content = ChapterContent.model_validate(chapter.content)
        return [s for p in content.paragraphs for s in p.sentences if not s.translation.strip()]

    async def save(glosses: dict[str, SentenceGloss]) -> None:
        """Adds translations to the chapter as it is now: a picture may have been put in it while
        the model was translating."""
        await _locked(session, book)
        chapter = await _chapter(session, book, index)
        content = ChapterContent.model_validate(chapter.content)
        for s in (s for p in content.paragraphs for s in p.sentences):
            g = glosses.get(s.id)
            translation = clean.plain(g.translation).strip() if g else ""
            if not translation or s.translation.strip():
                continue
            s.translation = translation
            s.words = [WordGloss(**w.model_dump()) for w in _usable_words(g.words, s.text)]
            s.expressions = [
                ExpressionGloss(**e.model_dump()) for e in _usable_words(g.expressions, s.text)
            ]
        chapter.content = content.model_dump()
        await session.commit()

    if await untranslated() is None:
        return {"skipped": True}

    # The model sometimes skips a sentence in a batch. Ask again for just the skipped ones, in
    # smaller batches, a limited number of times; then finish the chapter anyway so the book
    # can't hang in "finishing". The reader shows those sentences without a translation.
    batch_size = GLOSS_BATCH
    for _pass in range(GLOSS_PASSES):
        sentences = await untranslated()
        if not sentences:
            break
        for start in range(0, len(sentences), batch_size):
            await may_continue(ctx, session, book, job)
            batch = sentences[start : start + batch_size]
            listing = "\n".join(f"{s.id}\t{s.text}" for s in batch)
            result = await ctx.claude.structured(
                role=ModelRole.FAST,
                purpose="book.gloss",
                before_retry=lambda: may_continue(ctx, session, book, job),
                system=P.gloss_system(lang),
                messages=[{"role": "user", "content": f"Sentences (id<TAB>text):\n{listing}"}],
                output_model=GlossBatch,
                user_id=book.user_id,
                # 30 B2 Japanese sentences overflowed 16k: word-by-word glosses of dense text
                # are long. Streaming allows the larger cap.
                max_tokens=64000,
                effort="medium",
                stream=True,
            )
            asked = {s.id for s in batch}
            # Save each batch, so a retry only redoes what is missing.
            await save({g.id: g for g in result.sentences if g.id in asked})
        batch_size = max(5, batch_size // 3)

    book = await _locked(session, book)
    missing = len(await untranslated() or [])
    gen = book.meta.get("generation") or {}
    incomplete = {*gen.get("gloss_incomplete", [])} - {index}
    if missing:
        incomplete.add(index)
        log.warning(
            "chapter %s of book %s left with %s untranslated sentences", index, book.id, missing
        )
    set_generation(book, gloss_incomplete=sorted(incomplete))
    # The reader's English toggle appears from the first glossed chapter.
    book.has_translations = True
    waiting = [i for kind, i in await missing_steps(session, book) if kind == "book.gloss"]
    set_generation(book, chapters_glossed=max(0, book.chapter_count - len(waiting)))
    await settle_generation(session, book, exclude=job.id)
    return {"index": index, "missing": missing}


# ---------- carrying on ----------


async def resume_book(session: AsyncSession, book: Book) -> list[Job]:
    """Queues everything a stopped (locked) book still needs, and nothing it already has."""
    bible = await session.get(StoryBible, book.id)
    steps = await missing_steps(session, book)
    if bible is not None and bible.request.get("illustrate") and bible.plan:
        steps += [("book.illustrations", i) for i in await chapters_without_images(session, book)]
    jobs = [j for kind, index in steps if (j := await enqueue_once(session, book, kind, index))]
    live = await live_jobs(session, book.id, (*WRITING, *DRAWING))
    kinds = {kind for kind, _ in steps}
    stage = (
        "queued"
        if "book.plan" in kinds
        else "writing"
        if "book.chapter" in kinds
        else "finishing"
        if live and "book.gloss" in kinds
        else "done"
    )
    if stage == "queued":
        book.status, book.status_message = "processing", ""
    elif book.status == "failed" and "book.chapter" in kinds and not book.chapter_count:
        book.status, book.status_message = "processing", ""
    set_generation(book, stage=stage, error="", last_error="")
    if (book.meta.get("narration") or {}).get("with_book") and book.chapter_count:
        jobs += await narrate_missing(session, book)
    return jobs
