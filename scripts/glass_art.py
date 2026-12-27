#!/usr/bin/env python3
"""Prepare the shared Audnext Desktop v0.3 artwork for Android. Requires Pillow.

Usage: python3 scripts/glass_art.py /path/to/Audnext-Desktop/apps/assets
The generated WebP resources are checked in. Android builds need no desktop checkout.
"""
import argparse
from pathlib import Path

from PIL import Image, ImageOps

RES = Path(__file__).resolve().parents[1] / "mobile/src/main/res"
PHONE = RES / "drawable-nodpi"
WIDE = RES / "drawable-land-nodpi"


def save(image, path):
    path.parent.mkdir(exist_ok=True)
    image.save(path, "WEBP", quality=94, method=6)


def main(assets):
    for name in ("Day", "Night"):
        image = Image.open(assets / f"Glass/{name}.jpg")
        target = f"tide_{name.lower()}.webp"
        # Keep both lower folds and the diagonal crest on a tall display.
        w, h = image.size
        save(image.resize((1080, 1920), Image.Resampling.LANCZOS, box=(.14*w, 0, .86*w, h)),
             PHONE / target)
        save(image.resize((1620, 1080), Image.Resampling.LANCZOS), WIDE / target)

    # Two compositions of the same harbour. Extend the foreground below the
    # portrait scene so the lighthouse clears the keyboard and sign-in card.
    coast = ImageOps.fit(Image.open(assets / "Coast.jpg"), (1080, 1620), Image.Resampling.LANCZOS)
    phone = Image.new("RGB", (1080, 2520), "#081e2c")
    mask = Image.new("L", coast.size, 255)
    fade = Image.linear_gradient("L").transpose(Image.Transpose.FLIP_TOP_BOTTOM)
    mask.paste(fade.resize((1080, 220)), (0, 1400))
    phone.paste(coast, mask=mask)
    save(phone, PHONE / "harbor.webp")
    save(Image.open(assets / "Glass/Harbor.jpg").resize((1620, 1080), Image.Resampling.LANCZOS),
         WIDE / "harbor.webp")
    # The narrow banner uses the vertical version, keeping the ripples and
    # trees in proportion instead of stretching the foreground of a panorama.
    save(Image.open(assets / "Coast.jpg").resize((600, 756), Image.Resampling.LANCZOS),
         PHONE / "cove.webp")
    save(Image.open(assets / "Bay.jpg").resize((1240, 460), Image.Resampling.LANCZOS),
         PHONE / "lighthouse.webp")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("assets", type=Path)
    main(parser.parse_args().assets)
