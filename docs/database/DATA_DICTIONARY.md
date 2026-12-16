# Data Dictionary

Semua timestamp memakai `timestamptz`. Waktu disimpan sebagai instan dan ditampilkan sesuai timezone lokasi. Semua tabel aplikasi mengaktifkan RLS.

| Tabel | Kolom | Tipe | Nullable / default | Constraint / relasi | Deskripsi dan klasifikasi |
|---|---|---|---|---|---|
| profiles | id | uuid | no | PK, FK `auth.users.id`, RESTRICT | Identitas; private |
| profiles | full_name, phone, avatar_path, birth_date, birth_place, occupation, address | text/date | yes | avatar path harus prefix ID pemilik | PII; update sendiri sesuai grant |
| profiles | created_at, updated_at | timestamptz | no / now | updated trigger | Audit waktu |
| manufacturers | id | uuid | no / generated | PK | Identifier katalog |
| manufacturers | name, slug | text | no | Unique masing-masing | Label katalog |
| manufacturers | is_active | boolean | no / true | — | Publish state |
| manufacturers | created_at, updated_at | timestamptz | no / now | updated trigger | Audit waktu |
| rental_locations | id | uuid | no / generated | PK | Identifier lokasi |
| rental_locations | name, address, city, province | text | no | Nonempty untuk name | Lokasi katalog |
| rental_locations | postal_code | text | yes | — | Data alamat |
| rental_locations | latitude, longitude | double precision | yes | finite, range, pair harus bersama | Koordinat |
| rental_locations | timezone | text | no / Asia/Jakarta | — | Zona lokasi |
| rental_locations | is_active, created_at, updated_at | boolean/timestamptz | no / true, now | updated trigger | Publish dan audit |
| cars | id | uuid | no / generated | PK | Model kendaraan |
| cars | manufacturer_id | uuid | no | FK manufacturer, RESTRICT, index | Merek model |
| cars | name, slug, vehicle_type | text | no | slug unique | Katalog |
| cars | production_year | smallint | yes | 1886..2200 | Tahun produksi |
| cars | transmission, fuel_type | text | yes | Domain value check | Spesifikasi |
| cars | seating_capacity | smallint | no | > 0 | Kapasitas kursi |
| cars | daily_rate | bigint | no | >= 0 | Harga IDR per hari |
| cars | description | text | yes | — | Deskripsi katalog |
| cars | is_active, created_at, updated_at | boolean/timestamptz | no / true, now | updated trigger | Publish dan audit |
| car_units | id | uuid | no / generated | PK | Unit fisik |
| car_units | car_id, rental_location_id | uuid | no | FK RESTRICT, indexed | Model dan lokasi |
| car_units | unit_code | text | no | Unique | Kode fleet internal |
| car_units | registration_number | text | yes | Unique bila terisi | Nomor polisi; internal |
| car_units | operational_status | text | no / active | active/maintenance/inactive | Tidak sama dengan availability booking |
| car_units | created_at, updated_at | timestamptz | no / now | updated trigger | Audit waktu |
| car_images | id | uuid | no / generated | PK | Metadata image |
| car_images | car_id | uuid | no | FK RESTRICT | Model kendaraan |
| car_images | storage_path | text | no | Unique | Object path relatif bucket |
| car_images | image_type | text | no / gallery | exterior/interior/gallery | Tipe gambar |
| car_images | sort_order | integer | no / 0 | >= 0 | Urutan stabil |
| car_images | is_primary, is_published | boolean | no / false, true | Maksimal satu primary per car | Publish state |
| car_images | created_at | timestamptz | no / now | — | Waktu dibuat |
| bookings | id | uuid | no / generated | PK | Reservasi |
| bookings | booking_number | text | no | Unique | Identifier bisnis |
| bookings | user_id, car_unit_id | uuid | no | FK profile/unit, RESTRICT | Pemilik dan unit |
| bookings | pickup_at, return_at | timestamptz | no | `return_at > pickup_at`; GiST exclusion | Periode half-open |
| bookings | rental_days | integer | no | > 0 | Durasi hasil kalkulasi trusted |
| bookings | daily_rate_snapshot, rental_amount, additional_amount, discount_amount, total_amount | bigint | no / extra and discount 0 | Nonnegative; total konsisten | Snapshot nominal IDR |
| bookings | currency | text | no / IDR | IDR | Mata uang |
| bookings | status | text | no / pending_payment | Lifecycle check | State booking |
| bookings | idempotency_key | text | yes | Unique bersama user, partial | Idempotensi booking |
| bookings | expires_at, confirmed_at, cancelled_at, completed_at | timestamptz | yes | expires > creation bila ada | Waktu lifecycle |
| bookings | created_at, updated_at | timestamptz | no / now | updated trigger | Audit waktu |
| bookings | car_id_snapshot, rental_location_id_snapshot | uuid | yes untuk legacy; diisi RPC baru | FK RESTRICT | Identitas model/lokasi yang dipesan |
| bookings | car_name_snapshot, manufacturer_name_snapshot, primary_image_path_snapshot | text | yes | Diisi RPC baru | Referensi katalog immutable untuk pembacaan historis |
| bookings | location_name_snapshot, location_address_snapshot, location_city_snapshot, location_province_snapshot | text | yes | Diisi RPC baru | Metadata alamat publik saat booking |
| bookings | location_latitude_snapshot, location_longitude_snapshot | double precision | yes | Diisi dari lokasi eligible | Koordinat lokasi saat booking |
| bookings | location_timezone_snapshot | text | yes | Zona IANA lokasi | Zona untuk presentasi waktu lokal |
| bookings | request_fingerprint | text | yes untuk row lama | Snapshot request kanonis | Membandingkan replay idempotency tanpa hash collision |
| booking_policy | max_rental_days, max_booking_horizon_days, reservation_hold_minutes | smallint | no / 30, 90, 15 | Baris singleton, check rentang | Kebijakan server-only; client tidak dapat membaca atau mengubah |
| booking_number_seq | sequence | bigint | generated | Hak sequence dicabut dari role client | Sumber nomor booking terbaca tanpa PII |
| payments | id | uuid | no / generated | PK | Payment attempt |
| payments | booking_id | uuid | no | FK booking RESTRICT, indexed | Booking terkait |
| payments | provider, provider_transaction_id, payment_method | text | provider no; lainnya yes | Unique provider+transaction | Metadata provider |
| payments | amount | bigint | no | >= 0 | Nominal IDR |
| payments | currency | text | no / IDR | IDR | Mata uang |
| payments | status | text | no / pending | Lifecycle check | State terpisah dari booking |
| payments | idempotency_key | text | yes | Unique bersama provider | Idempotensi attempt |
| payments | paid_at, expires_at | timestamptz | yes | — | Waktu payment |
| payments | created_at, updated_at | timestamptz | no / now | updated trigger | Audit waktu |

Detail nilai domain dan index berada di [DATABASE_DESIGN.md](DATABASE_DESIGN.md). Data pribadi hanya ada pada `profiles`; unit registration, unit code, request fingerprint, dan provider transaction reference tidak diekspos melalui table grants client. Booking baru menyimpan snapshot harga serta metadata katalog/lokasi; row lama memakai fallback metadata katalog terkini karena migration awal tidak mengetahui nilai historis saat transaksi.
