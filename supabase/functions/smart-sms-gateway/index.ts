// Supabase Edge Function: smart-sms-gateway
// Supabase Auth "Send SMS Hook" adapter for Smart-SMS-Gateway.
// Single source of truth: public.message_templates in Supabase.
// NEVER hardcodes OTP text and NEVER adds app name/prefixes/suffixes outside the DB template.
//
// Required Edge Function Secrets (configure in Supabase Dashboard, NEVER inside APK):
//   SUPABASE_URL (auto-injected by Supabase)
//   SUPABASE_SERVICE_ROLE_KEY (auto-injected by Supabase)
//   SMART_SMS_GATEWAY_URL
//   SMART_SMS_GATEWAY_API_KEY (or SMART_SMS_GATEWAY_TOKEN)
// Optional:
//   OTP_EXPIRY_MINUTES (used only if template contains {EXPIRY_MINUTES})

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type, webhook-id, webhook-timestamp, webhook-signature, x-otp-template-key",
};

const SMS_ALLOWED_CHANNELS = new Set([
  "SMS",
  "IN_APP_AND_SMS",
  "IN_APP_AND_OPTIONAL_SMS",
]);

const PLACEHOLDER_REGEX = /\{([A-Za-z0-9_]+)\}/g;
const CONDITIONAL_BLOCK_REGEX = /\{\{#([A-Za-z0-9_]+)\}\}([\s\S]*?)\{\{\/\1\}\}/g;

interface MessageTemplateRow {
  template_key?: string;
  key?: string;
  channel?: string;
  delivery_channel?: string;
  body?: string;
  body_template?: string;
  body_ar?: string;
  body_arabic?: string;
  content?: string;
  message_body?: string;
  template_body?: string;
  text?: string;
  required_vars?: string[] | string | null;
  required_variables?: string[] | string | null;
  is_active?: boolean;
  enabled?: boolean;
}

function pickNonEmpty(...values: unknown[]): string {
  for (const v of values) {
    const s = String(v ?? "").trim();
    if (s.length > 0 && s !== "null" && s !== "undefined") {
      return s;
    }
  }
  return "";
}

function pickRawNonEmpty(...values: unknown[]): string {
  for (const v of values) {
    if (typeof v === "string" && v.trim().length > 0 && v.trim() !== "null" && v.trim() !== "undefined") {
      return v.replace(/\r\n/g, "\n").replace(/\r/g, "\n");
    }
  }
  return "";
}

function normalizePhoneForSms(rawPhone: string): string {
  const cleaned = rawPhone.replace(/[^\d+]/g, "");
  if (cleaned.startsWith("+")) return cleaned;
  if (cleaned.startsWith("00") && cleaned.length > 6) {
    return `+${cleaned.slice(2)}`;
  }
  return `+${cleaned}`;
}

function resolveOtpTemplateKey(
  payload: Record<string, any>,
  hasNewPhone: boolean,
  otpType: string,
  headerTemplateKey: string,
): string | null {
  const explicitKey = pickNonEmpty(
    payload?.template_key,
    payload?.sms?.template_key,
    headerTemplateKey,
    payload?.user?.user_metadata?.otp_template_key,
  ).toUpperCase();

  if (
    explicitKey === "OTP_ACTIVATION" ||
    explicitKey === "OTP_PASSWORD_RESET" ||
    explicitKey === "OTP_PHONE_VERIFICATION"
  ) {
    return explicitKey;
  }

  const normalizedType = otpType.trim().toLowerCase();
  if (
    hasNewPhone ||
    normalizedType === "phone_change" ||
    normalizedType === "phone_verification" ||
    normalizedType === "phone_link"
  ) {
    return "OTP_PHONE_VERIFICATION";
  }

  if (
    normalizedType === "recovery" ||
    normalizedType === "password_reset" ||
    normalizedType === "reset_password"
  ) {
    return "OTP_PASSWORD_RESET";
  }

  if (
    normalizedType === "signup" ||
    normalizedType === "sms" ||
    normalizedType === "invite" ||
    normalizedType === "magiclink" ||
    normalizedType === "activation"
  ) {
    return "OTP_ACTIVATION";
  }

  return null;
}

function parseVarList(raw: unknown): Set<string> {
  const out = new Set<string>();
  if (Array.isArray(raw)) {
    for (const item of raw) {
      const k = String(item ?? "").trim().replace(/^\{|\}$/g, "").toUpperCase();
      if (k) out.add(k);
    }
    return out;
  }
  if (typeof raw === "string" && raw.trim().length > 0) {
    const cleaned = raw.trim();
    if (cleaned.startsWith("[")) {
      try {
        const parsed = JSON.parse(cleaned);
        if (Array.isArray(parsed)) return parseVarList(parsed);
      } catch {
        // fall through to delimiter split
      }
    }
    for (const part of cleaned.split(/[,;\n]/)) {
      const k = part.trim().replace(/^\{|\}$/g, "").toUpperCase();
      if (k) out.add(k);
    }
  }
  return out;
}

function renderTemplateVerbatim(
  rawTemplate: string,
  vars: Record<string, string>,
  requiredVars: Set<string>,
): { ok: true; text: string } | { ok: false; code: string; message: string } {
  const normalizedVars: Record<string, string> = {};
  for (const [k, v] of Object.entries(vars)) {
    normalizedVars[k.trim().toUpperCase()] = String(v ?? "").trim();
  }
  if (normalizedVars.OTP_CODE) {
    if (!normalizedVars.CODE) normalizedVars.CODE = normalizedVars.OTP_CODE;
    if (!normalizedVars.OTP) normalizedVars.OTP = normalizedVars.OTP_CODE;
  }

  for (const reqKey of requiredVars) {
    const val = normalizedVars[reqKey] ?? "";
    if (!val || /\{[A-Za-z0-9_]+\}/.test(val)) {
      return {
        ok: false,
        code: "TEMPLATE_MISSING_VARIABLE",
        message: `Missing required variable: ${reqKey}`,
      };
    }
  }

  // Handle conditional blocks {{#KEY}}...{{/KEY}}
  let working = rawTemplate.replace(CONDITIONAL_BLOCK_REGEX, (_match, rawKey, block) => {
    const key = String(rawKey).toUpperCase();
    return normalizedVars[key] ? String(block) : "";
  });

  // Replace variables line by line, dropping lines that contain only blank optional variables.
  const lines = working.split("\n");
  const outLines: string[] = [];
  for (const line of lines) {
    const matches = [...line.matchAll(PLACEHOLDER_REGEX)].map((m) => m[1].toUpperCase());
    if (matches.length === 0) {
      outLines.push(line);
      continue;
    }
    const hasRequired = matches.some((k) => requiredVars.has(k));
    const optionalKeys = matches.filter((k) => !requiredVars.has(k));
    if (!hasRequired && optionalKeys.length > 0 && optionalKeys.every((k) => !normalizedVars[k])) {
      continue;
    }
    const replaced = line.replace(PLACEHOLDER_REGEX, (full, rawKey) => {
      const key = String(rawKey).toUpperCase();
      if (normalizedVars[key]) return normalizedVars[key];
      if (!requiredVars.has(key)) return "";
      return full;
    });
    outLines.push(replaced);
  }

  const finalText = outLines.join("\n").replace(/\n{3,}/g, "\n\n").trim();

  if (/\{[A-Za-z0-9_]+\}/.test(finalText) || finalText.includes("{{#") || finalText.includes("{{/")) {
    return {
      ok: false,
      code: "TEMPLATE_UNRESOLVED_PLACEHOLDER",
      message: "Rendered template still contains unresolved placeholder(s)",
    };
  }

  if (!finalText) {
    return {
      ok: false,
      code: "TEMPLATE_EMPTY_OUTPUT",
      message: "Rendered template output is empty",
    };
  }

  return { ok: true, text: finalText };
}

async function fetchCentralTemplate(
  supabaseUrl: string,
  serviceRoleKey: string,
  templateKey: string,
): Promise<{ ok: true; row: MessageTemplateRow } | { ok: false; code: string; status: number; message: string }> {
  const endpoint =
    `${supabaseUrl.replace(/\/+$/, "")}/rest/v1/message_templates` +
    `?select=*&template_key=eq.${encodeURIComponent(templateKey)}&is_active=eq.true&limit=1`;

  const resp = await fetch(endpoint, {
    method: "GET",
    headers: {
      "apikey": serviceRoleKey,
      "Authorization": `Bearer ${serviceRoleKey}`,
      "Accept": "application/json",
    },
  });

  if (!resp.ok) {
    const errText = await resp.text();
    return {
      ok: false,
      code: "TEMPLATE_FETCH_FAILED",
      status: 502,
      message: `Failed to fetch public.message_templates (${templateKey}): HTTP ${resp.status} ${errText.slice(0, 160)}`,
    };
  }

  const rows = await resp.json();
  if (!Array.isArray(rows) || rows.length === 0) {
    return {
      ok: false,
      code: "TEMPLATE_NOT_FOUND",
      status: 500,
      message: `Active central template not found in public.message_templates: ${templateKey}`,
    };
  }

  return { ok: true, row: rows[0] as MessageTemplateRow };
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") {
    return new Response("ok", { headers: corsHeaders });
  }

  try {
    const gatewayUrl = (Deno.env.get("SMART_SMS_GATEWAY_URL") ?? "").trim();
    const gatewayToken = (Deno.env.get("SMART_SMS_GATEWAY_API_KEY") ?? Deno.env.get("SMART_SMS_GATEWAY_TOKEN") ?? "").trim();
    const supabaseUrl = (Deno.env.get("SUPABASE_URL") ?? "").trim();
    const serviceRoleKey = (Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "").trim();
    const defaultExpiryMinutes = (Deno.env.get("OTP_EXPIRY_MINUTES") ?? "").trim();

    if (!gatewayUrl) {
      return new Response(
        JSON.stringify({ error: { http_code: 500, message: "SMART_SMS_GATEWAY_URL not configured" } }),
        { status: 500, headers: { ...corsHeaders, "Content-Type": "application/json" } },
      );
    }

    if (!supabaseUrl || !serviceRoleKey) {
      return new Response(
        JSON.stringify({ error: { http_code: 500, message: "TEMPLATE_CONFIG_MISSING: SUPABASE_URL or SUPABASE_SERVICE_ROLE_KEY missing" } }),
        { status: 500, headers: { ...corsHeaders, "Content-Type": "application/json" } },
      );
    }

    const payload = await req.json();
    // Supabase Auth Send SMS Hook shapes:
    //   - signup / login / phone recovery: { user: { phone }, sms: { otp } }
    //   - phone_change / phone linking for email/Google accounts:
    //     { user: { phone: "", new_phone: "+967..." }, sms: { otp } }
    const newPhone = pickNonEmpty(
      payload?.user?.new_phone,
      payload?.user?.phone_change,
      payload?.new_phone,
    );
    const existingPhone = pickNonEmpty(
      payload?.user?.phone,
      payload?.phone,
    );
    const rawPhone = newPhone || existingPhone;
    const otp = pickNonEmpty(payload?.sms?.otp, payload?.otp);
    const otpType = pickNonEmpty(
      payload?.sms?.otp_type,
      payload?.sms?.type,
      payload?.type,
      newPhone ? "phone_change" : "sms",
    );

    if (!rawPhone || !otp) {
      const missing: string[] = [];
      if (!rawPhone) missing.push("phone/new_phone");
      if (!otp) missing.push("otp");
      return new Response(
        JSON.stringify({
          error: {
            http_code: 400,
            message: `Missing phone or otp payload (missing: ${missing.join(", ")}, type: ${otpType})`,
          },
        }),
        { status: 400, headers: { ...corsHeaders, "Content-Type": "application/json" } },
      );
    }

    const headerTemplateKey = req.headers.get("x-otp-template-key") ?? "";
    const templateKey = resolveOtpTemplateKey(payload, Boolean(newPhone), otpType, headerTemplateKey);
    if (!templateKey) {
      return new Response(
        JSON.stringify({
          error: {
            http_code: 400,
            message: `UNKNOWN_OTP_TEMPLATE_TYPE: Cannot map otpType=${otpType} to a central template_key`,
          },
        }),
        { status: 400, headers: { ...corsHeaders, "Content-Type": "application/json" } },
      );
    }

    // Fetch strictly from public.message_templates — ZERO hardcoded fallback allowed.
    const fetched = await fetchCentralTemplate(supabaseUrl, serviceRoleKey, templateKey);
    if (!fetched.ok) {
      return new Response(
        JSON.stringify({ error: { http_code: fetched.status, code: fetched.code, message: fetched.message } }),
        { status: fetched.status, headers: { ...corsHeaders, "Content-Type": "application/json" } },
      );
    }

    const row = fetched.row;
    const channel = pickNonEmpty(row.channel, row.delivery_channel).toUpperCase();
    if (!SMS_ALLOWED_CHANNELS.has(channel)) {
      return new Response(
        JSON.stringify({
          error: {
            http_code: 400,
            code: "CHANNEL_NOT_ALLOWED_FOR_SMS",
            message: `Template ${templateKey} channel (${channel || "EMPTY"}) is not allowed for SMS gateway`,
          },
        }),
        { status: 400, headers: { ...corsHeaders, "Content-Type": "application/json" } },
      );
    }

    const rawBody = pickRawNonEmpty(
      row.body,
      row.body_template,
      row.body_ar,
      row.body_arabic,
      row.content,
      row.message_body,
      row.template_body,
      row.text,
    );
    if (!rawBody) {
      return new Response(
        JSON.stringify({
          error: {
            http_code: 500,
            code: "TEMPLATE_BODY_EMPTY",
            message: `Central template ${templateKey} has an empty body`,
          },
        }),
        { status: 500, headers: { ...corsHeaders, "Content-Type": "application/json" } },
      );
    }

    const requiredVars = parseVarList(row.required_vars ?? row.required_variables);
    if (requiredVars.size === 0) {
      requiredVars.add("OTP_CODE");
    }
    const expiryMinutes = pickNonEmpty(
      payload?.sms?.expiry_minutes,
      payload?.expiry_minutes,
      defaultExpiryMinutes,
    );

    const rendered = renderTemplateVerbatim(
      rawBody,
      {
        OTP_CODE: otp,
        ...(expiryMinutes ? { EXPIRY_MINUTES: expiryMinutes } : {}),
      },
      requiredVars,
    );
    if (!rendered.ok) {
      return new Response(
        JSON.stringify({ error: { http_code: 500, code: rendered.code, message: rendered.message } }),
        { status: 500, headers: { ...corsHeaders, "Content-Type": "application/json" } },
      );
    }

    const phone = normalizePhoneForSms(rawPhone);
    const message = rendered.text;

    const headers: Record<string, string> = {
      "Content-Type": "application/json",
    };
    if (gatewayToken) {
      headers["Authorization"] = `Bearer ${gatewayToken}`;
      headers["x-api-key"] = gatewayToken;
    }

    // Forward the exact rendered central-template text verbatim.
    // Intentionally omits standalone `otp` and `app` fields so the SMS gateway
    // cannot substitute its own template or prepend the app name.
    const smsResp = await fetch(gatewayUrl, {
      method: "POST",
      headers,
      body: JSON.stringify({
        phone,
        to: phone,
        message,
        text: message,
        body: message,
        preserve_message: true,
        raw_message: true,
        skip_template: true,
        template_key: templateKey,
        template_source: "public.message_templates",
        type: otpType,
        channel: "sms",
      }),
    });

    if (!smsResp.ok) {
      const errBody = await smsResp.text();
      return new Response(
        JSON.stringify({
          error: {
            http_code: smsResp.status,
            message: `Smart-SMS-Gateway failed (${otpType}/${templateKey}): ${errBody.slice(0, 200)}`,
          },
        }),
        { status: 502, headers: { ...corsHeaders, "Content-Type": "application/json" } },
      );
    }

    return new Response(
      JSON.stringify({
        ok: true,
        type: otpType,
        template_key: templateKey,
        template_source: "public.message_templates",
        preserve_message: true,
      }),
      {
        status: 200,
        headers: { ...corsHeaders, "Content-Type": "application/json" },
      },
    );
  } catch (err) {
    return new Response(
      JSON.stringify({ error: { http_code: 500, message: String(err) } }),
      { status: 500, headers: { ...corsHeaders, "Content-Type": "application/json" } },
    );
  }
});
