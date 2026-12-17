# Payment — deferred final UAT checklist

Scope: Sandbox only. Never enter real card/bank credentials or transfer actual money. Technical acceptance through CI is separate from device and provider acceptance.

- [ ] Existing Supabase login/catalog/booking flow works; receipt and historical detail open payment screen; legacy Firebase build still uses its own route.
- [ ] Sandbox notice, booking number, total and booking status are correct. No client price, provider secret, raw checkout URL or payment callback status is displayed/persisted.
- [ ] User prepares and explicitly opens official Midtrans sandbox checkout in external browser; no automatic opening on rotation/recreation/resume. Missing browser gives safe retry.
- [ ] Double tap prepare and repeated ready attempt return same backend order; app restart reloads durable payment attempts.
- [ ] Unselected Snap 404 remains pending; creating/unknown attempts do not create replacements. Timeout/network failure, insufficient hold time, expired checkout, missing sandbox configuration handled without false success.
- [ ] Actual sandbox simulator: pending, success, failed, expiry and cancel; return to app and refresh. Booking confirmed only after trusted verification; payment success and booking status independently correct.
- [ ] Verify valid/invalid/duplicate webhook, merchant/amount/currency mismatch, account isolation and stale status.
- [ ] Payment succeeds after reservation expiry or cancellation and unit reallocation: review flag, no resurrection or second charge. No automatic refund; follow operations guidance.
- [ ] Foreground polling and backoff, screen background, browser return, rotation, process death, account switch/logout and recovery. Checkout already opened externally is not assumed revoked.
- [ ] Payment history lists safe attempt summaries, per-attempt manual verification and terminal review notice; existing booking history refreshes on return.
- [ ] Phase 7C actual Edge Runtime + Midtrans sandbox/webhook/public HTTPS and reconciliation validation; Phase 8 security/device regression; final UAT after all phases.

Record device/build, scenario, expected/actual results and sanitized logs without credentials, checkout capability, user data or card information. Do not reset active development DB.

## Phase 7C actual acceptance

- [ ] Phase 7C Database CI and Android CI green; verify actual execution counts.
- [ ] Local migration, Edge runtime and signed worker smoke pass; cron active only after explicit configuration.
- [ ] Official Sandbox VA payment before hold expiry confirms booking, no real money.
- [ ] Independent actual webhook proof with worker paused and app closed; diagnostic delivery evidence.
- [ ] Independent actual Cron/pg_net-to-Edge proof with sandbox webhook temporarily disabled and app closed; restore webhook URL afterward.
- [ ] Abandoned unselected Snap remains pending on 404, selected VA expiry reconciles through verified status.
- [ ] Cancelled/expired booking late settlement handled safely if provider permits simulator payment; no resurrection.
- [ ] Reversal/review, network retry, account isolation; no unsafe automatic replacement.
- [ ] Stop test tunnel, restore notification configuration, pause job when local runtime stops. Record sanitized evidence.

See docs/database/PAYMENT_RECONCILIATION_OPERATIONS.md for exact steps. This checklist is not a claim of completed live testing.
