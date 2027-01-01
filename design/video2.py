# -*- coding: utf-8 -*-
"""TikTok-style vertical ad: full-bleed screen punch-ins, fast cuts,
word-by-word captions on a dark pill, tap ripple, end card.

Output: deliverables/ads/فيديو_تيك_توك.mp4
"""
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import av
from PIL import Image, ImageDraw

import ads
from ads import D, GREEN, GREEN_D, MUTED, NAVY, WHITE, play_badge, tx, tw

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "deliverables", "design", "screens")
OUT = os.path.join(ROOT, "deliverables", "ads")
W, H = 720, 1280
FPS = 30
CAP_Y = 1010

# (screen, centre-y fraction, visible width fraction, words, seconds, highlighted word index)
SCENES = [
    ("01_الرئيسية_night.png", 0.13, 0.95, ["راتبك…"], 1.4, 0),
    ("01_الرئيسية_night.png", 0.34, 0.95, ["وين", "راح؟"], 1.4, 1),
    ("03_تسجيل_عملية_night.png", 0.22, 0.95, ["سجّل", "العملية", "في", "ثانية"], 1.6, 0),
    ("02_العمليات_night.png", 0.26, 0.95, ["كل", "ريال", "موثَّق"], 1.5, 2),
    ("05_الدوام_والورديات_night.png", 0.26, 0.95, ["الغياب", "باليومية"], 1.5, 1),
    ("17_معاينة_التقرير_night.png", 0.30, 0.95, ["كشف", "جاهز", "للطباعة"], 1.6, 2),
    ("09_النسخ_الاحتياطي_night.png", 0.24, 0.95, ["نسخة", "بضغطة"], 1.4, 1),
]


def load(name):
    return Image.open(os.path.join(SRC, name)).convert("RGB")


def crop(im, cy, scale, zoom):
    """Right-anchored 9:16 window (RTL screens keep their content on the right)."""
    w, h = im.size
    cw = int(w * scale / zoom)
    ch = int(cw * H / W)
    x0 = max(0, w - cw)
    y0 = int(cy * h - ch / 2)
    y0 = max(0, min(h - ch, y0))
    return im.crop((x0, y0, x0 + cw, y0 + ch)).resize((W, H), Image.LANCZOS)


def scrim(img):
    g = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    d = ImageDraw.Draw(g)
    for i in range(200):
        d.line([(0, i), (W, i)], fill=(7, 12, 18, round(150 * (1 - i / 200) ** 1.2)))
    for i in range(380):
        d.line([(0, H - 380 + i), (W, H - 380 + i)],
               fill=(7, 12, 18, round(220 * (i / 380) ** 1.2)))
    base = img.convert("RGBA")
    base.alpha_composite(g)
    return base.convert("RGB")


def caption(img, words, shown, hi):
    size = 82
    def width_at(sz):
        return sum(tw(w, sz) for w in words) + 20 * (len(words) - 1)
    while size > 44 and width_at(size) > W - 90:
        size -= 2
    total = width_at(size)
    x_right = (W + total) / 2
    layer = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    ImageDraw.Draw(layer).rounded_rectangle(
        [x_right - total - 28, CAP_Y - 20, x_right + 28, CAP_Y + size * 1.32],
        radius=28, fill=(7, 12, 18, 175))
    base = img.convert("RGBA")
    base.alpha_composite(layer)
    img.paste(base.convert("RGB"), (0, 0))

    x = x_right
    for i, w in enumerate(words):
        if i < shown:
            col = GREEN if i == hi else WHITE
            for dx, dy in ((-3, 0), (3, 0), (0, -3), (0, 3)):
                tx(img, (x + dx, CAP_Y + dy), w, size, "#000000")
            tx(img, (x, CAP_Y), w, size, col)
        x -= tw(w, size) + 20


def ripple(img, p):
    cx, cy = W * 0.50, H * 0.42
    r = 24 + 34 * (p % 1.0)
    a = int(210 * (1 - (p % 1.0)))
    layer = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    d.ellipse([cx - r, cy - r, cx + r, cy + r], outline=(255, 255, 255, a), width=6)
    d.ellipse([cx - 11, cy - 11, cx + 11, cy + 11], fill=(255, 255, 255, min(210, a + 60)))
    base = img.convert("RGBA")
    base.alpha_composite(layer)
    return base.convert("RGB")


def end_frame():
    img = Image.new("RGB", (W, H), NAVY)
    d = ImageDraw.Draw(img)
    for i in range(H):
        t = i / H
        d.line([(0, i), (W, i)],
               fill=(round(14 + 6 * (1 - t)), round(32 - 17 * t), round(49 - 32 * t)))
    D(img).rr([W / 2 - 84, 392, W / 2 + 84, 560], r=34, fill=GREEN)
    D(img).rr([W / 2 - 58, 420, W / 2 + 58, 532], r=12, fill=WHITE)
    D(img).line([(W / 2 - 32, 476), (W / 2 - 9, 502), (W / 2 + 25, 452)], fill=GREEN_D, w=12)
    tx(img, (W / 2, 612), "حساب العامل الذكي", 48, WHITE, "center")
    tx(img, (W / 2, 688), "سجّل كل ريال… واطبع كشفك", 32, MUTED, "center")
    D(img).rr([120, 784, W - 120, 872], r=26, fill=GREEN)
    tx(img, (W / 2, 806), "حمّله مجاناً الآن", 42, NAVY, "center")
    play_badge(img, W / 2 - 128, 910, w=256, h=78)
    tx(img, (W / 2, 1024), "مجاني · بدون إنترنت · بدون تسجيل", 25, MUTED, "center")
    return img


def main():
    ads.K = 1
    cache = {n: load(n) for n in {s[0] for s in SCENES}}

    container = av.open(os.path.join(OUT, "فيديو_تيك_توك.mp4"), mode="w")
    st = container.add_stream("libx264", rate=FPS)
    st.width, st.height = W, H
    st.pix_fmt = "yuv420p"
    st.options = {"crf": "23", "preset": "medium", "movflags": "+faststart"}

    def push(img):
        f = av.VideoFrame(W, H, "rgb24")
        f.planes[0].update(img.tobytes())
        for pkt in st.encode(f):
            container.mux(pkt)

    end_dur = 2.4
    total = sum(s[4] for s in SCENES) + end_dur
    acc = 0.0
    for name, cy, scale, words, dur, hi in SCENES:
        n = int(dur * FPS)
        for i in range(n):
            p = i / n
            frame = scrim(crop(cache[name], cy, scale, 1.0 + 0.06 * p))
            shown = max(1, int(1 + p * (len(words) + 0.6)))
            caption(frame, words, shown, hi)
            if name.startswith("03"):
                frame = ripple(frame, p * 2)
            push(frame)
        acc += dur
    n = int(end_dur * FPS)
    for i in range(n):
        push(end_frame())

    for pkt in st.encode():
        container.mux(pkt)
    container.close()
    p = os.path.join(OUT, "فيديو_تيك_توك.mp4")
    print(p, "%.1fs" % total, round(os.path.getsize(p) / 1e6, 2), "MB")


if __name__ == "__main__":
    main()
