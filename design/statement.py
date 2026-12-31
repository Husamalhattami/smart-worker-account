# -*- coding: utf-8 -*-
"""The A4 statement page, redrawn.

The shipped PDF sets its ledger body at 6.7 pt and repeats «ريال يمني» in every
cell. This page keeps the same information at 10.5 pt equivalent, prints the
currency once, puts the minus before the number, and gives every money column
the same colour the app uses for that operation type.

Everything below is written in one logical space (A4 = 1240 x 1754) and drawn
through `Canvas`, which multiplies every coordinate and font size by `S`. S = 2
gives a 2480 x 3508 page — A4 at 300 dpi, sharp enough to zoom into on a phone.
"""
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from PIL import Image, ImageDraw
import render as R
import ar as ARS

A4W, A4H = 1240, 1754        # logical A4 (150 dpi equivalent)
MX = 64
RIGHT = A4W - MX

INK = "#0E1720"
MUT = "#68757F"
LINE = "#DDE5E0"
HEAD = "#0E1720"
ZEBRA = "#F6F9F7"
GREEN = "#0E9F6E"
BLUE = "#2E86DE"
VIOLET = "#7C5CE0"
AMBER = "#C77A12"
DASH = "#C7D2CB"


class Canvas:
    """ImageDraw + R.text in logical units, scaled by S on the way out."""

    def __init__(self, im, s):
        self.im = im
        self.d = ImageDraw.Draw(im)
        self.s = s

    def _box(self, b):
        return [round(v * self.s) for v in b]

    def _pts(self, pts):
        return [(round(x * self.s), round(y * self.s)) for x, y in pts]

    def rect(self, box, fill=None):
        self.d.rectangle(self._box(box), fill=fill)

    def rrect(self, box, r, fill=None, outline=None, width=2):
        self.d.rounded_rectangle(self._box(box), radius=round(r * self.s),
                                 fill=fill, outline=outline,
                                 width=max(1, round(width * self.s)))

    def line(self, pts, fill=LINE, width=1):
        self.d.line(self._pts(pts), fill=fill, width=max(1, round(width * self.s)))

    def _flat(self):
        prev = ARS.SCALE
        ARS.SCALE = 1.0
        return prev

    def text(self, xy, t, size, col, an="ra", bold=False):
        prev = self._flat()
        try:
            R.text(self.d, (xy[0] * self.s, xy[1] * self.s), t, size * self.s, col, an, bold)
        finally:
            ARS.SCALE = prev

    def num(self, xy, t, size, col, an="la", bold=True):
        prev = self._flat()
        try:
            R.num(self.d, (xy[0] * self.s, xy[1] * self.s), t, size * self.s, col, an, bold)
        finally:
            ARS.SCALE = prev

    def tw(self, t, size, bold=False):
        prev = self._flat()
        try:
            w = R.tw(t, size * self.s, bold)
        finally:
            ARS.SCALE = prev
        return w / self.s


def money(v):
    """12000 -> 12,000 ; -1500 -> −1,500 (minus before, no decimals)."""
    if v is None:
        return "—"
    s = f"{abs(int(round(v))):,}"
    return ("−" + s) if v < 0 else s


def fit(c, t, size, maxw, bold=False):
    """Cut with an ellipsis instead of letting the text push the column."""
    if c.tw(t, size, bold) <= maxw:
        return t
    out = t
    while out and c.tw(out + "…", size, bold) > maxw:
        out = out[:-1]
    return out.rstrip() + "…"


# ---- the same opening facts the real statement carries -----------------------
EMPLOYEE = "حسام الدين الحطامي"
PHONE = "778383570"
FIRST_DAY = "07/07/2026"
MONTHLY = 150000
DAILY = 5000
OPENING = 218000
DAYS_WORKED = 106
ABSENT_DAYS = 22

# (day, month-label, description, accrued, spending, withdrawal, absence)
ROWS = [
    # date, description, accrued, spending, withdrawal, absence
    ("07/07/2026", "رصيد افتتاحي / سابق", None, None, None, None),
    ("07/07/2026", "صرفة", DAILY, 1500, None, None),
    ("07/07/2026", "غياب كامل — بلا استحقاق", None, None, None, DAILY),
    ("07/07/2026", "صرفة", DAILY, 1500, None, None),
    ("08/07/2026", "صرفة", DAILY, 1500, None, None),
    ("09/07/2026", "صرفة", DAILY, 1500, None, None),
    ("10/07/2026", "صرفة", DAILY, 1500, None, None),
    ("10/07/2026", "شنطة وأغراض", DAILY, 25500, None, None),
    # a deliberately long note: it must NOT change the shape of the row
    ("12/07/2026", "وصلت بعد العشاء — بصمة وردية 04:12:00، احتساب غياب كامل لليوم", None, None, None, DAILY),
    ("13/07/2026", "صرفة", DAILY, 1500, None, None),
    ("14/07/2026", "صرفة", DAILY, 1500, None, None),
    ("15/07/2026", "صرفة", DAILY, 1500, None, None),
    ("16/07/2026", "صرفة", DAILY, 1500, None, None),
    ("16/07/2026", "حق محمد خالد", DAILY, 500, None, None),
    ("17/07/2026", "صرفة", DAILY, 1500, None, None),
    ("18/07/2026", "صرفة", DAILY, 1500, None, None),
    ("19/07/2026", "صرفة", DAILY, 1500, None, None),
    ("19/07/2026", "توفية حق فاتن", DAILY, 250, None, None),
    ("20/07/2026", "صرفة", DAILY, 1500, None, None),
    ("21/07/2026", "صرفة", DAILY, 1500, None, None),
    ("22/07/2026", "صرفة", DAILY, 1500, None, None),
]

ABSENT = {7, 12, 19, 24, 31}
EXTRA = {10: ("شنطة وأغراض", 25500), 16: ("حق محمد خالد", 500),
         19: ("توفية حق فاتن", 250), 25: ("حبل وشنطة", 10000)}


def july():
    """All 31 days of July, so the month close adds up to the last row."""
    out = [("07/07/2026", "رصيد افتتاحي / سابق", None, None, None, None)]
    for d in range(7, 32):
        day = f"{d:02d}/07/2026"
        if d in ABSENT:
            out.append((day, "غياب كامل — بلا استحقاق", None, None, None, DAILY))
        else:
            out.append((day, "صرفة", DAILY, 1500, None, None))
        if d in EXTRA:
            name, amount = EXTRA[d]
            out.append((day, name, DAILY if d not in ABSENT else None, amount, None, None))
    return out


COLS = [  # header, width, colour
    ("التاريخ", 178, None),
    ("البيان", 322, None),
    ("مستحقات +", 110, GREEN),
    ("صرفيات −", 110, BLUE),
    ("سحبيات −", 110, VIOLET),
    ("غياب −", 92, AMBER),
    ("الرصيد", 190, None),
]

TABLE_TOP = 0.0   # filled in by page1 so callers can crop the table


def _cell_x():
    xs, x = [], RIGHT
    for _, w, _ in COLS:
        xs.append((x, x - w))
        x -= w
    return xs


def month_band(c, y, rows, bal, label="07/2026"):
    """The end-of-month report: one block, five numbers, nothing to add up."""
    acc = sum(r[2] or 0 for r in rows)
    spd = sum(r[3] or 0 for r in rows)
    wdr = sum(r[4] or 0 for r in rows)
    ab = sum(r[5] or 0 for r in rows)
    c.text((RIGHT, y), f"ملخص نهاية شهر {label}", 25, INK, "ra", bold=True)
    c.text((RIGHT, y + 34), "أرقام الشهر كاملة، بلا حاجة لجمع الأسطر", 18, MUT, "ra")
    c.text((MX, y + 34), "يُطبع مرة واحدة في آخر كل شهر", 18, MUT, "la")
    y += 66
    c.rrect([MX, y, RIGHT, y + 96], 10, fill="#F1F6F3", outline="#D7E7DD", width=2)
    cells = [("استحقاق الشهر", acc, GREEN), ("صرفيات", -spd, BLUE),
             ("سحبيات", -wdr, VIOLET), ("غياب", -ab, AMBER), ("رصيد الإقفال", bal, INK)]
    cw = (RIGHT - MX) / len(cells)
    for i, (k, v, col) in enumerate(cells):
        cx = RIGHT - cw * i - cw / 2
        c.text((cx, y + 16), k, 18, MUT, "ca")
        c.num((cx, y + 48), money(v), 25, col, "ma", bold=True)
    return y + 96


def page1(width=None, scale=2, rows=None, close=False, month_label="07/2026", month_rows=None,
          page_label="صفحة 1 من 8", note="يتبع…"):
    """Draw page one. Returns the image at `width` px wide if given."""
    global TABLE_TOP
    c = Canvas(Image.new("RGB", (round(A4W * scale), round(A4H * scale)), "#FFFFFF"), scale)

    # ---------- brand band ----------
    c.rect([0, 0, A4W, 132], GREEN)
    c.text((RIGHT, 26), "كشف حساب مالي شامل", 42, "#FFFFFF", "ra", bold=True)
    c.text((RIGHT, 82), "تطبيق حساب العامل الذكي", 22, "#D8F3E6", "ra")
    c.text((MX, 26), "31/12/2026", 24, "#FFFFFF", "la")
    c.text((MX, 62), "من 07/07/2026", 20, "#D8F3E6", "la")

    # ---------- employee facts ----------
    box_top, box_bot = 164, 344
    c.rrect([MX, box_top, RIGHT, box_bot], 14, outline=LINE, width=2)
    facts = [
        ("الموظف", EMPLOYEE), ("رقم الهاتف", PHONE), ("أول يوم عمل", FIRST_DAY),
        ("الراتب الشهري", f"{money(MONTHLY)} ريال"), ("الأجر اليومي", f"{money(DAILY)} ريال"),
        ("الرصيد الافتتاحي", f"{money(OPENING)} ريال"),
    ]
    span = (RIGHT - MX - 48) / 3
    for i, (k, v) in enumerate(facts):
        cx_right = RIGHT - 24 - (i % 3) * span
        cy = box_top + 26 + (i // 3) * 82
        c.text((cx_right, cy), k, 19, MUT, "ra")
        c.text((cx_right, cy + 28), v, 27, INK, "ra", bold=True)

    # ---------- period summary ----------
    y = 380
    c.text((RIGHT, y), f"ملخص الفترة · {DAYS_WORKED} يوم عمل", 30, INK, "ra", bold=True)
    y += 46
    summary = [  # label, amount, colour of its operation type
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
        c.text((cx_right, cy), k, 21, MUT, "ra")
        vx = cx_right - c.tw(k, 21) - 18
        c.num((vx, cy - 2), money(v), 23, col, "ra")

    # ---------- total bar ----------
    y += 3 * 44 + 18
    c.rrect([MX, y, RIGHT, y + 88], 12, fill=GREEN)
    c.text((RIGHT - 28, y + 28), "الإجمالي المستحق لك", 26, "#FFFFFF", "ra")
    c.text((MX + 28, y + 22), "ريال يمني", 22, "#D8F3E6", "la")
    c.num((MX + 28 + c.tw("ريال يمني", 22) + 16, y + 14), "238,250", 40, "#FFFFFF", "la")

    # ---------- ledger ----------
    y += 88 + 26
    c.text((RIGHT, y), "كل المبالغ بالريال اليمني · السالب خصم", 19, MUT, "ra")
    y += 32
    TABLE_TOP = y
    xs = _cell_x()
    hh = 58
    c.rrect([MX, y, RIGHT, y + hh], 8, fill=HEAD)
    for i, (label, _, col) in enumerate(COLS):
        xr, xl = xs[i]
        c.text(((xr + xl) / 2, y + 14), label, 21, "#FFFFFF", "ca")
        if col:
            c.rrect([xl + 18, y + hh - 10, xr - 18, y + hh - 5], 3, fill=col)
    y += hh

    rh = 40
    bal = OPENING
    body = rows if rows is not None else ROWS
    for i, (date, desc, acc, spd, wd, absd) in enumerate(body):
        if acc:
            bal += acc
        if spd:
            bal -= spd
        if wd:
            bal -= wd
        if absd:
            bal -= absd
        if i % 2 == 0:
            c.rect([MX, y, RIGHT, y + rh], ZEBRA)
        cells = [
            (fit(c, date, 19, COLS[0][1] - 28), INK, "ra"),
            (fit(c, desc, 19, COLS[1][1] - 28), INK, "ra"),
            (money(acc) if acc else "—", GREEN if acc else DASH, "la"),
            (money(-spd) if spd else "—", BLUE if spd else DASH, "la"),
            (money(-wd) if wd else "—", VIOLET if wd else DASH, "la"),
            (money(-absd) if absd else "—", AMBER if absd else DASH, "la"),
            (money(bal), INK, "la"),
        ]
        for j, (t, col, an) in enumerate(cells):
            xr, xl = xs[j]
            if an == "la":
                c.num((xl + 14, y + 8), t, 21, col, "la", bold=(j == len(cells) - 1))
            else:
                c.text((xr - 14, y + 8), t, 20, col, "ra")
        c.line([(MX, y + rh), (RIGHT, y + rh)], LINE, 1)
        y += rh

    if close:
        # totals come from the whole month, not from the rows visible on this page
        y = month_band(c, y + 20, month_rows if month_rows is not None else july(),
                       bal, month_label)

    # ---------- footer ----------
    c.line([(MX, 1690), (RIGHT, 1690)], LINE, 2)
    c.text((A4W / 2, 1706), page_label, 21, MUT, "ca")
    c.text((RIGHT, 1706), f"{EMPLOYEE} · كشف حساب", 19, MUT, "ra")
    c.text((MX, 1706), note, 19, MUT, "la")

    im = c.im
    if width and width != im.width:
        im = im.resize((width, round(width * A4H / A4W)), Image.LANCZOS)
    return im


if __name__ == "__main__":
    out = "deliverables/design"
    os.makedirs(out, exist_ok=True)
    hd = page1(scale=2)                      # 2480 x 3508 — A4 at 300 dpi
    hd.save(f"{out}/05_statement_new.png")
    full = july()
    tail = [r for r in full if r[0] >= "20/07/2026"]
    last = page1(scale=2, rows=tail, close=True, month_rows=full,
                 page_label="صفحة 8 من 8", note="نهاية الشهر")
    last.save(f"{out}/05d_month_close.png")
    # two crops at native resolution, so zooming on a phone stays sharp
    top = round(1000 * 2)
    hd.crop((0, 0, hd.width, round(700 * 2))).save(f"{out}/05b_statement_head.png")
    hd.crop((0, round(TABLE_TOP * 2) - 140, hd.width, round(TABLE_TOP * 2) + 700)).save(
        f"{out}/05c_statement_table.png")
    print("statement ok", hd.size)
