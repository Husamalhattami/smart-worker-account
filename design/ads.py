# -*- coding: utf-8 -*-
"""Benefit-led ad creatives for حساب العامل الذكي.

Style reference: bold benefit headline, three ticked benefit lines, app
screenshot in a phone, green CTA button, store badge, contact footer.

Outputs: deliverables/ads/<slug>_<feed|story>.png
"""
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import ar as AR
from PIL import Image, ImageDraw, ImageFilter

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SRC = os.path.join(ROOT, "deliverables", "design", "screens")
OUT = os.path.join(ROOT, "deliverables", "ads")

NAVY = "#0A0F17"
NAVY2 = "#0E2233"
GREEN = "#17B978"
GREEN_D = "#0E8A5A"
WHITE = "#F3F6F8"
MUTED = "#93A1B0"
LINE = "#22303F"
AMBER = "#F0A32E"

K = 2
AR.SCALE = 1.0


def tx(img, xy, s, size, color, anchor="right"):
    AR.draw(img, (xy[0] * K, xy[1] * K), s, size * K, color, anchor)


def tw(s, size):
    return AR.width(s, size)


class D:
    def __init__(self, img):
        self.img = img
        self.d = ImageDraw.Draw(img)

    def rr(self, box, r=24, fill=None, outline=None, w=2):
        self.d.rounded_rectangle([v * K for v in box], radius=r * K, fill=fill,
                                 outline=outline, width=max(1, round(w * K)))

    def rect(self, box, fill=None):
        self.d.rectangle([v * K for v in box], fill=fill)

    def ell(self, box, fill=None, outline=None, w=2):
        self.d.ellipse([v * K for v in box], fill=fill, outline=outline,
                       width=max(1, round(w * K)))

    def line(self, pts, fill=None, w=3):
        if pts and isinstance(pts[0], (tuple, list)):
            flat = [(p[0] * K, p[1] * K) for p in pts]
        else:
            flat = [v * K for v in pts]
        self.d.line(flat, fill=fill, width=max(1, round(w * K)))

    def poly(self, pts, fill=None):
        if pts and isinstance(pts[0], (tuple, list)):
            flat = [(p[0] * K, p[1] * K) for p in pts]
        else:
            flat = [v * K for v in pts]
        self.d.polygon(flat, fill=fill)


def _rgb(h):
    h = h.lstrip("#")
    return tuple(int(h[i:i + 2], 16) for i in (0, 2, 4))


def vgrad(w, h, top, bottom):
    base = Image.new("RGB", (1, h))
    d = ImageDraw.Draw(base)
    a, b = _rgb(top), _rgb(bottom)
    for y in range(h):
        t = y / max(1, h - 1)
        d.point((0, y), tuple(round(a[i] + (b[i] - a[i]) * t) for i in range(3)))
    return base.resize((w, h))


def glow(img, xy, r, color=GREEN, alpha=70, blur=140):
    layer = Image.new("RGBA", img.size, (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    cx, cy, rr = xy[0] * K, xy[1] * K, r * K
    d.ellipse([cx - rr, cy - rr, cx + rr, cy + rr], fill=_rgb(color) + (alpha,))
    layer = layer.filter(ImageFilter.GaussianBlur(blur))
    base = img.convert("RGBA")
    base.alpha_composite(layer)
    if img.mode != "RGBA":
        img.paste(base.convert("RGB"), (0, 0))


def paste_round(dst, src, box, r):
    w, h = round(box[2] - box[0]), round(box[3] - box[1])
    im = src.resize((round(w * K), round(h * K)), Image.LANCZOS)
    mask = Image.new("L", im.size, 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, im.size[0] - 1, im.size[1] - 1],
                                           radius=r * K, fill=255)
    dst.paste(im, (round(box[0] * K), round(box[1] * K)), mask)


def shot(name):
    return Image.open(os.path.join(SRC, name)).convert("RGB")


def tick(d, cx, cy, r=20):
    d.ell([cx - r, cy - r, cx + r, cy + r], fill=GREEN)
    d.line([(cx - 9, cy), (cx - 2, cy + 8), (cx + 10, cy - 8)], fill=NAVY, w=5)


def play_badge(img, x, y, w=300, h=88):
    """Simplified Google Play badge (replace with the official asset before publishing)."""
    d = D(img)
    d.rr([x, y, x + w, y + h], r=14, fill="#000000", outline="#3A4652", w=2)
    # triangle
    cx = x + 40
    d.poly([(cx - 12, y + 24), (cx + 22, y + h / 2), (cx - 12, y + h - 24)], fill=WHITE)
    tx(img, (x + 66, y + 14), "GET IT ON", 20, MUTED, "left")
    AR.draw(img, ((x + 66) * K, (y + 44) * K), "Google Play", 34 * K, WHITE, "left")


ADS = [
    dict(
        slug="01_mustahaqat",
        shot="01_الرئيسية_night.png",
        head=[[("اعرف", False), ("مستحقاتك", True)], [("قبل أن تسأل", False)]],
        bullets=["دخل وسحب وصرفية في سجل واحد",
                 "الرصيد يتحدَّث مع كل عملية",
                 "يعمل بدون إنترنت"],
        badge="مجاناً",
    ),
    dict(
        slug="02_ghiyab",
        shot="05_الدوام_والورديات_night.png",
        head=[[("الغياب", True), ("محسوب", False)], [("باليومية بدقة", False)]],
        bullets=["خصم كل يوم غياب تلقائياً",
                 "ورديات ودوام مرن",
                 "لا خصم عشوائي ولا تقدير"],
        badge="دقيق",
    ),
    dict(
        slug="03_kashf",
        shot="17_معاينة_التقرير_night.png",
        head=[[("اطبع", False), ("كشفك", True)], [("في ثانية واحدة", False)]],
        bullets=["كشف مرتَّب بالتاريخ",
                 "PDF جاهز للمشاركة",
                 "ورقة يفهمها الطرفان"],
        badge="طباعة",
    ),
    dict(
        slug="04_bayanat",
        shot="09_النسخ_الاحتياطي_night.png",
        head=[[("بياناتك", True), ("في جيبك", False)], [("لا عندنا", False)]],
        bullets=["نسخة احتياطية بضغطة",
                 "استعادة على أي جهاز",
                 "لا نجمع أرقام الناس"],
        badge="آمن",
    ),
]


def build(ad, W, H, kind):
    img = vgrad(W * K, H * K, NAVY2, NAVY).convert("RGBA")
    glow(img, (W - 100, 200), 340, GREEN, 46, 160)
    glow(img, (110, H - 340), 380, "#1E6FA8", 40, 180)
    d = D(img)
    M = 72

    # ---- brand row
    d.rr([W - M - 64, 64, W - M, 128], r=18, fill=GREEN)
    d.rr([W - M - 50, 80, W - M - 14, 114], r=5, fill=WHITE)
    d.line([(W - M - 45, 97), (W - M - 36, 106), (W - M - 20, 88)], fill=GREEN_D, w=5)
    tx(img, (W - M - 84, 78), "حساب العامل الذكي", 34, WHITE)

    # ---- headline
    y = 178
    hl = 104 if kind == "story" else 96
    avail = W - 2 * M
    while hl > 48:
        widest = max(sum(tw(wd, hl) for wd, _ in line) + hl * 0.28 * (len(line) - 1)
                     for line in ad["head"])
        if widest <= avail:
            break
        hl -= 2
    for parts in ad["head"]:
        x = W - M
        for word, hi in parts:
            col = GREEN if hi else WHITE
            tx(img, (x, y), word, hl, col)
            x -= tw(word, hl) + hl * 0.28
        y += hl * 1.24

    # ---- bullets
    y += 14
    for ln in ad["bullets"]:
        tick(d, W - M - 16, y + 22, 19)
        tx(img, (W - M - 52, y), ln, 38, WHITE)
        y += 62

    # ---- phone
    pw = W * (0.60 if kind == "story" else 0.54)
    top = y + 40
    ph = pw * 4680 / 2160
    x0 = (W - pw) / 2
    d.rr([x0 - 12, top - 12, x0 + pw + 12, top + ph + 12], r=52, fill="#05080C",
         outline="#2A3B4D", w=3)
    paste_round(img, shot(ad["shot"]), [x0, top, x0 + pw, top + ph], 40)
    d.rr([W / 2 - 62, top + 14, W / 2 + 62, top + 34], r=10, fill="#05080C")

    # ---- floating badge circle
    bx, by, br = 128, top + 210, 84
    d.ell([bx - br, by - br, bx + br, by + br], fill=GREEN)
    d.ell([bx - br + 10, by - br + 10, bx + br - 10, by + br - 10], outline=NAVY, w=3)
    tx(img, (bx, by - 20), ad["badge"], 40, NAVY, "center")

    # ---- bottom band
    band = 268
    d.rect([0, H - band, W, H], fill="#070C12")
    d.rr([0, H - band - 3, W, H - band + 60], r=0, fill="#070C12")
    d.rr([M, H - band + 34, W - M, H - band + 122], r=26, fill=GREEN)
    tx(img, (W / 2, H - band + 56), "حمِّل التطبيق مجاناً", 46, NAVY, "center")
    play_badge(img, M, H - band + 152, w=286, h=84)
    tx(img, (W - M, H - band + 162), "بدون إنترنت · بدون تسجيل", 30, MUTED)
    tx(img, (W - M, H - band + 202), "أول تطبيق عربي لحساب العامل", 26, "#5E6C7A")

    name = "%s_%s.png" % (ad["slug"], kind)
    img.convert("RGB").resize((W, H), Image.LANCZOS).save(os.path.join(OUT, name), quality=95)
    return os.path.join(OUT, name)


def contact_sheet(paths):
    cols, cw, ch, gap = 4, 300, 533, 20
    rows = (len(paths) + cols - 1) // cols
    sheet = Image.new("RGB", (cols * cw + (cols + 1) * gap, rows * ch + (rows + 1) * gap), NAVY)
    for i, p in enumerate(paths):
        r, c = divmod(i, cols)
        sheet.paste(Image.open(p).resize((cw, ch), Image.LANCZOS),
                    (gap + c * (cw + gap), gap + r * (ch + gap)))
    out = os.path.join(OUT, "معاينة_الاعلانات.png")
    sheet.save(out)
    return out


def main():
    os.makedirs(OUT, exist_ok=True)
    made = []
    for ad in ADS:
        made.append(build(ad, 1080, 1920, "story"))
        made.append(build(ad, 1080, 1350, "feed"))
    print(contact_sheet(made))


if __name__ == "__main__":
    main()
