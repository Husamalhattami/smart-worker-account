// Supabase Edge Function: smart-sms-gateway
// Supabase Auth "Send SMS Hook" adapter for Smart-SMS-Gateway.
// Required Edge Function Secrets (configure in Supabase Dashboard, NEVER inside APK):
//   SMART_SMS_GATEWAY_URL, SMART_SMS_GATEWAY_API_KEY (or SMART_SMS_GATEWAY_TOKEN), SEND_SMS_HOOK_SECRET (optional)

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type, webhook-id, webhook-timestamp, webhook-signature",
};

function normalizePhoneForSms(rawPhone: string): string {
  const cleaned = rawPhone.replace(/[^\d+]/g, "");
  return cleaned.startsWith("+") ? cleaned : `+${cleaned}`;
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
    // Standard Supabase Send SMS Hook shape: { user: { phone }, sms: { otp } }
    const rawPhone: string = String(payload?.user?.phone ?? payload?.phone ?? "").trim();
    const otp: string = String(payload?.sms?.otp ?? payload?.otp ?? "").trim();

    if (!rawPhone || !otp) {
      return new Response(
        JSON.stringify({ error: { http_code: 400, message: "Missing phone or otp payload" } }),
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
      }),
    });

    if (!smsResp.ok) {
      const errBody = await smsResp.text();
      return new Response(
        JSON.stringify({
          error: {
            http_code: smsResp.status,
            message: `Smart-SMS-Gateway failed: ${errBody.slice(0, 200)}`,
          },
        }),
        { status: 502, headers: { ...corsHeaders, "Content-Type": "application/json" } },
      );
    }

    return new Response(JSON.stringify({ ok: true }), {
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
