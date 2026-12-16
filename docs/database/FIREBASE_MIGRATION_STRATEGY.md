# Strategi Migrasi Firebase ke Supabase

## Batas bukti

Mapping di bawah berasal dari source Android pada HEAD Phase 3. Firebase Console maupun export data tidak tersedia. Tidak ada klaim tentang jumlah user, dokumen, saldo, transaksi, atau object aktual.

Nama di kolom Firestore adalah key yang dibaca mapper dari `DocumentSnapshot`. Nama properti domain Kotlin dicatat terpisah; keduanya tidak boleh dipakai saling menggantikan saat migrasi.

| Firebase collection/path | Firestore fields aktual | Properti domain Kotlin | Target PostgreSQL | Transformasi / catatan |
|---|---|---|---|
| `users/{uid}` | `name,email,photoUrl,phone,pdob,job,address` | `UserData.name,email,photoUrl,phone,placeDateOfBirth,job,address` | `profiles` | UID menjadi mapping identity; email berasal dari Auth dan tidak diduplikasi. `pdob` gabungan tempat/tanggal perlu parsing. URL foto menjadi object path setelah upload ulang. |
| `PIN/{uid}` | `PIN` | `RegisterData.PIN` / PIN repository input | Tidak dimigrasikan | Rahasia legacy; jangan copy atau dekripsi. Rancang ulang terpisah. |
| `history_login/{uid}` | key millisecond timestamp -> `[lastLogin,deviceData]` | `LoginData.lastLogin,deviceData` | Di luar foundation | Nested map dan timestamp string; jangan memaksakan jadi model final sebelum kebutuhan audit/retensi jelas. |
| `cars/{carId}` | `manufacturer,brand,type,price,spec.a/b/c,rating,year_prod,available,location,latlng,photo.primary_photo,photo.side_photo` | `Car.carManufacturer,carBrand,typeCar,price,spec,rating,yearProduction,available,location,latLng`; `CarImage.primaryPhoto,sidePhoto` | `manufacturers,cars,car_units,car_images,rental_locations` | Mapper mengambil GeoPoint dari `latlng` dan nested map `photo`. `year_prod` menjadi properti domain `yearProduction`; `latlng` menjadi `latLng`; `photo.primary_photo/side_photo` menjadi `carImage.primaryPhoto/sidePhoto`. Normalisasi manufacturer; stock counter tidak dibawa sebagai availability. URL gambar perlu lisensi dan object baru. |
| `order/{uid}` | nested order ID -> `id,carId,brand,manufacturer,dateOrder,paymentTypeName,price,rentDays,paymentNumber` | `OrderData.id,idCar,brand,manufacturer,dateOrder,paymentTypeName,price,rentDays,paymentNumber` | `bookings`, payment setelah rekonsiliasi | ID client sebagai candidate reference; string tanggal perlu format/timezone. Nama dan harga snapshot; hubungan payment tidak terbukti semantik gateway. |
| `payment_method/{uid}/PAYMENT_METHOD/{id}` | `id,number,type,value,name` | `DataTypePay.id,number,type,value,name` | Tidak dipetakan sebagai `payments` | `value` adalah simulasi saldo di source, bukan wallet/gateway. Kebijakan data sensitif perlu keputusan produk. |
| Storage `profilePicture/{uid}.png` | URL download disimpan pada Firestore `photoUrl` | `UserData.photoUrl` | Private `avatars` | Import hanya jika disetujui; path versioned dan update referensi setelah validasi. |
| URL gambar dalam `cars/{carId}` | `photo.primary_photo`, `photo.side_photo` | `CarImage.primaryPhoto`, `CarImage.sidePhoto` | Public `car-images` + `car_images` | Verifikasi pemilik/lisensi, bytes dan metadata sebelum import. |

Referensi mapping: `core/src/main/java/com/ppm/selat/core/utils/DataMapper.kt` dan `core/src/main/java/com/ppm/selat/core/domain/model/Car.kt`.

## Opsi migrasi

### Fresh start

Sesuai bila tidak ada user/transaksi/retensi yang harus dipertahankan. Auth baru, seed lokal nonproduction dan aset baru yang berlisensi. Firebase lama tidak dihapus otomatis. Ini belum menjadi keputusan final.

### Existing data

Perlu inventory dan export dengan otorisasi, definisi retensi, mapping UID Firebase ke UUID Auth Supabase, dry-run pada target nonproduction, import sesuai FK, validasi/checksum/reconciliation, cutover plan dan rollback. Jangan mengimpor/dekripsi password atau PIN AES legacy. Pertimbangkan password reset atau reactivation; jangan mengklaim mapping akun selesai hanya dari source.

Booking, saldo simulasi dan pengurangan stock lama tidak atomik. Rekonsiliasi transaksi perlu mengecek date string, duplicate/client-generated IDs, payment method dan bukti nilai aktual. Retensi, penghapusan akun dan kewajiban legal perlu keputusan sebelum PII dipindah.

## Recovery

Semua perubahan schema berikutnya adalah forward migration. Remote link/push menunggu identitas project/environment dan persetujuan. Untuk import: backup source, snapshot target, dry run, validasi, cutover bertahap yang disetujui, dan rollback ke source lama bila hasil tidak cocok. Tidak ada data Firebase yang disentuh pada Phase 3.
