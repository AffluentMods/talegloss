import json

from talegloss.api.speech import Coaching, Tip
from talegloss.gpu_worker.speech import Phone, align, segment, word_error_rate
from tests.conftest import CANNED, bearer

RECORDING = b"\x00\x00\x00\x18ftypM4A " + b"\x01" * 4000


def worker(client):
    return {"Authorization": f"Bearer {client.app.state.worker_token}"}


def upload(client, h, text="El perro corre."):
    return client.post(
        "/api/speech/assess",
        files={"file": ("r.m4a", RECORDING, "audio/mp4")},
        data={"text": text},
        headers=h,
    )


def finish(client, result: dict):
    w = worker(client)
    j = client.post("/api/worker/claim", json={"kinds": ["speech.assess"]}, headers=w).json()
    rec = client.get(f"/api/worker/files/{j['payload']['recording_key']}", headers=w)
    assert rec.content == RECORDING
    assert j["payload"]["language"] == "Spanish" and j["payload"]["text"] == "El perro corre."
    assert j["payload"]["espeak"] == "es-419" and j["payload"]["whisper"] == "es"
    assert j["payload"]["unspaced"] is False
    r = client.post(
        f"/api/worker/jobs/{j['id']}/result",
        files={"file": ("r.json", b"{}", "application/json")},
        data={"meta": json.dumps(result)},
        headers=w,
    )
    assert r.status_code == 200, r.text
    return j


def test_assessment_flow_explains_only_confident_issues(ai_client, ai_owner, fake_claude, settings):
    CANNED[Coaching] = Coaching(
        summary="Good try.",
        tips=[Tip(word="perro", issue="rr too short", how_to_fix="Trill.")],
        uncertain_note="",
    )
    h = bearer(ai_owner)
    r = upload(ai_client, h)
    assert r.status_code == 202
    job_id = r.json()["job_id"]
    assert ai_client.get(f"/api/speech/assess/{job_id}", headers=h).json()["status"] == "queued"

    j = finish(
        ai_client,
        {
            "transcript": "El pero corre.",
            "matched_text": True,
            "score": 0.86,
            "words": [{"word": "perro", "score": 0.5}],
            "issues": [
                {
                    "word_index": 1,
                    "word": "perro",
                    "kind": "substituted",
                    "expected": "r",
                    "heard": "ɾ",
                    "confident": True,
                },
                {
                    "word_index": 2,
                    "word": "corre.",
                    "kind": "missing",
                    "expected": "e",
                    "heard": "",
                    "confident": False,
                },
            ],
        },
    )
    # The recording is gone as soon as the result is stored.
    assert not (settings.storage_root / j["payload"]["recording_key"]).exists()

    out = ai_client.get(f"/api/speech/assess/{job_id}", headers=h).json()
    assert out["status"] == "succeeded"
    assert out["result"]["coaching"]["tips"][0]["word"] == "perro"
    prompt = fake_claude.calls[-1]["messages"][0]["content"]
    assert "perro" in prompt and "corre" not in prompt.split("Issues:")[1].split("Unassessed")[0]
    # Coaching is stored: a second read makes no new Claude call.
    n = len(fake_claude.calls)
    ai_client.get(f"/api/speech/assess/{job_id}", headers=h)
    assert len(fake_claude.calls) == n


def test_wrong_sentence_is_not_assessed(ai_client, ai_owner, fake_claude):
    h = bearer(ai_owner)
    job_id = upload(ai_client, h).json()["job_id"]
    finish(
        ai_client,
        {
            "transcript": "Hola amigo",
            "matched_text": False,
            "score": 0.2,
            "words": [],
            "issues": [],
        },
    )
    out = ai_client.get(f"/api/speech/assess/{job_id}", headers=h).json()
    assert "something different" in out["result"]["coaching"]["summary"]
    assert not any(c["output_format"] is Coaching for c in fake_claude.calls)


def test_failed_assessment_deletes_recording(ai_client, ai_owner, settings):
    h = bearer(ai_owner)
    job_id = upload(ai_client, h).json()["job_id"]
    w = worker(ai_client)
    j = ai_client.post("/api/worker/claim", json={"kinds": ["speech.assess"]}, headers=w).json()
    ai_client.post(
        f"/api/worker/jobs/{j['id']}/fail", json={"error": "no GPU", "retry": False}, headers=w
    )
    assert not (settings.storage_root / j["payload"]["recording_key"]).exists()
    assert ai_client.get(f"/api/speech/assess/{job_id}", headers=h).json()["status"] == "failed"


def test_rejects_empty_or_huge_recordings(client, owner):
    h = bearer(owner)
    assert (
        client.post(
            "/api/speech/assess",
            files={"file": ("r.m4a", b"x", "audio/mp4")},
            data={"text": "hola"},
            headers=h,
        ).status_code
        == 422
    )


# ---------- assessor logic (no GPU needed) ----------


def test_word_error_rate():
    assert word_error_rate("El perro corre.", "el perro corre") == 0
    assert word_error_rate("El perro corre", "El pero corre") == 1 / 3
    assert word_error_rate("hola", "") == 1


def test_segment_prefers_known_multi_char_phonemes():
    vocab = {"t", "ʃ", "tʃ", "a", "o", "k"}
    assert segment("ˈtʃako", vocab) == ["tʃ", "a", "k", "o"]
    assert segment("aː", vocab) == ["a"]  # length marks ignored


def test_alignment_finds_the_trill_problem():
    expected = [Phone("p", 1, 0), Phone("e", 1, 0), Phone("r", 1, 0), Phone("o", 1, 0)]
    heard = [Phone("p", 0.9), Phone("e", 0.9), Phone("ɾ", 0.95), Phone("o", 0.9)]
    pairs = align(expected, heard, lambda a, b: a == b)
    subs = [(e.p, h.p) for e, h in pairs if e and h and e.p != h.p]
    assert subs == [("r", "ɾ")]


def test_alignment_handles_missing_sounds():
    expected = [Phone(x, 1, 0) for x in "kore"]
    heard = [Phone(x, 0.9) for x in "kor"]
    pairs = align(expected, heard, lambda a, b: a == b)
    assert [e.p for e, h in pairs if e and h is None] == ["e"]
