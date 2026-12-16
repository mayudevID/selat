# Phase 3 — Supabase Foundation & Database Design

Tanggal: 16 Desember 2026  
Repository: Selat, branch `main`  
Commit awal: `58074fa5c3e2f8a780883090c21b1871ada368b5`

## 1. Executive Summary

Fondasi migration Supabase lokal telah dibuat: delapan tabel relational, constraints termasuk booking overlap GiST, RLS dan grants least privilege, dua storage buckets, seed deterministik, empat suite pgTAP, workflow CI database, serta dokumentasi desain, dictionary, authorization, storage dan Firebase mapping. Firebase tetap aktif; Android tidak diubah dan tidak ada remote database/Firebase yang disentuh.

Baseline Android lulus, begitu pula workflow Android Phase 2B yang dirujuk pengguna. Supabase CLI, Docker dan PostgreSQL client/server tidak tersedia pada host ini. Karena itu file migration, seed, policy dan test **belum dieksekusi**. Android Supabase SDK tidak ditambahkan: proyek mempertahankan minSdk 21, sedangkan assessment Phase 2A mencatat SDK Android Supabase memerlukan API 26 atau bukti desugaring/runtime yang belum ada. Keputusan kenaikan minSdk memerlukan persetujuan eksplisit.

**Kesimpulan: CONDITIONALLY READY FOR PHASE 4.** Dasar desain dan test ada, tetapi SQL execution/RLS runtime dan keputusan kompatibilitas Android harus diselesaikan sebelum integrasi Auth nyata.

## 2. Repository Baseline

| Item | Hasil |
|---|---|
| Branch / HEAD | `main` / `58074fa5c3e2f8a780883090c21b1871ada368b5` |
| Working tree sebelum pekerjaan | Bersih |
| Phase 2A / 2B reports | Dibaca; Phase 2B adalah commit awal aktif |
| Modul / minSdk | `app`, `core` / API 21 |
| GitHub Actions terbaru | Run 49557721022, Android CI, HEAD Phase 2B, completed `success`; query workflow terbaru menunjukkan run ini masih yang terbaru |
| Remote Firebase / Supabase | Tidak diubah; Supabase belum di-link |

Baseline yang diminta (`./gradlew --version`, app debug assemble/test, core test, app/core lint) seluruhnya berhasil. Detail ada di bagian 18. Hasil run remote yang tersedia adalah workflow referensi yang ditentukan pengguna; tidak menyimpulkan status workflow yang belum dipicu untuk perubahan lokal ini.

## 3. Firebase Data Assessment

Audit berdasarkan source aktual, bukan Console/export. Field yang source tulis/baca:

| Firebase path | Field terlihat | Target relational / transformasi |
|---|---|---|
| `users/{uid}` | `name,email,photoUrl,phone,pdob,job,address` | `profiles`; UID dipetakan ke Auth UUID; email tidak diduplikasi; `pdob` masih string gabungan yang perlu parsing; URL foto diganti object path |
| `PIN/{uid}` | `PIN` | Tidak dimigrasikan; rahasia legacy |
| `history_login/{uid}` | timestamp millisecond menjadi map key -> `[lastLogin,deviceData]` | Tidak masuk schema awal; nested map dan key timestamp-string perlu keputusan audit/retensi |
| `cars/{carId}` | `manufacturer,brand,type,price,spec.a/b/c,rating,yearProduction,available,location,latLng,carImage.primaryPhoto/sidePhoto` | `manufacturers,cars,car_units,rental_locations,car_images`; stok counter tidak dibawa sebagai availability; spesifikasi dan nominal perlu validasi |
| `order/{uid}` | map bersarang berdasar ID: `id,carId,brand,manufacturer,dateOrder,paymentTypeName,price,rentDays,paymentNumber` | `bookings` dan mungkin `payments` setelah rekonsiliasi; tanggal string dan semantik payment belum tepercaya |
| `payment_method/{uid}/PAYMENT_METHOD/{id}` | `id,number,type,value,name` | Bukan tabel payments; `value` dipakai seperti saldo simulasi di kode dan tidak menjadi wallet |
| Storage | `profilePicture/{uid}.png`; URL foto kendaraan dari dokumen | `avatars` private, `car-images` public; transfer butuh validasi ownership/lisensi |

Detail mapping dan pilihan migrasi ada di [FIREBASE_MIGRATION_STRATEGY.md](../database/FIREBASE_MIGRATION_STRATEGY.md). Tidak ada klaim tentang data atau akun aktual.

## 4. Supabase Environment

| Komponen | Hasil |
|---|---|
| Supabase CLI | Tidak terpasang; GitHub release API menunjukkan stable `v3.6.0` saat inspeksi |
| Docker | Tidak terpasang; `docker info` tidak dapat dijalankan |
| PostgreSQL client/server | `psql`/`pg_isready` tidak tersedia |
| Supabase local | Tidak berjalan; migration reset/lint/test `BLOCKED` |
| Supabase Cloud | Tidak ada project teridentifikasi/linked; tidak dibuat dan tidak disentuh |
| Config | `supabase/config.toml`, local project ID saja, Postgres major 17, seed lokal aktif |

Untuk local development, pasang Supabase CLI dan Docker-compatible runtime sesuai dokumentasi resmi, lalu jalankan `supabase start`, `supabase db reset`, `supabase db lint --local`, `supabase test db`. Reset hanya ditujukan ke stack lokal yang dapat dibuang. Android Emulator memakai `10.0.2.2` untuk port host; device fisik memakai alamat host LAN. URL cloud harus HTTPS. Local HTTP tidak boleh dibuka global pada release.

Referensi resmi: [Supabase CLI local development](https://supabase.com/docs/guides/cli/local-development), [database migrations](https://supabase.com/docs/guides/deployment/database-migrations), [RLS](https://supabase.com/docs/guides/database/postgres/row-level-security), [Storage access control](https://supabase.com/docs/guides/storage/security/access-control), [Kotlin SDK install](https://supabase.com/docs/reference/kotlin/installing), dan [Android core library desugaring](https://developer.android.com/studio/write/java8-support).

Belum ada URL/key Android. Ketika client ditambahkan kelak, gunakan `SUPABASE_URL` dan `SUPABASE_PUBLISHABLE_KEY` lewat local properties/environment/CI variables. Publishable key boleh ada di client dengan RLS; service role/secret/database password/PAT tidak boleh. Nilai tersebut bukan pengganti authorization. Jangan mengirim secret lewat chat.

## 5. PostgreSQL Database Architecture

Tabel dibuat: `profiles`, `manufacturers`, `rental_locations`, `cars`, `car_units`, `car_images`, `bookings`, `payments`. ERD dan alasan relasi ada di [DATABASE_DESIGN.md](../database/DATABASE_DESIGN.md); kolom dan classification di [DATA_DICTIONARY.md](../database/DATA_DICTIONARY.md).

Relasi: `auth.users 1:1 profiles`; manufacturers 1:N cars; cars 1:N units/images; locations 1:N units; profile 1:N bookings; unit 1:N booking; booking 1:N payment attempts. Semua FK memilih `ON DELETE RESTRICT`; tidak ada cascade transaksi. Katalog memisahkan model dari unit fisik. Nominal memakai bigint rupiah. Rating tidak ditambah karena belum jelas sebagai sumber data bisnis. Tidak dibuat login history, audit log, roles, booking status history, payment events atau booking documents pada fase ini.

## 6. Database Constraints & Indexes

PK UUID dan FK; unique name/slug, booking number, unit code, registration bila diketahui, object path, provider transaction ID, serta idempotency key per user. Checks menjaga harga/jumlah nonnegative, status, durasi, periode rental, currency IDR, total konsisten, koordinat finite/range/pair, seating capacity, tahun, dan nilai spesifikasi. Satu primary image per car memakai partial unique index.

GiST exclusion constraint memakai `btree_gist`, `car_unit_id =` dan `tstzrange(pickup_at,return_at,'[)') &&`. Index juga mencakup foreign key/query utama, owner booking, booking expiration partial, dan payment history. Tidak ada klaim `EXPLAIN ANALYZE` atau performa karena database lokal belum tersedia.

## 7. Booking Availability Foundation

Availability tidak memakai stock counter. Booking mengacu ke unit fisik. Periode half-open mengizinkan booking berikutnya mulai tepat saat booking lama berakhir; tidak ditambahkan buffer. Status aktif untuk exclusion: pending payment, confirmed, in progress. Cancelled/expired tidak menahan periode. Pending lewat `expires_at` tetap menghalangi sampai trusted operation mentransisikan status; scheduler dan booking engine ada di Phase 6.

Harga/durasi disimpan sebagai snapshot; kalkulasi hari harus dibuat server-side kemudian dan kebijakan kalender belum diputuskan. Idempotency key unik per user. Direct client writes ke booking dan payment tidak mendapat grant; implementasi booking RPC tidak dilakukan.

## 8. Row Level Security

RLS aktif pada semua tabel aplikasi. `anon`/`authenticated` mendapat katalog read saja melalui policy active/published. `car_units` tidak memiliki grant atau policy client. Profile dimiliki `auth.uid()` dan UPDATE dibatasi column-level grant. Booking hanya SELECT own; payment SELECT lewat booking owner. Client tidak dapat membuat/mengubah status/amount/ownership booking/payment.

Authorization matrix dan test reference ada di [RLS_POLICY_MATRIX.md](../database/RLS_POLICY_MATRIX.md). Trigger profile `SECURITY DEFINER` memiliki search_path kosong, object fully qualified, metadata optional diabaikan, dan execute dicabut dari client. Fungsi updated-at invoker. Tidak ada role admin berbasis email atau metadata. Security belum mendapat bukti runtime sampai pgTAP dijalankan.

## 9. Storage Design

Migration membuat `car-images` public, limit 5 MiB, dan `avatars` private, limit 2 MiB; keduanya hanya JPEG/PNG/WebP. Avatar policy membatasi semua operasi ke folder user sendiri. Katalog hanya read; write client ditolak. Booking documents belum dibuat. Path avatar versioned dan profile menyimpan path relatif bucket.

Bucket public berarti file katalog dapat diambil tanpa RLS read; hanya aset yang dipublikasi boleh ditempatkan di sana. MIME header belum membuktikan konten image. Validasi bytes/dimensi dan uji Storage API belum dilakukan. Rincian: [STORAGE_DESIGN.md](../database/STORAGE_DESIGN.md).

## 10. SQL Migrations

| Migration file | Tujuan | Execution status | Notes |
|---|---|---|---|
| `20261216000100_create_rental_foundation.sql` | Extensions, profile trigger, 8 tabel, constraints/indexes, RLS/grants/policies, buckets/storage policies | `BLOCKED` | Belum ada local Postgres/Docker/CLI; belum di-link ke remote |

Migration merupakan sumber schema. Perubahan setelah penerapan dibuat sebagai forward migration. Recovery untuk perubahan destructive memerlukan backup dan restore yang diuji; migration tidak diberi rollback data otomatis.

## 11. Seed Data

`supabase/seed.sql` memuat 5 manufacturer, 3 lokasi (dua aktif, satu nonaktif), 8 car (7 aktif), dan 6 unit lintas lokasi/status. Fixed UUID dan upsert membuat fixture deterministik. Tidak ada data pribadi, kredensial, transaksi, atau aset URL Firebase. Gambar sengaja belum di-seed karena aset berlisensi belum tersedia. Seed belum dieksekusi.

## 12. Database Testing

| Test suite | Total | Passed | Failed | Scope |
|---|---:|---:|---:|---|
| `schema_and_booking_test.sql` | 23 | 0 executed | 0 executed | Tabel, RLS flags, column grants, privilege, negative price |
| `booking_constraints_test.sql` | 8 | 0 executed | 0 executed | overlap, half-open, unit berbeda, cancelled/expired, periode, idempotency, nominal |
| `rls_test.sql` | 16 | 0 executed | 0 executed | dua identity, profile/payment ownership, protected update, direct booking/payment writes |
| `storage_policy_test.sql` | 17 | 0 executed | 0 executed | own/cross-user object metadata read/upload/update/delete dan bucket configuration |
| **Total** | **64** | **NOT VERIFIED** | **NOT VERIFIED** | Test SQL tersedia; Docker/CLI tidak ada |

Suite belum membuktikan concurrent insert melalui dua koneksi. Exclusion constraint adalah database serialization boundary yang ditujukan mencegah race, tetapi race perlu dibuktikan dengan local concurrency test sebelum menyatakan teruji. Storage suite memanipulasi object metadata melalui PostgreSQL untuk memeriksa RLS; bytes, upload/download Storage API dan public URL belum diuji.

## 13. Supabase Android Client Foundation

Rilis stable terbaru yang diperiksa pada repository Kotlin SDK adalah Supabase Kotlin `3.9.0`; CLI `3.6.0`. README SDK 3.9.0 menyatakan minimum Android API 26 dan menyebut core library desugaring untuk versi lebih rendah. Project menggunakan Kotlin 2.2.21, Java 17, minSdk 21, OkHttp 4.12.0. Desugaring belum membuktikan seluruh graph dan runtime API21. MinSdk 26 belum disetujui, jadi tidak ada SDK/Ktor/client/Koin binding yang ditambahkan. Firebase tetap satu-satunya backend Android aktif dan domain layer tetap tanpa Supabase dependency.

Konsekuensi: Phase 4 Auth SDK integration menunggu keputusan minSdk atau validasi kompatibilitas minSdk 21 dengan desugaring dan perangkat. Tidak ada runtime connectivity test atau emulator.

## 14. Firebase Migration Strategy

Fresh start dan existing-data migration keduanya didokumentasikan. Keputusan final belum dibuat. Existing data memerlukan export terotorisasi, UID mapping, dry-run, rekonsiliasi, retention dan rollback. Password/PIN AES tidak diimpor/dekripsi. Firebase tidak dihapus dan tidak ada data produksi dimigrasikan.

## 15. Security Assessment

Static design menerapkan least privilege, deny-by-default pada unit/transaksi, owner policies, column-level profile update, restricted foreign keys, metadata trigger minimal, object ownership, public bucket terpisah dan secret-free configuration. Tidak ada service role key, database password, access token atau remote config baru pada source.

**Risiko yang belum diverifikasi:** migration/apply order, RLS enforcement aktual, Storage API behavior, operator GiST pada Supabase Postgres, serta test identities di local stack. Katalog public bucket memang tidak rahasia. Account deletion/retention dan image content validation belum ditentukan.

## 16. Continuous Integration

Workflow Android tetap tersedia. `.github/workflows/supabase-ci.yml` menjalankan Supabase CLI 3.6.0 di runner lokal GitHub, start local stack, reset/seed, lint dan pgTAP, lalu stop stack. Workflow hanya terpanggil bila path `supabase/**` atau workflow berubah. Tidak ada production credentials, remote link, deploy atau db push. Hasil remote workflow baru belum tersedia karena belum dipush.

## 17. Changed Files

| File | Jenis | Deskripsi | Alasan |
|---|---|---|---|
| `supabase/config.toml` | Baru | Config project local tanpa remote link | Reproducible environment |
| `supabase/migrations/20261216000100_create_rental_foundation.sql` | Baru | Relational schema, constraints, RLS, Storage | Fondasi backend versioned |
| `supabase/seed.sql` | Baru | Fixture deterministik | Local database development |
| `supabase/tests/*.sql` | Baru | 4 suite, total 64 assertions | Schema, access, booking, Storage metadata |
| `.github/workflows/supabase-ci.yml` | Baru | Local-only database CI | Validasi perubahan database terpisah |
| `docs/database/*.md` | Baru | Design, dictionary, RLS, Storage, migration strategy | Referensi fase backend berikutnya |
| `docs/modernization/PHASE_3_SUPABASE_FOUNDATION_REPORT.md` | Baru | Hasil, bukti, status acceptance | Audit trail Phase 3 |
| `.gitignore` | Update | Ignore `.env`, local Supabase temp/branch | Mencegah credential/artifact lokal masuk Git |

## 18. Build & Validation Results

| Command / check | Status | Result | Notes |
|---|---|---|---|
| `git status`, branch, HEAD | PASSED | `main`, clean awal, HEAD Phase 2B | Baseline sebelum edit |
| `./gradlew --version` | PASSED | Gradle 8.14.9, JDK 17.0.14 | Baseline |
| `./gradlew :app:assembleDebug` | PASSED | BUILD SUCCESSFUL | Baseline |
| `./gradlew :app:testDebugUnitTest` | PASSED | BUILD SUCCESSFUL | Baseline |
| `./gradlew :core:testDebugUnitTest` | PASSED | BUILD SUCCESSFUL | Baseline |
| `./gradlew :app:lintDebug` | PASSED | BUILD SUCCESSFUL | Baseline |
| `./gradlew :core:lintDebug` | PASSED | BUILD SUCCESSFUL | Baseline |
| `./gradlew clean :app:assembleDebug :app:assembleRelease :app:testDebugUnitTest :core:testDebugUnitTest :app:lintDebug :core:lintDebug` | PASSED | BUILD SUCCESSFUL | Final matrix; warning deprecated Kotlin existing |
| `./gradlew :app:dependencies --configuration debugRuntimeClasspath` | PASSED | Graph berhasil dibuat | Tidak ada Supabase dependency |
| `./gradlew :core:dependencies --configuration debugRuntimeClasspath` | PASSED | Graph berhasil dibuat | Core/domain tetap tanpa Supabase |
| GitHub Actions run 49557721022 | PASSED | Android CI success pada HEAD referensi | Bukti remote dari run yang diberikan |
| `supabase --version` | BLOCKED | command not found | CLI tidak terpasang |
| `docker --version` / `docker info` | BLOCKED | command not found | Tidak ada container runtime |
| PostgreSQL grammar parse (`pglast`) | PASSED | Migration, seed, 4 SQL test files berhasil diparse | Pemeriksaan sintaks saja; bukan eksekusi Supabase/PostgreSQL |
| `supabase/config.toml` TOML parse | PASSED | Config terbaca | Static format check |
| `.github/workflows/supabase-ci.yml` YAML parse | PASSED | Workflow YAML terbaca | Tidak membuktikan hosted runner/action runtime |
| `supabase db reset`, lint, test | BLOCKED | Tidak dapat dijalankan | Tidak ada local stack; remote tidak disentuh |
| Android runtime Supabase | NOT APPLICABLE | SDK tidak dipasang | Menunggu kompatibilitas minSdk |

SQL lint/migration/test bukan `PASSED`; statusnya tetap BLOCKED karena local stack tidak tersedia.

## 19. Deferred Technical Debt

- **Phase 4:** Supabase Auth/session, profile repository, register/login/reset/logout/account switching; avatar upload/version cleanup; penghapusan AES legacy dan rancangan PIN. MinSdk/client SDK compatibility perlu diputuskan.
- **Phase 5:** Migrasi katalog, aset kendaraan berlisensi, publishing dan Storage upload trusted.
- **Phase 6:** Booking RPC, server price/day calculation, transactional unit assignment, expiry transition/scheduler, cancellation dan concurrency integration test.
- **Phase 7:** Payment gateway, provider verification/webhook, refund dan event/audit model.
- **Phase 8:** Retensi, account deletion/anonymization, audit requirements, operasional/admin authorization.
- **Phase 9:** Realtime/Cron/Edge Functions hanya jika fitur membutuhkan; observability, backup/restore rehearsal dan performance plan.

## 20. Acceptance Criteria Evaluation

| Kriteria | Status | Bukti |
|---|---|---|
| CLI dievaluasi / project config / local env | PASSED / PASSED / BLOCKED | Release 3.6.0 teridentifikasi; config versioned; stack tidak tersedia |
| Relational schema, ERD, dictionary, relationships | PASSED | 8 tables; docs/database |
| Constraints, indexes, delete behavior | PASSED (static) | Migration + design docs; SQL runtime belum diverifikasi |
| Unit availability dan overlap protection | PASSED (static), test NOT VERIFIED | Exclusion constraint dan tests tertulis |
| Server snapshots/idempotency/direct write denial | PASSED (static) | Grants, constraints, RLS policies |
| RLS aktif seluruh tabel aplikasi / least privilege | PASSED (static), runtime NOT VERIFIED | Migration; pgTAP belum jalan |
| Profile/catalog/booking/payment authorization | PASSED (static), runtime NOT VERIFIED | Policies dan test suite |
| Storage buckets/path/policies/limits | PASSED (static), Storage API NOT VERIFIED | Migration dan storage docs |
| Migrations dan deterministic seed | PASSED (files), execution BLOCKED | Migration + upsert seed |
| Schema/booking/RLS/storage tests tersedia | PASSED (files), executed BLOCKED | 64 pgTAP assertions |
| Supabase Android SDK/client foundation | BLOCKED | SDK API 26 concern vs minSdk 21; tidak menaikkan tanpa persetujuan |
| Firebase backend aktif dan domain boundary terjaga | PASSED | Tidak ada Android/domain changes |
| Android regression baseline | PASSED | Build/test/lint berhasil sebelum perubahan |
| Database CI | PASSED (workflow file), remote result NOT VERIFIED | Local-only workflow belum dipush |
| Tidak ada remote migration/deployment | PASSED | Tidak ada project linked atau command remote |
| Fresh start vs existing migration final decision | NOT APPLICABLE | Strategi disiapkan; keputusan ditunda sesuai brief |

## 21. User Actions Required

- Untuk menjalankan bukti database: sediakan Docker-compatible runtime dan Supabase CLI lokal, lalu jalankan local reset/lint/test. Tidak perlu memberikan secret melalui chat.
- Buat Supabase Cloud project dan pilih region hanya saat keputusan environment/Phase 4 dibuat; project remote saat ini tidak tersedia.
- Setujui atau tolak kenaikan minSdk ke 26 setelah menilai jangkauan perangkat, atau minta validasi SDK 3.9.0 terhadap API 21 dengan desugaring.
- Putuskan fresh start atau existing-data migration setelah kebutuhan retensi/akun aktual dikonfirmasi.
- Remote migration baru dilakukan setelah project/environment teridentifikasi dan persetujuan eksplisit.
- Lakukan emulator/device runtime smoke test saat SDK terintegrasi.

## 22. Recommendation for Phase 4

Setelah Supabase local migration dan RLS test berjalan, tetapkan minSdk/client compatibility, siapkan dev project dan key publishable per environment, lalu integrasikan Supabase Auth melalui infrastructure/Koin tanpa mengubah Firebase sebelum contract/auth regression siap. Implementasi session observation, login, registration, password reset, logout, account isolation dan profile repository dengan test dua akun. Rencanakan perpindahan avatar ke path versioned dengan cleanup/rollback. Ganti AES password transport dan jangan migrasikan PIN legacy; tentukan apakah PIN dihapus atau didesain ulang dengan authorization yang benar.

## 23. Final Conclusion

**CONDITIONALLY READY FOR PHASE 4.** Relational schema, database authorization, storage design, deterministic seed, test suites dan CI source telah disiapkan. Kesiapan ini belum mencakup bukti SQL execution/RLS runtime/Storage API, remote Supabase, maupun Android SDK connectivity. Kerjakan local database validation dan putuskan SDK/minSdk sebelum Auth runtime dimulai.

Rekomendasi commit: `feat: establish Supabase foundation and relational database schema`
