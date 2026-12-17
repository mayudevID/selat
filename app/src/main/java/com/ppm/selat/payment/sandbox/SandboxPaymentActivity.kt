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
import com.ppm.selat.R
import com.ppm.selat.SelatActivity
import com.ppm.selat.booking.formatBookingMoney
import com.ppm.selat.booking.formatBookingTime
import com.ppm.selat.booking.ownedSessionAllowed
import com.ppm.selat.booking.renderBookingStatus
import com.ppm.selat.booking.renderStatusBadge
import com.ppm.selat.core.domain.model.BookingStatus
import com.ppm.selat.core.domain.model.CheckoutState
import com.ppm.selat.core.domain.model.SandboxPaymentStatus
import com.ppm.selat.core.domain.model.SandboxPaymentAttempt
import com.ppm.selat.core.domain.model.isBookingUuid
import com.ppm.selat.databinding.ActivitySandboxPaymentBinding
import com.ppm.selat.databinding.ItemSandboxPaymentAttemptBinding
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.koin.androidx.viewmodel.ext.android.viewModel

class SandboxPaymentActivity : SelatActivity() {
    private val model: SandboxPaymentViewModel by viewModel()
    private lateinit var binding: ActivitySandboxPaymentBinding
    private var renderedAttempts: List<SandboxPaymentAttempt> = emptyList()
    private var renderedZone: String? = null
    private var renderedBookingStatus: BookingStatus? = null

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
            paymentTotal.text = "—"
            paymentStatus.text = ""
            paymentAttempts.text = ""
            paymentAttemptList.removeAllViews()
            renderedAttempts = emptyList()
            renderedZone = null
            renderedBookingStatus = null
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
        paymentTotal.text = receipt?.let { formatBookingMoney(it.total) } ?: "—"
        paymentStatus.visibility = if (receipt == null) View.GONE else View.VISIBLE
        receipt?.let { paymentStatus.renderBookingStatus(it.status) }
        paymentBooking.text = if (receipt == null || record == null) "Informasi pemesanan belum tersedia." else buildString {
            append("${record.manufacturer} ${record.carName}\n${receipt.number}")
            receipt.expiresAt?.let { append("\nBatas reservasi: ${formatBookingTime(it, record.timezone)}") }
            if (receipt.status == BookingStatus.CONFIRMED) append("\nReservasi telah dikonfirmasi oleh server.")
        }
        paymentAttempts.visibility = if (state.attempts.isEmpty()) View.VISIBLE else View.GONE
        paymentAttempts.text = if (state.loaded) "Belum ada transaksi pembayaran." else "Riwayat pembayaran belum tersedia."
        renderAttempts(state.attempts, record?.timezone ?: "Asia/Jakarta", receipt?.status)
        paymentPrepare.visibility = if (receipt?.status == BookingStatus.PENDING_PAYMENT && !state.checkoutAvailable) View.VISIBLE else View.GONE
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

    private fun renderAttempts(attempts: List<SandboxPaymentAttempt>, zone: String, bookingStatus: BookingStatus?) {
        if (renderedAttempts == attempts && renderedZone == zone && renderedBookingStatus == bookingStatus) return
        renderedAttempts = attempts
        renderedZone = zone
        renderedBookingStatus = bookingStatus
        binding.paymentAttemptList.removeAllViews()
        attempts.forEach { attempt ->
            val row = ItemSandboxPaymentAttemptBinding.inflate(layoutInflater, binding.paymentAttemptList, false)
            row.attemptReference.text = "Referensi: ${attempt.id.takeLast(8)}"
            val (background, foreground) = when (attempt.status) {
                SandboxPaymentStatus.PENDING -> R.color.selat_brand_soft to R.color.selat_brand_ink
                SandboxPaymentStatus.SUCCEEDED -> R.color.selat_success_bg to R.color.selat_success_ink
                SandboxPaymentStatus.FAILED, SandboxPaymentStatus.EXPIRED, SandboxPaymentStatus.CANCELLED ->
                    R.color.selat_danger_bg to R.color.selat_danger_ink
            }
            row.attemptStatus.renderStatusBadge(attempt.status.label, background, foreground)
            row.attemptAmount.text = formatBookingMoney(attempt.amount)
            row.attemptDetails.text = buildString {
                append("Batas checkout: ${formatBookingTime(attempt.expiresAt, zone)}")
                attempt.paidAt?.let { append("\nTercatat: ${formatBookingTime(it, zone)}") }
                attempt.verifiedAt?.let { append("\nDiverifikasi: ${formatBookingTime(it, zone)}") }
            }
            val reviewMessage = when {
                attempt.reviewRequired || (attempt.status == SandboxPaymentStatus.SUCCEEDED &&
                    bookingStatus in listOf(BookingStatus.PENDING_PAYMENT, BookingStatus.EXPIRED, BookingStatus.CANCELLED)) ->
                    "Memerlukan rekonsiliasi. Jangan membayar ulang."
                attempt.status == SandboxPaymentStatus.PENDING && attempt.checkoutState != CheckoutState.READY ->
                    "Checkout belum dapat dipastikan. Periksa status; jangan membuat transaksi baru."
                else -> null
            }
            row.attemptReview.text = reviewMessage.orEmpty()
            row.attemptReview.visibility = if (reviewMessage == null) View.GONE else View.VISIBLE
            binding.paymentAttemptList.addView(row.root)
        }
    }

    companion object { const val EXTRA_BOOKING_ID = "sandbox_payment_booking_id" }
}
