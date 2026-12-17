# Phase 6B — Android Booking Integration

## Baseline dan scope

Baseline: `7d8dbfaa26d26d59b3bfce1ff1c142a997ac0e6c`. Phase 6A telah diterima secara teknis: Database CI 49958396043 lulus 158 pgTAP, 52 Booking API, dan 63 concurrency assertions (serta existing regression suites); Android CI 49958395966 sukses. Tidak ada perubahan schema/RPC, pembayaran, atau scheduler pada Phase 6B.

## Implementasi

- Domain: BookingLocation, RentalPeriod (Instant), BookingAvailability, BookingQuote, BookingAttempt, BookingReceipt/Record, BookingStatus, typed BookingResult/BookingError, repository interface, dan use case. Tidak ada dependency SDK/Android di domain.
- Repository: semua 7 customer RPC Phase 6A. Read responses berupa array; create/cancel JSON envelope, termasuk business failure HTTP 200. Monetary values Long; validasi UUID, timestamp, timezone, currency, positive duration, dan konsistensi quote. Harga final berasal dari server; expected total hanya precondition.
- Transport: PostgREST HTTP melalui existing OkHttp dan existing Supabase Auth session. JWT dipin per request setelah owner diperiksa, hasil ditolak apabila owner berubah, cancellation membatalkan HTTP call; tidak ada service key, token logging, redirect, atau automatic transport retry. SDK tetap mengelola sesi dan refresh. Timeout/401/network failure ditampilkan dengan pesan yang aman.
- Koin: booking repository, use case dan ViewModel hanya diregistrasi pada Supabase mode. Firebase legacy path tidak dihapus.
- DetailCar: CTA "Atur penyewaan" pada original layout, hanya setelah catalog detail berhasil. Tidak mengklaim stok statis.
- BookingActivity: konfigurasi lokasi eligible, tanggal/jam pickup-return menurut zona lokasi (DST gap ditolak, ambiguous offset dipilih eksplisit), availability dan quote server, ringkasan harga dan dialog konfirmasi. Perubahan input menghapus quote. Receipt menampilkan nomor, status, periode, total dan expiry; tidak ada fake pembayaran atau konfirmasi.
- Idempotency: simpan fingerprint (car/location/period/expected total/key) ke private APP_DATA sebelum mutation, key scoped endpoint+owner+car, backup existing dikecualikan; retry setelah hasil tidak pasti atau recreation memakai payload yang sama. Duplicate submit diblokir, harga berubah memerlukan quote dan konfirmasi baru. Pending request yang belum pasti tetap terkunci dan tidak otomatis dikirim ulang. Setelah hasil definitif, hapus attempt yang cocok. Tidak menyimpan JWT.
- History: TransactionActivity asli dipakai dalam mode Supabase; pagination 20 rows, offset sesuai API, append/dedup, kegagalan page mempertahankan rows dan offset. Detail diambil menggunakan UUID dari server, menampilkan historical snapshot; cancel hanya pending dan memakai owner-scoped RPC. Refresh saat kembali dari detail. Status overdue ditampilkan sebagai batas waktu terlewati, bukan status expired palsu.
- Profile: entry Transaksi menjadi Riwayat pemesanan; row Pembayaran yang sebelumnya disembunyikan dipakai untuk Lokasi rental agar fitur existing tetap tersedia. Original Firebase Profile/Transaction/Payment routes tidak berubah pada legacy mode.
- Authentication: state initialization ditunggu, logout/recovery/account switch membatalkan operasi, membersihkan UI private dan mengarahkan kembali ke root sesuai sesi. Legacy checkout/PIN/wallet tidak diaktifkan untuk Supabase.

## Testing

Ditambahkan 6 test method di core SupabaseBookingRepositoryTest (locations; availability/quote; create/replay/payload; business errors; history/detail/cancel; HTTP/malformed/network/timeout/cancellation) dan 9 test method di app BookingViewModelTest (auth/input/quote invalidation, unavailable, duplicate submit, persisted retry setelah recreation, price change, persistence failure, account isolation, pagination retry, cancel/refresh). Existing test suites tidak dikurangi. Baseline 53 app + 52 core tests; target setelah tambahan 62 app + 58 core = 120, bukan hasil eksekusi.

Perubahan disusun dan diperiksa secara statis terhadap source, API contract, manifest, binding IDs, dan Koin. Local Android SDK/Gradle/emulator tidak tersedia pada environment ChatGPT; build, lint, unit tests, device smoke test dan Android-to-Supabase end-to-end belum dijalankan. Android CI pada commit baru menjadi technical acceptance gate. Fake transport tests memeriksa production repository contract, bukan actual Android network execution. Actual backend integration telah lulus pada baseline Phase 6A.

## Decisions / residual risk

- Satu Activity untuk konfigurasi + receipt/detail dengan state yang dibedakan, original DetailCar dan TransactionActivity dipertahankan. Layout baru mengikuti warna kuning/abu-abu/hitam dan font Montserrat; visual parity belum diuji di device.
- Manual retry dengan idempotency yang persisten, bukan automatic mutation retry. APP_DATA sudah dikecualikan dari backup; app data clear/uninstall menghapus pending fingerprint, sehingga pengguna perlu memeriksa riwayat sebelum membuat permintaan baru. Draft non-submitted dipertahankan saat ViewModel recreation berbasis configuration change, bukan process death. History menggunakan offset pagination dan batas backend 1000.
- Error mapping memakai stable SQLSTATE/envelope code, tidak menampilkan raw response. Token terikat owner untuk request; logout tidak membatalkan transaksi yang sudah commit di server.
- Phase 6C: scheduled expiry, countdown/refresh policy dan broader Android/backend lifecycle validation. Phase 7: sandbox payment dan trusted confirmation. UAT menyeluruh ditunda.

**Status: IMPLEMENTATION COMPLETE — PENDING ANDROID CI AND RUNTIME VERIFICATION.** Jangan menandai Phase 6B accepted jika build/test gagal. Tidak ada perubahan terhadap active local database, tidak ada migration baru, tidak ada payment implementation.

## Technical acceptance menuju Phase 6C

Commit `208a358`: [Android CI 49961431986](https://github.com/mayudevID/selat/actions/runs/49961431986) sukses pada Firebase legacy dan Supabase migration. Execution logs memuat assembleDebug, assembleRelease, app/core unit tests, app/core lint, dan BuildConfig checks yang berhasil. Jumlah individual tests tidak tercetak pada log. Database baseline Phase 6A `7d8dbfa` sudah lulus. Status **TECHNICALLY ACCEPTED — READY FOR PHASE 6C**; device/UAT belum dijalankan.
