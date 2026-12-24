// Supabase Edge Function: reward-sms-gateway
// مخصصة حصرياً لجدول public.reward_sms_requests — بدون أي مكتبات خارجية (Deno.serve)
// - لا تصل إلى profiles أو subscriptions أو subscription_plans أو otp_requests أو أي جدول مكافآت.
// - تتحقق من x-gateway-token مقابل السر REWARD_SMS_GATEWAY_TOKEN بالزمن الثابت قبل أي عملية.
// - لا تغيّر نص المكافأة أو المستفيد، وتحدّث حقول التتبع فقط.

const CORS_HEADERS: Record<string, string> = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers": "authorization, x-client-info, apikey, content-type, x-gateway-token",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
};

const REWARD_QUEUE_TABLE = "reward_sms_requests";
const ALLOWED_REPORT_STATUSES = new Set(["PROCESSING", "RETRY", "SENT", "FAILED"]);

function jsonResponse(body: unknown, status = 200): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: {
      ...CORS_HEADERS,
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "no-store",
    },
  });
}

async function constantTimeTokenEquals(provided: string, expected: string): Promise<boolean> {
  const enc = new TextEncoder();
  const [hashA, hashB] = await Promise.all([
    crypto.subtle.digest("SHA-256", enc.encode(provided)),
    crypto.subtle.digest("SHA-256", enc.encode(expected)),
  ]);
  const bytesA = new Uint8Array(hashA);
  const bytesB = new Uint8Array(hashB);
  if (bytesA.length !== bytesB.length) return false;
  let diff = 0;
  for (let i = 0; i < bytesA.length; i++) {
    diff |= bytesA[i] ^ bytesB[i];
  }
  return diff === 0;
}

function isRowDue(row: Record<string, unknown>, nowMs: number): boolean {
  const nextRetryRaw = row["next_retry_at"];
  if (typeof nextRetryRaw !== "string" || !nextRetryRaw.trim()) return true;
  const parsed = Date.parse(nextRetryRaw);
  if (Number.isNaN(parsed)) return true;
  return parsed <= nowMs;
}

function isRetryExhausted(row: Record<string, unknown>): boolean {
  const rawRetries = typeof row["retry_count"] === "number" ? row["retry_count"] : 0;
  const rawMax = typeof row["max_retries"] === "number" ? row["max_retries"] : 0;
  return rawMax > 0 && rawRetries >= rawMax;
}

Deno.serve(async (req: Request) => {
  if (req.method === "OPTIONS") {
    return new Response("ok", { headers: CORS_HEADERS });
  }

  if (req.method !== "POST") {
    return jsonResponse({ code: "METHOD_NOT_ALLOWED", message: "Only POST is allowed." }, 405);
  }

  const supabaseUrl = (Deno.env.get("SUPABASE_URL") ?? "").trim().replace(/\/+$/, "");
  const serviceRoleKey = (Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "").trim();
  const gatewayTokenSecret = (Deno.env.get("REWARD_SMS_GATEWAY_TOKEN") ?? "").trim();

  if (!supabaseUrl || !serviceRoleKey) {
    return jsonResponse(
      { code: "SERVER_MISCONFIGURED", message: "SUPABASE_URL or SUPABASE_SERVICE_ROLE_KEY is missing on server." },
      500,
    );
  }

  if (!gatewayTokenSecret || gatewayTokenSecret.length < 16) {
    return jsonResponse(
      {
        code: "GATEWAY_TOKEN_NOT_CONFIGURED",
        message: "REWARD_SMS_GATEWAY_TOKEN secret is missing or too short (min 16 chars).",
      },
      500,
    );
  }

  const providedToken = (req.headers.get("x-gateway-token") ?? "").trim();
  if (!providedToken) {
    return jsonResponse({ code: "INVALID_GATEWAY_TOKEN", message: "Missing x-gateway-token header." }, 401);
  }

  const tokenOk = await constantTimeTokenEquals(providedToken, gatewayTokenSecret);
  if (!tokenOk) {
    return jsonResponse({ code: "INVALID_GATEWAY_TOKEN", message: "Invalid x-gateway-token header." }, 401);
  }

  let body: Record<string, unknown> = {};
  try {
    const rawText = await req.text();
    if (rawText.trim()) {
      const parsed = JSON.parse(rawText);
      if (parsed && typeof parsed === "object" && !Array.isArray(parsed)) {
        body = parsed as Record<string, unknown>;
      }
    }
  } catch {
    return jsonResponse({ code: "BAD_JSON", message: "Invalid JSON body." }, 400);
  }

  const action = typeof body["action"] === "string" ? body["action"].trim() : "";

  try {
    // 1. جلب الطلبات المصرح بها فقط التي حالتها PENDING أو RETRY
    if (action === "fetch_pending_rewards") {
      const rawLimit = typeof body["limit"] === "number" ? body["limit"] : 20;
      const limit = Math.min(Math.max(Math.trunc(rawLimit), 1), 50);

      const url =
        `${supabaseUrl}/rest/v1/${REWARD_QUEUE_TABLE}` +
        `?status=in.(PENDING,RETRY)&is_authorized=eq.true&source_app=eq.SMART_WORKER_ACCOUNT&order=created_at.asc&limit=${limit}`;

      const res = await fetch(url, {
        method: "GET",
        headers: {
          apikey: serviceRoleKey,
          Authorization: `Bearer ${serviceRoleKey}`,
          Accept: "application/json",
        },
      });
      const text = await res.text();
      if (!res.ok) {
        return jsonResponse({ code: "REWARD_QUEUE_FETCH_ERROR", details: text.slice(0, 240) }, res.status);
      }

      const parsed = text.trim() ? JSON.parse(text) : [];
      const rows = Array.isArray(parsed) ? (parsed as Record<string, unknown>[]) : [];
      const nowMs = Date.now();
      const eligibleRows = rows.filter((row) =>
        row["is_authorized"] === true && isRowDue(row, nowMs) && !isRetryExhausted(row),
      );

      return jsonResponse({ requests: eligibleRows });
    }

    // 2. حجز ذري للطلب (PENDING/RETRY -> PROCESSING) لمنع الإرسال المزدوج
    if (action === "claim_reward_request") {
      const remoteId = typeof body["remoteId"] === "string" ? body["remoteId"].trim().slice(0, 120) : "";
      const gatewayId = typeof body["gatewayId"] === "string" ? body["gatewayId"].trim().slice(0, 64) : "";
      if (!remoteId) {
        return jsonResponse({ code: "INVALID_REMOTE_ID", message: "Missing remoteId." }, 400);
      }

      const url =
        `${supabaseUrl}/rest/v1/${REWARD_QUEUE_TABLE}` +
        `?id=eq.${encodeURIComponent(remoteId)}&status=in.(PENDING,RETRY)&is_authorized=eq.true&source_app=eq.SMART_WORKER_ACCOUNT`;

      const claimPayload: Record<string, unknown> = {
        status: "PROCESSING",
        updated_at: new Date().toISOString(),
      };
      if (gatewayId) claimPayload["gateway_id"] = gatewayId;

      const res = await fetch(url, {
        method: "PATCH",
        headers: {
          apikey: serviceRoleKey,
          Authorization: `Bearer ${serviceRoleKey}`,
          "Content-Type": "application/json",
          Prefer: "return=representation",
        },
        body: JSON.stringify(claimPayload),
      });

      const text = await res.text();
      if (!res.ok && (text.includes("gateway_id") || text.includes("updated_at") || text.includes("PGRST204"))) {
        const retryRes = await fetch(url, {
          method: "PATCH",
          headers: {
            apikey: serviceRoleKey,
            Authorization: `Bearer ${serviceRoleKey}`,
            "Content-Type": "application/json",
            Prefer: "return=representation",
          },
          body: JSON.stringify({ status: "PROCESSING" }),
        });
        const retryText = await retryRes.text();
        if (!retryRes.ok) {
          return jsonResponse({ code: "REWARD_CLAIM_ERROR", details: retryText.slice(0, 240) }, retryRes.status);
        }
        const retryRows = retryText.trim() ? JSON.parse(retryText) : [];
        return jsonResponse({ claimed: Array.isArray(retryRows) && retryRows.length > 0 });
      }

      if (!res.ok) {
        return jsonResponse({ code: "REWARD_CLAIM_ERROR", details: text.slice(0, 240) }, res.status);
      }
      const rows = text.trim() ? JSON.parse(text) : [];
      return jsonResponse({ claimed: Array.isArray(rows) && rows.length > 0 });
    }

    // 3. تحديث حقول التتبع فقط (لا يسمح بتغيير بيانات المكافأة أو المستفيد)
    if (action === "report_reward_status") {
      const remoteId = typeof body["remoteId"] === "string" ? body["remoteId"].trim().slice(0, 120) : "";
      const status = typeof body["status"] === "string" ? body["status"].trim().toUpperCase() : "";

      if (!remoteId || !ALLOWED_REPORT_STATUSES.has(status)) {
        return jsonResponse(
          { code: "INVALID_STATUS_PAYLOAD", message: "Invalid reward status update payload." },
          400,
        );
      }

      const payload: Record<string, unknown> = {
        status,
        updated_at: new Date().toISOString(),
      };
      if (typeof body["retryCount"] === "number" && Number.isFinite(body["retryCount"])) {
        payload["retry_count"] = Math.max(0, Math.trunc(body["retryCount"]));
      }
      if (typeof body["errorMessage"] === "string") {
        payload["error_message"] = body["errorMessage"].slice(0, 240);
      } else if (body["errorMessage"] === null) {
        payload["error_message"] = null;
      }
      if (typeof body["sentAtIso"] === "string" && body["sentAtIso"].trim()) {
        payload["sent_at"] = body["sentAtIso"].trim();
      }
      if (typeof body["nextRetryAtIso"] === "string" && body["nextRetryAtIso"].trim()) {
        payload["next_retry_at"] = body["nextRetryAtIso"].trim();
      } else if (body["nextRetryAtIso"] === null) {
        payload["next_retry_at"] = null;
      }
      // معرّف تتبع داخلي تولّده البوابة محلياً (وليس معرّف شركة الاتصالات)
      if (typeof body["externalMessageId"] === "string" && body["externalMessageId"].trim()) {
        payload["external_message_id"] = body["externalMessageId"].trim().slice(0, 120);
      }
      if (typeof body["gatewayId"] === "string" && body["gatewayId"].trim()) {
        payload["gateway_id"] = body["gatewayId"].trim().slice(0, 64);
      }
      if (typeof body["simLabel"] === "string" && body["simLabel"].trim()) {
        payload["sim_info"] = body["simLabel"].trim().slice(0, 80);
      }

      // لا يُسمح بتعديل صف منتهٍ (SENT) أو غير مصرح به (is_authorized=false)
      const url =
        `${supabaseUrl}/rest/v1/${REWARD_QUEUE_TABLE}` +
        `?id=eq.${encodeURIComponent(remoteId)}&status=neq.SENT&is_authorized=eq.true&source_app=eq.SMART_WORKER_ACCOUNT`;
      const res = await fetch(url, {
        method: "PATCH",
        headers: {
          apikey: serviceRoleKey,
          Authorization: `Bearer ${serviceRoleKey}`,
          "Content-Type": "application/json",
          Prefer: "return=representation",
        },
        body: JSON.stringify(payload),
      });

      const respText = await res.text();
      if (!res.ok) {
        // احتياط محدود إذا كان أحد الأعمدة الاختيارية غير موجود بعد في جدول المستخدم
        const minimalPayload: Record<string, unknown> = { status };
        if (typeof payload["retry_count"] === "number") minimalPayload["retry_count"] = payload["retry_count"];
        if (payload["error_message"] !== undefined) minimalPayload["error_message"] = payload["error_message"];
        if (payload["sent_at"] !== undefined) minimalPayload["sent_at"] = payload["sent_at"];

        const fallbackRes = await fetch(url, {
          method: "PATCH",
          headers: {
            apikey: serviceRoleKey,
            Authorization: `Bearer ${serviceRoleKey}`,
            "Content-Type": "application/json",
            Prefer: "return=representation",
          },
          body: JSON.stringify(minimalPayload),
        });
        const fallbackText = await fallbackRes.text();
        if (!fallbackRes.ok) {
          return jsonResponse(
            { code: "REWARD_STATUS_UPDATE_ERROR", details: fallbackText.slice(0, 240) },
            fallbackRes.status,
          );
        }
        const fallbackRows = fallbackText.trim() ? JSON.parse(fallbackText) : [];
        return jsonResponse({ updated: Array.isArray(fallbackRows) && fallbackRows.length > 0 });
      }

      const updatedRows = respText.trim() ? JSON.parse(respText) : [];
      return jsonResponse({ updated: Array.isArray(updatedRows) && updatedRows.length > 0 });
    }

    return jsonResponse({ code: "UNKNOWN_ACTION", message: "Unsupported action." }, 400);
  } catch (err) {
    const message = err instanceof Error ? err.message : "Unexpected server error";
    return jsonResponse({ code: "INTERNAL_ERROR", message: message.slice(0, 200) }, 500);
  }
});
