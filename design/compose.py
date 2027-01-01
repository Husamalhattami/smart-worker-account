# -*- coding: utf-8 -*-
"""Compose the poster images."""
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import ar as AR
from PIL import Image, ImageDraw

OUT = "design/out"
GD = "google_drive"


def load_shot(t):
    for f in os.listdir(GD):
        if f.endswith(".jpg") and f"_{t}" in f.replace(" ", ""):
            return Image.open(os.path.join(GD, f))
    return None


def frame(im, w=620):
    r = w / im.width
    return im.resize((w, int(im.height * r)), Image.LANCZOS)


def poster(path, w, h, bg):
    im = Image.new("RGB", (w, h), bg)
    return im, ImageDraw.Draw(im)


def caption(d, xy, t, size, color, anchor="ma"):
    AR.draw(d._image, xy, t, size, color, anchor)


# ---------------- before / after ----------------
def before_after():
    bg = "#F2F4F3"
    im, d = poster("", 1660, 1800, bg)
    caption(d, (1660 / 2, 40), "الشاشة الرئيسية: ما هو الآن، وما أقترحه", 54, "#0E1720", "center")
    caption(d, (1660 / 2, 112), "نفس البيانات، نفس المنطق — لكن بعين واحدة ونظام واحد", 30, "#6B7785", "center")

    before = load_shot("١٨٥٠٠١")
    b = frame(before.crop((0, 0, 1080, 2340)), 640)
    im.paste(b, (80, 220))
    caption(d, (80 + 320, 220 + b.height + 26), "الحالي", 40, "#C0392B", "center")
    caption(d, (80 + 320, 220 + b.height + 74), "أربع لغات لونية، أرقام بلا فواصل، إشارة سالب معكوسة", 24, "#6B7785", "center")

    after = Image.open(f"{OUT}/main_night.png")
    a = frame(after, 640)
    im.paste(a, (940, 220))
    caption(d, (940 + 320, 220 + a.height + 26), "المقترح", 40, "#0E9F6E", "center")
    caption(d, (940 + 320, 220 + a.height + 74), "لون واحد، رقم واحد بصيغة واحدة، زر واحد أساسي", 24, "#6B7785", "center")
    im.save(f"{OUT}/03_before_after.png")
    return im


# ---------------- one dialog for every type ----------------
def dialog_poster():
    im, d = poster("", 1990, 1180, "#F2F4F3")
    caption(d, (1990 / 2, 34), "نافذة واحدة لكل العمليات", 54, "#0E1720", "center")
    caption(d, (1990 / 2, 104), "اليوم: لكل نوع لون وزر مختلف. المقترح: إطار واحد، واللون للعلامة فقط",
            28, "#6B7785", "center")

    shots = [("١٨٥١١٢", "سحبية"), ("١٨٥١١٦", "صرفة"), ("١٨٥١٢٥", "غياب")]
    x = 60
    for t, lbl in shots:
        s = load_shot(t)
        crop = s.crop((0, 250, 1080, 1620))
        c = frame(crop, 400)
        im.paste(c, (x, 200))
        caption(d, (x + 200, 200 + c.height + 16), lbl, 32, "#C0392B", "center")
        x += 450

    arrow = 60
    d.line([1420, 620, 1500, 620], fill="#0E1720", width=4)
    d.polygon([(1505, 620), (1485, 608), (1485, 632)], fill="#0E1720")

    aft = Image.open(f"{OUT}/sheet_night.png")
    a = frame(aft, 400)
    im.paste(a, (1530, 200))
    caption(d, (1530 + 200, 200 + a.height + 16), "المقترح: إطار واحد", 32, "#0E9F6E", "center")
    im.save(f"{OUT}/04_dialog_unified.png")
    return im


if __name__ == "__main__":
    before_after()
    dialog_poster()
    print("ok")
