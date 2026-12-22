"""GPU worker: runs on the PC with the graphics card, next to ComfyUI.

It only makes outbound HTTPS requests to the TaleGloss server: claim a job, fetch reference
images, run the job locally, upload the result. ComfyUI stays on localhost.

    uv run python -m talegloss.gpu_worker
Settings come from %APPDATA%\\TaleGloss\\gpu-worker.env (or ~/.config/talegloss/gpu-worker.env):
    SERVER=https://talegloss.home.lan
    TOKEN=<contents of .gpu_worker_token on the server>
    CA=C:\\path\\to\\rootCA.crt            (optional, for a private certificate authority)
    CLIENT_CERT=C:\\path\\to\\client.crt   (optional, for mTLS; or env TALEGLOSS_CLIENT_CERT)
    CLIENT_KEY=C:\\path\\to\\client.key    (optional, for mTLS; or env TALEGLOSS_CLIENT_KEY)
    COMFYUI=http://127.0.0.1:8188          (optional)
"""

import argparse
import asyncio
import json
import logging
import os
import platform
import signal
import ssl
import threading
import time
from collections.abc import AsyncIterator, Mapping
from contextlib import asynccontextmanager
from pathlib import Path

import httpx

from talegloss.gpu_worker.tts import NarrationStopped
from talegloss.providers.image import ImageGenerationError, ImageRequest
from talegloss.providers.image.comfyui import ComfyUIImageProvider

log = logging.getLogger("talegloss.gpu_worker")

HEARTBEAT_SECONDS = 30.0
UPLOAD_WAITS = (5.0, 20.0, 60.0)


def config_path() -> Path:
    base = os.environ.get("APPDATA")
    return (
        Path(base) / "TaleGloss" / "gpu-worker.env"
        if base
        else Path.home() / ".config" / "talegloss" / "gpu-worker.env"
    )


def load_config(path: Path) -> dict[str, str]:
    values: dict[str, str] = {}
    if path.is_file():
        for line in path.read_text(encoding="utf-8").splitlines():
            line = line.strip()
            if line and not line.startswith("#") and "=" in line:
                k, v = line.split("=", 1)
                values[k.strip().upper()] = v.strip().strip('"')
    return values


def resolve_tls_config(
    *,
    ca: str | None = None,
    client_cert: str | None = None,
    client_key: str | None = None,
    cfg: Mapping[str, str] | None = None,
    env: Mapping[str, str] | None = None,
) -> tuple[str | None, str | None, str | None]:
    """Resolve optional CA and mTLS client cert/key paths (CLI > env > config file)."""
    cfg_map = cfg or {}
    env_map = os.environ if env is None else env
    resolved_ca = (ca or env_map.get("TALEGLOSS_CA") or cfg_map.get("CA") or "").strip() or None
    resolved_cert = (
        client_cert
        or env_map.get("TALEGLOSS_CLIENT_CERT")
        or cfg_map.get("CLIENT_CERT")
        or cfg_map.get("TALEGLOSS_CLIENT_CERT")
        or ""
    ).strip() or None
    resolved_key = (
        client_key
        or env_map.get("TALEGLOSS_CLIENT_KEY")
        or cfg_map.get("CLIENT_KEY")
        or cfg_map.get("TALEGLOSS_CLIENT_KEY")
        or ""
    ).strip() or None
    return resolved_ca, resolved_cert, resolved_key


def build_ssl_context(
    ca: str | None,
    client_cert: str | None = None,
    client_key: str | None = None,
) -> ssl.SSLContext:
    """Build an SSLContext using an explicit CA or the OS trust store, with optional mTLS."""
    if client_key and not client_cert:
        raise ValueError("CLIENT_KEY / TALEGLOSS_CLIENT_KEY requires CLIENT_CERT / TALEGLOSS_CLIENT_CERT.")
    if client_cert and not Path(client_cert).is_file():
        raise FileNotFoundError(f"Client certificate file not found: {client_cert}")
    if client_key and not Path(client_key).is_file():
        raise FileNotFoundError("Client key file not found.")

    if ca:
        ctx = ssl.create_default_context(cafile=ca)
    else:
        import truststore

        ctx = truststore.SSLContext(ssl.PROTOCOL_TLS_CLIENT)

    if client_cert:
        ctx.load_cert_chain(certfile=client_cert, keyfile=client_key)
        log.info("client certificate authentication enabled")
    return ctx


class Worker:
    def __init__(
        self,
        server: str,
        token: str,
        ca: str | None,
        comfy: str,
        idle: float,
        client_cert: str | None = None,
        client_key: str | None = None,
    ) -> None:
        self.server = server.rstrip("/")
        self.idle = idle
        # Without an explicit CA file, trust what the operating system trusts (a home CA installed
        # in Windows works without extra setup). Optional client_cert/client_key enable mTLS.
        verify = build_ssl_context(ca, client_cert=client_cert, client_key=client_key)
        self.http = httpx.AsyncClient(
            base_url=self.server,
            headers={"Authorization": f"Bearer {token}", "User-Agent": "TaleGloss-GPU-Worker/0.1"},
            verify=verify,
            timeout=httpx.Timeout(60, connect=10),
        )
        self.images = ComfyUIImageProvider(comfy)
        self.name = f"{platform.node()} gpu worker"
        self.stop = asyncio.Event()
        self.state: dict = {"progress": 0.05, "message": ""}  # of the job being run
        self.comfy_url = comfy.rstrip("/")
        from talegloss.gpu_worker import tts

        self.tts_available = tts.available()
        self.narrator = tts.Narrator() if self.tts_available else None
        from talegloss.gpu_worker import speech

        self.assessor = speech.Assessor() if speech.available() else None
        self.kinds = (
            ["image.generate"]
            + (["tts.chapter"] if self.tts_available else [])
            + (["speech.assess"] if self.assessor else [])
        )
        log.info("job kinds: %s", ", ".join(self.kinds))

    async def close(self) -> None:
        await self.http.aclose()
        await self.images.aclose()

    async def comfy_ready(self) -> bool:
        try:
            await self.images.system_stats()
            return True
        except Exception:
            return False

    async def claim(self, kinds: list[str]) -> dict | None:
        r = await self.http.post("/api/worker/claim", json={"kinds": kinds, "worker": self.name})
        if r.status_code == 204:
            return None
        r.raise_for_status()
        return r.json()

    async def report_progress(self, job_id: str, progress: float, message: str) -> bool:
        try:
            r = await self.http.post(
                f"/api/worker/jobs/{job_id}/progress",
                json={"progress": progress, "message": message},
            )
            if r.status_code >= 500:
                return True  # the server is restarting; that is no reason to throw work away
            return r.status_code == 200 and r.json().get("continue", True)
        except httpx.HTTPError:
            return True

    @asynccontextmanager
    async def reporting(self, job_id: str) -> AsyncIterator[threading.Event]:
        """Tells the server every half minute that this job is alive, so a long chapter isn't
        handed to someone else. The event is set when the job was cancelled."""
        cancelled = threading.Event()
        state = self.state = {"progress": 0.05, "message": ""}

        async def beat() -> None:
            while not cancelled.is_set():
                if not await self.report_progress(job_id, state["progress"], state["message"]):
                    cancelled.set()
                await asyncio.sleep(HEARTBEAT_SECONDS)

        task = asyncio.create_task(beat())
        try:
            yield cancelled
        finally:
            task.cancel()
            await asyncio.gather(task, return_exceptions=True)

    async def upload(self, job_id: str, files: list, meta: dict, seconds: float) -> None:
        """Sends a result. What took minutes to make isn't thrown away over a dropped connection."""
        for wait in (*UPLOAD_WAITS, None):
            try:
                r = await self.http.post(
                    f"/api/worker/jobs/{job_id}/result",
                    files=files,
                    data={"meta": json.dumps(meta)},
                    timeout=seconds,
                )
                if r.status_code not in (502, 503, 504) or wait is None:
                    r.raise_for_status()
                    return
                problem = f"HTTP {r.status_code}"
            except httpx.TransportError as e:
                if wait is None:
                    raise
                problem = str(e) or type(e).__name__
            log.warning("upload of job %s failed (%s), trying again", job_id, problem)
            await asyncio.sleep(wait)

    async def fail(self, job_id: str, error: str, retry: bool = True) -> None:
        try:
            await self.http.post(
                f"/api/worker/jobs/{job_id}/fail", json={"error": error[:3900], "retry": retry}
            )
        except httpx.HTTPError:
            log.exception("could not report failure for %s", job_id)

    async def free_comfy_memory(self) -> None:
        """Asks ComfyUI to unload its models so the TTS models fit on the card."""
        try:
            async with httpx.AsyncClient(timeout=30) as c:
                await c.post(
                    f"{self.comfy_url}/free", json={"unload_models": True, "free_memory": True}
                )
        except httpx.HTTPError:
            pass

    async def run_tts(self, job: dict, cancelled: threading.Event) -> None:
        p = job["payload"]
        refs: dict[str, bytes] = {}
        for v in p["voices"].values():
            if v.get("reference"):
                r = await self.http.get(v["reference"])
                r.raise_for_status()
                refs[v["reference"]] = r.content
        self.state["message"] = f"narrating chapter {p['chapter_index'] + 1}"
        await self.free_comfy_memory()
        started = time.monotonic()
        try:
            audio = await asyncio.to_thread(
                self.narrator.narrate,
                p["language"],
                p["voices"],
                p["segments"],
                refs.__getitem__,
                cancelled.is_set,
            )
        finally:
            self.narrator.unload()  # give the card back to ComfyUI
        meta = {
            "format": audio.format,
            "duration": audio.duration,
            "segments": audio.segments,
            "seconds": round(time.monotonic() - started, 1),
        }
        files = [("file", (f"chapter.{audio.format}", audio.data, "application/octet-stream"))]
        files += [("voice", (f"{k}.wav", clip, "audio/wav")) for k, clip in audio.references.items()]
        await self.upload(job["id"], files, meta, seconds=300)
        log.info(
            "job %s narration: %.0fs of audio in %.0fs", job["id"], audio.duration, meta["seconds"]
        )

    async def run_speech(self, job: dict) -> None:
        p = job["payload"]
        r = await self.http.get(f"/api/worker/files/{p['recording_key']}")
        r.raise_for_status()
        self.state["message"] = "listening"
        await self.free_comfy_memory()
        started = time.monotonic()
        try:
            result = await asyncio.to_thread(
                self.assessor.assess,
                r.content,
                p["text"],
                p["language"],
                p.get("espeak"),
                p.get("whisper"),
                bool(p.get("unspaced")),
            )
        finally:
            self.assessor.unload()
        result["seconds"] = round(time.monotonic() - started, 1)
        await self.upload(
            job["id"], [("file", ("result.json", b"{}", "application/json"))], result, seconds=60
        )
        log.info(
            "job %s assessed: score %s in %.1fs", job["id"], result.get("score"), result["seconds"]
        )

    async def run_image(self, job: dict, cancelled: threading.Event) -> None:
        p = job["payload"]
        refs = []
        for ref in job.get("references", []):
            r = await self.http.get(ref["url"])
            if r.status_code == 200:
                refs.append(r.content)
        self.state["message"] = f"drawing ({p.get('purpose')})"
        if cancelled.is_set() or not await self.report_progress(job["id"], 0.1, self.state["message"]):
            await self.fail(job["id"], "cancelled", retry=False)
            return
        started = time.monotonic()
        result = await self.images.generate(
            ImageRequest(
                prompt=p["prompt"],
                width=int(p["width"]),
                height=int(p["height"]),
                seed=int(p["seed"]),
                reference_images=tuple(refs),
            )
        )
        meta = {"seconds": round(time.monotonic() - started, 1), "seed": result.seed}
        await self.upload(
            job["id"], [("file", ("image.png", result.data, "image/png"))], meta, seconds=120
        )
        log.info("job %s %s done in %.1fs", job["id"], p.get("purpose"), meta["seconds"])

    async def loop(self) -> None:
        log.info("GPU worker for %s started", self.server)
        waiting_for_comfy = False
        while not self.stop.is_set():
            # Image jobs need ComfyUI; narration and speech don't. Claim only what can run now.
            kinds = list(self.kinds)
            if not await self.comfy_ready():
                kinds.remove("image.generate")
                if not waiting_for_comfy:
                    log.warning("ComfyUI is not reachable; image jobs wait until it is")
                    waiting_for_comfy = True
                if not kinds:
                    await self._sleep(30)
                    continue
            else:
                waiting_for_comfy = False
            try:
                job = await self.claim(kinds)
            except httpx.HTTPStatusError as e:
                log.error(
                    "server refused the claim: %s %s", e.response.status_code, e.response.text[:200]
                )
                await self._sleep(60)
                continue
            except httpx.HTTPError as e:
                log.warning("server unreachable: %s", e)
                await self._sleep(30)
                continue
            if job is None:
                await self._sleep(self.idle)
                continue
            try:
                async with self.reporting(job["id"]) as cancelled:
                    if job["kind"] == "image.generate":
                        await self.run_image(job, cancelled)
                    elif job["kind"] == "tts.chapter" and self.narrator is not None:
                        await self.run_tts(job, cancelled)
                    elif job["kind"] == "speech.assess" and self.assessor is not None:
                        await self.run_speech(job)
                    else:
                        await self.fail(job["id"], f"this worker cannot run {job['kind']}")
            except NarrationStopped:
                log.info("job %s was cancelled", job["id"])
                await self.fail(job["id"], "cancelled", retry=False)
            except ImageGenerationError as e:
                log.error("job %s failed: %s", job["id"], e)
                await self.fail(job["id"], str(e))
            except Exception as e:
                log.exception("job %s crashed", job["id"])
                await self.fail(job["id"], f"{type(e).__name__}: {e}")

    async def _sleep(self, seconds: float) -> None:
        try:
            await asyncio.wait_for(self.stop.wait(), timeout=seconds)
        except TimeoutError:
            pass


async def main() -> None:
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")
    logging.getLogger("httpx").setLevel(logging.WARNING)  # one line per poll is noise
    ap = argparse.ArgumentParser(description="TaleGloss GPU worker")
    ap.add_argument("--config", type=Path, default=config_path())
    ap.add_argument("--server")
    ap.add_argument("--token")
    ap.add_argument("--ca")
    ap.add_argument("--client-cert", dest="client_cert")
    ap.add_argument("--client-key", dest="client_key")
    ap.add_argument("--comfy")
    ap.add_argument("--idle", type=float, default=5.0, help="seconds between polls when idle")
    args = ap.parse_args()
    cfg = load_config(args.config)
    server = args.server or cfg.get("SERVER")
    token = args.token or cfg.get("TOKEN")
    if not server or not token:
        raise SystemExit(f"Set SERVER and TOKEN in {args.config} (or pass --server and --token).")
    ca, client_cert, client_key = resolve_tls_config(
        ca=args.ca,
        client_cert=args.client_cert,
        client_key=args.client_key,
        cfg=cfg,
    )
    worker = Worker(
        server,
        token,
        ca,
        args.comfy or cfg.get("COMFYUI", "http://127.0.0.1:8188"),
        args.idle,
        client_cert=client_cert,
        client_key=client_key,
    )
    loop = asyncio.get_running_loop()
    for sig in (signal.SIGINT, signal.SIGTERM):
        try:
            loop.add_signal_handler(sig, worker.stop.set)
        except NotImplementedError:
            signal.signal(sig, lambda *_: worker.stop.set())
    try:
        await worker.loop()
    finally:
        await worker.close()


if __name__ == "__main__":
    asyncio.run(main())
