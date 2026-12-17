package com.ppm.selat.core.domain.model

import java.time.Instant
import java.time.ZoneId
import java.util.UUID

data class BookingLocation(val id: String, val name: String, val address: String, val city: String, val timezone: String) {
    val zone: ZoneId get() = ZoneId.of(timezone)
}

data class RentalPeriod(val carId: String, val locationId: String, val pickup: Instant, val returned: Instant) {
    fun validAt(now: Instant): Boolean = isBookingUuid(carId) && isBookingUuid(locationId) &&
        pickup.isAfter(now) && returned.isAfter(pickup)
}

fun isBookingUuid(value: String): Boolean = runCatching { UUID.fromString(value).toString().equals(value, true) }.getOrDefault(false)

data class BookingAvailability(val available: Boolean, val unitCount: Long, val evaluatedAt: Instant)

data class BookingQuote(
    val period: RentalPeriod, val days: Int, val dailyRate: Long, val rentalAmount: Long,
    val additionalAmount: Long, val discountAmount: Long, val total: Long,
    val currency: String, val available: Boolean, val evaluatedAt: Instant, val timezone: String,
)

data class BookingAttempt(val period: RentalPeriod, val expectedTotal: Long, val key: String)

enum class BookingStatus(val wire: String, val label: String) {
    PENDING_PAYMENT("pending_payment", "Menunggu pembayaran"),
    CONFIRMED("confirmed", "Terkonfirmasi"),
    IN_PROGRESS("in_progress", "Sedang disewa"),
    COMPLETED("completed", "Selesai"),
    CANCELLED("cancelled", "Dibatalkan"),
    EXPIRED("expired", "Kedaluwarsa");
    val isTerminal: Boolean get() = this == COMPLETED || this == CANCELLED || this == EXPIRED
    companion object { fun parse(value: String) = entries.first { it.wire == value } }
}

data class BookingReceipt(
    val id: String, val number: String, val period: RentalPeriod, val days: Int,
    val dailyRate: Long, val total: Long, val currency: String, val status: BookingStatus,
    val expiresAt: Instant?, val createdAt: Instant, val replayed: Boolean,
)

data class BookingRecord(
    val receipt: BookingReceipt, val carName: String, val manufacturer: String,
    val locationName: String, val address: String, val city: String, val timezone: String,
    val imageReference: String?,
)

data class BookingLifecycleEntry(val id: String, val status: BookingStatus, val expiresAt: Instant?)
data class BookingLifecycleSnapshot(val evaluatedAt: Instant, val bookings: List<BookingLifecycleEntry>)

enum class BookingError(val message: String, val uncertain: Boolean = false) {
    AUTHENTICATION_REQUIRED("Sesi tidak tersedia. Silakan masuk kembali.", true),
    PROFILE_REQUIRED("Profil pengguna tidak tersedia."),
    INVALID_RENTAL_PERIOD("Periode sewa tidak valid."),
    PICKUP_IN_PAST("Waktu pengambilan harus di masa depan."),
    RENTAL_DURATION_EXCEEDED("Durasi melebihi batas penyewaan."),
    BOOKING_HORIZON_EXCEEDED("Waktu pengambilan melebihi batas pemesanan."),
    CAR_NOT_AVAILABLE("Kendaraan tidak tersedia."),
    LOCATION_NOT_AVAILABLE("Lokasi rental tidak tersedia."),
    NO_AVAILABLE_UNIT("Tidak ada unit tersedia pada periode ini."),
    AVAILABILITY_CHANGED("Ketersediaan berubah. Periksa kembali."),
    PRICE_CHANGED("Tarif berubah. Periksa dan konfirmasi harga terbaru."),
    INVALID_IDEMPOTENCY_KEY("Identitas permintaan tidak valid."),
    IDEMPOTENCY_CONFLICT("Permintaan berbeda menggunakan identitas yang sama. Periksa riwayat."),
    BOOKING_NOT_FOUND("Pemesanan tidak ditemukan."),
    INVALID_BOOKING_STATUS("Status pemesanan tidak mendukung tindakan ini."),
    BOOKING_EXPIRED("Reservasi telah kedaluwarsa."),
    BOOKING_CONTENTION("Permintaan sedang bersaing. Coba kembali dengan permintaan yang sama.", true),
    INVALID_PAGINATION("Halaman riwayat tidak valid."),
    PRICE_OVERFLOW("Harga tidak dapat dihitung."),
    INVALID_QUOTE_PRECONDITION("Ringkasan harga tidak valid."),
    INVALID_EXPIRATION_BATCH("Batch tidak valid."),
    INVALID_LIFECYCLE_REQUEST("Permintaan sinkronisasi status tidak valid."),
    NETWORK("Koneksi terganggu. Hasil permintaan belum dapat dipastikan.", true),
    TIMEOUT("Waktu permintaan habis. Coba kembali dengan permintaan yang sama.", true),
    INVALID_RESPONSE("Respons pemesanan tidak dapat dibaca.", true),
    BOOKING_INTERNAL_ERROR("Pemesanan belum dapat diproses. Coba kembali.", true);
    companion object {
        fun fromCode(code: String?): BookingError = when (code) {
            "P6A01" -> AUTHENTICATION_REQUIRED
            "P6A02" -> PROFILE_REQUIRED
            "P6A03" -> INVALID_RENTAL_PERIOD
            "P6A04" -> PICKUP_IN_PAST
            "P6A05" -> RENTAL_DURATION_EXCEEDED
            "P6A06" -> BOOKING_HORIZON_EXCEEDED
            "P6A07" -> CAR_NOT_AVAILABLE
            "P6A08" -> LOCATION_NOT_AVAILABLE
            "P6A09" -> NO_AVAILABLE_UNIT
            "P6A10" -> AVAILABILITY_CHANGED
            "P6A11" -> PRICE_CHANGED
            "P6A12" -> INVALID_IDEMPOTENCY_KEY
            "P6A13" -> IDEMPOTENCY_CONFLICT
            "P6A14" -> BOOKING_NOT_FOUND
            "P6A15" -> INVALID_BOOKING_STATUS
            "P6A16" -> BOOKING_EXPIRED
            "P6A17" -> BOOKING_CONTENTION
            "P6A18" -> INVALID_PAGINATION
            "P6A19" -> PRICE_OVERFLOW
            "P6A20" -> INVALID_QUOTE_PRECONDITION
            "P6A21" -> INVALID_EXPIRATION_BATCH
            "P6C01" -> INVALID_LIFECYCLE_REQUEST
            else -> entries.firstOrNull { it.name == code } ?: BOOKING_INTERNAL_ERROR
        }
    }
}

sealed interface BookingResult<out T> {
    data class Success<T>(val value: T) : BookingResult<T>
    data class Failure(val error: BookingError) : BookingResult<Nothing>
}
