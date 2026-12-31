# -*- coding: utf-8 -*-
"""Builds حزمة-المطور.zip: the one thing the developer receives.

The screens are re-rendered side by side at 1080 px per phone, which is 1:1 with
the design canvas, so the developer can zoom without losing a pixel.
"""
import os
import shutil
import sys
import zipfile

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import ar as AR
from PIL import Image, ImageDraw

OUT = "deliverables/developer_bundle"
ZIP = "حزمة-المطور.zip"
BG, INK, MUT, GREEN = (244, 247, 245), (14, 23, 32), (104, 117, 127), (14, 159, 110)
PW, PAD, HEAD = 1080, 30, 120

NAMES = [
    "01_الرئيسية", "02_العمليات", "03_تسجيل_عملية", "04_الإجازات",
    "05_الدوام_والورديات", "06_الحساب_والمزامنة", "07_الإعدادات", "08_التقارير",
    "09_النسخ_الاحتياطي", "10_لوحة_الإدارة", "11_الباقات", "12_القائمة",
    "13_تسجيل_الدخول", "14_اختيار_الخطة", "15_إنشاء_حساب", "16_معلومات_المطور",
    "17_معاينة_التقرير", "18_رمز_التحقق",
]

COPIES = {
    "deliverables/design/05_statement_new.png": ("الكشف", "05_الكشف_A4.png"),
    "deliverables/design/05b_statement_head.png": ("الكشف", "05b_رأس_الكشف.png"),
    "deliverables/design/05c_statement_table.png": ("الكشف", "05c_الجدول_مكبّر.png"),
    "deliverables/design/05d_month_close.png": ("الكشف", "05d_نهاية_الشهر.png"),
    "deliverables/design/06_launch_night.png": ("بدء التشغيل", "06_ليلي.png"),
    "deliverables/design/07_launch_day.png": ("بدء التشغيل", "07_نهاري.png"),
    "deliverables/design/07b_launch_last_day.png": ("بدء التشغيل", "07b_آخر_إطار.png"),
}

READ_ME = """حزمة تطوير تطبيق حساب العامل الذكي

ابدأ بملف «رسالة المطور.txt» واقرأه كاملاً قبل أي عمل، فيه كل بند مطلوب بالتفصيل.
- الواجهات/  18 صورة، كل صورة بالوضع الليلي والنهاري، بدقة كاملة.
- الكشف/     الكشف المالي A4 مكبّراً، وصفحة نهاية الشهر.
- بدء التشغيل/ تسلسل الإقلاع، وهو أول ما يُنفَّذ.

الترتيب المطلوب: حركة بدء التشغيل، ثم الواجهات واحدة واحدة، ثم نافذة تسجيل العملية، ثم الكشف، ثم صفحة نهاية الشهر.
لكل بند دليل: رقم البند، وما فعلته، ولقطة قبل/بعد. و«تم» بلا دليل لا تُحتسب.

فريق تطبيق حساب العامل الذكي
"""


def pair(name):
    night = f"design/screens/{name}_night.png"
    day = f"design/screens/{name}_day.png"
    h = int(PW * 2340 / 1080)
    w = PW * 2 + PAD * 3
    im = Image.new("RGB", (w, h + HEAD + 96), BG)
    d = ImageDraw.Draw(im)
    AR.draw(im, (w / 2, 26), name.split("_", 1)[1].replace("_", " "), 60, INK, "center")
    for i, (src, label) in enumerate(((night, "الوضع الليلي"), (day, "الوضع النهاري"))):
        s = Image.open(src).resize((PW, h), Image.LANCZOS)
        x = PAD + i * (PW + PAD)
        im.paste(s, (x, HEAD))
        d.rectangle([x, HEAD, x + PW - 1, HEAD + h - 1], outline=(214, 222, 218), width=2)
        AR.draw(im, (x + PW / 2, HEAD + h + 18), label, 34, GREEN if i else MUT, "center")
    return im


def build():
    shutil.rmtree(OUT, ignore_errors=True)
    os.makedirs(os.path.join(OUT, "الواجهات"))
    for folder in ("الكشف", "بدء التشغيل"):
        os.makedirs(os.path.join(OUT, folder))
    for name in NAMES:
        pair(name).save(os.path.join(OUT, "الواجهات", name + ".png"), optimize=True)
    for src, (folder, name) in COPIES.items():
        shutil.copy(src, os.path.join(OUT, folder, name))
    shutil.copy("deliverables/DEVELOPER_HANDOFF_FULL_AR.txt", os.path.join(OUT, "رسالة المطور.txt"))
    with open(os.path.join(OUT, "اقرأني.txt"), "w", encoding="utf-8") as f:
        f.write(READ_ME)
    if os.path.exists(ZIP):
        os.remove(ZIP)
    with zipfile.ZipFile(ZIP, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
        for dirpath, dirnames, filenames in os.walk(OUT):
            dirnames.sort()
            rel = os.path.relpath(dirpath, OUT)
            if rel != ".":
                z.write(dirpath, rel + "/")
            for f in sorted(filenames):
                z.write(os.path.join(dirpath, f), os.path.relpath(os.path.join(dirpath, f), OUT))
    print("bundle", len(NAMES), "screens", round(os.path.getsize(ZIP) / 1e6, 2), "MB")


if __name__ == "__main__":
    build()
