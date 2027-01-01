# -*- coding: utf-8 -*-
"""Every screen of the proposal, in both themes."""
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import render as R
import statement as ST
from PIL import Image, ImageDraw

W, H, M = R.W, R.H, 48
THEMES = R.THEMES
text, num, tw, nw, card = R.text, R.num, R.tw, R.nw, R.card
icon_menu, icon_mic, icon_cal, icon_doc, icon_chart = (
    R.icon_menu, R.icon_mic, R.icon_cal, R.icon_doc, R.icon_chart)
icon_grid, icon_sun, icon_moon, icon_arrow = (
    R.icon_grid, R.icon_sun, R.icon_moon, R.icon_arrow)


# ---------------------------------------------------------------- primitives
_BASE = {}


def screen(mode, title, subtitle=None, close=False, modal=False):
    th = THEMES[mode]
    base = R.new_canvas(th["bg"])
    R.status_bar(R.Sd(base), th)
    _BASE["im"] = base
    im = Image.new("RGBA", base.size, (0, 0, 0, 0)) if modal else base
    d = R.Sd(im)
    y = 200 if modal else 96
    text(d, (W - M, y), title, 44, th["text"], "ra", bold=True)
    if subtitle:
        text(d, (W - M, y + 56), subtitle, 27, th["muted"])
    if modal:
        x0, y0 = M + 4, y + 6
        d.ellipse([x0, y0, x0 + 68, y0 + 68], outline=th["line"], width=2)
        if close:
            d.line([x0 + 24, y0 + 24, x0 + 44, y0 + 44], fill=th["muted"], width=3)
            d.line([x0 + 24, y0 + 44, x0 + 44, y0 + 24], fill=th["muted"], width=3)
        else:
            d.line([x0 + 44, y0 + 22, x0 + 24, y0 + 34], fill=th["muted"], width=3)
            d.line([x0 + 24, y0 + 34, x0 + 44, y0 + 46], fill=th["muted"], width=3)
    else:
        d.ellipse([M, y + 4, M + 76, y + 80], outline=th["line"], width=2)
        (icon_sun if mode == "night" else icon_moon)(d, M + 38, y + 42, th["muted"])
    return im, d, th, (320 if modal else 208)


def btn(d, th, box, label, kind="primary", size=31):
    x0, y0, x1, y1 = box
    if kind == "primary":
        d.rounded_rectangle(box, radius=(y1 - y0) // 2, fill=th["accent"])
        text(d, ((x0 + x1) / 2, y0 + (y1 - y0) / 2 - size * 0.72), label, size,
             "#0A0F17" if th["bg"] == "#0A0F17" else "#FFFFFF", "ca", bold=True)
    elif kind == "ghost":
        d.rounded_rectangle(box, radius=(y1 - y0) // 2, outline=th["line"], width=2)
        text(d, ((x0 + x1) / 2, y0 + (y1 - y0) / 2 - size * 0.72), label, size,
             th["muted"], "ca")
    elif kind == "danger":
        d.rounded_rectangle(box, radius=(y1 - y0) // 2, outline=th["danger"], width=2)
        text(d, ((x0 + x1) / 2, y0 + (y1 - y0) / 2 - size * 0.72), label, size,
             th["danger"], "ca")


def seg(d, th, y, items, active, h=78):
    """One control: light track, one accent pill for the active item."""
    d.rounded_rectangle([M, y, W - M, y + h], radius=h // 2, fill=th["surface2"])
    gap = 8
    w = (W - 2 * M - gap * (len(items) - 1)) / len(items)
    for i, s in enumerate(items):
        x0 = W - M - w - i * (w + gap)
        on = (i == active)
        if on:
            d.rounded_rectangle([x0, y + 6, x0 + w, y + h - 6], radius=(h - 12) // 2,
                                fill=th["accent"])
        text(d, (x0 + w / 2, y + h / 2 - 20), s, 27,
             ("#0A0F17" if th["bg"] == "#0A0F17" else "#FFFFFF") if on else th["muted"], "ca")
    return y + h


def tabs(d, th, y, items, active):
    """Secondary choice: text tabs with one accent underline."""
    w = (W - 2 * M) / len(items)
    for i, s in enumerate(items):
        cx = W - M - w * i - w / 2
        on = (i == active)
        text(d, (cx, y), s, 28, th["accent"] if on else th["muted"], "ca", bold=on)
        if on:
            d.rounded_rectangle([cx - 34, y + 46, cx + 34, y + 52], radius=3, fill=th["accent"])
    d.line([M, y + 66, W - M, y + 66], fill=th["line"], width=2)
    return y + 84


def footer_hint(d, th, t="تطبيق حساب العامل الذكي · الإصدار 1.3.3.3"):
    pass


def finish(d, th, y_end):
    """Draw the sheet behind the content, tall enough to hold it."""
    layer = d._image if hasattr(d, "_image") else None
    base = _BASE.get("im")
    if layer is None or layer.mode != "RGBA":
        return base if base is not None else layer
    # a sheet always touches the bottom edge; only its top corners are round
    dd = R.Sd(base)
    dd.rounded_rectangle([0, 120, W, H + 60], radius=44, fill=th["surface"])
    dd.rounded_rectangle([W / 2 - 60, 148, W / 2 + 60, 158], radius=6, fill=th["line"])
    base.paste(layer, (0, 0), layer)
    return base


def section(d, th, y, t, action=None):
    text(d, (W - M, y), t, 32, th["text"], "ra", bold=True)
    if action:
        text(d, (M, y + 6), action, 26, th["accent"], "la")
    return y + 54


def field(d, th, y, label, value, icon=None, h=118):
    card(d, [M, y, W - M, y + h], th, r=24)
    text(d, (W - M - 30, y + 16), label, 25, th["muted"])
    text(d, (W - M - 30, y + 56), value, 30, th["text"])
    if icon:
        d.ellipse([M + 20, y + h / 2 - 32, M + 84, y + h / 2 + 32], fill=th["surface2"])
        icon(d, M + 52, y + h / 2, th["muted"])
    return y + h + 18


def togglerow(d, th, y, label, sub, on, h=120):
    card(d, [M, y, W - M, y + h], th, r=24)
    text(d, (W - M - 32, y + 16), label, 29, th["text"], "ra", bold=True)
    if sub:
        text(d, (W - M - 32, y + 62), sub, 24, th["muted"])
    cx, cy = M + 70, y + h / 2
    d.rounded_rectangle([cx - 44, cy - 24, cx + 44, cy + 24], radius=24,
                        fill=th["accent"] if on else th["line"])
    d.ellipse([cx + (10 if on else -34), cy - 18, cx + (46 if on else -2), cy + 18],
              fill="#FFFFFF" if th["bg"] == "#0A0F17" else "#FFFFFF")
    return y + h + 16


def listrow(d, th, y, title, sub, amount=None, color=None, h=126, kind=None):
    card(d, [M, y, W - M, y + h], th, r=24)
    tx = W - M - 28
    if kind:
        # same colour the home screen uses for this operation type
        d.ellipse([W - M - 40, y + 34, W - M - 24, y + 50], fill=kind)
        tx = W - M - 50
    text(d, (tx, y + 20), title, 30, th["text"], "ra", bold=True)
    text(d, (tx, y + 66), sub, 24, th["muted"])
    if amount:
        if amount[0] in "+−-0123456789":
            cw = tw("ريال يمني", 24)
            text(d, (M + 30, y + 46), "ريال يمني", 24, th["muted"], "la")
            num(d, (M + 30 + cw + 8, y + 40), amount, 31, color or th["text"], "la")
        else:
            text(d, (M + 30, y + 44), amount, 27, color or th["muted"], "la")
    return y + h + 14


def empty(d, th, y, msg):
    d.ellipse([W / 2 - 46, y, W / 2 + 46, y + 92], fill=th["surface2"])
    icon_doc(d, W / 2, y + 46, th["muted"])
    text(d, (W / 2, y + 116), msg, 27, th["muted"], "center")
    return y + 190


def nav(d, th, active=0):
    ny = H - 176
    d.rectangle([0, ny, W, H], fill=th["nav"])
    d.line([0, ny, W, ny], fill=th["line"], width=2)
    items = [("الرئيسية", icon_grid), ("العمليات", icon_doc),
             ("التقارير", icon_chart), ("المزيد", icon_menu)]
    cw = W / 4
    for i, (lb, ic) in enumerate(items):
        cx = W - cw * i - cw / 2
        col = th["accent"] if i == active else th["muted"]
        ic(d, cx, ny + 58, col)
        text(d, (cx, ny + 92), lb, 24, col, "ca")
        if i == active:
            d.rounded_rectangle([cx - 16, ny + 132, cx + 16, ny + 138], radius=3,
                                fill=th["accent"])


# ---------------------------------------------------------------- screens
def mark(d, cx, cy, col, faint, bw=200, h=26, gap=16):
    """The brand mark: three bars, the same ones the home screen draws."""
    total = 3 * h + 2 * gap
    y = cy - total / 2
    for frac in (1.0, 0.66, 0.38):
        x0 = cx + bw / 2
        d.rounded_rectangle([x0 - bw, y, x0, y + h], radius=h / 2, fill=faint)
        d.rounded_rectangle([x0 - bw * frac, y, x0, y + h], radius=h / 2, fill=col)
        y += h + gap


def icon_eye(d, cx, cy, c):
    d.arc([cx - 22, cy - 16, cx + 22, cy + 16], 200, 340, fill=c, width=3)
    d.arc([cx - 22, cy - 16, cx + 22, cy + 16], 20, 160, fill=c, width=3)
    d.ellipse([cx - 6, cy - 6, cx + 6, cy + 6], fill=c)


def icon_finger(d, cx, cy, c):
    for i, r in enumerate((10, 17, 24)):
        d.arc([cx - r, cy - r - 4, cx + r, cy + r - 4], 200, 340, fill=c, width=3)


def login(mode):
    """Front door: one primary action, one shortcut, everything else demoted."""
    im, d, th, y = screen(mode, "", "")
    y = 210
    mark(d, W / 2, y, th["accent"], th["surface2"])
    text(d, (W / 2, y + 120), "حساب العامل الذكي", 40, th["text"], "ca", bold=True)
    text(d, (W / 2, y + 180), "سجّل دخولك لمتابعة رصيدك", 26, th["muted"], "ca")

    y += 300
    y = field(d, th, y, "البريد الإلكتروني", "husam@example.com", icon=icon_doc)
    y = field(d, th, y, "كلمة المرور", "••••••••", icon=icon_eye)
    y += 4
    text(d, (M + 8, y + 16), "نسيت كلمة المرور؟", 25, th["accent"], "la")
    y += 84

    btn(d, th, [M, y, W - M, y + 100], "تسجيل الدخول")
    y += 124
    # one shortcut, quieter than the primary
    d.rounded_rectangle([M, y, W - M, y + 92], radius=46, outline=th["line"], width=2)
    icon_finger(d, W / 2 + 150, y + 44, th["accent"])
    text(d, (W / 2 + 110, y + 24), "الدخول بالبصمة", 29, th["text"], "ra")
    y += 130

    text(d, (W / 2, y), "أو", 24, th["muted"], "ca")
    d.line([M, y + 34, W / 2 - 40, y + 34], fill=th["line"], width=2)
    d.line([W / 2 + 40, y + 34, W - M, y + 34], fill=th["line"], width=2)
    y += 66
    half = (W - 2 * M - 16) / 2
    btn(d, th, [M, y, M + half, y + 84], "الهاتف", "ghost", 27)
    btn(d, th, [M + half + 16, y, W - M, y + 84], "Google", "ghost", 27)

    y = H - 250
    text(d, (W / 2, y), "ليس لديك حساب؟", 26, th["muted"], "ca")
    text(d, (W / 2, y + 46), "إنشاء حساب جديد", 27, th["accent"], "ca", bold=True)
    text(d, (W / 2, y + 118), "بياناتك ومزامنتك محفوظة بأمان", 22, th["muted"], "ca")
    return finish(d, th, H - 20)


def verify(mode):
    """The second step of a phone sign-in: four digits and a countdown."""
    im, d, th, y = screen(mode, "رمز التحقق", "أرسلناه إلى 77•••3570", close=True, modal=True)
    y += 40
    mark(d, W / 2, y + 40, th["accent"], th["surface2"], bw=120, h=16, gap=10)
    y += 190
    text(d, (W - M, y), "أدخل الرمز المكوّن من أربعة أرقام", 27, th["muted"], "ra")
    y += 60
    bw2 = (W - 2 * M - 3 * 20) / 4
    for i in range(4):
        x0 = W - M - bw2 - i * (bw2 + 20)
        on = (i == 1)          # the first empty box carries the cursor
        card(d, [x0, y, x0 + bw2, y + 118], th, r=22,
             outline=th["accent"] if on else th["line"],
             w=3 if on else 2)
        if i == 0:
            num(d, (x0 + bw2 / 2, y + 30), "1", 44, th["text"], "ma")
        elif on:
            d.rounded_rectangle([x0 + bw2 / 2 - 3, y + 40, x0 + bw2 / 2 + 3, y + 80],
                                radius=3, fill=th["accent"])
    y += 160
    text(d, (W - M, y), "إعادة الإرسال بعد 0:42", 25, th["muted"], "ra")
    text(d, (W - M, y + 54), "لم يصلك الرمز؟ تحقّق من رقم الهاتف", 24, th["muted"], "ra")
    # the action sits where the thumb is, not under the content
    btn(d, th, [M, H - 300, W - M, H - 200], "تأكيد الرمز")
    text(d, (W / 2, H - 150), "غيّر الرقم", 26, th["accent"], "ca")
    return finish(d, th, H - 40)


def plans(mode):
    im, d, th, y = screen(mode, "ابدأ الآن", "تطبيق حساب العامل الذكي")
    y += 20
    cards = [("الحساب الفردي", "عامل واحد، بلا حد للعمليات", "مجاناً 20 يوماً", True),
             ("حساب المؤسسة", "موظفون ورواتب وورديات", "5 ريال للعامل", False)]
    for title, sub, badge, on in cards:
        card(d, [M, y, W - M, y + 186], th, r=30,
             outline=th["accent"] if on else th["line"], w=3 if on else 2)
        d.ellipse([W - M - 74, y + 32, W - M - 30, y + 76],
                  fill=th["accent"] if on else th["surface2"])
        if on:
            d.line([W - M - 62, y + 54, W - M - 54, y + 64], fill="#0A0F17", width=4)
            d.line([W - M - 54, y + 64, W - M - 40, y + 42], fill="#0A0F17", width=4)
        text(d, (W - M - 96, y + 26), title, 33, th["text"], "ra", bold=True)
        text(d, (W - M - 96, y + 78), sub, 25, th["muted"])
        d.rounded_rectangle([W - M - 356, y + 124, W - M - 96, y + 170], radius=23,
                            fill=th["surface2"])
        text(d, (W - M - 226, y + 132), badge, 22, th["muted"], "center")
        y += 202
    y += 24
    btn(d, th, [M, y, W - M, y + 108], "ابدأ التجربة المجانية")
    y += 128
    btn(d, th, [M, y, W - M, y + 100], "تسجيل الدخول", kind="ghost")
    return finish(d, th, y + 100)


def signup(mode):
    im, d, th, y = screen(mode, "إنشاء حساب", "اختر طريقة التسجيل المناسبة لك", close=True, modal=True)
    y = seg(d, th, y, ["حساب جديد", "لدي حساب"], 0) + 18
    y = tabs(d, th, y, ["البريد", "الهاتف", "Google"], 0) + 16
    y = field(d, th, y, "الاسم الكامل", "حسام الدين الحطامي")
    y = field(d, th, y, "البريد الإلكتروني", "husam@example.com")
    y = field(d, th, y, "كلمة المرور", "••••••••")
    y += 8
    text(d, (W - M, y + 6), "بإتمام التسجيل توافق على شروط الاستخدام.", 23, th["muted"])
    y += 54
    btn(d, th, [M, y, W - M, y + 108], "إنشاء الحساب")
    return finish(d, th, y + 108)


def operations(mode):
    im, d, th, y = screen(mode, "العمليات", "01/12/2026 – 31/12/2026")
    y = seg(d, th, y, ["الكل", "صرفة", "سحبية", "إيداع"], 0, h=72) + 20
    card(d, [M, y, W - M, y + 150], th, r=26)
    text(d, (W - M - 32, y + 20), "صافي الحركة هذا الشهر", 26, th["muted"])
    num(d, (W - M - 32, y + 62), "−35,000", 50, th["danger"], "ra")
    text(d, (M + 32, y + 80), "12 عملية", 26, th["muted"], "la")
    y += 172
    K = dict(blue=th["cat_blue"], violet=th["cat_violet"],
             green=th["accent"], amber=th["amber"])
    rows = [("صرفة", "31/12/2026", "−1,500", th["danger"], K["blue"]),
            ("سحبية", "21/12/2026", "−50,000", th["danger"], K["violet"]),
            ("إيداع", "18/12/2026", "+25,000", th["accent"], K["green"]),
            ("غياب", "16/12/2026", "بلا خصم", th["muted"], K["amber"]),
            ("صرفة", "15/12/2026", "−1,500", th["danger"], K["blue"]),
            ("سحبية", "11/12/2026", "−10,000", th["danger"], K["violet"]),
            ("إيداع", "05/12/2026", "+50,000", th["accent"], K["green"])]
    for t1, t2, am, c, k in rows:
        y = listrow(d, th, y, t1, t2, am, c, kind=k)
    nav(d, th, 1)
    return im


def leaves(mode):
    im, d, th, y = screen(mode, "الإجازات", "سجل الإجازات وأثرها على الراتب")
    y += 8
    card(d, [M, y, W - M, y + 214], th, r=30, outline=th["amber"], w=2)
    text(d, (W - M - 32, y + 24), "العامل في إجازة حالياً", 32, th["text"], "ra", bold=True)
    text(d, (W - M - 32, y + 74), "من 21/10/2026 حتى اليوم", 25, th["muted"])
    text(d, (W - M - 32, y + 114), "لا تُحتسب صرفيات تلقائية خلال الإجازة", 25, th["muted"])
    btn(d, th, [W - M - 320, y + 156, W - M - 24, y + 198], "إنهاء الإجازة", size=23)
    y += 244
    y = section(d, th, y, "الإجازات المسجلة", "إضافة")
    rows = [("إجازة سنوية", "21/10/2026 · مستمرة", "72 يوم"),
            ("إجازة مرضية", "03/09/2026 · 4 أيام", "4 أيام"),
            ("إجازة اضطرارية", "11/07/2026 · يوم واحد", "يوم")]
    for t1, t2, d3 in rows:
        card(d, [M, y, W - M, y + 126], th, r=24)
        text(d, (W - M - 28, y + 20), t1, 30, th["text"], "ra", bold=True)
        text(d, (W - M - 28, y + 66), t2, 24, th["muted"])
        text(d, (M + 30, y + 44), d3, 27, th["accent"], "la")
        y += 140
    nav(d, th, 3)
    return im


def schedule(mode):
    im, d, th, y = screen(mode, "الدوام والورديات", "ساعات العمل وأيام الأسبوع", close=True, modal=True)
    y = seg(d, th, y, ["الورديات", "ساعات الدوام"], 0) + 20
    d.rounded_rectangle([M, y, W - M, y + 92], radius=22, fill=th["surface2"])
    text(d, (W / 2, y + 26), "7 أيام دوام · 0 عطلة · 84 ساعة أسبوعياً", 25, th["accent"], "center")
    y += 116
    shifts = [("الوردية الصباحية", "08:00 – 12:00", "4 ساعات", True),
              ("الوردية المسائية", "14:00 – 18:00", "4 ساعات", True),
              ("الوردية الليلية", "20:00 – 00:00", "4 ساعات", False)]
    for name, span, dur, on in shifts:
        card(d, [M, y, W - M, y + 150], th, r=26)
        text(d, (W - M - 30, y + 18), name, 30, th["text"], "ra", bold=True)
        text(d, (W - M - 30, y + 64), span, 26, th["muted"])
        text(d, (M + 30, y + 108), "تعديل", 23, th["muted"], "la")
        text(d, (M + 140, y + 108), "حذف", 23, th["muted"], "la")
        cx, cy = M + 70, y + 44
        d.rounded_rectangle([cx - 36, cy - 20, cx + 36, cy + 20], radius=20,
                            fill=th["accent"] if on else th["line"])
        d.ellipse([cx + (8 if on else -28), cy - 15, cx + (38 if on else 2), cy + 15],
                  fill="#FFFFFF")
        y += 164
    btn(d, th, [M, y, W - M, y + 104], "إضافة وردية")
    return finish(d, th, y + 104)


def account(mode):
    im, d, th, y = screen(mode, "الحساب والمزامنة", "حسابك وبياناتك على الجهاز", close=True, modal=True)
    y = seg(d, th, y, ["الحساب", "المزامنة", "الدعوات"], 0) + 20
    y = field(d, th, y, "البريد الإلكتروني", "husam770315173@gmail.com")
    y = field(d, th, y, "الاسم الظاهر", "مدير النظام حسام الحطامي")
    y = togglerow(d, th, y, "المزامنة التلقائية", "عند توفر الاتصال", True)
    d.rounded_rectangle([M, y, W - M, y + 96], radius=22, fill=th["surface2"])
    text(d, (W - M - 30, y + 16), "آخر مزامنة", 24, th["muted"])
    text(d, (W - M - 30, y + 50), "31/12/2026 · 6:49 م", 27, th["text"])
    y += 124
    btn(d, th, [M, y, W - M, y + 104], "مزامنة الآن")
    y += 124
    btn(d, th, [M, y, W - M, y + 100], "تسجيل الخروج", kind="danger")
    return finish(d, th, y + 100)


def settings(mode):
    im, d, th, y = screen(mode, "الإعدادات", "المظهر والتنبيهات والحماية", close=True, modal=True)
    y = section(d, th, y, "المظهر")
    y = seg(d, th, y, ["نهاري", "ليلي", "تلقائي"], 2) + 22
    y = section(d, th, y, "التنبيهات")
    y = togglerow(d, th, y, "تنبيهات العمليات", "إشعار عند كل عملية", True)
    y = togglerow(d, th, y, "التذكير اليومي", "الساعة 8 مساءً", False)
    y = section(d, th, y, "الحماية")
    y = togglerow(d, th, y, "قفل التطبيق", "رمز PIN عند كل فتح", True)
    y += 10
    btn(d, th, [M, y, W - M, y + 106], "حفظ التغييرات")
    return finish(d, th, y + 106)


def reports(mode):
    im, d, th, y = screen(mode, "التقارير", "اختر الفترة والصيغة", close=True, modal=True)
    y = field(d, th, y, "من تاريخ", "01/12/2026", icon=icon_cal)
    y = field(d, th, y, "إلى تاريخ", "31/12/2026", icon=icon_cal)
    y = section(d, th, y, "نوع التقرير")
    y = seg(d, th, y, ["كشف الأرصدة", "العمليات", "الغياب"], 0, h=72) + 22
    y = togglerow(d, th, y, "إظهار الملخص", "أعلى كل صفحة", True)
    y += 8
    btn(d, th, [M, y, W - M, y + 106], "معاينة التقرير")
    y += 126
    btn(d, th, [M, y, W - M, y + 100], "حفظ PDF", kind="ghost")
    return finish(d, th, y + 100)


def admin(mode):
    im, d, th, y = screen(mode, "لوحة الإدارة", "المستخدمون والعمال والمدفوعات", close=True, modal=True)
    kpis = [("المستخدمون", "3"), ("العمال", "2"), ("المدفوعات", "0"), ("التحصيل", "0")]
    gap = 12
    w = (W - 2 * M - gap * 3) / 4
    for i, (lb, v) in enumerate(kpis):
        x0 = W - M - w - i * (w + gap)
        card(d, [x0, y, x0 + w, y + 118], th, r=22)
        num(d, (x0 + w - 20, y + 12), v, 34, th["text"], "ra")
        text(d, (x0 + w - 20, y + 68), lb, 21, th["muted"])
    y += 140
    y = seg(d, th, y, ["المستخدمون", "العمال", "المدفوعات"], 0, h=70) + 18
    card(d, [M, y, W - M, y + 92], th, r=22)
    text(d, (W - M - 30, y + 24), "ابحث بالاسم أو البريد", 26, th["muted"])
    y += 118
    users = [("حسام الدين الحطامي", "مدير النظام · نشط", "3 عمليات"),
             ("عمار العريفي", "حساب فردي · 178 عملية", "2 جهاز"),
             ("Husam Alhattami", "حساب مؤسسة · تجريبية", "1 جهاز"),
             ("سالم بن سعيد", "حساب فردي · غير نشط", "0 عملية")]
    for n, sub, meta in users:
        card(d, [M, y, W - M, y + 148], th, r=24)
        text(d, (W - M - 28, y + 16), n, 29, th["text"], "ra", bold=True)
        text(d, (W - M - 28, y + 58), sub, 24, th["muted"])
        text(d, (W - M - 28, y + 96), meta, 23, th["muted"])
        btn(d, th, [M + 24, y + 92, M + 196, y + 134], "إدارة", kind="ghost", size=23)
        y += 162
    text(d, (W - M, y), "عرض 4 من 4", 23, th["muted"], "ra")
    return finish(d, th, y + 40)


def subscriptions(mode):
    im, d, th, y = screen(mode, "الباقات والاشتراك", "حسابك الحالي وما بعده", close=True, modal=True)
    card(d, [M, y, W - M, y + 196], th, r=30, outline=th["accent"], w=2)
    text(d, (W - M - 30, y + 24), "حساب فردي", 33, th["text"], "ra", bold=True)
    text(d, (W - M - 30, y + 72), "نشط حتى 05/01/2027", 25, th["muted"])
    num(d, (W - M - 30, y + 116), "20 يوم", 38, th["accent"], "ra")
    y += 220
    plans_ = [("مؤسسة صغيرة", "5 عمال", "7,500 ريال"),
              ("مؤسسة", "10 عمال", "14,000 ريال"),
              ("مؤسسة كبيرة", "20 عامل", "25,000 ريال")]
    for n, cap, price in plans_:
        card(d, [M, y, W - M, y + 148], th, r=24)
        text(d, (W - M - 28, y + 18), n, 29, th["text"], "ra", bold=True)
        text(d, (W - M - 28, y + 62), cap, 24, th["muted"])
        num(d, (W - M - 28, y + 98), price, 27, th["text"], "ra")
        btn(d, th, [M + 24, y + 90, M + 230, y + 132], "ترقية", size=23)
        y += 162
    return finish(d, th, y)


def drawer(mode):
    im, d, th, y = screen(mode, "القائمة", "تطبيق حساب العامل الذكي")
    y += 10
    groups = [("الحساب", [("الحساب والمزامنة", True), ("الباقات والاشتراك", False)]),
              ("الإدارة", [("الإعدادات", True), ("الدوام والورديات", True),
                          ("الإجازات", True), ("حسابات العمال", False)]),
              ("التقارير", [("التقارير", True), ("النسخ الاحتياطي", True)]),
              ("المساعدة", [("معلومات المطور", False), ("دليل الاستخدام", False)])]
    for g, items in groups:
        text(d, (W - M, y), g, 23, th["muted"], "ra")
        y += 42
        for lb, st in items:
            text(d, (W - M - 66, y + 8), lb, 29, th["text"], "ra")
            cx, cy = W - M - 20, y + 28
            if st:
                icon_doc(d, cx, cy, th["muted"])
            else:
                d.ellipse([cx - 12, cy - 2, cx, cy + 10], fill=th["accent"])
            d.line([W - M, y + 60, M, y + 60], fill=th["line"], width=2)
            y += 72
        y += 16
    return im


def backup(mode):
    im, d, th, y = screen(mode, "النسخ الاحتياطي", "احفظ بياناتك واستعدها", close=True, modal=True)
    card(d, [M, y, W - M, y + 170], th, r=28)
    text(d, (W - M - 30, y + 22), "آخر نسخة محفوظة", 26, th["muted"])
    text(d, (W - M - 30, y + 64), "31/12/2026 · 6:49 م", 30, th["text"])
    text(d, (W - M - 30, y + 116), "الحجم 48 ساعة · داخل الجهاز", 24, th["muted"])
    y += 200
    text(d, (W - M, y), "النسخة تُحفظ محلياً على هذا الجهاز فقط.", 23, th["muted"])
    y += 56
    btn(d, th, [M, y, W - M, y + 106], "حفظ نسخة كاملة")
    y += 126
    btn(d, th, [M, y, W - M, y + 98], "تصدير إلى ملف", kind="ghost")
    y += 118
    btn(d, th, [M, y, W - M, y + 98], "استعادة من ملف", kind="ghost")
    return finish(d, th, y + 98)


def about(mode):
    im, d, th, y = screen(mode, "معلومات المطور", "تطبيق حساب العامل الذكي", close=True, modal=True)
    y += 10
    d.ellipse([W / 2 - 74, y, W / 2 + 74, y + 148], outline=th["line"], width=2)
    icon_doc(d, W / 2, y + 74, th["accent"])
    y += 186
    card(d, [M, y, W - M, y + 182], th, r=28)
    text(d, (W - M - 30, y + 22), "الإصدار", 24, th["muted"])
    text(d, (W - M - 30, y + 58), "1.3.3.3 · بناء 133", 28, th["text"])
    text(d, (W - M - 30, y + 110), "المطوّر", 24, th["muted"])
    text(d, (W - M - 30, y + 146), "حسام الدين الحطامي", 28, th["text"])
    y += 210
    card(d, [M, y, W - M, y + 168], th, r=28)
    text(d, (W - M - 30, y + 20), "husamalhattami100@gmail.com", 25, th["text"], "ra")
    text(d, (W - M - 30, y + 66), "+967 778383570", 25, th["text"], "ra")
    text(d, (W - M - 30, y + 114), "نستقبل ملاحظاتك وأعطالك", 23, th["muted"], "ra")
    return finish(d, th, y + 168)


def report_pdf(mode):
    """The statement as the user receives it, previewed inside the app."""
    im, d, th, y = screen(mode, "كشف الحساب", "PDF جاهز للمشاركة")
    y += 24
    pw = 660
    sc = R.SCALE
    page = ST.page1(round(pw * sc))
    ph = page.height / sc
    x0 = (W - pw) / 2
    card(d, [x0 - 26, y, x0 + pw + 26, y + ph + 26 + 64], th, r=30)
    im.paste(page, (round(x0 * sc), round((y + 26) * sc)))
    d.rectangle([x0, y + 26, x0 + pw - 1, y + 26 + ph - 1], outline=th["line"])
    text(d, (W / 2, y + ph + 58), "صفحة 1 من 4 · اضغط للمعاينة", 24, th["muted"], "ca")
    y += ph + 26 + 64 + 26

    card(d, [M, y, W - M, y + 158], th, r=26)
    facts = [("النطاق الزمني", "07/07/2026 – 31/12/2026"),
             ("العمليات", "214 عملية"),
             ("الصفحات", "4 صفحات"),
             ("حجم الملف", "412 كيلوبايت")]
    colw = (W - 2 * M) / 2
    for i, (k, v) in enumerate(facts):
        r = W - M - 28 - (i % 2) * colw
        cy = y + 24 + (i // 2) * 74
        text(d, (r, cy), k, 23, th["muted"], "ra")
        text(d, (r, cy + 30), v, 26, th["text"], "ra", bold=True)

    y += 182
    btn(d, th, [M, y, W - M, y + 88], "مشاركة الملف", "primary")
    y += 104
    half = (W - 2 * M - 16) / 2
    btn(d, th, [M, y, M + half, y + 80], "حفظ في الجهاز", "ghost", 27)
    btn(d, th, [M + half + 16, y, W - M, y + 80], "طباعة", "ghost", 27)
    nav(d, th, 2)
    return finish(d, th, y + 80)


SCREENS = [
    ("01_الرئيسية", lambda m: R.home(m)),
    ("02_العمليات", operations),
    ("03_تسجيل_عملية", lambda m: R.sheet(m)),
    ("04_الإجازات", leaves),
    ("05_الدوام_والورديات", schedule),
    ("06_الحساب_والمزامنة", account),
    ("07_الإعدادات", settings),
    ("08_التقارير", reports),
    ("09_النسخ_الاحتياطي", backup),
    ("10_لوحة_الإدارة", admin),
    ("11_الباقات", subscriptions),
    ("12_القائمة", drawer),
    ("13_تسجيل_الدخول", login),
    ("14_اختيار_الخطة", plans),
    ("15_إنشاء_حساب", signup),
    ("16_معلومات_المطور", about),
    ("17_معاينة_التقرير", report_pdf),
    ("18_رمز_التحقق", verify),
]

if __name__ == "__main__":
    os.makedirs("design/screens", exist_ok=True)
    R.set_scale(2)          # 2160 x 4680 — stays sharp when zoomed
    for name, fn in SCREENS:
        fn("night").save(f"design/screens/{name}_night.png")
        fn("day").save(f"design/screens/{name}_day.png")
    print("rendered", len(SCREENS) * 2)
