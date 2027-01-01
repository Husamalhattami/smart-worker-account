import base64, io, os, re, sys

BASE = '/home/user/smart-worker-account'
parts = ['01-head.html','02-body.html','03-core.js.html','04-home.js.html','05-dialogs.js.html','07-scenarios.js.html','06-lock.js.html']
out = []
for p in parts:
    with io.open(os.path.join(BASE,'simulation','parts',p), encoding='utf-8') as f:
        out.append(f.read())
html = '\n'.join(out)

font = open(os.path.join(BASE,'app/src/main/res/font/ibm_plex_sans_arabic.ttf'),'rb').read()
font_uri = 'data:font/ttf;base64,' + base64.b64encode(font).decode('ascii')
html = html.replace('__FONT__', font_uri)

logo = open(os.path.join(BASE,'app/src/main/res/drawable/app_logo_mark_dark.png'),'rb').read()
logo_uri = 'data:image/png;base64,' + base64.b64encode(logo).decode('ascii')
html = html.replace('__LOGO__', logo_uri)

# sanity: no leftover placeholder
assert '__LOGO__' not in html, 'logo placeholder left'
assert '__FONT__' not in html, 'font placeholder left'

dest = os.path.join(BASE,'simulation','salary-app-simulation.html')
with io.open(dest,'w',encoding='utf-8') as f:
    f.write(html)

print('written', dest, len(html.encode('utf-8')), 'bytes')
print('logo uri bytes', len(logo_uri))
