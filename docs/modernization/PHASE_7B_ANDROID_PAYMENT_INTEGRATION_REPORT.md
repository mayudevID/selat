# Phase 7B — Android Payment Integration

## Baseline

Commit c1f1aeeea1db2ace2feea74c5b5c2df983275d57; Phase 7A technically accepted (Database CI 49971585341, Android CI 49971585393). Actual logs: 225 pgTAP, 10 Deno, 1 payment handler contract with real Auth/PostgREST and mocked Midtrans, 518 combined backend tests/assertions, 132 regular Android tests and 1 actual booking HTTP test. No backend migration or Edge Function change in Phase 7B.

## Implementation

- Separate sandbox domain models (payment status, checkout state, safe payment attempt, prepared/verified result, typed errors), ISandboxPaymentRepository and SandboxPaymentUseCase. Existing Firebase payment architecture remains intact.
- Production SupabaseSandboxPaymentRepository decodes payment-create / payment-status envelopes, validates UUID, exact positive safe-integer amount as Long, IDR, statuses, review flag, timestamps, duplicate IDs, and expected booking/payment identity. Rejects checkout capabilities in status responses.
- Existing SupabaseBookingRpcTransport implements a separate typed PaymentEdgeTransport interface. Only CREATE/STATUS routes on the configured Supabase host are available; existing RPC path unchanged. Pinned customer JWT, publishable key, redirect disabled, no automatic HTTP retry, cancellation, account ownership rechecked after response. No Midtrans Server Key, service-role key, gateway SDK, new library, or client payment status mutation.
- BookingActivity receipt/detail/history route exposes Bayar sekarang (sandbox) when pending and Lihat pembayaran for terminal bookings. On return, re-read actual booking detail including receipt mode. Legacy PaymentActivity remains blocked for Supabase; original Firebase routing untouched.
- New non-exported SandboxPaymentActivity uses existing Selat colors/fonts, XML/ViewBinding, explicit sandbox notice, immutable server total, reservation status, safe payment history, manual per-attempt verification and review messages. Customer explicitly confirms preparation, then explicitly opens official checkout.
- External HTTPS browser via ACTION_VIEW / CATEGORY_BROWSABLE. Exact sandbox host/path/token allowlist; no WebView, callback intent filter, JavaScript bridge, custom headers, fake balance, provider result parsing or automatic success. No tokens shown or persisted by app; no SDK auth forwarded to Midtrans. Browser itself may retain history/cookies; a checkout already opened externally cannot be revoked by the app on logout.
- SandboxPaymentViewModel uses owner-verified booking detail and durable payment list on entry/re-entry; compare every amount to booking snapshot. Create is user-initiated only, duplicate taps blocked; server's one-open-attempt contract handles retry. A transient checkout capability is available for at most 15 seconds from response and single use; clear on refresh/stop/account change/expiry, reject in-flight capability after foreground epoch changes. Never launch browser automatically after recreation or resume.
- RESUMED-only polling with 15-second normal interval and exponential backoff to 60 seconds on unavailable/error/404; refresh pending attempt via provider verification, then re-read persisted booking and payment list. On resume immediate refresh. Stop cancels read only, does not retry or roll back an in-flight create; account changes cancel all and clear private UI. Status failure preserves prior data only when access remains valid; prepare disabled until successful reload.
- Unselected provider 404 is still pending; unknown/creating attempts cannot allocate another checkout; no automatic create after timeout. User can explicitly re-prepare ready attempt or create after verified failed/expired/cancelled attempt if booking live and no review/success. Server authorizes deadline and amount; client short lease does not guarantee provider deadline remains live.
- Payment succeeded and booking confirmed are separate state fields. Confirmation displayed only from owner-scoped booking RPC. Late/reversed/inconsistent successful payments show review notice and prohibit new checkout. Manual historical verification is available even if booking expired/cancelled. Provider scheduled reconciliation/refund and actual sandbox tests remain Phase 7C.

## Validation

Added 13 SandboxPaymentViewModel tests (auth/init, terminal booking, duplicate submit, single-use capability, lease expiry, uncertain create, 404/backoff, late success, re-read confirmation, account switch, background in-flight prepare, stop/resume, amount mismatch, historical verification). Added 10 SupabaseSandboxPaymentRepository tests and 3 PaymentEdgeTransport tests (actual OkHttp request construction through test interceptor, owner and response isolation). Total 26 additional regular unit methods; target 158 regular (85 app + 73 core) plus existing 1 opt-in actual booking HTTP integration. CI asserts dedicated suite counts and no skips on both modes. Database baseline 518 tests/assertions unchanged. Existing Android CI real booking HTTP contract retained.

Static remote tree/source/manifest/ViewBinding/test inventory checks before commit. Full Gradle/Android SDK, emulator/device, actual browser checkout, live Midtrans and deployed Edge Runtime not executed in ChatGPT environment. CI must confirm actual compile, lint, tests in both modes. No claim of actual payment sandbox success. Real payment HTTP integration across Android, Edge Runtime and Midtrans is Phase 7C.

## Risks and decisions

Two explicit checkout actions (prepare and open) prevent navigation from stale or replayed asynchronous events. Browser-based checkout avoids embedding payment credentials in app WebView but requires user to return to Selat manually; no deep link payment result. Status polling interval/backoff/lease are engineering defaults; long upstream requests and OS lifecycle may delay status refresh. Active checkout outside the app can continue after account logout or booking cancellation; trusted backend handles late settlement and never resurrects a booking. An unselected expired/unknown Snap attempt may need operator intervention; no blind retry. No refund automation or real production support. Local backend must have Phase 7A migration and sandbox merchant secrets configured; UI displays SANDBOX_NOT_CONFIGURED when absent. No remote deployment or active local data change.

**Status: IMPLEMENTATION COMPLETE — PENDING ANDROID CI VERIFICATION.** Phase 7C begins after CI is green. Full UAT deferred until all phases complete.

## Targeted compilation remediation

[Android CI 49978062348](https://github.com/mayudevID/selat/actions/runs/49978062348) failed on both backend modes in compileDebugKotlin and compileReleaseKotlin. The compiler rejected a cross-module smart cast of PreparedSandboxPayment.checkout in SandboxPaymentViewModel.kt:330. Capture the nullable core property once in a local immutable val and use the same checked value for UI messaging and checkout lease creation. No changes to payment contract, lease eligibility, lifecycle, or regression test inventory. Full build, lint, and unit test success remain pending new CI verification.

## Technical acceptance — Phase 7C baseline

Commit 3cd7b13: [Android CI 49983658848](https://github.com/mayudevID/selat/actions/runs/49983658848) passed both modes: 85 app + 73 core regular unit tests (26 payment tests executed), one real Kotlin booking HTTP integration, build debug/release, lint and BuildConfig. **TECHNICALLY ACCEPTED — READY FOR PHASE 7C.** Actual Midtrans, browser and device validation remain pending.
