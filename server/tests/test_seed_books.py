import asyncio
import json
import uuid

import pytest
from sqlalchemy import select

from talegloss.providers.storage import LocalStorage
from talegloss.seed_books import seed_books
from talegloss.validate_books import LibraryError, load_edition, load_library
from tests.conftest import bearer
from tests.test_generate import run_all, story  # noqa: F401  (fixture)
from tests.test_illustrate import worker_headers


def write_json(path, data):
    path.write_text(json.dumps(data, ensure_ascii=False), encoding="utf-8")


@pytest.fixture
def edition_dir(tmp_path):
    directory = tmp_path / "library/de-DE/A1/the-key"
    directory.mkdir(parents=True)
    write_json(
        directory / "book.json",
        {"title": "Der Schlüssel", "chapters": [{"title": "Die Tür", "sentence_count": 1}]},
    )
    write_json(
        directory / "01.json",
        {
            "paragraphs": [
                {
                    "id": "c0p0",
                    "sentences": [
                        {
                            "id": "c0p0s0",
                            "text": "Die Tür ist zu.",
                            "translation": "The door is closed.",
                            "words": [{"text": "Tür", "meaning": "door"}],
                            "expressions": [{"text": "ist zu", "meaning": "is closed"}],
                        }
                    ],
                }
            ],
        },
    )
    return directory


@pytest.mark.parametrize(
    ("field", "value", "error"),
    [
        ("translation", " ", "English translation"),
        ("text", "Die Tu\u0308r ist zu.", "non-NFC"),
        ("text", "Die T\u00c3\u00bcr ist zu.", "damaged text"),
        ("text", "Die Tür \u2013 ist zu.", "disallowed dash"),
        ("text", "Die Tür \u2014 ist zu.", "disallowed dash"),
        ("text", "Die T\ufffdr ist zu.", "damaged text"),
        ("id", "c1p0s0", "matching ID"),
        ("words", [{"text": "Haus", "meaning": "house"}], "invalid gloss"),
        ("expressions", [{"text": "ist auf", "meaning": "is open"}], "invalid gloss"),
    ],
)
def test_rejects_damaged_sentences(edition_dir, field, value, error):
    path = edition_dir / "01.json"
    data = json.loads(path.read_text(encoding="utf-8"))
    data["paragraphs"][0]["sentences"][0][field] = value
    write_json(path, data)
    with pytest.raises(LibraryError, match=error):
        load_edition(edition_dir)


def test_rejects_missing_chapter_and_truncated_data(edition_dir):
    path = edition_dir / "01.json"
    path.rename(path.with_name("02.json"))
    with pytest.raises(LibraryError, match="chapters 01.json"):
        load_edition(edition_dir)
    path.with_name("02.json").rename(path)
    path.write_bytes(b'{"paragraphs": [')
    with pytest.raises(LibraryError, match="01.json"):
        load_edition(edition_dir)
    path.write_bytes(b'"\xff"')
    with pytest.raises(LibraryError, match="utf-8"):
        load_edition(edition_dir)
    write_json(path, {"paragraphs": []})
    with pytest.raises(LibraryError, match="expected 1 sentences"):
        load_edition(edition_dir)


def test_seed_exposes_stored_english_and_is_idempotent(settings, client, owner, edition_dir):
    editions = load_library(edition_dir.parents[2])

    async def seed_twice():
        return await asyncio.gather(
            seed_books(settings.database_url, "owner", editions),
            seed_books(settings.database_url, "owner", editions),
        )

    assert sorted(asyncio.run(seed_twice())) == [(0, 0, 1), (1, 0, 0)]
    assert asyncio.run(seed_books(settings.database_url, "owner", editions)) == (0, 0, 1)

    headers = bearer(owner)
    response = client.get("/api/books", headers=headers)
    assert response.status_code == 200
    [book] = response.json()
    assert (book["kind"], book["level"], book["language"]) == ("original", "A1", "de-DE")
    assert book["has_translations"] is True
    assert book["chapter_count"] == 1
    response = client.get(f"/api/books/{book['id']}/chapters/0", headers=headers)
    assert response.status_code == 200
    sentence = response.json()["content"]["paragraphs"][0]["sentences"][0]
    assert sentence["translation"] == "The door is closed."
    assert sentence["words"][0]["text"] == "Tür"


def test_library_book_gets_a_voice_per_character(story, edition_dir):
    """The cast comes from the manifest, reaches books already on the shelf, and is optional."""
    c, h, w = story.client, story.h, worker_headers(story.client)
    url = story.ctx.settings.database_url
    chapter = json.loads((edition_dir / "01.json").read_text(encoding="utf-8"))
    chapter["paragraphs"][0]["sentences"][0]["text"] = "“Die Tür ist zu.”"
    write_json(edition_dir / "01.json", chapter)
    owner = c.get("/api/me", headers=h).json()["username"]
    asyncio.run(seed_books(url, owner, [load_edition(edition_dir)]))
    [book] = c.get("/api/books", headers=h).json()
    assert c.get(f"/api/books/{book['id']}", headers=h).json()["has_cast"] is False

    manifest = json.loads((edition_dir / "book.json").read_text(encoding="utf-8"))
    manifest["cast"] = [{"name": "Lupita", "voice": "A girl of 8, quick and cheerful."}]
    write_json(edition_dir / "book.json", manifest)
    asyncio.run(seed_books(url, owner, [load_edition(edition_dir)]))
    assert c.get(f"/api/books/{book['id']}", headers=h).json()["has_cast"] is True

    c.post(f"/api/books/{book['id']}/narrate", json={"mode": "dialogue"}, headers=h)
    run_all(story.ctx)
    job = c.post("/api/worker/claim", json={"kinds": ["tts.chapter"]}, headers=w).json()
    voices = job["payload"]["voices"]
    assert voices["char-lupita"]["instruct"].startswith("A girl of 8, quick and cheerful.")
    assert job["payload"]["segments"][0]["voice"] == "char-lupita"


def _shelf_edition(directory, paragraphs):
    """Writes a one chapter edition: a list of paragraphs, each a list of sentence texts."""
    count = sum(len(p) for p in paragraphs)
    write_json(
        directory / "book.json",
        {"title": "Der Schlüssel", "chapters": [{"title": "Die Tür", "sentence_count": count}]},
    )
    write_json(
        directory / "01.json",
        {
            "paragraphs": [
                {
                    "id": f"c0p{i}",
                    "sentences": [
                        {"id": f"c0p{i}s{j}", "text": t, "translation": f"English for {t}"}
                        for j, t in enumerate(p)
                    ],
                }
                for i, p in enumerate(paragraphs)
            ]
        },
    )
    return load_edition(directory)


async def _give_audio(url, book_id, storage):
    from talegloss.db.models import Book, Chapter
    from talegloss.db.session import make_engine, make_sessionmaker

    engine = make_engine(url)
    key = f"books/{book_id}/audio/c0.m4a"
    storage.put(key, b"sound")
    async with make_sessionmaker(engine).begin() as db:
        book = await db.get(Book, uuid.UUID(book_id))
        book.has_audio = True
        book.meta = {**book.meta, "narration": {"status": "done", "chapters_done": [0]}}
        chapter = await db.scalar(select(Chapter).where(Chapter.book_id == book.id))
        segments = [
            {"id": s["id"], "start": float(i), "end": i + 1.0}
            for i, s in enumerate(s for p in chapter.content["paragraphs"] for s in p["sentences"])
        ]
        chapter.extra = {"audio": {"key": key, "duration": 9.0, "segments": segments}}
    await engine.dispose()
    return key


def test_update_replaces_text_and_keeps_the_readers_place(
    settings, client, owner, edition_dir, tmp_path
):
    storage, headers = LocalStorage(tmp_path / "files"), bearer(owner)

    def seed(paragraphs, update=True):
        edition = _shelf_edition(edition_dir, paragraphs)
        return asyncio.run(
            seed_books(settings.database_url, "owner", [edition], storage, update=update)
        )

    def state():
        detail = client.get(f"/api/books/{book_id}", headers=headers).json()
        chapter = client.get(f"/api/books/{book_id}/chapters/0", headers=headers).json()
        return detail, chapter

    assert seed([["„Hallo.“ „Komm!“", "Mia lacht.", "Leo geht."], ["Es regnet."]]) == (1, 0, 0)
    [book] = client.get("/api/books", headers=headers).json()
    book_id = book["id"]
    place = {"chapter_index": 0, "sentence_id": "c0p0s2", "percent": 0.6}
    assert client.put(f"/api/books/{book_id}/progress", json=place, headers=headers).is_success
    mark = {"chapter_index": 0, "sentence_id": "c0p1s0", "excerpt": "Es regnet."}
    assert client.post(f"/api/books/{book_id}/bookmarks", json=mark, headers=headers).is_success
    key = asyncio.run(_give_audio(settings.database_url, book_id, storage))

    # Only paragraphs and quotation marks moved: without --update nothing happens, with it the
    # place, the bookmark and the audio all follow their sentences.
    split = [["„Hallo. Komm!“"], ["Mia lacht."], ["Leo geht."], ["Es regnet."]]
    assert seed(split, update=False) == (0, 0, 1)
    assert state()[0]["progress"]["sentence_id"] == "c0p0s2"
    assert seed(split) == (0, 1, 0)
    detail, chapter = state()
    assert detail["progress"]["sentence_id"] == "c0p2s0"
    assert detail["progress"]["percent"] == pytest.approx(0.6)
    assert detail["bookmarks"][0]["sentence_id"] == "c0p3s0"
    assert detail["has_audio"] is True
    assert [s["id"] for s in chapter["audio"]["segments"]] == [
        "c0p0s0", "c0p1s0", "c0p2s0", "c0p3s0",
    ]  # fmt: skip
    assert storage.exists(key)
    assert seed(split) == (0, 0, 1)

    # New words: the place moves to what replaced the sentence and the old audio goes.
    assert seed([["Ein neuer Anfang."], ["Mia lacht."], ["Leo rennt weg."], ["Es regnet."]]) == (
        0, 1, 0,
    )  # fmt: skip
    detail, chapter = state()
    assert chapter["content"]["paragraphs"][2]["sentences"][0]["text"] == "Leo rennt weg."
    assert detail["progress"]["sentence_id"] == "c0p2s0"
    assert detail["bookmarks"][0]["sentence_id"] == "c0p3s0"
    assert detail["has_audio"] is False
    assert detail["narration"]["status"] == "none"
    assert not chapter["audio"]
    assert not storage.exists(key)


def test_update_waits_for_a_running_narration(story, edition_dir):
    url = story.ctx.settings.database_url
    owner = story.client.get("/api/me", headers=story.h).json()["username"]
    asyncio.run(seed_books(url, owner, [_shelf_edition(edition_dir, [["Es regnet."]])]))
    [book] = story.client.get("/api/books", headers=story.h).json()
    story.client.post(f"/api/books/{book['id']}/narrate", json={}, headers=story.h)
    edition = _shelf_edition(edition_dir, [["Es schneit."]])
    skipped: list[str] = []
    counts = asyncio.run(seed_books(url, owner, [edition], update=True, skipped=skipped))
    assert counts == (0, 0, 1)  # left alone, and the other books still get their update
    assert "audiobook is being made" in skipped[0]


def test_unknown_owner_leaves_shelf_empty(settings, client, owner, edition_dir):
    with pytest.raises(LibraryError, match="was not found"):
        asyncio.run(seed_books(settings.database_url, "missing", [load_edition(edition_dir)]))
    assert client.get("/api/books", headers=bearer(owner)).json() == []


def test_missing_gloss_can_use_explanation_endpoint(
    settings, ai_client, ai_owner, fake_claude, edition_dir, monkeypatch
):
    from talegloss.ai.schemas import WordExplanation
    from tests.conftest import CANNED

    path = edition_dir / "01.json"
    original = json.loads(path.read_text(encoding="utf-8"))
    sentence = original["paragraphs"][0]["sentences"][0]
    gloss = sentence["words"].pop()
    write_json(path, original)
    try:
        editions = [load_edition(edition_dir)]
        assert asyncio.run(seed_books(settings.database_url, "owner", editions)) == (1, 0, 0)
        headers = bearer(ai_owner)
        [book] = ai_client.get("/api/books", headers=headers).json()
        chapter = ai_client.get(f"/api/books/{book['id']}/chapters/0", headers=headers).json()
        stored = chapter["content"]["paragraphs"][0]["sentences"][0]
        assert stored["words"] == []
        assert stored["translation"] == "The door is closed."
        explanation = CANNED[WordExplanation].model_copy(
            update={"selection": "Tür", "lemma": "Tür", "meaning_in_context": "door"}
        )
        monkeypatch.setitem(CANNED, WordExplanation, explanation)

        response = ai_client.post(
            "/api/tutor/explain",
            json={"selection": "Tür", "sentence": stored["text"], "language": "de-DE"},
            headers=headers,
        )
        assert response.status_code == 200
        assert response.json()["result"]["meaning_in_context"] == "door"
        assert len(fake_claude.calls) == 1
    finally:
        sentence["words"].append(gloss)
        write_json(path, original)
