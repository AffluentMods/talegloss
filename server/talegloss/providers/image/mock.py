"""Mock image provider for tests and for running without a GPU.

It returns a flat grey placeholder, so mock output can never be mistaken for a real illustration.
"""

import io

from PIL import Image

from talegloss.providers.image.base import ImageRequest, ImageResult


class MockImageProvider:
    def __init__(self) -> None:
        self.requests: list[ImageRequest] = []

    async def generate(self, request: ImageRequest) -> ImageResult:
        self.requests.append(request)
        buf = io.BytesIO()
        Image.new("RGB", (request.width, request.height), (128, 128, 128)).save(buf, "PNG")
        return ImageResult(
            data=buf.getvalue(),
            width=request.width,
            height=request.height,
            seed=request.seed,
            seconds=0.0,
            provider_job_id="mock",
        )
