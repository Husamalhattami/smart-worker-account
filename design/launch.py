# -*- coding: utf-8 -*-
"""Launch sequence — four frames of the entry animation.

Android shows its own splash (app icon on a solid colour) before any code runs.
So the designed entry continues from that same colour and the same mark, and
counts 0 → the real balance, because that is what this app is about: money that
accrues day by day.
"""
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import render as R
import ar as AR
from PIL import Image, ImageDraw

W, H = R.W, R.H

BG_DAY = "#0E1B17"   # one dark field for both themes, like the reference app
BG_NIGHT = "#06140E"
FG_ON = "#FFFFFF"


def bars(d, cx, cy, widths, fill, empty, bw=300, h=34, gap=22):
    """The mark: three accrual bars, read right to left."""
    total = 3 * h + 2 * gap
    y = cy - total / 2
    for i, frac in enumerate(widths):
        x0 = cx + bw / 2
        d.rounded_rectangle([x0 - bw, y, x0, y + h], radius=h / 2, fill=empty)
        if frac > 0:
            d.rounded_rectangle([x0 - bw * frac, y, x0, y + h], radius=h / 2, fill=fill)
        y += h + gap


def frame(k, mode):
    bg = BG_DAY if mode == "day" else BG_NIGHT
    im = Image.new("RGB", (W, H), bg)
    d = ImageDraw.Draw(im)
    if k == 3:              # only the last frame is a real screen, with its bar
        R.status_bar(d, R.THEMES[mode])
    cx, cy = W / 2, 980
    faint = R.mix(FG_ON, bg, 0.72)

    if k == 0:              # 0 ms — same picture Android drew a moment ago
        bars(d, cx, cy, [0, 0, 0], FG_ON, faint)

    elif k == 1:            # 300 ms — bars filling, name arriving
        bars(d, cx, cy, [1.0, 0.62, 0.24], FG_ON, faint)
        R.text(d, (cx, cy + 210), "حساب العامل الذكي", 44, R.mix(FG_ON, bg, 0.45), "ca", bold=True)

    elif k == 2:            # 700 ms — full mark, the line starts, the number climbs
        bars(d, cx, cy, [1.0, 1.0, 1.0], FG_ON, faint)
        R.text(d, (cx, cy + 210), "حساب العامل الذكي", 44, FG_ON, "ca", bold=True)
        ly = cy + 300
        d.rounded_rectangle([cx - 170, ly, cx + 170, ly + 8], radius=4, fill=R.mix(FG_ON, bg, 0.65))
        d.rounded_rectangle([cx + 170 - 340 * 0.62, ly, cx + 170, ly + 8], radius=4, fill=FG_ON)
        R.num(d, (cx, cy + 340), "148,900", 66, FG_ON, "ma")

    else:                   # 1100 ms — settled, and the home card rises
        bars(d, cx, cy, [1.0, 1.0, 1.0], FG_ON, faint)
        R.text(d, (cx, cy + 210), "حساب العامل الذكي", 44, FG_ON, "ca", bold=True)
        ly = cy + 300
        d.rounded_rectangle([cx - 170, ly, cx + 170, ly + 8], radius=4, fill=FG_ON)
        R.num(d, (cx, cy + 340), "238,250", 66, FG_ON, "ma")
        R.text(d, (cx, cy + 436), "صافي مستحقك، يوماً بيوم", 32, R.mix(FG_ON, bg, 0.25), "ca")
        # the first card of the home screen, rising into place
        th = R.THEMES[mode]
        top = H - 520
        d.rounded_rectangle([0, top, W, H], radius=48, fill=th["bg"])
        d.rounded_rectangle([W / 2 - 44, top + 22, W / 2 + 44, top + 30], radius=4, fill=th["line"])
        R.text(d, (W - 56, top + 52), "الرئيسية", 34, th["text"], "ra", bold=True)
        d.rounded_rectangle([48, top + 120, W - 48, top + 300], radius=28, fill=th["surface"])
        R.text(d, (W - 84, top + 150), "صافي المستحق لك", 24, th["muted"], "ra")
        R.num(d, (W - 84, top + 186), "238,250", 62, th["text"], "ra")
    return im


CAPS = ["0 ms — شاشة النظام", "300 ms — الشعار يتكوّن", "700 ms — الخط يملأ والرقم يصعد",
        "1100 ms — يستقر وتهبط الرئيسية"]


def sheet(mode, path):
    ims = [frame(k, mode) for k in range(4)]
    pw, gap, head, cap = 430, 22, 116, 64
    cols = 2
    rows = 2
    w = pw * cols + gap * (cols + 1)
    cell_h = int(pw * H / W) + cap
    h = cell_h * rows + head
    out = Image.new("RGB", (w, h), "#F4F7F5")
    d = ImageDraw.Draw(out)
    title = "تسلسل بدء التشغيل — الوضع الليلي" if mode == "night" else "تسلسل بدء التشغيل — الوضع النهاري"
    AR.draw(out, (w / 2, 24), title, 44, "#0E1720", "center")
    AR.draw(out, (w / 2, 76), "المجموع 1.4 ثانية، ثم الرئيسية. لا شاشة انتظار ولا نص «جارٍ التحميل».",
           25, "#68757F", "center")
    for i, s in enumerate(ims):
        s = s.resize((pw, int(s.height * pw / s.width)), Image.LANCZOS)
        x = gap + (i % cols) * (pw + gap)
        y = head + (i // cols) * cell_h
        out.paste(s, (x, y))
        d.rectangle([x, y, x + pw - 1, y + s.height - 1], outline="#D6DEDA")
        AR.draw(out, (x + pw / 2, y + s.height + 14), CAPS[i], 25, "#0E1720", "center")
    out.save(path)
    return out


if __name__ == "__main__":
    out = "deliverables/design"
    os.makedirs(out, exist_ok=True)
    sheet("night", f"{out}/06_launch_night.png")
    sheet("day", f"{out}/07_launch_day.png")
    frame(3, "day").save(f"{out}/07b_launch_last_day.png")
    print("launch ok")
