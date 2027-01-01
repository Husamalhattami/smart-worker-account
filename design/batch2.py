# -*- coding: utf-8 -*-
"""Build the second hand-off PDF: the screens the developer has not redesigned.

Output: deliverables/batch2/الحزمة-٢-الشاشات-المتبقية.pdf
"""
import os
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import ar as AR
from PIL import Image, ImageDraw

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
PAIRS = os.path.join(ROOT, "deliverables", "design", "pairs")
OUT = os.path.join(ROOT, "deliverables", "batch2")

PW, PH = 1240, 1754          # A4 at 150 dpi
NAVY, GREEN, WHITE, MUTED = "#0A0F17", "#17B978", "#F3F6F8", "#68757F"

SCREENS = [
    ("04", "الإجازات", "نافذة واحدة مزدحمة. المطلوب: ترويسة + بطاقات إجازة + زر إضافة واضح."),
    ("05", "الدوام والورديات", "المطلوب: جدول ورديات أسبوعي + بطاقة ملخّص للشهر."),
    ("06", "الحساب والمزامنة", "المطلوب: حالة المزامنة بخطوات واضحة + زر مزامنة واحدة."),
    ("07", "الإعدادات", "المطلوب: مجموعات (عام / مالي / تنبيهات) بدل قائمة طويلة."),
    ("08", "التقارير", "المطلوب: بطاقات تقارير + تصدير PDF من مكان واحد."),
    ("09", "النسخ الاحتياطي", "المطلوب: حفظ ملف / استعادة ملف. النسخ السحابي لاحقاً للمشترك."),
    ("10", "لوحة الإدارة", "المطلوب: شريط بحث + جدول عمال + إجراءات سريعة لكل عامل."),
    ("11", "الباقات", "تُبنى من جدول الاشتراك الجديد: فردي / ٥ / ١٠ / ٢٠ / بلا حدود."),
    ("12", "القائمة", "المطلوب: مجموعات + أيقونات، وإخفاء ما لا يعمل في النسخة المجانية."),
    ("14", "اختيار الخطة", "المطلوب: بطاقات مقارنة + زر «قريباً» بدل زر شراء لا يعمل."),
    ("15", "إنشاء حساب", "المطلوب: خطوة واحدة بالبريد وكلمة السر — بلا رقم هاتف."),
    ("18", "رمز التحقق", "تُحذف نهائياً — أُلغي التوثيق برقم الهاتف. لا تُعاد تصميمها."),
]

NOTES = [
    ("أخطاء الشاشة الرئيسية — كما ظهرت في الفيديو",
     ["١) بطاقة الإجازة تظهر مرتين فوق بعضهما: «سجل الإجازات» ثم صندوق التحذير «العامل في فترة إجازة».",
      "   المطلوب: بطاقة واحدة فقط، وعند وجود إجازة سارية يُضاف سطر داخل البطاقة نفسها.",
      "٢) زر الإضافة الأخضر الدائري يقف عائماً فوق قائمة العمليات ويغطّيها.",
      "   المطلوب: يوضع في منتصف الشريط السفلي كزر دائري بارز بين «العمليات» و«التقارير»،",
      "   ويُرفع الشريط قليلاً ليحتويه، ويختفي العائم تماماً.",
      "٣) توحيد التاريخ: «آخر تحديث» و«تاريخ الطباعة» بصيغة dd/MM/yyyy في كل الشاشات.",
      "٤) بطاقة «سجل الإجازات» أعلى الشاشة تكرّر ما في شريط التنقل — اكتفِ بواحدة."]),
]


def page_cover():
    img = Image.new("RGB", (PW, PH), NAVY)
    d = ImageDraw.Draw(img)
    AR.draw(img, (PW - 90, 220), "الحزمة الثانية", 96, WHITE, "right")
    AR.draw(img, (PW - 90, 350), "الشاشات التي لم تُعَد تصميمها", 52, GREEN, "right")
    AR.draw(img, (PW - 90, 440), "تطبيق حساب العامل الذكي", 40, MUTED, "right")
    d.rounded_rectangle([PW - 90 - 260, 520, PW - 90, 530], radius=5, fill=GREEN)
    y = 620
    for num, name, _ in SCREENS:
        AR.draw(img, (PW - 90, y), "%s — %s" % (num, name), 42, WHITE, "right")
        y += 74
    AR.draw(img, (PW - 90, y + 40), "١٢ شاشة: ١١ تُعاد، وواحدة تُحذف.", 38, MUTED, "right")
    AR.draw(img, (PW - 90, y + 110), "المرجع الكامل: UI-001 … UI-064 في حزمة المطوّر.", 32, MUTED, "right")
    return img


def page_screen(num, name, note):
    img = Image.new("RGB", (PW, PH), "#FFFFFF")
    d = ImageDraw.Draw(img)
    d.rectangle([0, 0, PW, 118], fill=NAVY)
    AR.draw(img, (PW - 46, 24), "%s — %s" % (num, name), 46, WHITE, "right")
    AR.draw(img, (46, 40), "الحزمة الثانية", 28, MUTED, "left")

    src = os.path.join(PAIRS, "%s_%s.png" % (num, name))
    if os.path.exists(src):
        im = Image.open(src).convert("RGB")
        maxw, maxh = PW - 120, PH - 300
        r = min(maxw / im.width, maxh / im.height)
        im = im.resize((round(im.width * r), round(im.height * r)), Image.LANCZOS)
        img.paste(im, ((PW - im.width) // 2, 150))
        y = 150 + im.height + 30
    else:
        y = 400
    AR.draw(img, (PW - 60, y), note, 32, "#33414E", "right")
    AR.draw(img, (PW - 60, y + 50), "الليل يميناً · النهار يساراً", 26, MUTED, "right")
    return img


def page_notes(title, lines):
    img = Image.new("RGB", (PW, PH), "#FFFFFF")
    d = ImageDraw.Draw(img)
    d.rectangle([0, 0, PW, 118], fill=NAVY)
    AR.draw(img, (PW - 46, 30), title, 40, WHITE, "right")
    y = 210
    for ln in lines:
        AR.draw(img, (PW - 60, y), ln, 34, "#22303F", "right")
        y += 66
    return img


def main():
    os.makedirs(OUT, exist_ok=True)
    pages = [page_cover()]
    for num, name, note in SCREENS:
        pages.append(page_screen(num, name, note))
    for title, lines in NOTES:
        pages.append(page_notes(title, lines))
    out = os.path.join(OUT, "الحزمة-٢-الشاشات-المتبقية.pdf")
    pages[0].save(out, save_all=True, append_images=pages[1:], resolution=150.0)
    print(out, len(pages), "pages", round(os.path.getsize(out) / 1e6, 2), "MB")


if __name__ == "__main__":
    main()
