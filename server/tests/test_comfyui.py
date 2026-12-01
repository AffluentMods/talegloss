import io
import json

import httpx
import pytest
from PIL import Image

from talegloss.providers.image import ImageGenerationError, ImageRequest
from talegloss.providers.image.comfyui import ComfyUIImageProvider, build_graph, load_workflow


def _png(w=64, h=48, color=(10, 20, 30)) -> bytes:
    buf = io.BytesIO()
    Image.new("RGB", (w, h), color).save(buf, "PNG")
    return buf.getvalue()


def _jpeg() -> bytes:
    buf = io.BytesIO()
    Image.new("RGB", (8, 8)).save(buf, "JPEG")
    return buf.getvalue()


def test_shipped_workflow_loads():
    graph = load_workflow()
    assert any(n["class_type"] == "TextEncodeQwenImage21" for n in graph.values())


def test_build_graph_fills_prompt_size_seed():
    tpl = load_workflow()
    g = build_graph(tpl, ImageRequest("a fox", width=1150, height=870, seed=2**32 + 5), [])
    assert g["5"]["inputs"]["prompt"] == "a fox"
    assert (g["6"]["inputs"]["width"], g["6"]["inputs"]["height"]) == (1152, 864)
    assert g["11"]["inputs"]["noise_seed"] == 5
    assert "vae" not in g["5"]["inputs"]
    assert tpl["5"]["inputs"]["prompt"] == ""  # template untouched


def test_build_graph_wires_references():
    g = build_graph(load_workflow(), ImageRequest("p", 512, 512, 1), ["talegloss/a.png", "b.png"])
    enc = g["5"]["inputs"]
    assert enc["vae"] == ["4", 0]
    loaders = {enc["images.image_1"][0], enc["images.image_2"][0]}
    assert {g[n]["inputs"]["image"] for n in loaders} == {"talegloss/a.png", "b.png"}
    assert all(g[n]["class_type"] == "LoadImage" for n in loaders)


def test_build_graph_limits_references():
    with pytest.raises(ValueError):
        build_graph(load_workflow(), ImageRequest("p", 512, 512, 1), ["x.png"] * 17)


class FakeComfy:
    """Just enough of ComfyUI's HTTP API for the provider."""

    def __init__(self, fail_with: str | None = None, pending_polls: int = 1):
        self.fail_with = fail_with
        self.pending_polls = pending_polls
        self.uploads: list[str] = []
        self.queued: list[dict] = []

    def __call__(self, request: httpx.Request) -> httpx.Response:
        path = request.url.path
        if path == "/upload/image":
            body = request.content.decode("latin-1")
            name = body.split('filename="')[1].split('"')[0]
            self.uploads.append(name)
            body = {"name": name, "subfolder": "talegloss", "type": "input"}
            return httpx.Response(200, json=body)
        if path == "/prompt":
            self.queued.append(json.loads(request.content)["prompt"])
            return httpx.Response(200, json={"prompt_id": "p1", "number": 0})
        if path == "/history/p1":
            if self.pending_polls:
                self.pending_polls -= 1
                return httpx.Response(200, json={})
            if self.fail_with:
                status = {
                    "status_str": "error",
                    "completed": False,
                    "messages": [
                        [
                            "execution_error",
                            {
                                "node_type": "KSampler",
                                "node_id": "7",
                                "exception_message": self.fail_with,
                            },
                        ]
                    ],
                }
                return httpx.Response(200, json={"p1": {"status": status, "outputs": {}}})
            out = {
                "9": {"images": [{"filename": "x.png", "subfolder": "talegloss", "type": "output"}]}
            }
            status = {"status_str": "success", "completed": True, "messages": []}
            return httpx.Response(200, json={"p1": {"status": status, "outputs": out}})
        if path == "/view":
            return httpx.Response(200, content=_png(96, 72))
        return httpx.Response(404)


def _provider(fake: FakeComfy) -> ComfyUIImageProvider:
    client = httpx.AsyncClient(transport=httpx.MockTransport(fake))
    return ComfyUIImageProvider("http://comfy", client=client, poll_seconds=0, timeout_seconds=5)


async def test_generate_end_to_end_with_references():
    fake = FakeComfy()
    p = _provider(fake)
    ref = _png()
    res = await p.generate(ImageRequest("p", 96, 72, 3, reference_images=(ref, ref, _jpeg())))
    assert (res.width, res.height, res.provider_job_id) == (96, 72, "p1")
    assert len(set(fake.uploads)) == 2  # identical references share one upload name
    enc = fake.queued[0]["5"]["inputs"]
    assert enc["images.image_3"]
    await p.aclose()


async def test_generate_reports_comfy_errors():
    p = _provider(FakeComfy(fail_with="CUDA out of memory"))
    with pytest.raises(ImageGenerationError, match="CUDA out of memory"):
        await p.generate(ImageRequest("p", 64, 64, 1))
    await p.aclose()


async def test_generate_reports_unreachable_server():
    def refuse(request: httpx.Request) -> httpx.Response:
        raise httpx.ConnectError("refused")

    p = ComfyUIImageProvider(
        "http://comfy", client=httpx.AsyncClient(transport=httpx.MockTransport(refuse))
    )
    with pytest.raises(ImageGenerationError, match="cannot reach ComfyUI"):
        await p.generate(ImageRequest("p", 64, 64, 1))
    await p.aclose()
