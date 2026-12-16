# Phase 4 — Authentication & User Profile Migration Report

Tanggal validasi: 16 Desember 2026
Branch: `main`
Kesimpulan: **`NOT READY FOR PHASE 5`**

## 1. Executive Summary

Supabase Kotlin 3.2.6, Ktor Android 3.3.1, Auth/PostgREST/Storage, client Koin, session restoration, auth/profile adapter, private avatar lifecycle, dan callback PKCE telah ditambahkan. Default build tetap memakai Firebase. Supabase dipilih secara eksplisit melalui `SUPABASE_AUTH_ENABLED=true`; build akan gagal dengan pesan konfigurasi yang jelas bila URL atau publishable key kosong. Supabase flow tidak melakukan fallback ke Firebase dan tidak menggunakan Firebase identity.

Keputusan pengguna diterapkan: `minSdk 26`, fresh start untuk akun Supabase baru, serta Local Supabase sebagai satu-satunya target Phase 4. Tidak ada pengguna/password/PIN Firebase yang diimpor. Firebase Analytics, Crashlytics, serta Firebase-backed catalog/booking/payment tetap berada di legacy environment. Supabase shell hanya menawarkan account/profile actions.

Build dan lint debug/release serta Android JVM tests berhasil untuk konfigurasi legacy dan Supabase opt-in. Auth/Profile API tests baru, migrasi SQL baru, dan Storage API suite tidak dijalankan karena Docker dan Supabase CLI tidak tersedia. Tidak ada emulator/perangkat, maka runtime authentication, email, callback, Storage, dan session behavior belum terbukti. Tidak ada remote deployment atau remote CI run atas perubahan ini.

## 2. Repository Baseline

- Branch `main`; baseline HEAD `37373e36f971ed6e32c01aa597775dedc71cee8f` (remediation Phase 3).
- Worktree bersih sebelum perubahan Phase 4; perubahan yang ada sekarang berasal dari pengerjaan ini.
- Referensi: Phase 1 `5b72c357818f94b7a08deb18328bb225723f40d0`, Phase 2B `58074fa5c3e2f8a780883090c21b1871ada368b5`, Phase 3 `1a8af167f6e378a5c6520fe0f2edc8e3e12da67e`, remediation `37373e36f971ed6e32c01aa597775dedc71cee8f`.
- Membaca laporan Phase 2A/2B/3 dan seluruh dokumen database, migration, RLS, Storage, seed, tests, config, script, dan workflow yang diminta.
- Baseline CI Phase 3 pada HEAD awal sukses: Android run `49696676001`; Supabase Database run `49696676051`. Keduanya historis, bukan bukti CI untuk perubahan Phase 4.
- Firebase sebelumnya menjadi backend aktif. Auth contract menggabungkan auth/profile/PIN/login history; password login/register diubah AES sebelum Firebase, registration meminta PIN, session observation Firebase hanya pemeriksaan satu kali, dan profile cache SharedPreferences belum memiliki boundary Supabase.

## 3. User Decisions & Environment

| Keputusan | Hasil |
|---|---|
| Minimum SDK | Disetujui API 26; `app` dan `core` dinaikkan ke 26. |
| Strategi akun | Fresh start akun Supabase. Firebase user, password, serta PIN tidak diimpor. |
| Environment | Local Supabase saja untuk Phase 4; tidak membuat Cloud project. |
| URL/key lokal | Tidak tersedia dalam konfigurasi repository yang dapat dipakai untuk menjalankan app. Nilai tidak diminta melalui chat dan tidak ditampilkan. |
| Email confirmation/SMTP | Belum dikonfigurasi/diuji pada local stack. Supabase local config menerima callback Selat; actual mail flow belum diverifikasi. |
| Remote settings/migration | Tidak dilakukan. `db push`, Cloud Auth settings, remote redirect allowlist, SMTP, dan deployment tidak disentuh. |
| Keputusan tersisa | Tidak ada keputusan produk baru yang menghalangi compile. Local stack dan credentials lokal nonproduction perlu disediakan untuk menutup integration/runtime proof. |

## 4. SDK & Dependency Changes

| Komponen | Sebelum | Sesudah | Alasan | Risiko |
|---|---|---|---|---|
| Minimum SDK | 21 | 26 pada `app` dan `core` | Persetujuan pengguna dan baseline SDK Android requirement | API 26 runtime belum diuji. |
| Supabase Kotlin | Belum ada | 3.2.6 BOM/Auth/PostgREST/Storage | Versi stable yang kompatibel dengan Kotlin 2.2.21 pada dependency metadata yang diperiksa | SDK runtime belum diuji ke local backend. |
| Ktor | Belum ada | 3.3.1 Android engine | Engine Android yang kompatibel; Retrofit/OkHttp region API tetap | Konektivitas emulator/perangkat belum diuji. |
| Kotlin Serialization | Sudah digunakan | Digunakan untuk DTO PostgREST | Transport DTO Supabase | API serialization aktual belum diintegrasikan. |
| Desugaring | Belum ada | `desugar_jdk_libs` 2.1.5 | Runtime API compatibility dan SDK dependencies | Build membuktikan compile/manifest compatibility, bukan seluruh runtime behavior. |
| Firebase BoM/Koin | 32.8.1 / 3.2.2 | Tidak berubah | Menjaga legacy compatibility | Firebase legacy tetap menjadi dependency. |
| Retrofit/OkHttp | Retrofit 2.11.0 / OkHttp 4.12.0 | Tidak berubah | Region API tetap menggunakan stack semula | Tidak ada regresi yang terlihat di build. |

Dependency graph debug berhasil; Kotlin stdlib terpilih 2.2.21 dan OkHttp 4.12.0. Tidak memakai dynamic dependency version.

## 5. Authentication Architecture

Sebelum:

```text
UI/ViewModels -> AuthUseCase -> IAuthRepository -> AuthRepository -> Firebase Auth/Firestore/Storage
                                              -> SharedPreferences profile cache
```

Sesudah:

```text
Default build                         Supabase opt-in build
UI -> AuthUseCase                     UI -> AuthUseCase
       -> IAuthRepository                    -> IAuthRepository
       -> Firebase AuthRepository            -> SupabaseAuthRepository
          -> Firebase Auth/Firestore/Storage    -> Supabase Auth/PostgREST/Storage
```

Supabase adapter berada di `core` data layer. Domain contract hanya memakai domain state, model, Flow, dan `Resource`; domain tidak mengimpor Supabase SDK. Koin membuat client singleton lazily. `AuthenticationState` membedakan Initializing, Unauthenticated, AwaitingEmailVerification, PasswordRecovery, Authenticated, dan SessionError; access/refresh token tidak masuk ke domain state.

`IAuthRepository` masih membawa tanggung jawab profile serta fungsi PIN/history legacy demi kompatibilitas consumer yang belum dimigrasikan. Supabase implementation menolak PIN/history secara eksplisit. Pemisahan `IProfileRepository` belum dilakukan; ini debt arsitektur yang perlu diputuskan saat profile consumer dipindah penuh.

## 6. Firebase Transition Strategy

Provider aktif dipilih saat build menggunakan `SUPABASE_AUTH_ENABLED` dari Gradle property, environment, atau `local.properties`. Default `false` mempertahankan Firebase. Saat `true`, repository hanya membuat Supabase client; bila URL/key tidak ada, Gradle berhenti dengan error konfigurasi. Tidak ada silent fallback atau identity linking.

Supabase login/registrasi masuk ke migration account screen yang hanya menyediakan profile, email/password actions, avatar, dan logout. Katalog, pencarian, availability, booking, transaksi, payment methods, invoice, PIN, dan login history tidak dinavigasikan dari layar ini karena masih membutuhkan Firebase identity. Firebase Security Rules dan RLS tidak dilonggarkan. Firebase dependencies tidak dihapus.

Ini isolasi provider melalui konfigurasi build, bukan product flavor. Perangkat yang mengganti build tetap dapat menyimpan Firebase session lama di Firebase SDK, tetapi Supabase repository tidak membaca session itu. Tidak ada Firebase UID yang dipetakan ke Supabase UUID.

## 7. Authentication Implementation

- **Registration:** email/password dan full name dikirim melalui SDK; password tidak di-AES untuk Supabase dan tidak disimpan aplikasi. Dialog PIN dilewati khusus Supabase. Jika belum ada session, state menjadi AwaitingEmailVerification dan UI meminta pengguna memeriksa email.
- **Profile bootstrap:** forward migration membuat trigger mengisi bounded `full_name` dari `raw_user_meta_data` saat profile dibuat. Metadata hanya data tampilan, bukan otorisasi. Trigger tetap membuat profile kosong jika metadata kosong/tidak valid.
- **Login:** Supabase email/password; input password tidak di-trim atau disimpan. Invalid credential, email belum diverifikasi, rate limit, network, timeout, validation, dan error umum dipetakan ke pesan domain/UI yang aman.
- **Email verification:** callback PKCE menggunakan SDK `exchangeCodeForSession`, hanya menerima `com.ppm.selat://auth-callback` dengan scheme/host/path tervalidasi. Local Supabase redirect allowlist ditambah. Callback error/expired ditangani dengan pesan generik.
- **Password recovery/update:** Auth API `resetPasswordForEmail` memakai SDK default redirect. Account screen menerima password baru dan konfirmasi, lalu memakai `updateUser`. Password recovery/callback belum teruji dengan mail service.
- **Email change:** melalui Supabase Auth; profile tidak menyimpan email. `email` UI menampilkan email identity aktif dan `newEmail` sebagai pending confirmation jika SDK menyediakannya. Confirmation requirement/re-auth belum diuji.
- **Repeated submission:** tombol login/register/profile/password/email/avatar dinonaktifkan selama operasi yang relevan.

Redirect custom scheme sesuai untuk local development dan dibatasi scheme/host/path. Custom scheme berisiko diintersep aplikasi lain; production perlu HTTPS verified App Links serta allowlist dashboard, dan belum disiapkan.

## 8. Session Management

SDK `sessionStatus` dipetakan reaktif. `awaitInitialization` dipakai sebelum login menyimpulkan session; Splash menunggu state selain Initializing. Session SDK melakukan auto-load dan auto-refresh. Refresh failure yang dapat bersifat sementara tidak otomatis menghapus identity; status NotAuthenticated membersihkan state. Sign-out menggunakan SDK local sign-out, membersihkan in-memory profile, dan tidak diklaim sebagai global token revocation.

SDK `SettingsSessionManager` menyimpan session pada preference privat `SUPABASE_SESSION`, dengan backup/cloud/device-transfer dikecualikan. Tidak ada token logging, Intent extras, atau Analytics parameter yang ditambahkan. Storage session mengikuti SDK; tidak ada custom refresh loop atau hardcoded AES key. Pengujian restart, revoked refresh token, background/foreground, dan concurrent SDK refresh belum dijalankan.

## 9. Profile Migration

DTO PostgREST terpisah dari domain dan mencakup schema aktual: UUID, full name, phone, avatar path, birth date/place, occupation, address. Email berasal dari Auth identity. Cache Supabase bersifat in-memory dan selalu dimiliki user ID aktif; cache SharedPreferences legacy tidak digunakan sebagai bukti auth atau sumber profile Supabase.

Query profile membatasi `id` ke user aktif dan tetap mengandalkan RLS. Update menggunakan daftar kolom yang diizinkan; tidak mengirim mutable `id`, email, roles, atau timestamps. Hasil update harus mengembalikan tepat satu row. Birth place/date dipetakan terpisah dan disimpan sebagai PostgreSQL DATE.

Jika profile gagal diambil setelah auth berhasil, session tetap authenticated dengan profile minimal; tersedia aksi retry. Client tidak membuat row/profile baru dengan INSERT policy. Trigger failure tetap membutuhkan diagnosis/trusted recovery; tidak ada client-side ownership bypass.

## 10. Avatar Migration

Bucket `avatars` private dipakai melalui authenticated download. Upload menerima Photo Picker content URI tanpa storage permission luas, memeriksa MIME JPEG/PNG/WebP dan input maksimum 10 MiB, decode/compress WebP pada IO dispatcher, membatasi hasil 2 MiB, dan menghapus EXIF dengan re-encode bitmap.

Path baru `{user_id}/{uuid}.webp`, `upsert=false`. Profile reference diubah dengan compare-and-set terhadap `avatar_path` lama (termasuk null), lalu avatar lama dihapus best-effort hanya setelah update sukses. Timeout melakukan reconciliation sebelum menghapus object baru. Update yang kalah concurrency dibatalkan, object baru yang tidak direferensikan dibersihkan best-effort. Download memakai `downloadAuthenticated`, memverifikasi prefix owner, dan UI tidak memakai public URL/signed URL permanen. Account change mengosongkan avatar UI dan profile berada di memori per owner.

Keterbatasan: tidak ada tombol remove avatar, cleanup orphan lintas perangkat terjadwal, atau instrumentation concurrency tests. Android image/decode/storage runtime dan API object authorization belum terbukti lokal.

## 11. Legacy Security Remediation

AES tetap berada pada jalur Firebase legacy untuk kompatibilitas, namun Login/Register ViewModel memilih password mentah untuk Supabase. PIN tidak diminta/ditulis dalam Supabase signup; Supabase adapter menolak get/set PIN. Login history legacy tidak dibaca dari Supabase. Tidak ada tabel PIN/login_history baru.

Firebase PIN masih memakai mekanisme legacy pada build default; itu residual risk yang sengaja tidak diputus karena fitur Firebase belum dimigrasikan. Client PIN bukan otorisasi pembayaran; payment authorization tetap di luar Phase 4. Firebase email-change risk lama belum dikontraksi pada legacy flow.

## 12. Database Adjustments

Migration baru `20261216000200_initialize_profile_display_name.sql` mengganti trigger function secara forward-only dan tidak mengedit migration Phase 3. Tidak ada perubahan tabel, grants, RLS, bucket, constraint avatar, atau Storage protection. Test `profile_auth_trigger_test.sql` menambahkan 2 pgTAP assertions; suite Phase 3 77 assertion dipertahankan, sehingga total yang diharapkan 79. Migration/pgTAP/lint belum dijalankan pada local stack.

## 13. Error Handling

Provider exceptions dipetakan pada data boundary ke domain `AppError`. Cancellation diteruskan. Timeout dibedakan dari invalid credential; profile-missing dibedakan dari auth failure; raw backend payload/token tidak diteruskan ke UI. Error storage umum masih dapat jatuh ke `Unknown`; tidak semua provider error mempunyai kategori terpisah.

## 14. UI & Navigation Changes

Splash kini menggunakan auth state reaktif dan menahan navigasi saat session masih initializing. Legacy route tetap menuju Home; Supabase route menuju account shell. Login/Register memilih route sesuai konfigurasi build, Register menampilkan verifikasi email bila session belum ada. Screen baru tetap XML/ViewBinding.

Account shell membatasi fitur Firebase-bound, mengizinkan retry profile, edit nama/telepon, email change, password update, pemilihan/upload avatar, dan logout. Komponen callback dinonaktifkan pada build Firebase; build Supabase memeriksa auth state sebelum membuka shell, dan hasil download avatar lama diabaikan setelah owner/path berubah. `ChangePasswordActivity` legacy tetap memakai reset email; Supabase password update tersedia pada shell. Custom callback menangani cold/warm intent melalui Activity. Runtime/back-stack, malformed/expired callback, keyboard/IME, dan account switching belum diuji pada perangkat.

## 15. Automated Testing

| Test Suite | Total | Passed | Failed | Scope |
|---|---:|---:|---:|---|
| Android app JVM | 1 | 1 | 0 | Existing test. |
| Android core JVM | 22 | 22 | 0 | 16 existing + 6 Supabase URL/key config tests. |
| pgTAP | 79 expected | NOT VERIFIED | NOT VERIFIED | 77 existing + 2 trigger assertions; local Supabase unavailable. |
| Storage API | Existing suite | NOT VERIFIED | NOT VERIFIED | Existing `scripts/test_supabase_storage.py` unchanged; local Supabase unavailable. |
| Auth/Profile API | 23 assertions authored | NOT VERIFIED | NOT VERIFIED | Signup/login, RLS ownership, profile update, invalid password, password update. |
| Auth/Profile repository/ViewModel | No new dedicated suite | NOT VERIFIED | NOT VERIFIED | SDK boundary not unit-tested; flow runtime unverified. |

Python AST syntax untuk kedua API script dan YAML syntax untuk workflow berhasil divalidasi secara lokal. Parser syntax bukan bukti API behavior atau validasi semantik GitHub Actions.

## 16. Continuous Integration

Android workflow tidak diubah. Supabase Database CI diberi trigger path dan step Auth/Profile API suite setelah migration/seed, lint, pgTAP, dan Storage API tests. Test fixture menggunakan privileged key hanya untuk fixture cleanup; request sebagai user menggunakan anon key + JWT. Script menolak endpoint non-loopback.

Tidak ada remote GitHub Actions run setelah perubahan lokal karena tidak ada push/dispatch. Run Phase 3 `49696676001` dan `49696676051` hanya menjadi baseline historis. Tidak ada CI yang menggunakan production project/email.

## 17. Build & Validation Results

| Command | Status | Result | Notes |
|---|---|---|---|
| `./gradlew clean` | PASSED | Bersih | Dijalankan sebelum matrix. |
| Legacy `:app:assembleDebug :app:assembleRelease` | PASSED | Kedua APK variants terbangun | Default `SUPABASE_AUTH_ENABLED=false`. |
| Legacy `:app:testDebugUnitTest :core:testDebugUnitTest` | PASSED | 1/1 dan 22/22 | Tidak ada failed test. |
| Legacy `:app:lintDebug :core:lintDebug` | PASSED | Kedua lint sukses | Ada warning deprecated/existing; tidak ada lint error. |
| Supabase opt-in assemble debug/release | PASSED | Kedua variants terbangun | Menggunakan URL/key dummy build-only; tidak ada request jaringan. |
| Supabase opt-in tests/lint | PASSED | 1/1 dan 22/22; lint sukses | BuildConfig flag bernilai true untuk app/core. |
| `:app/:core:dependencies --configuration debugRuntimeClasspath` | PASSED | Dependency graph resolved | Kotlin 2.2.21, OkHttp 4.12.0. |
| Python API script syntax | PASSED | AST parse sukses | Tidak menjalankan endpoint. |
| Supabase CI workflow YAML syntax | PASSED | Ruby YAML parser | Bukan remote Actions validation. |
| Supabase `db reset`, lint, pgTAP, API suites | BLOCKED | Tidak dijalankan | Docker dan Supabase CLI tidak ditemukan. |
| Android runtime smoke | NOT VERIFIED | Tidak ada device/emulator pada `adb devices -l` | API 26+, Auth, callback, Storage, background/foreground. |
| GitHub CI setelah perubahan | NOT VERIFIED | Belum ada run | Tidak push/dispatch. |
| Remote deployment | NOT APPLICABLE | Tidak dilakukan | Tidak ada Cloud project atau migrasi remote. |

## 18. Security Assessment

Tidak ada service-role/secret/database credential pada source Android; publishable key berasal dari local properties/Gradle/environment dan bukan authorization. Client menolak secret/service-role formats, HTTPS wajib untuk remote release runtime, dan cleartext lokal hanya di debug untuk loopback/emulator host. Supabase RLS tetap authority untuk profiles/avatars.

Session/profil Supabase tidak dicatat. Avatar private tidak menggunakan public URL. Firebase Analytics/Crashlytics dependencies dipertahankan tanpa token/profile parameter baru. App ID/namespace tidak berubah.

Risiko yang tersisa: belum ada runtime/API security proof, custom scheme development callback dapat diintersep, session preference mengikuti storage SDK dan bukan tambahan Keystore encryption, trigger/missing-profile recovery belum diuji, dan Firebase legacy AES/PIN tetap ada pada mode legacy.

## 19. Changed Files

| File | Change Type | Description | Reason |
|---|---|---|---|
| `gradle/libs.versions.toml`, `app/build.gradle`, `core/build.gradle` | Modified | SDK/Ktor/desugaring pins, minSdk 26, build config | Supabase integration & approved SDK floor. |
| `core/.../SupabaseClientProvider.kt`, `core/.../CoreModule.kt`, `app/.../AppModule.kt`, `app/.../MyApplication.kt` | Modified/New | Client configuration, lazy singleton, Koin/provider selection | Infrastructure boundary. |
| `core/.../SupabaseAuthRepository.kt` | New | Auth/session/profile/Storage adapter | Supabase provider implementation. |
| `core/.../IAuthRepository.kt`, `AuthUseCase.kt`, `AuthInteractor.kt`, `AuthenticationState.kt`, `AppError.kt`, `UserData.kt` | Modified/New | Reactive domain states/operations/profile mapping | Domain contract and error mapping. |
| `core/.../AuthRepository.kt`, `AuthDataSource.kt`, `UserLocalDataSource.kt` | Modified | Legacy reactive state, password update, profile cache compatibility | Preserve Firebase mode. |
| `app/.../Login*`, `Register*`, `Splash*`, `ProfileViewModel.kt` | Modified | Explicit mode routing, raw Supabase password, session gate, profile actions | Supabase auth UI. |
| `app/.../SupabaseAccountActivity.kt`, `activity_supabase_account.xml` | New | Isolated account/profile shell | Block Firebase-only features under Supabase identity. |
| `app/.../AndroidManifest.xml`, `app/src/debug/**`, `app/src/main/res/xml/*backup*`, `dialog_finish_register.xml` | Modified/New | PKCE callback, debug local HTTP, session backup exclusions, verification UI | Callback/config/security. |
| `supabase/config.toml`, `supabase/migrations/20261216000200_initialize_profile_display_name.sql`, `supabase/tests/profile_auth_trigger_test.sql` | Modified/New | Local redirect and safe profile-name bootstrap + tests | Email confirmation/profile initialization. |
| `scripts/test_supabase_auth_profile.py`, `.github/workflows/supabase-ci.yml` | New/Modified | Loopback-only Auth/Profile API checks in local CI | Regression coverage. |
| `core/src/test/.../SupabaseClientProviderTest.kt` | New | 6 URL/key validation tests | Configuration safety. |
| `docs/modernization/PHASE_4_AUTH_PROFILE_MIGRATION_REPORT.md` | Modified | This report | Phase evidence and readiness. |

## 20. Regression Assessment

Terbukti: legacy default dan Supabase opt-in sama-sama compile/assemble debug/release, JVM test dan lint berhasil; module/App ID/namespace, Kotlin/XML/ViewBinding, Koin, Retrofit region API, Firebase Analytics/Crashlytics dependencies tetap ada. Domain import boundary diuji melalui existing `DomainBoundaryTest` di core suite.

Belum terbukti: live Supabase Auth, RLS profile operations via Kotlin client, email delivery/confirmation, recovery/email-change callback, password change policy, private Storage, image picker/encoding on device, session refresh/restoration, account switching, legacy Firebase runtime, serta API 26 device behavior. Tidak ada klaim runtime success dari hasil compile.

## 21. Deferred Technical Debt

- **Phase 5:** catalog/location/image metadata migration dan Firebase catalog boundary.
- **Phase 6:** inventory/availability behavior dan server-side availability authority.
- **Phase 7:** transactional booking/payment authorization; PIN tidak menjadi payment proof.
- **Phase 8:** trusted login auditing, account deletion/data retention, identity/security hardening.
- **Phase 9:** removal Firebase Auth/Firestore/Storage legacy dependencies/data setelah seluruh consumers/data migration disetujui.
- **Phase 4 follow-up:** dedicated repository/ViewModel/auth-state/avatar tests; local API/pgTAP/Storage execution; Android runtime; verified production App Links/SMTP; profile repository split; missing-profile recovery; orphan avatar cleanup; legacy AES/PIN retirement.

## 22. User Actions Required

- Jalankan local Supabase dengan Docker dan Supabase CLI; tidak perlu membuat Cloud project.
- Isi `SUPABASE_URL` dan `SUPABASE_PUBLISHABLE_KEY` pada `local.properties` atau environment lokal nonproduction; jangan kirim nilainya di chat. Aktifkan mode dengan `SUPABASE_AUTH_ENABLED=true`.
- Gunakan Android Emulator endpoint `http://10.0.2.2:54321` untuk debug local stack; physical device memerlukan host LAN yang dapat dijangkau dan debug network policy yang ditinjau.
- Verifikasi local email confirmation/Inbucket, `com.ppm.selat://auth-callback`, dan password recovery flow.
- Jalankan local database reset/lint/pgTAP/Storage/Auth-Profile integration tests.
- Sebelum production, pilih domain HTTPS verified App Links, allowlist redirect Supabase, email confirmation/recovery policy, dan SMTP. Perubahan remote memerlukan approval dan tidak termasuk pekerjaan ini.
- Lakukan runtime smoke pada API 26 dan target Android terbaru.
- Fresh start telah disetujui; jika nanti ditemukan data aktif wajib dipertahankan, hentikan cutover dan rancang identity mapping/password reset terpisah sebelum menggunakan akun tersebut.

## 23. Acceptance Criteria Evaluation

| Criteria | Status | Evidence |
|---|---|---|
| minSdk 26 disetujui/dipakai | PASSED | User decision dan app/core Gradle. |
| Supabase/Ktor dependency kompatibel | PASSED | Compile dua mode dan dependency graph; runtime belum diuji. |
| Supabase client/Koin | PASSED | Lazy singleton pada core data/network. |
| Config aman, tidak ada service key, HTTPS remote | PASSED | Build config source + provider validation tests; local URL runtime belum diuji. |
| Domain bebas Supabase SDK | PASSED | Existing domain boundary test lulus. |
| Auth signup/login/email verification | CONDITIONALLY READY | Adapter/UI/callback dibuat; API/email runtime NOT VERIFIED. |
| Password recovery/update/email change | CONDITIONALLY READY | SDK methods/UI/callback tersedia; policy and actual email NOT VERIFIED. |
| Reactive session restore/refresh/logout | CONDITIONALLY READY | SDK state/session manager digunakan; device lifecycle NOT VERIFIED. |
| Profile retrieve/update/owner fields | CONDITIONALLY READY | DTO/query/column allowlist/CAS code; local RLS API suite NOT VERIFIED. |
| Missing profile recovery | BLOCKED | Retry tersedia, trusted repair tidak dibuat. |
| Private avatar upload/download/version/concurrency | CONDITIONALLY READY | Authenticated bucket, WebP path, conditional reference; Storage/runtime tests NOT VERIFIED. |
| AES tidak dipakai Supabase; PIN/history terisolasi | PASSED (static) | Build mode branch dan fail-closed adapter; legacy tetap ada. |
| Firebase/Supabase identity terpisah | PASSED (static) | Build-time provider switch, no fallback, Supabase account shell. |
| Existing Android tests/build/lint | PASSED | Legacy dan opt-in matrix. |
| New Auth/Profile API integration | NOT VERIFIED | 23 assertions authored, local stack absent. |
| Existing DB/Storage tests and new pgTAP | NOT VERIFIED | CLI/Docker absent; expected 79 pgTAP assertions. |
| Android CI / Supabase CI after changes | NOT VERIFIED | No remote run on local diff. |
| Runtime smoke | NOT VERIFIED | No emulator/device. |
| No catalog/booking/payment migration | PASSED | Tidak ada perubahan backend feature tersebut. |

## 24. Recommendation for Phase 5

Jangan mulai Phase 5 sampai Auth/Profile API suite, local RLS/Storage tests, callback/session flows, serta runtime smoke lokal berhasil. Setelah itu Phase 5 dapat memigrasikan manufacturer, kendaraan, lokasi rental, metadata gambar, public `car-images` Storage, DTO/domain mapping, search/filter, catalog authorization, dan tampilan availability tanpa mengubah booking engine/payment. Tambahkan regresi catalog dan pastikan Firebase-backed catalog tetap hanya dapat dipakai oleh legacy identity.

## 25. Final Conclusion

**`NOT READY FOR PHASE 5`.** Fondasi Android, SDK, migration adapter, profile/avatar flows, dan CI automation sudah ada serta build/test/lint Android lulus. Auth/Profile belum dibuktikan terhadap local Supabase atau runtime Android, migration trigger/pgTAP belum berjalan, dan callback/email/storage behavior belum diuji. Phase 4 baru dapat dinyatakan siap setelah bukti local integration dan perangkat tersedia.

Rekomendasi Conventional Commit saat pengguna melakukan commit:

`feat: migrate authentication and user profiles to Supabase`

## Phase 4.1 reference

Phase 4.1 follow-up remediation and current acceptance evidence are recorded in [PHASE_4_1_AUTH_REMEDIATION_REPORT.md](PHASE_4_1_AUTH_REMEDIATION_REPORT.md). The implementation record above remains historical and its prior CI/API results are not replaced by the new status.
