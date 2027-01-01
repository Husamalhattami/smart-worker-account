-- ============================================================================
--  سكربت تشخيص قاعدة Supabase — تطبيق «حساب العامل الذكي»
--  الغرض: جمع الحقائق من قاعدة البيانات الحقيقية بدل التخمين.
--
--  كيف تستخدمه:
--    Supabase Dashboard → SQL Editor → New query → الصق القسم المطلوب → Run
--    (شغّل قسماً واحداً في كل مرة؛ إن ظهر خطأ «relation does not exist» فهذه
--     بحد ذاتها معلومة مهمة وليست مشكلة في السكربت.)
--
--  آمن تماماً: SELECT فقط. لا حذف ولا تعديل ولا إنشاء.
--  لا يحتاج أي مفتاح service_role ولا كلمة مرور — صلاحية مالك المشروع في
--  SQL Editor كافية.
--
--  الخصوصية: كل الأرقام/البريد مموّهة عمداً (آخر 4 أرقام فقط). لا يوجد أي
--  رمز OTP كامل في النتائج. لا ترسل لي أي مفتاح أو كلمة مرور.
-- ============================================================================


-- ============================ Q0) هل هذه الجداول موجودة؟ ====================
-- ماذا يعني: null = الجدول غير موجود في قاعدتك الحقيقية (انحراف مخطط).
-- ملاحظة من مراجعة المستودع: otp_requests و message_templates **غير موجودين**
-- في أي ملف SQL بالمستودع، فهذا السؤال حاسم.
select
  to_regclass('public.otp_requests')        as otp_requests,
  to_regclass('public.message_templates')   as message_templates,
  to_regclass('public.account_closures')    as account_closures,
  to_regclass('public.period_closures')     as period_closures,
  to_regclass('public.worker_transactions') as worker_transactions,
  to_regclass('public.profile_auth_identities') as profile_auth_identities;


-- ============================ Q1) أعمدة الجداول الحسّاسة ====================
-- ماذا يعني: أعرف الأعمدة الحقيقية لأكتب الإصلاحات على أساسها لا على أساس
-- أسماء مفترضة (مثال: هل العمود body أم body_ar أم content؟).
select table_name, string_agg(column_name || ':' || data_type, ', ' order by ordinal_position) as columns
from information_schema.columns
where table_schema = 'public'
  and table_name in ('otp_requests','message_templates','profiles','profile_auth_identities',
                     'account_closures','worker_transactions','sync_events','devices')
group by table_name
order by table_name;


-- ============================ Q2) دوال الإقفال والهوك والإرسال =============
-- ماذا يعني: هل close_worker_period موجودة فعلاً؟ وما توقيعها؟ وهل الهوك
-- send_sms_to_gateway_v2 هو المُنشأ فعلاً على القاعدة؟
select p.proname,
       pg_get_function_identity_arguments(p.oid) as args,
       p.prosecdef as security_definer,
       pg_get_userbyid(p.proowner) as owner
from pg_proc p
join pg_namespace n on n.oid = p.pronamespace
where n.nspname = 'public'
  and (p.proname like 'close%' or p.proname like '%sms%' or p.proname like '%otp%'
       or p.proname in ('process_sync_batch','pull_user_cloud_data','resolve_current_profile',
                        'create_phone_link_challenge','complete_phone_link_challenge'))
order by p.proname;


-- ============================ Q3) RLS لكل جدول ============================
-- ماذا يعني: relrowsecurity=false على جدول فيه بيانات مستخدمين = خطر مباشر.
-- policy_rows=0 مع RLS=true = لا أحد يقرأ (مقصود أحياناً مثل trial_install_registry).
select c.relname as table_name,
       c.relrowsecurity as rls_enabled,
       (select count(*) from pg_policies p where p.schemaname='public' and p.tablename=c.relname) as policy_rows
from pg_class c
join pg_namespace n on n.oid=c.relnamespace
where n.nspname='public' and c.relkind='r'
order by c.relrowsecurity asc, policy_rows asc, c.relname;


-- ============================ Q4) القوالب: هل تطابق المتوقع؟ ===============
-- ماذا يعني: مفتاح القالب ونشاطه والقناة وطول النص، وهل يحتوي {{OTP_CODE}}.
-- القناة يجب أن تكون SMS، والمفتاح يجب أن يكون نشطاً وإلا فالإرسال يفشل (400).
select
  coalesce(to_jsonb(t)->>'template_key', to_jsonb(t)->>'key')                as template_key,
  (to_jsonb(t)->>'is_active')::text                                          as is_active,
  coalesce(to_jsonb(t)->>'channel', to_jsonb(t)->>'delivery_channel')        as channel,
  length(coalesce(to_jsonb(t)->>'body', to_jsonb(t)->>'body_template',
                  to_jsonb(t)->>'body_ar', to_jsonb(t)->>'body_arabic',
                  to_jsonb(t)->>'content', to_jsonb(t)->>'message_body',
                  to_jsonb(t)->>'template_body', to_jsonb(t)->>'text'))      as body_length,
  (coalesce(to_jsonb(t)->>'body', to_jsonb(t)->>'body_ar',
            to_jsonb(t)->>'content', to_jsonb(t)->>'text') like '%{{OTP_CODE}}%') as has_otp_placeholder,
  coalesce(to_jsonb(t)->>'required_vars', to_jsonb(t)->>'required_variables') as required_vars
from public.message_templates t
order by 1;


-- ============================ Q5) آخر 20 رسالة OTP (مموّهة) =================
-- ماذا يعني: أهم استعلام في هذا الملف.
--  • status: pending = لم تُرسل بعد (طابور متأخر أو عامل متوقف)
--  • age_seconds عند الإرسال: إن كان > 60 فرمزك ينتهي قبل أن يصل (سبب «الكود خطأ»)
--  • نفس الرقم بصفوف متعددة خلال دقيقة = إعادة إرسال تُبطل الرمز السابق
select
  (to_jsonb(o)->>'id')::bigint                                   as id,
  right(regexp_replace(coalesce(to_jsonb(o)->>'phone',''), '\D', '', 'g'), 4) as phone_last4,
  coalesce(to_jsonb(o)->>'status', '?')                          as status,
  (to_jsonb(o)->>'created_at')::timestamptz                      as created_at,
  (to_jsonb(o)->>'sent_at')::timestamptz                         as sent_at,
  extract(epoch from ((to_jsonb(o)->>'sent_at')::timestamptz
                      - (to_jsonb(o)->>'created_at')::timestamptz))::int as delivery_seconds,
  extract(epoch from (now() - (to_jsonb(o)->>'created_at')::timestamptz))::int as age_seconds,
  left(coalesce(to_jsonb(o)->>'error', to_jsonb(o)->>'last_error', ''), 120) as error_text
from public.otp_requests o
order by (to_jsonb(o)->>'id')::bigint desc
limit 20;


-- ============================ Q6) طابور OTP المعلّق ========================
-- ماذا يعني: صفوف pending قديمة = العامل الذي يقرأ الطابور لا يعمل (cron/worker).
select coalesce(to_jsonb(o)->>'status','?') as status,
       count(*) as rows,
       min((to_jsonb(o)->>'created_at')::timestamptz) as oldest,
       max((to_jsonb(o)->>'created_at')::timestamptz) as newest
from public.otp_requests o
group by 1 order by 1;


-- ============================ Q7) صحة الملفات الشخصية ======================
-- ماذا يعني:
--  • profiles_without_auth = ملف يتيم (لا يمكن الدخول إليه)
--  • duplicate_local_user_id > 0 = حسابان بنفس المعرّف المحلي (خلط بيانات)
--  • duplicate_phone = نفس الرقم على أكثر من ملف = أهم سبب لفشل «الدخول بالجوال»
select
  (select count(*) from public.profiles where auth_user_id is null)                as profiles_without_auth,
  (select count(*) from (select local_user_id from public.profiles
                          where local_user_id is not null
                          group by 1 having count(*) > 1) x)                       as duplicate_local_user_id,
  (select count(*) from (select regexp_replace(coalesce(phone_digits,''),'\D','','g') p
                          from public.profiles
                          where coalesce(phone_digits,'') <> ''
                          group by 1 having count(*) > 1) y)                       as duplicate_phone;


-- ============================ Q8) هويات الدخول مقابل الملفات ===============
-- ماذا يعني: كل مستخدم في auth.users يجب أن يكون له ملف واحد. الفاقد = مستخدم
-- يستطيع تسجيل الدخول لكن التطبيق لا يجد بياناته (شكوى «دخلت ولا أرى حسابي»).
select
  (select count(*) from auth.users)                                                as auth_users,
  (select count(*) from public.profiles where auth_user_id is not null)             as profiles_with_auth,
  (select count(*) from auth.users u
     left join public.profiles p on p.auth_user_id = u.id
   where p.id is null)                                                             as auth_users_without_profile,
  (select count(*) from public.profile_auth_identities)                            as identities_rows;


-- ============================ Q9) حركات مسمومة داخل فترة مقفلة ==============
-- ماذا يعني: حركة تاريخها ≤ حد الإقفال ولا تحمل locked_closure_uuid.
-- هذه الصفوف تُرفض من الخادم (trigger) وتُسدّ طابور المزامنة إلى الأبد.
select ac.user_id, ac.local_worker_key,
       count(*) as poisoned_rows,
       min(t.tx_timestamp) as oldest_tx_ms,
       max(t.tx_timestamp) as newest_tx_ms,
       max(ac.period_end_ms) as locked_cutoff_ms
from public.worker_transactions t
join public.account_closures ac
  on ac.user_id = t.user_id
 and ac.local_worker_key = coalesce(nullif(btrim(t.local_worker_key),''),'default')
 and ac.is_locked = true
where t.locked_closure_uuid is null
  and t.tx_timestamp <= ac.period_end_ms
group by 1,2 order by poisoned_rows desc;


-- ============================ Q10) إقفالات متقاطعة + اتساق المجاميع ========
-- ماذا يعني: تداخل فترات لنفس العامل = مستحيل منطقياً (الإقفال لا يجب أن يتراجع).
select user_id, local_worker_key,
       count(*) as closures,
       count(distinct period_end_ms) as distinct_cutoffs,
       max(period_end_ms) as max_cutoff_ms,
       min(period_start_ms) as min_start_ms
from public.account_closures
where is_locked = true
group by 1,2
having count(*) > count(distinct period_end_ms)
order by closures desc;


-- ============================ Q11) تراكم المزامنة ==========================
-- ماذا يعني: صفوف معلّقة لكل مستخدم + حالة التحقق من الهاتف.
-- رقم كبير = أحداث محجوزة بسبب بوابة phone_verified أو حاجز الإقفال.
select p.id as profile_id,
       right(regexp_replace(coalesce(p.phone_digits,''),'\D','','g'),4) as phone_last4,
       coalesce(p.phone_verified,false) as phone_verified,
       (select count(*) from public.sync_events se where se.user_id = p.id) as total_events,
       (select count(*) from public.sync_events se
         where se.user_id = p.id and coalesce(se.processed,false) = false) as unprocessed_events,
       (select count(*) from public.devices d where d.user_id = p.id) as devices
from public.profiles p
order by unprocessed_events desc nulls last
limit 20;


-- ============================ Q12) ملخص للنسخ واللصق (آمن) ==================
-- شغّل هذا أخيراً وانسخ الناتج كنص واحد — لا يحتوي أي رقم كامل ولا أي سر.
select
  'tables=' || (select count(*) from information_schema.tables where table_schema='public') ||
  ' | otp_requests_exists=' || (to_regclass('public.otp_requests') is not null) ||
  ' | message_templates_exists=' || (to_regclass('public.message_templates') is not null) ||
  ' | close_worker_period_exists=' || exists(select 1 from pg_proc p join pg_namespace n on n.oid=p.pronamespace
                                             where n.nspname='public' and p.proname='close_worker_period') ||
  ' | close_account_period_exists=' || exists(select 1 from pg_proc p join pg_namespace n on n.oid=p.pronamespace
                                             where n.nspname='public' and p.proname='close_account_period') ||
  ' | otp_pending=' || (select count(*) from public.otp_requests o where coalesce(to_jsonb(o)->>'status','')='pending') ||
  ' | active_templates=' || (select count(*) from public.message_templates t where (to_jsonb(t)->>'is_active')::boolean is true) ||
  ' | profiles=' || (select count(*) from public.profiles) ||
  ' | profiles_without_auth=' || (select count(*) from public.profiles where auth_user_id is null) as summary;
