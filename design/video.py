# -*- coding: utf-8 -*-
"""Render a vertical ad video (720x1280, mp4) from the app design cards.

Cards are drawn once with the same visual language as design/ads.py, then the
video adds slow zoom, cross-fades and a closing call to action.

Output: deliverables/ads/فيديو_اعلاني.mp4
"""
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import av
from PIL import Image, ImageDraw

import ads
from ads import (D, GREEN, GREEN_D, MUTED, NAVY, NAVY2, WHITE, glow, paste_round,
                 play_badge, shot, tx, tw, vgrad)

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
OUT = os.path.join(ROOT, "deliverables", "ads")
CW, CH = 1080, 1920
OW, OH = 720, 1280
FPS = 30


def base_card():
    ads.K = 2
    img = vgrad(CW * 2, CH * 2, NAVY2, NAVY).convert("RGBA")
    glow(img, (CW - 120, 240), 380, GREEN, 44, 170)
    glow(img, (140, CH - 260), 420, "#1E6FA8", 34, 190)
    return img


def brand(img):
    d = D(img)
    M = 72
    d.rr([CW - M - 58, 62, CW - M, 120], r=17, fill=GREEN)
    d.rr([CW - M - 53, 74, CW - M - 5, 108], r=5, fill=WHITE)
    d.line([(CW - M - 47, 91), (CW - M - 37, 101), (CW - M - 15, 80)], fill=GREEN_D, w=5)
    tx(img, (CW - M - 74, 74), "حساب العامل الذكي", 32, WHITE)


def text_card(head_parts, sub, tiny=None):
    img = base_card()
    brand(img)
    d = D(img)
    y = 620
    for line in head_parts:
        x = CW - 72
        for word, hi in line:
            tx(img, (x, y), word, 118, GREEN if hi else WHITE)
            x -= tw(word, 118) + 34
        y += 150
    y += 30
    if sub:
        tx(img, (CW - 72, y), sub, 46, MUTED)
        y += 70
    if tiny:
        tx(img, (CW - 72, y), tiny, 36, "#5E6C7A")
    # soft underline accent on the left
    d.rr([72, 560, 72 + 120, 570], r=5, fill=GREEN_D)
    return img.convert("RGB").resize((CW, CH), Image.LANCZOS)


def screen_card(shot_name, head_parts, sub):
    img = base_card()
    brand(img)
    y = 168
    for line in head_parts:
        x = CW - 72
        for word, hi in line:
            tx(img, (x, y), word, 92, GREEN if hi else WHITE)
            x -= tw(word, 92) + 26
        y += 118
    tx(img, (CW - 72, y + 8), sub, 40, MUTED)

    pw = 640
    ph = pw * 4680 / 2160
    top = y + 96
    x0 = (CW - pw) / 2
    d = D(img)
    d.rr([x0 - 12, top - 12, x0 + pw + 12, top + ph + 12], r=54, fill="#05080C",
         outline="#2A3B4D", w=3)
    paste_round(img, shot(shot_name), [x0, top, x0 + pw, top + ph], 42)
    d.rr([CW / 2 - 62, top + 14, CW / 2 + 62, top + 34], r=10, fill="#05080C")
    return img.convert("RGB").resize((CW, CH), Image.LANCZOS)


def end_card():
    img = base_card()
    d = D(img)
    # big mark
    cxm, cym, s = CW / 2, 700, 250
    d.rr([cxm - s / 2, cym - s / 2, cxm + s / 2, cym + s / 2], r=56, fill=GREEN)
    d.rr([cxm - s / 2 + 58, cym - s / 2 + 74, cxm + s / 2 - 58, cym + s / 2 - 74],
         r=16, fill=WHITE)
    d.line([(cxm - 42, cym - 8), (cxm - 6, cym + 34), (cxm + 54, cym - 40)],
           fill=GREEN_D, w=16)
    tx(img, (CW / 2, 1010), "حساب العامل الذكي", 66, WHITE, "center")
    tx(img, (CW / 2, 1104), "سجّل كل ريال… واطبع كشفك", 42, MUTED, "center")
    d.rr([160, 1210, CW - 160, 1326], r=30, fill=GREEN)
    tx(img, (CW / 2, 1238), "حمِّله مجاناً الآن", 52, NAVY, "center")
    play_badge(img, CW / 2 - 150, 1390, w=300, h=92)
    tx(img, (CW / 2, 1520), "مجاني · بدون إنترنت · بدون تسجيل", 34, MUTED, "center")
    return img.convert("RGB").resize((CW, CH), Image.LANCZOS)


def zoom(card, p, amount=0.035):
    s = 1.0 + amount * p
    w, h = card.size
    nw, nh = int(w * s), int(h * s)
    im = card.resize((nw, nh), Image.BILINEAR)
    x, y = (nw - w) // 2, (nh - h) // 2
    return im.crop((x, y, x + w, y + h))


def render(path):
    cards = [
        (text_card([[("راتبك…", False)], [("وين راح؟", True)]],
                   "سجّل كل ريال — قبل أن يضيع", "حساب العامل الذكي"), 3.2),
        (screen_card("01_الرئيسية_night.png",
                     [[("كل عملياتك", False)], [("في شاشة", True)]],
                     "دخل · سحب · صرفية · رصيد"), 3.0),
        (screen_card("05_الدوام_والورديات_night.png",
                     [[("الغياب", True), ("محسوب", False)], [("باليومية", False)]],
                     "كل يوم بيوميته — بلا تقدير"), 3.0),
        (screen_card("17_معاينة_التقرير_night.png",
                     [[("اطبع", False), ("كشفك", True)], [("في ثانية", False)]],
                     "PDF مرتَّب وجاهز للمشاركة"), 3.0),
        (screen_card("09_النسخ_الاحتياطي_night.png",
                     [[("بياناتك", True)], [("في جيبك", False)]],
                     "نسخة احتياطية واستعادة"), 2.8),
        (end_card(), 3.4),
    ]
    fade = 0.45
    ff = int(fade * FPS)

    total = sum(d for _, d in cards)
    n_frames = int(total * FPS)

    container = av.open(path, mode="w")
    stream = container.add_stream("libx264", rate=FPS)
    stream.width, stream.height = OW, OH
    stream.pix_fmt = "yuv420p"
    stream.options = {"crf": "23", "preset": "medium", "movflags": "+faststart"}

    bounds = []
    acc = 0.0
    for card, dur in cards:
        bounds.append((card, acc, dur))
        acc += dur

    frames = 0
    for i in range(n_frames):
        t = i / FPS
        idx = 0
        for j, (card, start, dur) in enumerate(bounds):
            if start <= t < start + dur:
                idx = j
                break
        else:
            idx = len(bounds) - 1
        card, start, dur = bounds[idx]
        p = min(1.0, (t - start) / dur)
        frame = zoom(card, p)

        # cross-fade with the previous card
        if idx > 0:
            pcard, pstart, pdur = bounds[idx - 1]
            if t - start < fade:
                a = (t - start) / fade
                prev = zoom(pcard, 1.0)
                frame = Image.blend(prev, frame, a)

        frame = frame.resize((OW, OH), Image.LANCZOS).convert("RGB")
        vf = av.VideoFrame(OW, OH, "rgb24")
        vf.planes[0].update(frame.tobytes())
        for pkt in stream.encode(vf):
            container.mux(pkt)
        frames += 1
    for pkt in stream.encode():
        container.mux(pkt)
    container.close()
    print(path, "%.1fs" % total, frames, "frames",
          round(os.path.getsize(path) / 1e6, 2), "MB")


if __name__ == "__main__":
    os.makedirs(OUT, exist_ok=True)
    render(os.path.join(OUT, "فيديو_اعلاني.mp4"))
