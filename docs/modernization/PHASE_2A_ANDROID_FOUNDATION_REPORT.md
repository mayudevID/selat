# Phase 2A — Laporan Modernisasi Android Foundation

Tanggal: 15 Desember 2026  
Repository: Selat (`main`)  
Commit awal: `5b72c357818f94b7a08deb18328bb225723f40d0`

## 1. Executive Summary

Fondasi build Selat sudah dimodernisasi tanpa mengganti Kotlin, XML/ViewBinding, Clean Architecture, MVVM, Koin, atau module `app` dan `core`. Dependency dipusatkan di Gradle Version Catalog, build toolchain yang kompatibel dipertahankan, target Android dinaikkan ke API 36, dependency dipisahkan sesuai pemiliknya, dan konfigurasi Firebase hanya tersisa di module aplikasi.

Debug dan release assembly, 8 unit test, serta lint untuk kedua module lulus dari output bersih. Google Play mensyaratkan API 36 untuk update aplikasi sejak 31 Agustus 2026; untuk menjaga area layar, 25 Activity memakai `SelatActivity` yang menerapkan system-bar dan cutout insets. Tidak ada emulator atau perangkat terhubung, sehingga hasil visual dan alur runtime belum terverifikasi.

Firebase tetap dipakai. Firebase BoM dipilih `32.8.1` karena generasi berikutnya yang diuji meminta minimum SDK 23, sedangkan kompatibilitas perangkat minimum 21 dipertahankan. Ini pilihan kompatibilitas sadar, tetapi berarti pembaruan Firebase dibatasi hingga keputusan minSdk dibuat.

**Kesimpulan: `CONDITIONALLY READY FOR PHASE 2B`.** Prasyaratnya adalah smoke test API 36 pada perangkat, pemeriksaan kebijakan Google Play untuk `MANAGE_EXTERNAL_STORAGE`, dan keputusan pemeliharaan Firebase/minSdk sebelum rilis berikutnya.

## 2. Repository Baseline

| Item | Kondisi awal |
|---|---|
| Branch / HEAD | `main` / `5b72c357818f94b7a08deb18328bb225723f40d0` |
| Working tree | Bersih sebelum pekerjaan |
| Module | `:app`, `:core` |
| Variants | `debug`, `release` |
| Shell Java | OpenJDK 21.0.13.1 |
| Gradle launcher / daemon | JDK 17.0.14 dari `gradle/gradle-daemon-jvm.properties` |
| Wrapper | Gradle 8.14.9 |
| AGP / Kotlin | 8.13.2 / 2.2.21 |
| SDK lokal | Android platforms sampai API 37; API 36 tersedia untuk compile |
| Repositories | Google, Maven Central, JitPack, repository iText |
| Firebase configuration | `app/google-services.json` dan file duplikat `core/google-services.json` |
| CI | Workflow Android belum ada |

Pemeriksaan baseline menggunakan Gradle Wrapper menghasilkan:

| Perintah | Status | Bukti / temuan |
|---|---|---|
| `java -version` | PASSED | Shell Java 21; Gradle daemon dikunci ke Java 17 |
| `./gradlew --version` | PASSED | Wrapper 8.14.9, daemon JDK 17 |
| `./gradlew projects` | PASSED | Module `app` dan `core` ditemukan |
| `./gradlew :app:assembleDebug` | PASSED | Debug APK dibangun sebelum perubahan |
| `./gradlew :app:testDebugUnitTest` | PASSED | 1 test app, tanpa kegagalan |
| `./gradlew :core:testDebugUnitTest` | PASSED | 7 test core, termasuk `RegionFlowTest`, tanpa kegagalan |
| `./gradlew :app:assembleRelease` | PASSED | Release assembly awal berhasil; signing production tidak diuji |
| `./gradlew :app:lintDebug` | FAILED | 2 error, 648 warning; izin notifikasi tidak dicek dan override `onBackPressed` tidak memanggil super |
| `./gradlew :core:lintDebug` | FAILED | 3 error, 78 warning; dua penggunaan posisi RecyclerView dan satu layout ConstraintLayout |

Warning Kotlin awal mencakup API `adapterPosition`, `NetworkInfo.activeNetworkInfo`, parameter repository, serta API Android/Firebase deprecated. Dependency telah dideklarasikan berulang di `shared_dependencies.gradle` dan juga module Gradle. Glide runtime/compiler tidak seversi. Firebase plugin, KTX/main Analytics, dan Google Services dipakai dari shared script di dua module.

## 3. Build System Assessment

| Komponen | Baseline | Keputusan Phase 2A |
|---|---|---|
| Gradle Wrapper | 8.14.9 | Dipertahankan; cocok dengan AGP 8.13.2 dan JDK 17 |
| Android Gradle Plugin | 8.13.2 | Dipertahankan; build API 36 berhasil |
| Kotlin Gradle Plugin | 2.2.21 | Dipertahankan; build dan test berhasil |
| Gradle daemon JDK | 17 | Dipertahankan dan konsisten dengan Java/Kotlin target |
| Java/Kotlin JVM | 11 | Dinaikkan ke 17; Kotlin menggunakan `compilerOptions` |
| `compileSdk` | 34 | Dinaikkan ke 36 |
| `targetSdk` | 33 | Dinaikkan ke 36 untuk persyaratan Google Play saat ini |
| `minSdk` | 21 | Dipertahankan agar dukungan perangkat lama tidak turun tanpa persetujuan |
| ViewBinding | Aktif | Dipertahankan |
| Build types | Debug/release | Dipertahankan; `minifyEnabled false` tetap seperti baseline |

API 36 memaksa perilaku edge-to-edge pada Android 16. Inset status bar, navigation bar, dan display cutout diterapkan melalui `SelatActivity` yang menjadi superclass 25 screen. Theme tidak lagi mencoba opt-out dari enforcement. Build memverifikasi integrasi compile/resource/manifest; perangkat fisik tetap diperlukan untuk membuktikan bahwa layout, Maps, dialog, dan navigation tidak tertutup atau bergeser.

Google Play Help menyatakan aplikasi baru dan update harus menargetkan Android 16 (API 36) mulai 31 Agustus 2026. Minimum SDK tidak dinaikkan. AGP, Kotlin, dan wrapper tidak dikejar ke major terbaru karena kombinasi yang ada sudah kompatibel dan tervalidasi.

## 4. Dependency Changes

Versi baseline mencakup deklarasi ganda; tabel menunjukkan versi efektif utama yang dipilih dan semua dependency yang ditambah, diperbarui, dipindah, atau dihapus.

| Dependency | Versi Lama | Versi Baru | Tindakan | Alasan | Risiko |
|---|---:|---:|---|---|---|
| Google Services Gradle plugin | 4.3.14 | 4.4.4 | Upgrade | Plugin stabil; hanya diperlukan oleh `app` | Project Firebase tetap memakai konfigurasi yang sama |
| Crashlytics Gradle plugin | 2.9.2 | 3.0.6 | Upgrade | Plugin Gradle modern; hanya dipasang pada aplikasi | Perlu validasi upload symbol pada pipeline rilis yang sesungguhnya |
| AGP | 8.13.2 | 8.13.2 | Retain | Kompatibel dengan Gradle/Kotlin dan API 36 | Tidak mengambil perubahan major baru |
| Kotlin | 2.2.21 | 2.2.21 | Retain | Kompatibel dan stabil pada build saat ini | Koin lama belum dievaluasi untuk upgrade major |
| AndroidX Core KTX | 1.9.0 | 1.15.0 | Upgrade | Memperbarui fondasi AndroidX tanpa mengubah API aplikasi |
| AppCompat | 1.5.1 / 1.6.1 | 1.7.1 | Upgrade | Versi tunggal untuk kedua module |
| Activity KTX | 1.6.1 | 1.10.1 | Upgrade | Selaras dengan AndroidX dan API 36 |
| Fragment KTX | 1.5.4 | 1.8.6 | Upgrade | Selaras dengan AndroidX dan Maps fragment |
| Lifecycle | 2.5.1 | 2.8.7 | Upgrade | Memperbarui ViewModel, LiveData, dan Runtime |
| RecyclerView | 1.2.1 | 1.4.0 | Upgrade | Versi stabil; dua lint error posisi dibenahi |
| ConstraintLayout | 2.1.4 | 2.2.1 | Upgrade | Versi stabil terkini yang dipilih untuk UI XML |
| Material Components | 1.7.0 / 1.11.0 | 1.12.0 | Upgrade | Menghapus deklarasi silang dan menyatukan versi |
| Coroutines | 1.6.3 | 1.10.2 | Upgrade | Mendukung Kotlin 2.2 dan cocok dengan rencana Supabase |
| Kotlin Serialization JSON | 1.4.0 | 1.9.0 | Upgrade | Menyelaraskan runtime dengan compiler Kotlin dan rekomendasi SDK Supabase 3.2.3 |
| Firebase BoM | 30.4.1 | 32.8.1 | Upgrade terbatas | BoM yang diuji tetap kompatibel dengan minSdk 21 |
| Firebase Analytics KTX | Ada bersama modul utama | Dihapus; modul utama dipakai | Remove duplikasi | Mengikuti pemakaian Firebase tanpa deklarasi Analytics ganda/KTX khusus |
| Firebase Auth / Firestore / Storage | BoM 30.4.1 | BoM 32.8.1 | Retain + upgrade BoM | Tetap dimiliki `core`, diperlukan oleh source saat ini |
| Firebase Analytics / Crashlytics | BoM 30.4.1 | BoM 32.8.1 | Retain + upgrade BoM | Tetap dimiliki `app`; tidak mengubah project Firebase |
| Retrofit / Gson converter | 2.9.0 | 2.11.0 | Upgrade | Tetap dipakai untuk API wilayah; kontrak API tidak diubah |
| OkHttp | BOM 4.10.0 | BOM 4.12.0 | Upgrade | Stable; menyelesaikan dependency transitive dan cocok dengan calon Ktor OkHttp engine |
| Glide runtime / compiler | 4.14.2 / 4.16.0 | 4.16.0 / 4.16.0 | Selaraskan | Mencegah compiler/runtime mismatch; signature callback disesuaikan ke tipe non-null |
| AndroidX Test JUnit | 1.1.4 | 1.2.1 | Upgrade test-only | Versi test lebih baru |
| Espresso | 3.5.0 / 3.5.1 | 3.6.1 | Upgrade test-only | Menghapus deklarasi ganda dan menyatukan versi |
| Mockito | 5.14.2 | 5.14.2 | Retain | Test `RegionFlowTest` tetap lulus |
| iText PDF | 5.0.6 | 5.0.6 | Pindah dari dependency bersama ke `app` | Digunakan oleh invoice UI pada aplikasi, bukan `core` |
| SafetyNet | 18.0.1 | — | Remove | Tidak ditemukan penggunaan source; API lama dan tidak dibutuhkan |
| HTTP Logging Interceptor | BODY aktif | — | Remove | Mencegah payload dan header request Firebase/HTTP terekspos melalui log |
| Koin workmanager/navigation/test | 3.2.2 | — | Remove | Tidak ditemukan pemakaian module tersebut atau Koin test |
| `kotlinx-metadata-jvm` | 0.9.0 | — | Remove | Tidak ada penggunaan compiler/annotation di source |
| Koin Core / Android / Android Compat | 3.2.2 | 3.2.2 | Retain | Uji Koin 4.2.2 gagal pada manifest merger: `koin-android` memerlukan minSdk 23; kompatibilitas minSdk21 diprioritaskan |
| Google Maps SDK | 18.2.0 | 18.2.0 | Retain | Masih digunakan; dependency ter-resolve dan aplikasi dibangun |
| Dexter / Image Cropper / PinView / Carousel / CircleImageView / Bouncy / JustifiedTextView | Versi baseline | Versi baseline | Retain | Pemakaian aktif pada UI atau permission flow |
| iText transitive BouncyCastle | 1.38 | 1.38 | Retain transitif | Dibawa iText 5.0.6; bukan API SafetyNet. Tinjauan keamanan/lisensi ditunda |
| JUnit | 4.13.2 | 4.13.2 | Retain | Test yang ada tetap berjalan |

Dependency graph `debugRuntimeClasspath` dan `dependencyInsight` OkHttp diperiksa. OkHttp yang dipilih adalah 4.12.0; Retrofit membawa permintaan lama 3.14.9 yang diselesaikan ke 4.12.0. Tidak ada kegagalan duplicate classes atau manifest/resource conflict pada build bersih.

## 5. Version Catalog Implementation

`gradle/libs.versions.toml` sekarang menjadi sumber versi plugin dan library. Root `build.gradle` hanya mendeklarasikan alias plugin. `shared_dependencies.gradle` dihapus; setiap module mendeklarasikan dependency yang benar-benar digunakannya.

- `app`: Google Services, Crashlytics, Maps Secrets, Material/UI, Koin Android, Maps, Analytics, Crashlytics, Dexter, Glide runtime, dan iText.
- `core`: Kotlin serialization, Koin Core/Android, Coroutines, Retrofit/OkHttp, Glide runtime/compiler, serta Firebase Auth/Firestore/Storage.
- Firebase BoM tetap diberikan di module yang membutuhkan; Firebase Auth dan Firestore memakai `api` karena tipe Firebase muncul di API publik `core`. Storage tetap `implementation`.
- Dependency test berada pada `testImplementation` dan instrumentation pada `androidTestImplementation`.
- Bundle luas tidak dibuat. `settings.gradle` mempertahankan repository central dan JitPack yang dibutuhkan library aktif.

## 6. Firebase Compatibility

Firebase Authentication, Firestore, Storage, Analytics, dan Crashlytics masih ada dalam graph dependency. Source `core` tetap menggunakan Auth/Firestore/Storage. Analytics dan Crashlytics berada pada aplikasi. Google Services dan Crashlytics plugin hanya diterapkan pada `app`; `app/google-services.json` tetap digunakan. `core/google-services.json` dan plugin module core dihapus karena library tersebut tidak memerlukan konfigurasi project atau inisialisasi Google Services tersendiri. Tidak ada Firebase project, identitas, database, atau data pengguna yang diubah.

BoM `33.16.0` sempat diuji saat pemilihan: manifest merger menunjukkan `firebase-auth:23.2.1` mensyaratkan minSdk 23. Karena pengguna meminta mempertahankan minSdk 21 tanpa persetujuan menaikkannya, versi tersebut dibatalkan dan konfigurasi final memakai BoM `32.8.1` (Auth 22.3.1, Firestore 24.11.1, Storage 20.3.0, Analytics 21.6.2, Crashlytics 18.6.4). Tidak ada deklarasi KTX Analytics terpisah. KTX internal transitif Firebase bukan dependency langsung module.

Tradeoff: Firebase tidak berada pada generasi terbaru. Perlu keputusan eksplisit apakah fase rilis berikutnya menaikkan minSdk minimum ke 23 atau mempertahankan perangkat API 21–22 dan menahan Firebase pada lini kompatibel.

## 7. Supabase Compatibility Assessment

Tidak ada Supabase dependency, credential, client, atau data source yang ditambahkan.

Rekomendasi dasar untuk Phase 3 berdasarkan dokumentasi dan tag resmi yang diperiksa:

| Area | Rekomendasi / catatan |
|---|---|
| Supabase Kotlin SDK | Stable `3.2.3`; repository release memakai Kotlin `2.2.20`, dekat dan kompatibel dengan KGP project `2.2.21` |
| BoM | `io.github.jan-tennert.supabase:bom:3.2.3` |
| Modul awal | Auth, PostgREST, Storage; tambah Realtime hanya bila ada kebutuhan sinkronisasi real-time dan Functions bila domain memerlukan Edge Functions |
| Ktor | `3.2.3`, versi yang digunakan bersama Supabase Kotlin 3.2.3 |
| Kotlin Serialization | Plugin mengikuti versi Kotlin project; runtime serialization 1.9.0 sesuai version catalog release Supabase 3.2.3 |
| Engine Android | Evaluasi `ktor-client-okhttp:3.2.3`; cocok dengan OkHttp 4.12.0 yang sudah dipilih. Ktor OkHttp engine mendukung WebSocket untuk Realtime |
| Minimum Android | SDK Supabase menyebut minimum Android 26; README mengizinkan versi lebih rendah dengan core library desugaring. Jangan menganggap desugaring cukup tanpa menguji seluruh dependency dan API yang dipakai. Pertahankan minSdk 21 sampai matrix perangkat dan seluruh dependency terbukti cocok; bila tidak, ajukan perubahan minSdk terpisah |
| Retrofit / OkHttp | Tidak ada alasan menghapus Retrofit untuk Emsifa. Ktor OkHttp engine berbagi OkHttp 4.12.0 dan mengurangi risiko dua versi transport |
| R8 / ProGuard | Release saat ini tidak mengaktifkan minification. Periksa consumer rules Supabase/Ktor dan jalankan minified release khusus sebelum mengaktifkan R8 |
| Ukuran APK | Belum diukur; ukur baseline dibanding variant Supabase sebelum integrasi produksi |

Rencana integrasi: tambahkan modul Supabase terpilih dan Ktor engine melalui Version Catalog; buat client pada composition root Koin; simpan URL/anon key melalui konfigurasi environment yang aman untuk public client, tanpa menganggap anon key sebagai otorisasi; implementasikan backend adapter dan mapping terpisah; validasi Auth, PostgREST, Storage, dan Realtime masing-masing sebelum pergantian sumber Firebase.

Dokumentasi resmi:

- [Supabase Kotlin installation](https://supabase.com/docs/reference/kotlin/installing)
- [Supabase Kotlin SDK release 3.2.3](https://github.com/supabase/supabase-kt/tree/3.2.3)
- [Ktor client engines dan WebSockets](https://ktor.io/docs/client-engines.html)
- [Android core library desugaring](https://developer.android.com/studio/write/java8-support)
- [Android target API requirements Google Play](https://support.google.com/googleplay/android-developer/answer/11926878?hl=en)
- [Android 15 edge-to-edge behavior](https://developer.android.com/about/versions/15/behavior-changes-15#edge-to-edge)

## 8. Security Improvements

### Logging

- Menghapus log registration object yang berisi email/password, PIN terenkripsi, user profile, snapshot Firestore, daftar transaksi, login history, dan data profil.
- Menghapus output exception dari `AESEncryption`; fungsi tetap mengembalikan `null` pada exception dan format enkripsi tidak berubah.
- Menghapus HTTP Logging Interceptor level BODY dari `CoreModule`; tidak ada log body/header HTTP pada debug atau release.
- Tidak mengubah mekanisme password/PIN atau migrasi AES. Penyimpanan/enkripsi PIN yang lebih luas tetap menjadi technical debt fase berikutnya.

### Manifest dan permission

- Menghapus `POST_NOTIFICATIONS` duplikat. `FinishPaymentActivity` mengecek izin Android 13+, meminta izin saat perlu, dan tidak memanggil `notify()` jika ditolak.
- `WRITE_EXTERNAL_STORAGE` dibatasi sampai API 29 dan `READ_EXTERNAL_STORAGE` sampai API 32. Core mendeklarasikan `ACCESS_NETWORK_STATE` karena `NetworkAvailable` memerlukannya.
- `USE_BIOMETRIC` dihapus setelah tidak ditemukan penggunaan API biometric pada source.
- `MANAGE_EXTERNAL_STORAGE` dipertahankan karena ekspor invoice masih memakai direct file path dan Settings special access pada Android 11+. Google Play membatasi izin ini untuk use case tertentu; penyimpanan invoice lewat MediaStore/SAF perlu ditangani sebelum publikasi jika aplikasi tidak memenuhi kebijakan.
- `OnboardActivity` diubah ke `exported=false` karena tidak punya intent filter dan hanya dipakai navigasi internal. Splash launcher tetap `exported=true`.

### Backup

`allowBackup` dan Firebase session behavior tetap seperti semula. `APP_DATA.xml` yang menyimpan profil lokal dikecualikan dari cloud backup dan device transfer. Ini berarti cache profil dimuat ulang setelah restore; preference internal Firebase tidak diubah. Restore runtime belum diuji.

### Google Maps credential

Nilai hardcoded manifest dihapus. Nilai yang sama dipindah ke `local.properties` lokal yang di-ignore agar Maps pada build lokal tetap memakai konfigurasi yang sudah ada. `local.defaults.properties` berisi fallback placeholder nonsecret untuk build tanpa key. Workflow menerima GitHub Secret opsional `MAPS_API_KEY`; tidak ada secret yang dibuat atau diubah pada GitHub.

Key masih dapat diekstrak dari APK dan riwayat Git sebelumnya; pemindahan file bukan perlindungan credential. Pembatasan package `com.ppm.selat`, signing certificate, dan hanya Android Maps SDK API perlu diverifikasi pada Google Cloud. Tidak ada rotasi atau perubahan layanan eksternal.

## 9. Changed Files

| File / kelompok file | Jenis Perubahan | Deskripsi | Alasan |
|---|---|---|---|
| `gradle/libs.versions.toml` | Baru | Plugin/library versions dan alias terpusat | Version Catalog |
| `build.gradle`, `app/build.gradle`, `core/build.gradle` | Build | Alias plugin, pembagian dependencies, toolchain/JVM/API, Firebase scope, Secrets | Modernisasi build dan kepemilikan dependency |
| `shared_dependencies.gradle` | Hapus | Shared dependency script duplikatif | Diganti dependency per-module |
| `core/google-services.json` | Hapus | Config Firebase duplikat pada library | Google Services hanya diperlukan di app |
| `.github/workflows/android-ci.yml` | Baru | JDK17, Android SDK36, Gradle cache, build/test/lint | CI untuk main/PR |
| `local.defaults.properties` | Baru | Placeholder nonsecret untuk MAPS_API_KEY | Build tanpa secret; nilai lokal berada di file ignored |
| `app/src/main/java/com/ppm/selat/SelatActivity.kt` | Baru | Insets system bars/cutout untuk API36 | Menjaga konten screen di area aman edge-to-edge |
| `app/src/main/java/com/ppm/selat/**Activity.kt` (25 file) | Refactor mekanis terarah | Activity mewarisi `SelatActivity`; beberapa log sensitif dihapus | Penerapan insets terpusat; sanitasi data log |
| `app/src/main/AndroidManifest.xml` | Security/config | Maps key reference, permission dedup/capping, exported, target runtime | Credential/config dan Android 13/16 behavior |
| `app/src/main/res/values/themes.xml` | Android UI | Opt-out edge-to-edge dihapus | Target API36 mewajibkan edge-to-edge |
| `app/src/main/res/xml/backup_rules.xml`, `data_extraction_rules.xml` | Security | APP_DATA dikecualikan dari cloud/device transfer | Data profil lokal tidak dicadangkan |
| `core/src/main/AndroidManifest.xml` | Permission | `ACCESS_NETWORK_STATE` tetap pada module pemakai; permission notifikasi duplikat dihapus | Permission dimiliki core/network utility |
| `core/src/main/java/com/ppm/selat/core/di/CoreModule.kt` | Security | BODY logger dihapus | Menghindari request/response sensitif |
| `core/src/main/java/com/ppm/selat/core/data/AuthRepository.kt`, `core/src/main/java/com/ppm/selat/core/utils/DataMapper.kt`, `core/src/main/java/com/ppm/selat/core/utils/AESEncryption.kt` | Security | Log user, register, Firestore doc, exception dihapus | Mengurangi data sensitif di log |
| `app/src/main/java/com/ppm/selat/finish_payment/FinishPaymentActivity.kt` | Permission | Izin notifikasi dicek/diminta sebelum kirim | Menghilangkan lint/crash saat ditolak |
| `app/src/main/java/com/ppm/selat/proof_booking/ProofBookingActivity.kt` | Storage | API30+ menggunakan hasil check akses file dan mengirim invoice hanya saat izin ada | Menghindari request WRITE yang tidak berlaku pada Android modern |
| `app/src/main/java/com/ppm/selat/profile/ProfileActivity.kt` | Lint | Override Back usang dihapus | Default Activity Back sudah menutup screen |
| `core/src/main/java/com/ppm/selat/core/ui/home/ListSedanAdapter.kt`, `ListSuvAdapter.kt`, `app/src/main/java/com/ppm/selat/detail_car/DetailCarActivity.kt` | Dependency compatibility | Glide listener signatures diselaraskan ke 4.16.0 | Compiler/runtime Glide kini sama |
| `core/src/main/res/layout/login_history_card.xml` | Lint/layout | View LinearLayout kosong tanpa constraint dihapus | Error MissingConstraints awal |

Selain file terdaftar, working tree `local.properties` berisi key yang sama dan sudah di-ignore. File itu tidak termasuk perubahan Git.

## 10. Build & Test Results

Validasi bersih dilakukan setelah `./gradlew clean`:

| Validation Command | Status | Hasil | Keterangan |
|---|---|---|---|
| `./gradlew clean` | PASSED | Output build dibersihkan | Memastikan build tidak mengandalkan output lama |
| `./gradlew :app:assembleDebug` | PASSED | APK debug berhasil | API36, Firebase config app, Maps local config |
| `./gradlew :app:assembleRelease` | PASSED | Release assembly berhasil | Tidak membuktikan production signing/upload |
| `./gradlew :app:testDebugUnitTest` | PASSED | 1 test, 0 failure | Unit test app |
| `./gradlew :core:testDebugUnitTest` | PASSED | 7 test, 0 failure | Termasuk RegionFlowTest |
| `./gradlew :app:lintDebug` | PASSED | 0 error; warning existing tetap ada | Baseline 2 error/648 warning |
| `./gradlew :core:lintDebug` | PASSED | 0 error; warning existing tetap ada | Baseline 3 error/78 warning |
| `./gradlew :app:dependencies --configuration debugRuntimeClasspath` | PASSED | Graph ter-resolve | Firebase BoM, AndroidX, Koin, Retrofit/OkHttp dan Glide terverifikasi |
| `./gradlew :app:dependencyInsight --dependency okhttp --configuration debugRuntimeClasspath` | PASSED | OkHttp 4.12.0 dipilih | Retrofit request 3.14.9 diselesaikan ke versi BOM |
| `./gradlew :app:assembleDebug :app:assembleRelease` sesudah key lokal dikonfigurasi | PASSED | Debug dan release berhasil lagi | Maps plugin membaca konfigurasi lokal |
| `adb devices -l` | NOT VERIFIED | Tidak ada device/emulator terhubung | Smoke test runtime tidak dapat dilakukan |

Build menunjukkan dependency resolution, compile Kotlin, manifest/resource linking, duplicate-class check, dex, packaging dan release lint vital berhasil. Release tidak di-sign dengan production key; ukuran APK/AAB dan minified R8 tidak diukur.

Lint setelah perubahan masih melaporkan sekitar 637 warning pada app dan 76 pada core sebelum cleanup terakhir; mayoritas deprecated APIs/layout warnings lama. Tidak ada lint error yang tersisa pada full validation. Laporan mesin berada di `app/build/reports/lint-results-debug.html` dan `core/build/reports/lint-results-debug.html` (generated, tidak ditambahkan ke Git).

## 11. Continuous Integration

Workflow baru `.github/workflows/android-ci.yml` dipicu push ke `main` dan pull request menuju `main`. Ia memakai permission `contents: read`, concurrency cancellation, checkout, JDK 17, Android SDK API 36/build-tools 36, Gradle setup/cache, lalu debug build, kedua unit-test task, dan kedua lint task. Workflow tidak melakukan deploy, publish, mengubah Firebase, atau memakai production signing.

`app/google-services.json` sudah menjadi file repo sebelum fase ini. Maps secret tidak diperlukan untuk compile; bila ingin Maps berfungsi pada runner, tambahkan GitHub Actions Secret bernama `MAPS_API_KEY`. Workflow menggunakannya bila tersedia; tanpanya build memakai placeholder yang tidak menghasilkan credential baru. Workflow baru belum dijalankan oleh GitHub Actions, jadi status CI remote `NOT VERIFIED`.

## 12. Regression Assessment

Terbukti melalui build/test/lint: dua module compile; Firebase dependency graph dipertahankan; unit tests yang ada lulus; manifest merger dan release packaging lulus; Retrofit/OkHttp resolusi dan Glide compile lulus.

Belum diuji: splash/onboarding/login/register/reset password, katalog/search/filter/detail, profil, Maps runtime, payment simulation, transaksi, invoice PDF/image export, Firebase sign-in/session, notifikasi pada Android 13+, restore backup, dan layout edge-to-edge pada API 36. Tidak ada emulator/perangkat dan tidak ada data transaksi yang dibuat.

Potensi regression utama berasal dari perubahan system bar layout API 36, izin `MANAGE_EXTERNAL_STORAGE` untuk invoice, izin notifikasi yang dapat ditolak, `APP_DATA` yang tidak dipulihkan dari backup, dan Maps yang memerlukan key valid serta restriction eksternal.

## 13. Breaking Changes & Risk Assessment

| Risiko | Dampak | Mitigasi / status |
|---|---|---|
| Target SDK 33 → 36 | Edge-to-edge enforcement Android 16 dan runtime behavior lebih baru | Insets dipusatkan di `SelatActivity`; perlu smoke test semua screen API36 |
| minSdk tetap 21, Firebase BoM 32.8.1 | Firebase bukan versi terbaru | Firebase BoM33.16 terbukti meminta API23; keputusan minSdk ditunda dan dicatat |
| `MANAGE_EXTERNAL_STORAGE` | Google Play bisa menolak bila alasan file access tidak memenuhi kebijakan | Migrasi invoice ke SAF/MediaStore atau buktikan eligible sebelum publikasi |
| Maps key keluar dari manifest | Konfigurasi Maps memerlukan `local.properties`/GitHub Secret | Nilai lama dipertahankan lokal; cek restriction package/signing/API; key tetap bisa diekstrak |
| Backup `APP_DATA.xml` dikecualikan | Profil lokal tidak pulih dari backup | Profil dapat dimuat kembali dari Firebase; restore belum diuji |
| Glide 4.16.0 | Callback sekarang memakai signature non-null yang benar | Debug/release compile bersih; visual loading belum diuji |
| iText PDF 5.0.6 | Versi lama membawa BouncyCastle 1.38 dan lisensi AGPL/commercial | Dipertahankan karena dipakai; tinjauan lisensi/upgrade/alternatif diperlukan sebelum distribusi |
| Release tidak minified | R8 dan consumer ProGuard belum terbukti | Baseline dipertahankan; uji minified release sebelum mengaktifkan shrink |

Application ID dan namespace tidak berubah. Firebase project/data, password/PIN format, navigasi, dan domain flow tidak dimigrasikan.

## 14. Deferred Technical Debt

- Firebase minimum API 21 memerlukan tradeoff versi/dukungan SDK; putuskan sebelum pembaruan Firebase lebih lanjut.
- Ekspor invoice memakai akses file luas. Desain MediaStore/SAF perlu memindahkan output image/PDF tanpa mengubah kontrak UI secara keliru.
- Koin 3.2.2 masih perlu rencana upgrade; Koin 4.2.2 membawa kebutuhan minimum SDK 23 pada Android module, bertentangan dengan minSdk21.
- iText 5.0.6, AGPL/commercial distribution, dan BouncyCastle 1.38 perlu review; jangan mengganti tanpa menguji dokumen invoice.
- AES/PIN, debug logging non-sensitif, API `NetworkInfo`, posisi RecyclerView deprecated, serta API Firebase/Activity deprecated masih ada.
- R8 belum aktif dan rules project/consumer kosong; evaluasi dengan minified release sebelum optimasi rilis.
- Session/backup behavior, upload Crashlytics mapping, Maps key restriction, serta runtime permission flows belum dibuktikan pada device.
- Automated test coverage tetap kecil (8 unit test dan belum ada instrumented test yang dijalankan).

## 15. Acceptance Criteria Evaluation

| Kriteria | Status | Bukti / alasan |
|---|---|---|
| Baseline build dan test dicatat | PASSED | Section 2 memuat hasil baseline aktual |
| Gradle/AGP/Kotlin/JDK kompatibel | PASSED | Wrapper, daemon 17, build debug/release berhasil |
| Keputusan compile/target/min SDK terdokumentasi | PASSED | API36/API36/API21; target memenuhi persyaratan Play saat ini |
| Java/Kotlin JVM target konsisten | PASSED | Java 17 dan Kotlin JVM 17 |
| Debug build | PASSED | `assembleDebug` clean build |
| Release assembly | PASSED | `assembleRelease`; production signing tetap belum diverifikasi |
| Version Catalog | PASSED | `gradle/libs.versions.toml`; root/module memakai alias |
| Dependency duplikat dibersihkan | PASSED | Shared script dihapus dan dependency dibagi per module |
| Dependency conflicts dievaluasi | PASSED | Runtime graph dan OkHttp dependencyInsight; build tanpa duplicate classes |
| Glide runtime/compiler kompatibel | PASSED | Keduanya 4.16.0, compilation berhasil |
| Dependency tak terpakai diverifikasi sebelum remove | PASSED | SafetyNet/Koin extensions/test metadata tidak punya usage; dihapus |
| Versi dependency dinamis | PASSED | Catalog memuat versi tetap; tidak ada `+`/`latest.release` |
| Kotlin tetap digunakan | PASSED | Tidak berubah |
| XML dan ViewBinding tetap digunakan | PASSED | Tidak berubah; buildFeatures tetap aktif |
| Clean Architecture/MVVM tetap | PASSED | Tidak ada rewrite domain/repository/use case |
| Koin tetap | PASSED | Koin Core/Android/Compat tetap digunakan pada versi yang kompatibel dengan minSdk21 |
| Module app/core tetap | PASSED | Project graph tetap dua module |
| Firebase Auth/Firestore/Storage | PASSED | Ada pada graph runtime melalui `core` |
| Firebase Analytics/Crashlytics | PASSED | Ada pada graph runtime melalui `app` |
| Firebase KTX dievaluasi | PASSED | KTX Analytics langsung dihapus; Analytics standar dipakai |
| Firebase project/data tidak dimigrasikan | PASSED | Tidak ada perubahan project/data eksternal |
| Sensitive logging | PASSED | Data auth/profile/PIN/firestore dan BODY logging dibuang |
| Manifest dan permission dievaluasi | PASSED | Duplikasi dibersihkan; izin fitur dinilai dan cap diterapkan |
| Backup configuration dievaluasi | PASSED | APP_DATA dikecualikan cloud/device backup |
| Credential tidak ditambahkan ke Git | PASSED | Maps key hanya local ignored; defaults hanya placeholder |
| Supabase SDK/Ktor/version plan ditemukan | PASSED | SDK 3.2.3, Ktor 3.2.3 dan engine/serialization dinilai |
| Supabase SDK production dependency dihindari | PASSED | Tidak ditambahkan |
| Existing unit tests dijalankan | PASSED | App 1/1, core 7/7, termasuk RegionFlowTest |
| Lint dijalankan | PASSED | Kedua task lulus; warning existing tercatat |
| Dependency graph diperiksa | PASSED | `dependencies` dan `dependencyInsight` berhasil |
| Smoke test device | NOT VERIFIED | Tidak ada device/emulator terhubung |
| GitHub Actions workflow tersedia | PASSED | Workflow dibuat dan hanya menjalankan validation |
| GitHub Actions remote berhasil | NOT VERIFIED | Workflow belum dieksekusi di GitHub |

## 16. Recommendation for Phase 2B

1. Decouple domain models dari tipe Firebase yang masih terekspos di public API `core`; mulai dari Auth/Firestore contracts agar adapter migrasi dapat diuji tanpa Firebase runtime.
2. Tetapkan repository contracts dan mapping boundary sebelum menambahkan Supabase. Pertahankan kontrak Emsifa Retrofit secara terpisah.
3. Seragamkan error model dan coroutine cancellation/timeout pada data layer tanpa mengganti behavior transaksi secara massal.
4. Pisahkan UI state loading/success/error dari pesan exception; tambah test pada alur profil dan autentikasi.
5. Audit migrasi data mapping Firebase → domain → Supabase dan penanganan field nullable sebelum menyiapkan schema.
6. Putuskan minSdk21 vs API23 Firebase / API26 Supabase dengan data pengguna dan perangkat yang didukung; verifikasi desugaring terhadap dependency penuh jika memilih mempertahankan API21.
7. Migrasikan invoice ke MediaStore/SAF, tinjau eligibility `MANAGE_EXTERNAL_STORAGE`, lalu smoke test PDF/image export pada API29, 30, 33, dan 36.
8. Jalankan visual/runtime matrix API 21/23/26/29/33/36 untuk insets, notifikasi, Maps, auth session, dan backup. Jalankan CI pada GitHub setelah secret Maps (jika diperlukan) disediakan.
9. Review lisensi dan alternatif iText5 serta R8 rules secara terpisah sebelum rilis production.

Rekomendasi ini tidak diimplementasikan pada Phase 2A.

## 17. Final Conclusion

**`CONDITIONALLY READY FOR PHASE 2B`**

Fondasi build, catalog, Firebase preservation, unit tests, lint, dan debug/release assembly sudah terbukti dari build bersih. Kesiapan bersyarat berasal dari tidak adanya smoke test API36, kebijakan Play untuk izin all-files, Firebase yang ditahan pada BoM32.8.1 demi minSdk21, serta CI remote yang belum diverifikasi. Tidak ada fase berikutnya yang dimulai.

Commit yang disarankan setelah review:

```text
build: modernize Android foundation and dependency management
```
