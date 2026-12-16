# Phase 5.1 Final UAT Checklist

**Status: PENDING USER VALIDATION.** Jalankan setelah pengguna menginstal APK terbaru yang dibuat dari perubahan Phase 5.1 ini. Gunakan akun dan data Local Supabase yang aman. Jangan menghapus app data, akun, profil, avatar, atau gambar.

## Home, catalog, and navigation

- [ ] Buka Home dan bandingkan warna, banner, tipografi, spacing, carousel, dan hierarki dengan UI Selat original.
- [ ] Buka Search dari Home, cari kendaraan berdasarkan nama, lalu buka detail kendaraan.
- [ ] Dari Home, buka kategori/manufacturer lalu pilih kombinasi manufacturer dan tipe kendaraan.
- [ ] Pilih Semua manufacturer/tipe setelah membuka filter awal, rotate Activity, dan pastikan pilihan tetap Semua.
- [ ] Gulir hasil ke bawah; pastikan loading berikutnya terlihat. Jika pagination gagal, hasil dan scroll tetap terlihat dan retry berfungsi.
- [ ] Pada detail, pastikan foto primary tampil pertama; ketuk foto untuk menelusuri foto published lainnya.
- [ ] Gunakan kendaraan dengan beberapa foto published; pastikan urutan gallery stabil dan semua foto dapat ditelusuri.
- [ ] Periksa kendaraan tanpa gambar, gambar tunggal, dan URL foto yang gagal; placeholder harus tetap tampil.
- [ ] Uji pagination dengan dataset yang melebihi satu page; pastikan halaman kedua ditambahkan tanpa menggandakan kendaraan.
- [ ] Buka Lokasi Rental dari Profile dan dari aksi peta di detail. Pastikan nama/alamat/kota/provinsi tersedia saat peta gagal, dan marker hanya memakai koordinat valid.
- [ ] Pastikan layar lokasi tidak menyiratkan unit atau ketersediaan kendaraan per lokasi.

## Profile and authentication

- [ ] Pastikan avatar privat pemilik aktif tampil di Home dan Profile.
- [ ] Ganti avatar memakai picker dan crop original; pastikan foto baru tampil setelah upload.
- [ ] Putuskan koneksi/akses avatar sementara, coba lagi dengan mengetuk avatar, lalu pastikan placeholder tampil sampai download sukses.
- [ ] Ubah nama, telepon, tempat/tanggal lahir, pekerjaan, dan alamat; pastikan nilai tersimpan setelah membuka ulang Profile.
- [ ] Tampilkan birth date dengan locale Indonesia dan Inggris; database tetap menyimpan tanggal ISO dan UI menampilkan nama bulan sesuai locale.
- [ ] Simpan birth place yang mengandung koma; pastikan tempat dan tanggal tetap terpisah setelah profil dibuka ulang.
- [ ] Minta perubahan email; konfirmasi link dari alamat lama dan alamat baru. Langkah pertama harus mempertahankan email/session lama sampai konfirmasi kedua.
- [ ] Pastikan feedback Secure Email Change menyebut permintaan menunggu konfirmasi pada kedua alamat; email baru belum tampil sebagai identity terverifikasi.
- [ ] Mulai reset password melalui Profile, ikuti recovery email, lalu pastikan recovery gate meminta penyelesaian perubahan password.
- [ ] Buka Password Recovery sebelum user identity selesai dimuat; tombol kirim harus disabled dan tidak mengirim alamat kosong.
- [ ] Simulasikan kegagalan jaringan saat meminta recovery email; tombol kembali tersedia dan retry memakai akun aktif yang sama.
- [ ] Logout lalu login kembali. Pastikan layar login tampil dan avatar akun sebelumnya tidak terlihat.
- [ ] Jika akun kedua tersedia, ganti akun dan pastikan respons avatar akun lama tidak tampil pada akun baru.
- [ ] Saat account switching, biarkan download avatar akun lama selesai terlambat; avatar lama tidak boleh dipublikasikan pada Home atau Profile akun baru.
- [ ] Buka callback PKCE, informational secure-email-change, dan callback invalid; pastikan tidak ada fake session atau navigation loop.

## Security and legacy behavior

- [ ] Pastikan katalog hanya menampilkan kendaraan aktif dan foto published.
- [ ] Pastikan tidak ada informasi jumlah stok, rating, wallet, checkout, atau ketersediaan per lokasi yang dibuat-buat.
- [ ] Pastikan transaksi dan pembayaran legacy tetap tidak dapat dibuka dalam mode Supabase.
- [ ] Pastikan data Firebase legacy tetap berfungsi ketika APK Firebase mode digunakan.

Catat model perangkat, versi APK, backend mode, langkah reproduksi, dan hasil per item gagal tanpa mencatat token, key, alamat email penuh, atau data pribadi. Checklist ini adalah UAT pengguna; keberhasilan build, test otomatis, dan developer smoke test tidak menandainya selesai.
