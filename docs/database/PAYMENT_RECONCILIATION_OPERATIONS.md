# Phase 7C — Local sandbox reconciliation operations

Sandbox only. No real transfer, real card credentials, production server key, or remote deployment. Apply the forward migration only after CI succeeds. Run against the existing Selat local stack; do not reset the database.

## 1. Prepare the local stack

From the repository root:

~~~bash
git pull origin main
supabase status
supabase migration list
supabase migration up
~~~

Use the local target, never --remote or a linked production database. Check the CLI help if the installed version uses different local-target syntax. Phase 7C installs pg_net, Vault and pgcrypto alongside existing pg_cron and registers the payment reconciliation job **inactive**. Existing booking-expiration job remains active.

If the local environment file does not exist yet, copy the example (do not overwrite your existing file):

~~~bash
test -f supabase/functions/.env || cp supabase/functions/.env.example supabase/functions/.env
chmod 600 supabase/functions/.env
~~~

Fill MIDTRANS_SERVER_KEY and MIDTRANS_MERCHANT_ID from the **Sandbox** dashboard using a local editor. Do not paste them into chat, screenshots, shell history, or Git. Use the actual Merchant ID, not the Client Key. The Android application never needs either provider secret.

## 2. Activate the local worker

~~~bash
python3 scripts/configure_local_payment_reconciliation.py prepare
supabase functions serve --env-file supabase/functions/.env
~~~

Keep the functions process running. In another terminal:

~~~bash
python3 scripts/configure_local_payment_reconciliation.py enable
~~~

The helper checks that Docker uses a local Unix socket and the existing Selat database and gateway containers are running. It creates a random 32-byte hex secret if absent, updates only the two named Vault entries, and initially pauses the job. The prepare step preserves existing merchant configuration. The enable step checks the matching Vault and Edge secret, sends one signed request to the local runtime (may reconcile up to six existing sandbox attempts), and activates the job only after a clean result. It prints no secret. The job stays paused on a failed check.

The local gateway URL from inside Docker is http://supabase_kong_selat-local:8000/functions/v1/payment-reconcile. If the gateway container or network differs, inspect the actual local container/network and adapt the configuration deliberately; do not expose Studio or the database. The helper does not configure a remote environment. Stop the job when the local functions server is not running:

~~~bash
python3 scripts/configure_local_payment_reconciliation.py disable
~~~

For a future hosted sandbox project, provision a separate random hex secret in Edge Function env and Vault. Use the exact HTTPS project URL ending in /functions/v1/payment-reconcile, and activate the named job only after independently verifying the target. Restoring a database can restore enabled jobs and Vault contents; pause the job and rotate credentials before activating a restored or branched environment.

## 3. Public webhook, separately from the worker

Midtrans cannot send notifications to 127.0.0.1 or 10.0.2.2. For actual webhook testing, run an optional local reverse proxy that forwards only POST /midtrans-webhook to the local webhook function:

~~~bash
caddy run --config scripts/local-midtrans-webhook.Caddyfile --adapter caddyfile
~~~

Use a trusted HTTPS tunnel configured to forward only to 127.0.0.1:8787. Obtain the actual public HTTPS URL from the tunnel provider. Do not tunnel port 54321, Studio, Auth, PostgreSQL, payment-create/status or payment-reconcile. The Caddyfile is a development helper, not a production deployment. Do not enable request-body logging or publish captured webhook data.

In the Midtrans **Sandbox** dashboard, Settings > Configuration, enter the actual public HTTPS URL followed by /midtrans-webhook as Payment Notification URL. Save and verify. Keep the tunnel and local functions running during the test. Only valid Midtrans-signed notifications followed by a successful independent GET Status can be acknowledged. Other routes return 404 at the proxy.

## 4. Observe actual reconciliation

Run in the local Studio SQL editor as an administrator. Do not select secret values, checkout URLs, provider payloads or tokens.

~~~sql
select jobname, schedule, active
from cron.job
where jobname in ('selat-expire-pending-bookings','selat-reconcile-payments');

select d.request_id, d.dispatched_at, r.status_code, r.timed_out, r.error_msg is not null as network_error
from public.payment_reconcile_dispatches d
left join net._http_response r on r.id=d.request_id
order by d.dispatched_at desc limit 20;

select b.booking_number,b.status as booking_status,p.status as payment_status,
 p.checkout_state,p.provider_status,p.verified_at,p.reconcile_checked_at,p.reconcile_outcome,
 p.reconcile_after,p.reconcile_failures,p.webhook_verified_at,p.webhook_verified_count,
 p.reconciliation_reason
from public.payments p join public.bookings b on b.id=p.booking_id
where p.provider='midtrans_sandbox'
order by p.created_at desc limit 20;
~~~

Cron success alone proves SQL execution, not HTTP delivery. The correlated pg_net response (available only within its retention window) and payment reconciliation metadata prove more. No request may be queued when no attempt is due. Monitor pending leases and review flags:

~~~sql
select id,booking_id,status,checkout_state,expires_at,reconcile_after,reconcile_failures,
 reconcile_outcome,reconciliation_reason
from public.payments
where provider='midtrans_sandbox'
and (reconciliation_reason is not null or
 (status='pending' and checkout_state in ('creating','unknown')))
order by created_at desc;
~~~

## 5. Lifecycle policy

- Every minute, cron dispatches only if work is due; max six payments per invocation, each leased for two minutes, concurrent worker claims use SKIP LOCKED. Expired leases are recoverable. A signed timestamp/nonce/HMAC is valid for at most 90 seconds; a nonce is consumed once. No persistent secret, merchant key, or service key enters pg_net headers.
- Verify the stored provider order using the existing trusted GET Status path. No provider create, refund, cancellation, amount mutation or resurrection is performed by the reconciliation worker. Normal verification applies atomic booking confirmation if still eligible.
- Pending and live: one minute normally, bounded backoff to five minutes. Past payment deadline: five minutes normally, backoff to one hour. Unresolved for 24 hours past deadline: keep pending, flag for review, check daily. 404 is not proof of failure. Terminal payments receive daily checks for seven days after creation or recorded success, whichever is later; later webhook/manual verification remains available. Valid terminal provider status can close a pending attempt; unknown attempts are never blindly replaced. Review-required states are sticky and never automatically cleared.
- A verified settlement after expiry/cancellation is recorded and marked for review, never resurrects the booking. A reversal (including deny/cancel after recorded success) flags review without silently releasing a confirmed vehicle. Refund/void execution and operator resolution UI are deliberately out of scope.
- A verified webhook delivery increments a diagnostic counter; duplicate notifications are not duplicate payments. Cron request IDs and scoped cron logs have 14-day retention. No payment/booking rows are deleted by scheduler maintenance.
- New checkout requests are restricted to BCA/BNI/BRI/Permata Virtual Account channels. These are the initial sandbox scope for order-ID-based GET Status. Availability depends on the merchant's sandbox configuration. Earlier Snap tokens are not changed. Other channels require separate contract validation.

## 6. Actual acceptance checklist

Use separate disposable test bookings in the active local development database, never real money. Do not edit database statuses to simulate provider success.

1. Install current Android debug build in Supabase mode and sign in as a test customer. Create a booking with sufficient hold time. Open checkout, choose a dummy bank VA; verify pending status in the Midtrans Sandbox dashboard. Complete it only in the official simulator: https://simulator.sandbox.midtrans.com/. Verify payment succeeded and booking confirmed.
2. Independent webhook proof: pause payment reconciliation, create another fresh booking, select VA, close the app, and pay in simulator before the hold expires. Confirm verified webhook counter increases and booking becomes confirmed without customer status polling.
3. Independent scheduler proof: for the dedicated sandbox merchant only, temporarily remove/disable the notification URL (record its previous value to restore). Enable the worker. Prepare a fresh booking, select VA, close the app and simulate payment promptly, leaving enough time for the scheduler. Verify a correlated successful pg_net response and reconcile_outcome=verified, payment succeeded, booking confirmed without webhook or Android refresh. Restore notification URL immediately afterward.
4. Abandon an unselected Snap checkout: GET Status 404 must not create a replacement order or fabricate terminal status. Test a selected VA that actually expires: booking expiration remains automatic; verified provider terminal status reconciles payment. Method-specific expiry may differ from Snap page expiry.
5. Cancel a pending booking after a VA has been issued. If the provider still permits sandbox settlement, pay only in simulator and verify review flag, no resurrection, and no impact on a subsequent reservation. If sandbox rejects payment, record the rejected attempt; automated fixture covers the late-settlement race.
6. Test account switching, browser return, failed connectivity, and explicit status refresh. Verify payment/booking states independently and that repeated checkout creation does not produce another open provider order.
7. Verify invalid webhook signature rejection; confirm no changes to any real/fixture payment. Do not send fabricated signed success to the real provider.
8. Restore notification configuration, pause local worker if stopping Edge runtime, close the public tunnel. Record sanitized evidence (booking number, statuses, timestamps, HTTP result; mask identifiers if sharing). No server key, tokens, VA number, customer information or raw response.

Actual sandbox validation and real cron-to-Edge dispatch are not proven by the CI mocked-provider contract. Do not mark Phase 7C fully accepted until CI and the actual checks above are completed. Full device/UAT remains deferred.

Official docs: https://supabase.com/docs/guides/functions/schedule-functions ; https://supabase.com/docs/guides/database/vault ; https://docs.midtrans.com/docs/https-notification-webhooks ; https://docs.midtrans.com/docs/testing-payment-on-sandbox ; https://docs.midtrans.com/reference/get-transaction-status ; https://docs.midtrans.com/reference/expire-a-snap-session.

## Vault trust boundary (Phase 7C remediation)

Supabase-managed Vault objects may retain SQL grants to service_role because postgres is not the grantor. Treat service_role as a trusted backend/admin identity, not a customer role. Keep its credentials server-only. Do not expose the vault schema through PostgREST, grant API identities to login roles, or expose a function returning decrypted secrets or accepting arbitrary SQL. The configured API schemas remain public and graphql_public only. The application-owned dispatcher is still postgres-only and returns only a request ID. The worker RPCs never return Vault credentials. SQL regression tests require anon/authenticated denial, and the actual PostgREST contract probes both Vault relations with anon, authenticated and service-role credentials; all six requests must be denied as unexposed schema. This does not claim that service_role is denied direct SQL access to Vault.

Reference: https://supabase.com/kb/troubleshooting/revoking-privileges-on-storage-pg-cron-vault-and-extension-objects-has-no-effect-916576
