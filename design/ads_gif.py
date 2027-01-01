# -*- coding: utf-8 -*-
"""Slideshow GIF from the four story ads — for WhatsApp status / stories."""
import os
from PIL import Image

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ADS = os.path.join(ROOT, "deliverables", "ads")
NAMES = ["01_mustahaqat_story.png", "02_ghiyab_story.png",
         "03_kashf_story.png", "04_bayanat_story.png"]


def main():
    frames = []
    for n in NAMES:
        im = Image.open(os.path.join(ADS, n)).convert("RGB").resize((540, 960), Image.LANCZOS)
        frames.append(im.convert("P", palette=Image.ADAPTIVE, colors=128))
    out = os.path.join(ADS, "اعلان_متتابع.gif")
    frames[0].save(out, save_all=True, append_images=frames[1:], duration=1800,
                   loop=0, optimize=True, disposal=2)
    print(out, round(os.path.getsize(out) / 1e6, 2), "MB")


if __name__ == "__main__":
    main()
