# -*- coding: utf-8 -*-
"""Ad video v3: 5-second branded intro (monogram, not the app icon) + fast scenes."""
import os, sys, math
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import av
from PIL import Image, ImageDraw
import ads, video2 as v2
from ads import D, GREEN, GREEN_D, MUTED, NAVY, WHITE, play_badge, tx

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, "deliverables", "ads")
W, H, FPS = v2.W, v2.H, v2.FPS


def bg():
    img = Image.new("RGB", (W, H), NAVY)
    d = ImageDraw.Draw(img)
    for i in range(H):
        t = i / H
        d.line([(0, i), (W, i)], fill=(round(12 + 8 * (1 - t)), round(30 - 16 * t), round(46 - 30 * t)))
    return img


def monogram(img, cx, cy, r, scale=1.0, col=GREEN):
    r = r * scale
    d = D(img)
    d.ell([cx - r, cy - r, cx + r, cy + r], fill=col)
    d.ell([cx - r * 0.86, cy - r * 0.86, cx + r * 0.86, cy + r * 0.86], outline=NAVY, w=max(2, int(r * 0.03)))
    tx(img, (cx, cy - r * 0.62), "ح", int(r * 1.35), NAVY, "center")


def intro_frame(p):
    """p 0..1 across 5 seconds."""
    img = bg()
    # logo pop-in
    s = min(1.0, p / 0.22) if p > 0 else 0.0
    s = 0.6 + 0.4 * (1 - (1 - s) ** 3)
    y = 420 + 40 * math.sin(min(p, 1) * math.pi * 0.5)
    monogram(img, W / 2, y, 120, scale=s)
    if p > 0.22:
        a = min(1.0, (p - 0.22) / 0.14)
        layer = Image.new("RGB", (W, H), NAVY)
        tx(layer, (W / 2, 600), "حساب العامل الذكي", 56, WHITE, "center")
        img = Image.blend(img, layer, a)
    if p > 0.40:
        a = min(1.0, (p - 0.40) / 0.14)
        layer = img.copy()
        tx(layer, (W / 2, 690), "سجّل كل ريال… واطبع كشفك", 34, MUTED, "center")
        img = Image.blend(img, layer, a)
    if p > 0.62:
        a = min(1.0, (p - 0.62) / 0.14)
        layer = img.copy()
        d = D(layer)
        d.rr([W / 2 - 130, 800, W / 2 + 130, 806], r=3, fill=GREEN_D)
        tx(layer, (W / 2, 846), "مجاني · بدون إنترنت", 28, GREEN, "center")
        img = Image.blend(img, layer, a)
    return img


def end_frame():
    img = bg()
    monogram(img, W / 2, 400, 92)
    tx(img, (W / 2, 540), "حساب العامل الذكي", 46, WHITE, "center")
    tx(img, (W / 2, 610), "سجّل كل ريال… واطبع كشفك", 30, MUTED, "center")
    D(img).rr([120, 700, W - 120, 786], r=26, fill=GREEN)
    tx(img, (W / 2, 722), "حمّله مجاناً الآن", 40, NAVY, "center")
    play_badge(img, W / 2 - 128, 826, w=256, h=78)
    tx(img, (W / 2, 940), "مجاني · بدون إنترنت · بدون تسجيل", 24, MUTED, "center")
    return img


SCENES = [
    ("01_الرئيسية_night.png", 0.34, 0.95, ["راتبك", "في", "جيبك"], 1.6, 0),
    ("03_تسجيل_عملية_night.png", 0.22, 0.95, ["سجّل", "العملية", "في", "ثانية"], 1.7, 0),
    ("05_الدوام_والورديات_night.png", 0.26, 0.95, ["الغياب", "باليومية"], 1.5, 1),
    ("17_معاينة_التقرير_night.png", 0.30, 0.95, ["اطبع", "كشفك"], 1.6, 1),
    ("09_النسخ_الاحتياطي_night.png", 0.24, 0.95, ["نسخة", "بضغطة"], 1.4, 1),
]


def main():
    ads.K = 1
    cache = {n: Image.open(os.path.join(v2.SRC, n)).convert("RGB") for n, *_ in SCENES}
    out = os.path.join(OUT, "فيديو_اعلاني_v3.mp4")
    c = av.open(out, mode="w")
    st = c.add_stream("libx264", rate=FPS)
    st.width, st.height = W, H
    st.pix_fmt = "yuv420p"
    st.options = {"crf": "22", "preset": "medium", "movflags": "+faststart"}

    def push(img):
        f = av.VideoFrame(W, H, "rgb24")
        f.planes[0].update(img.tobytes())
        for pkt in st.encode(f):
            c.mux(pkt)

    intro_dur = 5.0
    n = int(intro_dur * FPS)
    for i in range(n):
        push(intro_frame(i / n))

    for name, cy, scale, words, dur, hi in SCENES:
        n = int(dur * FPS)
        for i in range(n):
            p = i / n
            fr = v2.scrim(v2.crop(cache[name], cy, scale, 1.0 + 0.06 * p))
            v2.caption(fr, words, max(1, int(1 + p * (len(words) + 0.6))), hi)
            push(fr)

    n = int(2.6 * FPS)
    for i in range(n):
        push(end_frame())

    for pkt in st.encode():
        c.mux(pkt)
    c.close()
    total = intro_dur + sum(s[4] for s in SCENES) + 2.6
    print(out, "%.1fs" % total, round(os.path.getsize(out) / 1e6, 2), "MB")


if __name__ == "__main__":
    main()
