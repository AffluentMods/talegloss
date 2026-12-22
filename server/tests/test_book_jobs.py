"""Background work on books: what happens when a step fails, is stopped, runs twice or meets
another one half way."""

import asyncio
import base64
import io
import json
import uuid
import zipfile
from datetime import UTC, datetime, timedelta

import anthropic
import httpx
import pytest
from sqlalchemy import select, update

from talegloss.books.generation_schemas import (
    BookPlan,
    ChapterDraft,
    ContinuityReport,
    GlossBatch,
)
from talegloss.db.models import Book, Chapter, Job
from talegloss.jobs import queue
from talegloss.jobs.handlers import HANDLERS
from talegloss.jobs.runner import run_one
from tests import test_generate
from tests.conftest import POSTGRES_URL, ParsedStream
from tests.test_books import CSV, make_epub
from tests.test_generate import draft, run_all, story, text_of  # noqa: F401  (fixture)
from tests.test_illustrate import png, worker_headers


def db(ctx, fn):
    async def go():
        async with ctx.sessionmaker() as s:
            r = await fn(s)
            await s.commit()
            return r

    return asyncio.run(go())


def jobs(ctx, *kinds):
    async def f(s):
        q = select(Job).order_by(Job.created_at)
        return [j for j in await s.scalars(q) if not kinds or j.kind in kinds]

    return db(ctx, f)


def due(ctx):
    """Skips the wait before a retry."""

    async def f(s):
        now = datetime.now(UTC)
        await s.execute(update(Job).where(Job.status == "queued").values(run_after=now))

    db(ctx, f)


def go_silent(ctx):
    """As if the worker running these jobs had been killed a while ago."""

    async def f(s):
        old = datetime.now(UTC) - timedelta(minutes=11)
        await s.execute(update(Job).where(Job.status == "running").values(heartbeat_at=old))

    db(ctx, f)


def write_book(story, **extra):
    body = {"format": "novella", "chapters": 2, "illustrate": False, **extra}
    r = story.client.post("/api/books/generate", json=body, headers=story.h)
    assert r.status_code == 202, r.text
    return r.json()["book"]["id"]


def book_of(story, book_id):
    return story.client.get(f"/api/books/{book_id}", headers=story.h).json()


def meta_of(story, book_id):
    async def f(s):
        return (await s.get(Book, uuid.UUID(book_id))).meta

    return db(story.ctx, f)


def calls(story, schema):
    return [k for k in story.fake.calls if k["output_format"] is schema]


def first_drafts(story):
    """How often a chapter was started over. (The short test chapter is always rewritten once,
    because it is shorter than its level asks for; that isn't counted.)"""
    prompts = [text_of(k["messages"][0]) for k in calls(story, ChapterDraft)]
    return sum("your previous draft" not in p for p in prompts)


def intercept(story, hook):
    """`hook(kwargs)` runs before the model answers; what it raises, the model call raises."""
    answer = story.fake.messages.parse

    async def parse(**kw):
        await hook(kw)
        return await answer(**kw)

    story.fake.messages.parse = parse
    story.fake.messages.stream = lambda **kw: ParsedStream(parse, kw)


def refused_by_api():
    request = httpx.Request("POST", "http://model")
    return anthropic.BadRequestError("no", response=httpx.Response(400, request=request), body=None)


def api_of(story):
    """The server, called while a job is running (from inside its event loop)."""
    transport = httpx.ASGITransport(app=story.client.app)
    return httpx.AsyncClient(transport=transport, base_url="http://t")


def claim(story, *kinds):
    r = story.client.post(
        "/api/worker/claim", json={"kinds": list(kinds)}, headers=worker_headers(story.client)
    )
    return None if r.status_code == 204 else r.json()


def send_audio(story, job, voices=(), meta=None):
    spoken = enumerate(job["payload"]["segments"])
    segments = [{"id": s["id"], "start": i, "end": i + 0.9} for i, s in spoken]
    info = {"format": "m4a", "duration": 9.0, "segments": segments, **(meta or {})}
    files = [("file", ("c.m4a", b"sound", "application/octet-stream"))]
    files += [("voice", (f"{k}.wav", clip, "audio/wav")) for k, clip in voices]
    return story.client.post(
        f"/api/worker/jobs/{job['id']}/result",
        files=files,
        data={"meta": json.dumps(info)},
        headers=worker_headers(story.client),
    )


# ---------- the queue ----------


def test_a_job_that_kills_its_worker_is_not_tried_for_ever(story):
    book_id = write_book(story)

    async def take(s):
        return await queue.claim(s, "server")

    for _ in range(3):
        assert db(story.ctx, take) is not None
        go_silent(story.ctx)
    assert asyncio.run(run_one(story.ctx)) is None
    [plan] = jobs(story.ctx)
    assert (plan.status, plan.attempts) == ("failed", 3)
    book = book_of(story, book_id)
    assert book["status"] == "failed" and book["generation"]["stage"] == "stopped"


def test_a_result_the_database_refuses_is_a_recorded_failure(story, monkeypatch):
    """The refusal comes at the final commit, after the handler returned."""

    async def orphan(ctx, job, session):
        session.add(Chapter(book_id=uuid.uuid4(), index=0))
        return {}

    monkeypatch.setitem(HANDLERS, "catalog.refresh", orphan)
    first = story.client.post("/api/discover/refresh", headers=story.h).json()["job_id"]
    for _ in range(5):
        due(story.ctx)
        asyncio.run(run_one(story.ctx))
    [job] = jobs(story.ctx)
    assert (job.status, job.attempts) == ("failed", 3)
    shown = story.client.get(f"/api/jobs/{first}", headers=story.h).json()["error"]
    assert shown and "Error" not in shown and "INSERT" not in shown


def test_what_someone_waits_for_goes_first(story):
    async def f(s):
        for kind in ("book.chapter", "narration.plan", "import.book"):
            await queue.enqueue(s, kind, {})
        for kind in ("tts.chapter", "speech.assess"):
            await queue.enqueue(s, kind, {}, queue="gpu")
        server = [(await queue.claim(s, "server")).kind for _ in range(3)]
        return server, [(await queue.claim(s, "gpu")).kind for _ in range(2)]

    server, gpu = db(story.ctx, f)
    assert server == ["import.book", "narration.plan", "book.chapter"]
    assert gpu == ["speech.assess", "tts.chapter"]


def test_queue_position(story):
    a, b = write_book(story), write_book(story)
    ids = {j.payload["book_id"]: j.id for j in jobs(story.ctx)}

    def place(book_id):
        r = story.client.get(f"/api/jobs/{ids[book_id]}", headers=story.h)
        return r.json()["queue_position"]

    assert (place(a), place(b)) == (1, 2)
    asyncio.run(run_one(story.ctx))
    assert place(a) == 0


def test_a_long_job_keeps_reporting_in(story, monkeypatch):
    from talegloss.jobs import runner

    monkeypatch.setattr(runner, "HEARTBEAT_SECONDS", 0.05)
    beats = []

    async def slow(ctx, job, session):
        await session.commit()
        for _ in range(2):
            await asyncio.sleep(0.4)
            async with ctx.sessionmaker() as s:
                beats.append((await s.get(Job, job.id)).heartbeat_at)
        return {}

    monkeypatch.setitem(HANDLERS, "catalog.refresh", slow)
    story.client.post("/api/discover/refresh", headers=story.h)
    asyncio.run(run_one(story.ctx))
    assert beats[1] > beats[0]


def test_refreshing_the_catalog_twice_is_one_job(story):
    c, h = story.client, story.h
    a = c.post("/api/discover/refresh", headers=h).json()["job_id"]
    assert c.post("/api/discover/refresh", headers=h).json()["job_id"] == a
    assert len(jobs(story.ctx)) == 1


# ---------- writing ----------


def _draws_during(story, schema, drawn, after=0):
    """The PC delivers every waiting picture during the first model call of this kind."""
    w = worker_headers(story.client)

    async def draw(kw):
        if kw["output_format"] is not schema or len(calls(story, schema)) < after or drawn:
            return
        async with api_of(story) as api:
            while True:
                r = await api.post("/api/worker/claim", json={}, headers=w)
                if r.status_code == 204:
                    return
                drawn.append(r.json()["payload"]["purpose"])
                url = f"/api/worker/jobs/{r.json()['id']}/result"
                r = await api.post(url, files={"file": ("x.png", png(), "image/png")}, headers=w)
                assert r.status_code == 200, r.text

    intercept(story, draw)


def test_a_picture_finished_while_the_model_writes_is_kept(story):
    """The character reference arrives during the call for a later chapter. Writing back the book
    as it was before the call lost it, and every later picture was drawn without it."""
    drawn = []
    _draws_during(story, ChapterDraft, drawn, after=2)
    book_id = write_book(story, illustrate=True)
    asyncio.run(run_one(story.ctx))  # plan
    asyncio.run(run_one(story.ctx, kinds=["book.chapter"]))
    asyncio.run(run_one(story.ctx, kinds=["book.illustrations"]))
    story.fake.calls += calls(story, ChapterDraft)  # whether or not the first one was rewritten
    asyncio.run(run_one(story.ctx, kinds=["book.chapter"]))
    assert "reference" in drawn
    run_all(story.ctx)
    meta = meta_of(story, book_id)
    assert "Lupita" in meta["references"]
    assert meta["generation"]["stage"] == "done"


def test_a_picture_added_while_translating_is_kept(story):
    drawn = []
    _draws_during(story, GlossBatch, drawn)
    book_id = write_book(story, format="short_story", illustrate=True)
    asyncio.run(run_one(story.ctx))
    asyncio.run(run_one(story.ctx, kinds=["book.chapter"]))
    asyncio.run(run_one(story.ctx, kinds=["book.illustrations"]))
    run_all(story.ctx)
    assert "scene" in drawn
    chapter = story.client.get(f"/api/books/{book_id}/chapters/0", headers=story.h).json()
    paragraphs = chapter["content"]["paragraphs"]
    assert [p["kind"] for p in paragraphs] == ["text", "image", "text"]
    assert all(s["translation"] for p in paragraphs for s in p["sentences"])


def test_resume_finishes_translations_that_stopped_too(story):
    """Both the next chapter and the translation of the first one stop on the budget. Resuming
    only the last of them left the book in "finishing" for good."""
    c, h = story.client, story.h
    book_id = write_book(story)
    for _ in range(2):  # plan, chapter 1
        asyncio.run(run_one(story.ctx))
    c.put("/api/me/preferences", json={"monthly_budget_usd": "0"}, headers=h)
    run_all(story.ctx)
    gen = book_of(story, book_id)["generation"]
    assert gen["stage"] == "stopped" and "budget" in gen["error"]
    c.put("/api/me/preferences", json={"monthly_budget_usd": "100"}, headers=h)
    assert c.post(f"/api/books/{book_id}/resume", headers=h).json()["jobs"] == 2
    run_all(story.ctx)
    gen = book_of(story, book_id)["generation"]
    assert (gen["stage"], gen["chapters_written"], gen["chapters_glossed"]) == ("done", 2, 2)
    assert c.post(f"/api/books/{book_id}/resume", headers=h).status_code == 409


def test_a_book_nobody_is_writing_can_be_resumed(story):
    """Books left in "finishing" by the old server have no failed step on record."""
    book_id = write_book(story)
    for _ in range(2):
        asyncio.run(run_one(story.ctx))

    async def lose(s):
        await s.execute(update(Job).values(status="failed"))

    db(story.ctx, lose)
    assert book_of(story, book_id)["generation"]["stage"] == "stopped"
    assert story.client.post(f"/api/books/{book_id}/resume", headers=story.h).status_code == 202
    run_all(story.ctx)
    assert book_of(story, book_id)["generation"]["stage"] == "done"


def test_a_failed_review_does_not_throw_the_chapter_away(story):
    async def no_reviewer(kw):
        if kw["output_format"] is ContinuityReport:
            raise refused_by_api()

    intercept(story, no_reviewer)
    book_id = write_book(story, format="short_story")
    run_all(story.ctx)
    assert book_of(story, book_id)["generation"]["stage"] == "done"
    assert first_drafts(story) == 1


def test_a_restart_during_the_review_keeps_the_paid_draft(story):
    crashed = []

    async def crash(kw):
        if kw["output_format"] is ContinuityReport and not crashed:
            crashed.append(1)
            raise ConnectionResetError("the server went down")

    intercept(story, crash)
    book_id = write_book(story, format="short_story")
    run_all(story.ctx)
    due(story.ctx)
    run_all(story.ctx)
    assert crashed and book_of(story, book_id)["generation"]["stage"] == "done"
    assert first_drafts(story) == 1  # written, and paid for, once
    assert "draft" not in meta_of(story, book_id)


def test_a_failed_rewrite_keeps_the_first_draft(story):
    story.fake.reviews = [
        ContinuityReport(
            consistent=False,
            issues=[{"problem": "p", "fix": "f"}],
            level_appropriate=True,
            level_issues=[],
            dialogue_natural=True,
            dialogue_issues=[],
        )
    ]

    async def no_rewrite(kw):
        if kw["output_format"] is ChapterDraft and calls(story, ChapterDraft):
            raise refused_by_api()

    intercept(story, no_rewrite)
    book_id = write_book(story, format="short_story")
    run_all(story.ctx)
    assert book_of(story, book_id)["generation"]["stage"] == "done"


def test_shutting_down_puts_the_chapter_back(story):
    book_id = write_book(story)
    asyncio.run(run_one(story.ctx))

    async def stopping():
        story.ctx.stopping = asyncio.Event()
        story.ctx.stopping.set()
        return await run_one(story.ctx)

    job = asyncio.run(stopping())
    assert (job.kind, job.status, job.attempts) == ("book.chapter", "queued", 0)
    story.ctx.stopping = None
    run_all(story.ctx)
    assert book_of(story, book_id)["generation"]["stage"] == "done"


def test_dashes_are_repaired_instead_of_stopping_the_book(story, monkeypatch):
    def dashed(i):
        d = draft(i)
        d.paragraphs = ["Lupita sale \u2014por fin\u2014 de casa.", "\u2014Hola \u2014dice Lupita."]
        return d

    monkeypatch.setattr(test_generate, "draft", dashed)
    answer = story.fake.messages.parse

    async def parse(**kw):
        r = await answer(**kw)
        if kw["output_format"] is GlossBatch:
            for s in r.parsed_output.sentences:
                s.translation = "Look \u2014 a fox!"
        return r

    story.fake.messages.stream = lambda **kw: ParsedStream(parse, kw)
    book_id = write_book(story, format="short_story")
    run_all(story.ctx)
    assert book_of(story, book_id)["generation"]["stage"] == "done"
    assert len(calls(story, GlossBatch)) == 1
    chapter = story.client.get(f"/api/books/{book_id}/chapters/0", headers=story.h).json()
    sentences = [s for p in chapter["content"]["paragraphs"] for s in p["sentences"]]
    assert [s["text"] for s in sentences] == [
        "Lupita sale, por fin, de casa.",
        "“Hola”, dice Lupita.",
    ]
    assert {s["translation"] for s in sentences} == {"Look, a fox!"}


@pytest.mark.parametrize(
    ("given", "wanted"),
    [
        ("\u2014Hola \u2014dice Ana\u2014. ¿Vienes?", "“Hola”, dice Ana. “¿Vienes?”"),
        ("\u2014¡Mira!", "“¡Mira!”"),
        ("\u2014¿Qué? \u2014preguntó él.", "“¿Qué?” preguntó él."),
        ("Era tarde \u2013 muy tarde.", "Era tarde, muy tarde."),
        ("De 1939\u20131945.", "De 1939-1945."),
        ("Pero\u2014", "Pero…"),
        ("静か\u2014\u2014だった。", "静か…だった。"),
        ("Die Tu\u0308r\x00 ist zu.", "Die Tür ist zu."),
        ("Nada que cambiar.", "Nada que cambiar."),
    ],
)
def test_clean_paragraph(given, wanted):
    from talegloss.books.clean import paragraph
    from talegloss.validate_books import validate_text

    assert paragraph(given) == wanted
    validate_text(wanted)


# ---------- stopping and deleting ----------


def test_cancel_stops_everything_and_resume_carries_on(story):
    c, h = story.client, story.h
    book_id = write_book(story, illustrate=True)
    for _ in range(2):
        asyncio.run(run_one(story.ctx))
    asyncio.run(run_one(story.ctx, kinds=["book.illustrations"]))
    assert c.post(f"/api/books/{book_id}/cancel", headers=h).status_code == 202
    assert asyncio.run(run_one(story.ctx)) is None and claim(story, "image.generate") is None
    book = book_of(story, book_id)
    assert book["generation"]["stage"] == "cancelled" and book["generation"]["error"] == ""
    assert book["status"] == "ready" and book["chapter_count"] == 1  # still there to read
    assert c.post(f"/api/books/{book_id}/cancel", headers=h).status_code == 202  # harmless

    assert c.post(f"/api/books/{book_id}/resume", headers=h).status_code == 202
    run_all(story.ctx)
    book = book_of(story, book_id)
    assert book["generation"]["stage"] == "done" and book["chapter_count"] == 2
    drawn = []
    while job := claim(story, "image.generate"):
        drawn.append((job["payload"]["purpose"], job["payload"].get("chapter_index")))
    assert sorted(drawn, key=str) == [
        ("cover", None),
        ("reference", None),
        ("scene", 0),
        ("scene", 1),
    ]


def test_cancelling_while_a_chapter_is_reviewed_writes_no_more(story):
    async def stop(kw):
        if kw["output_format"] is ContinuityReport:
            async with api_of(story) as api:
                await api.post(f"/api/books/{book_id}/cancel", headers=story.h)

    intercept(story, stop)
    book_id = write_book(story)
    run_all(story.ctx)
    assert book_of(story, book_id)["generation"]["stage"] == "cancelled"
    assert len(calls(story, ChapterDraft)) == 1 and not calls(story, GlossBatch)


def test_cancelling_the_plan_job_does_not_leave_the_book_processing(story):
    c, h = story.client, story.h
    r = c.post("/api/books/generate", json={"format": "short_story"}, headers=h).json()
    book_id = r["book"]["id"]
    assert c.post(f"/api/jobs/{r['job_id']}/cancel", headers=h).json() == {"status": "cancelled"}
    book = book_of(story, book_id)
    assert book["status"] == "failed" and book["generation"]["stage"] == "cancelled"
    assert c.post(f"/api/books/{book_id}/resume", headers=h).status_code == 202
    assert book_of(story, book_id)["status"] == "processing"
    run_all(story.ctx)
    assert book_of(story, book_id)["status"] == "ready"


def test_a_deleted_book_leaves_no_work_for_the_pc(story):
    c, h = story.client, story.h
    book_id = write_book(story, format="short_story")
    run_all(story.ctx)
    c.post(f"/api/books/{book_id}/narrate", json={}, headers=h)
    run_all(story.ctx)
    running = claim(story, "tts.chapter")
    assert c.delete(f"/api/books/{book_id}", headers=h).status_code == 204
    keep_going = c.post(
        f"/api/worker/jobs/{running['id']}/progress",
        json={"progress": 0.5},
        headers=worker_headers(c),
    ).json()
    assert keep_going == {"continue": False}
    assert send_audio(story, running).status_code == 422  # not a server error, not tried again
    due(story.ctx)
    assert claim(story, "tts.chapter") is None
    assert not (story.ctx.settings.storage_root / "books" / book_id).exists()


def test_a_book_deleted_during_its_download_leaves_no_file(story):
    c, h = story.client, story.h
    book_id = []

    async def gutenberg(req):
        if req.url.path.endswith("csv"):
            return httpx.Response(200, text=CSV, headers={"content-type": "text/csv"})
        async with api_of(story) as api:
            assert (await api.delete(f"/api/books/{book_id[0]}", headers=h)).status_code == 204
        return httpx.Response(200, content=make_epub(1))

    story.ctx.http = httpx.AsyncClient(transport=httpx.MockTransport(gutenberg))
    c.post("/api/discover/refresh", headers=h)
    run_all(story.ctx)
    book_id.append(c.post("/api/discover/gutenberg:2000/add", headers=h).json()["book"]["id"])
    run_all(story.ctx)
    [job] = jobs(story.ctx, "catalog.add")
    assert job.status in ("failed", "cancelled") and job.attempts == 1
    assert not (story.ctx.settings.storage_root / "books" / book_id[0]).exists()


# ---------- narration ----------


def narrated(story, **extra):
    book_id = write_book(story, **extra)
    run_all(story.ctx)
    r = story.client.post(f"/api/books/{book_id}/narrate", json={}, headers=story.h)
    assert r.status_code == 202
    return book_id


def test_every_chapter_copies_the_voice_of_the_first(story):
    book_id = narrated(story)
    assert book_of(story, book_id)["narration"]["status"] == "queued"
    run_all(story.ctx)
    first = claim(story, "tts.chapter")
    assert "reference" not in first["payload"]["voices"]["narrator-lucia"]
    assert claim(story, "tts.chapter") is None  # a second PC waits for the voice
    clip = b"RIFF" + b"x" * 1_500_000  # real clips are bigger than a form field may be
    assert send_audio(story, first, [("narrator-lucia", clip)]).status_code == 200
    n = book_of(story, book_id)["narration"]
    assert (n["status"], n["chapters_ready"], n["chapters_total"]) == ("running", 1, 2)

    due(story.ctx)
    second = claim(story, "tts.chapter")
    url = second["payload"]["voices"]["narrator-lucia"]["reference"]
    assert story.client.get(url, headers=worker_headers(story.client)).content == clip
    send_audio(story, second)
    assert book_of(story, book_id)["narration"]["status"] == "ready"


def test_voice_clips_inside_the_json_still_work(story):
    """Workers that weren't updated yet send them that way."""
    book_id = narrated(story, format="short_story")
    run_all(story.ctx)
    clip = b"RIFF" + b"y" * 1_200_000
    old = {"references": {"narrator-lucia": base64.b64encode(clip).decode()}}
    r = send_audio(story, claim(story, "tts.chapter"), meta=old)
    assert r.status_code == 200, r.text
    assert "narrator-lucia" in meta_of(story, book_id)["voices"]


def test_a_failed_chapter_fails_the_audiobook_and_only_it_is_made_again(story):
    c, h = story.client, story.h
    book_id = narrated(story)
    run_all(story.ctx)
    send_audio(story, claim(story, "tts.chapter"))
    for _ in range(3):
        due(story.ctx)
        job = claim(story, "tts.chapter")
        c.post(
            f"/api/worker/jobs/{job['id']}/fail",
            json={"error": "CUDA out of memory"},
            headers=worker_headers(c),
        )
    n = book_of(story, book_id)["narration"]
    assert (n["status"], n["chapters_ready"]) == ("failed", 1)
    assert n["error"] and "CUDA" not in n["error"]

    again = c.post(f"/api/books/{book_id}/narrate", json={}, headers=h).json()
    assert again["chapters"] == 1
    run_all(story.ctx)
    job = claim(story, "tts.chapter")
    assert job["payload"]["chapter_index"] == 1
    send_audio(story, job)
    assert book_of(story, book_id)["narration"]["status"] == "ready"
    done = c.post(f"/api/books/{book_id}/narrate", json={}, headers=h).json()
    assert done["chapters"] == 0 and done["narration"]["status"] == "ready"


def test_narrating_twice_makes_one_audiobook(story):
    book_id = narrated(story)
    count = len(jobs(story.ctx, "narration.plan"))
    r = story.client.post(
        f"/api/books/{book_id}/narrate", json={"narrator": "mateo"}, headers=story.h
    )
    assert r.status_code == 202 and r.json()["narration"]["narrator"] == "lucia"
    assert len(jobs(story.ctx, "narration.plan")) == count == 2


def test_narration_can_be_cancelled_and_taken_up_again(story):
    c, h = story.client, story.h
    book_id = narrated(story)
    run_all(story.ctx)
    running = claim(story, "tts.chapter")
    c.post(f"/api/books/{book_id}/cancel", headers=h)
    assert book_of(story, book_id)["narration"]["status"] == "cancelled"
    c.post(
        f"/api/worker/jobs/{running['id']}/fail",
        json={"error": "cancelled", "retry": False},
        headers=worker_headers(c),
    )
    book = book_of(story, book_id)
    assert book["narration"]["status"] == "cancelled"
    assert book["generation"]["stage"] == "done"  # the finished text isn't touched
    assert c.post(f"/api/books/{book_id}/narrate", json={}, headers=h).json()["chapters"] == 2


def test_a_chapter_of_pictures_needs_no_audio(story):
    source, out = zipfile.ZipFile(io.BytesIO(make_epub(2))), io.BytesIO()
    page = b'<html><body><p><img src="../img/fox.png"/></p></body></html>'
    with zipfile.ZipFile(out, "w") as z:
        for name in source.namelist():
            z.writestr(name, page if name.endswith("ch0.xhtml") else source.read(name))
    c, h = story.client, story.h
    files = {"file": ("a.epub", out.getvalue(), "application/epub+zip")}
    book_id = c.post("/api/books/import", files=files, headers=h).json()["book"]["id"]
    run_all(story.ctx)
    c.post(f"/api/books/{book_id}/narrate", json={}, headers=h)
    run_all(story.ctx)
    job = claim(story, "tts.chapter")
    assert job["payload"]["chapter_index"] == 1 and job["payload"]["segments"]
    send_audio(story, job)
    n = book_of(story, book_id)["narration"]
    assert (n["status"], n["chapters_ready"], n["chapters_total"]) == ("ready", 1, 1)


def test_a_new_recording_replaces_the_old_file(story):
    book_id = narrated(story, format="short_story")
    folder = story.ctx.settings.storage_root / "books" / book_id / "audio"
    run_all(story.ctx)
    send_audio(story, claim(story, "tts.chapter"))
    [old] = folder.iterdir()
    story.client.post(f"/api/books/{book_id}/narrate", json={"narrator": "mateo"}, headers=story.h)
    run_all(story.ctx)
    send_audio(story, claim(story, "tts.chapter"))
    [new] = folder.iterdir()
    assert new != old


# ---------- the PC ----------


def test_worker_status(story):
    c, h = story.client, story.h
    status = c.get("/api/worker-status", headers=h).json()
    assert status == {"pc_online": False, "last_seen_at": None, "waiting": 0}
    write_book(story, format="short_story", illustrate=True)
    run_all(story.ctx)
    claim(story, "image.generate")
    status = c.get("/api/worker-status", headers=h).json()
    assert status["pc_online"] is True and status["last_seen_at"] and status["waiting"] == 2


def test_a_strange_worker_token_is_refused_politely(story):
    token = "Bearer cl\u00e9".encode("latin-1")
    r = story.client.post("/api/worker/claim", json={}, headers={"Authorization": token})
    assert r.status_code == 401


def test_a_malformed_result_is_refused_not_a_server_error(story):
    narrated(story, format="short_story")
    run_all(story.ctx)
    job = claim(story, "tts.chapter")
    r = send_audio(story, job, meta={"segments": [{"id": "c0p0s0"}]})
    assert r.status_code == 422


# ---------- sequels, progress ----------


def test_sequel_knows_the_first_book_even_when_it_is_deleted(story):
    c, h = story.client, story.h
    first = write_book(story)
    r = c.post("/api/books/generate", json={"sequel_of": first}, headers=h)
    assert r.status_code == 422 and "first" in r.json()["detail"]  # not finished yet
    assert book_of(story, first)["can_sequel"] is False
    run_all(story.ctx)
    assert book_of(story, first)["can_sequel"] is True
    write_book(story, sequel_of=first)
    c.delete(f"/api/books/{first}", headers=h)
    run_all(story.ctx)
    prompt = text_of(calls(story, BookPlan)[-1]["messages"][0])
    assert "sequel" in prompt.lower() and "fact 1" in prompt and "Lupita" in prompt


def test_imported_books_have_no_sequel(story):
    c, h = story.client, story.h
    files = {"file": ("cuento.txt", "Hola.\n\nAdiós.".encode(), "text/plain")}
    book_id = c.post("/api/books/import", files=files, headers=h).json()["book"]["id"]
    run_all(story.ctx)
    assert book_of(story, book_id)["can_sequel"] is False
    r = c.post("/api/books/generate", json={"sequel_of": book_id}, headers=h)
    assert r.status_code == 422 and "sequel" in r.json()["detail"]


def test_progress_keeps_the_furthest_place(story):
    c, h = story.client, story.h
    book_id = write_book(story)
    run_all(story.ctx)

    def put(percent, **extra):
        body = {"chapter_index": 1 if percent > 0.5 else 0, "percent": percent, **extra}
        r = c.put(f"/api/books/{book_id}/progress", json=body, headers=h)
        assert r.status_code == 200
        return r.json()

    assert put(0.8)["finished"] is False
    back = put(0.2)
    assert (back["percent"], back["chapter_index"]) == (0.8, 1)
    assert put(1.0)["finished"] is True
    again = put(0.1, reread=True)
    assert (again["percent"], again["chapter_index"], again["finished"]) == (0.1, 0, True)
    assert book_of(story, book_id)["progress"]["finished"] is True


def test_the_end_of_an_unfinished_book_is_not_the_end(story):
    book_id = write_book(story)
    for _ in range(2):
        asyncio.run(run_one(story.ctx))
    body = {"chapter_index": 0, "percent": 1.0}
    r = story.client.put(f"/api/books/{book_id}/progress", json=body, headers=story.h)
    assert r.json()["finished"] is False


@pytest.mark.skipif(not POSTGRES_URL, reason="SQLite has no row locks")
def test_two_writers_of_one_book_wait_for_each_other(story):
    """The PC delivers pictures while the reader cancels and the worker writes, all at once."""
    from talegloss.books.state import cancel_book, lock_book
    from talegloss.jobs.outcome import ended_badly, lock_job

    book_id = uuid.UUID(write_book(story, illustrate=True))
    for _ in range(2):
        asyncio.run(run_one(story.ctx))
    asyncio.run(run_one(story.ctx, kinds=["book.illustrations"]))
    waiting = [j.id for j in jobs(story.ctx) if j.status == "queued"]

    async def add(name):
        async with story.ctx.sessionmaker() as s:
            book = await lock_book(s, book_id)
            await asyncio.sleep(0.01)
            refs = {**book.meta.get("references", {}), name: "key"}
            book.meta = {**book.meta, "references": refs}
            await s.commit()

    async def end(job_id):
        async with story.ctx.sessionmaker() as s:
            job = await lock_job(s, job_id)
            await queue.fail(s, job, "x", retry=False)
            await ended_badly(s, job)
            await s.commit()

    async def cancel():
        async with story.ctx.sessionmaker() as s:
            await cancel_book(s, await lock_book(s, book_id))
            await s.commit()

    async def everyone():
        await asyncio.gather(*(add(f"n{i}") for i in range(10)), *map(end, waiting), cancel())

    asyncio.run(everyone())
    assert set(meta_of(story, str(book_id))["references"]) >= {f"n{i}" for i in range(10)}
