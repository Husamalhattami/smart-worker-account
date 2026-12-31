# -*- coding: utf-8 -*-
"""The A4 statement page, redrawn.

The shipped PDF sets its ledger body at 6.7 pt and repeats «ريال يمني» in every
cell. This page keeps the same information at 10.5 pt equivalent, prints the
currency once, puts the minus before the number, and gives every money column
the same colour the app uses for that operation type.
"""
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from PIL import Image, ImageDraw
import render as R

A4 = (1240, 1754)          # A4 at 150 dpi
MX = 64                    # side margin
RIGHT = A4[0] - MX         # 1176

INK = "#0E1720"
MUT = "#68757F"
LINE = "#DDE5E0"
HEAD = "#0E1720"
ZEBRA = "#F6F9F7"
GREEN = "#0E9F6E"
RED = "#D93A40"
BLUE = "#2E86DE"
VIOLET = "#7C5CE0"
AMBER = "#C77A12"


def money(v):
    """12000 -> 12,000 ; -1500 -> −1,500 (minus before, no decimals)."""
    if v is None:
        return "—"
    s = f"{abs(int(round(v))):,}"
    return ("−" + s) if v < 0 else s


# ---- the same opening facts the real statement carries -----------------------
EMPLOYEE = "حسام الدين الحطامي"
PHONE = "778383570"
FIRST_DAY = "7 يوليو 2026"
MONTHLY = 150000
DAILY = 5000
OPENING = 218000
DAYS_WORKED = 106
ABSENT_DAYS = 22

# (day, month-label, description, accrued, spending, withdrawal, absence)
ROWS = [
    ("7", "يوليو", "رصيد افتتاحي / سابق", None, None, None, None),
    ("7", "يوليو", "صرفة", DAILY, 1500, None, None),
    ("7", "يوليو", "غياب كامل — بلا استحقاق", None, None, None, DAILY),
    ("7", "يوليو", "صرفة", DAILY, 1500, None, None),
    ("8", "يوليو", "صرفة", DAILY, 1500, None, None),
    ("9", "يوليو", "صرفة", DAILY, 1500, None, None),
    ("10", "يوليو", "صرفة", DAILY, 1500, None, None),
    ("10", "يوليو", "شنطة وأغراض", DAILY, 25500, None, None),
    ("11", "يوليو", "صرفة", DAILY, 1500, None, None),
    ("12", "يوليو", "صرفة", DAILY, 1500, None, None),
    ("13", "يوليو", "صرفة", DAILY, 1500, None, None),
    ("14", "يوليو", "صرفة", DAILY, 1500, None, None),
    ("15", "يوليو", "صرفة", DAILY, 1500, None, None),
    ("16", "يوليو", "صرفة", DAILY, 1500, None, None),
    ("16", "يوليو", "حق محمد خالد", DAILY, 500, None, None),
    ("17", "يوليو", "صرفة", DAILY, 1500, None, None),
    ("18", "يوليو", "صرفة", DAILY, 1500, None, None),
    ("19", "يوليو", "صرفة", DAILY, 1500, None, None),
    ("19", "يوليو", "توفية حق فاتن", DAILY, 250, None, None),
    ("20", "يوليو", "صرفة", DAILY, 1500, None, None),
    ("21", "يوليو", "صرفة", DAILY, 1500, None, None),
    ("22", "يوليو", "صرفة", DAILY, 1500, None, None),
    ("23", "يوليو", "صرفة", DAILY, 1500, None, None),
]

COLS = [  # right edge, width, header, colour
    ("التاريخ", 170, None),
    ("البيان", 330, None),
    ("مستحقات +", 110, GREEN),
    ("صرفيات −", 110, BLUE),
    ("سحبيات −", 110, VIOLET),
    ("غياب −", 92, AMBER),
    ("الرصيد", 190, None),
]


def _cell_x():
    xs, x = [], RIGHT
    for _, w, _ in COLS:
        xs.append((x, x - w))
        x -= w
    return xs


def page1(width=A4[0], rows=None):
    """Draw page one of the statement and return it at `width` pixels wide."""
    scale = width / A4[0]
    im = Image.new("RGB", A4, "#FFFFFF")
    d = ImageDraw.Draw(im)

    # ---------- brand band ----------
    d.rectangle([0, 0, A4[0], 132], fill=GREEN)
    R.text(d, (RIGHT, 26), "كشف حساب مالي شامل", 42, "#FFFFFF", "ra", bold=True)
    R.text(d, (RIGHT, 82), "تطبيق حساب العامل الذكي", 22, "#D8F3E6", "ra")
    R.text(d, (MX, 26), "31 ديسمبر 2026", 24, "#FFFFFF", "la")
    R.text(d, (MX, 62), "من 7 يوليو 2026", 20, "#D8F3E6", "la")

    # ---------- employee facts ----------
    box_top, box_bot = 164, 344
    d.rounded_rectangle([MX, box_top, RIGHT, box_bot], radius=14, outline=LINE, width=2)
    facts = [
        ("الموظف", EMPLOYEE), ("رقم الهاتف", PHONE), ("أول يوم عمل", FIRST_DAY),
        ("الراتب الشهري", f"{money(MONTHLY)} ريال"), ("الأجر اليومي", f"{money(DAILY)} ريال"),
        ("الرصيد الافتتاحي", f"{money(OPENING)} ريال"),
    ]
    span = (RIGHT - MX - 48) / 3
    for i, (k, v) in enumerate(facts):
        cx_right = RIGHT - 24 - (i % 3) * span
        cy = box_top + 26 + (i // 3) * 82
        R.text(d, (cx_right, cy), k, 19, MUT, "ra")
        R.text(d, (cx_right, cy + 28), v, 27, INK, "ra", bold=True)

    # ---------- period summary ----------
    y = 380
    R.text(d, (RIGHT, y), f"ملخص الفترة · {DAYS_WORKED} يوم عمل", 30, INK, "ra", bold=True)
    y += 46
    summary = [  # amount, colour of its operation type
        ("المستحقات المتراكمة (أيام + سابقة)", 530000, GREEN),
        ("إجمالي الصرفيات", -160500, BLUE),
        ("خصم الغياب (22 يوم)", -110000, AMBER),
        ("مستحقات اليوم المعلقة (غير مرحلة)", 0, MUT),
        ("إجمالي السحبيات", -239250, VIOLET),
        ("رصيد سابق له", 218000, "#0B7C56"),
    ]
    col_w = (RIGHT - MX) / 2
    for i, (k, v, col) in enumerate(summary):
        cx_right = RIGHT - (i % 2) * col_w
        cy = y + (i // 2) * 44
        R.text(d, (cx_right, cy), k, 21, MUT, "ra")
        # the amount sits immediately left of its own label, never at the column edge
        vx = cx_right - R.tw(k, 21) - 18
        R.num(d, (vx, cy - 2), money(v), 23, col, "ra")

    # ---------- total bar ----------
    y += 3 * 44 + 18
    d.rounded_rectangle([MX, y, RIGHT, y + 88], radius=12, fill=GREEN)
    R.text(d, (RIGHT - 28, y + 28), "الإجمالي المستحق لك", 26, "#FFFFFF", "ra")
    R.text(d, (MX + 28, y + 22), "ريال يمني", 22, "#D8F3E6", "la")
    R.num(d, (MX + 28 + R.tw("ريال يمني", 22) + 16, y + 14), "238,250", 40, "#FFFFFF", "la")

    # ---------- ledger ----------
    y += 88 + 26
    R.text(d, (RIGHT, y), "كل المبالغ بالريال اليمني · السالب خصم", 19, MUT, "ra")
    y += 32
    xs = _cell_x()
    hh = 58
    d.rounded_rectangle([MX, y, RIGHT, y + hh], radius=8, fill=HEAD)
    for i, (label, _, col) in enumerate(COLS):
        xr, xl = xs[i]
        R.text(d, ((xr + xl) / 2, y + 14), label, 21, "#FFFFFF", "ca")
        if col:
            d.rounded_rectangle([xl + 18, y + hh - 10, xr - 18, y + hh - 5], radius=3, fill=col)
    y += hh

    rh = 40
    bal = OPENING
    body = rows if rows is not None else ROWS
    for i, (day, month, desc, acc, spd, wd, absd) in enumerate(body):
        if acc is not None:
            bal += acc
        if spd is not None:
            bal -= spd
        if wd is not None:
            bal -= wd
        if absd is not None:
            bal -= absd
        if i % 2 == 0:
            d.rectangle([MX, y, RIGHT, y + rh], fill=ZEBRA)
        DASH = "#C7D2CB"
        cells = [
            (f"{day} {month}", INK, "ra"),
            (desc, INK, "ra"),
            (money(acc) if acc else "—", GREEN if acc else DASH, "la"),
            (money(-spd) if spd else "—", BLUE if spd else DASH, "la"),
            (money(-wd) if wd else "—", VIOLET if wd else DASH, "la"),
            (money(-absd) if absd else "—", AMBER if absd else DASH, "la"),
            (money(bal), INK, "la"),
        ]
        for j, (t, col, an) in enumerate(cells):
            xr, xl = xs[j]
            px = xr - 14 if an == "ra" else xl + 14
            if an == "la":
                R.num(d, (px, y + 8), t, 21, col, "la", bold=(j == len(cells) - 1))
            else:
                R.text(d, (px, y + 8), t, 20, col, "ra")
        d.line([MX, y + rh, RIGHT, y + rh], fill=LINE, width=1)
        y += rh

    # ---------- footer ----------
    d.line([MX, 1690, RIGHT, 1690], fill=LINE, width=2)
    R.text(d, (A4[0] / 2, 1706), "صفحة 1 من 4", 21, MUT, "ca")
    R.text(d, (RIGHT, 1706), f"{EMPLOYEE} · كشف حساب", 19, MUT, "ra")
    R.text(d, (MX, 1706), "يتبع…", 19, MUT, "la")

    if scale != 1:
        im = im.resize((width, int(width * A4[1] / A4[0])), Image.LANCZOS)
    return im


if __name__ == "__main__":
    os.makedirs("deliverables/design", exist_ok=True)
    page1().save("deliverables/design/05_statement_new.png")
    print("statement ok")
