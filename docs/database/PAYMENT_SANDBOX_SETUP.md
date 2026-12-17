# Local Midtrans Sandbox setup

This is a sandbox-only integration. Do not configure production keys or real payment methods. No credentials are committed. Phase 7A can be validated with mocked provider responses before a merchant account is configured; real Snap checkout and notification testing is Phase 7C.

## 1. Local configuration

After green CI, pull main and apply only pending forward migrations to the existing Local Supabase stack:

~~~bash
git pull origin main
supabase migration list --local
supabase migration up --local
cp supabase/functions/.env.example supabase/functions/.env
~~~

Open the gitignored .env in a local editor and fill MIDTRANS_SERVER_KEY (sandbox Server Key) and MIDTRANS_MERCHANT_ID (sandbox Merchant ID) from Midtrans Sandbox dashboard. Do not put Client Key or Server Key in Android, Gradle, GitHub commits or chat. The checkout URL is returned by the server. Built-in Supabase URL/anon/service-role environment variables are provided by Supabase Edge Runtime. The server key must begin with SB-Mid-server-; gateway hosts are hardcoded to sandbox.

Serve locally, without deploying any remote functions:

~~~bash
supabase functions serve --env-file supabase/functions/.env
~~~

Functions: payment-create, payment-status, midtrans-webhook. verify_jwt=false in local config allows explicit handler Auth verification and provider signature-based webhook authentication; it is not permission for anonymous customer operations.

## 2. Later actual sandbox test

Use an authenticated customer's JWT and existing booking ID for payment-create. A valid live booking needs sufficient hold time (at least five whole minutes plus safety margin). Use the returned sandbox checkout URL; never log it. Configure Midtrans Sandbox Payment Notification URL to a public HTTPS endpoint that routes only the webhook function, not Studio/DB/admin endpoints. Do not expose your entire local Supabase stack. Use an explicitly configured secure tunnel or a deployed sandbox project; neither is created by this phase.

Complete payment using Midtrans's official sandbox simulator. Verify via payment-status; do not use client callback/redirect as payment confirmation. Test success, pending, deny, expiry, wrong amount, duplicate webhook, cancelled/expired booking and account isolation. Actual sandbox status delivery, supported payment method expiry settings, dashboard notification URL and merchant credentials remain unverified until Phase 7C.

## 3. Operations / review

Admin SQL Editor only:

~~~sql
select id, booking_id, status, checkout_state, provider_status, expires_at,
       verified_at, reconciliation_reason
from public.payments
where provider = 'midtrans_sandbox'
  and (reconciliation_reason is not null
       or (status = 'pending' and checkout_state in ('creating','unknown')))
order by created_at desc;
~~~

Do not delete attempts or force a status to succeeded. GET Status 404 can be normal before a payment method is selected. Do not release an uncertain payment attempt or reissue a new provider order solely because GET Status returned 404. If a late/reversal/duplicate payment is flagged, investigate in Midtrans dashboard; actual refund/cancel automation is not implemented. Phase 7C will add reconciliation scheduling and operational recovery design. Booking expiration remains automatic under Phase 6C; a pending payment attempt can outlive its booking and must still be checked for late settlement.

## 4. CI isolation

Database CI runs Deno check, pure provider boundary tests without network permissions, pgTAP, existing regression suites and a local handler integration test with actual Auth JWTs and PostgREST. Midtrans calls are mocked by injected test fetch only. The test network is restricted to disposable localhost; no merchant credentials needed. No provider mock mode is configurable in production handlers. Actual deployed Edge Runtime / sandbox network acceptance is not inferred from these tests.

## Phase 7C update

Use [Payment Reconciliation Operations](PAYMENT_RECONCILIATION_OPERATIONS.md) for the current local setup, named Cron activation with Vault/HMAC, path-restricted webhook, VA sandbox checkout, and independent webhook/scheduler acceptance. The scheduler is installed paused; no live provider or tunnel is configured automatically.
