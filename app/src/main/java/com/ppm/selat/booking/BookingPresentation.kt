package com.ppm.selat.booking

import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.ppm.selat.R
import com.ppm.selat.SelatActivity
import com.ppm.selat.auth.login.LoginActivity
import com.ppm.selat.home.HomeActivity
import com.ppm.selat.migration.SupabaseAccountActivity
import com.ppm.selat.core.domain.model.AuthenticationState
import com.ppm.selat.core.domain.model.BookingStatus
import com.ppm.selat.core.domain.model.BookingReceipt
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.text.NumberFormat
import java.util.Locale

internal fun formatBookingMoney(amount: Long): String =
    "Rp" + NumberFormat.getIntegerInstance(Locale("id", "ID")).format(amount)

internal fun formatBookingTime(value: Instant?, timezone: String): String =
    value?.let { DateTimeFormatter.ofPattern("dd MMM yyyy, HH:mm XXX", Locale("id", "ID"))
        .withZone(ZoneId.of(timezone)).format(it) + " ($timezone)" } ?: "Belum dipilih"

internal fun bookingStatusLabel(receipt: BookingReceipt): String = receipt.status.label

/** Presentation only: always color the persisted status, never infer it from the clock. */
internal fun TextView.renderBookingStatus(status: BookingStatus) {
    val (backgroundColor, foregroundColor) = when (status) {
        BookingStatus.PENDING_PAYMENT -> R.color.selat_brand_soft to R.color.selat_brand_ink
        BookingStatus.CONFIRMED, BookingStatus.IN_PROGRESS, BookingStatus.COMPLETED ->
            R.color.selat_success_bg to R.color.selat_success_ink
        BookingStatus.CANCELLED, BookingStatus.EXPIRED ->
            R.color.selat_danger_bg to R.color.selat_danger_ink
    }
    renderStatusBadge(status.label, backgroundColor, foregroundColor)
}

internal fun TextView.renderStatusBadge(label: String, backgroundColor: Int, foregroundColor: Int) {
    text = label
    setTextColor(ContextCompat.getColor(context, foregroundColor))
    background = GradientDrawable().apply {
        cornerRadius = 12 * resources.displayMetrics.density
        setColor(ContextCompat.getColor(context, backgroundColor))
    }
}

internal fun bookingCountdownLabel(receipt: BookingReceipt?, remaining: Long?): String? {
    if (receipt == null || receipt.status != BookingStatus.PENDING_PAYMENT) return null
    if (receipt.expiresAt == null) return "Batas reservasi tidak tersedia."
    if (remaining == null) return "Menunggu sinkronisasi waktu server."
    if (remaining == 0L) return "Batas reservasi terlewati. Menunggu konfirmasi server."
    return String.format(Locale("id", "ID"), "Sisa reservasi (perkiraan): %02d:%02d",
        remaining / 60, remaining % 60)
}

/** Returns false when rendering private data is not allowed. */
internal fun SelatActivity.bookingSessionAllowed(state: BookingUiState): Boolean =
    ownedSessionAllowed(state.authentication, state.owner, state.sessionChanged)

internal fun SelatActivity.ownedSessionAllowed(authentication: AuthenticationState, owner: String?,
                                               sessionChanged: Boolean): Boolean {
    if (authentication == AuthenticationState.Initializing && !sessionChanged) return false
    if (owner != null && !sessionChanged) return true
    val target = when (authentication) {
        AuthenticationState.PasswordRecovery -> SupabaseAccountActivity::class.java
        is AuthenticationState.Authenticated -> HomeActivity::class.java
        else -> LoginActivity::class.java
    }
    startActivity(Intent(this, target).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
    finish()
    return false
}
