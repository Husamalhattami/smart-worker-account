/* =====================================================================
   طبقة السحابة — تُضاف فوق المحاكاة لتصبح تطبيقاً حقيقياً
   • القراءة:  pull_user_cloud_data()  (SECURITY DEFINER، تُرجع صفوفك فقط)
   • الكتابة:  PostgREST مباشرة على الجداول، وتحرسها سياسة RLS للمالك
   لا service_role ولا خادم وسيط.
   ===================================================================== */
(function(){
  const LSg = {
    get: k => { try { return localStorage.getItem(k) || ''; } catch(e){ return ''; } },
    set: (k,v) => { try { localStorage.setItem(k,v); } catch(e){} },
    del: k => { try { localStorage.removeItem(k); } catch(e){} }
  };
  const CL = {
    url: LSg.get('swa_url') || 'https://uhltmyilhsjusssvughr.supabase.co',
    key: LSg.get('swa_key') || '',
    access: LSg.get('swa_access') || '',
    refresh: LSg.get('swa_refresh') || '',
    email: LSg.get('swa_email') || '',
    profileId: LSg.get('swa_profile') || '',
    online: false
  };
  window.CL = CL;

  const j = (o) => JSON.stringify(o);
  function uid4(){
    if(window.crypto && crypto.randomUUID) return crypto.randomUUID();
    return 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, c=>{
      const r = Math.random()*16|0, v = c==='x'?r:(r&0x3|0x8); return v.toString(16);
    });
  }

  /* ---------- HTTP ---------- */
  async function rest(path, opts){
    opts = opts || {};
    const headers = Object.assign({
      'apikey': CL.key,
      'Content-Type': 'application/json'
    }, opts.headers || {});
    if(CL.access) headers['Authorization'] = 'Bearer ' + CL.access;
    if(opts.prefer) headers['Prefer'] = opts.prefer;
    const res = await fetch(CL.url + path, {
      method: opts.method || 'GET', headers,
      body: opts.body !== undefined ? j(opts.body) : undefined
    });
    const txt = await res.text();
    let data = null;
    try { data = txt ? JSON.parse(txt) : null; } catch(e){ data = txt; }
    if(!res.ok){
      const m = (data && (data.message || data.hint || data.error_description || data.error)) || ('HTTP ' + res.status);
      const e = new Error(m + (data && data.code ? ' ['+data.code+']' : ''));
      e.status = res.status; e.data = data;
      throw e;
    }
    return data;
  }
  async function refreshToken(){
    if(!CL.refresh) return false;
    try{
      const r = await fetch(CL.url + '/auth/v1/token?grant_type=refresh_token', {
        method:'POST', headers:{ 'apikey': CL.key, 'Content-Type':'application/json' },
        body: j({ refresh_token: CL.refresh })
      });
      if(!r.ok) return false;
      const d = await r.json();
      CL.access = d.access_token; CL.refresh = d.refresh_token || CL.refresh;
      LSg.set('swa_access', CL.access); LSg.set('swa_refresh', CL.refresh);
      return true;
    }catch(e){ return false; }
  }
  async function rpc(name, args){
    try{ return await rest('/rest/v1/rpc/' + name, { method:'POST', body: args || {} }); }
    catch(e){
      if(e.status === 401 && await refreshToken()) return await rest('/rest/v1/rpc/' + name, { method:'POST', body: args || {} });
      throw e;
    }
  }
  async function tbl(path, opts){
    try{ return await rest(path, opts); }
    catch(e){
      if(e.status === 401 && await refreshToken()) return await rest(path, opts);
      throw e;
    }
  }
  window.CLOUD = { rest, rpc, tbl, uid4, refreshToken };

  /* ---------- تحويل صفوف القاعدة إلى نموذج التطبيق ---------- */
  function defaultWeekly(){ return {0:8,1:8,2:8,3:8,4:8,5:0,6:8}; }

  function toMs(v){ if(v===null||v===undefined||v==='') return null; const n = Number(v); return isFinite(n) ? n : null; }

  function buildState(d){
    const workers = d.workers || [];
    const txs = d.transactions || [];
    const sh = d.salary_histories || [];
    const sph = d.spending_histories || [];
    const lv = d.leaves || d.worker_leaves || [];
    const pts = d.piece_types || d.worker_piece_types || [];

    const out = workers.map(w=>{
      const key = w.local_worker_key;
      const myTx = txs.filter(t => t.local_worker_key === key);
      const mySh = sh.filter(x => x.local_worker_key === key);
      const mySph = sph.filter(x => x.local_worker_key === key);
      const myLv = lv.filter(x => x.local_worker_key === key);
      const myPt = pts.filter(x => x.local_worker_key === key);
      return {
        id: key,
        dbId: w.id,
        name: w.employee_name || 'عامل',
        employeeNumber: w.employee_number || 0,
        monthlySalary: Number(w.monthly_salary || 0),
        currency: w.currency || 'ريال يمني',
        standardSpending: Number(w.standard_spending_amount || 0),
        openingBalance: Number(w.opening_balance || 0),
        startWorkDate: toMs(w.start_work_date) || Date.now(),
        stopWorkDate: toMs(w.stop_work_date),
        workMode: w.work_mode || 'MONTHLY',
        isWorkPaused: !!w.is_work_paused,
        spendDeducted: w.is_spending_deducted_from_salary !== false,
        archived: !!w.is_archived,
        deleted: !!w.is_deleted,
        suspended: !!w.is_suspended,
        tier: 'INDIVIDUAL',
        company: { name:'', address:'', phone:'' },
        contactPhone: w.contact_phone || '',
        contactEmail: w.contact_email || '',
        priorAbsence: 0, priorSpendings: 0, priorDraws: 0,
        weekly: defaultWeekly(),
        transactions: myTx.map(t=>({
          id: t.client_uuid, uuid: t.client_uuid,
          type: t.type, amount: Number(t.amount||0),
          timestamp: toMs(t.tx_timestamp) || Date.now(),
          note: t.voice_text || '',
          pieceName: t.piece_name || null,
          pieceQuantity: Number(t.piece_quantity||0),
          pieceUnitPrice: Number(t.piece_unit_price||0),
          withSpending: t.with_spending !== false,
          deleted: !!t.is_deleted
        })).sort((a,b)=>b.timestamp-a.timestamp),
        salaryHistory: mySh.map(h=>({
          id: h.client_uuid, dailyRate: Number(h.daily_rate||0),
          monthlySalary: Number(h.monthly_salary||0),
          effectiveStartDate: toMs(h.effective_start_date) || Date.now(),
          deleted: !!h.is_deleted
        })),
        spendingHistory: mySph.map(s=>({
          id: s.client_uuid, amount: Number(s.daily_amount||0),
          effectiveDate: toMs(s.effective_start_date) || Date.now(),
          deleted: !!s.is_deleted
        })),
        leaves: myLv.map(l=>({
          id: l.client_uuid,
          from: toMs(l.start_date) || Date.now(),
          to: toMs(l.end_date),
          open: !l.end_date,
          reason: l.reason || '',
          deleted: !!l.is_deleted
        })),
        pieces: myPt.filter(p=>!p.is_deleted).map(p=>({
          id: p.client_uuid, name: p.name, price: Number(p.unit_price||0)
        }))
      };
    });

    const base = seed();
    base.workers = out.length ? out : [];
    base.activeId = out.length ? out[0].id : null;
    base.app.sub = { tier:'PREMIUM_Y', trialDays:14, plan:'Y', activatedAt: Date.now() };
    base.app.cloud = { signedIn:true, email: CL.email, name:'', lastSync: Date.now(), pending:0, autoBackup:true };
    base.app.admin = false;
    base.theme = S ? S.theme : (LSg.get('swa_theme') || 'dark');
    return base;
  }

  /* ---------- الدخول ---------- */
  async function signIn(url, key, email, pass){
    CL.url = (url||'').trim().replace(/\/+$/,'');
    CL.key = (key||'').trim();
    if(!CL.key) throw new Error('المفتاح العام مطلوب');
    if(!email || !pass) throw new Error('أدخل البريد وكلمة المرور');
    LSg.set('swa_url', CL.url); LSg.set('swa_key', CL.key);

    const r = await fetch(CL.url + '/auth/v1/token?grant_type=password', {
      method:'POST', headers:{ 'apikey': CL.key, 'Content-Type':'application/json' },
      body: j({ email, password: pass })
    });
    const d = await r.json();
    if(!r.ok) throw new Error((d && (d.error_description || d.msg || d.message)) || ('فشل الدخول ('+r.status+')'));
    CL.access = d.access_token; CL.refresh = d.refresh_token; CL.email = (d.user && d.user.email) || email;
    LSg.set('swa_access', CL.access); LSg.set('swa_refresh', CL.refresh); LSg.set('swa_email', CL.email);
    await pull();
  }

  /* ---------- السحب من السحابة ---------- */
  async function pull(){
    const d = await rpc('pull_user_cloud_data', {});
    if(!d || d.found === false) throw new Error('لا يوجد ملف تعريف لهذا الحساب في القاعدة');
    const rows = (d.workers || []);
    CL.profileId = (rows[0] && rows[0].user_id) || CL.profileId;
    if(!CL.profileId){
      try{
        const p = await rpc('ensure_current_profile', { p_display_name: null, p_phone: null, p_email: CL.email });
        CL.profileId = (p && (p.id || (p.profile && p.profile.id))) || '';
      }catch(e){ /* تجاهل */ }
    }
    LSg.set('swa_profile', CL.profileId || '');
    S = buildState(d);
    CL.online = true;
    LSg.set('swa_cache', JSON.stringify(S));
    if(typeof render === 'function') render();
    return S;
  }
  window.CLOUD.pull = pull;
  window.CLOUD.signIn = signIn;

  /* ---------- الكتابة ---------- */
  function workerKey(w){ return w.id; }

  async function pushTx(w, t){
    const row = {
      client_uuid: t.uuid || uid4(),
      user_id: CL.profileId,
      local_worker_key: workerKey(w),
      type: t.type,
      amount: Number(t.amount||0),
      tx_timestamp: Math.round(t.timestamp),
      voice_text: t.note || null,
      piece_name: t.pieceName || null,
      piece_quantity: Number(t.pieceQuantity||0),
      piece_unit_price: Number(t.pieceUnitPrice||0),
      is_deleted: !!t.deleted,
      with_spending: t.withSpending !== false
    };
    await tbl('/rest/v1/worker_transactions', {
      method:'POST', body: row, prefer:'return=minimal,resolution=merge-duplicates'
    });
    return row.client_uuid;
  }
  async function patchTx(clientUuid, patch){
    await tbl('/rest/v1/worker_transactions?client_uuid=eq.'+clientUuid, {
      method:'PATCH', body: patch, prefer:'return=minimal'
    });
  }
  async function patchWorker(w, patch){
    await tbl('/rest/v1/worker_accounts?local_worker_key=eq.'+encodeURIComponent(workerKey(w)), {
      method:'PATCH', body: patch, prefer:'return=minimal'
    });
  }
  async function insertWorker(w){
    await tbl('/rest/v1/worker_accounts', {
      method:'POST', prefer:'return=minimal',
      body: {
        user_id: CL.profileId,
        local_worker_key: workerKey(w),
        employee_name: w.name,
        work_mode: w.workMode || 'MONTHLY',
        monthly_salary: Number(w.monthlySalary||0),
        currency: w.currency || 'ريال يمني',
        standard_spending_amount: Number(w.standardSpending||0),
        opening_balance: Number(w.openingBalance||0),
        start_work_date: Math.round(w.startWorkDate),
        stop_work_date: w.stopWorkDate ? Math.round(w.stopWorkDate) : null,
        is_work_paused: !!w.isWorkPaused,
        is_spending_deducted_from_salary: w.spendDeducted !== false,
        is_deleted: false,
        employee_number: w.employeeNumber || null,
        contact_phone: w.contactPhone || null,
        contact_email: w.contactEmail || null
      }
    });
  }
  async function pushLeave(w, l){
    await tbl('/rest/v1/worker_leaves', {
      method:'POST', prefer:'return=minimal',
      body: {
        client_uuid: l.id || uid4(), user_id: CL.profileId, local_worker_key: workerKey(w),
        start_date: Math.round(l.from), end_date: l.open || !l.to ? null : Math.round(l.to),
        reason: l.reason || null, created_at: Date.now(), is_deleted: !!l.deleted
      }
    });
  }
  async function pushSalaryHistory(w, h){
    await tbl('/rest/v1/worker_salary_histories', {
      method:'POST', prefer:'return=minimal',
      body: {
        client_uuid: h.id || uid4(), user_id: CL.profileId, local_worker_key: workerKey(w),
        monthly_salary: Number(h.monthlySalary||0), daily_rate: Number(h.dailyRate||0),
        effective_start_date: Math.round(h.effectiveStartDate), is_deleted: !!h.deleted
      }
    });
  }
  async function pushSpendingHistory(w, s){
    await tbl('/rest/v1/worker_spending_histories', {
      method:'POST', prefer:'return=minimal',
      body: {
        client_uuid: s.id || uid4(), user_id: CL.profileId, local_worker_key: workerKey(w),
        daily_amount: Number(s.amount||0), effective_start_date: Math.round(s.effectiveDate),
        is_deleted: !!s.deleted
      }
    });
  }
  async function pushPiece(w, p){
    await tbl('/rest/v1/worker_piece_types', {
      method:'POST', prefer:'return=minimal',
      body: {
        client_uuid: p.id || uid4(), user_id: CL.profileId, local_worker_key: workerKey(w),
        name: p.name, unit_price: Number(p.price||0), created_at: Date.now(), is_deleted:false
      }
    });
  }
  Object.assign(window.CLOUD, { pushTx, patchTx, patchWorker, insertWorker, pushLeave, pushSalaryHistory, pushSpendingHistory, pushPiece });

  /* ---------- ربط الأفعال بالكتابة في السحابة ---------- */
  function boot(){
    /* بعد أن يبني التطبيق حالته المحلية، نُغلّف الأفعال لتكتب في القاعدة */
    const origAdd = App.addTx;
    App.addTx = function(type, amount, opts){
      const before = W().transactions.length;
      const res = origAdd.apply(null, arguments);
      if(!res) return res;
      const w = W();
      pushTx(w, res).catch(err=>{
        /* فشل الرفع: نتراجع محلياً ونُخبر المستخدم */
        w.transactions = w.transactions.filter(t=>t.id !== res.id);
        S.app.cloud.pending = Math.max(0, (S.app.cloud.pending||0) - 1);
        save(); render();
        opFeedback(false,'لم تُحفظ في السحابة', err.message || 'تعذر الاتصال');
      });
      return res;
    };

    const origDel = App.deleteTx;
    App.deleteTx = function(id){
      const w = W();
      const tx = w.transactions.find(t=>t.id===id);
      origDel(id);
      if(tx) patchTx(tx.uuid || tx.id, { is_deleted: true })
        .catch(err=>opFeedback(false,'تعذر الحذف من السحابة', err.message));
    };

    const origEdit = App.saveTxEdit;
    App.saveTxEdit = function(id){
      const w = W();
      const tx = w.transactions.find(t=>t.id===id);
      const amtEl = $('#e_amount'), dateEl = $('#e_date'), noteEl = $('#e_note');
      const patch = {};
      if(amtEl) patch.amount = Number(amtEl.value||0);
      if(dateEl && dateEl.value) patch.tx_timestamp = Math.round(tsForDate(dateEl.value));
      if(noteEl) patch.voice_text = noteEl.value || null;
      origEdit(id);
      if(tx) patchTx(tx.uuid || tx.id, patch).catch(err=>opFeedback(false,'تعذر التحديث في السحابة', err.message));
    };

    const origUserSave = App.saveUserSettings;
    App.saveUserSettings = function(){
      origUserSave();
      const w = W();
      patchWorker(w, {
        employee_name: w.name, monthly_salary: Number(w.monthlySalary||0),
        standard_spending_amount: Number(w.standardSpending||0),
        opening_balance: Number(w.openingBalance||0),
        start_work_date: Math.round(w.startWorkDate),
        work_mode: w.workMode, is_work_paused: !!w.isWorkPaused,
        is_spending_deducted_from_salary: w.spendDeducted !== false,
        currency: w.currency, employee_number: w.employeeNumber || null
      }).catch(err=>opFeedback(false,'تعذر حفظ الإعدادات في السحابة', err.message));
    };

    const origAddLeave = App.addLeave;
    App.addLeave = function(){
      const before = W().leaves.length;
      origAddLeave();
      const w = W();
      if(w.leaves.length > before) {
        const l = w.leaves[w.leaves.length-1];
        pushLeave(w, l).catch(err=>opFeedback(false,'تعذر حفظ الإجازة في السحابة', err.message));
      }
    };

    const origAddSalary = App.addSalaryHistory;
    App.addSalaryHistory = function(){
      const before = W().salaryHistory.length;
      origAddSalary();
      const w = W();
      if(w.salaryHistory.length > before) {
        const h = w.salaryHistory[w.salaryHistory.length-1];
        pushSalaryHistory(w, h).catch(err=>opFeedback(false,'تعذر حفظ الأجر في السحابة', err.message));
      }
    };

    const origAddSpend = App.addSpendingHistory;
    App.addSpendingHistory = function(){
      const before = W().spendingHistory.length;
      origAddSpend();
      const w = W();
      if(w.spendingHistory.length > before) {
        const s = w.spendingHistory[w.spendingHistory.length-1];
        pushSpendingHistory(w, s).catch(err=>opFeedback(false,'تعذر حفظ الصرفة في السحابة', err.message));
      }
    };

    const origAddPiece = App.addPiece;
    App.addPiece = function(){
      const before = W().pieces.length;
      origAddPiece();
      const w = W();
      if(w.pieces.length > before) {
        const p = w.pieces[w.pieces.length-1];
        pushPiece(w, p).catch(err=>opFeedback(false,'تعذر حفظ الصنف في السحابة', err.message));
      }
    };

    const origAddWorker = App.addWorker;
    App.addWorker = function(){
      const beforeWorkers = S.workers.filter(x=>!x.archived).length;
      origAddWorker();
      if(S.workers.filter(x=>!x.archived).length > beforeWorkers){
        const w = W();
        insertWorker(w).catch(err=>opFeedback(false,'تعذر إنشاء العامل في السحابة', err.message));
      }
    };

    /* حالة الاتصال في الشريط العلوي */
    refreshBadge();
  }

  function refreshBadge(){
    const t2 = document.querySelector('#greeting');
    if(!t2) return;
    let name = '';
    try { name = (typeof W === 'function' && W()) ? (W().name || '') : ''; } catch(e){ name = ''; }
    t2.textContent = (name ? 'مرحباً بك ' + name : 'مرحباً بك') + (CL.online ? ' • متصل بالسحابة' : ' • محلي');
  }

  /* نُغلّف render حتى تبقى شارة الاتصال ظاهرة بعد كل رسم */
  const _render = window.render;
  window.render = function(){
    if(typeof _render === 'function') _render.apply(null, arguments);
    refreshBadge();
  };

  /* ---------- بوابة الدخول ---------- */
  const GATE_HTML = `
  <div id="cloudGate" style="position:absolute;inset:0;z-index:200;display:none;align-items:center;justify-content:center;
       background:rgba(2,6,23,.92);backdrop-filter:blur(6px);padding:18px">
    <div style="width:100%;max-width:380px;background:var(--surface);border:1px solid var(--border);border-radius:20px;padding:20px">
      <div style="text-align:center;margin-bottom:14px">
        <div style="font-size:16px;font-weight:800;color:var(--text)">الدخول إلى حسابك</div>
        <div style="font-size:11.5px;color:var(--muted);margin-top:4px;line-height:1.7">
          تظهر بياناتك الحقيقية من السحابة. المفتاح يُحفظ في هذا المتصفح فقط.
        </div>
      </div>
      <div class="field" style="margin-bottom:10px"><label>البريد الإلكتروني</label>
        <input id="cg_email" type="email" dir="ltr" placeholder="you@example.com" autocomplete="username"></div>
      <div class="field" style="margin-bottom:10px"><label>كلمة المرور</label>
        <input id="cg_pass" type="password" dir="ltr" placeholder="••••••••" autocomplete="current-password"></div>
      <div class="field" style="margin-bottom:10px"><label>المفتاح العام (Publishable key)</label>
        <input id="cg_key" dir="ltr" placeholder="sb_publishable_… أو eyJhbGci…"></div>
      <div class="field" style="margin-bottom:14px"><label>عنوان المشروع</label>
        <input id="cg_url" dir="ltr" value="https://uhltmyilhsjusssvughr.supabase.co"></div>
      <button class="btn green wide" id="cg_btn" onclick="CLOUD.doLogin()">دخول وسحب بياناتي</button>
      <div id="cg_msg" style="font-size:11.5px;color:var(--red);margin-top:10px;line-height:1.6"></div>
      <button class="btn ghost wide" style="margin-top:10px;font-size:11.5px" onclick="CLOUD.useLocal()">المتابعة ببيانات تجريبية محلية</button>
    </div>
  </div>`;

  CLOUD.doLogin = async function(){
    const btn = document.querySelector('#cg_btn');
    const msg = document.querySelector('#cg_msg');
    msg.textContent = 'جارٍ الدخول…';
    if(btn) btn.disabled = true;
    try{
      await signIn(
        document.querySelector('#cg_url').value,
        document.querySelector('#cg_key').value,
        document.querySelector('#cg_email').value.trim(),
        document.querySelector('#cg_pass').value
      );
      document.querySelector('#cloudGate').style.display = 'none';
      refreshBadge();
      opFeedback(true,'تم الاتصال بحسابك', (S.workers.length) + ' عامل و' +
        S.workers.reduce((n,w)=>n+(w.transactions||[]).length,0) + ' عملية.');
    }catch(e){
      msg.textContent = 'تعذر الدخول: ' + (e.message || e);
      if(btn) btn.disabled = false;
    }
  };
  CLOUD.useLocal = function(){
    document.querySelector('#cloudGate').style.display = 'none';
    refreshBadge();
  };
  CLOUD.openGate = function(){
    let g = document.querySelector('#cloudGate');
    if(!g){ document.body.insertAdjacentHTML('beforeend', GATE_HTML); g = document.querySelector('#cloudGate'); }
    g.style.display = 'flex';
    const k = document.querySelector('#cg_key'); if(k) k.value = CL.key;
    const e = document.querySelector('#cg_email'); if(e && CL.email) e.value = CL.email;
  };
  window.CLOUD = CLOUD;

  /* ---------- التشغيل ---------- */
  document.addEventListener('DOMContentLoaded', ()=>{
    document.body.insertAdjacentHTML('beforeend', GATE_HTML);
    boot();
    if(CL.access && CL.key){
      pull().then(()=>{ refreshBadge(); }).catch(()=>{ CLOUD.openGate(); });
    } else {
      CLOUD.openGate();
    }
  });
})();
