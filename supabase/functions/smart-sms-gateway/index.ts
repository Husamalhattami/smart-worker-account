// Supabase Edge Function: smart-sms-gateway
// Supabase Auth "Send SMS Hook" adapter for Smart-SMS-Gateway.
// Required Edge Function Secrets (configure in Supabase Dashboard, NEVER inside APK):
//   SMART_SMS_GATEWAY_URL, SMART_SMS_GATEWAY_API_KEY (or SMART_SMS_GATEWAY_TOKEN), SEND_SMS_HOOK_SECRET (optional)

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type, webhook-id, webhook-timestamp, webhook-signature",
};

function pickNonEmpty(...values: unknown[]): string {
  for (const v of values) {
    const s = String(v ?? "").trim();
    if (s.length > 0 && s !== "null" && s !== "undefined") {
      return s;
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

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") {
    return new Response("ok", { headers: corsHeaders });
  }

  try {
    const gatewayUrl = (Deno.env.get("SMART_SMS_GATEWAY_URL") ?? "").trim();
    const gatewayToken = (Deno.env.get("SMART_SMS_GATEWAY_API_KEY") ?? Deno.env.get("SMART_SMS_GATEWAY_TOKEN") ?? "").trim();

    if (!gatewayUrl) {
      return new Response(
        JSON.stringify({ error: { http_code: 500, message: "SMART_SMS_GATEWAY_URL not configured" } }),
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

    const phone = normalizePhoneForSms(rawPhone);
    const message = `رمز التحقق الخاص بتطبيق حساب العامل الذكي هو: ${otp}`;

    const headers: Record<string, string> = {
      "Content-Type": "application/json",
    };
    if (gatewayToken) {
      headers["Authorization"] = `Bearer ${gatewayToken}`;
      headers["x-api-key"] = gatewayToken;
    }

    const smsResp = await fetch(gatewayUrl, {
      method: "POST",
      headers,
      body: JSON.stringify({
        phone,
        to: phone,
        otp,
        message,
        app: "SmartWorkerAccount",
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
            message: `Smart-SMS-Gateway failed (${otpType}): ${errBody.slice(0, 200)}`,
          },
        }),
        { status: 502, headers: { ...corsHeaders, "Content-Type": "application/json" } },
      );
    }

    return new Response(JSON.stringify({ ok: true, type: otpType }), {
      status: 200,
      headers: { ...corsHeaders, "Content-Type": "application/json" },
    });
  } catch (err) {
    return new Response(
      JSON.stringify({ error: { http_code: 500, message: String(err) } }),
      { status: 500, headers: { ...corsHeaders, "Content-Type": "application/json" } },
    );
  }
});
