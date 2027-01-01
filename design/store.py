# -*- coding: utf-8 -*-
"""Play Store promo graphics built from the real app screenshots.

Outputs (deliverables/store/):
  screenshots/01..07_*.png   1080x1920 store screenshots (phone frame + Arabic headline)
  feature_graphic.png        1024x500 store feature graphic
  ايقونات_مقترحة.png         6 icon concepts, drawn in code
  معاينة_الصور.png           contact sheet of the seven screenshots
"""
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import ar as AR
from PIL import Image, ImageDraw, ImageFilter

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "deliverables", "design", "screens")
OUT = os.path.join(ROOT, "deliverables", "store")

NAVY = "#0A0F17"
NAVY2 = "#101B28"
GREEN = "#17B978"
GREEN2 = "#0E8A5A"
WHITE = "#F3F6F8"
MUTED = "#8C99A8"
LINE = "#22303F"
DANGER = "#E5484D"

K = 2                     # global supersampling
AR.SCALE = 1.0            # we scale coordinates ourselves


# ---------------------------------------------------------------- primitives
def tx(img, xy, s, size, color, anchor="right"):
    AR.draw(img, (xy[0] * K, xy[1] * K), s, size * K, color, anchor)


def tw(s, size):
    return AR.width(s, size)


class D:
    def __init__(self, img):
        self.img = img
        self.d = ImageDraw.Draw(img)

    def rr(self, box, r=24, fill=None, outline=None, w=2):
        self.d.rounded_rectangle([v * K for v in box], radius=r * K,
                                 fill=fill, outline=outline, width=max(1, round(w * K)))

    def rect(self, box, fill=None, outline=None, w=2):
        self.d.rectangle([v * K for v in box], fill=fill, outline=outline,
                         width=max(1, round(w * K)))

    def ell(self, box, fill=None, outline=None, w=2):
        self.d.ellipse([v * K for v in box], fill=fill, outline=outline,
                       width=max(1, round(w * K)))

    def line(self, pts, fill=None, w=3):
        self.d.line([v * K for v in pts], fill=fill, width=max(1, round(w * K)))

    def poly(self, pts, fill=None):
        self.d.polygon([v * K for v in pts], fill=fill)


def vgrad(size, top, bottom):
    """Vertical gradient image."""
    w, h = size
    base = Image.new("RGB", (1, h))
    d = ImageDraw.Draw(base)

    def rgb(hx):
        hx = hx.lstrip("#")
        return tuple(int(hx[i:i + 2], 16) for i in (0, 2, 4))

    a, b = rgb(top), rgb(bottom)
    for y in range(h):
        t = y / max(1, h - 1)
        d.point((0, y), tuple(round(a[i] + (b[i] - a[i]) * t) for i in range(3)))
    return base.resize((w, h))


def glow(img, xy, r, color=GREEN, alpha=70, blur=120):
    """Soft radial light."""
    layer = Image.new("RGBA", img.size, (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    cx, cy = xy[0] * K, xy[1] * K
    rr = r * K
    col = tuple(int(color.lstrip("#")[i:i + 2], 16) for i in (0, 2, 4))
    d.ellipse([cx - rr, cy - rr, cx + rr, cy + rr], fill=col + (alpha,))
    layer = layer.filter(ImageFilter.GaussianBlur(blur))
    img.alpha_composite(layer) if img.mode == "RGBA" else img.paste(
        Image.alpha_composite(img.convert("RGBA"), layer).convert("RGB"), (0, 0))


def shadow(img, box, r=48, blur=36, alpha=110, dy=26):
    layer = Image.new("RGBA", img.size, (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    b = [box[0] * K, (box[1] + dy) * K, box[2] * K, (box[3] + dy) * K]
    d.rounded_rectangle(b, radius=r * K, fill=(0, 0, 0, alpha))
    layer = layer.filter(ImageFilter.GaussianBlur(blur))
    base = img.convert("RGBA")
    base.alpha_composite(layer)
    if img.mode != "RGBA":
        img.paste(base.convert("RGB"), (0, 0))


def screen_shot(name):
    return Image.open(os.path.join(SRC, name)).convert("RGB")


def paste_round(dst, src, box, r):
    """Paste src into dst at box with rounded corners."""
    w = round(box[2] - box[0])
    h = round(box[3] - box[1])
    im = src.resize((round(w * K), round(h * K)), Image.LANCZOS)
    mask = Image.new("L", im.size, 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, im.size[0] - 1, im.size[1] - 1],
                                           radius=r * K, fill=255)
    dst.paste(im, (round(box[0] * K), round(box[1] * K)), mask)


def phone(dst, src, cx, top, w, radius=52, body=14):
    """Draw device body plus the app screen; returns the screen box."""
    h = w * 4680 / 2160
    x0, y0 = cx - w / 2, top
    shadow(dst, [x0 - body, y0 - body, x0 + w + body, y0 + h + body], r=radius + body)
    D(dst).rr([x0 - body, y0 - body, x0 + w + body, y0 + h + body],
              r=radius + body, fill="#05080C", outline=LINE, w=2)
    paste_round(dst, src, [x0, y0, x0 + w, y0 + h], radius)
    D(dst).rr([cx - 78, y0 + 16, cx + 78, y0 + 42], r=13, fill="#05080C")
    return [x0, y0, x0 + w, y0 + h]


# ---------------------------------------------------------------- screenshot
SHOTS = [
    ("01_الرئيسية_night.png", ["كل حساباتك", "في شاشة واحدة"],
     ["الدخل والسحوبات والرصيد — محدَّث لحظياً"]),
    ("03_تسجيل_عملية_night.png", ["سجّل العملية", "في ثوانٍ"],
     ["دخل، سحب، صرفية، غياب — كل شيء محسوب"]),
    ("05_الدوام_والورديات_night.png", ["الغياب محسوب", "باليومية"],
     ["لا جدال في يوم لم يعمل فيه"]),
    ("02_العمليات_night.png", ["سجل لا ينسى", "ولا يخطئ"],
     ["كل حركة بتاريخها وملاحظتها"]),
    ("17_معاينة_التقرير_night.png", ["كشف جاهز", "للطباعة"],
     ["ورقة واحدة يفهمها الطرفان"]),
    ("10_لوحة_الإدارة_night.png", ["أدر عمالك", "من حساب واحد"],
     ["لكل عامل حسابه، ولك حسابك"]),
    ("09_النسخ_الاحتياطي_night.png", ["بياناتك", "في جيبك"],
     ["نسخة كاملة واستعادة في دقيقة"]),
]

W, H = 1080, 1920


def build_shot(idx, src_name, headline, sub):
    img = vgrad((W * K, H * K), NAVY, NAVY2).convert("RGBA")
    glow(img, (150, 240), 320, GREEN, 46, 150)
    glow(img, (980, 1300), 360, "#4EA8FF", 26, 170)

    M = 76
    tx(img, (W - M, 92), "حساب العامل الذكي", 33, GREEN)
    y = 152
    for ln in headline:
        tx(img, (W - M, y), ln, 78, WHITE)
        y += 96
    y += 6
    for ln in sub:
        tx(img, (W - M, y), ln, 36, MUTED)
        y += 50

    phone(img, screen_shot(src_name), W / 2, 560, 800)

    # bottom fade so the cropped phone melts into the card
    fade = Image.new("RGBA", (W * K, 260 * K), (0, 0, 0, 0))
    fd = ImageDraw.Draw(fade)
    for i in range(260 * K):
        a = round(255 * (i / (260 * K)) ** 1.4)
        fd.line([(0, i), (W * K, i)], fill=(10, 15, 23, a))
    img.alpha_composite(fade, (0, (H - 260) * K))

    out = os.path.join(OUT, "screenshots", "%02d_%s.png" % (idx, headline[0].replace(" ", "_")))
    img.convert("RGB").resize((W, H), Image.LANCZOS).save(out, quality=95)
    return out


# ------------------------------------------------------------ feature graphic
FW, FH = 1024, 500


def build_feature():
    K_local = 3
    global K
    K = K_local
    img = vgrad((FW * K, FH * K), NAVY2, NAVY).convert("RGBA")
    glow(img, (860, 120), 260, GREEN, 60, 130)
    glow(img, (700, 470), 300, "#4EA8FF", 24, 150)

    # phone on the left, cropped by the frame
    src = screen_shot("01_الرئيسية_night.png")
    w = 250
    h = w * 4680 / 2160
    paste_round(img, src, [46, 92, 46 + w, 92 + h], 34)
    D(img).rr([32, 78, 46 + w + 14, 92 + h + 14], r=48, outline="#2A3B4D", w=3)

    # two printed sheets floating next to the phone
    for (x, y, rot) in ((330, 120, 0), (352, 250, 0)):
        pass
    def sheet(x, y, w=150, h=196):
        D(img).rr([x, y, x + w, y + h], r=10, fill="#FFFFFF")
        D(img).rr([x, y, x + w, y + 26], r=10, fill=GREEN)
        D(img).rect([x, y + 20, x + w, y + 26], fill=GREEN)
        yy = y + 52
        for i, ln in enumerate((104, 96, 112, 88, 100)):
            D(img).rr([x + 14, yy, x + 14 + ln, yy + 7], r=4, fill="#D7DEE4")
            yy += 24

    sheet(330, 128)
    sheet(352, 268)

    # text block, right aligned (RTL)
    X = FW - 54
    tx(img, (X, 96), "حساب العامل الذكي", 42, GREEN)
    tx(img, (X, 176), "كشفك وكشفه…", 62, WHITE)
    tx(img, (X, 250), "اتفاق على الورق", 62, WHITE)
    tx(img, (X, 366), "مجاني · بدون إنترنت · عربي بالكامل", 30, MUTED)

    # short green rule under the app name, clear of the headline
    D(img).rr([X - 132, 152, X, 158], r=3, fill=GREEN2)

    out = os.path.join(OUT, "feature_graphic.png")
    img.convert("RGB").resize((FW, FH), Image.LANCZOS).save(out)
    K = 2
    return out


# ------------------------------------------------------------------- icons
def icon_canvas():
    im = Image.new("RGBA", (512 * 4, 512 * 4), NAVY)
    D(im).rr([0, 0, 512 * 4, 512 * 4], r=0, fill=NAVY)
    return im


def draw_icon(fn, path, size=512, scale=4):
    im = Image.new("RGBA", (size * scale, size * scale), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    fn(d, size * scale)
    im = im.resize((size, size), Image.LANCZOS)
    im.save(path)
    return im


def _s(v, scale):
    x, y = v
    return (x * scale / 512, y * scale / 512)


def ic_receipt_check(d, S):
    k = S / 512
    def r(box, r=0, fill=None, outline=None, w=0):
        d.rounded_rectangle([v * k for v in box], radius=r * k, fill=fill,
                            outline=outline, width=max(1, round(w * k)))
    r([126, 74, 386, 438], 26, fill=WHITE)
    # zigzag bottom
    pts = []
    for i in range(6):
        x = 126 + i * (260 / 5)
        pts += [(x, 438 if i % 2 else 438)]
    r([150, 128, 300, 144], 8, fill=GREEN)
    for yy in (182, 232, 282):
        r([150, yy, 362, yy + 15], 7, fill="#CBD5DD")
    r([150, 340, 250, 355], 7, fill="#CBD5DD")
    # check badge
    d.ellipse([268 * k, 300 * k, 420 * k, 452 * k], fill=GREEN)
    d.line([(306 * k, 376 * k), (338 * k, 408 * k), (392 * k, 344 * k)],
           fill=NAVY, width=round(26 * k), joint="curve")


def ic_equals(d, S):
    k = S / 512
    def r(box, r=0, fill=None, outline=None, w=0):
        d.rounded_rectangle([v * k for v in box], radius=r * k, fill=fill,
                            outline=outline, width=max(1, round(w * k)))
    r([112, 78, 400, 434], 24, fill="#FFFFFF")
    r([112, 78, 400, 118], 24, fill=GREEN)
    r([112, 96, 400, 118], 0, fill=GREEN)
    r([168, 214, 344, 244], 15, fill=GREEN)
    r([168, 296, 344, 326], 15, fill=GREEN)
    for yy in (376, 400):
        r([176, yy, 336, yy + 10], 5, fill="#C9D3DB")


def ic_helmet(d, S):
    k = S / 512
    # dome
    d.pieslice([132 * k, 150 * k, 380 * k, 398 * k], 180, 360, fill=WHITE)
    # brim
    d.rounded_rectangle([84 * k, 274 * k, 428 * k, 306 * k], radius=16 * k, fill=WHITE)
    # ridge
    d.rounded_rectangle([242 * k, 168 * k, 270 * k, 274 * k], radius=14 * k, fill=GREEN)
    # band
    d.rounded_rectangle([132 * k, 318 * k, 380 * k, 344 * k], radius=13 * k, fill=GREEN2)
    # small lamp
    d.ellipse([300 * k, 200 * k, 348 * k, 248 * k], fill=GREEN)


def ic_coin_sheet(d, S):
    k = S / 512
    d.ellipse([64 * k, 64 * k, 448 * k, 448 * k], fill=GREEN)
    d.rounded_rectangle([156 * k, 132 * k, 356 * k, 396 * k], radius=18 * k, fill=NAVY)
    d.rounded_rectangle([184 * k, 172 * k, 284 * k, 186 * k], radius=7 * k, fill=WHITE)
    for i, yy in enumerate((214, 250, 286)):
        d.rounded_rectangle([184 * k, yy * k, (328 - i * 22) * k, (yy + 12) * k],
                            radius=6 * k, fill="#7E8B98")
    d.rounded_rectangle([184 * k, 330 * k, 246 * k, 344 * k], radius=7 * k, fill=GREEN)


def ic_calculator(d, S):
    k = S / 512
    d.rounded_rectangle([104 * k, 72 * k, 408 * k, 440 * k], radius=36 * k, fill=WHITE)
    d.rounded_rectangle([136 * k, 108 * k, 376 * k, 186 * k], radius=16 * k, fill=GREEN)
    for row in range(3):
        for col in range(3):
            x = 136 + col * 84
            y = 218 + row * 66
            d.rounded_rectangle([x * k, y * k, (x + 58) * k, (y + 46) * k],
                                radius=12 * k, fill=NAVY2)


def ic_scales(d, S):
    k = S / 512
    d.rounded_rectangle([244 * k, 96 * k, 268 * k, 400 * k], radius=12 * k, fill=WHITE)
    d.rounded_rectangle([120 * k, 380 * k, 392 * k, 410 * k], radius=15 * k, fill=WHITE)
    d.rounded_rectangle([120 * k, 150 * k, 392 * k, 176 * k], radius=13 * k, fill=WHITE)
    d.ellipse([60 * k, 120 * k, 144 * k, 204 * k], fill=GREEN)
    d.ellipse([368 * k, 120 * k, 452 * k, 204 * k], fill=GREEN2)
    for x in (92, 410):
        d.line([(x * k, 176 * k), (x * k, 300 * k)], fill=MUTED, width=round(14 * k))
        d.pieslice([(x - 54) * k, 250 * k, (x + 54) * k, 358 * k], 0, 180, fill=WHITE)


def ic_sheets_pair(d, S):
    k = S / 512
    d.rounded_rectangle([64 * k, 96 * k, 250 * k, 400 * k], radius=20 * k, fill=WHITE)
    d.rounded_rectangle([262 * k, 96 * k, 448 * k, 400 * k], radius=20 * k, fill="#DCE3E8")
    for xx in (64, 262):
        d.rounded_rectangle([xx * k, 96 * k, (xx + 186) * k, 132 * k], radius=18 * k, fill=GREEN)
        for i, yy in enumerate((168, 210, 252, 294)):
            d.rounded_rectangle([(xx + 26) * k, yy * k, (xx + 160 - i * 14) * k, (yy + 12) * k],
                                radius=6 * k, fill="#A9B6C0")
    d.ellipse([196 * k, 320 * k, 316 * k, 440 * k], fill=GREEN)
    d.line([(226 * k, 382 * k), (252 * k, 408 * k), (292 * k, 352 * k)],
           fill=NAVY, width=round(22 * k), joint="curve")


ICONS = [
    ("١ · ورقة بصحّ", ic_receipt_check),
    ("٢ · علامة يساوي", ic_equals),
    ("٣ · خوذة عامل", ic_helmet),
    ("٤ · عملة وورقة", ic_coin_sheet),
    ("٥ · حاسبة", ic_calculator),
    ("٦ · ميزان", ic_scales),
    ("٧ · ورقتان + صح", ic_sheets_pair),
]


def build_icon_sheet():
    cols, cell = 4, 430
    rows = (len(ICONS) + cols - 1) // cols
    pad = 40
    Wc = cols * cell + pad * 2
    Hc = rows * (cell + 30) + pad * 2
    sheet = Image.new("RGB", (Wc * 2, Hc * 2), "#0A0F17")
    d = ImageDraw.Draw(sheet)
    R = 74
    for i, (label, fn) in enumerate(ICONS):
        r, c = divmod(i, cols)
        x = pad + c * cell
        y = pad + r * (cell + 30)
        tile = Image.new("RGB", (360 * 2, 360 * 2), NAVY)
        m = Image.new("L", (360 * 2, 360 * 2), 0)
        ImageDraw.Draw(m).rounded_rectangle([0, 0, 719, 719], radius=R * 2, fill=255)
        ic = draw_icon(fn, os.path.join(OUT, "icons", "icon_%d.png" % (i + 1)), size=512, scale=4)
        tile.paste(ic.resize((360 * 2, 360 * 2), Image.LANCZOS), (0, 0), m)
        sheet.paste(tile, (x * 2, y * 2))
        d.rounded_rectangle([x * 2, y * 2, (x + 360) * 2, (y + 360) * 2],
                            radius=R * 2, outline="#22303F", width=3)
        AR.draw(sheet, ((x + 180) * 2, (y + 386) * 2), label, 40, WHITE, "center")
    sheet.resize((Wc, Hc), Image.LANCZOS).save(os.path.join(OUT, "ايقونات_مقترحة.png"))
    return os.path.join(OUT, "ايقونات_مقترحة.png")


SW = 1080


def build_square():
    """1080x1080 social promo: the month-end comparison."""
    global K
    K = 2
    img = vgrad((SW * K, SW * K), NAVY, NAVY2).convert("RGBA")
    glow(img, (SW - 90, 120), 300, GREEN, 52, 150)
    glow(img, (120, SW - 120), 320, "#4EA8FF", 26, 160)

    tx(img, (SW - 72, 74), "حساب العامل الذكي", 34, GREEN)
    tx(img, (SW - 72, 132), "كشفك وكشفه…", 66, WHITE)
    tx(img, (SW - 72, 212), "اتفاق على الورق", 66, WHITE)
    tx(img, (SW - 72, 310), "مجاني · بدون إنترنت · عربي بالكامل", 33, MUTED)

    phone(img, screen_shot("17_معاينة_التقرير_night.png"), SW / 2, 430, 700)
    out = os.path.join(OUT, "promo_square.png")
    img.convert("RGB").resize((SW, SW), Image.LANCZOS).save(out)
    return out


def build_contact_sheet(paths):
    cols, cw, ch = 4, 300, 533
    gap = 22
    rows = (len(paths) + cols - 1) // cols
    Wc = cols * cw + (cols + 1) * gap
    Hc = rows * ch + (rows + 1) * gap
    sheet = Image.new("RGB", (Wc, Hc), "#0A0F17")
    for i, p in enumerate(paths):
        r, c = divmod(i, cols)
        im = Image.open(p).resize((cw, ch), Image.LANCZOS)
        sheet.paste(im, (gap + c * (cw + gap), gap + r * (ch + gap)))
    out = os.path.join(OUT, "معاينة_الصور.png")
    sheet.save(out)
    return out


def main():
    global K
    for sub in ("", "screenshots", "icons"):
        os.makedirs(os.path.join(OUT, sub), exist_ok=True)
    paths = []
    K = 2
    for i, (src, head, sub) in enumerate(SHOTS, 1):
        paths.append(build_shot(i, src, head, sub))
        print("shot", paths[-1])
    print(build_feature())
    print(build_square())
    print(build_icon_sheet())
    print(build_contact_sheet(paths))


if __name__ == "__main__":
    main()
