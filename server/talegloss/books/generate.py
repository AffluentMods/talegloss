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

from talegloss.ai.models import ModelRole
from talegloss.books import generation_prompts as P
from talegloss.books.difficulty import estimate
from talegloss.books.generation_schemas import BookPlan, ChapterDraft, ContinuityReport, GlossBatch
from talegloss.books.level_gate import _measure, taught_words
from talegloss.books.model import (
    ChapterContent,
    ExpressionGloss,
    Paragraph,
    Sentence,
    WordGloss,
    sentence_id,
)
from talegloss.books.segment import split_sentences, word_count
from talegloss.db.models import AiUsage, Book, Chapter, Job, StoryBible, UserPreferences
from talegloss.jobs.queue import enqueue
from talegloss.languages import CEFR_LEVELS, get_language
from talegloss.validate_books import validate_sentence_glosses, validate_text

log = logging.getLogger(__name__)

GLOSS_BATCH = 30  # sentences per gloss request
GLOSS_PASSES = 3  # first pass plus two retries for sentences the model skipped


class GenerationStopped(RuntimeError):
    """Not worth retrying (budget used up, book deleted, refused)."""


async def check_budget(session: AsyncSession, user_id: uuid.UUID) -> None:
    from sqlalchemy import func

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


def _progress(book: Book, **values) -> None:
    gen = dict(book.meta.get("generation", {}))
    gen.update(values)
    book.meta = {**book.meta, "generation": gen}


def chapters_for(fmt: str, requested: int | None) -> int:
    defaults = {"short_story": 1, "collection": 6, "novella": 6, "novel": 10}
    limits = {"short_story": (1, 1), "collection": (5, 8), "novella": (5, 7), "novel": (8, 15)}
    lo, hi = limits[fmt]
    return max(lo, min(hi, requested or defaults[fmt]))


async def plan_book(ctx, session: AsyncSession, book: Book, job: Job) -> dict:
    bible = await session.get(StoryBible, book.id)
    req = bible.request
    lang = get_language(book.language)
    await check_budget(session, book.user_id)
    _progress(book, stage="planning")
    await session.commit()

    prior = None
    if req.get("sequel_of"):
        prev = await session.get(StoryBible, uuid.UUID(req["sequel_of"]))
        if prev is not None:
            prior = {
                "plan": prev.plan,
                "facts": prev.facts,
                "ending": prev.summaries[-1:] if prev.summaries else [],
            }

    n = chapters_for(req["format"], req.get("chapters"))
    plan = await ctx.claude.structured(
        role=ModelRole.WRITER,
        purpose="book.plan",
        before_retry=lambda: check_budget(session, book.user_id),
        system=P.writer_system(lang, req["level"]),
        messages=[
            {
                "role": "user",
                "content": P.plan_prompt(
                    req.get("prompt", ""), req["format"], req["genre"], n, req["level"], prior
                ),
            }
        ],
        output_model=BookPlan,
        user_id=book.user_id,
        max_tokens=12000,
        effort="high",
    )
    plan.chapters = sorted(plan.chapters, key=lambda c: c.index)[:n]
    for i, c in enumerate(plan.chapters):
        c.index = i
    bible.plan = plan.model_dump()
    book.title = plan.title[:300]
    book.description = f"{plan.description}\n\n({plan.title_english})"
    book.meta = {**book.meta, "genre": plan.genre, "title_english": plan.title_english}
    _progress(
        book,
        stage="writing",
        chapters_total=len(plan.chapters),
        chapters_written=0,
        chapters_glossed=0,
    )
    await enqueue(
        session,
        "book.chapter",
        {"book_id": str(book.id), "index": 0},
        user_id=book.user_id,
        max_attempts=3,
    )
    return {"chapters": len(plan.chapters), "title": plan.title}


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


async def write_chapter(ctx, session: AsyncSession, book: Book, job: Job) -> dict:
    index = int(job.payload["index"])
    bible = await session.get(StoryBible, book.id)
    req = bible.request
    level = req["level"]
    lang = get_language(book.language)
    plan = BookPlan.model_validate(bible.plan)
    if index >= len(plan.chapters):
        return {"skipped": True}
    words = int(P.WORDS_PER_CHAPTER[level] * (1.5 if req["format"] == "short_story" else 1))

    previous_tail = ""
    if index > 0:
        prev = await session.scalar(
            select(Chapter).where(Chapter.book_id == book.id, Chapter.index == index - 1)
        )
        if prev is not None:
            tail = [
                s["text"]
                for p in prev.content.get("paragraphs", [])
                for s in p.get("sentences", [])
            ][-6:]
            previous_tail = " ".join(tail)

    _progress(book, stage="writing", current_chapter=index)
    await session.commit()

    feedback: list[str] | None = None
    draft: ChapterDraft | None = None
    review: dict = {}
    for attempt in range(2):
        await check_budget(session, book.user_id)
        shared, this_chapter = P.chapter_prompt_parts(
            plan, index, bible.facts, bible.summaries, previous_tail, words, feedback
        )
        draft = await ctx.claude.structured(
            role=ModelRole.WRITER,
            purpose="book.chapter",
            before_retry=lambda: check_budget(session, book.user_id),
            system=P.writer_system(lang, level),
            messages=[
                {
                    "role": "user",
                    "content": [
                        # The bible and outline are the same for every chapter and rewrite.
                        {"type": "text", "text": shared, "cache_control": {"type": "ephemeral"}},
                        {"type": "text", "text": this_chapter},
                    ],
                }
            ],
            output_model=ChapterDraft,
            user_id=book.user_id,
            # An A1 chapter took about 10k output tokens with thinking, and higher levels ask for
            # up to five times the text, so leave room. A cap this size needs streaming.
            max_tokens=64000,
            effort="medium",
            stream=True,
        )
        content = _segment(index, draft.paragraphs, book.language)
        sentences = [s.text for p in content.paragraphs for s in p.sentences]
        names = [c.name for c in plan.characters] + [loc.name for loc in plan.locations]
        measured, detail = estimate(sentences, book.language, names)
        gap = _level_gap(measured, level) if detail.get("reliable") else 0

        text = "\n\n".join(draft.paragraphs)
        await check_budget(session, book.user_id)
        report = await ctx.claude.structured(
            role=ModelRole.STANDARD,
            purpose="book.review",
            before_retry=lambda: check_budget(session, book.user_id),
            system=P.review_system(lang, level),
            messages=[{"role": "user", "content": P.review_prompt(plan, bible.facts, text)}],
            output_model=ContinuityReport,
            user_id=book.user_id,
            max_tokens=3000,
            effort="low",
        )
        problems = [f"{i.problem} (fix: {i.fix})" for i in report.issues]
        structural = []
        if not sentences:
            structural.append("Write a chapter with at least one complete sentence.")
        try:
            validate_text(draft.paragraphs)
        except ValueError:
            structural.append("Replace disallowed dashes or damaged Unicode and use NFC text.")
        problems.extend(structural)
        if book.language in {"es-MX", "de-DE"} and level in {"A1", "A2", "B1", "B2", "C1"}:
            taught = taught_words(sentences, names, book.language)
            problems.extend(
                _measure(
                    f"chapter {index + 1}", sentences, book.language, level, names, taught
                ).flags
            )
        if not report.level_appropriate or gap >= 2:
            problems += report.level_issues or []
            problems.append(
                f"The text measures as {measured} (average {detail.get('avg_sentence_words')} words per sentence); "
                f"target is {level}. Simplify sentences and vocabulary."
            )
        if not report.dialogue_natural:
            problems += report.dialogue_issues
        review = {
            "attempt": attempt + 1,
            "measured_level": measured,
            "measure": detail,
            "problems": problems,
        }
        if structural and attempt == 1:
            raise GenerationStopped(
                "The revised chapter failed text validation. Retry the chapter."
            )
        if not problems or attempt == 1:
            break
        feedback = problems

    assert draft is not None
    content = _segment(index, draft.paragraphs, book.language)
    wc = sum(word_count(s.text) for p in content.paragraphs for s in p.sentences)
    chapter = await session.scalar(
        select(Chapter).where(Chapter.book_id == book.id, Chapter.index == index)
    )
    if chapter is None:
        chapter = Chapter(book_id=book.id, index=index)
        session.add(chapter)
    chapter.title = draft.title[:300]
    chapter.summary = draft.summary
    chapter.word_count = wc
    chapter.content = content.model_dump()
    chapter.study = {
        "vocabulary": [v.model_dump() for v in draft.vocabulary],
        "grammar_notes": draft.grammar_notes,
        "questions": [q.model_dump() for q in draft.questions],
    }
    chapter.extra = {
        "illustrations": [i.model_dump() for i in draft.illustrations],
        "review": review,
    }

    # A retried chapter must not repeat its facts in the bible.
    bible.facts = [*bible.facts, *(f for f in draft.new_facts if f not in bible.facts)]
    bible.open_threads = draft.open_threads
    bible.summaries = [*bible.summaries[:index], draft.summary]

    written = index + 1
    book.chapter_count = written
    # Sum the saved chapters rather than adding, so rewriting a chapter can't count it twice.
    await session.flush()
    book.word_count = (
        await session.scalar(
            select(func.coalesce(func.sum(Chapter.word_count), 0)).where(Chapter.book_id == book.id)
        )
        or 0
    )
    if book.status != "ready":
        book.status = "ready"
        book.level = level
        book.level_detail = {**review.get("measure", {}), "target": level, "method": "generated"}
    _progress(
        book,
        stage="writing" if written < len(plan.chapters) else "finishing",
        chapters_written=written,
    )

    await enqueue(
        session,
        "book.gloss",
        {"book_id": str(book.id), "index": index},
        user_id=book.user_id,
        max_attempts=3,
    )
    if req.get("illustrate"):
        await enqueue(
            session,
            "book.illustrations",
            {"book_id": str(book.id), "index": index},
            user_id=book.user_id,
        )
    if req.get("narrate"):
        if "narration" not in book.meta:
            from talegloss.books.narrate import default_narrator

            narration = {
                "narrator": default_narrator(book.language),
                "mode": "dialogue",
                "status": "narrating",
            }
            book.meta = {**book.meta, "narration": narration}
        await enqueue(
            session,
            "narration.plan",
            {"book_id": str(book.id), "index": index},
            user_id=book.user_id,
        )
    if written < len(plan.chapters):
        await enqueue(
            session,
            "book.chapter",
            {"book_id": str(book.id), "index": written},
            user_id=book.user_id,
            max_attempts=3,
        )
    return {"index": index, "words": wc, "review": review}


async def gloss_chapter(ctx, session: AsyncSession, book: Book, job: Job) -> dict:
    index = int(job.payload["index"])
    lang = get_language(book.language)
    chapter = await session.scalar(
        select(Chapter).where(Chapter.book_id == book.id, Chapter.index == index)
    )
    if chapter is None:
        return {"skipped": True}
    content = ChapterContent.model_validate(chapter.content)

    def untranslated() -> list:
        return [s for p in content.paragraphs for s in p.sentences if not s.translation.strip()]

    # The model sometimes skips a sentence in a batch. Ask again for just the skipped ones, in
    # smaller batches, a limited number of times; then finish the chapter anyway so the book
    # can't hang in "finishing". The reader shows those sentences without a translation.
    batch_size = GLOSS_BATCH
    for _pass in range(GLOSS_PASSES):
        sentences = untranslated()
        if not sentences:
            break
        for start in range(0, len(sentences), batch_size):
            await check_budget(session, book.user_id)
            batch = sentences[start : start + batch_size]
            by_id = {s.id: s for s in batch}
            listing = "\n".join(f"{s.id}\t{s.text}" for s in batch)
            result = await ctx.claude.structured(
                role=ModelRole.FAST,
                purpose="book.gloss",
                before_retry=lambda: check_budget(session, book.user_id),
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
            for g in result.sentences:
                s = by_id.get(g.id)
                if s is None or s.translation.strip():
                    continue
                candidate = s.model_copy(
                    update={
                        "translation": g.translation.strip(),
                        "words": [WordGloss(**w.model_dump()) for w in g.words],
                        "expressions": [ExpressionGloss(**e.model_dump()) for e in g.expressions],
                    }
                )
                try:
                    validate_sentence_glosses(candidate)
                except ValueError:
                    continue
                s.translation = candidate.translation
                s.words = candidate.words
                s.expressions = candidate.expressions
            # Save each batch, so a retry only redoes what is missing.
            chapter.content = content.model_dump()
            await session.commit()
        batch_size = max(5, batch_size // 3)

    missing = [s.id for s in untranslated()]
    gen = book.meta.get("generation", {})
    # Sets of chapter indexes, so a job that runs twice can't count its chapter twice.
    done = sorted({*gen.get("glossed_indexes", []), index})
    incomplete = {*gen.get("gloss_incomplete", [])} - {index}
    if missing:
        incomplete.add(index)
        log.warning(
            "chapter %s of book %s left with %s untranslated sentences",
            index,
            book.id,
            len(missing),
        )
    _progress(
        book,
        glossed_indexes=done,
        chapters_glossed=len(done),
        gloss_incomplete=sorted(incomplete),
    )
    book.has_translations = (
        True  # the reader's English toggle appears from the first glossed chapter
    )
    total = int(gen.get("chapters_total", 0))
    written = int(gen.get("chapters_written", 0))
    if len(done) >= total and written >= total:
        _progress(book, stage="done")
    return {"index": index, "missing": len(missing)}
