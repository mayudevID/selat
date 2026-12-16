# Desain Database Selat

## Ruang lingkup

Schema ini fondasi relational untuk profil, katalog, reservasi, dan payment attempt. Migration adalah sumber kebenaran. Firebase tetap menjadi backend aktif sampai fase migrasi fitur; tidak ada remote project yang disentuh.

## Entity relationship diagram

```mermaid
erDiagram
    AUTH_USERS ||--|| PROFILES : owns
    MANUFACTURERS ||--o{ CARS : produces
    CARS ||--o{ CAR_UNITS : has
    CARS ||--o{ CAR_IMAGES : displays
    RENTAL_LOCATIONS ||--o{ CAR_UNITS : operates
    PROFILES ||--o{ BOOKINGS : creates
    CAR_UNITS ||--o{ BOOKINGS : reserved
    BOOKINGS ||--o{ PAYMENTS : has
```

`auth.users` dikelola Supabase Auth. Trigger membuat profile kosong untuk identity baru; metadata optional diabaikan agar registrasi tidak gagal karena nilai invalid. Foreign key memakai `ON DELETE RESTRICT`, tanpa cascade transaksi. Kebijakan penghapusan akun/anonymization dan retention perlu diputuskan sebelum produksi.

## Relasi dan akses

| Tabel | Relasi utama | Paparan client |
|---|---|---|
| profiles | PK juga FK `auth.users.id` | Baris sendiri; update hanya kolom profile yang diizinkan |
| manufacturers | 1:N cars | Hanya aktif |
| rental_locations | 1:N car_units | Lokasi aktif; tidak mengungkap unit |
| cars | FK manufacturer | Model aktif dan manufacturer aktif |
| car_units | FK car dan lokasi | Tidak ada grant/policy client |
| car_images | FK car | Hanya gambar publish untuk car dan merek aktif |
| bookings | FK profile dan unit fisik | Baca milik sendiri; direct writes ditolak |
| payments | FK booking | Baca bila booking dimiliki user; direct writes ditolak |

UUID dipakai sebagai identitas internal; Firebase document ID tidak diasumsikan dapat dipakai langsung. Katalog dipisah dari unit fisik. `daily_rate` bigint rupiah; gambar menyimpan object path, bukan signed URL. Gambar fixture belum dibuat karena aset berlisensi belum tersedia.

## Booking dan availability

Periode rental menggunakan `tstzrange(pickup_at, return_at, '[)')`, sehingga akhir tidak termasuk. Tidak ada turnaround buffer. GiST exclusion constraint pada unit dan rentang menolak overlap untuk status `pending_payment`, `confirmed`, `in_progress`; `cancelled`, `expired`, dan `completed` tidak menahan unit. Pending yang melewati `expires_at` tidak otomatis dilepas oleh constraint: availability mengabaikannya dan booking create atau expiration RPC mentransisikan status row ke `expired`.

`rental_days` dihitung server dari elapsed time, dibulatkan ke atas per 24 jam dengan minimum satu hari. Booking RPC membaca tarif `cars.daily_rate` sebagai integer IDR, memeriksa overflow sebelum cast, dan menyimpan seluruh harga serta metadata kendaraan/lokasi sebagai snapshot. Tarif yang dikirim client hanya boleh menjadi precondition `p_expected_total_amount`; perubahan tarif menghasilkan `PRICE_CHANGED`. Booking baru wajib memakai idempotency key per user dan menyimpan fingerprint request yang mencakup model, lokasi, timestamp, serta precondition quote.

Booking: `pending_payment`, `confirmed`, `in_progress`, `completed`, `cancelled`, `expired`. Database mengizinkan transisi `pending_payment → confirmed|cancelled|expired`, `confirmed → in_progress`, dan `in_progress → completed`; terminal states tidak dapat dibuka kembali. Payment attempt: `pending`, `succeeded`, `failed`, `expired`, `cancelled`. Keduanya state terpisah. Belum ada payment gateway, refund, pickup/return workflow, atau scheduler terpasang.

Pending reservation berlaku hingga `expires_at`. Expiration RPC berproses dalam batch `FOR UPDATE SKIP LOCKED`; availability mengabaikan pending yang sudah lewat expiry, sedangkan booking creation mentransisikan pending expired yang overlap sebelum alokasi. Masa hold awal 15 menit dan tidak melewati waktu pickup. `booking_policy` hanya dapat diubah melalui administrasi database dan menetapkan maksimum 30 hari sewa serta booking horizon 90 elapsed days (90 × 24 jam) sebagai asumsi development.

Customer RPC memakai `SECURITY DEFINER` hanya untuk membaca inventory internal atau melakukan transisi yang tidak tersedia melalui table grants. Fungsi menetapkan `search_path` kosong, mengikat ownership ke `auth.uid()`, dan diberi `EXECUTE` secara eksplisit. Booking table tetap RLS dan direct mutation ditolak; authenticated hanya mendapat kolom `id`/`user_id` yang diperlukan policy payment. Riwayat/detail aman diberikan lewat RPC.

## Constraints dan index

- PK/unique identity dibuat melalui constraint; FK delete memakai RESTRICT.
- Check menjaga nilai nominal nonnegative, total konsisten, pasangan/rentang koordinat, domain status, kapasitas, tahun, dan periode valid.
- GiST exclusion index menjadi proteksi overlap sekaligus concurrency pada database.
- `cars(manufacturer_id)` dan partial `(manufacturer_id,name) WHERE is_active` melayani filter katalog.
- Index unit pada `(car_id,rental_location_id,operational_status)` dan `rental_location_id` untuk inventory trusted/FK.
- Index gambar `(car_id,sort_order,id) WHERE is_published`; partial unique index membatasi satu primary per car.
- Index booking `(user_id,created_at DESC)`, `car_unit_id` dan partial pending expiration; predicate tidak menggunakan `now()`.
- Index payments `(booking_id,created_at DESC)` dan unique `(provider,provider_transaction_id)`.
- Unique `(provider,idempotency_key)` mencegah payment command berulang dari provider yang sama.

Belum ada EXPLAIN ANALYZE karena Docker/PostgreSQL lokal tidak tersedia saat Phase 6A. Fixture kecil juga tidak membuktikan performa produksi. Alokasi memakai advisory transaction lock per model agar cancellation dan create memakai lock order konsisten; ini menserialisasi request pada model yang sama lintas lokasi dan dapat mengembalikan `BOOKING_CONTENTION`. Retry klien harus berbatas dan menggunakan idempotency key yang sama. Exclusion GiST tetap menjadi final safeguard.

## Perubahan dan recovery

Migration yang sudah diterapkan tidak diedit untuk remote history. Buat forward migration. Untuk perubahan data destruktif, backup dan restore harus diuji pada salinan sebelum produksi; migration awal tidak menjanjikan rollback data otomatis.
