import io, os

BASE = '/home/user/smart-worker-account'
sim = io.open(os.path.join(BASE,'simulation','salary-app-simulation.html'), encoding='utf-8').read()
adapter = io.open(os.path.join(BASE,'web','_adapter.js'), encoding='utf-8').read()

# لا نكرّر بوابة الدخول إن أُعيد البناء
if 'id="cloudGate"' in sim:
    raise SystemExit('simulation already contains a gate — rebuild from a clean file')

out = sim.replace('</body>', '<script>\n' + adapter + '\n</script>\n</body>')
assert 'CLOUD.doLogin' in out

dest = os.path.join(BASE,'web','app.html')
io.open(dest,'w',encoding='utf-8').write(out)
print('written', dest, len(out.encode('utf-8')), 'bytes')
