// Actual local Auth + PostgREST + SQL, with ONLY the Midtrans boundary mocked.
// No sandbox credentials or real provider network access are used in CI.
import { handler } from "./payment.ts";
import { reconcileFixtureSecret, reconcileRequest } from "./reconcile_test_support.ts";
const required = (name: string) => { const value = Deno.env.get(name); if (!value) throw Error("Missing fixture " + name); return value; };
function assert(value: unknown, label: string): asserts value { if (!value) throw Error(label); }
const optIn = Deno.env.get("SELAT_PAYMENT_CONTRACT_TEST") === "1";
Deno.test({ name: "actual payment handlers with real Auth/PostgREST, mocked Midtrans and concurrent requests", ignore: !optIn, fn: async () => {
  const base = required("SUPABASE_URL").replace(/\/$/, "");
  assert(["localhost","127.0.0.1","[::1]"].includes(new URL(base).hostname),"local only");
  const anon = required("SUPABASE_ANON_KEY"), admin = required("SUPABASE_SERVICE_ROLE_KEY");
  const jwtA = required("SELAT_PAYMENT_TOKEN_A"), jwtB = required("SELAT_PAYMENT_TOKEN_B");
  // Exercise the real API schema boundary, not an assumed extension ACL.
  // Never select secret values or print response bodies. Vault is forbidden
  // as an exposed schema even with the trusted service-role JWT.
  for (const [role, apiKey, bearer] of [
    ["anon", anon, anon], ["authenticated", anon, jwtA], ["service_role", admin, admin],
  ]) {
    for (const relation of ["secrets", "decrypted_secrets"]) {
      const result = await fetch(base + "/rest/v1/" + relation + "?select=id&limit=0", {
        headers: { apikey: apiKey, Authorization: "Bearer " + bearer, "Accept-Profile": "vault" },
      });
      assert(result.status === 406, role + " Vault schema request must be denied by PostgREST");
      const error = await result.json();
      assert(error.code === "PGRST106", role + " Vault schema must not be exposed");
    }
  }
  console.log("PASS Vault Data API schema isolation (anon, authenticated, service_role; 6 probes)");
  const ids: string[] = JSON.parse(required("SELAT_PAYMENT_BOOKINGS"));
  const key = "SB-Mid-server-fixture-not-real", merchant = "TEST-MERCHANT";
  const cfg = { supabaseUrl: base, anonKey: anon, serviceKey: admin, serverKey: key, merchantId: merchant };
  const orders = new Map<string, { amount: number; status: string; token: string; fraud?: string }>();
  let creates = 0, failCreate = false;
  const gateway: typeof fetch = async (input, init) => {
    const endpoint = String(input);
    if (endpoint.startsWith(base + "/")) return fetch(input,init);
    if (endpoint === "https://app.sandbox.midtrans.com/snap/v1/transactions") {
      const payload = JSON.parse(String(init?.body)), order = payload.transaction_details.order_id;
      assert(!orders.has(order),"external create duplicated an order");
      const token = crypto.randomUUID();
      orders.set(order, { amount: payload.transaction_details.gross_amount, status: "unselected", token });
      creates++;
      if (failCreate) throw Error("simulated response loss");
      return Response.json({ token, redirect_url: "https://app.sandbox.midtrans.com/snap/v3/redirection/" + token });
    }
    if (endpoint.startsWith("https://api.sandbox.midtrans.com/v2/") && endpoint.endsWith("/status")) {
      const order = endpoint.split("/").at(-2)!;
      const row = orders.get(order);
      if (!row || row.status === "unselected") return Response.json({ status_code: "404" });
      return Response.json({ order_id: order, merchant_id: merchant, currency: "IDR",
        status_code: row.status === "pending" ? "201" : "200", transaction_status: row.status,
        fraud_status: row.fraud ?? "accept", gross_amount: row.amount + ".00", transaction_id: "txn-" + order,
        payment_type: "bank_transfer" });
    }
    throw Error("unexpected upstream");
  };
  const create = handler("payment-create", () => cfg, gateway);
  const status = handler("payment-status", () => cfg, gateway);
  const webhook = handler("midtrans-webhook", () => cfg, gateway);
  const req = (body: unknown, jwt: string | null = jwtA) => new Request("http://localhost/test", {
    method: "POST", headers: { "Content-Type":"application/json", ...(jwt ? { Authorization: "Bearer " + jwt } : {}) },
    body: JSON.stringify(body),
  });
  const run = async (f: (r: Request)=>Promise<Response>, body: unknown, jwt: string | null = jwtA, expected = 200) => {
    const r = await f(req(body,jwt)); assert(r.status === expected, "unexpected handler HTTP " + r.status); return await r.json();
  };
  const lastOrder = () => Array.from(orders.keys()).at(-1)!;
  const signed = async (id: string) => {
    const gross = orders.get(id)!.amount + ".00";
    const h = await crypto.subtle.digest("SHA-512", new TextEncoder().encode(id + "200" + gross + key));
    return { order_id:id, status_code:"200", gross_amount:gross, transaction_status:"settlement",
      signature_key:Array.from(new Uint8Array(h),b=>b.toString(16).padStart(2,"0")).join("") };
  };
  const adminRequest = async (route: string, method = "GET", body?: unknown) => {
    const r = await fetch(base + route, { method, headers: { apikey: admin, Authorization:"Bearer "+admin,
      "Content-Type":"application/json", Prefer:"return=representation" }, body: body ? JSON.stringify(body) : undefined });
    assert(r.ok, "fixture admin request failed " + r.status); return await r.json();
  };
  const readBooking = async (id: string) => (await adminRequest("/rest/v1/bookings?id=eq."+id+"&select=id,status,created_at,expires_at,pickup_at,return_at"))[0];
  const confirmStatus = async (bid: string, pid: string) => (await run(status,{ booking_id:bid,payment_id:pid })).payment;

  await run(create,{booking_id:ids[0]},jwtB,404);
  const pair = await Promise.all([run(create,{booking_id:ids[0]}),run(create,{booking_id:ids[0]})]);
  assert(creates===1 && pair[0].payment.payment_id===pair[1].payment.payment_id,"one concurrent checkout claim");
  const first = (await run(create,{booking_id:ids[0]})).payment;
  assert(typeof first.checkout_url==="string" && creates===1,"owner resumes same checkout");
  const oid = lastOrder();
  assert((await confirmStatus(ids[0],first.payment_id)).status==="pending","unselected status keeps pending");
  await run(status,{booking_id:ids[0],payment_id:first.payment_id},jwtB,404);
  await run(webhook,{...(await signed(oid)),signature_key:"0".repeat(128)},null,401);
  orders.get(oid)!.status="pending";
  await run(webhook,await signed(oid),null);
  assert((await readBooking(ids[0])).status==="pending_payment","webhook claimed settlement cannot override GET pending");
  orders.get(oid)!.status="settlement";
  await Promise.all([run(webhook,await signed(oid),null),run(webhook,await signed(oid),null)]);
  assert((await readBooking(ids[0])).status==="confirmed","verified duplicate settlement confirms once");
  const success = await confirmStatus(ids[0],first.payment_id);
  assert(success.status==="succeeded" && success.booking_status==="confirmed","payment and booking consistent");
  orders.get(oid)!.status="pending";
  assert((await confirmStatus(ids[0],first.payment_id)).status==="succeeded","stale pending cannot downgrade");

  const late = (await run(create,{booking_id:ids[1]})).payment;
  const lateOrder = lastOrder();
  const previous = await readBooking(ids[1]);
  // Set historical expiry while preserving immutable created_at (milliseconds
  // truncated to seconds, then add 1 ms, with a bounded wait if needed).
  const created = Date.parse(previous.created_at);
  const due = new Date(created + 10).toISOString();
  await new Promise(resolve=>setTimeout(resolve,20));
  await adminRequest("/rest/v1/bookings?id=eq."+ids[1],"PATCH",{expires_at:due});
  // Prove another customer can actually allocate the same unit first.
  const reallocated = await fetch(base+"/rest/v1/rpc/create_booking",{
    method:"POST",headers:{apikey:anon,Authorization:"Bearer "+jwtB,"Content-Type":"application/json"},
    body:JSON.stringify({p_car_id:required("SELAT_PAYMENT_CAR"),p_rental_location_id:required("SELAT_PAYMENT_LOCATION"),
      p_pickup_at:previous.pickup_at,p_return_at:previous.return_at,
      p_idempotency_key:"payment-late-reallocation",p_expected_total_amount:450000})
  });
  assert(reallocated.ok,"reallocation response");
  const replacement = await reallocated.json();
  assert(replacement.ok===true,"released unit allocated to second customer");
  orders.get(lateOrder)!.status="settlement";
  await run(webhook,await signed(lateOrder),null);
  const lateStatus = await confirmStatus(ids[1],late.payment_id);
  assert(lateStatus.status==="succeeded" && lateStatus.booking_status==="expired" && lateStatus.review_required,"late settlement requires review without resurrection");
  assert((await readBooking(replacement.booking.booking_id)).status==="pending_payment","late payment cannot disturb replacement reservation");

  const mismatch = (await run(create,{booking_id:ids[2]})).payment;
  const wrong = lastOrder(); orders.get(wrong)!.amount=1; orders.get(wrong)!.status="settlement";
  await run(webhook,await signed(wrong),null,409);
  const listed = (await run(status,{booking_id:ids[2]})).payments[0];
  assert(listed.payment_id===mismatch.payment_id && listed.review_required && listed.status==="pending","amount mismatch flags review");
  assert((await readBooking(ids[2])).status==="pending_payment","amount mismatch cannot confirm");

  failCreate=true;
  await run(create,{booking_id:ids[3]},jwtA,503);
  failCreate=false;
  const count=creates;
  const uncertain=(await run(create,{booking_id:ids[3]})).payment;
  assert(uncertain.checkout_state==="unknown" && !uncertain.checkout_url && creates===count,"unknown checkout never recreated");

  const raced=(await run(create,{booking_id:ids[4]})).payment;
  const raceOrder=lastOrder(); orders.get(raceOrder)!.status="settlement";
  const notice=await signed(raceOrder);
  const [cancelResult] = await Promise.all([
    fetch(base+"/rest/v1/rpc/cancel_booking",{method:"POST",headers:{apikey:anon,Authorization:"Bearer "+jwtA,"Content-Type":"application/json"},body:JSON.stringify({p_booking_id:ids[4]})}),
    run(webhook,notice,null)
  ]);
  assert(cancelResult.ok,"cancel race response");
  const cancelled = await cancelResult.json();
  assert(cancelled.ok === true || cancelled.code === "INVALID_BOOKING_STATUS" ||
    cancelled.code === "BOOKING_CONTENTION", "cancel race returns expected typed outcome");
  const final=await confirmStatus(ids[4],raced.payment_id);
  assert(final.status==="succeeded" && (final.booking_status==="confirmed" || (final.booking_status==="cancelled" && final.review_required)),"cancel vs payment leaves consistent terminal decision");

  const scheduler=handler("payment-reconcile",()=>cfg,gateway,()=>reconcileFixtureSecret);
  // Only the durable unknown attempt is due; isolate from other fixtures.
  await adminRequest("/rest/v1/payments?booking_id=in.("+ids.join(",")+")","PATCH",
    {reconcile_after:new Date(Date.now()+3600000).toISOString()});
  await adminRequest("/rest/v1/payments?id=eq."+uncertain.payment_id,"PATCH",
    {reconcile_after:new Date(Date.now()-1000).toISOString()});
  const uncertainDb=(await adminRequest("/rest/v1/payments?id=eq."+uncertain.payment_id+"&select=provider_order_id"))[0];
  assert(orders.has(uncertainDb.provider_order_id),"unknown attempt retains provider order");
  const beforeRecovery=creates;
  const nonce=crypto.randomUUID();
  const firstRun=await scheduler(await reconcileRequest(nonce));
  assert(firstRun.ok,"signed reconciliation request");
  const firstCounts=await firstRun.json();
  assert(firstCounts.claimed===1&&firstCounts.not_found===1,"404 reconciliation remains uncertain");
  const replay=await scheduler(await reconcileRequest(nonce));
  assert(replay.status===409,"nonce cannot be replayed");
  const after404=(await run(status,{booking_id:ids[3]})).payments[0];
  assert(after404.status==="pending"&&after404.checkout_state==="unknown","404 keeps persisted pending attempt");
  orders.get(uncertainDb.provider_order_id)!.status="settlement";
  await adminRequest("/rest/v1/payments?id=eq."+uncertain.payment_id,"PATCH",
    {reconcile_after:new Date(Date.now()-1000).toISOString()});
  const recovered=await scheduler(await reconcileRequest());
  assert(recovered.ok&&(await recovered.json()).verified===1,"worker recovers actual durable payment through GET");
  assert((await readBooking(ids[3])).status==="confirmed","scheduler alone confirms eligible booking");
  assert(creates===beforeRecovery,"scheduler never creates an order");
  const evidence=(await adminRequest("/rest/v1/payments?id=eq."+first.payment_id+"&select=webhook_verified_at,webhook_verified_count"))[0];
  assert(evidence.webhook_verified_at&&evidence.webhook_verified_count>=2,"verified webhook delivery observable");
  console.log("PASS actual local Auth/PostgREST payment handler integration with mocked Midtrans and leased reconciliation");
}});
