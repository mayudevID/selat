# Phase 5.1 Final UAT Checklist

**Status: PENDING USER VALIDATION.** Jalankan setelah pengguna menginstal APK terbaru yang dibuat dari perubahan Phase 5.1 ini. Gunakan akun dan data Local Supabase yang aman. Jangan menghapus app data, akun, profil, avatar, atau gambar.

## Home, catalog, and navigation

- [ ] Buka Home dan bandingkan warna, banner, tipografi, spacing, carousel, dan hierarki dengan UI Selat original.
- [ ] Buka Search dari Home, cari kendaraan berdasarkan nama, lalu buka detail kendaraan.
- [ ] Dari Home, buka kategori/manufacturer lalu pilih kombinasi manufacturer dan tipe kendaraan.
- [ ] Pilih Semua manufacturer/tipe setelah membuka filter awal, rotate Activity, dan pastikan pilihan tetap Semua.
- [ ] Gulir hasil ke bawah; pastikan loading berikutnya terlihat. Jika pagination gagal, hasil dan scroll tetap terlihat dan retry berfungsi.
- [ ] Pada detail, pastikan foto primary tampil pertama; ketuk foto untuk menelusuri foto published lainnya.
- [ ] Periksa kendaraan tanpa gambar, gambar tunggal, dan URL foto yang gagal; placeholder harus tetap tampil.
- [ ] Buka Lokasi Rental dari Profile dan dari aksi peta di detail. Pastikan nama/alamat/kota/provinsi tersedia saat peta gagal, dan marker hanya memakai koordinat valid.
- [ ] Pastikan layar lokasi tidak menyiratkan unit atau ketersediaan kendaraan per lokasi.

## Profile and authentication

- [ ] Pastikan avatar privat pemilik aktif tampil di Home dan Profile.
- [ ] Ganti avatar memakai picker dan crop original; pastikan foto baru tampil setelah upload.
- [ ] Putuskan koneksi/akses avatar sementara, coba lagi dengan mengetuk avatar, lalu pastikan placeholder tampil sampai download sukses.
- [ ] Ubah nama, telepon, tempat/tanggal lahir, pekerjaan, dan alamat; pastikan nilai tersimpan setelah membuka ulang Profile.
- [ ] Minta perubahan email; konfirmasi link dari alamat lama dan alamat baru. Langkah pertama harus mempertahankan email/session lama sampai konfirmasi kedua.
- [ ] Mulai reset password melalui Profile, ikuti recovery email, lalu pastikan recovery gate meminta penyelesaian perubahan password.
- [ ] Logout lalu login kembali. Pastikan layar login tampil dan avatar akun sebelumnya tidak terlihat.
- [ ] Jika akun kedua tersedia, ganti akun dan pastikan respons avatar akun lama tidak tampil pada akun baru.
- [ ] Buka callback PKCE, informational secure-email-change, dan callback invalid; pastikan tidak ada fake session atau navigation loop.

## Security and legacy behavior

- [ ] Pastikan katalog hanya menampilkan kendaraan aktif dan foto published.
- [ ] Pastikan tidak ada informasi jumlah stok, rating, wallet, checkout, atau ketersediaan per lokasi yang dibuat-buat.
- [ ] Pastikan transaksi dan pembayaran legacy tetap tidak dapat dibuka dalam mode Supabase.
- [ ] Pastikan data Firebase legacy tetap berfungsi ketika APK Firebase mode digunakan.

Catat model perangkat, versi APK, backend mode, langkah reproduksi, dan hasil per item gagal tanpa mencatat token, key, alamat email penuh, atau data pribadi. Checklist ini adalah UAT pengguna; keberhasilan build, test otomatis, dan developer smoke test tidak menandainya selesai.
