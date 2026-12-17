# Menjalankan Katalog Kendaraan Lokal

Dokumen ini memakai Local Supabase. Perintah di bawah tidak mereset database, tidak menghapus akun/avatar, dan tidak melakukan perubahan remote.

## Supabase lokal

Pastikan Docker berjalan, lalu dari root repository:

```bash
supabase start
supabase status
```

`supabase status` menampilkan key development. Jangan menyalin hasilnya ke issue, log, atau Git. Tidak perlu menjalankan `supabase db reset` untuk menggunakan data yang sudah ada.

## Booking backend Phase 6A

Migration booking menambah policy server-only, snapshots nullable untuk compatibility row lama, guard transisi status, RPC dan grants tanpa menghapus booking/catalog yang sudah ada. Sebelum menerapkan migration, pastikan project lokal yang dituju benar dan tidak sedang memakai active user stack. Jangan menjalankan migration pada stack aktif yang belum diaudit.

Untuk pengecekan pada stack disposable, gunakan project directory sementara dengan project_id Supabase unik, salin konfigurasi/migrations/seed yang diperlukan, lalu jalankan:

```bash
supabase start --workdir /path/to/selat-booking-disposable
supabase migration list --workdir /path/to/selat-booking-disposable
supabase migration up --workdir /path/to/selat-booking-disposable
```

Migration commands menargetkan Local Supabase secara default; jangan menambahkan flag `--remote`. Opsi `--local` tidak tersedia pada Supabase CLI 3.6.0. Jangan mereset atau menghapus volume stack pengembangan pengguna. Booking integration scripts juga mensyaratkan `SELAT_DISPOSABLE_SUPABASE=1`, endpoint localhost, dan key lokal; jangan set guard tersebut untuk active development data. GitHub Actions menjalankan suites pada Supabase disposable yang dibuat oleh workflow.

Setelah migration diterapkan pada stack disposable, jalankan:

```bash
supabase db lint --schema public --fail-on error --workdir /path/to/selat-booking-disposable
supabase test db --workdir /path/to/selat-booking-disposable
```

API suites: `python3 scripts/test_supabase_booking.py` dan `python3 scripts/test_supabase_booking_concurrency.py --rounds 3`, dengan environment endpoint/key dari stack disposable. Kedua suite membuat dan hanya membersihkan Auth/catalog/booking fixtures UUID yang mereka buat.

## Seed dan migration

Seed awal berada di `supabase/seed.sql`. Ia membuat lima manufacturer aktif, dua lokasi aktif, tujuh model aktif, satu model nonaktif, serta beberapa unit internal. Seed memasukkan deskripsi tujuh model; metadata foto baru dipublikasikan setelah file berhasil diunggah ke Storage.

Periksa migration yang tertunda terlebih dahulu:

```bash
supabase migration list --local
```

Jika memang ada migration lokal yang belum diterapkan, jalankan secara non-destructive:

```bash
supabase migration up --local
```

Perintah ini mempertahankan baris pengguna dan data yang sudah ada. Jangan gunakan reset pada stack pengembangan aktif.

## Foto demo bawaan (tujuh JPEG eksterior)

Referensi foto asli, SHA-1 sumber, nama fotografer dan lisensi terdapat di `supabase/catalog/demo_photos.json`. Gambar merupakan referensi model, bukan bukti warna, varian, atau kondisi unit rental. Script menghasilkan JPEG tanpa crop (maksimum 1600 × 1200), menghapus EXIF, dan membuat CREDITS.md. Foto tidak dibundel ke APK, tidak di-hotlink oleh Android, dan tidak dipublikasikan melalui SQL seed sebelum bytes tersedia. Gunakan foto milik sendiri bila katalog dipakai untuk bisnis nyata.

Dari root repository (Local Supabase berjalan):

```bash
python3 -m venv .venv-catalog
source .venv-catalog/bin/activate
python -m pip install -r scripts/requirements-demo-catalog.txt
eval "$(supabase status -o env | sed 's/^/export /')"
export SUPABASE_URL="$API_URL"
export SUPABASE_SERVICE_ROLE_KEY="$SERVICE_ROLE_KEY"
python scripts/bootstrap_demo_catalog.py --publish
```

Tidak perlu reset. Script memperbarui deskripsi fixture lama saja, menjaga data yang diedit manual, dan menolak primary image lain melalui bootstrap yang ada. File JPEG, checksum, manifest, credits ada di `supabase/catalog/photos/` (generated, tidak di-commit). Simpan folder tersebut agar byte output tetap sama saat rerun; hasil JPEG yang berbeda dapat memicu konflik primary yang disengaja. Workflow Demo Catalog Assets mencoba menghasilkan ZIP artifact dengan tujuh JPEG dan menguji upload/replay ke stack disposable. ZIP dapat diekstrak ke folder yang sama sebelum menjalankan script; checksum cache menghindari download ulang. Jika sumber gagal diunduh atau hash berbeda, script berhenti; jangan mengganti foto dengan placeholder diam-diam. Bukti upload lokal hanya tersedia setelah perintah publish berhasil. Seed SQL tetap tidak mengisi metadata gambar langsung. Jika database lokal sengaja direset, jalankan publish lagi.

## Memasukkan gambar katalog sendiri

Pilih foto yang Anda miliki hak penggunaannya (JPEG, PNG, atau WebP, maksimum 5 MiB). Simpan manifest lokal, misalnya `catalog-images.local.json` (file ini tidak perlu masuk Git):

```json
[
  {"car_id":"30000000-0000-4000-8000-000000000001","file":"/path/to/avanza.webp","primary":true,"sort_order":0},
  {"car_id":"30000000-0000-4000-8000-000000000001","file":"/path/to/avanza-interior.jpg","primary":false,"sort_order":1}
]
```

Sediakan endpoint lokal dan administrative key hanya di environment shell. Contoh memakai nilai yang dikeluarkan CLI tanpa mencetaknya:

```bash
eval "$(supabase status -o env | sed 's/^/export /')"
export SUPABASE_URL="$API_URL"
export SUPABASE_SERVICE_ROLE_KEY="$SERVICE_ROLE_KEY"
python3 scripts/seed_catalog_images.py catalog-images.local.json
```

Script menolak endpoint non-local, memeriksa UUID, MIME, ukuran, dan kendaraan aktif. ID fixture dan storage path deterministik. Upload memakai Storage API; metadata baru dipublikasikan setelah upload berhasil. Jika insert metadata gagal, object tetap ada dan script memberi tahu path tepatnya; script tidak menghapus object atau metadata yang bukan miliknya. Upload ulang file fixture yang sama aman.

Path menghasilkan bentuk `{car_id}/{image_id}.{ext}`. Metadata tersimpan pada `car_images` dengan urutan dan primary yang diberikan. Aplikasi Android tidak memerlukan dan tidak menerima service-role key. Jika belum ada foto, UI menampilkan ikon placeholder netral. Object pada bucket public tetap dapat diminta melalui URL publik walau metadata kemudian tidak lagi dipublikasikan; `is_published` mengatur katalog metadata, bukan authorization object.

Image ID sekarang diturunkan dari vehicle ID, nama file, dan SHA-256 isi file. Mengganti isi file dengan nama yang sama menghasilkan object/path baru agar versi lama tidak tertimpa. Upload ulang isi yang sama memakai path yang sama dan Storage API menerima `x-upsert: true`; rerun tidak menambah metadata duplikat. Jika manifest mengubah `primary` atau `sort_order` untuk file dan isi yang sama, script memperbarui metadata row milik fixture tersebut setelah upload. Primary baru ditolak jika row lain sudah menjadi primary. File/object lain tidak dihapus.

Jalankan regression eksekusi lokal tanpa Supabase menggunakan fixture PNG sintetis:

```bash
python3 scripts/test_seed_catalog_images.py
```

Suite ini memakai API fixture terisolasi dan memeriksa request, rerun, collision nama/isi, validasi, konsistensi metadata, primary, serta preservasi object tidak terkait. Workflow Supabase CI juga menjalankan `scripts/test_seed_catalog_images_integration.py` pada stack disposable yang baru dimulai oleh job CI. Suite itu menguji Storage upload/upsert, metadata PostgREST, unduhan public bytes, idempotency, content-addressed path dan penolakan anon. Jangan arahkan suite integration ke stack pengembangan aktif; suite mensyaratkan `SELAT_DISPOSABLE_SUPABASE=1` dan endpoint localhost.

Untuk memeriksa hasil tanpa mengubah data:

```bash
supabase db lint --schema public --fail-on error
supabase test db
```

Jalankan pemeriksaan API lokal dengan key anon. API catalog test membuat dan menghapus satu identitas Auth sementara miliknya sendiri; tidak memakai akun pengguna yang sudah ada:

```bash
python3 scripts/test_supabase_catalog.py
```

## Android debug

Untuk emulator Android, `10.0.2.2` mengarah ke host yang menjalankan Supabase lokal:

```bash
eval "$(supabase status -o env | sed 's/^/export /')"
SUPABASE_AUTH_ENABLED=true SUPABASE_URL=http://10.0.2.2:54321 \
SUPABASE_PUBLISHABLE_KEY="$PUBLISHABLE_KEY" \
  ./gradlew :app:assembleDebug
```

Jangan menaruh administrative key pada `local.properties` aplikasi Android. Login memakai akun Local Supabase yang sudah diverifikasi melalui Mailpit. Katalog dibaca anon/authenticated; RLS tetap mengontrol manufacturer, kendaraan, lokasi, gambar terpublikasi, dan penolakan akses unit fisik.
