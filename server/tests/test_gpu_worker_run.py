"""The program on the PC, with a pretend server and no graphics card."""

import asyncio
import json
import subprocess
import sys
import threading
from email.parser import BytesParser
from types import SimpleNamespace

import httpx
import pytest

from talegloss.gpu_worker import __main__ as gpu
from talegloss.gpu_worker.tts import ChapterAudio, NarrationStopped, Narrator

JOB = {
    "id": "j1",
    "kind": "tts.chapter",
    "payload": {
        "chapter_index": 0,
        "language": "Spanish",
        "voices": {"narrator-lucia": {"instruct": "warm"}},
        "segments": [{"id": "c0p0s0", "text": "Hola.", "voice": "narrator-lucia"}],
    },
}


@pytest.fixture
def worker(monkeypatch):
    monkeypatch.setattr(gpu, "UPLOAD_WAITS", (0.0, 0.0))
    monkeypatch.setattr(gpu, "HEARTBEAT_SECONDS", 0.01)
    w = gpu.Worker("http://server", "token", None, "http://127.0.0.1:1", 0.01)

    async def nothing():
        return None

    w.free_comfy_memory = nothing
    return w


def serve(worker, handler):
    worker.http = httpx.AsyncClient(
        base_url="http://server", transport=httpx.MockTransport(handler)
    )


def parts(request):
    head = f"Content-Type: {request.headers['content-type']}\r\n\r\n".encode()
    message = BytesParser().parsebytes(head + request.content)
    return [
        (
            p.get_param("name", header="content-disposition"),
            p.get_filename(),
            p.get_payload(decode=True),
        )
        for p in message.get_payload()
    ]


def test_voice_clips_are_sent_as_files_and_a_dropped_upload_is_repeated(worker):
    clip = b"RIFF" + b"x" * 2_000_000
    audio = ChapterAudio(b"sound", "m4a", 1.0, [{"id": "c0p0s0"}], {"narrator-lucia": clip})
    worker.narrator = SimpleNamespace(narrate=lambda *a: audio, unload=lambda: None)
    uploads = []

    def server(request):
        if request.url.path.endswith("/progress"):
            return httpx.Response(200, json={"continue": True})
        uploads.append(parts(request))
        if len(uploads) == 1:
            raise httpx.ConnectError("gone")
        return httpx.Response(502 if len(uploads) == 2 else 200, json={})

    serve(worker, server)
    asyncio.run(worker.run_tts(JOB, threading.Event()))
    assert len(uploads) == 3
    sent = {(name, file): data for name, file, data in uploads[-1]}
    assert sent["voice", "narrator-lucia.wav"] == clip
    assert sent["file", "chapter.m4a"] == b"sound"
    assert len(sent["meta", None]) < 1000 and json.loads(sent["meta", None])["segments"]


def test_a_cancelled_narration_stops(worker):
    def narrate(language, voices, segments, fetch, stop):
        for _ in range(500):
            if stop():
                raise NarrationStopped
            threading.Event().wait(0.01)
        raise AssertionError("never told to stop")

    worker.narrator = SimpleNamespace(narrate=narrate, unload=lambda: None)
    serve(worker, lambda r: httpx.Response(200, json={"continue": False}))

    async def go():
        async with worker.reporting("j1") as cancelled:
            await worker.run_tts(JOB, cancelled)

    with pytest.raises(NarrationStopped):
        asyncio.run(go())


def test_a_restarting_server_does_not_cancel_the_work(worker):
    serve(worker, lambda r: httpx.Response(503))
    assert asyncio.run(worker.report_progress("j1", 0.5, "")) is True
    serve(worker, lambda r: httpx.Response(409))
    assert asyncio.run(worker.report_progress("j1", 0.5, "")) is False


def test_a_chapter_without_text_is_refused_before_loading_anything():
    with pytest.raises(ValueError, match="no text"):
        Narrator().narrate("Spanish", {}, [], lambda url: b"")


def test_a_pc_that_only_draws_needs_no_numpy():
    code = (
        "import sys; sys.modules['numpy'] = None\n"
        "from talegloss.gpu_worker import tts\n"
        "assert tts.available() is False"
    )
    assert subprocess.run([sys.executable, "-c", code]).returncode == 0
