# Pre-Phase 8 — UI visual refinement

## Baseline and audit

Baseline 77ed0d85d7085f9e13d4368aa9147b7dcecd76bf: Database CI 49996318310 and Android CI 49996318402 both passed (574 backend assertions/tests, 158 regular Android unit tests per mode, one actual booking HTTP test). Phase 7C actual Midtrans/Edge/webhook/Cron acceptance remains pending.

Layout/source audit: original student-era home used heavy elevations, a fixed-width name, small chips and cropped/scaled images. Login/register used fixed 315dp forms and an all-yellow surface; unsupported social options visible. Vehicle detail contained sample vehicle data in layout defaults, fixed image widths and 10sp descriptions. Profile displayed fixed-position small icons and dummy personal information. Phase 6/7 booking and payment screens were long text blocks with equally weighted yellow buttons; booking and payment histories lacked clear status and price hierarchy. This is a source audit, not an emulator screenshot or measured usability study.

## Design direction

Keep Selat's existing #FDC500 brand and Montserrat assets; introduce charcoal #18232F, neutral canvas #F5F6F8, white bordered cards, consistent type/spacing, 14/20dp radii and 48–52dp targets for new main controls. Yellow for primary action, white outlined secondary, red-tinted destructive, semantic status backgrounds with readable text. Light theme is deliberately consistent under system night settings because original surfaces do not have a complete dark theme. Existing splash/onboarding branding and legacy payment routes retained.

## Changes

- Home: editorial Selat header, responsive account card, full-width search, brand section and catalogue cards. No fake promotions or ratings.
- Supabase catalog cards: dedicated horizontal and result item layouts with actual server image/name/type/year/seats/daily rate and neutral vector fallback. Remove exaggerated image scale/translation; use normal crop. Legacy Firebase car card layouts retained. Manufacturer chips are larger; unknown logo fallback uses actual manufacturer name.
- Search/filter: clearer surface and controls; search row no longer overflows by allocating remaining width after back button. Vehicle detail: responsive photo width, neutral image fallback, no fabricated loading defaults, readable specifications, darker price panel, yellow booking action; MotionLayout preserved.
- Login/register: scrollable responsive form, neutral background and brand header, explicit email/password hints and larger controls, no dummy error text; unsupported social options hidden only in Supabase mode. Recovery, edit profile/address, change password, rental location and account fallback receive palette/form surface updates. No auth logic changed.
- Profile and personal information: scrollable grouped cards, full clickable menu rows forwarding existing actions, larger controls; remove sample personal data.
- Booking: dedicated vehicle/location, rental period and price cards, distinct primary/secondary/destructive actions, large server-authoritative total and persisted status. Countdown and messages remain server-based; no change to validation/availability/hold/submit state machine.
- Booking history: semantic status, location, labeled rental timestamps and total.
- Payment: sandbox notice retained, separate actual booking status/total, primary checkout action, per-attempt cards with independently rendered payment state and review notices, no optimistic confirmation or sensitive capability display. Existing ViewModel, leases, browser navigation, reconciliation, and provider contract unchanged.
- Shared resource tokens, button selectors (including disabled states), status renderer and vector icons. No new dependencies, backend, database, payment or auth repository changes.

## Validation and limitations

New static UI contract script parses changed XML, checks key view IDs/types/styles and text-token contrast, executed by Android CI before Gradle. Remote source tree checks performed before commit. No Android SDK/Gradle/emulator available to run device screenshots or build locally; CI compilation, lint and existing regression suites must pass. Actual appearance, narrow widths, 200% font scale, long vehicle names, light/night system setting, keyboard, empty/loading/error, rotation and checkout return require device UAT. No vehicle photography was added: real licensed catalog photos must be provided/seeded through existing storage setup for portfolio screenshots; placeholder is intentionally generic. No actual Midtrans settlement tested. No claim of production-ready design or screenshot verification. Full visual polish of peripheral legacy-only screens and dark theme is outside this targeted pass.

**Status: UI REFINEMENT IMPLEMENTED — PENDING ANDROID CI AND DEVICE VISUAL VALIDATION.** Preserve feature freeze, perform actual Phase 7C sandbox acceptance and proceed to Phase 8 security/testing.

## Kotlin compilation remediation

Android CI [50001019602](https://github.com/mayudevID/selat/actions/runs/50001019602) passed the static UI contract (43 XML resources, 49 view contracts, seven contrast pairs) in both backend modes. Debug and release Kotlin compilation failed in both modes because RegisterActivity used View.GONE without importing android.view.View. The targeted fix adds the missing import; no layout, visibility policy, business logic, test suite, or dependency is changed. LoginActivity already had the required import. The next CI run must confirm compilation, lint and regression tests; device visual validation remains pending.

## Device feedback — missing rental action on vehicle detail

A user screenshot showed a loaded Honda Brio detail without the rental action. The CTA was originally inside the scrollable MotionLayout, whose visibility/measurement can conflict with asynchronous catalog rendering. The exact runtime mechanism was not independently reproduced. Move the existing pay_button and label to a bottom-constrained sibling outside the scrolling MotionLayout and constrain the scroll viewport above it. Preserve all existing booking/legacy navigation and the legacy availability gate. In Supabase mode the action is labeled Sewa mobil, starts hidden, remains hidden during loading/error/null results, and appears for a valid car; actual location/date availability still belongs to the booking engine. The Supabase detail tariff now uses the existing explicit id-ID integer money formatter (Rp350.000 instead of malformed locale-dependent currency). Add structural assertions for direct root parenting, bottom constraint, scroll viewport and initial hidden state, and absence of MotionScene control. Android CI and emulator confirmation still required.

## Device feedback — vehicle description alignment

The Supabase description inherited the legacy address icon's 22dp width and 15dp text margin even when the icon was INVISIBLE. Group the existing icon and text in a horizontal row aligned with the 20dp section heading margin, attach the spacing to the icon, and set only the Supabase icon to GONE. Keep the legacy icon visible; constrain the map action below the row. Nested children are outside MotionLayout's direct child visibility handling. Static regression checks verify the row structure and spacing. CI and device confirmation remain pending.

## Device feedback — missing manufacturer symbols

Daihatsu and Mitsubishi were already seeded as active manufacturers but lacked drawable mappings. Add transparent Vector Drawable symbols sourced from pinned upstream SVG paths, retaining their original red marks, stripping only the separate Daihatsu white canvas and fitting the viewport. Add both slug mappings to the existing catalogue selector; retain unknown-brand fallback and legacy behavior. No database migration or object storage upload required. Provenance and trademark notes: docs/THIRD_PARTY_BRAND_ASSETS.md. Extend static resource validation for both assets. Device appearance and full Android build remain subject to CI/UAT.

## Demo catalogue photos and descriptions

Seven source photographs were visually reviewed via Wikimedia previews: full exterior, three-quarter view, corresponding model generation (not exact year/trim/unit). Source downloads were blocked in the assistant container; source manifest pins original SHA-1, attribution and license. The bootstrap creates seven real JPEG files locally, preserves aspect ratio, removes EXIF, and uploads using the existing Storage API before publishing metadata. Descriptions are updated in seed and only old fixture descriptions are updated on an existing local database. Android Supabase image display uses fitCenter, retaining full vehicle. Dedicated CI attempts binary artifact preparation and real disposable Storage replay. No active database reset, production upload, or assertion of completed binary downloads. CI/device validation pending.
