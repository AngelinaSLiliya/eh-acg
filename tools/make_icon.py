"""Regenerate the launcher icons from branding/icon-source.png.

Requires Pillow (``pip install Pillow``). Run from the project root or anywhere:

    python tools/make_icon.py

History / why this configuration:
    1.0.3 used a transparent adaptive background -> some launchers (MIUI) render
    it as solid black. 1.0.4 switched to legacy PNG icons -> MIUI showed them
    smaller than other apps. 1.0.5 uses an **adaptive icon with an opaque pink
    gradient background** that is completely covered by the supplied rounded
    badge artwork, so MIUI sizes it like every other adaptive icon and there is
    no transparent/black region left:

      * background layer: ``drawable/ic_launcher_background.xml`` (opaque pink
        gradient, #FC72A8 top -> #F04688 bottom, sampled from the badge edges);
      * foreground layer: ``mipmap-*/ic_launcher_foreground.png`` - the badge
        scaled to **cover** the 72dp visible viewport of the 108dp adaptive
        canvas (height 72dp, width ~75.2dp, so ~1.6dp is cropped from each
        side), centred; the artwork's transparent corners reveal the matching
        pink background. This fills the whole launcher mask (no small icon);
      * no ``monochrome`` layer: the colorful badge should not be replaced by a
        themed silhouette on Android 13+.

    Legacy PNGs are still generated as a fallback for anything that ignores the
    adaptive XML (minSdk 26 normally uses the adaptive icon):

      * ``mipmap-*/ic_launcher.png``: source cropped to a centred square
        (1175x1125 -> 1125x1125);
      * ``mipmap-*/ic_launcher_round.png``: the same square with a circular
        alpha mask.

    ``branding/alternate-transparent-illustration.png`` is the 1.0.3 transparent
    character artwork, kept for reference only and not used for the icon.
"""
from pathlib import Path

from PIL import Image, ImageChops, ImageDraw

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'branding' / 'icon-source.png'
RES = ROOT / 'app' / 'src' / 'main' / 'res'
# Legacy launcher icon sizes (px) per density.
DENSITIES = {'mdpi': 48, 'hdpi': 72, 'xhdpi': 96, 'xxhdpi': 144, 'xxxhdpi': 192}
# Adaptive foreground canvas: 108dp per density (4x for xxxhdpi).
FOREGROUND_DENSITIES = {'mdpi': 108, 'hdpi': 162, 'xhdpi': 216, 'xxhdpi': 324, 'xxxhdpi': 432}
CANVAS_DP = 108
VISIBLE_DP = 72


def foreground(source: Image.Image, canvas_px: int) -> Image.Image:
    """Badge scaled to cover the 72dp viewport, centred on the 108dp canvas."""
    art_h = round(canvas_px * VISIBLE_DP / CANVAS_DP)
    art_w = round(art_h * source.width / source.height)
    art = source.resize((art_w, art_h), Image.LANCZOS)
    layer = Image.new('RGBA', (canvas_px, canvas_px), (0, 0, 0, 0))
    layer.alpha_composite(art, ((canvas_px - art_w) // 2, (canvas_px - art_h) // 2))
    return layer


def square_source(source: Image.Image) -> Image.Image:
    side = min(source.width, source.height)
    left = (source.width - side) // 2
    top = (source.height - side) // 2
    return source.crop((left, top, left + side, top + side))


def round_icon(square: Image.Image, size: int) -> Image.Image:
    art = square.resize((size, size), Image.LANCZOS)
    # Supersampled circular alpha mask for clean antialiased edges.
    ss = 4
    mask = Image.new('L', (size * ss, size * ss), 0)
    ImageDraw.Draw(mask).ellipse((0, 0, size * ss - 1, size * ss - 1), fill=255)
    mask = mask.resize((size, size), Image.LANCZOS)
    art.putalpha(ImageChops.multiply(art.getchannel('A'), mask))
    return art


def main() -> None:
    source = Image.open(SRC).convert('RGBA')
    square = square_source(source)
    for name, size in DENSITIES.items():
        folder = RES / f'mipmap-{name}'
        folder.mkdir(parents=True, exist_ok=True)
        square.resize((size, size), Image.LANCZOS).save(folder / 'ic_launcher.png', optimize=True)
        round_icon(square, size).save(folder / 'ic_launcher_round.png', optimize=True)
        print(f'wrote {name} legacy ic_launcher.png / ic_launcher_round.png ({size}x{size})')
    for name, size in FOREGROUND_DENSITIES.items():
        folder = RES / f'mipmap-{name}'
        folder.mkdir(parents=True, exist_ok=True)
        path = folder / 'ic_launcher_foreground.png'
        foreground(source, size).save(path, optimize=True)
        print(f'wrote {path.relative_to(ROOT)} ({size}x{size})')


if __name__ == '__main__':
    main()
