# Desain Supabase Storage

| Bucket | Access | Batas | MIME | Penggunaan |
|---|---|---:|---|---|
| `car-images` | Public | 5 MiB | image/jpeg, image/png, image/webp | Aset katalog yang dipublikasikan |
| `avatars` | Private | 2 MiB | image/jpeg, image/png, image/webp | Foto profil privat |
| `booking-documents` | Belum dibuat | — | — | Evaluasi setelah kebutuhan dokumen diputuskan |

Path katalog `{car_id}/{image_id}.webp` di bucket `car-images`. Path avatar `{user_id}/{image_id}.webp` di bucket `avatars`. Tabel menyimpan path relatif di dalam bucket; nama bucket tidak diulang. Constraint profile dan policy Storage membatasi avatar ke tepat dua segmen path dengan folder pertama sebagai UUID pemilik. Filename asli tidak digunakan.

Policy avatar membatasi baca/tulis/update/delete ke folder pertama sama dengan `auth.uid()`. Path versioned mempertahankan gambar lama sampai profile menunjuk versi baru; cleanup object yatim adalah tugas Phase 4. Katalog hanya public read; client biasa tidak punya policy write.

Storage MIME/size metadata bukan validasi konten. Upload production perlu decode/validasi format, ukuran aktual dan dimensi. Test yang disiapkan memeriksa konfigurasi bucket serta policy metadata; request upload, overwrite, signed URL dan cross-user download belum teruji. URL public pada bucket katalog memang dapat diakses tanpa RLS.
