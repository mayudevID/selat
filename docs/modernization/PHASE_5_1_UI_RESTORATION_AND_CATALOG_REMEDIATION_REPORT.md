# Phase 5.1 — Audit dan Remediasi Katalog Selat

Tanggal pemeriksaan: 16 Desember 2026  
Branch: `main`  
Baseline: `da656e453642dbf0198318ff479c6d442dc8bf40`  
Status keseluruhan: **NOT READY FOR PHASE 6**

## 1. Ringkasan eksekutif

Audit mengonfirmasi bahwa regresi UI Phase 5 berasal dari pembuatan tiga layar katalog baru dengan XML minimal, sementara `HomeActivity`, `SearchCarActivity`, `PickCarActivity`, `DetailCarActivity`, `LocationCarActivity`, dan profil original dialihkan atau diblokir untuk mode Supabase. Perubahan ini menghilangkan branding, komposisi, kartu, animasi, dan alur navigasi Selat yang sudah ada. Kompilasi tidak membuktikan parity visual.

Pada pekerjaan ini, Home, Search, dan Detail untuk Supabase dihubungkan ke layouts/kartu original Selat. Home memakai banner, carousel, animasi dan kartu original; Search memakai screen dan result row original; Detail memakai hierarchy original, mengisi field katalog dan menyembunyikan informasi yang tidak didukung. Filter tipe kini independen dari hasil/halaman, pilihan dipertahankan, dan pagination failure menyimpan item serta menyediakan retry offset. Kompilasi, unit test yang tersedia, full Android matrix lokal dua mode dan 214 database/API assertions lulus.

**Restorasi layar original belum selesai.** Pick/selection kini menggunakan `PickCarActivity` dan layout original dengan manufacturer UUID serta tipe dinamis; runtime verifikasi alur filter lengkap belum dilakukan. Supabase Home kini membuka original `ProfileActivity`; menu PIN/keamanan, transaksi, pembayaran dan badge Free User yang tidak didukung disembunyikan, sedangkan operasi account tetap tersedia di shell callback/edit. Location masih memakai layar katalog sementara. Home → Search nama → Detail UUID berhasil dijalankan di emulator dengan data lokal. Screenshot baseline pembanding dan persetujuan visual belum ada; image bootstrap dan dedicated repository/ViewModel/navigation tests belum dilakukan. Karena itu readiness adalah **NOT READY FOR PHASE 6**.

## 2. Baseline dan bukti Phase 5

- HEAD awal/akhir pekerjaan adalah `da656e4` pada `main`; working tree bersih sebelum perubahan.
- Riwayat menunjukkan Phase 5 menambahkan `CatalogHomeActivity`, `CatalogDetailActivity`, `CatalogLocationsActivity`, adapter dan empat layout katalog minimal, serta mengubah guard Activity original agar mengarahkan pengguna ke layar tersebut.
- Laporan Phase 5 mencatat 84 pgTAP, 55 Auth/Profile API, 18 Storage API, 57 Catalog API assertions, serta build/test/lint lokal dua mode sebagai lulus saat itu. Keempat suite DB/API dan matrix Android lokal dua mode juga dijalankan ulang pada pekerjaan ini dan lulus.
- GitHub Actions pascaperubahan Phase 5 berstatus `NOT VERIFIED` di laporan Phase 5 karena tidak ada push/dispatch; tidak ada status workflow commit baru pada pemeriksaan ini.
- APK Supabase debug diperbarui dengan `adb install -r`, mempertahankan app data. Home → Search → Detail diuji pada emulator tanpa uninstall/clear data.

## 3. Root cause dan audit visual original

Phase 5 menggunakan `activity_catalog_home.xml` berupa `LinearLayout` dengan greeting, tombol profil, `EditText`, Spinner, daftar kartu, dan teks status generik. Detail memakai ScrollView sederhana, satu gambar utama, teks detail, dan tombol kembali. Layar lokasi juga memakai layout sementara. Original `activity_home.xml` memakai BouncyNestedScrollView, search entry point, banner profil, carousel merek, heading kategori, kartu kendaraan horizontal, loading indicators, retry card, Montserrat, palette dan spacing original, serta urutan animasi. Original Search/Pick/Detail/Profile/Location juga mempunyai layouts, komponen dan alur khusus.

| Screen | Original implementation (terverifikasi di parent/history) | Phase 5 implementation | Restoration plan/status |
|---|---|---|---|
| Home | `HomeActivity` + `activity_home.xml`, banner/carousel/kategori/kartu/animasi | `CatalogHomeActivity` + layout linear generik | Dipulihkan di source ke original layout dan card; Sedan terpisah, kategori lain dikelompokkan di section kedua; cek runtime masih perlu |
| Search | `SearchCarActivity` + layout/list result dan initial/loading behavior | Input inline pada Home sementara | Original screen/row + query Supabase; pencarian `Avanza` berhasil pada emulator |
| Vehicle selection | `PickCarActivity`, collapsing toolbar, logo selector dan spinner | Spinner pada Home sementara | Dipulihkan pada Supabase mode memakai Activity/layout original, dynamic manufacturer UUID dan opsi tipe; runtime filter behavior belum diverifikasi |
| Detail | `DetailCarActivity`, MotionLayout, hero image, brand/spec/price hierarchy | ScrollView dan text details generik | Original layout/UUID retrieval; detail tampil pada emulator, foto memakai fallback karena fixture tanpa foto |
| Locations | `LocationCarActivity`, Maps dan header original | Layout lokasi sementara | Belum direstorasi; gunakan original map UI dan rental locations aktif |
| Profile | `ProfileActivity`/`DetailProfileActivity` + edit flow original | Supabase account shell | Original ProfileActivity menjadi entry point; account edit/callback shell tetap dipakai untuk operasi supported dan recovery |

Tidak ditemukan screenshot baseline yang dapat dipakai untuk pixel comparison pada repository. Analisis di atas adalah source/layout comparison, bukan bukti visual runtime.

## 4. Perubahan implementasi dalam pekerjaan ini

### Home, Search, dan Detail

Supabase Home kini render `activity_home.xml`; manufacturer aktif ditampilkan dari query repository, nama/avatar dari profile (avatar diunduh melalui jalur private), vehicle image dan rate berasal dari katalog. Data Sedan ditampilkan pada section original Sedan; seluruh tipe lain yang termuat dikelompokkan pada section original kedua dengan label tipe dinamis. Tombol Search tetap masuk ke `SearchCarActivity`; manufacturer dan category entry points membuka katalog dengan filter stable ID/value. Katalog Home masih satu halaman; daftar di Home belum memuat pagination otomatis.

Search menggunakan `activity_search_car.xml` dan row katalog dengan gaya Selat. Input kosong tidak mengirim query kosong ke seluruh katalog dan membatalkan request aktif; input nonempty memakai debounce/cancel/generation di ViewModel. Scroll meminta halaman berikutnya. Detail menerima UUID, memuat data ulang dan menggunakan `activity_detail_car.xml`; fake rating, inventory, location association dan checkout disembunyikan. Transmission, kapasitas, fuel, description, tarif dan primary published image berasal dari record katalog.

Emulator manual setelah APK update membuka Home dari sesi Supabase tersimpan, menampilkan manufacturer/kartu Local Supabase, mencari `Avanza`, membuka result dan merender Detail original dengan harga/spesifikasi aktual. Gambar katalog memakai fallback karena fixture lokal tidak punya foto; avatar private profil berhasil dirender. Screenshot parity approval belum ada. Screenshot inspeksi tidak disimpan karena memuat nama/avatar pengguna. Filter gabungan, pagination/retry, empty/error, variasi tema/keyboard dan account switch belum dites.

### Filter tipe dan manufacturer

`ICarCatalogRepository` kini menyediakan `getVehicleTypes()`. Supabase repository mengambil hanya `vehicle_type` kendaraan aktif yang dapat dibaca melalui RLS, dalam halaman terurut dan terbatas per request, lalu menormalisasi serta mendeduplikasi nilainya. Sumber opsi tidak bergantung pada query, manufacturer terpilih atau offset katalog.

Activity menjaga pilihan manufacturer/tipe ketika adapter diperbarui dan memulihkan query serta filter saat recreation. Callback programmatic selama update adapter ditahan agar tidak mengirim request berulang. Tidak ada migration, RPC, akses `car_units`, atau perubahan RLS.

### Pagination

Kegagalan pemuatan halaman berikutnya tidak lagi menulis `Resource.Error` ke state katalog utama; hasil yang telah terkumpul tetap ada. Error pagination terpisah dan tombol retry meminta kembali offset yang masih tersimpan. Filter baru/refresh membersihkan error dan membatalkan request lama; deduplikasi item berdasarkan UUID tetap berlaku.

Model state belum sepenuhnya memisahkan initial/refresh/loading-more/end-of-list menjadi satu state eksplisit; UI shell masih memakai indikator umum. Ini menyisakan pekerjaan dan pengujian khusus.

### Search dan repository

Debounce 300 ms, pembatalan request terdahulu, generation guard, trim query dan typed SDK filters sudah ada sebelum pekerjaan ini dan tetap dipertahankan. Matching nama manufacturer masih memakai pencarian manufacturer UUID yang dibatasi `limit(100)`; batas ini berpotensi menghilangkan hasil pada katalog manufacturer yang sangat besar dan belum diperbaiki atau diuji special-character secara menyeluruh pada SDK. Error mapping dan query mapping juga belum memiliki test repository khusus.

### Storage dan bootstrap

Integrasi URL publik, filtering metadata published, urutan gambar dan placeholder tetap seperti Phase 5. Bootstrap script ditinjau pada laporan Phase 5 tetapi tidak dieksekusi dalam pekerjaan ini. Pengujian upload, content signature, MIME, size, rerun, collision nama file dan perlindungan image yang ada berstatus **NOT VERIFIED**. Tidak ada object gambar yang diubah.

### Auth dan navigation

Auth callback, recovery, secure email change dan session isolation tidak diubah. Supabase Home membuka original ProfileActivity; auth loss mengarahkan ke Login, recovery tetap ke shell callback. Menu keamanan/PIN, transaksi dan pembayaran disembunyikan pada profile Supabase. Edit data/email/password tetap menggunakan shell agar tetap melalui operasi Auth/Profile yang telah ada. Home/Search/Detail/PickCar memakai Activities/layout original. Location masih memakai layar sementara. Transactional screens tetap diblokir pada mode Supabase.

### Supabase config

CLI yang terpasang adalah `3.6.0`; konfigurasi menampilkan warning bahwa key `auth.email.secure_email_change` tidak dikenali parser dan diabaikan, sementara `enable_confirmations` juga deprecated. Key tidak diubah karena perubahan semantics keamanan harus dipastikan terhadap Auth runtime dan assertions double-confirmation. Laporan Phase 5 mencatat local API double confirmation lulus; versi/config runtime lain belum terbukti.

## 5. Validasi

| Pemeriksaan | Status | Bukti |
|---|---|---|
| `:core:compileDebugKotlin`, `:app:compileDebugKotlin` | PASSED | Gradle selesai tanpa error setelah perubahan |
| `:core:testDebugUnitTest`, `:app:testDebugUnitTest` | PASSED | Kedua task selesai sukses; tidak ada dedicated catalog suite baru |
| Emulator Home → Search by name → Detail UUID | PASSED | APK update `-r`; Local Supabase menampilkan data, detail merender harga/spec; foto fallback |
| Emulator private profile avatar | PASSED | Avatar akun aktif dirender pada Home |
| Existing 84 pgTAP | PASSED | `supabase test db`: 84 assertions, 5 file; tanpa db reset |
| Auth/Profile API | PASSED | `scripts/test_supabase_auth_profile.py`: 55 assertions, termasuk double confirmation |
| Storage API | PASSED | `scripts/test_supabase_storage.py`: 18 assertions; fixture ber-path acak dan cleanup |
| Catalog API | PASSED | `scripts/test_supabase_catalog.py`: 57 assertions; fixture Auth terisolasi dihapus oleh suite |
| Total database/API assertions | PASSED | 214 assertions; database lint juga tanpa schema error |
| Android Firebase/Supabase full build, release, lint setelah integrasi PickCar | PASSED | Kedua mode dijalankan ulang: assembleDebug/Release, app/core unit tests, app/core lintDebug; Gradle sukses |
| GitHub Actions untuk commit baru | NOT VERIFIED | Tidak ada push/dispatch |
| Filter/pagination/auth/profile/location emulator matrix | NOT VERIFIED | Belum dites pada perangkat |
| Visual screenshot comparison/parity | NOT VERIFIED | Emulator diuji tetapi screenshot baseline original dan user approval tidak tersedia |
| Image bootstrap execution | NOT VERIFIED | Tidak dijalankan |
| API special-character search dan >100 manufacturers | NOT VERIFIED | Belum ada SDK/repository integration regression test |

## 6. File yang berubah

- `core/src/main/java/com/ppm/selat/core/domain/repository/ICarCatalogRepository.kt`
- `core/src/main/java/com/ppm/selat/core/domain/usecase/CarCatalogUseCase.kt`
- `core/src/main/java/com/ppm/selat/core/data/SupabaseCarCatalogRepository.kt`
- `app/src/main/java/com/ppm/selat/home/CatalogHomeViewModel.kt`
- `app/src/main/java/com/ppm/selat/home/CatalogHomeActivity.kt`
- `app/src/main/java/com/ppm/selat/home/HomeActivity.kt`
- `app/src/main/java/com/ppm/selat/home/OriginalCatalogCarAdapter.kt`
- `app/src/main/java/com/ppm/selat/search_car/SearchCarActivity.kt`
- `app/src/main/java/com/ppm/selat/search_car/CatalogSearchAdapter.kt`
- `app/src/main/java/com/ppm/selat/detail_car/DetailCarActivity.kt`
- `app/src/main/res/layout/activity_search_car.xml`
- `app/src/main/AndroidManifest.xml`
- `docs/modernization/PHASE_5_1_UI_RESTORATION_AND_CATALOG_REMEDIATION_REPORT.md`
- `docs/modernization/PHASE_5_CAR_CATALOG_STORAGE_MIGRATION_REPORT.md` (referensi tambahan)

File dihapus: `app/src/main/java/com/ppm/selat/home/CatalogDetailActivity.kt` dan `app/src/main/res/layout/activity_catalog_detail.xml`; registration manifest juga dihapus. Breaking change API/database: tidak ada. Database migration: tidak ada. Booking/payment implementation: tidak ada.

## 7. Acceptance criteria

| Kriteria | Status | Bukti/batas |
|---|---|---|
| Home original restored | PASSED (source + runtime flow) | Original layout/banner/carousel/cards/animation; kategori lain dikelompokkan; parity approval belum ada |
| Search original restored | PASSED (source + runtime flow) | Original layout/result row; pencarian Avanza teruji; parity approval belum ada |
| Detail original restored | PASSED (source + runtime flow) | Original MotionLayout/actual fields; foto katalog fallback; gallery fixtures belum ada |
| Vehicle selection original restored | PASSED (source/build) | Supabase memakai `PickCarActivity`, layout, logo selector original, dan spinner tipe dinamis; filter gabungan/recreation belum diuji di emulator |
| Profile original restored for supported operations | PASSED (primary screen/source) | Original `ProfileActivity` menjadi entry point dan mempertahankan avatar/logout; operasi edit/email/password tetap di account shell demi Auth callback/recovery; runtime profile flow belum diuji |
| Location original restored | FAILED | Masih memakai CatalogLocationsActivity sementara; user-specific availability tidak ada |
| Visual parity mendapat bukti runtime | NOT VERIFIED | Emulator diuji tetapi tidak ada screenshot baseline original dan approval pengguna |
| Opsi manufacturer/type stabil dan independen | PASSED (source + compile) | Manufacturer dinamis; tipe kini query global aktif; dedicated tests belum ada |
| Selected filters dipertahankan dan programmatic callback ditekan | PASSED (source + compile) | Implementasi Activity dan compile; belum diuji runtime |
| Search debounce/cancellation/stale response | PASSED (source) | Empty query invalidates old request; belum ada ViewModel regression suite khusus |
| Pagination failure mempertahankan accumulated items | PASSED (source + compile) | Error dipisah dari hasil; belum ada test khusus |
| Gallery/bootstrap dan Storage write constraints | NOT VERIFIED | Storage API 18 assertions lulus; bootstrap script sendiri belum dieksekusi |
| Authentication/profile/navigation regression | NOT VERIFIED | Existing session membuka Home; login/logout/recovery/account switch belum dites |
| Dedicated repository/ViewModel/navigation tests | FAILED | Belum dibuat |
| Android full matrix, lint, dual mode | PASSED | Matrix lokal diulang setelah perubahan PickCar pada kedua mode; assembleDebug/Release, app/core unit tests, app/core lintDebug sukses |
| Database/API regression pada pekerjaan ini | PASSED | pgTAP 84; API 55/18/57; lint lokal |
| Scope preservation (no reset/remote migration/commit/push) | PASSED | Tidak dilakukan |

## 8. Risiko tersisa dan tindakan yang diperlukan

1. Lanjutkan implementasi dengan mengganti sumber data pada layouts/adapters original; jangan menandai visual restoration selesai sebelum emulator screenshot review.
2. Port Search, Pick, Detail, Location dan profile operations ke presentation original; pertahankan profile auth callback/recovery pada shell yang diperlukan.
3. Tambahkan dedicated repository/ViewModel/navigation tests, termasuk dataset pagination lebih besar dari page size, cancellation/stale response, pagination retry, filter recreation dan query special characters.
4. Tangani manufacturer search tanpa truncation 100 dan validasi semantik escaping PostgREST terhadap SDK/server.
5. Jalankan image bootstrap pada disposable isolated stack/fixture yang tidak menyentuh data user. Jangan `db reset` pada stack aktif.
6. Tunggu GitHub Actions hanya setelah ada commit/dispatch yang diotorisasi.
7. Lakukan emulator/runtime review dengan persetujuan visual pengguna dan data aman; uji auth, account switching, image private/public dan legacy transaction gates.

## 9. Phase 6 readiness

**NOT READY FOR PHASE 6.** Home/Search/Detail original terhubung dan jalur emulator utama berhasil; PickCar dan Profile juga memakai presentation original pada Supabase source. Location masih memakai layar sementara. Android matrix dua mode dan database/API regression 214 assertions lulus. Dedicated catalog tests, image bootstrap, screenshot baseline/user visual approval dan GitHub Actions belum tersedia. Tidak ada klaim parity penuh.
