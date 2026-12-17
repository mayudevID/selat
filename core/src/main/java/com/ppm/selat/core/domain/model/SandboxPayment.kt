package com.ppm.selat.core.domain.model

import java.time.Instant

enum class SandboxPaymentStatus(val wire: String, val label: String) {
    PENDING("pending", "Menunggu pembayaran"),
    SUCCEEDED("succeeded", "Pembayaran tercatat berhasil"),
    FAILED("failed", "Pembayaran gagal"),
    EXPIRED("expired", "Pembayaran kedaluwarsa"),
    CANCELLED("cancelled", "Pembayaran dibatalkan");

    companion object { fun parse(value: String) = entries.first { it.wire == value } }
}

enum class CheckoutState(val wire: String) {
    CREATING("creating"), READY("ready"), UNKNOWN("unknown");
    companion object { fun parse(value: String) = entries.first { it.wire == value } }
}

/** A private, short-lived capability. Never persist it, log it or accept a
 * URL from an Intent/redirect as a payment result. */
class SandboxCheckout private constructor(val url: String) {
    override fun toString() = "SandboxCheckout([redacted])"

    companion object {
        private val allowed = Regex("https://app\\.sandbox\\.midtrans\\.com/snap/v3/redirection/[A-Za-z0-9_-]{1,128}")
        fun parse(url: String): SandboxCheckout {
            require(allowed.matches(url))
            return SandboxCheckout(url)
        }
    }
}

data class SandboxPaymentAttempt(
    val id: String,
    val bookingId: String,
    val amount: Long,
    val currency: String,
    val status: SandboxPaymentStatus,
    val bookingStatus: BookingStatus,
    val checkoutState: CheckoutState,
    val expiresAt: Instant,
    val bookingExpiresAt: Instant?,
    val paidAt: Instant?,
    val verifiedAt: Instant?,
    val reviewRequired: Boolean,
    val reviewReason: String?,
)

data class PreparedSandboxPayment(val attempt: SandboxPaymentAttempt, val checkout: SandboxCheckout?)
data class VerifiedSandboxPayment(val attempt: SandboxPaymentAttempt, val providerFound: Boolean)

enum class SandboxPaymentError(val message: String) {
    AUTHENTICATION_REQUIRED("Sesi tidak tersedia. Silakan masuk kembali."),
    INVALID_REQUEST("Permintaan pembayaran tidak valid."),
    INVALID_ID("Identitas pemesanan atau pembayaran tidak valid."),
    BOOKING_NOT_FOUND("Pemesanan tidak ditemukan."),
    PAYMENT_NOT_FOUND("Pembayaran tidak ditemukan."),
    BOOKING_EXPIRED("Reservasi telah kedaluwarsa. Periksa status pembayaran sebelumnya."),
    INVALID_BOOKING_STATUS("Status reservasi tidak memungkinkan pembayaran baru."),
    INSUFFICIENT_HOLD_TIME("Sisa waktu reservasi tidak mencukupi untuk checkout baru."),
    INVALID_PAYMENT_AMOUNT("Nominal pembayaran tidak valid."),
    PAYMENT_REVIEW_REQUIRED("Pembayaran memerlukan pemeriksaan. Jangan melakukan pembayaran ulang."),
    PROVIDER_MISMATCH("Data pembayaran perlu diverifikasi. Jangan membayar ulang."),
    CHECKOUT_CONFLICT("Checkout tidak konsisten. Periksa status terlebih dahulu."),
    INVALID_CHECKOUT("Tautan checkout tidak dapat digunakan."),
    SANDBOX_NOT_CONFIGURED("Pembayaran sandbox belum dikonfigurasi pada server."),
    CHECKOUT_UNCERTAIN("Pembuatan checkout belum dapat dipastikan. Periksa status sebelum mencoba kembali."),
    UPSTREAM_UNAVAILABLE("Layanan pembayaran belum tersedia. Coba periksa status kembali."),
    DATABASE_UNAVAILABLE("Layanan pembayaran belum tersedia. Coba periksa status kembali."),
    PROVIDER_UNAVAILABLE("Midtrans belum dapat dihubungi. Periksa status kembali."),
    PROVIDER_STATUS_NOT_FOUND("Status pembayaran belum tersedia di Midtrans."),
    INVALID_PROVIDER_AMOUNT("Nominal dari penyedia tidak valid. Jangan membayar ulang."),
    PROVIDER_RESPONSE_MISMATCH("Respons penyedia tidak sesuai. Perlu pemeriksaan."),
    NETWORK("Koneksi terganggu. Periksa status pembayaran kembali."),
    TIMEOUT("Permintaan melebihi batas waktu. Periksa status kembali."),
    INVALID_RESPONSE("Respons pembayaran tidak dapat dibaca."),
    PAYMENT_INTERNAL_ERROR("Pembayaran belum dapat diproses. Periksa status kembali.");

    companion object {
        fun fromCode(code: String?): SandboxPaymentError =
            entries.firstOrNull { it.name == code } ?: PAYMENT_INTERNAL_ERROR
    }
}

sealed interface SandboxPaymentResult<out T> {
    data class Success<T>(val value: T) : SandboxPaymentResult<T>
    data class Failure(val error: SandboxPaymentError) : SandboxPaymentResult<Nothing>
}
