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

## Phase 5.1 Targeted Completion — 16 Desember 2026

### Baseline dan verifikasi temuan sebelumnya

- HEAD awal: `cfd6ff8f020f2dfe45c88709eee47cee97c8c7c5` (`fix: restore original Selat UI and harden catalog integration.`), branch `main`, working tree bersih.
- Membaca laporan Phase 4.1, Phase 5, laporan ini, Local Catalog Setup, RLS Policy Matrix, dan Storage Design.
- Temuan yang diverifikasi: Profile memuat `photoUrl` sebagai URL Glide; Detail hanya memakai `primaryImage`; lokasi umum masih Activity sementara; edit data Supabase masuk account shell; pagination Search menyembunyikan hasil; PickCar tidak menyimpan pilihan null; manufacturer lookup memakai limit 100; error repository membawa `exception.message`; bootstrap ID hanya berdasarkan nama file; Activity/layout sementara masih diregistrasikan.
- Database/API 214 assertions adalah bukti historis dari laporan/permintaan pengguna, bukan rerun pada perubahan ini.

### Remediation yang diterapkan

- Profile kini mengunduh avatar melalui `AuthUseCase.downloadAvatar()` terautentikasi. Request dibatalkan saat UID/path berubah atau Activity dihancurkan; hasil diperiksa ulang terhadap UID/path terbaru; placeholder dipakai pada path kosong/gagal; ketuk avatar memulai retry. Firebase tetap menggunakan Glide URL. Home juga mengosongkan avatar lama jika path menjadi null. Crop flow original tetap memanggil operasi avatar repository.
- Detail memakai seluruh image metadata yang telah lolos filter `is_published` dari repository. Urutan `sort_order`, lalu ID, deterministik; primary menjadi gambar awal; ketuk hero berpindah ke gambar berikutnya; daftar kosong/satu gambar dan load error memakai placeholder. Layout MotionLayout/hero original dipertahankan. Ditambahkan test unit untuk ordering dan pemilihan primary/fallback.
- Lokasi rental umum sekarang memakai `LocationCarActivity` dan `activity_location_car.xml`. Home → Profile → Lokasi Rental serta aksi peta di detail menyediakan entry point. Nama/alamat/kota/provinsi tetap ditampilkan tanpa peta; marker hanya memakai koordinat finite dalam rentang valid. Tidak ada hubungan kendaraan-unit atau klaim availability yang dibuat.
- Data Pribadi di Profile membuka `DetailProfileActivity` dan edit screens original. Name, phone, email, birth place/date, occupation, address menggunakan operasi repository/Auth yang sudah ada. Supabase tidak memakai PIN lama untuk email; perubahan tetap lewat Auth secure-email-change callback. Ganti kata sandi dari Profile memulai recovery email dan tetap melewati recovery gate. Logout dan avatar edit original dipertahankan. `SupabaseAccountActivity` tetap tersedia untuk callback/recovery.
- Search pagination error/loading memakai footer, menjaga RecyclerView dan posisi scroll; retry memakai offset yang gagal. PickCar memakai Snackbar retry agar daftar tidak tertutup. ViewModel mengekspos loading-more state terpisah dan tetap menahan concurrent calls, dedupe, generation guard, serta offset sampai sukses.
- PickCar menyimpan key nullable secara eksplisit di Bundle. Saved `null` bermakna pilihan Semua dan tidak jatuh kembali ke filter Intent. Opsi vehicle type dinormalisasi/dideduplikasi sebelum Spinner diperbarui.
- Manufacturer lookup sekarang membaca halaman terurut 200 row sampai habis dengan safety bound 5.000 dan gagal jelas saat bound tercapai; tidak lagi diam-diam memotong di 100. Error katalog memakai pesan domain tetap, bukan teks exception. Escape LIKE untuk `%`, `_`, dan backslash dipertahankan. Semantik SDK/PostgREST terhadap seluruh karakter khusus belum diuji terhadap server pada run ini.
- Menghapus CatalogHomeActivity, CatalogLocationsActivity, CatalogCarAdapter, tiga layout sementara, dan registration manifest. Redirect legacy kini menuju Home original. Domain/repository/ViewModel katalog dipertahankan.
- Bootstrap menggunakan SHA-256 isi file bersama vehicle ID/nama untuk UUID v5, sehingga perubahan isi bernama sama menghasilkan path baru. Upload identik dapat diulang; metadata milik fixture direkonsiliasi untuk sort order/primary; primary conflict ditolak sebelum write; object tak terkait tidak dibersihkan. Konfigurasi CI path filter memasukkan test baru dan `workflow_dispatch` ditambahkan.

### Automated validation pada perubahan ini

| Pemeriksaan | Hasil |
|---|---|
| Firebase legacy: assembleDebug/Release, app/core unit tests, app/core lintDebug | PASS |
| Supabase mode: assembleDebug/Release, app/core unit tests, app/core lintDebug | PASS; URL/key build adalah fixture nonproduction lokal |
| BuildConfig regression `true` dan `false` | PASS. Script diperbaiki agar salinan temporer melewati tracked file yang telah dihapus |
| Bootstrap execution fixture tests | PASS, 12 cases: upload/path/metadata, identical rerun, content collision, metadata reconcile, primary uniqueness, signature/MIME/size, invalid/inactive car, endpoint/key rejection, metadata failure, preservation object |
| Gallery domain tests | PASS, 2 tests untuk deterministic order, primary, dan fallback |
| Android unit total dari XML hasil build | app 6/6; core 30/30; 0 failure/error. Test baru belum memenuhi repository/ViewModel/navigation matrix pada acceptance criteria |
| Python syntax | PASS (`py_compile`) |
| Database lint, pgTAP, Auth/Profile, Storage, Catalog API pada perubahan ini | NOT RUN; Docker daemon tidak tersedia. Bukti historis yang diberikan tetap pgTAP 84/84, Auth/Profile 55, Storage 18, Catalog 57 (214 total) |
| GitHub Actions pada HEAD terbaru | NOT RUN; tidak ada push atau dispatch. CI sukses pada commit sebelumnya tidak membuktikan commit ini |
| Emulator/device dan visual approval | NOT RUN; `adb devices` tidak menemukan perangkat. UAT ditunda sesuai arahan |

### Supabase email-change configuration

`supabase --version` menunjukkan CLI 3.6.0 dan `supabase/config.toml` tetap menyetel `secure_email_change = true`; tidak ada perubahan semantics. Laporan Phase 4.1 mencatat warning parser CLI untuk key ini dan bukti API lokal sebelumnya mencakup double confirmation. Docker tidak tersedia untuk menguji schema/runtime Auth pada perubahan ini, jadi konfigurasi key dan perilaku runtime belum diverifikasi ulang.

### File berubah dan dihapus

Berubah: `.github/workflows/supabase-ci.yml`; `SelatActivity.kt`; Profile/ProfileViewModel, DetailProfile/DetailProfileViewModel, EditProfile, SearchCar, PickCar, DetailCar, LocationCar, Home, dan CatalogHomeViewModel; `activity_location_car.xml`, `activity_search_car.xml`; `SupabaseCarCatalogRepository.kt`; `CarCatalog.kt`; test `CatalogGalleryTest.kt`; `LOCAL_CATALOG_SETUP.md`; `seed_catalog_images.py`; `test_seed_catalog_images.py`; `validate_android_build_config.sh`; serta laporan ini.

Dihapus: `CatalogHomeActivity.kt`, `CatalogLocationsActivity.kt`, `CatalogCarAdapter.kt`, `activity_catalog_home.xml`, `activity_catalog_locations.xml`, dan `item_catalog_car.xml`.

Breaking changes API/database: tidak ada. Migration, reset database, remote deployment, account/data deletion, commit, dan push: tidak dilakukan.

### Acceptance evaluation dan remaining blockers

- **Lulus pada source/build/automated fixture:** original Home/Search/Pick/Detail tetap dipakai; gallery primary/order; avatar private retrieval dan stale guard; edit fields melalui repository; lokasi umum dan koordinat aman; pagination display; nullable filter restoration; manufacturer page limit/error message; temporary cleanup; kedua backend build/test/lint; BuildConfig; bootstrap fixture tests.
- **Belum memenuhi acceptance:** dedicated repository tests untuk SDK/query/RLS/error/cancellation/special-character behavior; dedicated ViewModel state/cancellation/stale/filter/pagination matrix; navigation/recovery/logout/auth-loss/account-switch coverage; avatar ownership/stale response test; bootstrap integration suite terhadap disposable Supabase (termasuk unauthorized upload dan public retrieval); rerun 214 database/API assertions; latest commit CI; runtime developer smoke test dan visual review.
- Tidak ada known failed local automated suite setelah perbaikan. Namun item belum diuji di atas adalah implementation/verification blockers menurut acceptance Phase 5.1 dan tidak ditandai PASS.

### UAT dan readiness

Checklist siap pakai: `docs/modernization/PHASE_5_1_FINAL_UAT_CHECKLIST.md`. Status UAT: **PENDING USER VALIDATION**. Fase 6: **NOT READY FOR PHASE 6** sampai dedicated regression coverage, disposable database/API validation, CI HEAD terbaru, dan persetujuan visual/UAT selesai. Tidak ada pekerjaan Phase 6 yang dimulai.

## Phase 5.1 — Final Functional Fixes & Automated Regression Tests

### 1. Repository baseline dan verifikasi temuan

- HEAD diperiksa: `0251a639e9a087ea08e5874c49d4e74b39510482` (`fix: complete catalog UI restoration and regression coverage`). Perubahan lokal yang dilanjutkan berada pada scope Phase 5.1; tidak ada commit atau push.
- Dibaca ulang laporan Phase 4.1, Phase 5, laporan Phase 5.1, final UAT checklist, dan Local Catalog Setup. Source dan working tree diperiksa sebelum perubahan lanjutan.
- Temuan yang terkonfirmasi dari source: birth date dipresentasikan dan dikirim sebagai string localized yang digabung delimiter; Supabase memisahkan string tersebut sebelum PATCH. Password Recovery menyimpan email pada `lateinit` yang diisi asynchronous, dan UI tidak memulihkan tombol sesudah error. Secure Email Change memakai pesan umum "Sukses disimpan" walau email baru masih menunggu dua konfirmasi.
- Temuan repository katalog juga terkonfirmasi: query manufacturer sebelumnya berhenti pada satu halaman berlimit 100; error repository dapat membawa rincian exception ke user. Dedicated repository/ViewModel dan SDK query tests belum ada.
- Ini adalah temuan code review/static inspection. Tidak ada klaim bahwa tiga defect profil/recovery di atas sebelumnya terbukti lewat UAT atau runtime Android.

GitHub Actions terbaru pada branch `main` saat pemeriksaan adalah kedua workflow pada HEAD di atas: [Android CI #49780545025](https://github.com/mayudevID/selat/actions/runs/49780545025) dan [Supabase Database CI #49780545074](https://github.com/mayudevID/selat/actions/runs/49780545074), keduanya `completed / success`. Kedua run tersebut tidak mencakup perubahan lokal yang belum dipush.

### 2. Birth date dan profile update

- `BirthInformation` menyimpan `birthPlace` dan `LocalDate` sebagai nilai terpisah. DatePicker tetap dipakai; tampilan memakai locale aktif, sedangkan Supabase menerima `yyyy-MM-dd` dari `LocalDate.toString()`.
- Kontrak domain Supabase tidak lagi menerima gabungan tempat/tanggal atau delimiter. Satu PATCH profile mengirim `birth_place` dan `birth_date` sekaligus. Tanggal di masa depan dan tempat kosong ditolak; tanggal database malformed ditolak saat parsing, dan kolom null/missing menghasilkan informasi lahir null.
- Firebase tetap menulis string `pdob` historis melalui mapper terpisah. Ini mempertahankan kompatibilitas Firestore lama.
- `BirthInformationTest`: 8 test untuk Indonesian/English display locale, ISO serialization, leap day, tanggal invalid/future, tempat kosong/berkoma, missing data, Firebase mapping, payload atomik dan nilai retry yang identik. Retrieval dari dua kolom dan display diuji melalui round-trip domain.

### 3. Password Recovery dan Secure Email Change

- Password Recovery kini mempunyai `PasswordRecoveryUiState`; tombol hanya aktif jika ID sesi dan email valid cocok dengan user profile. Request membandingkan lagi identity dengan session Auth di repository, membatalkan request ketika identity berubah, meneruskan cancellation, mencegah submit ganda, dan menjaga tombol retry aktif setelah failure. State sukses tidak menerima submit ulang.
- `PasswordRecoveryViewModelTest`: 10 test meliputi initial/uninitialized state, email valid/invalid, submit sebelum inisialisasi, sukses/gagal/retry, submit duplikat, account switch sebelum/saat request, authentication loss dan lifecycle cancellation. Recovery callback tetap melewati gate yang ada.
- Pesan Edit Profile untuk Supabase menjelaskan bahwa tautan perlu dikonfirmasi pada alamat lama dan baru. Email lama tetap menjadi verified identity; SDK `newEmail` dipisahkan sebagai pending identity. Firebase tetap memakai feedback lama.
- `EditProfileFeedbackTest`: 4 test untuk pesan pending, feedback profil biasa, kompatibilitas Firebase, serta verified/pending email presentation. Bukti 55 Auth/Profile API assertions yang mencakup dua konfirmasi adalah hasil CI sebelumnya pada HEAD, bukan rerun lokal atas perubahan ini.

### 4. Catalog repository dan SDK query tests

`SupabaseCarCatalogRepository` sekarang menerima `CatalogRemoteDataSource`; implementasi PostgREST/Storage SDK tetap berada di `SupabaseCatalogRemoteDataSource`. Test menjalankan repository produksi melalui fake data source terkontrol. Satu `MockEngine` terpisah dipasang pada Supabase Kotlin SDK untuk memeriksa encoded request sebenarnya.

`SupabaseCarCatalogRepositoryTest`: 13 test mencakup success/empty/detail/not-found, error mapping yang aman, UUID dan pagination validation, manufacturer/type/combined filters, pencarian lebih dari satu halaman dan safety bound, next offset/last page, published/owner image filtering, deterministic gallery order, nilai harga di atas `Int`, nullable spec, empty gallery, invalid metadata/path dan cancellation.

`SupabaseCatalogSdkQueryTest`: 1 test mengamati request PostgREST dari SDK untuk manufacturer search dan combined filters. Input mencakup `%`, `_`, backslash, koma, tanda kurung, tanda kutip, Unicode dan whitespace; assertions memeriksa encoding/query parameter dan filter typed.

### 5. Catalog ViewModel tests

`CatalogHomeViewModelTest`: 17 test memakai `kotlinx-coroutines-test` dan scheduler deterministik. Cakupan mencakup loading/empty/error/retry/refresh; debounce 300 ms; rapid input/cancellation/stale response/clear query; filter manufacturer/type/gabungan/All/reset serta opsi filter independen; pagination dengan dataset lebih besar dari page size, append dan dedupe, offset, duplicate load prevention, last page, failure yang mempertahankan item dan retry offset yang sama, filter switch/stale page, serta cancellation/loading footer cleanup.

### 6. Navigation dan avatar isolation tests

- `SessionNavigationPolicyTest`: 8 unit tests untuk authenticated Home, unauthenticated Login, initializing, recovery gate, duplicate state events, logout/auth loss, legacy checkout policy dan Firebase legacy entry. `AuthCallbackTest` yang ada tetap mencakup callback valid/invalid; policy tests tidak dimaksudkan sebagai Activity back-stack test.
- `PrivateAvatarRequestGateTest`: 8 unit tests untuk owner/path validation, missing/invalid path, retry attempt, replacement, logout/account switch, respons A setelah B, path change saat request, serta invalidation saat Activity dihancurkan. Home dan Profile memakai gate tersebut untuk menolak publish token lama. Ini membuktikan policy token, bukan download Storage langsung atau lifecycle runtime Android.

### 7. Real Storage bootstrap integration

- Dua belas fixture tests lama dipertahankan dan dijalankan: `scripts/test_seed_catalog_images.py` — **12/12 pass**.
- Ditambahkan `scripts/test_seed_catalog_images_integration.py` dan step Database CI pada stack Supabase disposable yang dibuat dari awal oleh workflow. Suite menjalankan script produksi dan memeriksa upload aktual dengan `x-upsert`, metadata PostgREST, public download dan byte equality, rerun idempotency, content-addressed immutable paths, metadata reconciliation, primary uniqueness, penolakan MIME/signature/size/vehicle invalid, anon upload/metadata mutation, object tidak terkait, serta kegagalan metadata tanpa cleanup objek lain.
- Suite ini **belum dieksekusi terhadap server** pada environment ini. Docker API tidak tersedia; pemanggilan tanpa `SELAT_DISPOSABLE_SUPABASE=1` dilewati sebagai guard (`0 run, 1 skipped`). Jadi belum ada bukti lokal untuk Storage upload/upsert atau public retrieval baru. Workflow telah mengikat suite itu ke job Database CI, tetapi run workflow atas perubahan lokal belum ada.

### 8. Supabase config, Android validation, dan CI

- Supabase CLI `3.6.0` pada `supabase db lint` mengeluarkan warning bahwa `auth.email.secure_email_change` tidak dikenal dan diabaikan; `auth.email.enable_confirmations` juga disebut deprecated. Config double-confirm tidak diubah dan key pengganti tidak ditebak. History API 55/55 pada CI sebelumnya membuktikan dua alamat dikonfirmasi untuk versi Local Supabase pada run itu; runtime default/deployment lain belum terverifikasi. Ini tetap residual config issue non-critical.
- Android matrix lengkap dijalankan setelah perubahan final untuk Firebase legacy dan Supabase migration: `assembleDebug`, `assembleRelease`, `testDebugUnitTest`, `lintDebug` di app/core. Keduanya **PASS**. Lint XML menghitung app 674 warning dan core 77 warning, tanpa error. Compiler juga melaporkan API deprecated dan Gradle memperingatkan fitur menuju Gradle 9.0.
- JUnit XML pascaperubahan berisi app **53 test** dan core **52 test**, tanpa failure, error atau skipped. Baseline local report sebelum tambahan coverage adalah app 6/6 dan core 30/30. Supabase build matrix memakai URL/key dummy lokal saja.
- `bash scripts/validate_android_build_config.sh false` dan `bash scripts/validate_android_build_config.sh true` keduanya **PASS**, termasuk precedence sources, generated BuildConfig types dan missing-configuration guard.
- CI terbaru yang dapat diakses adalah dua run sukses di §1 pada commit `0251a63`. Belum ada run CI pada working tree ini karena tidak ada push/dispatch.
- `supabase db lint` tidak dapat menyambung ke Postgres lokal (`ECONNREFUSED 127.0.0.1:54322`); Docker daemon juga tidak tersedia. pgTAP/Auth/Profile/Storage/Catalog API tidak dijalankan ulang. Angka 84 pgTAP, 55 Auth/Profile, 18 Storage, dan 57 Catalog (214 assertions total) adalah validation baseline historis CI sebelum perubahan lokal; tidak dilaporkan sebagai hasil baru.

### 9. Developer smoke test, changed files, dan risiko

- Tidak ada emulator/device terhubung (`adb devices -l` kosong). Developer smoke testing Home/Search/filter/detail/gallery/private avatar/profile/email/recovery/session/logout tidak dilakukan. UAT visual dan pengguna tetap pending.
- Scope perubahan mencakup Auth/profile domain, catalog data source/repository, ViewModel, navigation/avatar guard, regression tests, bootstrap integration, CI, dan dokumentasi. Tidak ada APK, credential, akun, avatar, image, remote migration, reset, commit atau push yang ditambahkan.
- Risiko yang tersisa: runtime Supabase Storage belum dijalankan lokal; Android Activity/Storage lifecycle hanya diverifikasi dengan unit policy tests; warning schema email secure change memerlukan pembuktian pada target Supabase runtime; CI terbaru belum memvalidasi diff lokal. Tidak ada failure unit/build/lint yang teramati pada matrix yang sudah selesai.

**File inventory (48 files):**

- Workflow: `.github/workflows/supabase-ci.yml`.
- App source/build: `app/build.gradle`; `app/src/main/java/com/ppm/selat/SelatActivity.kt`; `app/src/main/java/com/ppm/selat/change_password/ChangePasswordActivity.kt`; `app/src/main/java/com/ppm/selat/change_password/ChangePasswordViewModel.kt`; `app/src/main/java/com/ppm/selat/change_password/PasswordRecoveryUiState.kt`; `app/src/main/java/com/ppm/selat/detail_profile/DetailProfileActivity.kt`; `app/src/main/java/com/ppm/selat/edit_profile/EditProfileActivity.kt`; `app/src/main/java/com/ppm/selat/edit_profile/EditProfileFeedback.kt`; `app/src/main/java/com/ppm/selat/edit_profile/EditProfileViewModel.kt`; `app/src/main/java/com/ppm/selat/home/CatalogHomeViewModel.kt`; `app/src/main/java/com/ppm/selat/home/HomeActivity.kt`; `app/src/main/java/com/ppm/selat/migration/SupabaseAccountActivity.kt`; `app/src/main/java/com/ppm/selat/navigation/SessionNavigationPolicy.kt`; `app/src/main/java/com/ppm/selat/profile/ProfileActivity.kt`; `app/src/main/java/com/ppm/selat/splash/SplashActivity.kt`; `app/src/main/java/com/ppm/selat/avatar/PrivateAvatarRequestGate.kt`.
- App tests: `app/src/test/java/com/ppm/selat/MainDispatcherRule.kt`; `app/src/test/java/com/ppm/selat/avatar/PrivateAvatarRequestGateTest.kt`; `app/src/test/java/com/ppm/selat/change_password/PasswordRecoveryViewModelTest.kt`; `app/src/test/java/com/ppm/selat/edit_profile/EditProfileFeedbackTest.kt`; `app/src/test/java/com/ppm/selat/home/CatalogHomeViewModelTest.kt`; `app/src/test/java/com/ppm/selat/navigation/SessionNavigationPolicyTest.kt`.
- Core source/build: `core/build.gradle`; `core/src/main/java/com/ppm/selat/core/data/AuthRepository.kt`; `core/src/main/java/com/ppm/selat/core/data/FirebaseBirthInformationMapper.kt`; `core/src/main/java/com/ppm/selat/core/data/SupabaseAuthRepository.kt`; `core/src/main/java/com/ppm/selat/core/data/SupabaseCarCatalogRepository.kt`; `core/src/main/java/com/ppm/selat/core/data/SupabaseCatalogRemoteDataSource.kt`; `core/src/main/java/com/ppm/selat/core/data/SupabaseProfileUpdate.kt`; `core/src/main/java/com/ppm/selat/core/data/source/local/UserLocalDataSource.kt`; `core/src/main/java/com/ppm/selat/core/data/source/remote/AuthDataSource.kt`; `core/src/main/java/com/ppm/selat/core/di/CoreModule.kt`; `core/src/main/java/com/ppm/selat/core/domain/model/BirthInformation.kt`; `core/src/main/java/com/ppm/selat/core/domain/model/UserData.kt`; `core/src/main/java/com/ppm/selat/core/domain/repository/IAuthRepository.kt`; `core/src/main/java/com/ppm/selat/core/domain/usecase/AuthInteractor.kt`; `core/src/main/java/com/ppm/selat/core/domain/usecase/AuthUseCase.kt`.
- Core tests: `core/src/test/java/com/ppm/selat/core/data/SupabaseCarCatalogRepositoryTest.kt`; `core/src/test/java/com/ppm/selat/core/data/SupabaseCatalogSdkQueryTest.kt`; `core/src/test/java/com/ppm/selat/core/domain/BirthInformationTest.kt`.
- Scripts/config/docs: `gradle/libs.versions.toml`; `scripts/seed_catalog_images.py`; `scripts/test_seed_catalog_images.py`; `scripts/test_seed_catalog_images_integration.py`; `docs/database/LOCAL_CATALOG_SETUP.md`; `docs/modernization/PHASE_5_1_FINAL_UAT_CHECKLIST.md`; `docs/modernization/PHASE_5_1_UI_RESTORATION_AND_CATALOG_REMEDIATION_REPORT.md`.

### 10. Acceptance dan readiness

- **Lulus melalui source dan unit tests:** date separation/ISO/atomic payload/Firebase mapping; recovery identity/loading/retry/cancel; Secure Email Change feedback; dedicated production repository tests; SDK encoded-query test; ViewModel debounce/filter/pagination/stale/cancellation tests; navigation policy; avatar request ownership gate; 12 fixture bootstrap tests; Android two-mode build/test/lint matrix dan dua BuildConfig validations.
- **Tersedia tetapi menunggu environment/CI:** real Supabase bootstrap integration, database/API reruns, dan CI pada perubahan lokal.
- **UAT:** **PENDING USER VALIDATION**. UAT tidak diminta selama pekerjaan ini dan visual approval belum dilakukan.
- **Status implementasi:** **IMPLEMENTATION COMPLETE — PENDING UAT AND CI VERIFICATION**. Firebase/Supabase matrix dan BuildConfig validation pada §8 lulus; CI yang mencakup working tree lokal belum tersedia.
- **Phase 6:** **NOT READY FOR PHASE 6** sampai UAT dan visual approval selesai serta perubahan mendapat CI terbaru. Phase 6 tidak dimulai.

Recommended commit: `fix: resolve profile regressions and complete automated validation`.
