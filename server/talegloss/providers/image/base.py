"""Image provider interface. ComfyUI is the real implementation; the mock is for tests."""

from dataclasses import dataclass, field
from typing import Protocol


class ImageGenerationError(RuntimeError):
    pass


@dataclass(frozen=True)
class ImageRequest:
    prompt: str
    width: int
    height: int
    seed: int
    negative_prompt: str = ""
    # Encoded PNG or JPEG bytes. Used to keep characters consistent across scenes.
    reference_images: tuple[bytes, ...] = field(default_factory=tuple)


@dataclass(frozen=True)
class ImageResult:
    data: bytes  # PNG bytes as produced by the generator
    width: int
    height: int
    seed: int
    seconds: float
    provider_job_id: str | None = None


class ImageProvider(Protocol):
    async def generate(self, request: ImageRequest) -> ImageResult: ...
