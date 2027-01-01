# -*- coding: utf-8 -*-
import os, sys
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import ar as AR
from PIL import Image, ImageDraw
import screens as SC

SRC = "design/screens"
OUT = "deliverables/design/pairs"
FULL = "deliverables/design/screens"
BG = (244, 247, 245)
INK = (14, 23, 32)
MUT = (104, 117, 127)
GREEN = (14, 159, 110)


def cap(d, xy, t, size, color, anchor="center"):
    AR.draw(d._image, xy, t, size, color, anchor)


def pair(name, night, day, pw=660, pad=26, head=96):
    w = pw * 2 + pad * 3
    h = int(pw * 2340 / 1080) + head + 84
    im = Image.new("RGB", (w, h), BG)
    d = ImageDraw.Draw(im)
    label = name.split("_", 1)[1].replace("_", " ") if name[:2].isdigit() else name
    cap(d, (w / 2, 20), label, 46, INK)
    for i, (src, lbl) in enumerate([(night, "الوضع الليلي"), (day, "الوضع النهاري")]):
        s = Image.open(src)
        s = s.resize((pw, int(s.height * pw / s.width)), Image.LANCZOS)
        x = pad + (0 if i == 0 else pw + pad)
        im.paste(s, (x, head))
        d.rectangle([x, head, x + s.width - 1, head + s.height - 1], outline=(214, 222, 218))
        cap(d, (x + pw / 2, head + s.height + 14), lbl, 27, GREEN if i else MUT)
    return im


if __name__ == "__main__":
    os.makedirs(OUT, exist_ok=True)
    os.makedirs(FULL, exist_ok=True)
    files = []
    for i, (name, _) in enumerate(SC.SCREENS, start=1):
        n = f"{SRC}/{name}_night.png"
        d = f"{SRC}/{name}_day.png"
        p = pair(name, n, d)
        p.save(f"{OUT}/{name}.png")
        files.append(f"{OUT}/{name}.png")
        # full-resolution originals, one file per theme, never downscaled
        for src, tag in ((n, "night"), (d, "day")):
            base = os.path.basename(src).replace("_night", "").replace("_day", "")
            stem = os.path.splitext(base)[0]
            Image.open(src).save(f"{FULL}/{stem}_{tag}.png")
    print("pairs", len(files), "full", len(os.listdir(FULL)))
