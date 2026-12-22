import asyncio
import re
from types import SimpleNamespace

import httpx
import pytest
from fastapi.testclient import TestClient
from sqlalchemy.ext.asyncio import create_async_engine

from talegloss.ai.claude import ClaudeService
from talegloss.ai.models import ModelRegistry
from talegloss.books.generation_schemas import (
    BookPlan,
    ChapterDraft,
    ChapterPlan,
    Character,
    ContinuityReport,
    GlossBatch,
    Illustration,
    Location,
    Question,
    SentenceGloss,
    VocabNote,
    WordGloss,
)
from talegloss.db.session import make_sessionmaker
from talegloss.jobs.handlers import JobContext
from talegloss.jobs.runner import run_one
from talegloss.main import create_app
from talegloss.providers.storage import LocalStorage
from tests.conftest import OWNER, ParsedStream, bearer

PLAN = BookPlan(
    title="El zorro de la nieve",
    title_english="The Snow Fox",
    description="A girl befriends a fox.",
    genre="adventure",
    setting="A village near Toluca, today",
    tone="warm",
    art_direction="soft gouache storybook",
    characters=[
        Character(
            name="Lupita",
            role="protagonist",
            age="8",
            appearance="braids, yellow sweater",
            personality="curious",
            speech_style="casual, tú",
            motivation="find a friend",
            relationships="befriends Canelo",
        ),
    ],
    locations=[Location(name="El bosque", description="pine forest in snow")],
    story_arc="She meets a fox, loses it, finds it.",
    chapters=[
        ChapterPlan(
            index=0,
            title="La nieve",
            synopsis="Meets fox.",
            key_events=["meet"],
            characters=["Lupita"],
            vocabulary_focus=["nieve"],
        ),
        ChapterPlan(
            index=1,
            title="El regreso",
            synopsis="Finds fox.",
            key_events=["find"],
            characters=["Lupita"],
            vocabulary_focus=["zorro"],
        ),
    ],
    grammar_focus=["presente"],
)


def draft(i: int) -> ChapterDraft:
    return ChapterDraft(
        title=f"Capítulo {i + 1}",
        paragraphs=["Lupita sale de casa. Hace frío.", "“¡Mira, un zorro!”, dice Lupita."],
        summary=f"Summary {i}",
        new_facts=[f"fact {i}"],
        open_threads=[],
        illustrations=[
            Illustration(after_paragraph=0, scene="Lupita in snow", characters=["Lupita"])
        ],
        vocabulary=[VocabNote(term="nieve", meaning="snow", note="")],
        grammar_notes=["Present tense."],
        questions=[Question(question="¿Quién sale?", answer="Lupita")],
    )


class StoryFake:
    """Plays the writer, reviewer and glosser."""

    def __init__(self, reviews: list[ContinuityReport] | None = None):
        self.calls: list[dict] = []
        self.chapter_calls = 0
        self.reviews = reviews or []
        self.skip_ids: set[str] = set()  # sentence ids the fake "forgets" to gloss

        async def parse(**kw):
            self.calls.append(kw)
            fmt = kw["output_format"]
            if fmt is BookPlan:
                out = PLAN.model_copy(deep=True)  # the pipeline edits the plan it gets back
            elif fmt is ChapterDraft:
                out = draft(self.chapter_calls)
                self.chapter_calls += 1
            elif fmt is ContinuityReport:
                out = (
                    self.reviews.pop(0)
                    if self.reviews
                    else ContinuityReport(
                        consistent=True,
                        issues=[],
                        level_appropriate=True,
                        level_issues=[],
                        dialogue_natural=True,
                        dialogue_issues=[],
                    )
                )
            elif fmt is GlossBatch:
                lines = kw["messages"][0]["content"].split("\n")[1:]
                out = GlossBatch(
                    sentences=[
                        SentenceGloss(
                            id=line.split("\t")[0],
                            translation=f"EN: {line.split(chr(9))[1]}",
                            words=[
                                WordGloss(text=w, lemma=w.lower(), pos="x", meaning="m")
                                for w in re.findall(r"\w+", line.split("\t")[1])
                            ],
                            expressions=[],
                        )
                        for line in lines
                        if "\t" in line and line.split("\t")[0] not in self.skip_ids
                    ]
                )
            elif fmt.__name__ == "SpeakerLabels":
                lines = [ln for ln in kw["messages"][0]["content"].split("\n") if "\t" in ln]
                out = fmt(
                    labels=[
                        {"id": ln.split("\t")[0], "speaker": "Lupita" if "—" in ln else "narrator"}
                        for ln in lines
                    ]
                )
            else:
                raise AssertionError(fmt)
            return SimpleNamespace(
                stop_reason="end_turn",
                parsed_output=out,
                model=kw["model"],
                stop_details=None,
                usage=SimpleNamespace(
                    input_tokens=1000,
                    output_tokens=500,
                    cache_read_input_tokens=0,
                    cache_creation_input_tokens=0,
                ),
            )

        api = SimpleNamespace(parse=parse, stream=lambda **kw: ParsedStream(parse, kw))
        self.messages = api
        self.beta = SimpleNamespace(messages=api)


def text_of(message: dict) -> str:
    c = message["content"]
    return c if isinstance(c, str) else "".join(b["text"] for b in c)


@pytest.fixture
def story(settings):
    fake = StoryFake()
    engine = create_async_engine(settings.database_url)
    maker = make_sessionmaker(engine)
    http = httpx.AsyncClient(transport=httpx.MockTransport(lambda r: httpx.Response(404)))
    ctx = JobContext(
        settings=settings,
        sessionmaker=maker,
        storage=LocalStorage(settings.storage_root),
        http=http,
        claude=ClaudeService(settings, ModelRegistry(settings), maker, client=fake),
    )
    with TestClient(create_app(settings, claude_client=fake)) as client:
        tokens = client.post("/api/auth/setup", json=OWNER).json()
        yield SimpleNamespace(client=client, h=bearer(tokens), ctx=ctx, fake=fake)
    asyncio.run(http.aclose())
    asyncio.run(engine.dispose())


def run_all(ctx, limit=20):
    for _ in range(limit):
        if asyncio.run(run_one(ctx)) is None:
            return


def test_generate_novella_end_to_end(story):
    c, h = story.client, story.h
    r = c.post(
        "/api/books/generate",
        json={
            "format": "novella",
            "chapters": 2,
            "genre": "adventure",
            "prompt": "A fox in the snow",
            "illustrate": False,
        },
        headers=h,
    )
    assert r.status_code == 202, r.text
    book_id = r.json()["book"]["id"]
    assert r.json()["book"]["generation"]["stage"] == "queued"

    run_all(story.ctx)

    book = c.get(f"/api/books/{book_id}", headers=h).json()
    assert book["status"] == "ready"
    assert book["title"] == "El zorro de la nieve"
    assert book["kind"] == "original"
    # novella has at least 5 chapters by design; the plan returned 2, so 2 are written.
    assert book["chapter_count"] == 2
    assert book["has_translations"] is True
    assert book["generation"]["stage"] == "done"

    ch = c.get(f"/api/books/{book_id}/chapters/0", headers=h).json()
    first = ch["content"]["paragraphs"][0]["sentences"][0]
    assert first["text"] == "Lupita sale de casa."
    assert first["translation"] == "EN: Lupita sale de casa."
    assert [w["text"] for w in first["words"]] == ["Lupita", "sale", "de", "casa"]
    assert ch["study"]["questions"][0]["answer"] == "Lupita"

    # Chapter 2 was written with chapter 1's facts and summary in the prompt.
    chapter_prompts = [
        text_of(k["messages"][0]) for k in story.fake.calls if k["output_format"] is ChapterDraft
    ]
    assert any("fact 1" in prompt and "Summary 1" in prompt for prompt in chapter_prompts[2:])
    # The bible and outline come first and are cached; this chapter's facts come after.
    first_block = story.fake.calls[
        [k["output_format"] for k in story.fake.calls].index(ChapterDraft)
    ]["messages"][0]["content"][0]
    assert first_block["cache_control"] == {"type": "ephemeral"}
    assert "Story bible" in first_block["text"] and "fact 0" not in first_block["text"]
    models = {k["output_format"].__name__: k["model"] for k in story.fake.calls}
    assert models == {
        "BookPlan": "claude-opus-5-5",
        "ChapterDraft": "claude-opus-5-5",
        "ContinuityReport": "claude-sonnet-5-5",
        "GlossBatch": "claude-haiku-5-5",
    }


def test_review_problems_trigger_one_rewrite(story):
    story.fake.reviews = [
        ContinuityReport(
            consistent=False,
            issues=[{"problem": "Lupita is 9 here", "fix": "she is 8"}],
            level_appropriate=True,
            level_issues=[],
            dialogue_natural=True,
            dialogue_issues=[],
        ),
    ]
    r = story.client.post(
        "/api/books/generate", json={"format": "short_story", "illustrate": False}, headers=story.h
    )
    run_all(story.ctx)
    drafts = [k for k in story.fake.calls if k["output_format"] is ChapterDraft]
    assert len(drafts) == 2  # first draft + one rewrite for chapter 1 of the short story
    assert "Lupita is 9 here" in text_of(drafts[1]["messages"][0])
    assert (
        story.client.get(f"/api/books/{r.json()['book']['id']}", headers=story.h).json()["status"]
        == "ready"
    )


def test_budget_stops_generation_and_resume_continues(story):
    c, h = story.client, story.h
    r = c.post(
        "/api/books/generate",
        json={"format": "novella", "chapters": 2, "illustrate": False},
        headers=h,
    )
    book_id = r.json()["book"]["id"]
    asyncio.run(run_one(story.ctx))  # plan only
    c.put("/api/me/preferences", json={"monthly_budget_usd": "0"}, headers=h)
    run_all(story.ctx)
    book = c.get(f"/api/books/{book_id}", headers=h).json()
    assert book["generation"]["stage"] == "stopped"
    assert "budget" in book["generation"]["error"]

    assert c.post(f"/api/books/{book_id}/resume", headers=h).status_code == 402  # still over budget
    c.put("/api/me/preferences", json={"monthly_budget_usd": "100"}, headers=h)
    assert c.post(f"/api/books/{book_id}/resume", headers=h).status_code == 202
    run_all(story.ctx)

    book = c.get(f"/api/books/{book_id}", headers=h).json()
    assert book["chapter_count"] == 2 and book["generation"]["stage"] == "done"


def test_generate_validates_request(story):
    bad = story.client.post("/api/books/generate", json={"format": "epic"}, headers=story.h)
    assert bad.status_code == 422


def test_skipped_gloss_is_retried_then_the_book_still_finishes(story):
    c, h = story.client, story.h
    story.fake.skip_ids = {"c0p0s0"}
    r = c.post(
        "/api/books/generate",
        json={"format": "short_story", "genre": "adventure", "prompt": "x", "illustrate": False},
        headers=h,
    )
    book_id = r.json()["book"]["id"]
    run_all(story.ctx)

    book = c.get(f"/api/books/{book_id}", headers=h).json()
    assert book["generation"]["stage"] == "done"  # not stuck in "finishing"
    assert book["generation"]["gloss_incomplete"] == [0]
    assert book["generation"]["chapters_glossed"] == 1
    gloss_calls = [k for k in story.fake.calls if k["output_format"] is GlossBatch]
    # First pass, then two retries asking only for the skipped sentence.
    assert len(gloss_calls) == 3
    assert all(k["messages"][0]["content"].count("	") == 1 for k in gloss_calls[1:])
    ch = c.get(f"/api/books/{book_id}/chapters/0", headers=h).json()
    sentences = [s for p in ch["content"]["paragraphs"] for s in p["sentences"]]
    assert sentences[0]["translation"] in ("", None)
    assert all(s["translation"] for s in sentences[1:])


def test_word_count_is_the_sum_of_chapters(story):
    c, h = story.client, story.h
    r = c.post(
        "/api/books/generate",
        json={
            "format": "novella",
            "chapters": 2,
            "genre": "adventure",
            "prompt": "x",
            "illustrate": False,
        },
        headers=h,
    )
    book_id = r.json()["book"]["id"]
    run_all(story.ctx)
    book = c.get(f"/api/books/{book_id}", headers=h).json()
    per_chapter = [c.get(f"/api/books/{book_id}/chapters/{i}", headers=h).json() for i in range(2)]
    total = sum(
        len(re.findall(r"\w+", s["text"]))
        for ch in per_chapter
        for p in ch["content"]["paragraphs"]
        for s in p["sentences"]
    )
    assert book["word_count"] > 0
    assert abs(book["word_count"] - total) <= 2  # word_count's own tokenizer vs \w+
