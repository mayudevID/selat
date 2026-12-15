# Phase 2B — Architecture Decoupling & Technical Debt Remediation

Tanggal: 15 Desember 2026  
Repository: Selat (main)  
Commit awal: 728b4fdef1b42f26d50273c7382355e586381538  
Referensi Phase 1: 5b72c357818f94b7a08deb18328bb225723f40d0

## 1. Executive Summary

Phase 2B memisahkan kontrak domain dari Firebase, Android Parcelable, dan result yang sebelumnya berada di data layer. Parcelable navigasi kini dimiliki app; Firebase SDK tetap berada di adapter data. Resource dan AppError dimiliki domain, kontrak auth memakai nama netral backend, state user dibuka sebagai StateFlow, serta pemetaan kendaraan dan profile update diperbaiki.

Invoice PDF/JPEG kini memakai PdfDocument dan Storage Access Framework (SAF); permission all-files, iText, Dexter, dan repository iText dihapus. Test regresi meningkat dari 8 menjadi 17.

Validasi lokal bersih lulus: debug/release assembly, unit test app/core, lint app/core. Lint memiliki nol error; warning tersisa 633 di app dan 77 di core. Tidak ada emulator/perangkat. Remote CI untuk workflow baru belum berjalan. Profile photo tetap menggunakan path Firebase yang sama sehingga kegagalan Firestore setelah upload memerlukan perhatian.

**Kesimpulan: CONDITIONALLY READY FOR PHASE 3.** Kontrak domain dan dependency boundary siap; remote CI, runtime smoke test, dan profile image failure path belum terverifikasi. minSdk tetap API 21 karena tidak ada persetujuan eksplisit untuk menaikkan minimum perangkat.

## 2. Repository Baseline

| Item | Kondisi sebelum edit |
|---|---|
| Branch / HEAD | main / 728b4fdef1b42f26d50273c7382355e586381538 |
| Working tree | Bersih; tidak ada perubahan pengguna yang tertimpa |
| Laporan Phase 2A | docs/modernization/PHASE_2A_ANDROID_FOUNDATION_REPORT.md dibaca seluruhnya |
| Module / UI | app, core; Kotlin, XML, ViewBinding, MVVM, Koin |
| Gradle / AGP / Kotlin | 8.14.9 / 8.13.2 / 2.2.21 |
| JDK / JVM | Gradle daemon JDK 17.0.14; Java dan Kotlin target 17 |
| SDK | min 21, compile 36, target 36 |
| Host | macOS 27.2.1 arm64 |
| Firebase / Koin | BoM 32.8.1 / Koin 3.2.2 |
| Retrofit / OkHttp | 2.11.0 / 4.12.0 |
| Test baseline | App 1, core 7, total 8 |

Baseline ./gradlew --version dan task assembleDebug, assembleRelease, kedua unit test, serta kedua lint berhasil sebelum edit. Tidak ada lint error. Output awal tidak menyimpan jumlah warning terpisah. Warning compiler mencakup adapterPosition, Firebase updateEmail/persistence, serta NetworkInfo.activeNetworkInfo.

Phase 2A sudah menaikkan compile/target ke API 36, JVM ke 17, memakai Version Catalog dan memecah dependencies per module. Audit saat ini memverifikasi minSdk 21 masih aktif; dependency compatibility tidak diasumsikan dari laporan lama saja.

## 3. GitHub Actions Remediation

Run 49549081316 gagal pada Set up Android SDK. Log aktual menunjukkan android-actions/setup-android@v3 meminta package default tools dan platform-tools. sdkmanager tidak lagi menemukan package legacy tools dan keluar dengan code 1. Penyebabnya bukan Gradle.

Workflow kini memakai android-actions/setup-android@v4 dengan packages hanya platform-tools, lalu memasang platforms;android-36 dan build-tools;36.0.0. Action menerima SDK licenses tanpa meminta tools. Checkout, setup-java, dan Gradle setup memakai checkout@v7, setup-java@v6, setup-gradle@v6.5.0 yang memakai Node 24. Trigger push/pull_request ke main, contents: read, concurrency, timeout, serta dependency cache dipertahankan.

Workflow hanya menjalankan assembleDebug, unit tests app/core, dan lint app/core. Tidak ada deployment, production signing, atau credential produksi. Perubahan lokal belum dijalankan GitHub Actions: status remote CI **NOT VERIFIED**.

## 4. SDK & Dependency Changes

| Komponen | Sebelum | Sesudah | Alasan | Risiko |
|---|---|---|---|---|
| minSdk app/core | 21 | 21 | Tidak ada persetujuan untuk mengurangi dukungan perangkat | Supabase Kotlin SDK langsung mungkin meminta API 26 |
| compile/target | 36/36 | 36/36 | Dipertahankan | Runtime API 36 belum diuji |
| JVM | 17/17 | 17/17 | Dipertahankan | Tidak ada perubahan |
| Firebase BoM | 32.8.1 | 32.8.1 | Kompatibel dengan minSdk yang dipertahankan | Versi Firebase lebih lama |
| Koin | 3.2.2 | 3.2.2 | Koin 4.x yang dievaluasi meminta API 23 | Perlu keputusan minSdk untuk upgrade |
| Coroutines/Retrofit/OkHttp | 1.10.2/2.11.0/4.12.0 | Sama | Tidak perlu upgrade untuk scope ini | Tidak ada |
| Firebase Auth/Firestore scope | api | implementation | Consumer app tidak lagi mengimpor Firebase | Consumer luar repo perlu deklarasikan dependency sendiri |
| iText 5.0.6 | app dependency | Dihapus | Diganti PdfDocument | Hasil layout perlu smoke test |
| Dexter 6.2.3 | app dependency | Dihapus | SAF menangani ekspor | Tidak ada permission flow lama |
| Repository iText | settings.gradle | Dihapus | Tidak ada dependency pemakai | Build membuktikan resolusi |
| GitHub Actions | setup-android v3, actions v4 | setup-android v4, Node 24 actions | Hindari package tools yang dihapus dan runtime Node lama | Remote run menunggu push |

Tidak ada Supabase SDK, schema, data migration, Koin upgrade, ataupun Firebase upgrade.

## 5. Architecture Assessment

Sebelum perubahan, domain/use cases mengimpor Resource dari data layer. Auth contract mengekspos Uri, FirebaseUser, MutableStateFlow dan disablePersistence. Model Car/Order/User membawa Android Parcelable/provider/serialization imports. PaymentRepository membaca availability lewat concrete Firestore source.

Sesudah perubahan:

Presentation (Activity, ViewModel, navigation model) → Domain (model, contract, Resource, AppError)  
Data implementations → Domain contracts  
Data implementations → Firebase / Retrofit / SharedPreferences  
Koin composition root → Presentation dan data implementations

Repository contracts berada di domain dan adapter data mengimplementasikannya. PaymentRepository membaca availability melalui ICarRepository. Firestore configuration pindah ke Koin composition root. Domain tetap berada dalam Android module core; package-level independence bukan compile-time module isolation.

## 6. Domain Decoupling

Grep dan DomainBoundaryTest memeriksa seluruh core/domain. Tidak ditemukan import android.*, androidx.*, Firebase, Gson, Retrofit, OkHttp, core.data, atau core.utils. Model Car, Order, User, Regency kini berupa Kotlin models. Enum bisnis dipindah ke domain.

Parcelable untuk Car, gambar/spec, dan Order berada di app/navigation/NavigationModels.kt dengan mapper eksplisit. UserDataStorage menjadi persistence DTO lokal; DTO Emsifa tetap pada response package. DocumentSnapshot hanya dipakai pada mapper adapter data.

Tidak ada remaining package boundary violation pada domain. Domain belum menjadi Gradle module tersendiri, sesuai batasan dua module.

## 7. Repository & Use Case Refactoring

| Contract | Sebelum | Sesudah | Alasan |
|---|---|---|---|
| Auth sign in/up/out | loginToFirebase, registerToFirebase, logoutFromFirebase | signIn, signUp, signOut | Netral backend |
| User/session state | MutableStateFlow, isUserSigned | StateFlow read-only, observeAuthentication | State encapsulation |
| Profile image | Android Uri | URI String; konversi di Storage adapter | Tidak mengekspos Android ke domain |
| Persistence | disablePersistence pada use case, dipanggil splash | Firestore settings saat DI singleton dibuat | Konfigurasi Firebase di composition root |
| Car availability | Flow<Int>, concrete Firestore source di PaymentRepository | Flow<Resource<Int>>, lewat ICarRepository | Error dan nilai melewati contract |
| Payment getPaymentData | TODO pada repository dan use case | Contract dihapus setelah tidak ditemukan consumer | Tidak membuat data/hasil palsu |
| Region result | Resource dari data package | Resource domain-owned | Arah dependency benar |

Consumer app diperbarui. Flow/filter, Firebase auth, katalog, dan simulasi pembayaran tetap dipertahankan. Callback onItemDeleted pada payment adapter juga berisi TODO tetapi tidak dipanggil adapter; callback tak terpakai dihapus, sedangkan klik/dialog hapus tetap berjalan.

## 8. DTO & Mapper Improvements

Car mapper sekarang membedakan field price dan available. Stok nol valid; nilai negatif, overflow, format numeric invalid, field wajib hilang, nested photo/spec malformed, dan koordinat nonfinite/di luar rentang ditolak dengan DataMappingException. Invalid mapping menjadi Resource.Error(AppError.InvalidData), bukan angka nol.

Order dan payment method mapping tidak memakai forced casts atau string "null"; invalid field menghasilkan mapping error. Field Firestore dan bentuk koleksi tidak berubah.

Profile photo update menggunakan copy(photoUrl=...), dengan regression test untuk preservasi field lain. Penghapusan foto lama sebelum upload dihilangkan. Path tetap profilePicture/$uid.png. Jika upload sukses lalu update Firestore gagal, URL/cache lama mungkin tidak lagi menunjuk object yang benar. Object path unik bergantung pada Storage Rules yang tidak tersedia pada repo, jadi tidak diubah spekulatif dan dicatat sebagai risiko.

## 9. Error Handling

Resource dan sealed AppError kini domain-owned. Kategori meliputi unauthorized, network unavailable, timeout, not-found, validation, conflict, invalid-data, dan unknown. Availability meneruskan cancellation dan tidak mengubah error menjadi stok sukses. Adapter auth memetakan error code umum ke pesan Indonesia; adapter Firebase/Storage/Firestore dan region yang disentuh tidak mengirim raw exception ke UI. Region meneruskan CancellationException tanpa log detail exception.

Empty list katalog/region menjadi success-empty; missing detail kendaraan menghasilkan error; branch Firebase Empty yang disentuh kini terminal; SnapshotFlow memanggil close(error) dan tetap unregister listener pada awaitClose.

Cakupan belum lengkap: beberapa Firebase failures masih memakai kategori Unknown; Resource.message masih dapat dibaca consumer; seluruh timeout/error-code/cancellation matrix belum diuji. Jadi error handling sudah dimiliki domain, tetapi klasifikasi seluruh aplikasi belum selesai.

## 10. Coroutines & State Management

Mutable user state menjadi private; public API memakai StateFlow. Logout mereset state memory meski disk cleanup gagal. Local persistence dan region datasource meneruskan CancellationException. Availability memakai Resource dan error terminal. Snapshot listener error ditutup sebagai error dan awaitClose melepas registration.

Consumer LiveData tetap memakai asLiveData lifecycle-aware. Tidak ada migrasi massal. UI state belum dikonsolidasikan untuk semua Activity. Firebase listener fake/cancellation test khusus belum dibuat.

## 11. Session & User Data Isolation

Logout melakukan Firebase sign-out sebelum cache cleanup. Setelah sukses, profile lokal dan state memory dikosongkan. Jika remove preference gagal, state memory tetap dibersihkan dan operasi melaporkan error. Unit test membuktikan local cache kembali ke unauthenticated profile.

Pencarian consumer menunjukkan PASSWD tidak lagi dipakai. API getPassword/savePassword dihapus dan nilai plaintext lama dibersihkan saat UserLocalDataSource dibuat. Tidak ada password store baru.

Profile persistence memakai DTO lokal. Test update foto membuktikan field profil selain photoUrl tetap sama. Pergantian akun nyata, restart, Firebase failure, dan cleanup lintas Firebase tidak diuji pada device. Foto Storage/Firestore tetap non-atomic.

## 12. Invoice & Storage Modernization

ProofBookingActivity menghasilkan PDF dengan android.graphics.pdf.PdfDocument lalu menyimpan melalui ActivityResultContracts.CreateDocument. Ekspor JPEG lama dipertahankan melalui SAF picker kedua setelah PDF tersimpan. Rendering dilakukan di UI thread; PDF/file encoding memakai Dispatchers.IO. Pembatalan picker bukan error; stream null, encoding dan I/O failure ditangani, bitmap dibersihkan.

MANAGE_EXTERNAL_STORAGE, READ_EXTERNAL_STORAGE, WRITE_EXTERNAL_STORAGE, Dexter, direct external path, iText dan repo iText tidak lagi direferensikan. Build/lint membuktikan compile/manifest, bukan runtime picker atau hasil PDF/JPEG. Dua file picker adalah perubahan interaksi yang perlu smoke test. Invoice memakai transaksi legacy dan bukan bukti pembayaran gateway.

## 13. Security Assessment

Dihapus akses all-files dan legacy public path. Error backend mentah untuk sumber yang disentuh tidak ditampilkan; cancellation tidak ditelan; domain tidak mengekspos Android/Firebase types. Firebase Auth/Firestore scope menjadi implementation.

Password/PIN/AES legacy, booking/payment client behavior, Firebase Rules (tidak ada rules file pada checkout), dan upload profile image lintas Storage/Firestore tetap ditunda. Tidak ada credential baru, schema/rules Firebase, payment gateway, atau Supabase dependency.

## 14. Changed Files

| File | Jenis | Deskripsi | Alasan |\n|---|---|---|---|\n| .github/workflows/android-ci.yml | CI | SDK setup menghindari package legacy tools; action Node 24. | Memiliki boundary/consumer terkait. |\n| app/build.gradle | Build/dependency | Firebase scope, dependency removal, repository atau workflow compatibility. | Memiliki boundary/consumer terkait. |\n| app/src/main/AndroidManifest.xml | Security | Permission storage legacy yang tak lagi digunakan dihapus. | Memiliki boundary/consumer terkait. |\n| app/src/main/java/com/ppm/selat/auth/login/LoginActivity.kt | Consumer | UI/ViewModel dimigrasikan ke contract auth netral dan navigation model. | Memiliki boundary/consumer terkait. |\n| app/src/main/java/com/ppm/selat/auth/login/LoginViewModel.kt | Consumer | UI/ViewModel dimigrasikan ke contract auth netral dan navigation model. | Memiliki boundary/consumer terkait. |\n| app/src/main/java/com/ppm/selat/auth/register/RegisterActivity.kt | Consumer | UI/ViewModel dimigrasikan ke contract auth netral dan navigation model. | Memiliki boundary/consumer terkait. |\n| app/src/main/java/com/ppm/selat/auth/register/RegisterViewModel.kt | Consumer | UI/ViewModel dimigrasikan ke contract auth netral dan navigation model. | Memiliki boundary/consumer terkait. |\n| app/src/main/java/com/ppm/selat/auth/reset_password/ResetPasswordActivity.kt | Consumer | UI/ViewModel dimigrasikan ke contract auth netral dan navigation model. | Memiliki boundary/consumer terkait. |\n| app/src/main/java/com/ppm/selat/change_password/ChangePasswordActivity.kt | Consumer | UI/ViewModel dimigrasikan ke contract auth netral dan navigation model. | Memiliki boundary/consumer terkait. |\n| app/src/main/java/com/ppm/selat/change_password/ChangePasswordViewModel.kt | Consumer | UI/ViewModel dimigrasikan ke contract auth netral dan navigation model. | Memiliki boundary/consumer terkait. |\n| app/src/main/java/com/ppm/selat/detail_car/DetailCarActivity.kt | Consumer | UI/ViewModel dimigrasikan ke contract auth netral dan navigation model. | Memiliki boundary/consumer terkait. |\n| app/src/main/java/com/ppm/selat/detail_car/DetailCarViewModel.kt | Consumer | UI/ViewModel dimigrasikan ke contract auth netral dan navigation model. | Memiliki boundary/consumer terkait. |\n| app/src/main/java/com/ppm/selat/detail_profile/DetailProfileViewModel.kt | Consumer | UI/ViewModel dimigrasikan ke contract auth netral dan navigation model. | Memiliki boundary/consumer terkait. |\n| app/src/main/java/com/ppm/selat/edit_profile/EditAddressActivity.kt | Consumer | UI/ViewModel dimigrasikan ke contract auth netral dan navigation model. | Memiliki boundary/consumer terkait. |\n| app/src/main/java/com/ppm/selat/edit_profile/EditProfileActivity.kt | Consumer | UI/ViewModel dimigrasikan ke contract auth netral dan navigation model. | Memiliki boundary/consumer terkait. |\n| app/src/main/java/com/ppm/selat/edit_profile/EditProfileViewModel.kt | Consumer | UI/ViewModel dimigrasikan ke contract auth netral dan navigation model. | Memiliki boundary/consumer terkait. |\n| app/src/main/java/com/ppm/selat/finish_payment/FinishPaymentActivity.kt | Consumer | UI/ViewModel dimigrasikan ke contract auth netral dan navigation model. | Memiliki boundary/consumer terkait. |\n| app/src/main/java/com/ppm/selat/home/HomeActivity.kt | Consumer | UI/ViewModel dimigrasikan ke contract auth netral dan navigation model. | Memiliki boundary/consumer terkait. |\n| app/src/main/java/com/ppm/selat/home/HomeViewModel.kt | Consumer | UI/ViewModel dimigrasikan ke contract auth netral dan navigation model. | Memiliki boundary/consumer terkait. |\n| app/src/main/java/com/ppm/selat/location_car/LocationCarActivity.kt | Consumer | UI/ViewModel dimigrasikan ke contract auth netral dan navigation model. | Memiliki boundary/consumer terkait. |\n| app/src/main/java/com/ppm/selat/login_history/LoginHistoryActivity.kt | Consumer | UI/ViewModel dimigrasikan ke contract auth netral dan navigation model. | Memiliki boundary/consumer terkait. |\n| app/src/main/java/com/ppm/selat/navigation/NavigationModels.kt | Presentation model | Parcelable navigation models dan mapper eksplisit. | Memiliki boundary/consumer terkait. |\n| app/src/main/java/com/ppm/selat/payment/PaymentActivity.kt | Consumer | UI/ViewModel dimigrasikan ke contract auth netral dan navigation model. | Memiliki boundary/consumer terkait. |\n| app/src/main/java/com/ppm/selat/payment/PaymentViewModel.kt | Consumer | UI/ViewModel dimigrasikan ke contract auth netral dan navigation model. | Memiliki boundary/consumer terkait. |\n| app/src/main/java/com/ppm/selat/payment_method/PaymentMethodActivity.kt | Cleanup | Callback TODO yang tidak pernah dipanggil dihapus. | Memiliki boundary/consumer terkait. |\n| app/src/main/java/com/ppm/selat/pick_car/PickCarActivity.kt | Consumer | UI/ViewModel dimigrasikan ke contract auth netral dan navigation model. | Memiliki boundary/consumer terkait. |\n| app/src/main/java/com/ppm/selat/profile/ProfileActivity.kt | Consumer | UI/ViewModel dimigrasikan ke contract auth netral dan navigation model. | Memiliki boundary/consumer terkait. |\n| app/src/main/java/com/ppm/selat/profile/ProfileViewModel.kt | Consumer | UI/ViewModel dimigrasikan ke contract auth netral dan navigation model. | Memiliki boundary/consumer terkait. |\n| app/src/main/java/com/ppm/selat/proof_booking/ProofBookingActivity.kt | Storage | PdfDocument + SAF PDF/JPEG; file I/O di IO dispatcher. | Memiliki boundary/consumer terkait. |\n| app/src/main/java/com/ppm/selat/proof_booking/ProofBookingViewModel.kt | Consumer | UI/ViewModel dimigrasikan ke contract auth netral dan navigation model. | Memiliki boundary/consumer terkait. |\n| app/src/main/java/com/ppm/selat/search_car/SearchCarActivity.kt | Consumer | UI/ViewModel dimigrasikan ke contract auth netral dan navigation model. | Memiliki boundary/consumer terkait. |\n| app/src/main/java/com/ppm/selat/set_pin/SetPinActivity.kt | Consumer | UI/ViewModel dimigrasikan ke contract auth netral dan navigation model. | Memiliki boundary/consumer terkait. |\n| app/src/main/java/com/ppm/selat/splash/SplashActivity.kt | Consumer | UI/ViewModel dimigrasikan ke contract auth netral dan navigation model. | Memiliki boundary/consumer terkait. |\n| app/src/main/java/com/ppm/selat/splash/SplashViewModel.kt | Consumer | UI/ViewModel dimigrasikan ke contract auth netral dan navigation model. | Memiliki boundary/consumer terkait. |\n| app/src/main/java/com/ppm/selat/transaction/TransactionActivity.kt | Consumer | UI/ViewModel dimigrasikan ke contract auth netral dan navigation model. | Memiliki boundary/consumer terkait. |\n| core/build.gradle | Build/dependency | Firebase scope, dependency removal, repository atau workflow compatibility. | Memiliki boundary/consumer terkait. |\n| core/src/main/java/com/ppm/selat/core/data/AuthRepository.kt | Data/DI | Repository, adapter, error/session flow atau composition root diperbaiki. | Memiliki boundary/consumer terkait. |\n| core/src/main/java/com/ppm/selat/core/data/CarRepository.kt | Data/DI | Repository, adapter, error/session flow atau composition root diperbaiki. | Memiliki boundary/consumer terkait. |\n| core/src/main/java/com/ppm/selat/core/data/NetworkBoundResource.kt | Data/DI | Repository, adapter, error/session flow atau composition root diperbaiki. | Memiliki boundary/consumer terkait. |\n| core/src/main/java/com/ppm/selat/core/data/PaymentRepository.kt | Data/DI | Repository, adapter, error/session flow atau composition root diperbaiki. | Memiliki boundary/consumer terkait. |\n| core/src/main/java/com/ppm/selat/core/data/RegionRepository.kt | Data/DI | Repository, adapter, error/session flow atau composition root diperbaiki. | Memiliki boundary/consumer terkait. |\n| core/src/main/java/com/ppm/selat/core/data/Resource.kt | Move | Resource dipindahkan ke domain result package. | Memiliki boundary/consumer terkait. |\n| core/src/main/java/com/ppm/selat/core/data/source/SnapshotFlow.kt | Flow | Listener error diteruskan dan registration tetap dilepas. | Memiliki boundary/consumer terkait. |\n| core/src/main/java/com/ppm/selat/core/data/source/local/UserLocalDataSource.kt | Session | DTO lokal, StateFlow read-only, cache reset dan PASSWD cleanup. | Memiliki boundary/consumer terkait. |\n| core/src/main/java/com/ppm/selat/core/data/source/remote/AuthDataSource.kt | Data/DI | Repository, adapter, error/session flow atau composition root diperbaiki. | Memiliki boundary/consumer terkait. |\n| core/src/main/java/com/ppm/selat/core/data/source/remote/CarFirestoreDataSource.kt | Data/DI | Repository, adapter, error/session flow atau composition root diperbaiki. | Memiliki boundary/consumer terkait. |\n| core/src/main/java/com/ppm/selat/core/data/source/remote/PaymentDataSource.kt | Data/DI | Repository, adapter, error/session flow atau composition root diperbaiki. | Memiliki boundary/consumer terkait. |\n| core/src/main/java/com/ppm/selat/core/data/source/remote/RegionDataSource.kt | Data/DI | Repository, adapter, error/session flow atau composition root diperbaiki. | Memiliki boundary/consumer terkait. |\n| core/src/main/java/com/ppm/selat/core/data/source/remote/StorageDataSource.kt | Data/DI | Repository, adapter, error/session flow atau composition root diperbaiki. | Memiliki boundary/consumer terkait. |\n| core/src/main/java/com/ppm/selat/core/data/source/remote/UserFirestoreDataSource.kt | Data/DI | Repository, adapter, error/session flow atau composition root diperbaiki. | Memiliki boundary/consumer terkait. |\n| core/src/main/java/com/ppm/selat/core/di/CoreModule.kt | Data/DI | Repository, adapter, error/session flow atau composition root diperbaiki. | Memiliki boundary/consumer terkait. |\n| core/src/main/java/com/ppm/selat/core/domain/model/Car.kt | Domain boundary | Domain model, contract, result, dan error dipisahkan dari framework/provider. | Memiliki boundary/consumer terkait. |\n| core/src/main/java/com/ppm/selat/core/domain/model/Enums.kt | Domain boundary | Domain model, contract, result, dan error dipisahkan dari framework/provider. | Memiliki boundary/consumer terkait. |\n| core/src/main/java/com/ppm/selat/core/domain/model/OrderData.kt | Domain boundary | Domain model, contract, result, dan error dipisahkan dari framework/provider. | Memiliki boundary/consumer terkait. |\n| core/src/main/java/com/ppm/selat/core/domain/model/Regency.kt | Domain boundary | Domain model, contract, result, dan error dipisahkan dari framework/provider. | Memiliki boundary/consumer terkait. |\n| core/src/main/java/com/ppm/selat/core/domain/model/UserData.kt | Domain boundary | Domain model, contract, result, dan error dipisahkan dari framework/provider. | Memiliki boundary/consumer terkait. |\n| core/src/main/java/com/ppm/selat/core/domain/repository/IAuthRepository.kt | Domain boundary | Domain model, contract, result, dan error dipisahkan dari framework/provider. | Memiliki boundary/consumer terkait. |\n| core/src/main/java/com/ppm/selat/core/domain/repository/ICarRepository.kt | Domain boundary | Domain model, contract, result, dan error dipisahkan dari framework/provider. | Memiliki boundary/consumer terkait. |\n| core/src/main/java/com/ppm/selat/core/domain/repository/IPaymentRepository.kt | Domain boundary | Domain model, contract, result, dan error dipisahkan dari framework/provider. | Memiliki boundary/consumer terkait. |\n| core/src/main/java/com/ppm/selat/core/domain/repository/IRegionRepository.kt | Domain boundary | Domain model, contract, result, dan error dipisahkan dari framework/provider. | Memiliki boundary/consumer terkait. |\n| core/src/main/java/com/ppm/selat/core/domain/result/AppError.kt | Domain boundary | Domain model, contract, result, dan error dipisahkan dari framework/provider. | Memiliki boundary/consumer terkait. |\n| core/src/main/java/com/ppm/selat/core/domain/result/Resource.kt | Domain boundary | Domain model, contract, result, dan error dipisahkan dari framework/provider. | Memiliki boundary/consumer terkait. |\n| core/src/main/java/com/ppm/selat/core/domain/usecase/AuthInteractor.kt | Domain boundary | Domain model, contract, result, dan error dipisahkan dari framework/provider. | Memiliki boundary/consumer terkait. |\n| core/src/main/java/com/ppm/selat/core/domain/usecase/AuthUseCase.kt | Domain boundary | Domain model, contract, result, dan error dipisahkan dari framework/provider. | Memiliki boundary/consumer terkait. |\n| core/src/main/java/com/ppm/selat/core/domain/usecase/CarInteractor.kt | Domain boundary | Domain model, contract, result, dan error dipisahkan dari framework/provider. | Memiliki boundary/consumer terkait. |\n| core/src/main/java/com/ppm/selat/core/domain/usecase/CarUseCase.kt | Domain boundary | Domain model, contract, result, dan error dipisahkan dari framework/provider. | Memiliki boundary/consumer terkait. |\n| core/src/main/java/com/ppm/selat/core/domain/usecase/PaymentInteractor.kt | Domain boundary | Domain model, contract, result, dan error dipisahkan dari framework/provider. | Memiliki boundary/consumer terkait. |\n| core/src/main/java/com/ppm/selat/core/domain/usecase/PaymentUseCase.kt | Domain boundary | Domain model, contract, result, dan error dipisahkan dari framework/provider. | Memiliki boundary/consumer terkait. |\n| core/src/main/java/com/ppm/selat/core/domain/usecase/RegionInteractor.kt | Domain boundary | Domain model, contract, result, dan error dipisahkan dari framework/provider. | Memiliki boundary/consumer terkait. |\n| core/src/main/java/com/ppm/selat/core/domain/usecase/RegionUseCase.kt | Domain boundary | Domain model, contract, result, dan error dipisahkan dari framework/provider. | Memiliki boundary/consumer terkait. |\n| core/src/main/java/com/ppm/selat/core/ui/payment_method/ListPaymentMethodAdapter.kt | Cleanup | Callback TODO yang tidak pernah dipanggil dihapus. | Memiliki boundary/consumer terkait. |\n| core/src/main/java/com/ppm/selat/core/utils/DataMapper.kt | Mapper | Boundary mapping Firestore dengan validasi tipe/nilai. | Memiliki boundary/consumer terkait. |\n| core/src/main/java/com/ppm/selat/core/utils/EnumClass.kt | Domain boundary | Enum bisnis dimiliki domain; typealias dipertahankan untuk consumer internal. | Memiliki boundary/consumer terkait. |\n| core/src/test/java/com/ppm/selat/core/architecture/DomainBoundaryTest.kt | Regression test | Mapper, session, profile photo, domain boundary atau region flow. | Memiliki boundary/consumer terkait. |\n| core/src/test/java/com/ppm/selat/core/data/AuthRepositoryTest.kt | Regression test | Mapper, session, profile photo, domain boundary atau region flow. | Memiliki boundary/consumer terkait. |\n| core/src/test/java/com/ppm/selat/core/data/RegionFlowTest.kt | Regression test | Mapper, session, profile photo, domain boundary atau region flow. | Memiliki boundary/consumer terkait. |\n| core/src/test/java/com/ppm/selat/core/data/UserLocalDataSourceTest.kt | Regression test | Mapper, session, profile photo, domain boundary atau region flow. | Memiliki boundary/consumer terkait. |\n| core/src/test/java/com/ppm/selat/core/utils/CarMappingTest.kt | Regression test | Mapper, session, profile photo, domain boundary atau region flow. | Memiliki boundary/consumer terkait. |\n| gradle/libs.versions.toml | Build/dependency | Firebase scope, dependency removal, repository atau workflow compatibility. | Memiliki boundary/consumer terkait. |\n| settings.gradle | Build/dependency | Firebase scope, dependency removal, repository atau workflow compatibility. | Memiliki boundary/consumer terkait. |

## 15. Automated Testing

| Test Suite | Jumlah Test | Passed | Failed | Fokus |
|---|---:|---:|---:|---|
| App | 1 | 1 | 0 | Existing app unit test |
| Core | 16 | 16 | 0 | Region, mapper, user cache, profile update, domain imports |
| Total | 17 | 17 | 0 | JVM unit tests; bukan runtime device |

Regression baru meliputi car price/availability, stok nol, nilai invalid/missing, nested map/koordinat, profile preservation, logout cache reset, dan domain boundary. RegionFlowTest tetap ada. Belum ada instrumented test PDF/SAF, Firebase listener cleanup, Firebase account switching, auth matrix, atau ViewModel matrix. Baseline 8 tests.

## 16. Build & Validation Results

| Perintah | Status | Hasil | Keterangan |
|---|---|---|---|
| Baseline git status/branch/HEAD | PASSED | Clean, main, 728b4fd | Sebelum edit |
| ./gradlew --version | PASSED | Gradle 8.14.9, daemon JDK 17 | Lokal |
| Baseline build/test/lint | PASSED | Semua task yang diminta | Sebelum edit |
| ./gradlew clean | PASSED | BUILD SUCCESSFUL | Output bersih |
| :app:assembleDebug | PASSED | BUILD SUCCESSFUL | Clean final matrix |
| :app:assembleRelease | PASSED | BUILD SUCCESSFUL | Signing produksi tidak diverifikasi |
| :app:testDebugUnitTest | PASSED | 1/1 | Clean final matrix |
| :core:testDebugUnitTest | PASSED | 16/16 | Clean final matrix |
| :app:lintDebug | PASSED | 0 error, 633 warnings | Tidak di-suppress |
| :core:lintDebug | PASSED | 0 error, 77 warnings | Tidak di-suppress |
| App/core debugRuntimeClasspath | PASSED | Firebase ada; Supabase tidak ada | Dependency graph resolve |
| Domain boundary static test | PASSED | No forbidden imports | Package-level |
| adb devices -l | NOT VERIFIED | Tidak ada perangkat | Runtime tidak dilakukan |
| GitHub remote run | NOT VERIFIED | Run lama masih failure | Perubahan belum dipush |

Warning lint meliputi isu layout/accessibility dan deprecated APIs Firebase updateEmail/setPersistenceEnabled, RecyclerView adapterPosition, NetworkInfo.activeNetworkInfo. Tidak ada lint error yang ditutupi.

## 17. Architecture Boundary Verification

| Boundary | Hasil |
|---|---|
| Firebase import pada domain | Tidak ada; grep dan test lulus |
| Android import pada domain | Tidak ada; navigation Parcelable di app |
| Data/Retrofit/OkHttp import pada domain | Tidak ada |
| Mutable state publik | Read-only StateFlow; mutable state dimiliki local source |
| Firebase exposure core | Auth/Firestore implementation, Storage implementation |
| Firebase pada presentation app | Tidak ditemukan import pada source app |
| DTO sebagai UI state | Domain models; Parcelable hanya untuk Intent |
| Gradle isolation | Domain tetap di Android library core; bukan module compile-time terpisah |

## 18. Regression Assessment

Compile, debug/release assembly, test, dan lint membuktikan consumer migration serta dependency resolution. Region test bertahan, mapper/session/profile mendapat regression coverage. Firebase tetap backend aktif; booking/payment business semantics dan Firestore schema tidak diganti.

Belum diverifikasi: auth/logout terhadap Firebase nyata, Maps, profile image upload, pergantian akun, PDF/JPEG picker, API 21/26/29/33/36 layout, keyboard/insets, release signing, Crashlytics upload, Google Play policy, remote CI. Risiko utama adalah profile photo object path, dua tahap SAF, dan Intent Parcelable yang hanya divalidasi compile.

Breaking source changes: method auth, package Resource, dan Parcelable domain model berganti; getPaymentData yang tak digunakan dihapus. Consumer eksternal core perlu memperbarui API. Application ID, namespace, Firebase data, minSdk tidak berubah.

## 19. Deferred Technical Debt

- Phase 3: Supabase Cloud, relational schema, migrations, constraints, RLS, storage policy, seed, dev/test environment.
- Phase 4: Password/PIN/AES legacy dan authentication lifecycle.
- Phase 5: Storage migration/rules dan versioned profile image lifecycle/rollback.
- Phase 6: Server-authoritative booking, stock consistency, server pricing, transactions/idempotency.
- Phase 7: Payment lifecycle, gateway, webhook, refund, idempotency.
- Phase 8: Tidak ada item spesifik baru yang dapat dipastikan dari audit; runtime/device acceptance masih belum terpenuhi.
- Phase 9: Tidak ada item spesifik baru dari scope; release signing/store deployment belum diuji dan tidak dilakukan.

Deprecated APIs dan R8/minified release juga tersisa. Tidak ada perubahan spekulatif.

## 20. Supabase Migration Readiness

**Ready at package boundary; conditionally ready at runtime.** Repository contracts dan domain models bebas Firebase/Android. Adapter baru dapat dipasang melalui Koin; mapping DTO tetap terisolasi; Resource/AppError memberi kontrak hasil. Tidak ada Supabase dependency/config.

Risiko: minSdk 21 berhadapan dengan minimum SDK SDK Supabase yang dicatat Phase 2A sebagai API 26; belum ada SDK untuk validasi. Error category coverage, profile/session end-to-end, upload lifecycle non-atomic, serta domain Gradle isolation tetap terbuka.

## 21. Acceptance Criteria Evaluation

| Kriteria | Status | Bukti / alasan |
|---|---|---|
| Domain bebas Firebase, Android, transport, data imports | PASSED | Grep + DomainBoundaryTest |
| Contracts netral backend; Koin DI | PASSED | Auth naming, Koin wiring |
| Model domain dipisah dari Parcelable/DTO | PASSED | Navigation/storage/API boundary |
| Firebase api tidak diperlukan oleh consumer repo | PASSED | implementation scope; build pass |
| Domain-owned result/error model | PASSED | Resource/AppError di domain |
| Semua provider errors dinormalisasi dan diuji | FAILED | Beberapa Unknown; tidak semua kategori/matrix |
| Empty responses/cancellation | PASSED | Terminal branch yang disentuh; cancellation diteruskan |
| State publik read-only dan logout cache reset | PASSED | StateFlow + regression test |
| Sign-in/account switch/session matrix | NOT VERIFIED | Tidak ada Firebase/device runtime |
| Listener error, cleanup dan cancellation test | FAILED | close(error)/awaitClose benar; Firebase fake test belum tersedia |
| Car availability/malformed mapper safe | PASSED | Validasi + regression |
| Photo update tidak mengubah field lain | PASSED | copy + repository test |
| Seluruh legacy order/payment/history mapper matrix | FAILED | Mapper diperkuat tetapi coverage belum lengkap |
| PdfDocument/SAF dan permission/dependency cleanup | PASSED | Static scan/build/lint |
| Invoice runtime export success/cancel/error | NOT VERIFIED | Tanpa device |
| SDK decision mengikuti authorization | PASSED | minSdk 21 dipertahankan |
| Firebase/Koin compatibility, no Supabase SDK | PASSED | Versions/graph diperiksa |
| CI setup failure dikoreksi | PASSED | setup-android v4 tanpa tools |
| Remote CI lulus | NOT VERIFIED | Belum dipush |
| Existing tests + regression tests lulus | PASSED | 8 menjadi 17; semua lulus |
| Debug/release assembly dan lint | PASSED | Clean final matrix, zero errors |
| Lifecycle/ViewModel seluruh aplikasi dites | FAILED | LiveData dipertahankan; tidak ada matrix penuh |
| Firebase aktif; no schema/payment/booking rewrite | PASSED | Diff dan graph |
| Runtime smoke test | NOT VERIFIED | adb tidak menemukan device |

## 22. Recommendation for Phase 3

Rencana teknis saja:

1. Siapkan project Supabase development/test terpisah; anon/public client key bukan authorization.
2. Desain relational schema dari data/flow terverifikasi; siapkan migration, rollback, constraints tanpa mendahului booking/payment Phase 6/7.
3. Tulis dan uji RLS positif serta cross-account negatif.
4. Tetapkan bucket/path ownership, MIME/size policy, versioned profile image lifecycle.
5. Buat seed non-production deterministik.
6. Putuskan minSdk21/API26 sebelum memilih client SDK; uji dependency metadata pada Kotlin/AGP/JDK matrix.
7. Pasang adapter Koin hanya pada environment test/dev setelah fake repository dan contract tests tersedia.

Tidak dibuat schema, Supabase project, migration, credentials, atau konfigurasi Supabase.

## 23. Final Conclusion

**CONDITIONALLY READY FOR PHASE 3**

Domain/repository boundary sudah dipisah, Firebase tetap backend aktif, mapper/session/invoice memiliki bukti compile/test, dan clean local validation lulus. Sebelum integrasi runtime: jalankan remote CI setelah push, smoke-test auth/photo/PDF/JPEG pada perangkat, putuskan minSdk, dan tetapkan Storage Rules/object path behavior untuk profile image.

Rekomendasi commit message:  
refactor: decouple domain architecture and remediate Android storage
