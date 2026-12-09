// Supabase Edge Function: payment-webhook
// Handles:
// 1. Server-verified webhook callbacks (Stripe / PayTabs / Moyasar adapter)
// 2. Creates verified subscription & payment activation ONLY via server-side signature checks
// Required Edge Function Secrets (configure in Supabase Dashboard, NEVER inside APK):
//   SUPABASE_URL, SUPABASE_SERVICE_ROLE_KEY, PAYMENT_WEBHOOK_SECRET, STRIPE_SECRET_KEY (optional)

import { createClient } from "https://esm.sh/@supabase/supabase-js@2";

const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type, stripe-signature, x-webhook-signature",
};

async function verifyHmacSha256Hex(secret: string, payload: string, signatureHex: string): Promise<boolean> {
  const key = await crypto.subtle.importKey(
    "raw",
    new TextEncoder().encode(secret),
    { name: "HMAC", hash: "SHA-256" },
    false,
    ["sign"],
  );
  const sigBuffer = await crypto.subtle.sign("HMAC", key, new TextEncoder().encode(payload));
  const computed = Array.from(new Uint8Array(sigBuffer))
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");
  return computed.toLowerCase() === signatureHex.trim().toLowerCase();
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") {
    return new Response("ok", { headers: corsHeaders });
  }

  try {
    const supabaseUrl = Deno.env.get("SUPABASE_URL") ?? "";
    const serviceRoleKey = Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "";
    const webhookSecret = Deno.env.get("PAYMENT_WEBHOOK_SECRET") ?? "";

    if (!supabaseUrl || !serviceRoleKey) {
      return new Response(JSON.stringify({ error: "Server configuration missing" }), {
        status: 500,
        headers: { ...corsHeaders, "Content-Type": "application/json" },
      });
    }

    const rawBody = await req.text();
    const signatureHeader = req.headers.get("x-webhook-signature") ?? "";

    if (!webhookSecret) {
      return new Response(JSON.stringify({ error: "PAYMENT_WEBHOOK_SECRET not configured" }), {
        status: 500,
        headers: { ...corsHeaders, "Content-Type": "application/json" },
      });
    }

    const validSig = await verifyHmacSha256Hex(webhookSecret, rawBody, signatureHeader);
    if (!validSig) {
      return new Response(JSON.stringify({ error: "Invalid webhook signature" }), {
        status: 401,
        headers: { ...corsHeaders, "Content-Type": "application/json" },
      });
    }

    const event = JSON.parse(rawBody);
    const adminClient = createClient(supabaseUrl, serviceRoleKey);

    const paymentId: string | null = event.payment_id ?? event.metadata?.payment_id ?? null;
    const providerPaymentId: string = String(event.provider_payment_id ?? event.id ?? "");
    const status: string = String(event.status ?? "FAILED").toUpperCase();
    const paidAmount = Number(event.amount ?? 0);
    const currency = String(event.currency ?? "").trim().toUpperCase();
    const failureReason: string | null = event.failure_reason ?? null;

    if (!providerPaymentId || !currency) {
      return new Response(JSON.stringify({ error: "provider_payment_id and currency required" }), {
        status: 400,
        headers: { ...corsHeaders, "Content-Type": "application/json" },
      });
    }

    const { data, error } = await adminClient.rpc("apply_verified_payment", {
      p_payment_id: paymentId,
      p_provider_payment_id: providerPaymentId,
      p_status: status,
      p_paid_amount: paidAmount,
      p_currency: currency,
      p_raw_reference: event,
      p_failure_reason: failureReason,
    });

    if (error) {
      return new Response(JSON.stringify({ error: error.message }), {
        status: 400,
        headers: { ...corsHeaders, "Content-Type": "application/json" },
      });
    }

    return new Response(JSON.stringify({ ok: true, result: data }), {
      status: 200,
      headers: { ...corsHeaders, "Content-Type": "application/json" },
    });
  } catch (err) {
    return new Response(JSON.stringify({ error: String(err) }), {
      status: 500,
      headers: { ...corsHeaders, "Content-Type": "application/json" },
    });
  }
});
