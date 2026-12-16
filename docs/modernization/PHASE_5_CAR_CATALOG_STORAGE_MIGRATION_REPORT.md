# Phase 5 — Migrasi Katalog Kendaraan dan Storage

> Addendum Phase 5.1 (16 Desember 2026): audit dan remediasi parsial katalog/UI dicatat di [PHASE_5_1_UI_RESTORATION_AND_CATALOG_REMEDIATION_REPORT.md](PHASE_5_1_UI_RESTORATION_AND_CATALOG_REMEDIATION_REPORT.md). Restorasi original UI belum selesai; readiness tetap **NOT READY FOR PHASE 6**. Historical evidence Phase 5 di bawah ini tidak dihapus.

Tanggal validasi: 16 Desember 2026  
Branch: `main`  
HEAD awal: `f13457b38fc996771cebc6799a3eafd2c45555a9` (`fix: handle secure email change callbacks`)  
Status kesiapan Phase 6: **NOT READY FOR PHASE 6**

## 1. Ringkasan eksekutif

Fondasi katalog Supabase dan layar katalog Supabase sudah ditambahkan. Domain katalog terpisah dari model Firebase lama; PostgREST membaca manufacturer, kendaraan aktif, gambar terpublikasi, serta lokasi aktif. Katalog mendukung pencarian nama kendaraan/manufacturer, filter UUID manufacturer dan tipe, halaman terbatas, detail berbasis UUID, gambar Storage publik, lokasi umum, serta alur Home dan profil Supabase. Layar transaksi legacy diblokir pada build Supabase.

Tidak ada booking, reservasi unit, pemeriksaan tanggal, atau pembayaran. Tidak ada migration schema baru, project Cloud, remote migration, reset database lokal, penghapusan data pengguna, commit, atau push. Database lint, 84 pgTAP assertions, 55 Auth/Profile assertions, 18 Storage assertions, 57 Catalog API assertions dan BuildConfig checks lokal lulus. Kedua mode Android telah melewati build, unit test, dan lint pada proses validasi lokal; workflow GitHub terbaru dan runtime UI pada emulator belum diverifikasi setelah perubahan. Karena validasi perangkat, CI GitHub, unit test khusus repository/ViewModel, serta bootstrap image nyata belum dibuktikan, Phase 6 belum siap.

## 2. Baseline repository

- Branch `main`; working tree bersih sebelum pekerjaan; HEAD awal di atas lebih baru dari referensi Phase 4.1 `22462423d85e2b832113c0bb071924ab4bb231f9`.
- Laporan Phase 4, Phase 4.1, database design/dictionary, RLS, Storage, Firebase migration strategy, migration, seed, tests, scripts, dan workflow diperiksa.
- Working tree berisi perubahan Phase 5 yang belum di-commit. Tidak ada push atau perubahan riwayat Git.
- App ID, `minSdk 26`, XML/ViewBinding, Koin, Supabase Kotlin, Firebase Analytics/Crashlytics, dan Google Maps tidak diganti.

## 3. Preflight Phase 4 dan Secure Email Change

| Pemeriksaan | Status | Bukti |
|---|---|---|
| Fix callback sudah ada pada HEAD | PASSED | HEAD adalah commit `fix: handle secure email change callbacks`; tidak dibuat ulang. |
| Callback informational tidak menjadi kegagalan auth | PASSED (source + unit) | `AuthCallback.EmailChangeInformation` memicu `refreshAuthIdentity()`, token fragment tidak ditukar sebagai sesi; regression parser tetap berjalan pada app unit test. |
| Konfirmasi pertama tidak logout | PASSED (Auth API lokal) | `scripts/test_supabase_auth_profile.py`: login/email lama tetap valid dan UUID sama setelah link lama. |
| Kedua alamat dikonfirmasi | PASSED (Auth API lokal) | Link lama dan link baru masing-masing diterima; email baru menjadi identity setelah link kedua. |
| Sinkronisasi Auth identity | PASSED (Auth API lokal), NOT VERIFIED (Android callback runtime) | Email baru terlihat melalui Auth API; refresh identity app ditinjau statis, belum diuji melalui perangkat. |
| PKCE dan recovery gate | PASSED (source + unit) | Hanya `code` query yang diproses SDK; recovery ditandai sebagai `PasswordRecovery` dan tetap menuju shell pemulihan. |
| Authentication concurrency residual | NOT VERIFIED sepenuhnya | Lease/account guard dan invalidation tetap ada. Account switching/session refresh serentak dan callback UI belum diuji pada perangkat; tidak ditemukan defect kritis dari source audit. |

Supabase CLI lokal mengeluarkan warning bahwa `auth.email.secure_email_change` tidak dikenali config parser versi terpasang. Kunci/config dipertahankan sesuai keputusan proyek; perilaku dua konfirmasi API lokal lulus. Konfigurasi stack/runtime selain lokal belum diverifikasi.

## 4. Android CI BuildConfig regression

Root cause yang dikhawatirkan sesuai dengan job matrix: environment `SUPABASE_URL` dan publishable key tetap diwariskan ke kasus negatif. `scripts/validate_android_build_config.sh` sekarang menghapus `SUPABASE_AUTH_ENABLED`, URL, dan key dari environment proses khusus untuk skenario missing configuration, sambil mempertahankan assertion fail-closed. Negative test tidak dihapus atau dilonggarkan.

`bash scripts/validate_android_build_config.sh true` lulus ketika caller mengekspor seluruh matrix variable Supabase. Mode false juga dijalankan pada salinan proyek dengan konfigurasi terisolasi. GitHub run baru tidak ada karena perubahan belum di-push; status Actions adalah `NOT VERIFIED`.

## 5. Audit katalog legacy

Legacy `Car` memadukan data tampilan dengan `available`, `rating`, koordinat, lokasi, dua URL foto, harga `Int`, dan tiga spesifikasi generik. Mapper Firestore mengandalkan nama field/provider. Query manufacturer/type terbatas pada enum tetap, search Firestore prefix, dan availability berasal dari snapshot dokumen. `DetailCarActivity` mengaktifkan checkout berdasarkan angka stok serta menampilkan rating/spec lama; `LocationCarActivity` selalu membuat marker dari koordinat snapshot.

Schema relational memisahkan `manufacturers`, `cars`, `car_images`, `rental_locations`, dan `car_units`. Tidak ada relasi katalog-ke-lokasi selain melalui unit fisik. Karena itu Phase 5 tidak memetakan unit ke availability, tidak membuat rating/koordinat/spec sintetis, dan tidak membawa snapshot legacy masuk ke detail Supabase.

## 6. Pemetaan field

| Data domain baru | Sumber relasional | Perilaku |
|---|---|---|
| `CarCatalogItem.id` | `cars.id` | UUID string tervalidasi. |
| `manufacturer` | `manufacturers.id/name/slug` | UUID, nama tampilan, slug stabil. Hanya manufacturer aktif melalui RLS. |
| `name`, `vehicleType` | `cars.name/vehicle_type` | Tipe di-trim/lowercase, tidak dibatasi enum Sedan/SUV. |
| `productionYear`, `transmission`, `fuelType`, `description` | Kolom nullable `cars` | Nullable tetap nullable. |
| `seatingCapacity` | `cars.seating_capacity` | Integer. |
| `dailyRate` | `cars.daily_rate bigint` | `Long`; harga IDR integer, diformat per hari. |
| `images` | `car_images` + bucket `car-images` | Metadata published, sort `(sort_order,id)`, URL dibentuk dari Storage SDK. |
| `RentalLocation` | `rental_locations` | Alamat/kota/provinsi dan koordinat nullable; hanya aktif. |
| Availability/rating/spec generik | Tidak ada sumber | Tidak dimodelkan. |

`Car`, `Manufacturer` enum, `CarImage`, `Spec` lama dipertahankan sebagai adapter/kontrak Firebase dan transaksi. Model baru `CarCatalogItem`, `CatalogManufacturer`, `CatalogCarImage`, `RentalLocation`, filter, dan page tidak mengimpor Android/Firebase/Supabase SDK.

## 7. Domain dan repository Supabase

`ICarCatalogRepository` menyediakan manufacturer, halaman kendaraan, detail UUID, dan lokasi. `SupabaseCarCatalogRepository` menggunakan singleton Supabase dari Koin; tidak membuat client per request. Hasil memakai `Resource`/`AppError`, loading, empty success, not found, invalid input/data, unauthorized, timeout, dan network path. Cancellation diteruskan.

Kendaraan dimuat dengan relational selection `manufacturer:manufacturers!inner(...)` dan `images:car_images(...)`; tidak ada N+1. RLS membatasi active car/manufacturer/published image. Semua urutan memiliki tie-breaker ID. Halaman dibatasi 1–50 row dan mengambil satu row ekstra untuk menentukan offset selanjutnya.

Pencarian memangkas whitespace. Pengujian lokal menunjukkan OR PostgREST langsung antara `cars.name` dan field embedded manufacturer menghasilkan HTTP 400. Implementasi karena itu mencari UUID manufacturer aktif terlebih dahulu melalui builder SDK, kemudian memakai typed OR antara `cars.name` dan `cars.manufacturer_id`. Input tidak disusun sebagai filter syntax mentah. Kombinasi search dan filter diterapkan pada query kendaraan.

## 8. Koin dan isolasi backend

Binding `ICarCatalogRepository`, `CarCatalogUseCase`, dan ViewModel katalog hanya ditambahkan pada `SUPABASE_AUTH_ENABLED=true`. Binding Firestore lama tetap tersedia untuk mode Firebase dan tidak di-resolve oleh repository katalog Supabase. Tidak ada fallback Supabase ke Firebase. `SUPABASE_AUTH_ENABLED` tidak di-rename lintas proyek.

## 9. Manufacturer, tipe, search, dan pagination

Manufacturer berasal dari tabel aktif, identifier filter adalah UUID. Tipe tidak dipatok ke daftar lama; hasil backend dinormalisasi dan opsi UI dibangun dari katalog yang termuat. Search menggunakan `ilike` case-insensitive dan menangani query kosong. Filter manufacturer, tipe, dan search dapat digabungkan.

ViewModel membatalkan pencarian sebelumnya, debounce 300 ms, menjaga generation agar hasil stale tidak mengganti query terbaru, dan deduplikasi ID pada append. Scroll bawah meminta halaman berikut; refresh/filter baru mengatur offset ke awal. API lokal memverifikasi filter UUID, tipe, search nama/pabrikan, gabungan filter dan halaman yang tidak tumpang tindih.

Opsi tipe UI saat ini dihimpun dari halaman katalog yang sudah dimuat, bukan endpoint distinct terpisah; tipe yang baru muncul pada halaman lebih jauh belum tentu tersedia sebagai pilihan sebelum dimuat. Ini technical debt untuk katalog besar.

## 10. Storage dan lifecycle gambar

URL object publik dibuat dengan `client.storage.from("car-images").publicUrl(relativePath)`. Tidak ada hostname cloud/Firebase yang disimpan. DTO hanya menerima image metadata terpublikasi; pemilihan primary deterministik, gallery berurutan, serta kegagalan satu gambar jatuh ke ikon placeholder tanpa menggagalkan detail. Glide dipakai untuk kartu, hero, dan galeri.

Bucket dan policy historis tidak diubah. Storage API test lokal membuktikan object car-image publik, client write ditolak, dan private avatar tetap tertutup. Metadata `is_published` bukan authorization object: object public tetap dapat dibuka langsung bila metadata di-unpublish; keterbatasan ini dicatat.

Stack lokal saat ini belum memiliki image katalog berlisensi, sehingga fallback ikon digunakan. Foto mobil nyata tidak dibuat atau diambil dari internet.

## 11. Bootstrap gambar pengembangan

`scripts/seed_catalog_images.py` menerima manifest lokal berisi UUID mobil dan file milik pengguna, menolak endpoint bukan HTTP loopback, menggunakan `SUPABASE_SERVICE_ROLE_KEY` hanya untuk Storage API/PostgREST administratif, memvalidasi MIME/ukuran/UUID, membuat ID/path deterministik, upload sebelum insert metadata, dan tidak menghapus object/row lain. Upload ulang fixture identik aman. Jika upload berhasil namun insert gagal, object dipertahankan dan path dilaporkan.

Bootstrap belum dijalankan karena belum ada foto yang diberikan/dipilih. Tidak ada administrative key di Android atau source. Cara memberi foto dan verifikasi tercatat di `docs/database/LOCAL_CATALOG_SETUP.md`.

## 12. Rental locations dan Maps

Layar lokasi membaca data aktif umum dan menampilkan alamat saat Maps tidak berfungsi. Marker dibuat hanya jika latitude/longitude tersedia dan berada dalam rentang valid. Tidak ada default coordinate dan tidak ada klaim lokasi model kendaraan; relasi unit tetap privat. Google Maps implementation/key lama tidak diubah.

Lokasi spesifik kendaraan dan ketersediaan unit pada lokasi ditunda ke Phase 6. Tidak ada projection/RPC baru atau akses client ke `car_units`.

## 13. Home, profil, dan navigasi

Splash authenticated Supabase kini menuju `HomeActivity`, yang membuka katalog Supabase; PasswordRecovery tetap menuju account recovery shell. Login/registrasi dengan session menuju Home. Home menampilkan nama pengguna, avatar melalui jalur authenticated private download, pencarian, manufacturer/tipe, katalog, lokasi, loading/empty/error/retry, dan profil Supabase.

Detail menerima UUID, membaca ulang kendaraan aktif, dan tidak memakai snapshot legacy. Layar checkout tidak ditampilkan. `DetailCarActivity`, Search/Pick/Location legacy, Payment, transaksi, payment method, PIN, login history, dan profile legacy diarahkan ke katalog atau shell Supabase bila diakses pada build Supabase. Firebase mode tetap menggunakan flow lama.

Navigation/auth tests khusus Android belum ditambahkan dan jalur ini belum dijalankan pada emulator. Source gate dan kedua konfigurasi compile.

## 14. Batas booking dan availability

Supabase detail hanya menyatakan bahwa pemeriksaan tanggal tersedia pada tahap pemesanan. Tidak ada pembacaan `car_units`, angka availability, stock decrement, reservation, booking, checkout, balance, atau payment. Legacy transactional screens memiliki gate mode Supabase.

## 15. Database dan keamanan

Tidak ada migration baru dan tidak ada perubahan historis migration. `supabase/seed.sql` menambah manufacturer nonaktif serta car aktif yang terkait manufacturer nonaktif untuk menguji isolasi; seed lokal aktif tidak diterapkan ulang. `rls_test.sql` menambah lima assertions: inactive manufacturer, active car dengan parent nonaktif, published image, unpublished image. Total suite menjadi 84.

Tidak ada policy/grant dilonggarkan. 57 API assertions menguji akses anon/authenticated, active/inactive, filter/search/pagination, detail, locations, penolakan mutation dan `car_units`. No service role pada Android, dynamic SQL, SECURITY DEFINER baru, atau sensitive logging.

## 16. Hasil Android unit/build/lint

Perintah berikut dijalankan untuk mode Firebase legacy dan Supabase migration:

```text
:app:assembleDebug :app:assembleRelease
:app:testDebugUnitTest :core:testDebugUnitTest
:app:lintDebug :core:lintDebug
```

Hasil matrix lokal: **PASSED** untuk kedua konfigurasi setelah memperbaiki kompilasi lokasi. Unit test yang ada tetap lulus; callback suite Phase 4.1 ikut dijalankan. Tidak ada dedicated unit suite baru untuk query mapping, repository exception/cancellation, ViewModel generation/pagination, atau navigation; cakupan tersebut berstatus `NOT VERIFIED`, sedangkan perilaku API diuji terpisah.

## 17. Database dan API test

| Suite | Hasil lokal |
|---|---|
| `supabase db lint --schema public --fail-on error` | PASSED, tidak ada schema error. |
| `supabase test db` | PASSED, 84 assertions di 5 file. Stack aktif tidak di-reset; seluruh pgTAP test memakai transaksi/rollback. |
| `scripts/test_supabase_auth_profile.py` | PASSED, 55 assertions termasuk konfirmasi email dan secure email change dua langkah. |
| `scripts/test_supabase_storage.py` | PASSED, 18 assertions termasuk avatar private dan image public. |
| `scripts/test_supabase_catalog.py` | PASSED, 57 assertions; fixture Auth sementara milik suite dihapus kembali. |
| Bootstrap image nyata | NOT VERIFIED; belum ada sumber foto. |
| Android Supabase SDK ↔ local API runtime | NOT VERIFIED; API script menggunakan HTTP secara langsung, bukan app/device. |

## 18. GitHub Actions

Workflow Android tetap memiliki matrix Firebase dan Supabase. Workflow Supabase kini mencakup path catalog API/bootstrap script dan menjalankan catalog API suite setelah migration/seed dan Auth/Storage test pada runner disposable. Workflow CI memakai reset hanya pada stack runner sekali pakai.

Remote GitHub Actions setelah perubahan belum ada karena tidak dilakukan push/dispatch. Status dua workflow: `NOT VERIFIED` di GitHub. Build/test/lint lokal bukan bukti status Actions.

## 19. Manual runtime

Emulator terdeteksi, namun package Selat sudah terpasang dan menyimpan data lokal. APK tidak ditimpa dan data app tidak dihapus. Karena itu login → Home, restoration, filter, search, detail/gallery, Maps, tema, retry, keyboard, avatar, account switching, logout, dan deep-link runtime semuanya **NOT VERIFIED**.

Checklist manual setelah pengguna memilih waktu pengujian:

1. Login Supabase, session restore, logout dan account switching.
2. Secure email change melalui link lama lalu baru; pastikan tetap login dan email/profile identity sinkron.
3. Home: nama/avatar, manufacturer dinamis, semua tipe, search nama/pabrikan, combined filter, no result, paging, retry.
4. Detail: tarif IDR/hari, nullable specs, urutan gallery, gambar hilang/gagal, kendaraan nonaktif.
5. Lokasi: alamat tanpa Maps, marker koordinat valid, tanpa marker jika koordinat null/tidak valid, lokasi nonaktif tersembunyi.
6. Pastikan profile private avatar berfungsi dan direct legacy checkout/transaksi/PIN tidak terbuka pada build Supabase.
7. Firebase build tetap membuka perilaku legacy; ulangi loading/empty/error pada light/dark mode.

## 20. File berubah

Daftar akhir diperiksa melalui `git status`, `git diff --stat`, dan `git diff`. Kelompok perubahan: domain catalog baru; adapter Supabase dan DI; layar Home/detail/lokasi dan XML/placeholder; auth/navigation gates; seed dan pgTAP; catalog API test dan image bootstrap; Android BuildConfig validation; Supabase CI; dokumentasi Phase 5 dan setup lokal.

## 21. Breaking changes

- Supabase login/session restoration kini menampilkan katalog/Home, bukan sementara account shell.
- Pada build Supabase, legacy screens yang memuat katalog/booking/payment/PIN/profil Firebase tidak dapat digunakan dan kembali ke Home atau Supabase account shell.
- Firebase legacy build mempertahankan navigasi lama.
- Tidak ada perubahan schema API atau format data Firestore.

## 22. Technical debt

- Dedicated Android repository/ViewModel/navigation tests belum ditambahkan.
- Supabase SDK query/image rendering belum dibuktikan melalui app runtime.
- Tipe filter disusun dari hasil yang sudah termuat, belum memakai distinct backend query.
- Tidak ada foto katalog fixture berlisensi pada stack saat ini; bootstrap script belum dijalankan.
- Maps runtime/key dan accessibility/visual light-dark belum diuji.
- Belum ada workflow CI GitHub pascaperubahan.
- Auth concurrency/avatar upload cleanup residual dari Phase 4.1 masih memerlukan runtime dan targeted stress tests.

## 23. User actions required

- Pilih foto kendaraan yang hak penggunaannya jelas dan jalankan prosedur di `LOCAL_CATALOG_SETUP.md` bila ingin mengisi gallery lokal.
- Jalankan manual runtime checklist pada emulator yang disiapkan untuk pengujian; jangan menghapus data emulator/app yang menyimpan akun lokal.
- Push/PR hanya bila diotorisasi; GitHub Actions harus selesai sebelum sign-off. Tidak ada push/commit yang dilakukan.

## 24. Acceptance criteria

| Kriteria | Status | Bukti atau batas |
|---|---|---|
| Repository/domain Supabase, mode terpisah, dynamic manufacturer/catalog | PASSED | Source, build dua mode, 57 API assertions. |
| Search manufacturer/vehicle dan combined filters | PASSED | Typed UUID resolution dan API assertions. |
| Pagination dan detail ID-based | PASSED (API/source); NOT VERIFIED (UI runtime) | 57 API assertions, deterministic offset/order. |
| Domain ID UUID, rate Long, nullable fields, tanpa fake availability/rating/specs | PASSED | Source mapping dan no-availability detail. |
| Storage URL, published metadata, deterministic gallery, placeholder | PASSED (static/API policy); NOT VERIFIED (Android runtime) | 18 Storage API, RLS tests; belum ada asset catalog. |
| Reproducible bootstrap | PASSED (static review); NOT VERIFIED (execution) | Script upload-first, idempotent path dan local-only gate. |
| Home/profile/navigation/auth callback | PASSED (source/build); NOT VERIFIED (device) | BuildConfig matrix, callback unit/API, belum runtime. |
| Availability/checkout/physical units protected | PASSED | 84 pgTAP + 57 API checks; Supabase route legacy guarded. |
| Android regression tests + CI | PASSED lokal / NOT VERIFIED GitHub | Unit/build/lint dua mode lulus; remote workflow belum dijalankan. |
| Manual runtime | NOT VERIFIED | App terpasang tidak ditimpa demi menjaga data. |
| No booking/payment implementation | PASSED | Tidak ditambahkan. |

## 25. Breaking/migration status

Tidak ada migration database baru, sehingga prosedur `supabase migration up --local` tidak diperlukan untuk source Phase 5 ini. Penambahan seed baru hanya akan diterapkan pada database disposable yang di-reset; local stack aktif tidak disinkronkan dengan reset.

## 26. Readiness assessment

**NOT READY FOR PHASE 6.** Catalog API, database security, dan build matrix lokal memiliki bukti lulus. Gate Phase 6 masih tertutup karena validasi Android runtime, workflow GitHub pascaperubahan, dedicated repository/ViewModel regression tests, serta penggunaan Storage image melalui app belum diverifikasi; fitur filter tipe juga belum memberi distinct list untuk seluruh katalog tanpa pemuatan halaman. Tidak ada critical security bypass yang ditemukan, tetapi bukti penerimaan belum lengkap.

## 27. Perubahan yang tidak dilakukan

Tidak ada booking engine, tanggal ketersediaan, unit reservation, checkout/payment, fake balance, Cloud Supabase, remote migration, reset local DB, penghapusan akun/avatar, penghapusan Firebase, perubahan application ID/minSdk, commit, atau push.

## 28. Perintah dan validasi final

Hasil aktual yang dikumpulkan: Android matrix dua mode, BuildConfig script dua mode (termasuk pemanggil yang mewariskan environment Supabase), database lint, pgTAP 84, Auth/Profile API 55, Storage API 18, Catalog API 57, dan diff hygiene. GitHub Actions dan runtime manual tetap `NOT VERIFIED`.

## 29. Recommended commit

`feat: migrate car catalog and vehicle images to Supabase`

Tidak ada commit yang dibuat.

## 30. Referensi

- Setup lokal: [`docs/database/LOCAL_CATALOG_SETUP.md`](../database/LOCAL_CATALOG_SETUP.md)
- BuildConfig regression: [`scripts/validate_android_build_config.sh`](../../scripts/validate_android_build_config.sh)
- Catalog API: [`scripts/test_supabase_catalog.py`](../../scripts/test_supabase_catalog.py)
- Image upload bootstrap: [`scripts/seed_catalog_images.py`](../../scripts/seed_catalog_images.py)
