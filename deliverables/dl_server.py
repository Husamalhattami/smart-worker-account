import http.server, socketserver, os, urllib.parse

ROOT = "/home/user/smart-worker-account"
FILES = {
    "/main-app":  ("DEV_MAIN_APP_BRIEF.html", "رسالة-مطور-تطبيق-حساب-العامل-الذكي.html"),
    "/gateway":   ("DEV_SMS_GATEWAY_BRIEF.html", "رسالة-مطور-تطبيق-ارسال-كود-التفعيل.html"),
    "/templates": ("templates-29.html", "القوالب-29.html"),
    "/viewer":    ("templates-viewer.html", "القوالب-التفاعلية.html"),
    "/main-app-txt": ("MESSAGE_MAIN_APP_DEV.txt", "رسالة-مطور-حساب-العامل-الذكي.txt"),
    "/gateway-txt":  ("MESSAGE_GATEWAY_DEV.txt", "رسالة-مطور-ارسال-كود-التفعيل.txt"),
    "/followup-txt": ("FOLLOWUP_SHORT_AR.txt", "رسائل-متابعة-قصيرة.txt"),
}

INLINE = {
    "/sim": ("simulation/salary-app-simulation.html", "text/html; charset=utf-8"),
}

INDEX = """<!DOCTYPE html><html lang="ar" dir="rtl"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>روابط التحميل</title>
<style>body{font-family:system-ui,Tahoma,sans-serif;background:#0f1720;color:#e8eef6;padding:24px;line-height:2}
a{display:block;background:#16202b;border:1px solid #22303f;border-radius:12px;padding:14px 16px;margin:10px 0;
color:#8fe3bb;text-decoration:none;font-size:15.5px}a:active{transform:scale(.99)}
small{color:#8fa3b8}h1{font-size:19px}</style></head><body>
<h1>روابط التحميل المباشر</h1>
<small>اضغط أي رابط فيُنزّل الملف فوراً</small>
<a href="/main-app">⬇️ رسالة مطوّر تطبيق حساب العامل الذكي</a>
<a href="/gateway">⬇️ رسالة مطوّر تطبيق إرسال كود التفعيل</a>
<a href="/templates">⬇️ القوالب الـ29 (صفحة HTML)</a>
<a href="/viewer">⬇️ القوالب التفاعلية (تصفية + نسخ)</a>
<h1 style="margin-top:26px">رسائل نصية جاهزة للإرسال</h1>
<a href="/main-app-txt">📝 رسالة مطوّر حساب العامل الذكي (TXT)</a>
<a href="/gateway-txt">📝 رسالة مطوّر تطبيق إرسال كود التفعيل (TXT)</a>
<a href="/followup-txt">⏰ رسائل المتابعة القصيرة (TXT)</a>
<h1 style="margin-top:26px">محاكاة التطبيق</h1>
<a href="/sim" style="border-color:#10B981;color:#10B981">▶️ افتح محاكاة تطبيق حساب العامل الذكي (تعمل الآن)</a>
</body></html>"""

class H(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        path = urllib.parse.urlparse(self.path).path
        if path in ("/", "/index.html"):
            body = INDEX.encode()
            self.send_response(200); self.send_header("Content-Type","text/html; charset=utf-8")
            self.send_header("Content-Length",str(len(body))); self.end_headers()
            self.wfile.write(body); return
        if path in INLINE:
            src, ctype = INLINE[path]
            full = os.path.join(ROOT, src)
            if not os.path.exists(full):
                self.send_error(404); return
            data = open(full,"rb").read()
            self.send_response(200)
            self.send_header("Content-Type", ctype)
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data); return
        if path in FILES:
            src, nice = FILES[path]
            full = os.path.join(ROOT, src)
            if not os.path.exists(full):
                self.send_error(404); return
            data = open(full,"rb").read()
            self.send_response(200)
            self.send_header("Content-Type","text/html; charset=utf-8")
            self.send_header("Content-Disposition", f'attachment; filename="{urllib.parse.quote(nice)}"')
            self.send_header("Content-Length",str(len(data))); self.end_headers()
            self.wfile.write(data); return
        self.send_error(404)
    def log_message(self,*a): pass

socketserver.TCPServer.allow_reuse_address = True
with socketserver.TCPServer(("0.0.0.0", 8090), H) as httpd:
    httpd.serve_forever()
