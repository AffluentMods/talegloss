"""ComfyUI image provider.

Talks to a local ComfyUI server through its HTTP API:
  POST /upload/image   reference images
  POST /prompt         queue a workflow graph
  GET  /history/{id}   poll until the run finishes or fails
  GET  /view           download the saved image

Workflows are ComfyUI "API format" exports. Nodes are located by title, following the
convention of the existing local workflows:
  POSITIVE  the TextEncodeQwenImage21 node (prompt, negative_prompt, reference images)
  SIZE      the node with width/height inputs
  SEED      the node with a seed or noise_seed input
"""

import asyncio
import copy
import hashlib
import io
import json
import time
import uuid
from pathlib import Path
from typing import Any

import httpx
from PIL import Image

from talegloss.providers.image.base import ImageGenerationError, ImageRequest, ImageResult

WORKFLOW_DIR = Path(__file__).resolve().parents[3] / "comfy_workflows"
DEFAULT_WORKFLOW = WORKFLOW_DIR / "qwen_image_2_1_turbo.json"
MAX_REFERENCES = 16
UPLOAD_SUBFOLDER = "talegloss"

Graph = dict[str, dict[str, Any]]


def load_workflow(path: Path = DEFAULT_WORKFLOW) -> Graph:
    graph = json.loads(path.read_text(encoding="utf-8"))
    if not isinstance(graph, dict) or not all(
        isinstance(n, dict) and "class_type" in n for n in graph.values()
    ):
        raise ValueError(f"{path} is not a ComfyUI API-format workflow")
    return graph


def _titled(graph: Graph, title: str) -> list[str]:
    return [
        nid
        for nid, node in graph.items()
        if str(node.get("_meta", {}).get("title", "")).strip().upper() == title
    ]


def _one(graph: Graph, title: str) -> str:
    ids = _titled(graph, title)
    if len(ids) != 1:
        raise ValueError(f"workflow needs exactly one node titled {title}, found {len(ids)}")
    return ids[0]


def _of_class(graph: Graph, class_type: str) -> list[str]:
    return [nid for nid, node in graph.items() if node["class_type"] == class_type]


def round_to(value: int, multiple: int = 16) -> int:
    return max(multiple, int(round(value / multiple)) * multiple)


def build_graph(template: Graph, request: ImageRequest, reference_names: list[str]) -> Graph:
    """Return a copy of template filled in for this request.

    reference_names are the ComfyUI input-folder paths of already uploaded references.
    """
    if len(reference_names) > MAX_REFERENCES:
        raise ValueError(f"at most {MAX_REFERENCES} reference images are supported")

    graph = copy.deepcopy(template)
    pos = _one(graph, "POSITIVE")
    graph[pos]["inputs"]["prompt"] = request.prompt
    graph[pos]["inputs"]["negative_prompt"] = request.negative_prompt

    size = _one(graph, "SIZE")
    graph[size]["inputs"]["width"] = round_to(request.width)
    graph[size]["inputs"]["height"] = round_to(request.height)

    seed_node = graph[_one(graph, "SEED")]["inputs"]
    seed_key = "noise_seed" if "noise_seed" in seed_node else "seed"
    seed_node[seed_key] = request.seed % 2**32

    if reference_names:
        vaes = _of_class(graph, "VAELoader")
        if len(vaes) != 1:
            raise ValueError("reference images need exactly one VAELoader in the workflow")
        graph[pos]["inputs"]["vae"] = [vaes[0], 0]
        next_id = max(int(n) for n in graph if n.isdigit()) + 1
        for i, name in enumerate(reference_names, start=1):
            nid = str(next_id)
            next_id += 1
            graph[nid] = {"class_type": "LoadImage", "inputs": {"image": name}}
            graph[pos]["inputs"][f"images.image_{i}"] = [nid, 0]

    for nid in _of_class(graph, "SaveImage"):
        graph[nid]["inputs"]["filename_prefix"] = "talegloss/image"
    return graph


class ComfyUIImageProvider:
    def __init__(
        self,
        base_url: str,
        workflow: Graph | None = None,
        *,
        timeout_seconds: float = 900.0,
        poll_seconds: float = 1.0,
        client: httpx.AsyncClient | None = None,
    ) -> None:
        self._base = base_url.rstrip("/")
        self._workflow = workflow if workflow is not None else load_workflow()
        self._timeout = timeout_seconds
        self._poll = poll_seconds
        self._client = client or httpx.AsyncClient(timeout=60.0)
        self._client_id = uuid.uuid4().hex

    async def aclose(self) -> None:
        await self._client.aclose()

    async def system_stats(self) -> dict[str, Any]:
        r = await self._client.get(f"{self._base}/system_stats")
        r.raise_for_status()
        return r.json()

    async def _upload(self, data: bytes) -> str:
        # Content-addressed names: the same reference is uploaded once and reused.
        name = hashlib.sha256(data).hexdigest()[:32] + ".png"
        r = await self._client.post(
            f"{self._base}/upload/image",
            files={"image": (name, data, "image/png")},
            data={"subfolder": UPLOAD_SUBFOLDER, "type": "input", "overwrite": "true"},
        )
        if r.status_code != 200:
            raise ImageGenerationError(f"reference upload failed ({r.status_code}): {r.text[:500]}")
        body = r.json()
        sub = body.get("subfolder") or ""
        return f"{sub}/{body['name']}" if sub else body["name"]

    async def _queue(self, graph: Graph) -> str:
        r = await self._client.post(
            f"{self._base}/prompt", json={"prompt": graph, "client_id": self._client_id}
        )
        if r.status_code != 200:
            raise ImageGenerationError(
                f"ComfyUI rejected the workflow ({r.status_code}): {r.text[:2000]}"
            )
        body = r.json()
        if "prompt_id" not in body:
            raise ImageGenerationError(f"unexpected /prompt reply: {body}")
        return body["prompt_id"]

    async def _wait(self, prompt_id: str) -> dict[str, Any]:
        deadline = time.monotonic() + self._timeout
        while time.monotonic() < deadline:
            r = await self._client.get(f"{self._base}/history/{prompt_id}")
            r.raise_for_status()
            entry = r.json().get(prompt_id)
            if entry:
                status = entry.get("status", {})
                if status.get("status_str") == "error":
                    raise ImageGenerationError(_error_text(status))
                if status.get("completed", True) and entry.get("outputs"):
                    return entry
            await asyncio.sleep(self._poll)
        raise ImageGenerationError(f"ComfyUI run {prompt_id} timed out after {self._timeout:.0f}s")

    async def _download(self, image: dict[str, str]) -> bytes:
        r = await self._client.get(
            f"{self._base}/view",
            params={
                "filename": image["filename"],
                "subfolder": image.get("subfolder", ""),
                "type": image.get("type", "output"),
            },
        )
        r.raise_for_status()
        return r.content

    async def generate(self, request: ImageRequest) -> ImageResult:
        started = time.monotonic()
        try:
            names = [await self._upload(_as_png(ref)) for ref in request.reference_images]
            graph = build_graph(self._workflow, request, names)
            prompt_id = await self._queue(graph)
            entry = await self._wait(prompt_id)
        except httpx.HTTPError as e:
            raise ImageGenerationError(f"cannot reach ComfyUI at {self._base}: {e}") from e

        images = [img for out in entry["outputs"].values() for img in out.get("images", [])]
        saved = [img for img in images if img.get("type") == "output"] or images
        if not saved:
            raise ImageGenerationError(f"ComfyUI run {prompt_id} produced no image")
        data = await self._download(saved[0])

        try:
            with Image.open(io.BytesIO(data)) as im:
                im.verify()
            with Image.open(io.BytesIO(data)) as im:
                width, height = im.size
        except Exception as e:
            raise ImageGenerationError(f"ComfyUI returned an unreadable image: {e}") from e

        return ImageResult(
            data=data,
            width=width,
            height=height,
            seed=request.seed % 2**32,
            seconds=time.monotonic() - started,
            provider_job_id=prompt_id,
        )


def _as_png(data: bytes) -> bytes:
    with Image.open(io.BytesIO(data)) as im:
        if im.format == "PNG":
            return data
        buf = io.BytesIO()
        im.convert("RGB").save(buf, "PNG")
        return buf.getvalue()


def _error_text(status: dict[str, Any]) -> str:
    for kind, detail in status.get("messages", []):
        if kind == "execution_error":
            return (
                f"ComfyUI failed in node {detail.get('node_type')} "
                f"({detail.get('node_id')}): {detail.get('exception_message', '').strip()}"
            )
    return "ComfyUI reported an error"
