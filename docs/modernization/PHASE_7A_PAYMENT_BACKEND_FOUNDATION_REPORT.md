# Phase 7A — Payment Backend Foundation

## Baseline

Commit 1241a043d688b99d257e0caf901a4e71fc52e739 (Phase 6C): Database CI 49964648352 and Android CI 49964648315 both success. Actual logs: 174 pgTAP, 456 database/backend tests/assertions across suites, 132 Android regular unit tests and 1 actual Kotlin HTTP integration. UAT deferred.

## Implementation

- Forward migration 20261217000300_create_sandbox_payment_foundation.sql extends existing payments table, preserves legacy rows and RLS. Private provider order, checkout capability, checkout state, verified timestamp, reconciliation reason. One open sandbox payment per booking enforced by unique partial index.
- Service-only RPCs reserve/reuse attempt, save checkout, read owned attempts, apply verified observations. Booking-before-payment lock ordering and provider transaction advisory lock; existing booking constraints and lifecycle guard are unchanged. Atomic payment success plus confirmation only for a live pending booking; late, duplicate, reversal and inconsistent provider observations are flagged for review.
- Deno Edge Functions payment-create, payment-status, midtrans-webhook use native fetch/Web Crypto, explicit Auth user verification and a verified notification followed by independent GET Status. No Android source change. No custom server, dependencies, real money, production endpoints, or secret committed.
- Immutable booking amount used for provider request; monetary JSON strings and exact integer checks. Explicit WIB expiry bounded by booking deadline, minimum five minutes and 30-second margin. Checkout URL restricted to official sandbox redirection host/path; no raw tokens, provider response, bank/card details or server keys in customer status.
- One external create claim per attempt; ambiguous create failure is retained, not retried automatically. GET Status 404 before selection does not close the attempt. Verified failed/expired/cancelled attempt can be replaced only while booking is eligible and no success/review flag exists.
- Payment success is absorbing; duplicate notification cannot reconfirm. Late payment is recorded as succeeded and reconciliation required; expired/cancelled booking never resurrected. Refund/reversal flag does not automatically release confirmed rental. paid_at records DB verification processing time.
- Customer Edge endpoints explicitly validate actual JWT against Auth; no user identity is trusted from JSON. Webhook is public transport but rejects invalid signature and obtains verified provider status. All trusted SQL RPC grants service_role only; no direct authenticated payment mutations.
- Phase 7A does not implement Android payment UI, real sandbox checkout test, public webhook deployment, refund/cancellation against gateway, scheduled provider reconciliation, or operational recovery of unknown Snap tokens. No production payment support.

## Tests

- New 51 pgTAP assertions, target total 225 (174 + 51), covering grants, price/deadline, attempt uniqueness, private token, idempotency, verified success, fraud challenge, wrong amount/currency/transaction, late/cancelled payment, terminal retry/reversal and client direct mutation.
- 10 Deno provider boundary tests: signature, expiry, auth, input, create/reuse, lost response, independent GET status, unselected 404, wrong merchant/amount/order and checkout filtering.
- One opt-in Deno integration suite with actual local Auth and PostgREST, mocked Midtrans only. Concurrent create and webhook delivery, owner checks, real SQL confirmation, stale pending, late success, mismatch, ambiguous create, cancellation race. Fixture cleanup scoped to created IDs. No outbound Midtrans request in CI.
- Database CI adds Deno type-check/tests and disposable integration. Android CI remains unchanged and will build both modes plus baseline Kotlin HTTP contract.

Static source/contract checks and test inventory verified before commit. Local Deno, PostgreSQL, Docker, Supabase CLI and Android SDK runtime unavailable; no claim of actual SQL/Deno/CI success before logs. All test numbers above are planned counts. Actual sandbox and deployed Edge Runtime tests remain deferred. Review queue is a data flag, not an automated refund or a resolution UI.

## Decisions / residual risks

Engineering defaults: one open attempt per booking, no blind retry of unknown Snap creation, 5-minute minimum + 30-second margin, sandbox only, latest 50 attempts for owner status, bounded 12-second upstream request timeout. If a create response is lost before token persistence, checkout remains locked until independently verified terminal provider result or later operational recovery. This is intentional fail-closed behavior. Provider may have method-specific expiry rules; actual sandbox verification needed. A settlement observed after booking deadline requires review even if provider paid earlier, to avoid double booking. Race serialization protects booking confirmation; stale provider responses can leave negative terminal status until later success is flagged for review. No automated reversal. Production activation requires separate work.

**Status: IMPLEMENTATION COMPLETE — PENDING CI VERIFICATION.** Phase 7B can proceed only after migration, security and mocked-provider integration regression pass. Actual Midtrans sandbox validation is a Phase 7C gate.

## Targeted fixture remediation

Database CI [49970183679](https://github.com/mayudevID/selat/actions/runs/49970183679) passed Deno checking, all 10 provider boundary tests, migration and public schema lint. pgTAP stopped at payment_foundation_test.sql:40 with invalid configuration parameter name selat.pay.1: 181/225 assertions executed without assertion failures; 44 remaining assertions and subsequent integration steps were not executed. Rename all numeric custom GUC segments to attempt_1 through attempt_10 (only existing fixture IDs), consistently in set_config and current_setting. No production SQL, grants, constraints, provider handler or test assertions changed. Static identifier, writer/reader and 51-assertion plan validation passed. Actual execution remains subject to new CI results.

## Technical acceptance — Phase 7B baseline

Commit c1f1aee: [Supabase Database CI 49971585341](https://github.com/mayudevID/selat/actions/runs/49971585341) and [Android CI 49971585393](https://github.com/mayudevID/selat/actions/runs/49971585393) passed. Actual logs: 225 pgTAP assertions, 10 Deno tests, actual local Auth/PostgREST payment handler contract with only Midtrans mocked, existing backend suites (518 combined tests/assertions), 132 regular Android unit tests and 1 real Kotlin booking HTTP integration. **TECHNICALLY ACCEPTED — READY FOR PHASE 7B.** Actual Midtrans Sandbox transaction and device testing deferred.
