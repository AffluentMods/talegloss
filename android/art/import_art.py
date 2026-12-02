"""Turns generated artwork into app resources.

    python android/art/import_art.py <folder with PNG or JPG files>

Name each file after its slot (see README.md): mascot_wave.png, flame.png, tab_learn.png,
logo.png ... Unknown names are skipped with a note. For every picture this:

1. removes the flat background (generate art on a plain single-colour background; the colour is
   read from the corners), and erases a small watermark in the bottom-right corner if there is one;
2. trims the empty margin and centres the subject in a square;
3. saves it at a sensible size as WebP in app/src/main/res/drawable-nodpi/art_<name>.webp.

`logo` becomes the launcher icon instead: the picture is fitted into the adaptive icon's safe
area and the icon's background colour is taken from the picture's own background (or --icon-bg).
"""

import argparse
import sys
from collections import deque
from pathlib import Path

from PIL import Image

RES = Path(__file__).resolve().parents[1] / "app" / "src" / "main" / "res"

MASCOT = 640  # px, the longest side after trimming
ICON = 256
SLOTS = {
    **{f"mascot_{p}": MASCOT for p in ("wave", "read", "cheer", "think", "sad", "listen", "talk", "write", "sleep")},
    "flame": ICON,
    "star": ICON,
    **{f"tab_{t}": ICON for t in ("home", "library", "learn", "notebook", "translate")},
    **{f"scene_{s}": ICON for s in ("free", "restaurant", "shopping", "travel", "work", "friends", "dating")},
}
ALIASES = {"tab_today": "tab_home", "mascot_happy": "mascot_cheer", "mascot_celebrate": "mascot_cheer"}


def close(a, b, tol):
    return abs(a[0] - b[0]) <= tol and abs(a[1] - b[1]) <= tol and abs(a[2] - b[2]) <= tol


def remove_background(im: Image.Image, tol: int = 46) -> tuple[Image.Image, tuple[int, int, int]]:
    """Clears the flat backdrop by flooding in from the edges. Returns the image and the colour."""
    im = im.convert("RGBA")
    w, h = im.size
    px = im.load()
    corners = [px[0, 0], px[w - 1, 0], px[0, h - 1], px[w - 1, h - 1]]
    if all(c[3] < 10 for c in corners):
        return im, (255, 255, 255)  # already transparent
    bg = tuple(sorted(c[i] for c in corners)[1] for i in range(3))  # median-ish of the corners
    seen = bytearray(w * h)
    queue = deque()
    for x in range(w):
        queue.append((x, 0))
        queue.append((x, h - 1))
    for y in range(h):
        queue.append((0, y))
        queue.append((w - 1, y))
    while queue:
        x, y = queue.popleft()
        i = y * w + x
        if seen[i]:
            continue
        seen[i] = 1
        p = px[x, y]
        if p[3] > 10 and not close(p, bg, tol):
            continue
        px[x, y] = (p[0], p[1], p[2], 0)
        if x > 0:
            queue.append((x - 1, y))
        if x < w - 1:
            queue.append((x + 1, y))
        if y > 0:
            queue.append((x, y - 1))
        if y < h - 1:
            queue.append((x, y + 1))
    # Pockets of backdrop the flood can't reach (between an arm and the body, inside a notebook's
    # rings) are cleared too, but only when they are the backdrop colour itself.
    for y in range(h):
        for x in range(w):
            p = px[x, y]
            if p[3] and close(p, bg, tol):
                px[x, y] = (p[0], p[1], p[2], 0)
    # Soften the cut edge: pixels next to cleared ones that are still close to the backdrop.
    for y in range(1, h - 1):
        for x in range(1, w - 1):
            p = px[x, y]
            if p[3] and close(p, bg, tol * 2) and (
                px[x - 1, y][3] == 0 or px[x + 1, y][3] == 0 or px[x, y - 1][3] == 0 or px[x, y + 1][3] == 0
            ):
                px[x, y] = (p[0], p[1], p[2], 90)
    despill(im, bg)
    return im, bg


def despill(im: Image.Image, bg: tuple[int, int, int]) -> None:
    """Takes the backdrop's tint out of anti-aliased edge pixels (green fringes on a green screen).

    Only the backdrop's dominant channel is limited, and only where it stands out over the other
    two, so the subject's own colours are left alone.
    """
    main = max(range(3), key=lambda i: bg[i])
    if bg[main] < 150 or bg[main] - sorted(bg)[1] < 80:
        return  # not a saturated key colour (white or grey backdrops need no despill)
    others = [i for i in range(3) if i != main]
    px = im.load()
    w, h = im.size
    for y in range(h):
        for x in range(w):
            p = list(px[x, y])
            if not p[3]:
                continue
            cap = max(p[others[0]], p[others[1]]) + 10
            if p[main] > cap:
                p[main] = cap
                px[x, y] = tuple(p)


def erase_corner_mark(im: Image.Image) -> Image.Image:
    """Removes a small watermark in the bottom-right corner when it is separate from the subject."""
    w, h = im.size
    box = (int(w * 0.88), int(h * 0.88), w, h)
    alpha = im.getchannel("A")
    if alpha.crop(box).getbbox() is None:
        return im
    # Separate from the subject only if a clear band runs along the box's top and left edges.
    band_top = alpha.crop((box[0] - 4, box[1] - 4, w, box[1])).getbbox()
    band_left = alpha.crop((box[0] - 4, box[1] - 4, box[0], h)).getbbox()
    if band_top is None and band_left is None:
        im.paste((0, 0, 0, 0), box)
    return im


def square(im: Image.Image, size: int, fill: float = 0.94) -> Image.Image:
    """Trims the margin and centres the subject in a transparent square."""
    bbox = im.getchannel("A").getbbox()
    if bbox:
        im = im.crop(bbox)
    scale = size * fill / max(im.size)
    im = im.resize((max(1, round(im.width * scale)), max(1, round(im.height * scale))), Image.LANCZOS)
    out = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    out.paste(im, ((size - im.width) // 2, (size - im.height) // 2), im)
    return out


def fit_safe_circle(im: Image.Image, size: int) -> Image.Image:
    """Centres the subject so its whole box fits inside the adaptive icon's safe circle.

    Adaptive icons are 108dp and launchers may mask them to a 66dp circle, so the subject's
    diagonal (not just its width) has to fit in 66/108 of the canvas, with a little margin.
    """
    bbox = im.getchannel("A").getbbox()
    if bbox:
        im = im.crop(bbox)
    diagonal = (im.width**2 + im.height**2) ** 0.5
    scale = size * (66 / 108) * 0.96 / diagonal
    im = im.resize((max(1, round(im.width * scale)), max(1, round(im.height * scale))), Image.LANCZOS)
    out = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    out.paste(im, ((size - im.width) // 2, (size - im.height) // 2), im)
    return out


def import_logo(src: Path, icon_bg: str | None) -> None:
    im, bg = remove_background(Image.open(src))
    im = erase_corner_mark(im)
    fg = fit_safe_circle(im, 432)
    out = RES / "drawable-nodpi"
    out.mkdir(parents=True, exist_ok=True)
    fg.save(out / "ic_launcher_art.webp", "WEBP", quality=95, method=6)
    colour = icon_bg or "#%02X%02X%02X" % bg
    (RES / "mipmap-anydpi-v26" / "ic_launcher.xml").write_text(
        '<?xml version="1.0" encoding="utf-8"?>\n'
        '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n'
        '    <background android:drawable="@color/icon_art_ground" />\n'
        '    <foreground android:drawable="@drawable/ic_launcher_art" />\n'
        '    <monochrome android:drawable="@drawable/ic_launcher_monochrome" />\n'
        "</adaptive-icon>\n",
        encoding="utf-8",
        newline="\n",
    )
    (RES / "values" / "icon_art.xml").write_text(
        '<?xml version="1.0" encoding="utf-8"?>\n<resources>\n'
        f'    <color name="icon_art_ground">{colour}</color>\n</resources>\n',
        encoding="utf-8",
        newline="\n",
    )
    print(f"  logo -> launcher icon (background {colour})")


def main() -> None:
    ap = argparse.ArgumentParser(description="Import generated artwork into the app")
    ap.add_argument("folder", type=Path)
    ap.add_argument("--icon-bg", help="Launcher icon background colour, e.g. #FFE4EC")
    ap.add_argument("--keep-background", action="store_true", help="Don't remove backgrounds")
    args = ap.parse_args()
    files = sorted(p for p in args.folder.iterdir() if p.suffix.lower() in (".png", ".jpg", ".jpeg", ".webp"))
    if not files:
        sys.exit(f"No pictures in {args.folder}")
    out = RES / "drawable-nodpi"
    out.mkdir(parents=True, exist_ok=True)
    done = []
    for f in files:
        name = f.stem.lower().replace("-", "_").replace(" ", "_")
        name = ALIASES.get(name, name)
        if name == "logo":
            import_logo(f, args.icon_bg)
            done.append(name)
            continue
        if name not in SLOTS:
            print(f"  skipped {f.name}: no slot called '{name}' (see README.md)")
            continue
        im = Image.open(f)
        if args.keep_background:
            im = im.convert("RGBA")
        else:
            im, _ = remove_background(im)
            im = erase_corner_mark(im)
        square(im, SLOTS[name]).save(out / f"art_{name}.webp", "WEBP", quality=92, method=6)
        done.append(name)
        print(f"  {f.name} -> art_{name}.webp")
    missing = [s for s in SLOTS if s not in done and not (out / f"art_{s}.webp").exists()]
    print(f"\n{len(done)} imported. Still empty: {', '.join(missing) if missing else 'none'}")


if __name__ == "__main__":
    main()
