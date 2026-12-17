# Kontrak API Booking — Phase 6A

Kontrak ini menjadi referensi Android Phase 6B. RPC customer memakai Supabase PostgREST schema public dan JWT authenticated. Owner selalu berasal dari auth.uid(); parameter user_id tidak tersedia. Monetary JSON numbers adalah PostgreSQL bigint/int64. Timestamp berupa RFC 3339 instants dengan offset. Read RPC mengembalikan array JSON; create/cancel mengembalikan object JSON envelope.

Semua fungsi customer SECURITY DEFINER dengan search_path kosong, schema-qualified table references, dan ownership eksplisit. Hanya fungsi expire yang dapat dipanggil service_role. Internal helper tidak diberi EXECUTE pada role API.

## Error contract

Untuk RPC read, PostgREST memasukkan SQLSTATE custom ke field code dan nama business error ke field message. Untuk create_booking/cancel_booking, business error ada pada field JSON code dengan ok=false dan HTTP dapat tetap 200. Client harus memeriksa ok. Anonymous RPC ditolak oleh grant function sebelum body berjalan (HTTP 401/403/404 bergantung PostgREST).

| SQLSTATE | Error code | Arti |
|---|---|---|
| P6A01 | AUTHENTICATION_REQUIRED | auth.uid tidak tersedia |
| P6A02 | PROFILE_REQUIRED | Profile owner tidak tersedia |
| P6A03 | INVALID_RENTAL_PERIOD | Parameter/timestamp invalid atau return tidak setelah pickup |
| P6A04 | PICKUP_IN_PAST | Pickup sudah lewat |
| P6A05 | RENTAL_DURATION_EXCEEDED | Melampaui policy durasi |
| P6A06 | BOOKING_HORIZON_EXCEEDED | Pickup melampaui policy horizon |
| P6A07 | CAR_NOT_AVAILABLE | Model/manufacturer tidak aktif atau tidak ditemukan |
| P6A08 | LOCATION_NOT_AVAILABLE | Lokasi tidak aktif/eligible atau timezone invalid |
| P6A09 | NO_AVAILABLE_UNIT | Tidak ada unit aktif kosong pada periode |
| P6A10 | AVAILABILITY_CHANGED | GiST exclusion menolak insert |
| P6A11 | PRICE_CHANGED | Expected quote tidak cocok |
| P6A12 | INVALID_IDEMPOTENCY_KEY | Key kosong, punya spasi tepi, atau lebih dari 128 karakter |
| P6A13 | IDEMPOTENCY_CONFLICT | Key sama dipakai untuk payload berbeda |
| P6A14 | BOOKING_NOT_FOUND | Tidak ditemukan atau bukan milik pemanggil |
| P6A15 | INVALID_BOOKING_STATUS | Lifecycle tidak mendukung operasi |
| P6A16 | BOOKING_EXPIRED | Hold telah kedaluwarsa |
| P6A17 | BOOKING_CONTENTION | Allocation lock sedang dipegang atau PostgreSQL melaporkan deadlock/serialization failure; retry terbatas aman |
| P6A18 | INVALID_PAGINATION | Batas pagination invalid |
| P6A19 | PRICE_OVERFLOW | Hasil harga tidak muat bigint |
| P6A20 | INVALID_QUOTE_PRECONDITION | Expected quote negatif |
| P6A21 | INVALID_EXPIRATION_BATCH | Batch bukan 1..500 |
| — | BOOKING_INTERNAL_ERROR | Kesalahan tak terduga tanpa detail DB |

## get_eligible_rental_locations

**Tujuan:** lokasi aktif yang memiliki unit active untuk model dan manufacturer aktif.

**Auth:** authenticated dan profile tersedia.

**Input:** p_car_id uuid.

**Success:** array dengan location_id uuid, name/address/city/province text, latitude/longitude nullable double precision, timezone text.

**Error:** AUTHENTICATION_REQUIRED, PROFILE_REQUIRED, CAR_NOT_AVAILABLE. Read-only; idempotency tidak berlaku. Tidak mengungkap jumlah atau identitas inventory.

**Contoh request/response:**

~~~json
{"p_car_id":"30000000-0000-4000-8000-000000000001"}
~~~

~~~json
[{"location_id":"20000000-0000-4000-8000-000000000001","name":"Selat Jakarta Selatan","address":"Jl. Contoh No. 1","city":"Jakarta Selatan","province":"DKI Jakarta","latitude":-6.2615,"longitude":106.8106,"timezone":"Asia/Jakarta"}]
~~~

## check_vehicle_availability

**Tujuan:** jumlah aggregate unit active yang kosong pada periode; hasil bukan hold.

**Auth:** authenticated dan profile tersedia.

**Input:** p_car_id uuid, p_rental_location_id uuid, p_pickup_at timestamptz, p_return_at timestamptz.

**Success:** satu row dalam array berisi car_id/rental_location_id uuid, pickup_at/return_at/evaluated_at timestamptz, is_available boolean, available_unit_count bigint.

**Error:** AUTHENTICATION_REQUIRED, PROFILE_REQUIRED, INVALID_RENTAL_PERIOD, PICKUP_IN_PAST, RENTAL_DURATION_EXCEEDED, BOOKING_HORIZON_EXCEEDED, CAR_NOT_AVAILABLE, LOCATION_NOT_AVAILABLE, PRICE_OVERFLOW. Read-only; tidak menahan availability.

**Security:** tidak mengembalikan internal unit ID, unit_code, registration_number, booking orang lain, atau jadwal individual.

~~~json
{"p_car_id":"30000000-0000-4000-8000-000000000001","p_rental_location_id":"20000000-0000-4000-8000-000000000001","p_pickup_at":"2027-01-05T09:00:00+07:00","p_return_at":"2027-01-06T09:00:00+07:00"}
~~~

~~~json
[{"car_id":"30000000-0000-4000-8000-000000000001","rental_location_id":"20000000-0000-4000-8000-000000000001","pickup_at":"2027-01-05T02:00:00+00:00","return_at":"2027-01-06T02:00:00+00:00","is_available":true,"available_unit_count":2,"evaluated_at":"2026-12-16T12:00:00+00:00"}]
~~~

## get_booking_quote

**Tujuan:** kalkulasi harga integer server dan availability tanpa alokasi.

**Auth:** authenticated dan profile tersedia.

**Input:** sama dengan check_vehicle_availability.

**Success:** satu row dengan car_id/rental_location_id uuid; pickup_at/return_at/evaluated_at timestamptz; rental_days integer; daily_rate, rental_amount, additional_amount, discount_amount, total_amount bigint; currency text; is_available boolean; location_timezone text.

**Error:** error validation/eligibility availability, termasuk PRICE_OVERFLOW. Idempotency tidak berlaku.

**Security:** tarif selalu dari cars.daily_rate; tidak menerima amount/rental days. Quote bukan komitmen.

~~~json
{"p_car_id":"30000000-0000-4000-8000-000000000001","p_rental_location_id":"20000000-0000-4000-8000-000000000001","p_pickup_at":"2027-01-05T09:00:00+07:00","p_return_at":"2027-01-06T10:00:00+07:00"}
~~~

~~~json
[{"car_id":"30000000-0000-4000-8000-000000000001","rental_location_id":"20000000-0000-4000-8000-000000000001","pickup_at":"2027-01-05T02:00:00+00:00","return_at":"2027-01-06T03:00:00+00:00","rental_days":2,"daily_rate":450000,"rental_amount":900000,"additional_amount":0,"discount_amount":0,"total_amount":900000,"currency":"IDR","is_available":true,"evaluated_at":"2026-12-16T12:00:00+00:00","location_timezone":"Asia/Jakarta"}]
~~~

## create_booking

**Tujuan:** kalkulasi ulang, optional expected quote check, inline expiry, alokasi unit, dan snapshot insert atomik.

**Auth:** hanya authenticated dengan profile. Identity diperoleh dari auth.uid().

**Input:**

| Parameter | Tipe | Aturan |
|---|---|---|
| p_car_id | uuid | Model aktif |
| p_rental_location_id | uuid | Lokasi aktif dengan unit active |
| p_pickup_at | timestamptz | Instant future dalam horizon |
| p_return_at | timestamptz | Setelah pickup |
| p_idempotency_key | text | Wajib, 1..128 chars, no leading/trailing whitespace |
| p_expected_total_amount | bigint nullable | Optional quote precondition, bukan sumber harga |

**Success:** object dengan ok boolean, replayed boolean, booking object. Booking berisi booking_id uuid, booking_number text, car_id/location_id uuid, timestamps, rental_days integer, amount snapshots bigint, currency text, status text, expires_at dan created_at. Tidak ada physical unit ID atau payment.

**Error:** object ok=false dan code. PRICE_CHANGED juga mengirim current_total_amount bigint, currency, evaluated_at. Lock contention, deadlock (`40P01`), dan serialization failure (`40001`) dipetakan ke BOOKING_CONTENTION; klien boleh retry terbatas dengan key sama. Error DB tak dikenal menjadi BOOKING_INTERNAL_ERROR dan perubahan transaksi di-rollback.

**Idempotency:** request identik mengembalikan booking yang sama tanpa menambah expiry, termasuk setelah status cancelled/expired. Payload berbeda pada key sama menjadi IDEMPOTENCY_CONFLICT. Fingerprint mencakup car, location, timestamp kanonis UTC hingga microsecond, dan expected quote termasuk null/non-null. Key user lain terisolasi. Terminal booking tidak diganti dengan booking baru.

**Transaction/security:** katalog di-share-lock untuk stabilisasi rate; per-user/key advisory transaction lock menyerialkan duplicate; model-level try-lock dapat mengembalikan contention; due pending reservations yang overlap dipindah ke expired; unit aktif dipilih deterministik lalu FOR UPDATE; exclusion GiST adalah final safeguard. Business errors memakai JSON envelope agar transisi expiry tetap commit bersama response `NO_AVAILABLE_UNIT` atau `PRICE_CHANGED`.

~~~json
{"p_car_id":"30000000-0000-4000-8000-000000000001","p_rental_location_id":"20000000-0000-4000-8000-000000000001","p_pickup_at":"2027-01-05T09:00:00+07:00","p_return_at":"2027-01-06T10:00:00+07:00","p_idempotency_key":"checkout-8f3a6c1d","p_expected_total_amount":900000}
~~~

~~~json
{"ok":true,"replayed":false,"booking":{"booking_id":"f3b61c86-248c-4c9c-9edc-fad48a31c8d8","booking_number":"SLT-2701-00000042","car_id":"30000000-0000-4000-8000-000000000001","rental_location_id":"20000000-0000-4000-8000-000000000001","pickup_at":"2027-01-05T02:00:00+00:00","return_at":"2027-01-06T03:00:00+00:00","rental_days":2,"daily_rate_snapshot":450000,"rental_amount":900000,"additional_amount":0,"discount_amount":0,"total_amount":900000,"currency":"IDR","status":"pending_payment","expires_at":"2027-01-05T02:00:00+00:00","created_at":"2026-12-16T12:00:00+00:00"}}
~~~

PRICE_CHANGED envelope:

~~~json
{"ok":false,"code":"PRICE_CHANGED","current_total_amount":1000000,"currency":"IDR","evaluated_at":"2026-12-16T12:00:00+00:00"}
~~~

## cancel_booking

**Tujuan:** cancel pending milik caller yang belum expiry.

**Auth:** authenticated dengan profile; owner diperiksa terhadap auth.uid().

**Input:** p_booking_id uuid.

**Success/error:** envelope JSON. Success sama seperti create dengan booking.status cancelled. Panggilan kedua sukses mengembalikan row sama dan replayed=true. Error: BOOKING_NOT_FOUND, BOOKING_EXPIRED, INVALID_BOOKING_STATUS, BOOKING_CONTENTION, BOOKING_INTERNAL_ERROR, AUTHENTICATION_REQUIRED, PROFILE_REQUIRED.

**Idempotency/transaction:** cancel berulang aman. Expired pending dipindah ke expired dan mengembalikan BOOKING_EXPIRED. Other users terlihat sebagai BOOKING_NOT_FOUND. Confirmed/in_progress/completed ditolak. Row booking dikunci dan hanya status/timestamp lifecycle yang berubah.

~~~json
{"p_booking_id":"f3b61c86-248c-4c9c-9edc-fad48a31c8d8"}
~~~

~~~json
{"ok":true,"replayed":false,"booking":{"booking_id":"f3b61c86-248c-4c9c-9edc-fad48a31c8d8","booking_number":"SLT-2701-00000042","status":"cancelled","currency":"IDR","total_amount":900000}}
~~~

## get_my_bookings

**Tujuan:** history owner dengan pagination terbatas.

**Auth:** authenticated dan profile tersedia.

**Input:** p_limit integer default 20 (1..50), p_offset integer default 0 (0..1000).

**Success:** array dengan booking_id uuid, booking_number text, car_id uuid, car_name/manufacturer_name text, primary_image_reference text nullable, rental_location_id uuid, location name/address/city/province, coordinates nullable double precision, location_timezone text, pickup_at/return_at timestamptz, rental_days integer, daily_rate_snapshot/total_amount bigint, currency/status text, expires_at nullable timestamptz, created_at timestamptz. Urut created_at DESC, booking_id DESC. Snapshot nullable milik booking baru tetap `null`; fallback current catalog hanya dipakai jika row legacy belum memiliki snapshot ID.

**Error:** AUTHENTICATION_REQUIRED, PROFILE_REQUIRED, INVALID_PAGINATION. Read-only.

**Security:** hanya user_id=auth.uid(); tidak ada car_unit_id, unit_code, plate, payment/provider data.

~~~json
{"p_limit":20,"p_offset":0}
~~~

~~~json
[{"booking_id":"f3b61c86-248c-4c9c-9edc-fad48a31c8d8","booking_number":"SLT-2701-00000042","car_id":"30000000-0000-4000-8000-000000000001","car_name":"Avanza","manufacturer_name":"Toyota","primary_image_reference":null,"rental_location_id":"20000000-0000-4000-8000-000000000001","location_name":"Selat Jakarta Selatan","location_address":"Jl. Contoh No. 1","location_city":"Jakarta Selatan","location_province":"DKI Jakarta","location_latitude":-6.2615,"location_longitude":106.8106,"location_timezone":"Asia/Jakarta","pickup_at":"2027-01-05T02:00:00+00:00","return_at":"2027-01-06T03:00:00+00:00","rental_days":2,"daily_rate_snapshot":450000,"total_amount":900000,"currency":"IDR","status":"pending_payment","expires_at":"2027-01-05T02:00:00+00:00","created_at":"2026-12-16T12:00:00+00:00"}]
~~~

## get_booking_details

**Tujuan:** detail satu booking.

**Auth:** authenticated dan profile tersedia.

**Input:** p_booking_id uuid.

**Success:** array satu row dengan shape get_my_bookings.

**Error:** AUTHENTICATION_REQUIRED, PROFILE_REQUIRED, BOOKING_NOT_FOUND. ID null, tidak ditemukan, atau milik pengguna lain sama-sama menghasilkan BOOKING_NOT_FOUND (`P6A14`). Read-only, ownership eksplisit.

~~~json
{"p_booking_id":"f3b61c86-248c-4c9c-9edc-fad48a31c8d8"}
~~~

~~~json
[{"booking_id":"f3b61c86-248c-4c9c-9edc-fad48a31c8d8","booking_number":"SLT-2701-00000042","status":"pending_payment"}]
~~~

## expire_pending_bookings

**Tujuan:** worker trusted membatasi batch transition pending_payment menjadi expired.

**Auth:** service_role saja; fungsi tidak diberi EXECUTE ke anon/authenticated.

**Input:** p_batch_size integer default 100 (1..500).

**Success:** integer jumlah row berubah.

**Error:** INVALID_EXPIRATION_BATCH dengan SQLSTATE P6A21; function privilege menolak customer roles.

**Idempotency/transaction:** server clock, idempotent, row locks FOR UPDATE SKIP LOCKED, tidak delete record. Inline expiry pada create tetap menjadi correctness mechanism.

~~~json
{"p_batch_size":100}
~~~

~~~json
3
~~~

## Batas penggunaan Android

- Gunakan RPC history/detail, jangan query bookings untuk full model.
- Jangan query car_units atau mengirim unit ID/status/amount final.
- Jangan membuat payment atau mengonfirmasi booking.
- Saat BOOKING_CONTENTION, lakukan retry terbatas dengan key yang sama; setelah tetap contention tampilkan coba lagi.
- Saat PRICE_CHANGED, ambil quote baru dan minta konfirmasi kembali.
- ok=false adalah business failure walau HTTP 200.
- Contoh tanggal dan availability hanya ilustrasi.

## get_booking_lifecycle (Phase 6C)

**Tujuan:** snapshot read-only atas persisted booking lifecycle dan waktu database untuk countdown serta sinkronisasi status dalam satu request.

**Auth:** authenticated dengan profile; ownership ditentukan oleh auth.uid().

**Input:** p_booking_ids uuid[], array satu dimensi dengan 1–1020 elemen non-null. Android mengirim ID unik; batas mengikuti maksimum 51 halaman history berisi 20 record.

**Success:** satu object JSON dengan evaluated_at (timestamptz server) dan bookings (array berisi booking_id uuid, status text, expires_at nullable timestamptz). Missing dan foreign IDs diabaikan secara identik. Respons tidak berisi unit fisik, owner, harga, payment, maupun data pribadi lain.

**Error:** AUTHENTICATION_REQUIRED (P6A01), PROFILE_REQUIRED (P6A02), INVALID_LIFECYCLE_REQUEST (P6C01). Role anon dan service_role tidak diberi EXECUTE.

**Semantics:** status adalah nilai yang tersimpan di database. Deadline yang terlewati tidak otomatis mengubah response menjadi expired. Hanya worker atau transaksi trusted yang dapat mengubah status. Android menampilkan estimasi countdown menggunakan evaluated_at dan monotonic elapsed time; setelah 45 detik tanpa sinkronisasi, waktu dianggap tidak tersedia.

~~~json
{"p_booking_ids":["f3b61c86-248c-4c9c-9edc-fad48a31c8d8"]}
~~~

~~~json
{"evaluated_at":"2026-12-17T03:00:00Z","bookings":[{"booking_id":"f3b61c86-248c-4c9c-9edc-fad48a31c8d8","status":"pending_payment","expires_at":"2026-12-17T03:10:00Z"}]}
~~~

## Scheduled expiration (Phase 6C)

Migration 20261217000200 memasang named pg_cron job selat-expire-pending-bookings setiap menit, maksimal 500 due pending bookings per eksekusi. Worker existing memakai FOR UPDATE SKIP LOCKED. Inline expiry tetap menjaga correctness alokasi, termasuk ketika scheduler terlambat. Job dan cron log tidak dapat diakses role API. Tidak ada scheduler pada aplikasi Android. Retention job terpisah menghapus log milik dua job Selat yang lebih tua dari 14 hari; bukan booking history.

Scheduler merupakan operational maintenance, bukan SLA expiry tepat per detik. Pada beban normal, status dapat tertunda hingga satu interval ditambah durasi eksekusi; backlog, lock, database downtime atau scheduler failure dapat memperpanjang keterlambatan. Pending legacy tanpa expires_at tidak ditransisikan otomatis. Tidak ada payment confirmation atau otomatis pickup/return.
