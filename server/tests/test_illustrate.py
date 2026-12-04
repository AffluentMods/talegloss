import io

from PIL import Image

from talegloss.books.illustrate import reference_prompt
from tests.test_generate import PLAN, run_all, story  # noqa: F401  (fixture)


def png(color=(30, 120, 200)) -> bytes:
    buf = io.BytesIO()
    Image.new("RGB", (64, 48), color).save(buf, "PNG")
    return buf.getvalue()


def worker_headers(client) -> dict:
    return {"Authorization": f"Bearer {client.app.state.worker_token}"}


def test_worker_endpoints_require_the_token(story):
    c = story.client
    assert c.post("/api/worker/claim", json={}).status_code == 401
    assert (
        c.post("/api/worker/claim", json={}, headers={"Authorization": "Bearer nope"}).status_code
        == 401
    )
    assert (
        c.post("/api/worker/claim", json={}, headers=worker_headers(c)).status_code == 204
    )  # nothing queued


def test_illustrated_book_flow(story):
    c, h, w = story.client, story.h, worker_headers(story.client)
    r = c.post("/api/books/generate", json={"format": "short_story", "illustrate": True}, headers=h)
    book_id = r.json()["book"]["id"]
    run_all(story.ctx)  # plan, chapter, gloss, and book.illustrations (queues GPU jobs)

    claimed = []
    while True:
        job = c.post("/api/worker/claim", json={"worker": "test"}, headers=w)
        if job.status_code == 204:
            break
        j = job.json()
        claimed.append(j)
        if j["payload"]["purpose"] in ("cover", "scene"):
            # References were generated first, so the worker receives them.
            assert [x["name"] for x in j["references"]] == ["Lupita"]
            ref = c.get(j["references"][0]["url"], headers=w)
            assert ref.status_code == 200 and ref.content[:4] == b"RIFF"
        assert c.post(
            f"/api/worker/jobs/{j['id']}/progress", json={"progress": 0.5}, headers=w
        ).json() == {"continue": True}
        up = c.post(
            f"/api/worker/jobs/{j['id']}/result",
            files={"file": ("x.png", png(), "image/png")},
            data={"meta": '{"seconds": 4.2}'},
            headers=w,
        )
        assert up.status_code == 200, up.text

    assert [j["payload"]["purpose"] for j in claimed] == ["reference", "cover", "scene"]
    assert "four legs" not in claimed[0]["payload"]["prompt"]  # Lupita is a person

    book = c.get(f"/api/books/{book_id}", headers=h).json()
    assert book["has_cover"] and book["has_illustrations"]
    paras = c.get(f"/api/books/{book_id}/chapters/0", headers=h).json()["content"]["paragraphs"]
    assert [p["kind"] for p in paras] == ["text", "image", "text"]  # after paragraph 0, as planned
    assert paras[2]["sentences"][0]["id"] == "c0p1s0"  # sentence ids unchanged by the insert
    img = paras[1]["image_key"].split("/", 2)[2]
    assert c.get(f"/api/books/{book_id}/files/{img}", headers=h).status_code == 200
    # Reference images are for the worker only.
    assert (
        c.get(f"/api/worker/files/books/{book_id}/images/c0-0.webp", headers=w).status_code == 404
    )


def test_worker_failure_retries_then_gives_up(story):
    c, h, w = story.client, story.h, worker_headers(story.client)
    c.post("/api/books/generate", json={"format": "short_story", "illustrate": True}, headers=h)
    run_all(story.ctx)
    j = c.post("/api/worker/claim", json={}, headers=w).json()
    r = c.post(
        f"/api/worker/jobs/{j['id']}/fail",
        json={"error": "CUDA out of memory", "retry": False},
        headers=w,
    )
    assert r.json() == {"status": "failed"}
    # A finished job cannot be reported on again.
    assert (
        c.post(f"/api/worker/jobs/{j['id']}/progress", json={"progress": 1}, headers=w).status_code
        == 409
    )


def test_undecodable_result_is_rejected(story):
    c, h, w = story.client, story.h, worker_headers(story.client)
    c.post("/api/books/generate", json={"format": "short_story", "illustrate": True}, headers=h)
    run_all(story.ctx)
    j = c.post("/api/worker/claim", json={}, headers=w).json()
    r = c.post(
        f"/api/worker/jobs/{j['id']}/result",
        files={"file": ("x.png", b"not an image", "image/png")},
        headers=w,
    )
    assert r.status_code == 422


def test_animal_references_use_natural_stance():
    plan = PLAN.model_copy(deep=True)
    plan.characters[0].role = "the fox"
    plan.characters[0].appearance = "a small red fox with a blue bandana"
    assert "four legs" in reference_prompt(plan, "Lupita")


def test_illustrations_off_queues_no_gpu_work(story):
    c, h, w = story.client, story.h, worker_headers(story.client)
    c.post("/api/books/generate", json={"format": "short_story", "illustrate": False}, headers=h)
    run_all(story.ctx)
    assert c.post("/api/worker/claim", json={}, headers=w).status_code == 204


def test_character_slugs_are_distinct_in_every_script():
    from talegloss.books.illustrate import slug

    assert slug("José") == "jose"  # Latin names keep the old readable key
    assert slug("Lupita") == "lupita"
    names = ["さくら", "はると", "민준", "서연", "小明", "小红", "Анна", "Борис"]
    keys = {slug(n) for n in names}
    assert len(keys) == len(names)
    assert all(k.startswith("character-") for k in keys)
    assert slug("さくら") == slug("さくら")  # stable across calls and restarts


def test_cover_path_follows_the_stored_key():
    import uuid as _uuid

    from talegloss.api.books import _cover_path
    from talegloss.db.models import Book

    bid = _uuid.uuid4()
    assert _cover_path(Book(id=bid, cover_key=f"books/{bid}/cover-4821.webp")) == "cover-4821.webp"
    assert _cover_path(Book(id=bid, cover_key=f"books/{bid}/cover.webp")) == "cover.webp"
    assert _cover_path(Book(id=bid, cover_key=None)) is None
    assert _cover_path(Book(id=bid, cover_key="books/other/cover.webp")) is None
