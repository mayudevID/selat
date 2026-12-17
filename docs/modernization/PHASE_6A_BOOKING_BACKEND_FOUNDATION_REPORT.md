# Phase 6A — Booking Backend Foundation Report

Tanggal: 16 Desember 2026  
Repository: Selat  
Branch awal: main  
HEAD awal: 2a34f473308300f9c41842452efcd836929f9c8b  
Status akhir: **NOT READY FOR PHASE 6B**

## 1. Executive summary

Implementasi backend booking disiapkan melalui forward migration, pgTAP, API/concurrency suites, CI integration, dan dokumentasi. PostgreSQL menjadi authoritative source untuk harga, availability, ownership, unit allocation, idempotency, expiry, dan lifecycle.

SQL/PLpgSQL grammar, Python AST, workflow YAML, dan git diff checks lulus. Docker daemon lokal tidak tersedia. Migration, lint, pgTAP, Auth/API, serta actual concurrency belum dijalankan. CI terbaru hanya mencakup baseline sebelum diff Phase 6A. Mandatory runtime validation belum terbukti; status teknis belum diterima.

Tidak ada perubahan Android/payment, active data, remote migration, commit, atau push.

## 2. Repository baseline dan preflight

- HEAD awal 2a34f473308300f9c41842452efcd836929f9c8b pada main dan origin/main; working tree bersih.
- Migrations awal: 20261216000100 dan 20261216000200. Keduanya tidak diedit.
- GitHub Actions terbaru pada HEAD awal:
  - [Supabase Database CI #49792804742](https://github.com/mayudevID/selat/actions/runs/49792804742): completed/success.
  - [Android CI #49792805018](https://github.com/mayudevID/selat/actions/runs/49792805018): completed/success.
- Supabase CI baseline menyelesaikan startup disposable, migration/seed, lint, pgTAP, image bootstrap fixture/integration, Storage, Auth/Profile, dan Catalog API.
- Android CI menyelesaikan matrix firebase-legacy dan supabase-migration beserta BuildConfig validation.

## 3. Phase 5.1 technical acceptance

- Laporan Phase 5.1 mencatat 53 app dan 52 core unit tests tanpa failure.
- Laporan baseline mencatat pgTAP 84 assertions, Auth/Profile 55, Storage 18, Catalog 57, dan image bootstrap fixture 12 cases.
- Kedua GitHub Actions terbaru untuk HEAD baseline lulus seluruh job.
- UAT checklist menunggu pengguna. Sesuai keputusan pengguna, UAT menyeluruh dilakukan setelah semua fase dan bukan phase gate.
- **Technical baseline Phase 5.1: PASSED** untuk bukti pada HEAD awal.

## 4. Existing database audit

Schema telah memiliki foreign keys RESTRICT, valid period, monetary bigint/checks, booking status check, RLS, exclusion GiST unit/range untuk pending/confirmed/in_progress, unique partial idempotency index, serta index user history, unit, dan expiration.

Belum ada trusted availability/quote/allocation/lifecycle RPC. Client tidak dapat direct insert/update/delete booking dan tidak punya akses car_units. Migration baru mempertahankan constraint/index tersebut dan tidak menghapus/mengubah existing booking rows. Snapshot fields nullable untuk kompatibilitas legacy.

## 5. Rental business rules

- Timestamp disimpan sebagai timestamptz dan diterima sebagai instant, tanpa asumsi satu timezone global.
- Return setelah pickup; pickup harus future.
- Durasi actual elapsed: 24 jam per hari, pembulatan ke atas, minimum 1 hari.
- Half-open period [pickup, return); turnaround buffer nol.
- Model/manufacturer/lokasi harus eligible; unit hanya berstatus active yang dapat dialokasikan.
- Pending yang belum expiry, confirmed, dan in_progress menahan unit. Cancelled, expired, completed, serta pending expired tidak.
- Availability response hanya aggregate count; tidak ada unit identity atau booking pelanggan lain.
- Client tidak mengirim user, unit, rate, rental days, amount final, status, booking number, ataupun expiry.

## 6. Development assumptions

| Policy | Default |
|---|---:|
| Maximum rental duration | 30 hari |
| Booking horizon | 90 elapsed days (90 × 24 jam) |
| Reservation hold | 15 menit |
| Turnaround buffer | 0 menit |
| Currency | IDR |

Policy durasi, horizon, dan hold tersimpan di booking_policy server-only dan dapat diubah administrasi DB. Nilai adalah asumsi development.

## 7. Database migration

Forward migration: supabase/migrations/20261216000300_create_booking_engine.sql.

Mencakup booking_policy, sequence nomor booking, snapshots katalog/lokasi, request fingerprint, sum safety constraint, state/snapshot update guard, internal quote/read types, helper, RPCs, pinned owner postgres untuk trusted functions, dan grants. Tidak ada destructive data operation.

PostgreSQL parser menerima 70 statements; PL/pgSQL parser menerima 10 function bodies. Bukti ini hanya grammar, bukan migration application/runtime.

## 8. Availability engine

check_vehicle_availability memvalidasi periode, model/manufacturer/lokasi/timezone dan inventory aktif, menghitung unit kosong berdasarkan overlap dan expiry, lalu hanya mengembalikan count dan evaluated_at. Hasil tidak mengunci unit.

## 9. Eligible rental locations

get_eligible_rental_locations(p_car_id uuid) mengembalikan public location metadata bila model/manufacturer/lokasi aktif dan tersedia unit operational active. Tidak mengungkap inventory. Eligibility bukan jaminan date-based availability.

## 10. Server-side pricing

Satu helper _booking_calculate_quote adalah authoritative calculation untuk quote dan create. Rate dibaca dari cars.daily_rate, monetary math memakai integer/numeric, overflow diperiksa sebelum cast bigint. Additional/discount 0, total IDR.

## 11. Booking quote

get_booking_quote mengembalikan rental days, integer amounts, availability, evaluation timestamp, dan timezone lokasi. Quote tidak hold unit. Expected quote amount opsional menjadi precondition; price berubah menghasilkan PRICE_CHANGED dan jumlah baru tanpa memakai harga lama atau mengganti harga diam-diam.

## 12. Atomic booking creation

create_booking memeriksa auth/profile/key, serializes user-key retry, memeriksa request fingerprint, menstabilkan catalog row dengan FOR SHARE, menghitung quote, mengecek expected total, mengambil allocation lock, memproses expiry yang relevan, memilih/lock unit, lalu memasukkan status pending_payment beserta snapshots, expiry, key, dan booking number.

Owner berasal dari auth.uid(). Tidak dibuat payment record atau confirmed booking. Error bisnis memakai JSON envelope agar inline expiry dapat commit tanpa partial booking. Unexpected DB errors tidak diekspos mentah.

## 13. Unit allocation

Memilih unit operational active dengan urutan UUID deterministik dan FOR UPDATE. Booking number server-generated SLT-YYMM-######## dari sequence unik dan tanpa PII. Response tidak menyertakan unit ID.

## 14. Concurrency strategy

Advisory transaction lock per car model melindungi alokasi/cancellation dengan lock order konsisten. Lock dicoba tanpa menunggu; conflict menghasilkan BOOKING_CONTENTION yang boleh di-retry terbatas dengan idempotency key sama. Same-user/key lock menunggu request owner supaya duplicate menjadi replay/conflict deterministik.

Trade-off: model lock menserialisasi car model sama lintas lokasi dan dapat menambah contention. PostgreSQL exclusion constraint tetap menjadi final safeguard. Tidak ada retry loop server.

## 15. Exclusion constraint

GiST exclusion existing tidak diganti. Range [pickup,return) tetap mengizinkan adjacent periods. Violation saat insert dipetakan ke AVAILABILITY_CHANGED. Test coverage ada; runtime belum verified.

## 16. Idempotency

Fingerprint menyimpan car, lokasi, timestamp UTC kanonis hingga mikrodetik, dan expected quote/null marker. Tidak memakai hash. Key wajib 1..128 karakter tanpa spasi tepi dan scoped ke authenticated user.

Request sama mengembalikan row yang sama tanpa memperpanjang expiry, termasuk cancelled/expired. Payload berbeda menghasilkan IDEMPOTENCY_CONFLICT. Unique index existing tetap final safeguard.

## 17. Expiration

expire_pending_bookings(integer) memakai waktu server, batch 1..500, FOR UPDATE SKIP LOCKED, hanya pending expired, dan idempotent. EXECUTE hanya service_role.

Create melakukan inline expiry pada pending overlap, sehingga correctness tidak bergantung scheduler. Expiry transition dipersist walaupun create mengembalikan business failure. Future payment verification harus mengunci row dan memeriksa pending status serta expiry dalam transaksi yang sama; late-payment policy menunggu Phase 7.

## 18. Cancellation

cancel_booking(p_booking_id uuid) hanya owner dan pending belum expiry. Mengunci booking/model allocation; mengubah status cancelled dan cancelled_at. Booking overdue dipindah ke expired. Repeated cancel cancelled idempotent. Status confirmed/in_progress/completed tidak dapat dibatalkan di Phase 6A.

## 19. Booking read models

get_my_bookings memakai bounded limit 1..50, offset 0..1000, urutan created_at DESC/id DESC. get_booking_details owner-only. Booking baru menyimpan catalog/location snapshots, termasuk nilai null yang memang belum tersedia saat booking. Legacy rows tanpa snapshot ID memakai catalog terkini. Tidak mengembalikan unit ID/code/plate atau payment/provider fields.

Direct SELECT booking dibatasi kolom id,user_id; history/detail melalui RPC.

## 20. RPC signatures

| RPC | Input ringkas | Grant |
|---|---|---|
| get_eligible_rental_locations | uuid | authenticated |
| check_vehicle_availability | uuid, uuid, timestamptz, timestamptz | authenticated |
| get_booking_quote | uuid, uuid, timestamptz, timestamptz | authenticated |
| create_booking | uuid, uuid, timestamptz, timestamptz, text, bigint nullable | authenticated |
| cancel_booking | uuid | authenticated |
| get_my_bookings | integer limit, integer offset | authenticated |
| get_booking_details | uuid | authenticated |
| expire_pending_bookings | integer batch | service_role |

Kontrak lengkap berisi data type, examples, response, errors, security, dan transaction semantics di docs/database/BOOKING_API_CONTRACT.md.

## 21. Authentication/authorization

Customer user/profile selalu dari auth.uid(). Tidak ada user ID input. Ownership dievaluasi eksplisit. Anonymous tidak diberi execute. Direct booking mutations dan car_units tetap ditolak. Internal helper tidak dapat dipanggil API role.

## 22. Function privileges

Security-definer functions memakai search_path kosong dan schema-qualified references, tanpa dynamic SQL. PUBLIC/anon/authenticated/service_role revoked lalu grant minimum eksplisit. Customer RPC hanya authenticated; expiration hanya service_role. Migration menetapkan security-definer owner secara eksplisit ke postgres. pgTAP security checks belum dijalankan.

## 23. Error contract

Read RPC memakai SQLSTATE custom P6A01..P6A21 dan stable message code. create/cancel memakai ok=false/code JSON envelope; PRICE_CHANGED menyertakan current total. Deadlock/serialization dipetakan ke BOOKING_CONTENTION, error tak terduga ke BOOKING_INTERNAL_ERROR. Detail di BOOKING_API_CONTRACT.md.

## 24. Index/performance

Existing car_units compound index, GiST range exclusion, booking user history, unit, dan expiration indexes digunakan; tidak ada index redundan baru. EXPLAIN ANALYZE belum dilakukan. Fleet besar perlu profiling count/range query dan model-level lock contention.

## 25. pgTAP coverage

Lima file baru:
- booking_availability_test.sql — active/terminal/expired statuses, adjacent, location, inactive/maintenance units/entities.
- booking_pricing_test.sql — one-day minimum, 24/25/48/49h, invalid/past/max/horizon/overflow.
- booking_engine_test.sql — quote, availability, snapshot, no-unit, idempotency/user scope, cancel.
- booking_lifecycle_test.sql — expire, repeat, reallocation, cancellation, confirmed protection, cross-user/direct-write.
- booking_rpc_security_test.sql — function/table/column grants.

Lima suite baru mendeklarasikan 70 assertion; ditambah baseline 84, target suite gabungan berisi 154 assertion. Static plan count untuk kelima file baru dan existing `booking_constraints_test.sql` cocok dengan jumlah assertion masing-masing. **Status: NOT VERIFIED.** Docker/PostgreSQL runtime tidak tersedia, jadi assertions tersebut belum dieksekusi.

## 26. API integration suite

scripts/test_supabase_booking.py menggunakan Supabase Auth/PostgREST/RPC lokal sungguhan. Service key hanya untuk fixtures; user JWT untuk customer RPC. Mencakup eligible, availability, quote, create, snapshots, expiry, retry/conflict/terminal, owner reads, cross-user, direct denial, cancellation, scheduler/inline expiry, retry sesudah response dibuang, expiry yang tetap commit saat create mengembalikan `NO_AVAILABLE_UNIT`, dan PRICE_CHANGED.

Script menolak endpoint non-loopback dan mensyaratkan SELAT_DISPOSABLE_SUPABASE=1. Cleanup hanya fixtures UUID yang dibuat suite.

**Status: NOT VERIFIED** karena stack lokal tidak tersedia.

## 27. Concurrent integration suite

scripts/test_supabase_booking_concurrency.py memakai barrier dan simultaneous independent HTTP connections, default tiga round tanpa arbitrary sleep. Menutup single-unit winner, multi-unit allocation, concurrent duplicate/conflict idempotency, expired reallocation, dan cancellation race. Retry contention dibatasi.

**Status: NOT VERIFIED.** Test code saja bukan bukti concurrency correctness.

## 28. Existing regression results

- Baseline laporan Phase 5.1: Android app 53, core 52.
- Baseline pgTAP 84; Auth/Profile 55; Storage 18; Catalog 57; image fixture 12.
- Latest CI pada HEAD awal menyelesaikan DB/API dan Android workflows dengan success.
- Tidak ada Android code change dan tidak ada Android test/build rerun pada diff Phase 6A.
- Database/API suites baseline belum diulang setelah Phase 6A karena Docker unavailable.

## 29. GitHub Actions

Workflow static memasukkan booking API dan concurrency steps dan path filters; Ruby YAML parse lulus. Latest CI baseline sukses hanya berlaku untuk commit 2a34f47.

**Phase 6A CI: NOT VERIFIED.** Tidak ada push/dispatch.

## 30. Changed files

- .github/workflows/supabase-ci.yml
- supabase/migrations/20261216000300_create_booking_engine.sql
- supabase/tests/booking_availability_test.sql
- supabase/tests/booking_engine_test.sql
- supabase/tests/booking_lifecycle_test.sql
- supabase/tests/booking_pricing_test.sql
- supabase/tests/booking_rpc_security_test.sql
- scripts/booking_test_support.py
- scripts/test_supabase_booking.py
- scripts/test_supabase_booking_concurrency.py
- docs/database/BOOKING_API_CONTRACT.md
- docs/database/BOOKING_BUSINESS_RULES.md
- docs/database/DATABASE_DESIGN.md
- docs/database/DATA_DICTIONARY.md
- docs/database/RLS_POLICY_MATRIX.md
- docs/database/LOCAL_CATALOG_SETUP.md
- docs/modernization/PHASE_6A_BOOKING_BACKEND_FOUNDATION_REPORT.md

Tidak ada credential, dump, APK, seed fixture, data user, legacy migration, atau Android UI yang berubah.

## 31. Migration procedure

Hanya target disposable Supabase dengan project_id unik. Periksa migration list, lalu migration up. Jalankan lint, pgTAP, API, dan concurrency suite dengan endpoint/key disposable; hentikan hanya stack disposable yang dibuat untuk tes. Rincian command ada di docs/database/LOCAL_CATALOG_SETUP.md. Tidak ada migration diterapkan pada environment mana pun.

## 32. Remaining risks

- Docker API socket ~/.docker/run/docker.sock tidak ditemukan; psql/pg_ctl tidak tersedia.
- Migration apply, database lint/semantic runtime, pgTAP, API, concurrency, dan grants runtime belum diverifikasi.
- Advisory model lock menambah contention lintas lokasi; belum ada pengukuran.
- Snapshot historical metadata hanya tersedia untuk booking baru; row lama fallback catalog sekarang.
- Scheduler deployment dan payment verification di luar fase ini.
- CI pada diff perlu dijalankan sebelum acceptance.

## 33. Acceptance status

| Area | Status | Evidence |
|---|---|---|
| Implementasi availability/pricing/quote/create/lifecycle/read models | PASSED (static) | Migration dan docs tersedia; parser sukses |
| Exclusion/idempotency safeguard | PASSED (static) | Existing constraint/index dipertahankan |
| PostgreSQL/PLpgSQL grammar | PASSED | 70 SQL statements, 10 function bodies |
| Python AST dan YAML workflow | PASSED | Static parsers lulus |
| Migration application/database lint | NOT VERIFIED | Docker/PostgreSQL tidak ada |
| pgTAP booking/security | NOT VERIFIED | Belum dijalankan |
| Auth/API integration | NOT VERIFIED | Belum dijalankan |
| Actual concurrency | NOT VERIFIED | Barrier suite tersedia, belum dijalankan |
| Existing regression pada diff | NOT VERIFIED | Baseline CI hanya parent commit |
| Android compatibility | PASSED on baseline / NOT RERUN | Tidak ada Android diff |
| Phase 6A GitHub Actions | NOT VERIFIED | Tidak ada run pada perubahan ini |
| API/business documentation | PASSED | Contract, rules, report tersedia |

## 34. Phase 6B readiness

**NOT READY FOR PHASE 6B.** Implementation artifacts, tests, CI wiring, and documentation exist, but migration/database/API/concurrency/security runtime validation and CI on this diff remain outstanding. This is not a UAT blocker; UAT remains deferred by user decision.

Lanjutkan setelah disposable stack validation, perbaiki semua failure, lalu evaluasi ulang Technical Acceptance Gate. Phase 6B tidak dimulai otomatis.

## Phase 6A — Targeted Test Fixture Remediation

- Baseline: `f1fadb821cb73c05651861a3d2249ce17344afa8`. Android CI [49808928965](https://github.com/mayudevID/selat/actions/runs/49808928965) sukses. Database CI [49808928888](https://github.com/mayudevID/selat/actions/runs/49808928888) berhasil menerapkan migration dan lint, tetapi pgTAP berhenti pada `booking_lifecycle_test.sql:22` karena fixture melanggar `bookings_expiry_after_creation` (144 assertions dijalankan; 12 direncanakan pada suite lifecycle, hanya 2 dijalankan). API/concurrency steps belum berjalan.
- Fixture lifecycle menggunakan expiry setelah immutable created_at, memverifikasi bahwa hold valid dan telah jatuh tempo, serta memakai booking pending terpisah untuk pengujian confirmed. Ditambahkan assertion bahwa cancelled booking tidak dapat dihidupkan kembali. Constraint dan transition guard tetap dipertahankan.
- API dan concurrency menggunakan helper expiry yang dibatasi pada booking pending milik identitas fixture, memverifikasi satu row dan timestamp tersimpan. Skenario inline expiry saat business failure sekarang memakai satu unit dengan dua periode bersebelahan, sehingga confirmed booking tetap menghalangi request yang mencakup kedua periode walaupun pending lama sudah expired.
- Forward migration `20261217000100_reject_null_booking_detail_id.sql` menolak null ID melalui `BOOKING_NOT_FOUND`, mempertahankan signature, owner, search_path dan grants. Ditambah pgTAP/API regression. Historical migrations tidak diubah.
- Target pgTAP setelah remediation: 158 assertions (154 + 4). Local PostgreSQL/Docker/Supabase runtime tidak tersedia pada environment ChatGPT; hasil migration, pgTAP, API dan concurrency belum diverifikasi pada perubahan ini. CI adalah technical acceptance gate; UAT tetap ditunda.

### Remediation follow-up — SQL literal syntax

Database CI [49957805441](https://github.com/mayudevID/selat/actions/runs/49957805441) pada commit `29c2975` berhasil menjalankan migration dan lint. Delapan dari sepuluh pgTAP suites berhasil; 148 assertions dijalankan tanpa assertion failure, tetapi dua suite berhenti karena syntax error pada literal SQL di assertion baru (`booking_engine_test.sql:101` dan `booking_lifecycle_test.sql:52`). Fixture expiration yang sebelumnya bermasalah telah melewati assertion terkait. Kedua literal diperbaiki menggunakan SQL single-quoted strings dengan escaping apostrof standar. Test plans tetap 19 dan 15; target total 158 tidak berubah. Tidak ada perubahan production RPC, migration, constraint, atau privileges. CI terbaru tetap menjadi technical acceptance gate; API/concurrency belum berjalan pada run gagal tersebut.

### Technical acceptance (baseline for Phase 6B)

Commit `7d8dbfa`: [Database CI 49958396043](https://github.com/mayudevID/selat/actions/runs/49958396043) dan [Android CI 49958395966](https://github.com/mayudevID/selat/actions/runs/49958395966) completed/success. Log aktual: 158 pgTAP assertions, 12 image bootstrap fixture tests, 3 real image bootstrap tests, 18 Storage API, 55 Auth/Profile API, 57 Catalog API, 52 Booking API, dan 63 concurrency assertions (6 skenario × 3 rounds). Migration dan lint berhasil. **TECHNICALLY ACCEPTED — READY FOR PHASE 6B.** UAT ditunda.
