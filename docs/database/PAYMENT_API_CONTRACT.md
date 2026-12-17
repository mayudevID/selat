# Payment API contract — Phase 7A

Environment: Midtrans Snap Sandbox only. All customer requests use POST and application/json with a valid Supabase access JWT in Authorization: Bearer <JWT>. No user ID, status, price, gateway order ID or key may be supplied by the customer. Edge Functions validate the user through Supabase Auth before invoking trusted service-role RPCs. All response objects have ok=true or ok=false with a stable code; HTTP non-2xx indicates an error. Responses are non-cacheable.

## POST /functions/v1/payment-create

Request:

~~~json
{"booking_id":"f3b61c86-248c-4c9c-9edc-fad48a31c8d8"}
~~~

Creates or resumes the one open sandbox attempt for an owned pending_payment booking. PostgreSQL locks the booking and reserves an attempt/order ID before the external Snap call. A repeat returns the same open attempt and never sends another create request. A verified failed/expired/cancelled attempt can be replaced while the booking remains eligible, provided there is no success or review flag.

Response (illustrative):

~~~json
{"ok":true,"payment":{"payment_id":"eaf28ba9-4c3b-4ad0-bda4-5568c4c633f5","booking_id":"f3b61c86-248c-4c9c-9edc-fad48a31c8d8","amount":"900000","currency":"IDR","status":"pending","booking_status":"pending_payment","checkout_state":"ready","expires_at":"2026-12-17T04:13:00Z","booking_expires_at":"2026-12-17T04:15:00Z","paid_at":null,"verified_at":null,"review_required":false,"review_reason":null,"checkout_url":"https://app.sandbox.midtrans.com/snap/v3/redirection/example-token"}}
~~~

Amount is a decimal string of whole IDR to preserve bigint precision across JSON/JavaScript. Snap accepts only positive safe integers (max 9007199254740991); no client-calculated pricing. Checkout URL is returned only for a ready, pending, non-review attempt while both deadlines are live. Creating/unknown states return no URL. The URL is a private checkout capability; do not log or share it. No Snap token is returned separately.

Checkout creation uses the database time and explicit WIB start_time, whole-minute duration 5–15 minutes, leaving at least 30 seconds before the booking hold deadline. If fewer than five whole minutes remain after that margin, no new payment attempt is allocated. Provider-side expiry is not a substitute for the database hold. Snap may enforce method-specific rules; sandbox validation in Phase 7C is required.

## POST /functions/v1/payment-status

Request with booking_id only: list up to 50 most recent owned Midtrans attempts without querying the provider. Request with booking_id and payment_id: independently fetch GET Status from Midtrans and apply a trusted observation, then return the safe payment object plus provider_found boolean.

~~~json
{"booking_id":"f3b61c86-248c-4c9c-9edc-fad48a31c8d8","payment_id":"eaf28ba9-4c3b-4ad0-bda4-5568c4c633f5"}
~~~

No checkout capability is returned by status. For unselected Snap sessions, GET Status may return 404; provider_found=false preserves the stored status. It is NOT proof of failure or proof that an order was never created. Do not automatically allocate a new attempt. Unknown create outcomes require operational review if no later verified provider status becomes available. Poll only while foreground and use bounded backoff (Android policy in 7B).

## POST /functions/v1/midtrans-webhook

No customer JWT required. Validate signature SHA-512 over order_id + status_code + gross_amount + sandbox server key using the exact original strings. Then independently query Midtrans GET Status using server-side Basic authentication; the notification's claimed status is not trusted. Check exact order, merchant, currency, transaction ID, integer amount, transaction status and fraud status. Return HTTP 200 after a successful durable application; rejected signature returns 401, unavailable provider/status returns 503, verified mismatch returns 409. Duplicate/reordered notifications are safe: success is absorbing, pending cannot downgrade a terminal result. Raw provider payload/card data are never stored or returned.

## Lifecycle policy

- pending/authorize, or capture with fraud challenge: pending.
- settlement with accept or absent fraud status, or capture with accept: succeeded, provided GET Status success code is 200.
- deny/failure, capture with fraud deny: failed; expire: expired; cancel: cancelled.
- refund/chargeback/partial reversals or unsupported status: review flag, no automatic reversal of rental lifecycle.
- Confirm a booking only when its row is locked, status is pending_payment, deadline still live at trusted observation processing time, no conflicting success/review exists and this attempt is transitioning from pending to succeeded. The same transaction records payment success and booking confirmation.
- A successful late or previously terminal attempt is still recorded as succeeded with review_required=true, but never resurrects an expired/cancelled booking. A later duplicate payment on a different attempt also requires review. paid_at is trusted database processing time, not a claimed provider settlement timestamp. No automatic refunds.
- Network failure after reserving the provider order keeps creating/unknown state; there is no automatic second create even if GET Status returns 404. This deliberately favors avoiding duplicate charges over seamless recovery. Operator reconciliation and provider cancellation/refund workflows are deferred to later phases.

## Errors

AUTHENTICATION_REQUIRED (401), INVALID_REQUEST/INVALID_ID (400), BOOKING_NOT_FOUND/PAYMENT_NOT_FOUND (404), BOOKING_EXPIRED/INVALID_BOOKING_STATUS/INSUFFICIENT_HOLD_TIME/INVALID_PAYMENT_AMOUNT/PAYMENT_REVIEW_REQUIRED/PROVIDER_MISMATCH/CHECKOUT_CONFLICT (409), SANDBOX_NOT_CONFIGURED/CHECKOUT_UNCERTAIN/UPSTREAM_UNAVAILABLE/DATABASE_UNAVAILABLE/PROVIDER_UNAVAILABLE/PROVIDER_STATUS_NOT_FOUND (503), INVALID_PROVIDER_AMOUNT/INVALID_RESPONSE/PROVIDER_RESPONSE_MISMATCH (502). Other stable validation errors may be returned; do not show raw infrastructure errors.

Service RPCs payment_prepare, payment_record_checkout, payment_get_owned, payment_apply_verified are never callable by anon/authenticated. The Edge layer uses verified user identity or verified provider observation. Existing customer RLS and payment column grants remain; new checkout/provider fields are private.

Official references:
- https://docs.midtrans.com/docs/snap-snap-integration-guide
- https://docs.midtrans.com/reference/expire-a-snap-session
- https://docs.midtrans.com/docs/https-notification-webhooks
- https://docs.midtrans.com/docs/get-status-api-requests
- https://docs.midtrans.com/docs/transaction-status-cycle
- https://supabase.com/docs/guides/functions/auth-headers

## Android consumer (Phase 7B)

Separate sandbox repository uses only customer Edge Functions; existing PostgREST booking details remain authoritative for the booking state. Amount is parsed from the decimal string into Long and compared with booking snapshot. Status responses must not include checkout capability. A ready checkout URL must exactly match HTTPS sandbox Snap redirection path and allowed token grammar. The URL is transient in memory (single-use, 15-second local lease) and only opens on explicit user action. Browser return triggers refresh, not confirmation. RESUMED-only polling uses 15/30/60-second bounded backoff and verifies an existing pending attempt, then reloads booking and payment history. Manual verification can select historical attempts. No automatic payment-create retry; unknown or reviewing attempt blocks new checkout. Actual Midtrans/Edge Runtime validation remains Phase 7C.

## Phase 7C reconciliation

Internal POST /functions/v1/payment-reconcile accepts only empty JSON object with X-Selat-Time (Unix seconds), X-Selat-Nonce (UUID), and X-Selat-Signature (lowercase HMAC-SHA256 hex over selat-reconcile-v1:time:nonce, using the independent 32-byte hex secret decoded to bytes). Freshness ±90 seconds; nonce one-use. No customer authorization or arbitrary order IDs accepted. Returns bounded summary counts claimed, verified, not_found, unavailable, mismatch, unfinished. The worker verifies persisted orders, does not create or refund. Service-only SQL claim/finish leases and note-webhook RPC; dispatch administrator-only. 404 is not terminal; old unresolved payments flagged after 24h. Terminal attempts rechecked daily for seven days; webhook/manual verification continues afterward. No Android response schema changes. New Snap checkout restricted to BCA/BNI/BRI/Permata VA. See PAYMENT_RECONCILIATION_OPERATIONS.md.
