# -*- coding: utf-8 -*-
import base64, io, os
from PIL import Image
import screens as SC

SRC = "design/screens"
def img64(path, w=460, q=80):
    im = Image.open(path).convert("RGB")
    im = im.resize((w, int(im.height * w / im.width)), Image.LANCZOS)
    b = io.BytesIO(); im.save(b, "JPEG", quality=q, optimize=True)
    return "data:image/jpeg;base64," + base64.b64encode(b.getvalue()).decode()

rows = []
for name, _ in SC.SCREENS:
    label = name.split("_", 1)[1].replace("_", " ")
    n = img64(f"{SRC}/{name}_night.png")
    dgt = img64(f"{SRC}/{name}_day.png")
    rows.append(f"""
  <section class="sc">
    <h2>{label}</h2>
    <div class="pair">
      <figure><img src="{n}" alt="{label} ليلي"><figcaption>ليلي</figcaption></figure>
      <figure><img src="{dgt}" alt="{label} نهاري"><figcaption>نهاري</figcaption></figure>
    </div>
  </section>""")

html = f"""<!DOCTYPE html>
<html lang="ar" dir="rtl">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1, viewport-fit=cover">
<title>تصميم الواجهات — تطبيق حساب العامل الذكي</title>
<style>
  :root{{--bg:#f5f7f6;--card:#fff;--ink:#0e1720;--mut:#68757f;--line:#e2e8e4;--acc:#0e9f6e}}
  *{{box-sizing:border-box}}
  body{{margin:0;background:var(--bg);color:var(--ink);
       font-family:-apple-system,"Segoe UI",Tahoma,Arial,sans-serif;line-height:1.7}}
  header{{padding:22px 16px 14px;background:#0e1720;color:#f3f6f8}}
  header h1{{margin:0 0 6px;font-size:20px}}
  header p{{margin:0;font-size:13px;color:#9fb0be}}
  .rules{{margin:14px 16px 0;background:var(--card);border:1px solid var(--line);
          border-radius:14px;padding:14px 16px;font-size:13.5px}}
  .rules b{{color:var(--acc)}}
  .rules ul{{margin:8px 0 0;padding-inline-start:18px}}
  .rules li{{margin:5px 0}}
  .sc{{margin:16px 12px;background:var(--card);border:1px solid var(--line);
       border-radius:16px;padding:12px}}
  .sc h2{{margin:2px 4px 10px;font-size:16px}}
  .pair{{display:flex;gap:8px}}
  figure{{margin:0;flex:1}}
  figure img{{width:100%;border-radius:10px;border:1px solid var(--line);display:block}}
  figcaption{{text-align:center;font-size:11.5px;color:var(--mut);margin-top:4px}}
  .sc:first-of-type figcaption{{color:var(--acc)}}
  footer{{padding:18px 16px 34px;font-size:12px;color:var(--mut);text-align:center}}
</style>
</head>
<body>
<header>
  <h1>تصميم الواجهات المقترح</h1>
  <p>تطبيق حساب العامل الذكي — ١٦ واجهة، كل واحدة في الوضعين جنباً إلى جنب</p>
</header>

<div class="rules">
  <b>القواعد المطبَّقة في كل صورة</b>
  <ul>
    <li>لون علامة واحد: أخضر زمردي. الأحمر للحذف والخطر فقط.</li>
    <li>الرقم بصيغة واحدة دائماً: 238,250 — بفاصلة آلاف، بلا كسور.</li>
    <li>السالب قبل الرقم: −1,500 لا 1500-.</li>
    <li>نافذة واحدة ترتفع من الأسفل، عنوان يمين وإغلاق يسار، وزر أساسي واحد.</li>
    <li>لا زر مقطوع في أي شاشة.</li>
    <li>تاريخ واحد: 31 ديسمبر 2026.</li>
  </ul>
</div>
{''.join(rows)}
<footer>هذه رسوم للعرض والاتفاق على الشكل، لا كود.<br>البيانات داخلها أمثلة توضيحية.</footer>
</body>
</html>"""
open("deliverables/UI_DESIGN_VIEWER.html", "w", encoding="utf-8").write(html)
print(round(os.path.getsize("deliverables/UI_DESIGN_VIEWER.html")/1048576, 2), "MB")
