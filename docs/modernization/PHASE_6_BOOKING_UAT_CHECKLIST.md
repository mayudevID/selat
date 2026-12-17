# Booking — deferred final UAT checklist

UAT dilakukan setelah seluruh fase selesai. Developer smoke tests/automated CI tetap menjadi technical gate.

- [ ] Supabase: original DetailCar menampilkan CTA Atur penyewaan; tidak menampilkan stok palsu.
- [ ] Pilih kendaraan dengan lokasi eligible dan tanpa lokasi eligible; cek lokasi inactive/maintenance.
- [ ] Pilih lokasi rental, jam/tanggal pickup dan return; pastikan timezone lokasi, interval invalid, pergantian lokasi, dan periode past ditangani.
- [ ] Cek availability serta harga server untuk 24 jam dan 25 jam; ubah input dan pastikan quote lama tidak dapat disubmit.
- [ ] Dua pelanggan bersaing memesan satu unit; tidak ada double booking; tampilkan typed error.
- [ ] Ubah tarif setelah quote; harga baru harus diminta dan dikonfirmasi lagi.
- [ ] Tekan submit berulang; simulasi network failure/timeout/response hilang dan reopen aplikasi; retry exact payload tidak membuat booking kedua.
- [ ] Pastikan receipt pending_payment, nomor booking, total, expiry; tidak ada pembayaran berhasil palsu.
- [ ] Riwayat dari Profile dan receipt, empty/loading/error/retry, >20 booking, page failure mempertahankan rows.
- [ ] Detail memakai snapshot kendaraan/lokasi/harga; cancel pending dan refresh history; confirmed/expired tidak bisa diubah secara tidak sah.
- [ ] Logout/account switch/recovery ketika request berjalan; data akun lama tidak muncul pada akun baru.
- [ ] Lokasi rental umum tetap dapat diakses dari Profile.
- [ ] Firebase mode: original DetailCar, PaymentActivity, Profile, dan TransactionActivity tetap bekerja sesuai legacy scope; Supabase mode tidak membuka fake payment, PIN, atau wallet.
- [ ] Phase 6C: scheduled expiry melepaskan unit; expiry/cancellation race; refresh status.
- [ ] Phase 7: lakukan sandbox payment E2E, webhook/late payment behavior setelah tersedia.

Catat device/version, backend mode, reproduksi dan hasil tanpa token, key, atau data pribadi. Tidak perlu reset active development database.
