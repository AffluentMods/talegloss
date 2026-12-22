"""The fields the redesigned app reads: where you stopped, when a card returns, what is waiting."""

import asyncio
import uuid

from talegloss.books.key_words import key_words
from talegloss.books.model import ChapterContent
from talegloss.learning.srs import Card, preview
from talegloss.providers.storage import LocalStorage
from talegloss.seed_books import seed_books
from talegloss.validate_books import LIBRARY, load_edition
from tests.conftest import OWNER, bearer

EDITION = LIBRARY / "es-MX/A1/key-thief"


def _shelf(settings, client, owner):
    asyncio.run(seed_books(settings.database_url, "owner", [load_edition(EDITION)]))
    headers = bearer(owner)
    [book] = client.get("/api/books", headers=headers).json()
    return book, headers


def test_setup_takes_a_level_per_language(client):
    bad = client.post("/api/auth/setup", json={**OWNER, "levels": {"es-MX": "Z9"}})
    assert bad.status_code == 422
    r = client.post(
        "/api/auth/setup",
        json={**OWNER, "languages": ["es-MX", "de-DE"], "levels": {"es-MX": "B1"}},
    )
    assert r.status_code == 201
    me = client.get("/api/me", headers=bearer(r.json())).json()
    assert {p["language"]: p["cefr_level"] for p in me["languages"]} == {
        "es-MX": "B1",
        "de-DE": "A1",
    }


def test_excerpt_opens_the_book_then_follows_the_reader(settings, client, owner):
    book, headers = _shelf(settings, client, owner)
    url = f"/api/books/{book['id']}"
    first = client.get(f"{url}/excerpt", headers=headers).json()
    assert first["started"] is False and first["chapter_index"] == 0
    assert first["text"] and first["translation"] and first["words_left"] > 300

    chapter = client.get(f"{url}/chapters/1", headers=headers).json()
    sentences = [s for p in chapter["content"]["paragraphs"] for s in p["sentences"]]
    at = next(s for s in sentences[20:] if len(s["text"]) > 20)
    client.put(
        f"{url}/progress",
        headers=headers,
        json={"chapter_index": 1, "sentence_id": at["id"], "percent": 0.4},
    )
    later = client.get(f"{url}/excerpt", headers=headers).json()
    assert later["started"] is True and later["chapter_index"] == 1
    assert later["text"] == at["text"] and later["chapter_title"] == chapter["title"]
    assert 0 < later["words_left"] < 450


def test_excerpt_survives_an_unknown_sentence_and_other_owners(settings, client, owner):
    book, headers = _shelf(settings, client, owner)
    url = f"/api/books/{book['id']}"
    client.put(
        f"{url}/progress",
        headers=headers,
        json={"chapter_index": 0, "sentence_id": "gone", "percent": 0.1},
    )
    assert client.get(f"{url}/excerpt", headers=headers).status_code == 200
    assert client.get(f"/api/books/{uuid.uuid4()}/excerpt", headers=headers).status_code == 404
    assert client.get(f"{url}/excerpt").status_code == 401


def test_library_chapters_offer_words_to_keep(settings, client, owner):
    book, headers = _shelf(settings, client, owner)
    study = client.get(f"/api/books/{book['id']}/chapters/0", headers=headers).json()["study"]
    assert 3 <= len(study["vocabulary"]) <= 6
    for v in study["vocabulary"]:
        assert v["term"] and v["meaning"]
        assert v["term"].lower() in v["context"].lower() and v["context_translation"]


def test_key_words_ignores_unglossed_text():
    assert key_words(ChapterContent(), "es-MX", "A1") == []


def test_review_cards_say_when_they_return_and_where_they_came_from(settings, client, owner):
    book, headers = _shelf(settings, client, owner)
    for term, kind, ref in [("gordo", "book", book["id"]), ("sol", "manual", "")]:
        client.post(
            "/api/vocabulary",
            headers=headers,
            json={
                "language": "es-MX",
                "term": term,
                "meaning": "x",
                "source_type": kind,
                "source_ref": ref,
            },
        )
    cards = {c["term"]: c for c in client.get("/api/review", headers=headers).json()["cards"]}
    assert cards["gordo"]["source_title"] == book["title"]
    assert cards["sol"]["source_title"] == ""
    again, hard, good, easy = cards["sol"]["next_minutes"]
    assert again < hard < good < easy
    # What the button promises is what rating does, give or take the scheduler's 5% spread.
    r = client.post(f"/api/review/{cards['sol']['id']}", headers=headers, json={"rating": 4}).json()
    assert abs(r["interval_days"] * 1440 - easy) <= easy * 0.06


def test_preview_does_not_change_the_card():
    from datetime import UTC, datetime

    c = Card("review", 10.0, 5.0, 3, 0)
    assert preview(c, datetime.now(UTC)) == sorted(preview(c, datetime.now(UTC)))
    assert (c.stability, c.reps, c.state) == (10.0, 3, "review")


def test_me_counts_what_is_waiting(settings, client, owner):
    _shelf(settings, client, owner)
    me = client.get("/api/me", headers=bearer(owner)).json()
    spanish = next(p for p in me["languages"] if p["language"] == "es-MX")
    assert (spanish["books"], spanish["due"]) == (1, 0)


def test_library_covers_are_added_and_replaced(tmp_path, settings, client, owner):
    import shutil

    folder = tmp_path / "lib/es-MX/A1/key-thief"
    shutil.copytree(EDITION, folder)
    (folder / "cover.webp").unlink(missing_ok=True)
    storage = LocalStorage(settings.storage_root)

    def seed():
        return asyncio.run(
            seed_books(settings.database_url, "owner", [load_edition(folder)], storage)
        )

    headers = bearer(owner)
    assert seed() == (1, 0, 0)
    assert client.get("/api/books", headers=headers).json()[0]["has_cover"] is False
    paths = []
    for body in (b"one", b"two"):
        (folder / "cover.webp").write_bytes(b"RIFF\x00\x00\x00\x00WEBP" + body)
        assert seed() == (0, 0, 1)
        [book] = client.get("/api/books", headers=headers).json()
        paths.append(book["cover_path"])
        r = client.get(f"/api/books/{book['id']}/files/{book['cover_path']}", headers=headers)
        assert r.status_code == 200 and r.content.endswith(body)
    assert paths[0] != paths[1]
