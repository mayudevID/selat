# Matriks RLS dan Grants

| Tabel / resource | anon | authenticated | Operasi trusted | Test |
|---|---|---|---|---|
| profiles | Deny | SELECT own; UPDATE kolom yang diizinkan pada own row | Profile trigger / administrasi terbatas | own update dan cross-user denial |
| manufacturers | SELECT aktif | SELECT aktif | Kelola katalog | policy query |
| rental_locations | SELECT aktif | SELECT aktif | Kelola lokasi | policy query |
| cars | SELECT car dan merek aktif | Sama | Kelola katalog | active/inactive dan price-write tests |
| car_images | SELECT image/car/merek terbit | Sama | Kelola katalog | grants dan Storage API client-write tests |
| car_units | Deny | Deny | Kelola inventory | grant/RLS inspection |
| bookings | Deny | SELECT own | Create/transisi oleh operasi trusted fase mendatang | ownership/status/direct-write tests |
| payments | Deny | SELECT kolom client-safe melalui booking milik sendiri | Payment verification fase 7 | ownership/direct-write/column grant test |
| Storage avatars | Deny | CRUD hanya folder user sendiri | Proses admin tepercaya | bucket/policy metadata |
| Storage car-images | Public read | Public read | Write/delete katalog | bucket/policy metadata |

Tabel aplikasi diberi RLS. `authenticated` tidak mendapat insert/update/delete pada katalog, booking, atau payment. `car_units` tidak punya grant client atau policy. Payment client tidak dapat membaca kolom provider, provider transaction ID, atau idempotency key. Profile update memakai column-level grant, dan policy `USING` serta `WITH CHECK` mengikat `auth.uid()` ke ID baris. Tidak ada admin role berbasis email atau user metadata.

`set_updated_at` adalah invoker dan execute dicabut dari role client. Trigger pembuatan profile adalah `SECURITY DEFINER` karena berjalan dari `auth.users`; search_path kosong, tabel fully-qualified, tidak membaca role dari metadata, dan execute dicabut dari role client. Operasi admin katalog dilakukan dari trusted database administration, bukan mobile key.

Public bucket membuat file dapat dibaca lewat public URL di luar RLS. Hanya aset katalog yang dipublikasi yang boleh masuk. pgTAP memeriksa grants, visibility metadata dan proteksi SQL internal. `scripts/test_supabase_storage.py` menguji ownership upload/update/delete/download lewat API dengan JWT user lokal; hasilnya menunggu CI.
