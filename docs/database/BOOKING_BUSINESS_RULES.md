# Aturan Bisnis Booking Selat — Phase 6A

Dokumen ini menetapkan aturan backend booking yang berlaku untuk Phase 6A. PostgreSQL adalah sumber kebenaran availability, harga, pemilik booking, alokasi unit, idempotency, dan expiry.

## Masa sewa

- Input pickup dan return berupa **timestamptz**, yaitu instan UTC yang boleh dikirim dengan offset zona.
- return_at wajib lebih besar daripada pickup_at.
- Pickup wajib lebih besar dari waktu server pada saat validasi, dan paling jauh 90 elapsed days (90 × 24 jam) dari waktu evaluasi.
- Durasi memakai elapsed time aktual, bukan jumlah pergantian tanggal lokal.
- Satu hari tagihan adalah 24 jam. Hari tagihan adalah ceil(durasi_detik / 86400) dengan minimum satu hari.
- Maksimum durasi awal adalah 30 hari. Periode 30 hari tepat diperbolehkan.
- Interpretasi dan presentasi waktu lokal mengikuti rental_locations.timezone. Backend menerima timestamp sebagai instant dan tidak mengasumsikan satu timezone global.
- Interval reservasi adalah half-open [pickup_at, return_at). Pickup tepat saat return booking lain dapat digunakan.
- Turnaround buffer awal nol.

## Harga dan quote

- Tarif harian dibaca dari cars.daily_rate sebagai integer IDR.
- rental_amount = daily_rate × rental_days; additional_amount = 0; discount_amount = 0; total_amount = rental_amount.
- Perkalian dihitung sebagai numeric, dibandingkan terhadap batas bigint, baru dicast. Overflow ditolak.
- Model, manufacturer, lokasi, dan minimal satu unit aktif harus eligible.
- Quote tidak mengunci unit dan bukan komitmen harga/availability.
- p_expected_total_amount opsional. Jika disertakan dan total server berbeda saat create, RPC mengembalikan PRICE_CHANGED bersama jumlah baru. Client harus mengambil quote baru dan meminta tindakan user lagi.
- Tanpa expected amount, create menggunakan harga server terkini dan tetap menyimpan snapshot.

## Eligibility dan inventory

Kendaraan bisa dibooking jika model dan manufacturer aktif. Lokasi harus aktif, memiliki timezone IANA yang dikenal, dan memiliki setidaknya satu unit model tersebut dengan status operasional active.

Unit maintenance dan inactive tidak pernah dialokasikan. Eligible location hanya menyatakan terdapat unit operasional; itu tidak menjamin availability untuk periode tertentu.

Availability hanya mengembalikan jumlah aggregate unit yang dapat dipesan saat evaluasi. Respons tidak mengungkap ID unit, kode fleet, nomor polisi, booking lain, nama pengguna, atau jadwal per unit. Create selalu menghitung ulang availability.

Status booking yang menahan unit adalah pending_payment yang expiry-nya belum lewat, confirmed, dan in_progress. Booking cancelled, expired, dan completed tidak menahan unit. Pending lama tanpa expires_at diperlakukan masih aktif demi kompatibilitas row lama.

## Reservasi dan expiry

Booking baru berstatus pending_payment, belum dibayar dan belum dikonfirmasi. Server membuat expiry min(waktu evaluasi + 15 menit, pickup_at). Duplicate idempotent request tidak mengubah expiry.

Nilai awal policy:

| Policy | Nilai awal | Sumber |
|---|---:|---|
| Maksimum durasi sewa | 30 hari | booking_policy.max_rental_days |
| Maksimum booking horizon | 90 elapsed days (90 × 24 jam) | booking_policy.max_booking_horizon_days |
| Reservation hold | 15 menit | booking_policy.reservation_hold_minutes |

Angka tersebut asumsi development dan bisa diubah melalui administrasi database. Customer role tidak dapat membaca atau mengubah policy.

Scheduler Phase 6C dapat memanggil expire_pending_bookings dengan batch terbatas. Scheduler bukan prasyarat correctness: create mentransisikan pending expired yang overlap sebelum mencoba alokasi. Availability memperlakukan pending dengan expiry lewat sebagai tidak aktif, sehingga fungsi create tetap wajib membersihkan status sebelum insert karena exclusion constraint memakai status fisik.

Future payment verification wajib mengunci booking row dan memverifikasi bahwa status masih pending_payment serta expires_at > waktu server dalam transaksi yang sama. Jika expiry memperoleh lock dan berpindah ke expired lebih dahulu, payment tidak boleh mengonfirmasi booking itu. Jika konfirmasi memperoleh lock lebih dahulu sebelum batas hold, expiration harus melihat status confirmed dan melewatinya. Kebijakan late payment/refund diputuskan pada Phase 7; tidak boleh menghidupkan ulang row expired tanpa business decision.

## Status dan cancellation

~~~mermaid
stateDiagram-v2
  [*] --> pending_payment
  pending_payment --> confirmed
  pending_payment --> cancelled
  pending_payment --> expired
  confirmed --> in_progress
  in_progress --> completed
~~~

Database guard menolak transisi lain. Phase 6A customer cancellation hanya menerima booking pemilik yang masih pending_payment dan belum expired. Bila waktu expiry terlewati, fungsi mengubah status menjadi expired lalu mengembalikan BOOKING_EXPIRED. Jika sudah cancelled, pemanggilan ulang sukses idempotently dengan row yang sama. Confirmed/in_progress/completed tidak bisa dibatalkan melalui RPC ini. Status terminal tidak dapat dibuka kembali.

## Idempotency

Key wajib nonempty, tanpa spasi tepi, maksimum 128 karakter, scoped ke auth.uid(). Fingerprint menyimpan UUID car/lokasi, timestamp kanonis sampai mikrodetik UTC, serta expected amount atau penanda bahwa precondition tidak diberikan. Fingerprint disimpan sebagai request snapshot yang dapat dibandingkan tepat, bukan hash.

- Key sama dan payload sama mengembalikan booking existing, termasuk bila sudah cancelled atau expired.
- Key sama dan payload berbeda menghasilkan IDEMPOTENCY_CONFLICT tanpa mengubah row lama.
- Key sama oleh user lain terisolasi.
- Transaction advisory lock per user/key menyerialkan retry bersamaan. Unique index (user_id,idempotency_key) tetap menjadi final safeguard.

## Alokasi dan concurrency

Create mengambil advisory transaction lock per model, lalu memilih unit aktif dengan urutan UUID deterministik dan row lock FOR UPDATE. Ini membuat alokasi/cancellation pada model yang sama memakai urutan lock konsisten; request model sama, termasuk lokasi berbeda, dapat sementara menerima BOOKING_CONTENTION. Client boleh melakukan retry terbatas menggunakan idempotency key yang sama.

Existing GiST exclusion constraint pada unit dan tstzrange(...,'[)') tidak diubah dan tetap melindungi dari writer lain. Exclusion violation dipetakan ke AVAILABILITY_CHANGED; tidak ada raw database error yang dikirim sebagai business response.

Strategi advisory model-level sederhana untuk correctness dan dua-unit allocation, tetapi menserialisasi model yang sama secara lebih luas dari satu unit/lokasi. Jika volume contention tinggi, optimasi per-unit dapat dipertimbangkan setelah profiling, dengan exclusion constraint tetap dipertahankan.

## Ownership, snapshots, dan pembacaan historis

Owner selalu berasal dari auth.uid(). Client tidak mengirim user_id, harga final, rental days, unit ID, status, atau booking number.

Booking baru menyimpan harga, model, manufacturer, public image path, lokasi, koordinat, dan timezone sebagai snapshots. History/detail memakai snapshot agar perubahan nama, alamat, atau status aktif catalog berikutnya tidak mengubah tampilan booking baru. Nilai nullable yang disnapshot (misalnya koordinat yang belum tersedia atau tidak adanya gambar) tetap null walaupun katalog kemudian berubah. Untuk booking lama yang belum mempunyai snapshot ID, read model memakai metadata katalog terkini. Unit ID, unit code, registration number, payments, dan provider metadata tidak ikut response customer.

## Tidak masuk Phase 6A

Tidak ada payment gateway/webhook, konfirmasi pembayaran client, biaya tambahan, voucher, refund, UI Android, scheduler terpasang, pickup/return operations, ataupun deployment remote.

