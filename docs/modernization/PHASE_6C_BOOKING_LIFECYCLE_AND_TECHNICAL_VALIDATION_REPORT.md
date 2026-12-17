# Phase 6C — Booking Lifecycle & Technical Validation

## Baseline

- Phase 6B: `208a3586ea99c1f14367d502d1215e386e623d2f`; Android CI 49961431986 sukses pada dua mode. Device/UAT belum dijalankan.
- Database baseline Phase 6A: 158 pgTAP assertions, 52 Booking API, 63 concurrent assertions (6 skenario × 3), serta existing catalog/auth/storage/image tests.
- Scope: scheduled expiration, authoritative status synchronization, countdown, race/security validation, dan production HTTP contract. Payment, webhook, refund, trusted confirmation, pickup/return automation dan full UAT di luar scope.

## Backend

Forward migration `20261217000200_schedule_booking_expiration_and_lifecycle.sql`:
- Instal pg_cron (official Supabase Cron install: https://supabase.com/docs/guides/cron/install).
- Named job `selat-expire-pending-bookings` setiap menit, memanggil existing `expire_pending_bookings(500)` secara bounded; tidak mengganti fungsi create/cancel, locks, exclusion constraint, atau pricing.
- Named retention job `selat-booking-cron-log-retention` setiap hari 03:17 menurut cron timezone, hanya menghapus job-run logs kedua job setelah 14 hari. Booking records tidak dihapus.
- Role API tidak memiliki schema cron usage; expiry function tetap service-role only (dan owner).
- `get_booking_lifecycle(uuid[])` authenticated-only, explicit ownership dan profile check, batas 1–1020 ID, rejects null dan multidimensional array. JSON object berisi persisted status, expiry, dan evaluated_at database. Foreign/missing IDs omitted. Tidak ada internal fleet/payment fields.
- Tidak menambahkan destructive SQL atau mengedit historical migrations.

## Android

- BookingLifecycleSnapshot/Entry domain models, typed error P6C01, repository/usecase mapping, response ID validation, immutable fields dipertahankan.
- BookingClockAnchor memakai evaluated_at server dan Android SystemClock.elapsedRealtime, membulatkan sisa detik ke atas dan clamp nol. Anchor stale setelah 45 detik; tidak menggunakan wall clock device untuk countdown.
- BookingViewModel menyinkronkan satu batch seluruh loaded non-terminal booking IDs setiap 15 detik selama Activity STARTED. Saat countdown pertama kali mencapai nol, read tambahan segera dilakukan, setelah itu kembali ke interval normal. Tidak ada per-second network calls; tick satu detik hanya untuk tampilan dan scheduling check. Receipt sesudah create ikut dipantau tanpa harus membuka detail.
- Polling berhenti ketika screen STOPPED, terminal status tercapai, atau auth berubah. Manual mutation/read membatalkan stale poll, generation guard menolak hasil lama. Tidak membatalkan create/cancel semata karena screen berhenti. Resumption meminta sinkronisasi segera.
- Countdown mencapai nol tidak memalsukan expired. Tampilkan menunggu konfirmasi server; saat offline clock menjadi unknown setelah TTL dan status terakhir dipertahankan. Error sinkronisasi ditampilkan terpisah. Cancel dari UI tersedia hanya pending dan tidak saat estimasi deadline telah terlewati; backend tetap otoritatif.
- History periodic sync memperbarui status semua loaded pages tanpa mengganti daftar/offset. Existing refresh-on-resume tetap mengambil page pertama untuk riwayat terbaru.
- Cancellation timeout/uncertain result memicu owner detail read untuk reconciliation; user retry tetap mengandalkan idempotent server cancellation.
- Existing payment disabled, legacy Firebase flow tetap tidak menggunakan booking lifecycle RPC.

## Technical validation

- 16 tambahan pgTAP assertions (target 174 total) untuk cron registration/schedule/owner/privileges, lifecycle server clock/status/ownership dan invalid request.
- `scripts/test_supabase_booking_scheduler.py`: actual cron execution dengan polling bounded 100 detik dan bukti succeeded run pada cron.job_run_details, tanpa memanggil worker secara manual sebelum bukti expiry. Due booking expired, future/confirmed unaffected, history updated dan unit dapat dialokasikan kembali. Setelah itu race worker vs cancel dengan barrier dan final status verified.
- Database CI menonaktifkan hanya named expiry job pada disposable stack sesudah pgTAP agar fixture-based API/concurrency suites deterministik. Suite scheduler mengaktifkan kembali job, memverifikasi eksekusinya, membersihkan fixture, dan restore active flag. Production migration sendiri memasang job aktif.
- App: 7 ViewModel tests baru (deadline zero, foreground, stale/error, multi-page, account switch, cancellation race, receipt) dan 3 ClockAnchor tests.
- Core: 2 repository lifecycle tests baru. Baseline 120 methods + 12 regular unit tests = 132 regular methods; satu opt-in integration method terpisah (skipped pada normal unit test task).
- Real Kotlin HTTP integration: `SupabaseBookingHttpIntegrationTest.kt` menggunakan production SupabaseBookingRpcTransport dan SupabaseBookingRepository dengan actual Auth-issued JWT dari fixture harness. Test actual eligible locations, availability, quote, creation, replay, history/detail, lifecycle, cross-owner denial, cancellation, reallocation. Transport menerima internal session-provider boundary untuk test; production tetap menggunakan SDK session/current owner. Test JVM bukan device UI atau SDK sign-in test.
- `scripts/run_booking_android_contract.py` menyiapkan actual disposable fixtures, menjalankan targeted Gradle test, memverifikasi JUnit XML tidak skipped, dan cleanup hanya fixture. Tidak meneruskan service-role credentials ke child JVM.
- Android CI Supabase-mode menjalankan additional disposable stack + real HTTP integration setelah dual build/unit/lint. Existing Android CI Firebase-mode tidak membutuhkan backend stack tambahan.

## Validation status

Source/contract review dan static checks dilakukan sebelum commit. BookingClockAnchor source dipindahkan untuk standalone Kotlin compilation; git blob SHA diverifikasi identik dan 9 smoke checks (monotonic time, rounding, deadline, missing/stale/reversed clock) berhasil. Ini bukan Gradle/Android unit test run. Android CI juga melaporkan jumlah JUnit XML dan memverifikasi bahwa 16 BookingViewModel, 3 ClockAnchor, dan 8 repository booking tests benar-benar dieksekusi tanpa skip sebelum opt-in real HTTP test. Full Android SDK/Gradle, Docker, Supabase CLI dan PostgreSQL runtime tidak tersedia pada environment ChatGPT. CI aktual harus memverifikasi extension availability, scheduler execution, database lint/pgTAP, existing API and concurrency regressions, dual Android builds, unit/lint dan real HTTP contract. Developer smoke test pada emulator/device, actual UI layout/Activity instrumentation, SDK sign-in and full E2E tetap belum dijalankan; dialokasikan Phase 8 dan final UAT. Jangan mengklaim CI hijau sebelum log aktual tersedia.

## Local operation

Setelah CI lulus, pull main, start existing Local Supabase jika diperlukan, lalu gunakan `supabase migration list --local` dan `supabase migration up --local`. Tidak perlu reset DB. Android perlu rebuild/install update untuk RPC baru. Migration ini additive; memulai Android baru terhadap DB yang belum dimigrasikan akan menghasilkan lifecycle sync error, tetapi booking existing tidak dihapus.

Observability: dari Studio SQL Editor dengan admin role, query cron.job dan cron.job_run_details sesuai jobname. Jika pg_cron extension tidak tersedia pada environment target, migration gagal secara eksplisit; jangan skip migration atau menonaktifkan integrity constraints. Jika perlu operational pause, ubah active flag hanya named job; inline expiration tetap berjalan.

## Risks / decisions

- Poll interval 15 detik, clock TTL 45 detik, cron interval satu menit dan batch 500 adalah engineering defaults. Clock estimate tidak mengompensasi network transit secara presisi; tidak boleh digunakan sebagai otorisasi transaksi. Backlog dan lock dapat menunda expiry.
- Existing pending legacy dengan expires_at null tetap tidak memiliki deadline; tidak mengubah data historis tanpa business approval.
- No automatic status confirmation/payment. Late payment race membutuhkan trusted transactional contract di Phase 7.
- Extra CI startup dan test runtime meningkat untuk real HTTP contract dan proof actual scheduler. Device test/UAT belum menjadi blocker lint/unit CI, tetapi Phase 8 tetap harus menguji runtime.

**Status: IMPLEMENTATION COMPLETE — PENDING CI VERIFICATION.** Phase 7 hanya setelah migration, scheduler proof, regression suites dan Android/HTTP CI lulus. UAT deferred.

## Technical acceptance

Commit 1241a04: [Database CI 49964648352](https://github.com/mayudevID/selat/actions/runs/49964648352) and [Android CI 49964648315](https://github.com/mayudevID/selat/actions/runs/49964648315) both passed. Actual logs: 174 pgTAP, 22 scheduled lifecycle assertions, 456 backend tests/assertions total; actual pg_cron run verified; 72 app and 60 core regular unit tests passed, plus 1 real Kotlin HTTP integration test. **TECHNICALLY ACCEPTED — READY FOR PHASE 7A.** Device/UAT still deferred.
