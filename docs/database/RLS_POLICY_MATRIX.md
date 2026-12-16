# Matriks RLS dan Grants

| Tabel / resource | anon | authenticated | Operasi trusted | Test |
|---|---|---|---|---|
| profiles | Deny | SELECT own; UPDATE kolom yang diizinkan pada own row | Profile trigger / administrasi terbatas | own update dan cross-user denial |
| manufacturers | SELECT aktif | SELECT aktif | Kelola katalog | policy query |
| rental_locations | SELECT aktif | SELECT aktif | Kelola lokasi | policy query |
| cars | SELECT car dan merek aktif | Sama | Kelola katalog | active/inactive dan price-write tests |
| car_images | SELECT image/car/merek terbit | Sama | Kelola katalog | grants dan Storage API client-write tests |
| car_units | Deny | Deny | Kelola inventory | grant/RLS inspection |
| bookings | Deny | SELECT kolom `id,user_id` milik sendiri; history/detail melalui RPC | Create/cancel/expire melalui RPC trusted | ownership/status/direct-write tests |
| payments | Deny | SELECT kolom client-safe melalui booking milik sendiri | Payment verification fase 7 | ownership/direct-write/column grant test |
| booking_policy | Deny | Deny | Database administration | `booking_rpc_security_test.sql` |
| booking RPC | Deny | Execute RPC yang ditentukan | `expire_pending_bookings` hanya `service_role` | pgTAP dan API booking |
| Storage avatars | Deny | CRUD hanya folder user sendiri | Proses admin tepercaya | bucket/policy metadata |
| Storage car-images | Public read | Public read | Write/delete katalog | bucket/policy metadata |

Tabel aplikasi diberi RLS. `authenticated` tidak mendapat insert/update/delete pada katalog, booking, atau payment. Booking table hanya memberi authenticated column-level `SELECT(id,user_id)` agar policy payment tetap dapat memeriksa ownership; data booking lengkap tersedia lewat `get_my_bookings` dan `get_booking_details`, yang selalu mengikat identity ke `auth.uid()`. `car_units` tidak punya grant client atau policy. Payment client tidak dapat membaca kolom provider, provider transaction ID, atau idempotency key. Profile update memakai column-level grant, dan policy `USING` serta `WITH CHECK` mengikat `auth.uid()` ke ID baris. Tidak ada admin role berbasis email atau user metadata.

Fungsi customer-facing menggunakan `SECURITY DEFINER` untuk mengakses inventory privat dan menulis lifecycle booking. Semua menetapkan `search_path` kosong, mereferensikan object dengan schema, menguji profile/session dan ownership secara eksplisit, lalu menerima `EXECUTE` hanya dari `authenticated`. Helper internal tidak dapat dipanggil role API. `expire_pending_bookings(integer)` diberi `EXECUTE` hanya ke `service_role` dan membatasi batch hingga 500. Jangan memanggilnya dengan anon/authenticated JWT.

`set_updated_at` adalah invoker dan execute dicabut dari role client. Trigger pembuatan profile adalah `SECURITY DEFINER` karena berjalan dari `auth.users`; search_path kosong, tabel fully-qualified, tidak membaca role dari metadata, dan execute dicabut dari role client. Operasi admin katalog dilakukan dari trusted database administration, bukan mobile key.

Public bucket membuat file dapat dibaca lewat public URL di luar RLS. Hanya aset katalog yang dipublikasi yang boleh masuk. pgTAP memeriksa grants, visibility metadata dan proteksi SQL internal. `scripts/test_supabase_storage.py` menguji ownership upload/update/delete/download lewat API dengan JWT user lokal; hasilnya menunggu CI.
