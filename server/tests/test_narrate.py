import base64
import json

from tests.test_generate import run_all, story  # noqa: F401  (fixture)
from tests.test_illustrate import worker_headers


def _book(story, **extra):
    r = story.client.post(
        "/api/books/generate",
        json={"format": "short_story", "illustrate": False, **extra},
        headers=story.h,
    )
    run_all(story.ctx)
    return r.json()["book"]["id"]


def _finish_tts_job(c, w, segments_offset=0.0):
    job = c.post("/api/worker/claim", json={"kinds": ["tts.chapter"]}, headers=w)
    assert job.status_code == 200, job.text
    j = job.json()
    segs = [
        {"id": s["id"], "start": segments_offset + i * 2.0, "end": segments_offset + i * 2.0 + 1.5}
        for i, s in enumerate(j["payload"]["segments"])
    ]
    new_refs = {
        k: base64.b64encode(b"RIFF fake wav").decode()
        for k, v in j["payload"]["voices"].items()
        if "reference" not in v
    }
    meta = {"format": "m4a", "duration": len(segs) * 2.0, "segments": segs, "references": new_refs}
    r = c.post(
        f"/api/worker/jobs/{j['id']}/result",
        files={"file": ("c.m4a", b"fake audio", "application/octet-stream")},
        data={"meta": json.dumps(meta)},
        headers=w,
    )
    assert r.status_code == 200, r.text
    return j


def test_narrator_only(story):
    c, h, w = story.client, story.h, worker_headers(story.client)
    book_id = _book(story)
    narrators = c.get("/api/narrators", headers=h).json()
    assert {n["id"] for n in narrators if n["language"] == "es-MX"} == {"lucia", "mateo"}

    assert (
        c.post(f"/api/books/{book_id}/narrate", json={"narrator": "mateo"}, headers=h).status_code
        == 202
    )
    run_all(story.ctx)  # narration.plan -> tts.chapter on the GPU queue
    j = _finish_tts_job(c, w)
    assert set(j["payload"]["voices"]) == {"narrator-mateo"}
    assert j["payload"]["language"] == "Spanish"
    assert j["payload"]["segments"][0] == {
        "id": "c0p0s0",
        "text": "Lupita sale de casa.",
        "voice": "narrator-mateo",
        "paragraph_start": True,
    }

    book = c.get(f"/api/books/{book_id}", headers=h).json()
    assert book["has_audio"] is True
    audio = c.get(f"/api/books/{book_id}/chapters/0", headers=h).json()["audio"]
    assert audio["segments"][1] == {"id": "c0p0s1", "start": 2.0, "end": 3.5}
    assert c.get(audio["url"], headers=h).content == b"fake audio"


def test_dialogue_mode_gives_characters_their_own_voice_and_reuses_references(story):
    c, h, w = story.client, story.h, worker_headers(story.client)
    book_id = _book(story)
    c.post(f"/api/books/{book_id}/narrate", json={"mode": "dialogue"}, headers=h)
    run_all(story.ctx)
    j = _finish_tts_job(c, w)
    voices = j["payload"]["voices"]
    assert set(voices) == {"narrator-lucia", "char-lupita"}
    assert "8 years old" in voices["char-lupita"]["instruct"]
    by_voice = {s["text"]: s["voice"] for s in j["payload"]["segments"]}
    assert by_voice["Lupita sale de casa."] == "narrator-lucia"
    assert any(v == "char-lupita" for v in by_voice.values())

    # Another narrator, same characters: the characters keep the voices they were given.
    body = {"mode": "dialogue", "narrator": "mateo"}
    c.post(f"/api/books/{book_id}/narrate", json=body, headers=h)
    run_all(story.ctx)
    j2 = c.post("/api/worker/claim", json={"kinds": ["tts.chapter"]}, headers=w).json()
    assert "reference" not in j2["payload"]["voices"]["narrator-mateo"]
    ref = c.get(j2["payload"]["voices"]["char-lupita"]["reference"], headers=w)
    assert ref.status_code == 200 and ref.content == b"RIFF fake wav"


def test_book_created_with_narration_narrates_each_chapter(story):
    c, w = story.client, worker_headers(story.client)
    _book(story, narrate=True)
    j = c.post("/api/worker/claim", json={"kinds": ["tts.chapter"]}, headers=w)
    assert j.status_code == 200
    assert j.json()["payload"]["mode"] == "dialogue"


def test_narrate_rejects_unknown_voice(story):
    book_id = _book(story)
    r = story.client.post(
        f"/api/books/{book_id}/narrate", json={"narrator": "anna"}, headers=story.h
    )
    assert r.status_code == 422  # German narrator for a Spanish book
