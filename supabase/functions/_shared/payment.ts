// Sandbox-only boundary. No external packages; use native fetch and Web Crypto.
type Json = Record<string, unknown>;
type Fetcher = typeof fetch;
type Config = {
  supabaseUrl: string; anonKey: string; serviceKey: string;
  serverKey: string; merchantId: string;
};
export class PaymentError extends Error {
  constructor(readonly code: string, readonly status = 400) { super(code); }
}
const UUID = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;
const ORDER = /^SLT-SB-[0-9a-f]{32}$/;
const SNAP = "https://app.sandbox.midtrans.com/snap/v1/transactions";
const STATUS = "https://api.sandbox.midtrans.com/v2";
const CHECKOUT = "https://app.sandbox.midtrans.com/snap/v3/redirection/";
const MAX_AMOUNT = BigInt(Number.MAX_SAFE_INTEGER);
const REQUEST_LIMIT = 32768;
const RESPONSE_LIMIT = 131072;

function object(value: unknown): Json {
  if (!value || typeof value !== "object" || Array.isArray(value)) throw new PaymentError("INVALID_RESPONSE", 502);
  return value as Json;
}
function field(value: unknown, max = 128): string {
  if (typeof value !== "string" || !value.length || value.length > max) throw new PaymentError("INVALID_RESPONSE", 502);
  return value;
}
function nullable(value: unknown): string | null {
  return value == null ? null : field(value);
}
function uuid(value: unknown): string {
  if (typeof value !== "string" || !UUID.test(value)) throw new PaymentError("INVALID_ID");
  return value.toLowerCase();
}
function order(value: unknown): string {
  if (typeof value !== "string" || !ORDER.test(value)) throw new PaymentError("INVALID_ORDER_ID");
  return value;
}
function amount(value: unknown): bigint {
  if (typeof value !== "string" || !/^\d{1,16}(?:\.0{1,2})?$/.test(value)) throw new PaymentError("INVALID_PROVIDER_AMOUNT", 502);
  const parsed = BigInt(value.split(".")[0]);
  if (parsed <= 0n || parsed > MAX_AMOUNT) throw new PaymentError("INVALID_PROVIDER_AMOUNT", 502);
  return parsed;
}
function response(data: unknown, status = 200): Response {
  return new Response(JSON.stringify(data), { status, headers: {
    "Content-Type": "application/json", "Cache-Control": "no-store", "X-Content-Type-Options": "nosniff",
  } });
}
async function boundedJson(message: Request | Response, status: number): Promise<Json> {
  const limit = message instanceof Request ? REQUEST_LIMIT : RESPONSE_LIMIT;
  const length = message.headers.get("content-length");
  if (length && Number(length) > limit) throw new PaymentError("BODY_TOO_LARGE", status);
  const reader = message.body?.getReader();
  if (!reader) throw new PaymentError("INVALID_BODY", status);
  const decoder = new TextDecoder("utf-8", { fatal: true });
  let size = 0, text = "";
  try {
    while (true) {
      const part = await reader.read();
      if (part.done) break;
      size += part.value.byteLength;
      if (size > limit) throw new PaymentError("BODY_TOO_LARGE", status);
      text += decoder.decode(part.value, { stream: true });
    }
    text += decoder.decode();
    return object(JSON.parse(text));
  } catch (e) {
    if (e instanceof PaymentError && e.code === "BODY_TOO_LARGE") throw e;
    throw new PaymentError("INVALID_BODY", status);
  } finally {
    await reader.cancel().catch(() => {});
    reader.releaseLock();
  }
}
export function configFromEnv(): Config {
  return validateConfig({
    supabaseUrl: Deno.env.get("SUPABASE_URL") ?? "",
    anonKey: Deno.env.get("SUPABASE_ANON_KEY") ?? "",
    serviceKey: Deno.env.get("SUPABASE_SERVICE_ROLE_KEY") ?? "",
    serverKey: Deno.env.get("MIDTRANS_SERVER_KEY") ?? "",
    merchantId: Deno.env.get("MIDTRANS_MERCHANT_ID") ?? "",
  });
}
function validateConfig(c: Config): Config {
  if (!c.supabaseUrl || !c.anonKey || !c.serviceKey || !c.serverKey.startsWith("SB-Mid-server-")
      || !c.merchantId.trim() || c.merchantId.length > 128) {
    throw new PaymentError("SANDBOX_NOT_CONFIGURED", 503);
  }
  const url = new URL(c.supabaseUrl);
  if (!["http:", "https:"].includes(url.protocol) || url.username || url.password || url.search || url.hash
      || (url.pathname !== "/" && url.pathname !== "")) throw new PaymentError("SANDBOX_NOT_CONFIGURED", 503);
  return { ...c, supabaseUrl: c.supabaseUrl.replace(/\/$/, "") };
}
async function sha512(text: string): Promise<string> {
  const hash = await crypto.subtle.digest("SHA-512", new TextEncoder().encode(text));
  return Array.from(new Uint8Array(hash), b => b.toString(16).padStart(2, "0")).join("");
}
export async function verifySignature(data: Json, key: string): Promise<boolean> {
  const { order_id, status_code, gross_amount, signature_key } = data;
  if (typeof order_id !== "string" || !ORDER.test(order_id) ||
      typeof status_code !== "string" || !/^\d{3}$/.test(status_code) ||
      typeof gross_amount !== "string" || !/^\d{1,16}(?:\.\d{1,2})?$/.test(gross_amount) ||
      typeof signature_key !== "string" || !/^[a-fA-F0-9]{128}$/.test(signature_key)) return false;
  const expected = await sha512(order_id + status_code + gross_amount + key);
  const actual = signature_key.toLowerCase();
  let diff = 0;
  for (let i = 0; i < expected.length; i++) diff |= expected.charCodeAt(i) ^ actual.charCodeAt(i);
  return diff === 0;
}
export function snapRequest(prepared: Json): Json {
  const payment = object(prepared.payment);
  const minutes = prepared.expiry_minutes;
  const start = new Date(field(prepared.expiry_start));
  if (!Number.isInteger(minutes) || Number(minutes) < 5 || Number(minutes) > 15 || !Number.isFinite(start.getTime())) {
    throw new PaymentError("INVALID_EXPIRY", 502);
  }
  // Explicit UTC+07:00 timestamp expected by Midtrans. No device time.
  const wib = new Date(start.getTime() + 7 * 3600000).toISOString().slice(0,19).replace("T"," ") + " +0700";
  const deadline = new Date(field(payment.expires_at)).getTime();
  if (start.getTime() + Number(minutes) * 60000 !== deadline) throw new PaymentError("INVALID_EXPIRY", 502);
  return {
    transaction_details: { order_id: order(payment.order_id), gross_amount: Number(amount(payment.amount)) },
    enabled_payments: ["bca_va", "bni_va", "bri_va", "permata_va"],
    expiry: { start_time: wib, duration: minutes, unit: "minutes" },
  };
}
function checkout(data: Json): { token: string; url: string } {
  const token = field(data.token);
  const url = field(data.redirect_url, 512);
  if (!/^[A-Za-z0-9_-]{1,128}$/.test(token) || url !== CHECKOUT + token) throw new PaymentError("INVALID_CHECKOUT", 502);
  return { token, url };
}
// Safe owner response. Never include gateway order ID, provider transaction
// ID, server credentials, raw gateway data, or checkout URL outside checkout.
function publicPayment(p: Json, includeCheckout = false): Json {
  const result: Json = {
    payment_id: p.payment_id, booking_id: p.booking_id, amount: p.amount,
    currency: p.currency, status: p.status, booking_status: p.booking_status,
    checkout_state: p.checkout_state, expires_at: p.expires_at,
    booking_expires_at: p.booking_expires_at, paid_at: p.paid_at,
    verified_at: p.verified_at, review_required: p.reconciliation_reason != null,
    review_reason: p.reconciliation_reason,
  };
  // A URL is a bearer-like checkout capability. Return only for a live owner
  // attempt, never after cancellation/expiry/success or a review condition.
  if (includeCheckout && p.status === "pending" && p.booking_status === "pending_payment"
      && p.checkout_state === "ready" && p.reconciliation_reason == null
      && Date.parse(String(p.expires_at)) > Date.now()
      && Date.parse(String(p.booking_expires_at)) > Date.now()) {
    result.checkout_url = checkout({ token: p.checkout_token, redirect_url: p.checkout_url }).url;
  }
  return result;
}
export class PaymentBackend {
  private c: Config;
  constructor(config: Config, private fetcher: Fetcher = fetch) { this.c = validateConfig(config); }

  private async request(url: string, init: RequestInit): Promise<Response> {
    try {
      return await this.fetcher(url, { ...init, redirect: "error", signal: AbortSignal.timeout(12000) });
    } catch {
      throw new PaymentError("UPSTREAM_UNAVAILABLE", 503);
    }
  }
  private headers(key: string, token = key): HeadersInit {
    return { apikey: key, Authorization: "Bearer " + token, "Content-Type": "application/json", Accept: "application/json" };
  }
  private midtransHeaders(): HeadersInit {
    return { Authorization: "Basic " + btoa(this.c.serverKey + ":"), Accept: "application/json", "Content-Type": "application/json" };
  }
  async owner(req: Request): Promise<string> {
    const auth = req.headers.get("Authorization") ?? "";
    const match = /^Bearer ([A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+)$/.exec(auth);
    if (!match || auth.length > 8192) throw new PaymentError("AUTHENTICATION_REQUIRED", 401);
    const r = await this.request(this.c.supabaseUrl + "/auth/v1/user", { headers: this.headers(this.c.anonKey, match[1]) });
    if (!r.ok) {
      await r.body?.cancel();
      if (r.status === 401 || r.status === 403 || r.status === 400) throw new PaymentError("AUTHENTICATION_REQUIRED", 401);
      throw new PaymentError("UPSTREAM_UNAVAILABLE", 503);
    }
    const user = await boundedJson(r, 502);
    // Auth endpoint resolves a real signed-in user; never accept a request-supplied owner.
    if (user.role !== "authenticated") throw new PaymentError("AUTHENTICATION_REQUIRED", 401);
    return uuid(user.id);
  }
  private async rpc(name: string, args: Json): Promise<Json> {
    const r = await this.request(this.c.supabaseUrl + "/rest/v1/rpc/" + name,
      { method: "POST", headers: this.headers(this.c.serviceKey), body: JSON.stringify(args) });
    if (!r.ok) { await r.body?.cancel(); throw new PaymentError("DATABASE_UNAVAILABLE", 503); }
    const data = await boundedJson(r, 502);
    if (data.ok !== true) {
      const code = typeof data.code === "string" ? data.code : "PAYMENT_INTERNAL_ERROR";
      const known = ["BOOKING_NOT_FOUND","BOOKING_EXPIRED","INVALID_BOOKING_STATUS","PAYMENT_REVIEW_REQUIRED",
        "INVALID_PAYMENT_AMOUNT","INSUFFICIENT_HOLD_TIME","PAYMENT_NOT_FOUND","PROVIDER_MISMATCH","INVALID_CHECKOUT","CHECKOUT_CONFLICT",
        "INVALID_RECONCILE_BATCH","INVALID_RECONCILE_OUTCOME","RECONCILE_LEASE_LOST","RECONCILE_REPLAY"];
      throw new PaymentError(known.includes(code) ? code : "PAYMENT_INTERNAL_ERROR",
        code.endsWith("NOT_FOUND") ? 404 : 409);
    }
    return data;
  }
  async create(owner: string, bookingId: string): Promise<Json> {
    const prepared = await this.rpc("payment_prepare", { p_owner: owner, p_booking_id: bookingId });
    let payment = object(prepared.payment);
    if (prepared.should_create === true) {
      const id = uuid(payment.payment_id);
      try {
        const body = snapRequest(prepared);
        // Never retry a create after a transport failure. A 404 GET Status
        // can also mean the Snap token exists but no payment was selected.
        const r = await this.request(SNAP, { method: "POST", headers: this.midtransHeaders(), body: JSON.stringify(body) });
        if (!r.ok) { await r.body?.cancel(); throw new PaymentError("CHECKOUT_UNCERTAIN", 503); }
        const snap = checkout(await boundedJson(r, 502));
        const saved = await this.rpc("payment_record_checkout", { p_payment_id: id, p_token: snap.token, p_url: snap.url });
        payment = object(saved.payment);
      } catch {
        // If the response/persistence was lost, keep the same attempt. Never
        // allocate a replacement on an uncertain result.
        try {
          await this.rpc("payment_record_checkout", { p_payment_id: id, p_token: null, p_url: null });
        } catch { /* Creating state is also fail-closed. */ }
        throw new PaymentError("CHECKOUT_UNCERTAIN", 503);
      }
    }
    return publicPayment(payment, true);
  }
  async list(owner: string, bookingId: string): Promise<Json[]> {
    const data = await this.rpc("payment_get_owned", { p_owner: owner, p_booking_id: bookingId });
    if (!Array.isArray(data.payments)) throw new PaymentError("INVALID_RESPONSE", 502);
    return data.payments.map(object);
  }
  async verifyOrder(orderId: string): Promise<Json | null> {
    const expected = order(orderId);
    const r = await this.request(STATUS + "/" + expected + "/status", { headers: this.midtransHeaders() });
    // Midtrans may respond with JSON status_code 404 even with HTTP 200.
    if (r.status === 404) { await r.body?.cancel(); return null; }
    if (!r.ok) { await r.body?.cancel(); throw new PaymentError("PROVIDER_UNAVAILABLE", 503); }
    const data = await boundedJson(r, 502);
    if (data.status_code === "404") return null;
    if (data.order_id !== expected || data.merchant_id !== this.c.merchantId ||
        data.currency !== "IDR" || typeof data.status_code !== "string" ||
        !/^2\d\d$/.test(data.status_code)) throw new PaymentError("PROVIDER_RESPONSE_MISMATCH", 502);
    const status = field(data.transaction_status, 64);
    if ((status === "settlement" || (status === "capture" && data.fraud_status === "accept")) && data.status_code !== "200") {
      throw new PaymentError("PROVIDER_RESPONSE_MISMATCH", 502);
    }
    return object((await this.rpc("payment_apply_verified", {
      p_order_id: expected, p_transaction_id: field(data.transaction_id),
      p_amount: amount(data.gross_amount).toString(), p_currency: data.currency,
      p_provider_status: status, p_fraud_status: nullable(data.fraud_status), p_method: nullable(data.payment_type),
    })).payment);
  }
  /** Scheduler uses only persisted order IDs, and the same verified status path
   * as customer refresh/webhook. It has no provider create or refund path. */
  async reconcile(nonce: string): Promise<Json> {
    const data = await this.rpc("payment_reconcile_claim", { p_nonce: uuid(nonce), p_limit: 6 });
    if (!Array.isArray(data.claims) || data.claims.length > 6) throw new PaymentError("INVALID_RESPONSE", 502);
    const claims = data.claims.map(value => {
      const row = object(value);
      return { id: uuid(row.payment_id), orderId: order(row.order_id), lease: uuid(row.lease) };
    });
    const outcomes = await Promise.all(claims.map(async claim => {
      let outcome = "unavailable";
      try {
        outcome = await this.verifyOrder(claim.orderId) ? "verified" : "not_found";
      } catch (error) {
        if (error instanceof PaymentError && ["PROVIDER_MISMATCH","PROVIDER_RESPONSE_MISMATCH",
            "INVALID_PROVIDER_AMOUNT"].includes(error.code)) outcome = "mismatch";
      }
      try {
        await this.rpc("payment_reconcile_finish", { p_payment_id: claim.id, p_lease: claim.lease, p_outcome: outcome });
        return outcome;
      } catch { return "unfinished"; } // lease is recoverable after timeout
    }));
    const counts: Record<string, number> = { verified: 0, not_found: 0, unavailable: 0, mismatch: 0, unfinished: 0 };
    for (const outcome of outcomes) counts[outcome]++;
    return { claimed: claims.length, ...counts };
  }
  async status(owner: string, bookingId: string, paymentId?: string): Promise<Json> {
    const rows = await this.list(owner, bookingId);
    if (!paymentId) return { payments: rows.map(p => publicPayment(p)) };
    const row = rows.find(p => p.payment_id === paymentId);
    if (!row) throw new PaymentError("PAYMENT_NOT_FOUND", 404);
    const verified = await this.verifyOrder(order(row.order_id));
    return { payment: publicPayment(verified ?? row), provider_found: verified !== null };
  }
  async webhook(data: Json): Promise<Json> {
    if (!(await verifySignature(data, this.c.serverKey))) throw new PaymentError("INVALID_SIGNATURE", 401);
    // Signature does not cover every status field. Never use webhook status
    // as authority: retrieve independently authenticated GET Status.
    const verified = await this.verifyOrder(order(data.order_id));
    if (!verified) throw new PaymentError("PROVIDER_STATUS_NOT_FOUND", 503);
    await this.rpc("payment_note_webhook", { p_payment_id: uuid(verified.payment_id) });
    return { received: true };
  }
}
export type Route = "payment-create" | "payment-status" | "midtrans-webhook" | "payment-reconcile";

/** The scheduler secret is independent of both the Midtrans and Supabase
 * service keys. A signed request is useful for at most 90 seconds. Claims
 * serialize repeated requests, so replay never creates an external order. */
export async function verifyReconcileRequest(req: Request, secret: string, now = Date.now()): Promise<boolean> {
  if (!/^[0-9a-f]{64}$/.test(secret)) return false;
  const time = req.headers.get("X-Selat-Time") ?? "";
  const nonce = req.headers.get("X-Selat-Nonce") ?? "";
  const signature = req.headers.get("X-Selat-Signature") ?? "";
  if (!/^\d{10}$/.test(time) || !UUID.test(nonce) || !/^[0-9a-f]{64}$/.test(signature) ||
      Math.abs(Math.floor(now / 1000) - Number(time)) > 90) return false;
  const decode = (hex: string) => Uint8Array.from(hex.match(/../g)!, v => parseInt(v, 16));
  const key = await crypto.subtle.importKey("raw", decode(secret), { name: "HMAC", hash: "SHA-256" }, false, ["verify"]);
  return await crypto.subtle.verify("HMAC", key, decode(signature),
    new TextEncoder().encode("selat-reconcile-v1:" + time + ":" + nonce));
}

export function handler(route: Route, config: () => Config = configFromEnv, fetcher: Fetcher = fetch,
  reconcileSecret: () => string = () => Deno.env.get("PAYMENT_RECONCILE_SECRET") ?? "") {
  return async (req: Request): Promise<Response> => {
    try {
      if (req.method !== "POST") return response({ ok: false, code: "METHOD_NOT_ALLOWED" }, 405);
      if (!(req.headers.get("content-type") ?? "").toLowerCase().startsWith("application/json")) {
        return response({ ok: false, code: "INVALID_CONTENT_TYPE" }, 415);
      }
      if (route === "payment-reconcile") {
        const secret = reconcileSecret();
        if (!/^[0-9a-f]{64}$/.test(secret)) throw new PaymentError("RECONCILE_NOT_CONFIGURED", 503);
        if (!(await verifyReconcileRequest(req, secret))) throw new PaymentError("INVALID_RECONCILE_SIGNATURE", 401);
        const body = await boundedJson(req, 400);
        if (Object.keys(body).length !== 0) throw new PaymentError("INVALID_REQUEST");
        const result = await new PaymentBackend(config(), fetcher).reconcile(req.headers.get("X-Selat-Nonce")!);
        return response({ ok: true, ...result });
      }
      const backend = new PaymentBackend(config(), fetcher);
      if (route === "midtrans-webhook") return response({ ok: true, ...await backend.webhook(await boundedJson(req, 400)) });
      const owner = await backend.owner(req);
      const body = await boundedJson(req, 400);
      const allowed = route === "payment-create" ? ["booking_id"] : ["booking_id","payment_id"];
      if (Object.keys(body).some(k => !allowed.includes(k))) throw new PaymentError("INVALID_REQUEST");
      const booking = uuid(body.booking_id);
      const result = route === "payment-create" ? { payment: await backend.create(owner, booking) }
        : await backend.status(owner, booking, body.payment_id === undefined ? undefined : uuid(body.payment_id));
      return response({ ok: true, ...result });
    } catch (e) {
      // No raw provider response, card data, signature, secrets or bearer token in logs.
      return e instanceof PaymentError ? response({ ok: false, code: e.code }, e.status)
        : response({ ok: false, code: "PAYMENT_INTERNAL_ERROR" }, 500);
    }
  };
}
