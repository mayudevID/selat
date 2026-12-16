# Phase 4.1 — Authentication Remediation & Final Validation

## Targeted Follow-up — Secure Email Change Callback (16 Desember 2026)

### Root cause dan perilaku Auth

`SupabaseAccountActivity.handleAuthCallback()` sebelumnya menolak setiap URI yang memiliki fragment sebelum membaca parameter callback. Supabase Auth memakai fragment untuk metadata callback email-change (`type=email_change`, dan pada respons tertentu token di fragment). Karena itu callback konfirmasi yang sah langsung dianggap sebagai tautan tidak valid. SDK aplikasi tetap menggunakan PKCE; hanya `code` dari query yang boleh ditukar melalui `exchangeCodeForSession()`.

Secure email change mengirim konfirmasi ke alamat lama dan alamat baru. Verifikasi lokal melalui Auth API membuktikan bahwa tautan pertama diterima, identitas email lama dan sesi login tetap valid, lalu identitas berubah ke email baru setelah tautan kedua. Callback informational email-change kini memicu refresh sesi SDK dan pemuatan ulang profile; aplikasi tidak menggunakan token fragment dan tidak menandai langkah pertama sebagai kegagalan atau logout.

### Perubahan

- Menambahkan parser callback dengan allowlist scheme, host, dan path; menerima PKCE code query, informasi email-change, serta error query/fragment. Token access/refresh fragment tidak pernah diperlakukan sebagai sesi.
- Menambahkan refresh Auth identity berbasis Supabase session refresh dan mengambil ulang profile dari server.
- Memperjelas instruksi perubahan email: konfirmasi tautan dari alamat lama dan baru.
- Menambahkan unit regression callback dan assertion Auth API bahwa konfirmasi pertama menjaga identity/sesi lama sampai konfirmasi kedua.
- `enable_confirmations = true` dan `secure_email_change = true` tetap dipertahankan.

### Validasi follow-up

| Pemeriksaan | Hasil |
|---|---|
| App/core assemble debug + release, unit tests, lint — Firebase legacy mode | PASS |
| App/core assemble debug + release, unit tests, lint — Supabase mode | PASS; termasuk callback parser regression tests |
| Auth/Profile API pada Supabase lokal aktif | PASS, 55 assertions: signup verification, login, profile ownership, password update/recovery, dua langkah secure email change |
| Storage API pada Supabase lokal aktif | PASS, 18 assertions |
| `supabase test db` | PASS, 79 assertions dalam 5 test files |
| `supabase db lint --schema public --fail-on error` | PASS, tidak ada schema error |
| `git diff --check`, Python syntax check | PASS |
| `supabase db reset` | NOT RUN; stack development aktif tidak direset |
| Emulator/device runtime, logout, session restoration, dan alur callback visual | NOT RUN; hasil build/API/unit tidak membuktikan runtime Android |

### Residual risk dan kesiapan Phase 5

Supabase CLI 3.6.0 mengeluarkan warning bahwa `auth.email.secure_email_change` tidak dikenali parser CLI dan diabaikan saat membaca konfigurasi. Kunci tetap dipertahankan sesuai persyaratan, dan API lokal menunjukkan perilaku konfirmasi dua alamat; namun penerapan konfigurasi ini pada stack/runtime deployment harus dipastikan sebelum production. Konfirmasi pertama tidak menutup sesi; jika refresh jaringan gagal, UI memberi tahu bahwa sinkronisasi belum selesai dan tidak mengeluarkan pengguna. Pengujian emulator serta CI pascaperubahan masih diperlukan.

Status tetap **CONDITIONALLY READY FOR PHASE 5**: build, unit, lint, serta API/database lokal lulus pada follow-up ini, tetapi sign-off runtime/device dan CI pascaperubahan belum tersedia. Fase 5 dapat dimulai sesuai gate sebelumnya setelah runtime callback/session checklist dan workflow CI terpenuhi. Tidak ada implementasi Phase 5, commit, push, atau reset database.

Tanggal: 16 Desember 2026  
Repository: Selat (`main`)  
HEAD awal: `55372831d78cb039c8f0a57ebaa6c3631b854ffc`  
Status akhir rekomendasi: **CONDITIONALLY READY FOR PHASE 5**

## 1. Executive Summary

Remediation memperbaiki alur signup yang menunggu konfirmasi email, recovery state yang harus menyelesaikan perubahan password, pembaruan nama/telepon dalam satu PATCH profile, retry unduhan avatar, tema migration shell, dan validasi tipe konfigurasi BuildConfig. Android CI diperluas ke Firebase legacy dan Supabase migration mode. Database CI kini menguji Mailpit signup, recovery, dan email change melalui penerima lokal yang unik.

Validasi Android pascaperubahan lulus pada Firebase dan Supabase modes untuk debug/release assemble, app/core unit tests, dan app/core lint. BuildConfig regression script lulus untuk local fixture, Gradle properties, environment, default, dan konfigurasi tidak lengkap. Database/API validation lulus pada disposable Supabase CLI 3.6.0 stack dengan project ID dan port terpisah: migration/seed, lint, 79 pgTAP assertions, 18 Storage API assertions, dan 53 Auth/Profile API assertions termasuk email verification, recovery, serta double-confirm email change. Stack disposable dihentikan dan fixture dibersihkan. Perubahan belum dipush; CI baru untuk HEAD ini belum ada. Pengujian emulator sesudah remediation belum dilakukan.

**Keputusan:** bersyarat. Phase 5 dapat dimulai setelah kedua workflow baru berhasil dan targeted runtime regression checklist pada §20 diselesaikan. Tidak ada perubahan ke migrasi Phase 3, RLS, Storage protection, data Firebase, minimum SDK 26, application ID, atau scope Phase 5.

## 2. Repository Baseline

| Item | Bukti |
|---|---|
| Branch / HEAD awal | `main` / `55372831d78cb039c8f0a57ebaa6c3631b854ffc` |
| Working tree awal | Bersih |
| Log terbaru | `5537283 add data`, `927e71a feat: migrate authentication and user profiles to Supabase`, `37373e3 fix: resolve Supabase storage tests and database CI validation`, `1a8af16 feat: establish Supabase foundation and relational database schema` |
| Referensi implementasi | Phase 3 Foundation `1a8af167...`; Phase 3 Remediation `37373e36...`; Phase 4 `927e71a9...`; latest reviewed `55372831...` |
| Minimum SDK / backend | API 26; Firebase tetap tersedia; Supabase migration mode opt-in |
| Runtime lokal | `supabase --version` = 3.6.0; `docker ps` tidak menunjukkan container berjalan. Tidak ada stack yang dinyalakan atau direset. |
| Build toolchain | Gradle wrapper 8.14.9, AGP 8.13.2, Kotlin 2.2.21, Supabase Kotlin 3.2.6, Ktor 3.3.1 |
| Local configuration | `local.properties` dipertahankan; tidak dicatat nilainya dan tidak dimasukkan ke perubahan. |

Dokumen Phase 2A, 2B, 3, 4, database design, dictionary, RLS matrix, Storage design, dan Firebase migration strategy diperiksa. Foreign key delete rules tetap RESTRICT dan migration historis tidak diedit.

Warning baseline yang masih terlihat: Gradle mencatat penggunaan fitur deprecated menuju Gradle 9; Kotlin compile juga melaporkan Firebase persistence API, `adapterPosition`, dan `NetworkInfo.activeNetworkInfo` deprecated. Tidak ada dependency upgrade atau perubahan konfigurasi pengguna. Tidak ada local working-tree change pada baseline.

## 3. Existing Validation Evidence

| Evidence sebelum remediation | Hasil |
|---|---|
| Manual Android + Local Supabase | `PASSED — USER-REPORTED MANUAL RUNTIME VALIDATION`, 20/20 skenario sebagaimana dirinci pengguna. Codex tidak menjalankannya. |
| Android CI run `49717156489`, commit `55372831...` | `PASSED`; workflow Android lama berhasil. |
| Supabase Database CI run `49717156633`, commit `55372831...` | `FAILED` pada Auth/Profile integration setelah migration, seed, lint, 79 pgTAP assertions, dan Storage API berhasil. Log memperlihatkan signup 200 lalu asumsi access token gagal karena email confirmation. |
| Phase 4 CI run `49709346774` | Supabase DB sebelumnya berhasil, termasuk 79 pgTAP tests, Storage API, dan 23 Auth/Profile assertions saat konfigurasi confirmation sebelumnya berbeda. |
| Android baseline lokal | Sebelum perubahan source: `:app:testDebugUnitTest` dan `:core:testDebugUnitTest` lulus. Gradle melaporkan deprecation menuju Gradle 9, tanpa mengubah versi. |

## 4. Root Cause Analysis

1. **Signup integration:** `test_supabase_auth_profile.py` mensyaratkan access token langsung dari signup. `enable_confirmations = true` memang mengembalikan Auth user tanpa session; konfigurasi keamanan tidak boleh dimatikan.
2. **BuildConfig:** Google Maps Secrets plugin membaca `local.properties`, berpotensi mengubah field yang dideklarasikan langsung. Tiga key Supabase tetap berada di `ignoreList`; regression script kini memvalidasi tipe boolean/string melalui local file, Gradle properties, environment, default, dan enabled-without-credentials.
3. **State auth:** SDK observer, callback, dan operasi login/recovery sama-sama menulis state. Callback dapat berlomba dengan observer; password update membersihkan flag tanpa memublikasikan state akhir. Recovery URL hint dan session type yang dikembalikan Auth sekarang sama-sama dapat membatasi session ke state recovery.
4. **Cancellation:** `safeAuthFlow` sebelumnya meneruskan `CancellationException`, tetapi `runCatching` pada signup dan avatar reconciliation/cleanup dapat menelan cancellation. Cleanup sekarang menangkap exception biasa saja dan meneruskan cancellation.
5. **Account isolation:** response profile/avatar sudah memeriksa UID sebelum publish, tetapi perlu mempertahankan guard ini di operasi baru. Implementasi baru mengecek identitas sebelum memublikasikan hasil; callback exchange menunda event observer selama pertukaran.
6. **Profile atomicity:** shell mengirim nama lalu telepon melalui dua request. Kegagalan kedua meninggalkan data parsial.
7. **Avatar retry/compensation:** path dianggap selesai dimuat sebelum bytes berhasil didecode; cleanup bersifat best effort namun cancellation berisiko tertelan. Path kini hanya dianggap loaded setelah decode sukses dan tersedia retry eksplisit.
8. **Shell appearance:** `SelatActivity` membungkus screen dengan hitam; shell tidak memiliki surface background, sedangkan tema DayNight mengatur warna teks/input.
9. **Account delete:** `profiles.id -> auth.users.id ON DELETE RESTRICT`; delete Auth user langsung gagal saat row profile masih ada. Transaksi juga RESTRICT.

## 5. Authentication Integration Remediation

- Email confirmation tetap aktif. `secure_email_change = true` ditetapkan eksplisit; `local_smtp` diaktifkan pada port Mailpit `54324` sesuai konfigurasi Supabase CLI 3.6.0.
- Signup memakai email unik `example.test`, memeriksa Auth UUID, tidak adanya access token, profile trigger dengan UUID sama, mengambil pesan dari mailbox penerima tersebut, memvalidasi link ke host dan path Supabase lokal, lalu mengonfirmasi tanpa mengikuti redirect eksternal. Login dilakukan setelah konfirmasi dan identity dicocokkan.
- Polling Mailpit dibatasi 30 detik dengan interval 500 ms; REST search memakai penerima unik, kemudian hanya membuka detail pesan berdasarkan jenis signup/recovery/email-change. URL/token tidak dicetak. Admin API hanya dipakai untuk profile read fixture dan cleanup, bukan mengonfirmasi signup.
- Password recovery meminta email melalui public Auth API, memeriksa link recovery, memperoleh session lewat endpoint token verification, memperbarui password, menolak password lama melalui test sebelumnya, dan memeriksa login baru serta UUID tetap.
- Email change meminta perubahan melalui authenticated public API, menguji email lama masih dapat login sebelum konfirmasi, memproses konfirmasi mailbox lama dan baru, kemudian memverifikasi login alamat baru dengan UUID yang sama.
- Test API ini mencakup PKCE **tidak**; ia menguji public confirmation dan login/recovery API. PKCE Android tetap hanya user-reported manual evidence.
- Storage test lama dipertahankan. Cleanup user fixture menghapus Storage lewat API pada suite Storage dan menghapus profile sebelum Auth user.

## 6. Authentication State Remediation

`PasswordRecovery` tetap state domain. Callback menerima recovery hint dari parameter tipe deep link yang telah melewati validasi scheme/host/path; hint hanya mengurangi privilege. SDK session type tetap diperiksa sebagai sumber tambahan. Saat callback ditukar, observer tidak mempublikasikan event auth sementara. Setelah password update sukses, state menjadi `Authenticated(userId)` dan recovery completion disimpan agar observer berulang tidak mengembalikan state recovery. Kegagalan tidak mengubah state recovery; logout membersihkan recovery context.

Migration shell membatasi recovery-only state ke password update dan logout. Splash tetap menunggu initialization; callback invalid tidak menghasilkan session. Automated test policy menguji hasil state recovery, completion, dan pembatasan saat callback hint aktif. State integration dengan SDK dan recreation belum diuji pascaperubahan di emulator.

## 7. Coroutine Cancellation & Account Isolation

- `CancellationException` diteruskan pada signup fallback, profile fetch/reconciliation, avatar update dan cleanup. `safeAuthFlow` tetap mengubah exception operasi biasa menjadi `Resource.Error`.
- Tidak ada `NonCancellable` global atau cleanup yang menahan logout. Penghapusan avatar lama hanya best effort; gagal cleanup meninggalkan object yatim, bukan kehilangan referensi profile.
- Session observer memakai `collectLatest`; fetch profile memakai UID sesi dan hanya menerbitkan profile bila UID saat selesai tetap sama. Retrieve/download juga memeriksa UID sebelum mengeluarkan success. Avatar cleanup memeriksa akun yang sedang aktif dan prefix ownership.
- `AccountOperationGuard` menyimpan generation lease per identitas; logout atau account switch membatalkan lease lama, termasuk logout lalu login kembali dengan UID sama. Event session duplikat tidak membatalkan operasi valid. Repository memeriksa lease sebelum publish profile/avatar dan sebelum cleanup.
- Pertukaran callback menahan publikasi session observer sementara callback menentukan state final. Build tidak membuktikan seluruh interleaving dua request SDK atau perilaku refresh pada device.
- Coverage otomatis konkuren untuk response A yang tiba setelah login B, pending upload/download, logout selama initialization, dan refresh invalid belum lengkap. Itu tetap bagian manual gate dan technical debt sebelum sign-off Phase 5.

## 8. Profile Update Remediation

Kontrak domain `ProfileUpdate(fullName, phone)` ditambahkan ke repository/use case. Supabase mengirim satu PATCH dengan hanya `full_name` dan `phone`, tanpa `id`, email, timestamp, atau full-row upsert; query dibatasi oleh ID sesi dan mengharuskan tepat satu row ter-update. Field kosong ditolak sebelum request. State profile diambil ulang setelah update dan UUID diperiksa sebelum publish.

API integration test tetap mengirim dua kolom dalam satu PATCH dan menguji ownership/RLS. Repository Firebase lama tetap memiliki operasi field tunggal; method gabungan migration-shell mengembalikan unsupported di Firebase mode sehingga tidak menyimulasikan atomisitas pada dua write Firestore.

## 9. Avatar Lifecycle Remediation

Urutan versioned upload -> conditional profile reference update -> fetch/verify -> cleanup object lama tetap dipertahankan. Compare-and-set memfilter UID dan nilai lama/null. Bila update ambigu, profile dibaca ulang; kegagalan baca mempertahankan candidate upload. Cleanup hanya melalui Storage API dan path pemilik yang cocok. Cancellation diteruskan. Download path tidak di-cache sebelum bytes berhasil didecode; tombol retry dapat memulai ulang setelah kegagalan.

Tidak ada transaksi atomik lintas Storage dan Postgres. Upload timeout dapat meninggalkan orphan; cleanup timeout dapat mempertahankan versi lama. Targeted automated tests untuk seluruh branch upload/concurrency belum tersedia, dan emulator regression belum dijalankan.

## 10. UI Remediation

Root migration shell sekarang memakai `colorSurface` dan theme overlay DayNight. Overlay memakai teks hitam pada tombol primer kuning; teks dan hint input mengikuti Material DayNight. ScrollView dipertahankan, soft input mode `adjustResize`, dan insets tetap dikelola `SelatActivity`. Perubahan tidak mengubah background global wrapper atau legacy screens. Tombol retry avatar ditambahkan.

Shell tetap hanya memuat nama, telepon, email, password, dan avatar. Occupation, address, birth place, dan birth date belum memiliki parity; ditunda sampai desain profil Phase selanjutnya. Light/dark mode dan keyboard belum diamati di emulator setelah perubahan.

## 11. Account Deletion Assessment

Foreign keys `RESTRICT` dipertahankan; tidak ada CASCADE atau migration baru. Alternatif forward migration yang dapat dipertimbangkan kemudian adalah hanya mengganti FK `profiles.id -> auth.users.id` menjadi `ON DELETE CASCADE`, sementara `bookings.user_id -> profiles.id` dan payment/bookings tetap RESTRICT. Ini memudahkan penghapusan Auth user tanpa transaksi tetapi menghapus profile saat Auth deletion; object Storage tidak ikut terhapus. Risiko dan dampak retensi produksi memerlukan keputusan tersendiri, jadi opsi tidak diterapkan.

**Cleanup akun test lokal yang aman:** (1) pastikan project/endpoint lokal dan identifikasi UUID akun target; (2) periksa jumlah bookings/dependent rows, hentikan jika ada riwayat transaksi; (3) catat avatar path milik UUID itu; (4) hapus object melalui Storage API/Studio yang berwenang; (5) hapus profile row target melalui Studio; (6) hapus Auth user target melalui Studio/Admin API. Jangan menghapus data akun lain dan jangan menjalankan operasi ini pada project remote. Phase ini tidak menghapus user aktual.

## 12. BuildConfig & Android CI

Perbaikan `ignoreList` untuk `SUPABASE_AUTH_ENABLED`, URL, dan publishable key dipertahankan. `validate_android_build_config.sh` menjalankan konfigurasi pada salinan proyek sementara (mengabaikan `local.properties` asli dan build output), memakai dummy nonproduction values, lalu memeriksa Boolean pada app/core, String URL/key pada app, sumber local properties/Gradle properties/environment/default, precedence, dan fail-closed enabled mode tanpa URL/key. Tidak mencetak nilai BuildConfig. Minimum SDK dan Maps field tidak diubah.

Android CI menjadi matrix dua mode: Firebase legacy (`false`) dan Supabase migration (`true` dengan dummy local URL/key). Setiap mode menjalankan debug + release assemble, app/core unit test, lint app/core, dan BuildConfig validation. Status workflow untuk perubahan ini `NOT VERIFIED` sampai push/PR memicu run baru. Release validation tidak membuktikan signing atau runtime.

## 13. Database CI

Workflow mempertahankan urutan start CLI -> reset hanya pada disposable runner -> migrations/seed -> lint `public` -> pgTAP -> Storage API -> Auth/Profile API -> stop pada `if: always()`. Path filter memasukkan BuildConfig test helper. Startup output ditahan agar generated local credentials tidak masuk log; Mailpit URL diambil dari CLI environment. Tidak ada remote endpoint atau production credential.

Pada HEAD yang direview sebelum perubahan, run `49717156633` membuktikan migration/seed, lint, 79 pgTAP assertions, dan Storage API lulus; Auth/Profile gagal pada asumsi session signup. Pascaperbaikan `PASSED — isolated local`: database/API test dijalankan pada project ID dan port berbeda, sementara GitHub Actions baru masih `NOT VERIFIED`.

## 14. Automated Testing Results

| Suite | Sebelum | Sesudah | Passed | Failed | Status |
|---|---:|---:|---:|---:|---|
| app unit tests | 1 | 1 test, 0 failed pada kedua mode | 1 | 0 | PASSED |
| core unit tests | 22 | 28 tests termasuk +6 policy tests, 0 failed pada kedua mode | 28 | 0 | PASSED |
| BuildConfig source/type | enam config tests Phase 4 | true/false fixture, Gradle/env/default/missing values pada copy temporer | semua check lulus | 0 | PASSED |
| Python integration syntax | script sebelumnya syntax-valid secara historis | `py_compile` untuk Auth/Profile dan Storage | 2 scripts | 0 | PASSED (syntax only) |
| Supabase pgTAP | 79/79 pada CI terdahulu | 79 assertion pada isolated CLI 3.6.0 stack | 79 | 0 | PASSED (isolated local) |
| Storage API | PASS pada CI terbaru sebelum perubahan | isolated CLI 3.6.0 stack | 18 assertions | 0 | PASSED (isolated local) |
| Auth/Profile API | gagal di signup-confirmation assertion pada CI terbaru | isolated CLI 3.6.0 stack; signup, recovery, email change | 53 assertions | 0 | PASSED (isolated local) |
| Android CI | run `49717156489` sukses sebelum perubahan | belum ada run untuk source baru | — | — | NOT VERIFIED |
| Supabase Database CI | run `49717156633` gagal pada Auth/Profile | seluruh suite database ekuivalen lokal lulus; GitHub Actions belum dipicu | — | — | NOT VERIFIED (GitHub) |

BuildConfig validation script pertama kali gagal karena assertion helper ikut melarang Boolean core; pemeriksaan dikoreksi agar hanya menolak URL/key pada core. Kedua mode kemudian lulus. Test scripts mencetak jumlah assertion agregat untuk pembandingan CI berikutnya.

## 15. Manual Runtime Validation

- **Sebelum remediation:** `PASSED — USER-REPORTED MANUAL RUNTIME VALIDATION`, 20/20 skenario; seluruh infra/auth/profile-storage/session scenarios yang dicantumkan pada request. Ini bukan hasil Codex.
- **Sesudah remediation:** tidak dijalankan di emulator/perangkat; `NOT VERIFIED`.
- Skenario ulang: register/confirm/login; recovery dan password baru; email change kedua alamat; session restoration, account switching dan stale response; update nama+telepon dan error; avatar upload/download/replacement/retry/cancel; shell light/dark, keyboard, scroll, insets.

## 16. Security Assessment

- Android hanya menerima publishable/anon key, URL, dan boolean mode; service-role key ditolak provider dan tidak masuk BuildConfig.
- Email test hanya pada host lokal; verification link dibatasi host/port/path sama, redirect tidak diikuti; email/token tidak dicetak. Fixture memakai mailbox test unik dan admin API hanya fixture cleanup/profile lookup.
- RLS/grants/profile owner checks, private avatar bucket, `storage.protect_delete()`, dan kebijakan Storage tidak dilemahkan. CI memakai disposable Supabase stack.
- Session/PKCE verifier tetap di private SharedPreferences dengan backup exclusion Phase 4. Ini **bukan encrypted storage**. Tidak ada hardcoded crypto. Evaluasi Android Keystore-backed storage sebelum production Phase 8.
- Tidak ada remote migration, Firebase data deletion, user deletion, atau secret baru.

## 17. Changed Files

| File | Change Type | Description | Reason |
|---|---|---|---|
| `.github/workflows/android-ci.yml` | CI | Backend matrix, assemble debug/release, tests, lint, config guard | Menjaga kedua backend mode |
| `.github/workflows/supabase-ci.yml` | CI | Path filter, Mailpit availability, startup output suppression, cleanup | Menjalankan test email lokal pada runner disposable tanpa log credentials |
| `supabase/config.toml` | Configuration | Confirmation, secure email change, Mailpit melalui `local_smtp` port 54324 | Public email flow tersedia di CI |
| `scripts/test_supabase_auth_profile.py` | Integration test | Signup verification, login, recovery, email change | Memperbaiki akar kegagalan CI |
| `scripts/validate_android_build_config.sh` | Validation helper | Uji source/precedence/types dalam copy temporer | Regression Google Maps Secrets plugin |
| `app/build.gradle` | Tidak berubah | Ignore list yang sudah ada dipertahankan | Perlindungan tipe BuildConfig tetap berlaku |
| `core/src/main/java/com/ppm/selat/core/data/SupabaseAuthRepository.kt` | Remediation | Recovery transition, cancellation-aware cleanup, atomic profile update, retry-safe avatar flow | State, cancellation, integrity |
| `core/src/main/java/com/ppm/selat/core/data/AuthRepository.kt` | Compatibility | Implementasi kontrak baru untuk Firebase mode secara fail-closed | Menjaga compile dan mode legacy |
| `core/src/main/java/com/ppm/selat/core/data/AuthenticationSessionPolicy.kt` | New helper | Resolusi state recovery/authenticated | Aturan domain testable |
| `core/src/main/java/com/ppm/selat/core/data/AccountOperationGuard.kt` | New helper | Session generation lease invalidates stale account operations | Account isolation |
| `core/src/main/java/com/ppm/selat/core/data/SupabaseProfileUpdate.kt` | New helper | Allowlist kolom + validasi untuk satu PATCH | Memastikan hanya field yang diizinkan |
| `core/src/main/java/com/ppm/selat/core/domain/model/UserData.kt` | Domain contract | `ProfileUpdate` | Satu operasi edit profile |
| `core/src/main/java/com/ppm/selat/core/domain/repository/IAuthRepository.kt` | Domain API | Profile update gabungan dan recovery hint | Menyampaikan intent aplikasi |
| `core/src/main/java/com/ppm/selat/core/domain/usecase/AuthUseCase.kt`, `AuthInteractor.kt` | Domain API | Meneruskan operasi baru | Composition layer |
| `core/src/test/java/com/ppm/selat/core/data/SupabaseAuthPolicyTest.kt` | Unit tests | 6 tests untuk account lease, allowlist, invalid fields, recovery state | Regression policy |
| `app/src/main/java/com/ppm/selat/profile/ProfileViewModel.kt` | ViewModel | Meneruskan profile update gabungan dan recovery hint | State/UI flow |
| `app/src/main/java/com/ppm/selat/migration/SupabaseAccountActivity.kt` | UI/state | Simpan profile satu operasi, recovery-only UI, avatar retry | UX dan integrity |
| `app/src/main/AndroidManifest.xml` | UI config | `adjustResize` untuk shell | Keyboard behavior |
| `app/src/main/res/layout/activity_supabase_account.xml` | UI | Theme surface/overlay dan retry avatar | Light/dark readable shell |
| `app/src/main/res/values/themes.xml`, `values-night/themes.xml` | Theme | Overlay dengan teks kontras tombol | Kontras lokal shell |
| `docs/modernization/PHASE_4_1_AUTH_REMEDIATION_REPORT.md` | Documentation | Laporan fase ini | Evidence dan gate |
| `docs/modernization/PHASE_4_AUTH_PROFILE_MIGRATION_REPORT.md` | Documentation | Tautan follow-up | Mempertahankan historical report |

Tidak ada file generated, `local.properties`, database dump, token, atau credential yang sengaja ditambahkan.

## 18. Remaining Technical Debt

- **Sebelum Phase 5 sign-off:** jalankan CI Android + Supabase untuk commit ini; targeted post-remediation emulator checks; perluas repository-level fake-SDK tests untuk pending profile/avatar response; link recovery kedaluwarsa/reused belum diuji deterministik.
- **Phase 5–7:** profile field parity; broader auth gateway/repository behavior tests; concurrency tests untuk avatar CAS dan account switching; trusted server workflow untuk booking/payment.
- **Phase 8:** secure session/PKCE storage assessment berbasis Keystore; data retention/anonymization and account deletion policy; release signing/runtime matrix.
- **Phase 9:** evaluasi penghapusan Firebase legacy hanya setelah seluruh feature migration dan retention disetujui. Analytics/Crashlytics dipertahankan sesuai keputusan saat ini.

## 19. Acceptance Criteria Evaluation

| Kriteria | Status | Bukti / alasan |
|---|---|---|
| Android CI memvalidasi Firebase dan Supabase | NOT VERIFIED (GitHub) | Matrix lokal dua mode lulus; workflow baru belum ada run. |
| BuildConfig Boolean/String dan `local.properties` regression | PASSED | Kedua mode lulus pada copy proyek sementara. |
| Email confirmation aktif; signup tanpa session ditangani | PASSED (static) | Config dan API script memeriksa ketiadaan access token lalu verification. |
| Email verification memakai local mail test service | PASSED (isolated local) | Signup dan public email confirmation melalui Mailpit lokal. |
| Auth/Profile API integration | PASSED (isolated local) | 53 assertions mencakup signup, profile, recovery, password update, dan email change. |
| Storage API, 79 pgTAP, lint DB | PASSED (isolated local) | 18 Storage assertions, 79 pgTAP assertions, dan lint sukses. |
| Authentication transition/recovery consistent | PASSED (unit policy) | 6 policy/lease test lulus; repository-level fake SDK interleavings dan runtime SDK ordering belum diuji. |
| Cancellation diteruskan | PASSED (static) | Catch blocks eksplisit melempar cancellation; compile/unit lulus. |
| Account isolation/stale response suite | PASSED (unit policy + static) | Lease invalidation diuji untuk switch A→B, logout/relogin UID sama, dan duplicate events; repository memeriksa lease sebelum publish. Full SDK/network scheduling matrix remains unverified. |
| Atomic profile update dan ownership | PASSED (isolated local + static) | Satu PATCH di API script; ownership/RLS dan exact row diperiksa. |
| Avatar versioning, CAS, safe cleanup, retry | PASSED (static) | Strategi dipertahankan; failure/concurrency tests dan runtime belum tersedia. |
| Light/dark UI, input/keyboard/scroll | NOT VERIFIED | Resource/manifest compile belum menjadi bukti visual/emulator. |
| Account deletion safe procedure, RESTRICT | PASSED (static/documented) | Migration unchanged; langkah cleanup manual dicatat. |
| minSdk 26, Firebase legacy, Analytics/Crashlytics | PASSED (static) | Tidak diubah; Android CI baseline sebelumnya sukses. |
| No remote migration/cloud project/data deletion | PASSED | Tidak dilakukan. |
| No catalog/booking/payment implementation | PASSED | Phase 5 boundary dijaga. |
| Secure session storage risk documented | PASSED | Private SharedPreferences bukan encrypted; Phase 8 debt. |

## 20. User Actions Required

1. Setelah perubahan direview dan dipush sesuai proses pengguna, pastikan Android CI matrix dan Supabase Database CI benar-benar lulus. Tidak ada push/commit yang dibuat oleh Codex.
2. Jalankan targeted emulator checklist §15 dalam Local Supabase yang sudah berisi data. Jangan gunakan `supabase db reset` pada stack tersebut; workflow reset hanya berlaku pada disposable CI.
3. Periksa Light/Dark mode, keyboard/scroll/insets, recovery-only screen, dan avatar retry secara visual.
4. Keputusan FK CASCADE tidak dibutuhkan untuk fase ini; RESTRICT tetap aman. Tinjau lagi hanya saat kebijakan production account deletion dibahas.
5. Pertahankan `enable_confirmations = true`, `secure_email_change = true`, Mailpit lokal, minSdk 26, dan Firebase legacy configuration sampai keputusan fase berikutnya.

## 21. Recommendation for Phase 5

Katalog dapat mulai dimigrasikan setelah gate CI dan runtime di atas selesai. Urutan yang disarankan: manufacturers, cars, rental locations, car images/public Storage, query/search/filter, mapping domain, lalu integrasi Home screen. Gunakan schema/RLS aktif yang sudah ada; jangan membuka tabel unit fisik ke client. Booking engine, payment gateway, remote migration, dan data Firebase tidak termasuk Phase 5 ini.

## 22. Final Conclusion

**CONDITIONALLY READY FOR PHASE 5.** Remediation source dan workflow telah disiapkan, unit tests app/core pada konfigurasi Supabase lulus, syntax script lulus, dan bukti awal database CI menunjukkan schema/Storage/79 pgTAP berhasil sebelum perbaikan. Namun gate final belum terpenuhi karena GitHub CI pascaperubahan belum dijalankan dan runtime emulator pascaperubahan belum diverifikasi; isolated database/API suites serta local Android matrix telah lulus. Jangan mengambil status ini sebagai final Phase 5 sign-off sampai daftar §20 selesai.

Commit yang direkomendasikan:

`fix: harden Supabase authentication and complete Phase 4 validation`
