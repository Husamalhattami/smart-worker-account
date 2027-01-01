# -*- coding: utf-8 -*-
"""Render proposed UI mockups for تطبيق حساب العامل الذكي."""
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import ar as AR
from PIL import Image, ImageDraw
W, H = 1080, 2340
SCALE = 1.0


def set_scale(k):
    """Render every screen at k times the logical size (2 = sharp when zoomed)."""
    global SCALE
    SCALE = float(k)
    AR.SCALE = float(k)


class Sd:
    """Draws in logical units on an image that is SCALE times bigger."""

    def __init__(self, im):
        self._image = im
        self._d = ImageDraw.Draw(im)
        self.s = SCALE

    def _b(self, box):
        return [v * self.s for v in box]

    def _p(self, pts):
        pts = list(pts)
        if pts and not isinstance(pts[0], (tuple, list)):
            it = iter(pts)
            pts = list(zip(it, it))
        return [(x * self.s, y * self.s) for x, y in pts]

    def _w(self, width):
        return max(1, round((width or 1) * self.s))

    def rectangle(self, box, fill=None, outline=None, width=1):
        self._d.rectangle(self._b(box), fill=fill, outline=outline, width=self._w(width))

    def rounded_rectangle(self, box, radius=0, fill=None, outline=None, width=1, **kw):
        self._d.rounded_rectangle(self._b(box), radius=radius * self.s, fill=fill,
                                  outline=outline, width=self._w(width), **kw)

    def ellipse(self, box, fill=None, outline=None, width=1):
        self._d.ellipse(self._b(box), fill=fill, outline=outline, width=self._w(width))

    def line(self, pts, fill=None, width=1, **kw):
        self._d.line(self._p(pts), fill=fill, width=self._w(width), **kw)

    def arc(self, box, start, end, fill=None, width=1):
        self._d.arc(self._b(box), start, end, fill=fill, width=self._w(width))

    def polygon(self, pts, fill=None, outline=None):
        self._d.polygon(self._p(pts), fill=fill, outline=outline)


def new_canvas(colour):
    return Image.new("RGB", (round(W * SCALE), round(H * SCALE)), colour)

THEMES = {
    "night": dict(
        bg="#0A0F17", surface="#121A26", surface2="#18222F", line="#22303F",
        text="#F3F6F8", muted="#8C99A8", accent="#17B978", accent2="#0E8A5A",
        danger="#E5484D", amber="#F0A32E", nav="#0D141D",
        cat_blue="#4EA8FF", cat_violet="#A78BFA", cat_gray="#8C99A8",
    ),
    "day": dict(
        bg="#F4F7F5", surface="#FFFFFF", surface2="#EDF2EF", line="#E1E7E3",
        text="#0E1720", muted="#68757F", accent="#0E9F6E", accent2="#0B7C56",
        danger="#D93A40", amber="#C77A12", nav="#FFFFFF",
        cat_blue="#2E86DE", cat_violet="#7C5CE0", cat_gray="#68757F",
    ),
}

def text(d, xy, t, size, color, anchor="ra", bold=False):
    amap = {"ra": "right", "ma": "center", "ca": "center", "la": "left"}
    AR.draw(d._image, (xy[0], xy[1] - 2), t, size, color, amap.get(anchor, "right"), bold)


def tw(t, size, bold=False):
    return AR.width(t, size, bold)


def num(d, xy, t, size, color, anchor="la", bold=True):
    """Latin digits, drawn as one LTR run so the sign stays in front."""
    amap = {"la": "left", "ra": "right", "ma": "center"}
    AR.draw(d._image, (xy[0], xy[1] - 2), t, size, color, amap.get(anchor, "left"), bold)


def nw(t, size, bold=True):
    return AR.width(t, size, bold)


def card(d, box, th, r=28, fill=None, outline=None, w=2):
    d.rounded_rectangle(box, radius=r, fill=fill or th["surface"],
                        outline=outline if outline else th["line"], width=w)


def _rgb(h):
    h = h.lstrip("#")
    return tuple(int(h[i:i + 2], 16) for i in (0, 2, 4))


def mix(a, b, t):
    """Blend two hex colours: t=0 gives a, t=1 gives b."""
    ca, cb = _rgb(a), _rgb(b)
    return "#%02X%02X%02X" % tuple(round(ca[i] + (cb[i] - ca[i]) * t) for i in range(3))


def icon_menu(d, cx, cy, c, s=1.0):
    for i, dy in enumerate((-11, 0, 11)):
        d.rounded_rectangle([cx - 17 * s, cy + dy - 2.5, cx + 17 * s, cy + dy + 2.5],
                            radius=3, fill=c)


def icon_moon(d, cx, cy, c):
    d.arc([cx - 16, cy - 16, cx + 16, cy + 16], 60, 300, fill=c, width=3)
    d.arc([cx - 6, cy - 16, cx + 26, cy + 16], 120, 300, fill=c, width=3)


def icon_sun(d, cx, cy, c):
    d.ellipse([cx - 9, cy - 9, cx + 9, cy + 9], outline=c, width=3)
    import math
    for k in range(8):
        a = math.radians(k * 45)
        d.line([cx + 13 * math.cos(a), cy + 13 * math.sin(a),
                cx + 19 * math.cos(a), cy + 19 * math.sin(a)], fill=c, width=3)


def icon_mic(d, cx, cy, c):
    d.rounded_rectangle([cx - 7, cy - 18, cx + 7, cy + 4], radius=7, outline=c, width=3)
    d.arc([cx - 14, cy - 8, cx + 14, cy + 14], 0, 180, fill=c, width=3)
    d.line([cx, cy + 14, cx, cy + 20], fill=c, width=3)


def icon_arrow(d, cx, cy, c, s=1):
    d.line([cx - 12 * s, cy + 12 * s, cx + 12 * s, cy - 12 * s], fill=c, width=3)
    d.line([cx + 2 * s, cy - 12 * s, cx + 12 * s, cy - 12 * s], fill=c, width=3)
    d.line([cx + 12 * s, cy - 12 * s, cx + 12 * s, cy - 2 * s], fill=c, width=3)


def icon_cal(d, cx, cy, c):
    d.rounded_rectangle([cx - 15, cy - 13, cx + 15, cy + 15], radius=5, outline=c, width=3)
    d.line([cx - 15, cy - 4, cx + 15, cy - 4], fill=c, width=3)
    d.line([cx - 7, cy - 18, cx - 7, cy - 10], fill=c, width=3)
    d.line([cx + 7, cy - 18, cx + 7, cy - 10], fill=c, width=3)


def icon_doc(d, cx, cy, c):
    d.rounded_rectangle([cx - 12, cy - 16, cx + 12, cy + 16], radius=4, outline=c, width=3)
    for dy in (-6, 0, 6):
        d.line([cx - 6, cy + dy, cx + 6, cy + dy], fill=c, width=2)


def icon_chart(d, cx, cy, c):
    for i, h in enumerate((10, 18, 26)):
        d.rounded_rectangle([cx - 14 + i * 10, cy + 12 - h, cx - 6 + i * 10, cy + 12],
                            radius=2, fill=c)


def icon_grid(d, cx, cy, c):
    for dx in (-9, 9):
        for dy in (-9, 9):
            d.rounded_rectangle([cx + dx - 6, cy + dy - 6, cx + dx + 6, cy + dy + 6],
                                radius=3, outline=c, width=3)


def status_bar(d, th):
    text(d, (W - 54, 34), "٦:٤٩", 30, th["text"])
    for i in range(4):
        d.rounded_rectangle([54 + i * 12, 44 - i * 3, 60 + i * 12, 56], radius=2,
                            fill=th["muted"])
    d.rounded_rectangle([112, 38, 140, 56], radius=5, outline=th["muted"], width=2)


def home(mode="night"):
    th = THEMES[mode]
    im = new_canvas(th["bg"])
    d = Sd(im)
    M = 48
    status_bar(d, th)

    # one fixed colour per operation type — the same colour everywhere
    C = dict(green=th["accent"], blue=th["cat_blue"], violet=th["cat_violet"],
             amber=th["amber"], gray=th["cat_gray"])

    # ---------- header ----------
    y = 96
    text(d, (W - M, y), "الرئيسية", 46, th["text"], "ra", bold=True)
    text(d, (W - M, y + 56), "تطبيق حساب العامل الذكي", 28, th["muted"])
    d.ellipse([M, y + 4, M + 76, y + 80], outline=th["line"], width=2)
    (icon_sun if mode == "night" else icon_moon)(d, M + 38, y + 42, th["muted"])
    d.ellipse([M + 92, y + 4, M + 168, y + 80], outline=th["line"], width=2)
    icon_menu(d, M + 130, y + 42, th["muted"])

    # ---------- hero ----------
    rows = [("المستحقات المتراكمة", "420,000", 1.00, C["green"], False),
            ("المصروفات اليومية", "160,500", 0.62, C["blue"], False),
            ("السحوبات والسلف", "239,250", 0.45, C["violet"], False),
            ("أيام الغياب", "22 يوم", 0.73, C["amber"], True),
            ("مستحقات معلقة", "0", 0.08, C["gray"], False)]
    step = 86
    y = 204
    hero_h = 306 + step * len(rows)
    card(d, [M, y, W - M, y + hero_h], th, r=34)
    text(d, (W - M - 40, y + 34), "صافي المستحق لك", 30, th["muted"])
    num(d, (W - M - 40, y + 74), "238,250", 104, th["text"], "ra")
    text(d, (W - M - 40, y + 196), "ريال يمني", 30, th["muted"])
    text(d, (W - M - 40, y + 232), "آخر تحديث: 31/12/2026", 26, th["muted"])
    d.line([M + 40, y + 274, W - M - 40, y + 274], fill=th["line"], width=2)

    ry = y + 304
    bw = W - 2 * M - 80
    for label, amount, frac, col, is_word in rows:
        d.ellipse([W - M - 49, ry + 11, W - M - 31, ry + 29], fill=col)
        text(d, (W - M - 68, ry), label, 29, th["muted"])
        if is_word:
            text(d, (M + 40, ry - 2), amount, 30, th["text"], "la")
        else:
            num(d, (M + 40, ry - 2), amount, 32, th["text"], "la")
        d.rounded_rectangle([M + 40, ry + 54, M + 40 + bw, ry + 64], radius=5,
                            fill=th["surface2"])
        d.rounded_rectangle([M + 40 + bw * (1 - frac), ry + 54, M + 40 + bw, ry + 64],
                            radius=5, fill=col)
        ry += step

    # ---------- two stats ----------
    y = y + hero_h + 22
    bw2 = (W - 2 * M - 24) / 2
    for i, (t1, t2, col) in enumerate([("رصيد سابق", "218,000 ريال", C["gray"]),
                                       ("آخر راتب", "45,000 ريال", C["green"])]):
        x0 = W - M - bw2 - i * (bw2 + 24)
        card(d, [x0, y, x0 + bw2, y + 142], th, r=28)
        d.ellipse([x0 + bw2 - 41, y + 37, x0 + bw2 - 25, y + 53], fill=col)
        text(d, (x0 + bw2 - 56, y + 26), t1, 27, th["muted"])
        text(d, (x0 + bw2 - 32, y + 72), t2, 36, th["text"], "ra", bold=True)

    # ---------- quick actions ----------
    y += 168
    text(d, (W - M, y), "إضافة سريعة", 34, th["text"], "ra", bold=True)
    y += 60
    tiles = [("صرفة", icon_doc, C["blue"]), ("سحبية", icon_arrow, C["violet"]),
             ("إيداع", icon_chart, C["green"]), ("غياب", icon_cal, C["amber"])]
    gap = 20
    tw_ = (W - 2 * M - 3 * gap) / 4
    for i, (lb, ic, col) in enumerate(tiles):
        x0 = W - M - tw_ - i * (tw_ + gap)
        card(d, [x0, y, x0 + tw_, y + 182], th, r=26)
        cx = x0 + tw_ / 2
        d.rounded_rectangle([cx - 38, y + 26, cx + 38, y + 102], radius=20,
                            fill=mix(col, th["surface"], 0.86))
        ic(d, cx, y + 64, col)
        text(d, (cx, y + 116), lb, 30, th["text"], "ca")

    # ---------- voice strip ----------
    y += 208
    card(d, [M, y, W - M, y + 144], th, r=26, fill=th["surface2"], outline=th["surface2"])
    d.ellipse([W - M - 128, y + 26, W - M - 36, y + 118], fill=th["accent"])
    icon_mic(d, W - M - 82, y + 72, "#0A0F17" if mode == "night" else "#FFFFFF")
    text(d, (W - M - 156, y + 27), "تسجيل بالصوت", 32, th["text"], "ra", bold=True)
    text(d, (W - M - 156, y + 79), "قل: صرفة 1,500 — ويُسجَّل فوراً", 26, th["muted"])

    # ---------- recent ----------
    y += 176
    text(d, (W - M, y), "آخر العمليات", 34, th["text"], "ra", bold=True)
    lw = tw("عرض الكل", 28)
    text(d, (M + lw, y + 6), "عرض الكل", 28, th["accent"], "ra")
    y += 60
    ops = [("سحبية", "21/12/2026", "−50,000", C["violet"], th["danger"]),
           ("صرفة", "21/12/2026", "−1,500", C["blue"], th["danger"]),
           ("إيداع", "18/12/2026", "+25,000", C["green"], th["accent"])]
    for label, date, amount, kind_col, amt_col in ops:
        card(d, [M, y, W - M, y + 128], th, r=24)
        text(d, (W - M - 28, y + 20), label, 32, th["text"], "ra", bold=True)
        text(d, (W - M - 28, y + 70), date, 26, th["muted"])
        d.rounded_rectangle([M + 22, y + 32, M + 90, y + 100], radius=18,
                            fill=mix(kind_col, th["surface"], 0.86))
        icon_doc(d, M + 56, y + 66, kind_col)
        # amount block: currency sits left of the number, so Arabic reads number first
        ax = M + 108
        cw = tw("ريال يمني", 25)
        text(d, (ax, y + 48), "ريال يمني", 25, th["muted"], "la")
        num(d, (ax + cw + 10, y + 42), amount, 34, amt_col, "la")
        y += 150

    # ---------- bottom nav ----------
    ny = H - 176
    d.rectangle([0, ny, W, H], fill=th["nav"])
    d.line([0, ny, W, ny], fill=th["line"], width=2)
    items = [("الرئيسية", icon_grid), ("العمليات", icon_doc),
             ("التقارير", icon_chart), ("المزيد", icon_menu)]
    cw = W / 4
    for i, (lb, ic) in enumerate(items):
        cx = W - cw * i - cw / 2
        col = th["accent"] if i == 0 else th["muted"]
        ic(d, cx, ny + 58, col)
        text(d, (cx, ny + 92), lb, 24, col, "ca")
        if i == 0:
            d.rounded_rectangle([cx - 16, ny + 132, cx + 16, ny + 138], radius=3,
                                fill=th["accent"])
    assert y < ny - 20, f"home content overflows: {y} vs nav {ny}"
    return im


if __name__ == "__main__":
    import os
    os.makedirs("design/out", exist_ok=True)
    home("night").save("design/out/main_night.png")
    home("day").save("design/out/main_day.png")
    print("ok")


def sheet(mode="night"):
    """The one dialog frame every operation will use (bottom sheet)."""
    th = THEMES[mode]
    im = new_canvas(th["bg"])
    d = Sd(im)
    M = 48
    status_bar(d, th)
    d.rounded_rectangle([0, 520, W, H], radius=44, fill=th["surface"])
    d.rounded_rectangle([W / 2 - 60, 548, W / 2 + 60, 558], radius=6, fill=th["line"])
    y = 596
    text(d, (W - M, y), "تسجيل عملية", 44, th["text"], "ra", bold=True)
    text(d, (W - M, y + 54), "صرفة · سحبية · إيداع · غياب", 28, th["muted"])
    d.ellipse([M, y + 6, M + 72, y + 78], outline=th["line"], width=2)
    d.line([M + 26, y + 27, M + 47, y + 57], fill=th["muted"], width=3)
    d.line([M + 26, y + 57, M + 47, y + 27], fill=th["muted"], width=3)

    y = 700
    segs = ["سحبية", "صرفة", "غياب", "إيداع"]
    gap = 12
    tw_ = (W - 2 * M - 3 * gap) / 4
    for i, s2 in enumerate(segs):
        x0 = W - M - tw_ - i * (tw_ + gap)
        active = (i == 1)
        d.rounded_rectangle([x0, y, x0 + tw_, y + 84], radius=24,
                            fill=th["accent"] if active else th["surface2"])
        text(d, (x0 + tw_ / 2, y + 22), s2, 29,
             "#0A0F17" if (active and mode == "night") else ("#FFFFFF" if active else th["text"]), "ca")

    y = 820
    card(d, [M, y, W - M, y + 180], th, r=26, outline=th["line"])
    text(d, (W - M - 34, y + 20), "المبلغ", 27, th["muted"])
    num(d, (W - M - 34, y + 62), "1,500", 76, th["text"], "ra")
    text(d, (M + 34, y + 100), "ريال يمني", 30, th["muted"], "la")

    y = 1028
    d.rounded_rectangle([M, y, W - M, y + 104], radius=22, fill=th["surface2"])
    d.rounded_rectangle([M + 20, y + 20, M + 28, y + 84], radius=4, fill=th["amber"])
    text(d, (W - M - 34, y + 18), "الصرفة المعتمدة لهذا التاريخ: 1,500 ريال يمني", 26, th["text"])
    text(d, (W - M - 34, y + 58), "تعديل المبلغ يُسجَّل في سجل التحديثات", 24, th["muted"])

    y = 1160
    card(d, [M, y, W - M, y + 118], th, r=26)
    text(d, (W - M - 32, y + 16), "ملاحظة (اختياري)", 26, th["muted"])
    text(d, (W - M - 32, y + 56), "غرض الصرفة", 30, th["muted"])
    d.ellipse([M + 22, y + 30, M + 88, y + 96], fill=th["surface2"])
    icon_mic(d, M + 55, y + 63, th["accent"])

    y = 1306
    card(d, [M, y, W - M, y + 118], th, r=26)
    text(d, (W - M - 32, y + 16), "تاريخ العملية", 26, th["muted"])
    text(d, (W - M - 32, y + 56), "31/12/2026", 30, th["text"])
    icon_cal(d, M + 55, y + 56, th["muted"])

    # what the balance becomes, so the sheet is not mostly empty surface
    y = 1450
    card(d, [M, y, W - M, y + 132], th, r=26, fill=th["surface2"], outline=th["surface2"])
    text(d, (W - M - 34, y + 22), "الرصيد بعد الحفظ", 27, th["muted"])
    text(d, (W - M - 34, y + 64), "236,750 ريال يمني", 34, th["text"], "ra", bold=True)
    d.ellipse([M + 34, y + 50, M + 66, y + 82], fill=th["accent"])
    text(d, (M + 100, y + 44), "ينخفض 1,500", 26, th["muted"], "la")

    fy = H - 190
    d.rounded_rectangle([W - M - 470, fy, W - M, fy + 118], radius=59, fill=th["accent"])
    text(d, (W - M - 235, fy + 32), "حفظ العملية", 34,
         "#0A0F17" if mode == "night" else "#FFFFFF", "center", bold=True)
    d.rounded_rectangle([M, fy, M + 290, fy + 118], radius=59, outline=th["line"], width=2)
    text(d, (M + 145, fy + 32), "إلغاء", 32, th["muted"], "center")
    return im
