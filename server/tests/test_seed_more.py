"""Library updates: books that are busy, deleted, or have a new cover."""

import asyncio
import dataclasses
import io

from PIL import Image

from talegloss.providers.storage import LocalStorage
from talegloss.seed_books import seed_books
from tests.conftest import bearer
from tests.test_generate import run_all, story, text_of  # noqa: F401  (fixture)
from tests.test_seed_books import _shelf_edition, edition_dir  # noqa: F401  (fixture)


def test_a_deleted_library_book_stays_away_until_asked_for(settings, client, owner, edition_dir):
    h = bearer(owner)
    edition = _shelf_edition(edition_dir, [["Es regnet."]])

    def seed(**kw):
        skipped = []
        counts = asyncio.run(
            seed_books(settings.database_url, "owner", [edition], skipped=skipped, **kw)
        )
        return counts, skipped

    assert seed() == ((1, 0, 0), [])
    [book] = client.get("/api/books", headers=h).json()
    client.delete(f"/api/books/{book['id']}", headers=h)
    counts, skipped = seed(update=True)
    assert counts == (0, 0, 1) and "deleted" in skipped[0]
    assert client.get("/api/books", headers=h).json() == []
    assert seed(restore=True) == ((1, 0, 0), [])
    assert seed(update=True) == ((0, 0, 1), [])


def test_a_bookmark_quotes_the_new_text(settings, client, owner, edition_dir):
    h = bearer(owner)

    def seed(paragraphs):
        edition = _shelf_edition(edition_dir, paragraphs)
        asyncio.run(seed_books(settings.database_url, "owner", [edition], update=True))

    seed([["Es regnet."], ["Mia lacht."]])
    [book] = client.get("/api/books", headers=h).json()
    url = f"/api/books/{book['id']}"
    for sentence, excerpt in (("c0p0s0", "Es regnet."), ("c0p1s0", "My own words")):
        body = {"chapter_index": 0, "sentence_id": sentence, "excerpt": excerpt}
        client.post(f"{url}/bookmarks", json=body, headers=h)
    seed([["Es schneit."], ["Mia lacht laut."]])
    marks = client.get(url, headers=h).json()["bookmarks"]
    assert [m["excerpt"] for m in marks] == ["Es schneit.", "My own words"]


def test_a_new_cover_replaces_the_old_file(settings, client, owner, edition_dir, tmp_path):
    storage = LocalStorage(tmp_path / "files")
    edition = _shelf_edition(edition_dir, [["Es regnet."]])
    for shade in (10, 200):
        buf = io.BytesIO()
        Image.new("RGB", (20, 30), (shade, 0, 0)).save(buf, "WEBP")
        (edition_dir / "cover.webp").write_bytes(buf.getvalue())
        with_cover = dataclasses.replace(edition, cover=edition_dir / "cover.webp")
        asyncio.run(seed_books(settings.database_url, "owner", [with_cover], storage))
    assert len(list((tmp_path / "files").rglob("*.webp"))) == 1


def test_a_library_book_can_have_a_sequel(story, edition_dir):
    from talegloss.books.generation_schemas import BookPlan

    c, h = story.client, story.h
    owner = c.get("/api/me", headers=h).json()["username"]
    edition = _shelf_edition(edition_dir, [["Der Schlüssel liegt im Schnee."]])
    asyncio.run(seed_books(story.ctx.settings.database_url, owner, [edition]))
    [book] = c.get("/api/books", headers=h).json()
    assert c.get(f"/api/books/{book['id']}", headers=h).json()["can_sequel"] is True
    c.put("/api/me/languages/de-DE", json={"cefr_level": "B1"}, headers=h)
    body = {"format": "short_story", "sequel_of": book["id"]}
    r = c.post("/api/books/generate", json=body, headers=h)
    assert r.status_code == 202, r.text
    assert (r.json()["book"]["language"], r.json()["book"]["level"]) == ("de-DE", "A1")
    run_all(story.ctx)
    [plan] = [k for k in story.fake.calls if k["output_format"] is BookPlan]
    assert "Der Schlüssel liegt im Schnee." in text_of(plan["messages"][0])
