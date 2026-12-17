package com.ppm.selat.payment.sandbox

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.ppm.selat.BuildConfig
import com.ppm.selat.SelatActivity
import com.ppm.selat.booking.formatBookingMoney
import com.ppm.selat.booking.formatBookingTime
import com.ppm.selat.booking.ownedSessionAllowed
import com.ppm.selat.core.domain.model.BookingStatus
import com.ppm.selat.core.domain.model.CheckoutState
import com.ppm.selat.core.domain.model.SandboxPaymentStatus
import com.ppm.selat.core.domain.model.isBookingUuid
import com.ppm.selat.databinding.ActivitySandboxPaymentBinding
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.koin.androidx.viewmodel.ext.android.viewModel

class SandboxPaymentActivity : SelatActivity() {
    private val model: SandboxPaymentViewModel by viewModel()
    private lateinit var binding: ActivitySandboxPaymentBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!BuildConfig.SUPABASE_AUTH_ENABLED) { finish(); return }
        val bookingId = intent.getStringExtra(EXTRA_BOOKING_ID)
        if (bookingId == null || !isBookingUuid(bookingId)) { finish(); return }
        binding = ActivitySandboxPaymentBinding.inflate(layoutInflater)
        setContentView(binding.root)
        supportActionBar?.hide()
        binding.paymentBack.setOnClickListener { finish() }
        binding.paymentPrepare.setOnClickListener {
            val current = model.state.value
            val total = current.record?.receipt?.total ?: return@setOnClickListener
            if (!current.canPrepare) return@setOnClickListener
            AlertDialog.Builder(this)
                .setTitle("Siapkan checkout sandbox")
                .setMessage("Total ${formatBookingMoney(total)}. Gunakan simulator Midtrans, bukan uang sungguhan.")
                .setNegativeButton("Kembali", null)
                .setPositiveButton("Lanjutkan") { _, _ -> model.prepare() }
                .show()
        }
        binding.paymentOpenCheckout.setOnClickListener {
            val checkout = model.takeCheckout() ?: return@setOnClickListener
            try {
                // No auth token, callback result, WebView JavaScript bridge,
                // custom headers or app-provided payment credentials.
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(checkout.url))
                    .addCategory(Intent.CATEGORY_BROWSABLE))
            } catch (_: ActivityNotFoundException) {
                model.checkoutLaunchFailed()
            } catch (_: SecurityException) {
                model.checkoutLaunchFailed()
            }
        }
        binding.paymentRefresh.setOnClickListener { model.refresh() }
        binding.paymentVerifyAttempt.setOnClickListener {
            val current = model.state.value
            if (current.owner == null || current.sessionChanged || current.busy) return@setOnClickListener
            val rows = current.attempts
            if (rows.isEmpty()) return@setOnClickListener
            AlertDialog.Builder(this).setTitle("Periksa transaksi")
                .setItems(rows.map { "${it.id.takeLast(8)} · ${it.status.label}" }.toTypedArray()) { _, index ->
                    rows.getOrNull(index)?.let { model.refresh(it.id) }
                }.show()
        }
        model.open(bookingId)
        lifecycleScope.launch {
            // RESUMED rather than STARTED: never poll a covered/background
            // checkout screen, or automatically launch a browser on resume.
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                model.foregroundStarted()
                try {
                    launch { model.state.collect(::render) }
                    while (isActive) {
                        model.tick()
                        delay(1_000L)
                    }
                } finally {
                    model.foregroundStopped()
                }
            }
        }
    }

    private fun render(state: SandboxPaymentUiState) = with(binding) {
        if (!ownedSessionAllowed(state.authentication, state.owner, state.sessionChanged)) {
            paymentContent.visibility = View.INVISIBLE
            paymentBooking.text = ""
            paymentAttempts.text = ""
            return@with
        }
        paymentContent.visibility = View.VISIBLE
        paymentProgress.visibility = if (state.busy) View.VISIBLE else View.GONE
        paymentMessage.text = state.message.orEmpty()
        paymentMessage.visibility = if (state.message == null) View.GONE else View.VISIBLE
        paymentError.text = state.refreshError.orEmpty()
        paymentError.visibility = if (state.refreshError == null) View.GONE else View.VISIBLE
        val record = state.record
        val receipt = record?.receipt
        paymentBooking.text = if (receipt == null || record == null) "Informasi pemesanan belum tersedia." else buildString {
            append("${record.manufacturer} ${record.carName}\n${receipt.number}")
            append("\nStatus reservasi: ${receipt.status.label}")
            append("\nTotal: ${formatBookingMoney(receipt.total)}")
            receipt.expiresAt?.let { append("\nBatas reservasi: ${formatBookingTime(it, record.timezone)}") }
            if (receipt.status == BookingStatus.CONFIRMED) append("\nReservasi telah dikonfirmasi oleh server.")
        }
        paymentAttempts.text = when {
            state.attempts.isEmpty() && !state.loaded -> "Riwayat pembayaran belum tersedia."
            state.attempts.isEmpty() -> "Belum ada transaksi pembayaran."
            else -> state.attempts.joinToString("\n\n") { attempt ->
                buildString {
                    val zone = record?.timezone ?: "Asia/Jakarta"
                    append("Referensi: ${attempt.id.takeLast(8)}")
                    append("\n${attempt.status.label} · ${formatBookingMoney(attempt.amount)}")
                    append("\nBatas checkout: ${formatBookingTime(attempt.expiresAt, zone)}")
                    attempt.paidAt?.let { append("\nTercatat: ${formatBookingTime(it, zone)}") }
                    attempt.verifiedAt?.let { append("\nDiverifikasi: ${formatBookingTime(it, zone)}") }
                    if (attempt.status == SandboxPaymentStatus.PENDING && attempt.checkoutState != CheckoutState.READY)
                        append("\nCheckout belum dapat dipastikan. Periksa status, jangan membuat transaksi baru.")
                    if (attempt.reviewRequired || (attempt.status == SandboxPaymentStatus.SUCCEEDED &&
                        receipt?.status in listOf(BookingStatus.PENDING_PAYMENT, BookingStatus.EXPIRED, BookingStatus.CANCELLED))) {
                        append("\nMemerlukan rekonsiliasi. Jangan membayar ulang.")
                    }
                }
            }
        }
        paymentPrepare.visibility = if (receipt?.status == BookingStatus.PENDING_PAYMENT) View.VISIBLE else View.GONE
        paymentPrepare.isEnabled = state.canPrepare && !state.checkoutAvailable
        paymentPrepare.text = if (state.pending?.checkoutState == CheckoutState.READY)
            "Siapkan kembali checkout" else "Siapkan pembayaran"
        paymentOpenCheckout.visibility = if (state.checkoutAvailable) View.VISIBLE else View.GONE
        paymentOpenCheckout.isEnabled = state.checkoutAvailable && !state.busy
        paymentRefresh.isEnabled = !state.busy
        paymentVerifyAttempt.visibility = if (state.attempts.isNotEmpty()) View.VISIBLE else View.GONE
        paymentVerifyAttempt.isEnabled = !state.busy
        paymentReview.visibility = if (state.needsReview) View.VISIBLE else View.GONE
    }

    companion object { const val EXTRA_BOOKING_ID = "sandbox_payment_booking_id" }
}
