"""Milestone 0 spike: can Qwen Image 2.1 keep characters consistent from reference images?

Generates one reference portrait per character, then the same four story scenes twice:
once with the references passed to the encoder, once without (the control). Same seeds,
same prompts, so the only difference is the references. Writes a contact sheet.

    uv run python scripts/spike_character_consistency.py --out <folder>
"""

import argparse
import asyncio
import json
import time
from pathlib import Path

from PIL import Image, ImageDraw

from talegloss.providers.image import ImageRequest
from talegloss.providers.image.comfyui import ComfyUIImageProvider

STYLE = (
    "Children's storybook illustration, soft gouache and colored pencil, clean readable "
    "silhouettes, simple uncluttered background, warm muted palette, gentle lighting. "
    "No text, no letters, no captions, no watermark."
)

CHARACTERS = {
    "lupita": (
        "Lupita, an 8-year-old Mexican girl with warm brown skin, round face, big dark eyes, "
        "thick black hair in two braids tied with red ribbons, wearing a mustard-yellow "
        "knitted sweater, a dark green skirt, white socks and red sneakers"
    ),
    "canelo": (
        "Canelo, a small red fox with a bright orange coat, white chest and white tail tip, "
        "black legs, large pointed ears and a blue bandana around his neck"
    ),
}

SCENES = [
    (
        "01_meet",
        "Lupita kneels in fresh snow at the edge of a pine forest and holds out a "
        "piece of bread to Canelo, who sniffs it curiously.",
    ),
    (
        "02_jump",
        "Canelo leaps high over a snowdrift while Lupita laughs and claps behind him, "
        "pine trees and a small adobe house in the distance.",
    ),
    (
        "03_kitchen",
        "Inside a cozy Mexican kitchen with a clay pot on the stove, Lupita sits at "
        "a wooden table drinking hot chocolate while Canelo naps on a woven rug.",
    ),
    (
        "04_market",
        "Lupita walks through a colorful outdoor market with papel picado overhead, "
        "Canelo trotting beside her, both looking at a fruit stand.",
    ),
]

W, H = 1152, 864


def portrait_prompt(desc: str) -> str:
    return (
        f"Full-body character reference of {desc}. Standing, facing the viewer, neutral pose, "
        f"centered, plain off-white background, no other characters. {STYLE}"
    )


def scene_prompt(text: str, with_refs: bool) -> str:
    cast = " ".join(f"{desc}." for desc in CHARACTERS.values())
    lead = (
        "Keep Lupita and Canelo exactly as they look in the reference images. " if with_refs else ""
    )
    return f"{lead}{text} Characters: {cast} {STYLE}"


def contact_sheet(rows: list[tuple[str, list[Path]]], out: Path, thumb_w: int = 384) -> None:
    thumb_h = int(thumb_w * H / W)
    label_w = 140
    cols = max(len(paths) for _, paths in rows)
    sheet = Image.new("RGB", (label_w + cols * thumb_w, len(rows) * thumb_h), "white")
    draw = ImageDraw.Draw(sheet)
    for r, (label, paths) in enumerate(rows):
        draw.text((8, r * thumb_h + thumb_h // 2), label, fill="black")
        for c, p in enumerate(paths):
            with Image.open(p) as im:
                im.thumbnail((thumb_w, thumb_h))
                sheet.paste(im, (label_w + c * thumb_w, r * thumb_h))
    sheet.save(out, quality=88)


async def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--out", type=Path, required=True)
    ap.add_argument("--comfy", default="http://127.0.0.1:8188")
    ap.add_argument("--seed", type=int, default=20261201)
    args = ap.parse_args()
    args.out.mkdir(parents=True, exist_ok=True)

    provider = ComfyUIImageProvider(args.comfy)
    log: list[dict] = []
    try:
        stats = await provider.system_stats()
        print("ComfyUI", stats.get("system", {}).get("comfyui_version"))

        refs: dict[str, bytes] = {}
        ref_paths: list[Path] = []
        for i, (name, desc) in enumerate(CHARACTERS.items()):
            res = await provider.generate(
                ImageRequest(
                    prompt=portrait_prompt(desc), width=864, height=1152, seed=args.seed + i
                )
            )
            path = args.out / f"ref_{name}.png"
            path.write_bytes(res.data)
            refs[name] = res.data
            ref_paths.append(path)
            log.append({"image": path.name, "seconds": round(res.seconds, 1)})
            print(f"{path.name}: {res.seconds:.1f}s")

        rows: list[tuple[str, list[Path]]] = [("references", ref_paths)]
        for with_refs in (True, False):
            paths = []
            for j, (slug, text) in enumerate(SCENES):
                started = time.monotonic()
                res = await provider.generate(
                    ImageRequest(
                        prompt=scene_prompt(text, with_refs),
                        width=W,
                        height=H,
                        seed=args.seed + 100 + j,
                        reference_images=tuple(refs.values()) if with_refs else (),
                    )
                )
                tag = "refs" if with_refs else "norefs"
                path = args.out / f"scene_{slug}_{tag}.png"
                path.write_bytes(res.data)
                paths.append(path)
                secs = time.monotonic() - started
                log.append({"image": path.name, "seconds": round(secs, 1)})
                print(f"{path.name}: {secs:.1f}s")
            rows.append(("with refs" if with_refs else "no refs", paths))

        contact_sheet(rows, args.out / "contact_sheet.jpg")
        (args.out / "timings.json").write_text(json.dumps(log, indent=2), encoding="utf-8")
        print("contact sheet:", args.out / "contact_sheet.jpg")
    finally:
        await provider.aclose()


if __name__ == "__main__":
    asyncio.run(main())
