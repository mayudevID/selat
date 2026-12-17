import { handler, snapRequest, verifySignature } from "./payment.ts";
import { reconcileFixtureSecret, reconcileRequest } from "./reconcile_test_support.ts";

function assert(value: unknown, label = "assertion failed"): asserts value {
  if (!value) throw new Error(label);
}
function eq(actual: unknown, expected: unknown, label = "unexpected value") {
  if (JSON.stringify(actual) !== JSON.stringify(expected)) throw new Error(label);
}
const owner = "55000000-0000-4000-8000-000000000001";
const booking = "56000000-0000-4000-8000-000000000001";
const paymentId = "57000000-0000-4000-8000-000000000001";
const orderId = "SLT-SB-57000000000040008000000000000001";
const key = "SB-Mid-server-test-fixture-not-a-real-key";
const merchant = "TEST-MERCHANT";
const cfg = { supabaseUrl: "http://127.0.0.1:54321", anonKey: "fixture-anon", serviceKey: "fixture-service", serverKey: key, merchantId: merchant };
const token = "fixture-token";
const url = "https://app.sandbox.midtrans.com/snap/v3/redirection/" + token;
const fakeJwt = "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiJmaXh0dXJlIn0.fake";
const start = new Date(Math.floor(Date.now() / 1000) * 1000);
const expires = new Date(start.getTime() + 10 * 60000).toISOString();
function json(data: unknown, status = 200) { return Response.json(data, { status }); }
function request(body: unknown, jwt: string | null = fakeJwt) {
  return new Request("http://localhost/test", { method: "POST", headers: {
    "Content-Type": "application/json", ...(jwt ? { Authorization: "Bearer " + jwt } : {}),
  }, body: JSON.stringify(body) });
}
async function signed(id = orderId, gross = "450000.00") {
  const input = id + "200" + gross + key;
  const signature_key = Array.from(new Uint8Array(await crypto.subtle.digest("SHA-512", new TextEncoder().encode(input))),
    b => b.toString(16).padStart(2,"0")).join("");
  return { order_id: id, gross_amount: gross, status_code: "200", signature_key,
    transaction_status: "settlement" };
}
function record(overrides: Record<string, unknown> = {}) {
  return { payment_id: paymentId, booking_id: booking, order_id: orderId, amount: "450000", currency: "IDR",
    status: "pending", booking_status: "pending_payment", checkout_state: "ready", checkout_token: token,
    checkout_url: url, expires_at: expires, booking_expires_at: expires,
    paid_at: null, verified_at: null, reconciliation_reason: null, ...overrides };
}

Deno.test("Midtrans signature verifies exact string representation and rejects tampering", async () => {
  const body = await signed();
  assert(await verifySignature(body,key));
  assert(!await verifySignature({ ...body, gross_amount: "450000" },key));
  assert(!await verifySignature({ ...body, signature_key: "0".repeat(128) },key));
  assert(!await verifySignature({ ...body, order_id: "unrelated-order" },key));
});
Deno.test("Snap payload uses immutable integer amount and explicit WIB expiry", () => {
  const body = snapRequest({ payment: record({ expires_at: "2027-01-01T00:10:00Z" }),
    expiry_start: "2027-01-01T00:00:00Z", expiry_minutes: 10 });
  eq(body, { transaction_details: { order_id: orderId, gross_amount: 450000 },
    enabled_payments: ["bca_va", "bni_va", "bri_va", "permata_va"],
    expiry: { start_time: "2027-01-01 07:00:00 +0700", duration: 10, unit: "minutes" } });
  let rejected = false;
  try { snapRequest({ payment: record(), expiry_start: start.toISOString(), expiry_minutes: 4 }); } catch { rejected = true; }
  assert(rejected);
});
Deno.test("unauthenticated and production key requests fail closed before mutation", async () => {
  let calls = 0;
  const f: typeof fetch = async () => { calls++; return json({}); };
  eq((await handler("payment-create", () => cfg, f)(request({ booking_id: booking }, null))).status,401);
  eq((await handler("payment-create", () => ({ ...cfg, serverKey: "Mid-server-production" }), f)(request({ booking_id: booking }))).status,503);
  eq(calls,0);
});
Deno.test("server validates Auth identity and forbids client-supplied amount or status", async () => {
  let calls = 0;
  const f: typeof fetch = async (input) => {
    calls++;
    assert(String(input).endsWith("/auth/v1/user"));
    return json({ id: owner, role: "authenticated" });
  };
  eq((await handler("payment-create", () => cfg, f)(request({ booking_id: booking, amount: 1, status: "succeeded" }))).status,400);
  eq(calls,1);
});
Deno.test("create sends trusted order and amount once, persists checkout, returns only safe owner data", async () => {
  let creates = 0, prepared = 0;
  const f: typeof fetch = async (input, init) => {
    const endpoint = String(input);
    if (endpoint.endsWith("/auth/v1/user")) return json({ id: owner, role: "authenticated" });
    if (endpoint.endsWith("/rpc/payment_prepare")) {
      eq(JSON.parse(String(init?.body)), { p_owner: owner, p_booking_id: booking });
      prepared++;
      return json({ ok: true, should_create: prepared === 1, expiry_start: start.toISOString(), expiry_minutes: 10, payment: record() });
    }
    if (endpoint.endsWith("/snap/v1/transactions")) {
      creates++;
      eq(JSON.parse(String(init?.body)).transaction_details, { order_id: orderId, gross_amount: 450000 });
      eq(new Headers(init?.headers).get("Authorization"), "Basic " + btoa(key + ":"));
      return json({ token, redirect_url: url });
    }
    if (endpoint.endsWith("/rpc/payment_record_checkout")) {
      eq(JSON.parse(String(init?.body)), { p_payment_id: paymentId, p_token: token, p_url: url });
      return json({ ok: true, payment: record() });
    }
    throw Error("unexpected network route");
  };
  const run = handler("payment-create", () => cfg, f);
  for (let i = 0; i < 2; i++) {
    const r = await run(request({ booking_id: booking }));
    eq(r.status,200);
    const { payment } = await r.json();
    eq(payment.checkout_url,url);
    assert(!("order_id" in payment) && !("checkout_token" in payment) && !("provider_transaction_id" in payment));
  }
  eq(creates,1);
});
Deno.test("network failure records unknown and does not retry provider creation", async () => {
  let creates = 0, marked = 0;
  const f: typeof fetch = async (input, init) => {
    const endpoint = String(input);
    if (endpoint.endsWith("/auth/v1/user")) return json({ id: owner, role: "authenticated" });
    if (endpoint.endsWith("/rpc/payment_prepare")) return json({ ok: true, should_create: true,
      expiry_start: start.toISOString(), expiry_minutes: 10, payment: record() });
    if (endpoint.endsWith("/snap/v1/transactions")) { creates++; throw Error("timeout"); }
    if (endpoint.endsWith("/rpc/payment_record_checkout")) {
      eq(JSON.parse(String(init?.body)), { p_payment_id: paymentId, p_token: null, p_url: null }); marked++;
      return json({ ok: true, payment: record({ checkout_state: "unknown" }) });
    }
    throw Error("unexpected network route");
  };
  const r = await handler("payment-create", () => cfg, f)(request({ booking_id: booking }));
  eq(r.status,503); eq((await r.json()).code,"CHECKOUT_UNCERTAIN");
  eq(creates,1); eq(marked,1);
});
Deno.test("webhook rejects invalid signature and independently verifies status before applying", async () => {
  let calls = 0;
  const f: typeof fetch = async (input, init) => {
    calls++;
    const endpoint = String(input);
    if (endpoint.endsWith("/status")) return json({ order_id: orderId, merchant_id: merchant, currency: "IDR",
      status_code: "201", transaction_status: "pending", gross_amount: "450000.00", transaction_id: "txn-test", payment_type: "bank_transfer" });
    if (endpoint.endsWith("/rpc/payment_apply_verified")) {
      const args = JSON.parse(String(init?.body));
      eq(args.p_provider_status,"pending");
      eq(args.p_amount,"450000");
      return json({ ok: true, payment: record() });
    }
    if (endpoint.endsWith("/rpc/payment_note_webhook")) {
      eq(JSON.parse(String(init?.body)), { p_payment_id: paymentId });
      return json({ ok: true });
    }
    throw Error("unexpected network route");
  };
  const run = handler("midtrans-webhook", () => cfg, f);
  eq((await run(request({ ...(await signed()), signature_key: "0".repeat(128) },null))).status,401);
  eq(calls,0);
  eq((await run(request(await signed(),null))).status,200);
  eq(calls,3);
});
Deno.test("unselected Snap 404 is not a failed or expired payment", async () => {
  let mutation = 0;
  const f: typeof fetch = async (input) => {
    const endpoint = String(input);
    if (endpoint.endsWith("/auth/v1/user")) return json({ id: owner, role: "authenticated" });
    if (endpoint.endsWith("/rpc/payment_get_owned")) return json({ ok: true, payments: [record()] });
    if (endpoint.endsWith("/status")) return json({ status_code: "404" });
    mutation++; throw Error("unexpected mutation");
  };
  const r = await handler("payment-status", () => cfg, f)(request({ booking_id: booking, payment_id: paymentId }));
  eq(r.status,200); const result = await r.json();
  eq(result.provider_found,false); eq(result.payment.status,"pending");
  assert(!("checkout_url" in result.payment)); eq(mutation,0);
});
Deno.test("wrong provider merchant, amount format and foreign order fail before trusted RPC", async () => {
  for (const patch of [{ merchant_id: "wrong" }, { gross_amount: "450000.01" }, { order_id: "wrong" }]) {
    let mutation = 0;
    const f: typeof fetch = async (input) => {
      if (String(input).endsWith("/status")) return json({ order_id: orderId, merchant_id: merchant, currency: "IDR",
        status_code: "200", transaction_status: "settlement", gross_amount: "450000.00", transaction_id: "txn-test",
        ...patch });
      mutation++; throw Error("unexpected mutation");
    };
    eq((await handler("midtrans-webhook", () => cfg, f)(request(await signed(),null))).status,502);
    eq(mutation,0);
  }
});
Deno.test("invalid or expired redirect is not returned to customer", async () => {
  for (const patch of [{ expires_at: "2000-01-01T00:00:00Z" }, { booking_status: "expired" },
      { reconciliation_reason: "PROVIDER_MISMATCH" }, { status: "succeeded" }]) {
    const f: typeof fetch = async (input) => String(input).endsWith("/auth/v1/user") ? json({ id: owner, role: "authenticated" }) :
      json({ ok: true, should_create: false, payment: record(patch) });
    const r = await handler("payment-create", () => cfg, f)(request({ booking_id: booking }));
    eq(r.status,200); assert(!("checkout_url" in (await r.json()).payment));
  }
});

Deno.test("scheduler rejects missing, wrong, stale and future HMAC before any privileged call", async () => {
  let calls=0;
  const f: typeof fetch=async()=>{calls++; return json({});};
  const run=handler("payment-reconcile",()=>cfg,f,()=>reconcileFixtureSecret);
  eq((await run(request({},null))).status,401);
  eq((await run(await reconcileRequest(crypto.randomUUID(),0,{},"b".repeat(64)))).status,401);
  eq((await run(await reconcileRequest(crypto.randomUUID(),-120))).status,401);
  eq((await run(await reconcileRequest(crypto.randomUUID(),120))).status,401);
  eq((await run(await reconcileRequest(crypto.randomUUID(),0,{booking_id:booking}))).status,400);
  eq((await handler("payment-reconcile",()=>cfg,f,()=> "")(await reconcileRequest())).status,503);
  eq(calls,0);
});
Deno.test("scheduler checks only leased orders and isolates 404, upstream error and verification", async () => {
  const ids = [paymentId,"57000000-0000-4000-8000-000000000002","57000000-0000-4000-8000-000000000003"];
  const orders = ids.map(id=>"SLT-SB-"+id.replaceAll("-",""));
  const leases = ids.map(()=>crypto.randomUUID());
  const nonce=crypto.randomUUID();
  const results = new Map<string,string>();
  const f: typeof fetch=async(input,init)=>{
    const endpoint=String(input);
    if(endpoint.endsWith("/rpc/payment_reconcile_claim")){
      eq(JSON.parse(String(init?.body)),{p_nonce:nonce,p_limit:6});
      return json({ok:true,claims:ids.map((id,i)=>({payment_id:id,order_id:orders[i],lease:leases[i]}))});
    }
    if(endpoint.endsWith("/"+orders[0]+"/status")) return json({status_code:"404"});
    if(endpoint.endsWith("/"+orders[1]+"/status")) return json({},503);
    if(endpoint.endsWith("/"+orders[2]+"/status")) return json({order_id:orders[2],merchant_id:merchant,
      currency:"IDR",status_code:"200",transaction_status:"settlement",gross_amount:"450000.00",transaction_id:"reconcile-txn"});
    if(endpoint.endsWith("/rpc/payment_apply_verified")){
      eq(JSON.parse(String(init?.body)).p_order_id,orders[2]);
      return json({ok:true,payment:record()});
    }
    if(endpoint.endsWith("/rpc/payment_reconcile_finish")){
      const args=JSON.parse(String(init?.body)); const i=ids.indexOf(args.p_payment_id);
      assert(i>=0); eq(args.p_lease,leases[i]); results.set(args.p_payment_id,args.p_outcome);
      return json({ok:true});
    }
    throw Error("unexpected create or privileged call");
  };
  const r=await handler("payment-reconcile",()=>cfg,f,()=>reconcileFixtureSecret)(await reconcileRequest(nonce));
  eq(r.status,200); eq(await r.json(),{ok:true,claimed:3,verified:1,not_found:1,unavailable:1,mismatch:0,unfinished:0});
  eq(ids.map(id=>results.get(id)),["not_found","unavailable","verified"]);
});
Deno.test("scheduler rejects replay and counts failed lease completion without retrying provider creation", async () => {
  const nonce=crypto.randomUUID(); let claimed=0, finish=0;
  const f: typeof fetch=async(input)=>{
    const endpoint=String(input);
    if(endpoint.endsWith("/rpc/payment_reconcile_claim")){
      if(claimed++) return json({ok:false,code:"RECONCILE_REPLAY"});
      return json({ok:true,claims:[{payment_id:paymentId,order_id:orderId,lease:crypto.randomUUID()}]});
    }
    if(endpoint.endsWith("/status"))return json({status_code:"404"});
    if(endpoint.endsWith("/rpc/payment_reconcile_finish")){finish++;return json({ok:false,code:"RECONCILE_LEASE_LOST"});}
    throw Error("unexpected network route");
  };
  const run=handler("payment-reconcile",()=>cfg,f,()=>reconcileFixtureSecret);
  const first=await run(await reconcileRequest(nonce));
  eq(first.status,200);eq((await first.json()).unfinished,1);
  const replay=await run(await reconcileRequest(nonce));eq(replay.status,409);eq((await replay.json()).code,"RECONCILE_REPLAY");
  eq(finish,1);
});
