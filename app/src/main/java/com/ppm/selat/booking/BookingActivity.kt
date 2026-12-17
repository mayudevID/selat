package com.ppm.selat.booking

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.ppm.selat.BuildConfig
import com.ppm.selat.SelatActivity
import com.ppm.selat.core.domain.model.BookingStatus
import com.ppm.selat.core.domain.model.isBookingUuid
import com.ppm.selat.databinding.ActivityBookingBinding
import com.ppm.selat.payment.sandbox.SandboxPaymentActivity
import com.ppm.selat.transaction.TransactionActivity
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import org.koin.androidx.viewmodel.ext.android.viewModel
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

class BookingActivity : SelatActivity() {
    private val model: BookingViewModel by viewModel()
    private lateinit var binding: ActivityBookingBinding
    private var displayedLocations: List<String> = emptyList()
    private var renderingSelection = false
    private var detailMode = false
    private var carTitle = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!BuildConfig.SUPABASE_AUTH_ENABLED) { finish(); return }
        binding = ActivityBookingBinding.inflate(layoutInflater)
        setContentView(binding.root)
        supportActionBar?.hide()
        val detailId = intent.getStringExtra(EXTRA_BOOKING_ID)
        val carId = intent.getStringExtra(EXTRA_CAR_ID)
        detailMode = detailId != null
        carTitle = intent.getStringExtra(EXTRA_CAR_NAME).orEmpty()
        val target = if (detailMode && detailId != null && isBookingUuid(detailId)) BookingScreen.Detail(detailId)
            else if (!detailMode && carId != null && isBookingUuid(carId)) BookingScreen.Configure(carId)
            else { finish(); return }
        binding.bookingTitle.text = if (detailMode) "Detail pemesanan" else "Atur penyewaan"
        binding.bookingBack.setOnClickListener { finish() }
        binding.bookingHistory.setOnClickListener {
            startActivity(Intent(this, TransactionActivity::class.java))
        }
        binding.bookingRetry.setOnClickListener { model.retryInitial() }
        binding.bookingPickup.setOnClickListener { pickDateTime(true) }
        binding.bookingReturn.setOnClickListener { pickDateTime(false) }
        binding.bookingQuote.setOnClickListener { model.checkQuote() }
        binding.bookingSubmit.setOnClickListener {
            val state = model.state.value
            if (!state.canSubmit) return@setOnClickListener
            if (state.attempt != null) {
                model.submit()
            } else {
                val quote = state.quote ?: return@setOnClickListener
                AlertDialog.Builder(this)
                    .setTitle("Konfirmasi reservasi")
                    .setMessage("Buat reservasi dengan total ${formatBookingMoney(quote.total)}? Reservasi belum dibayar.")
                    .setNegativeButton("Kembali", null)
                    .setPositiveButton("Buat reservasi") { _, _ ->
                        if (model.state.value.quote == quote && model.state.value.canSubmit) model.submit()
                    }.show()
            }
        }
        binding.bookingCancel.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Batalkan reservasi?")
                .setMessage("Unit akan dilepaskan apabila reservasi masih menunggu pembayaran. Jika sudah melakukan pembayaran, periksa status pembayaran terlebih dahulu.")
                .setNegativeButton("Kembali", null)
                .setPositiveButton("Batalkan reservasi") { _, _ -> model.cancelBooking() }
                .show()
        }
        binding.bookingRefresh.setOnClickListener { model.refreshDetail() }
        binding.bookingPayment.setOnClickListener {
            val state = model.state.value
            val receipt = state.displayedReceipt ?: return@setOnClickListener
            if (state.owner != null && !state.sessionChanged && !state.busy) {
                startActivity(Intent(this, SandboxPaymentActivity::class.java)
                    .putExtra(SandboxPaymentActivity.EXTRA_BOOKING_ID, receipt.id))
            }
        }
        binding.bookingOpenDetail.setOnClickListener {
            model.state.value.receipt?.id?.let { id ->
                startActivity(Intent(this, BookingActivity::class.java).putExtra(EXTRA_BOOKING_ID, id))
                finish()
            }
        }
        binding.bookingLocation.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (!renderingSelection) displayedLocations.getOrNull(position)?.let(model::selectLocation)
            }
        }
        model.open(target)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                model.foregroundStarted()
                try {
                    launch { model.state.collect(::render) }
                    while (isActive) {
                        model.tickLifecycle()
                        renderCountdown(model.state.value)
                        delay(1_000)
                    }
                } finally {
                    model.foregroundStopped()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // A payment may have been verified while this screen was covered.
        // Always re-read the actual owned booking on return, including receipt mode.
        if (model.state.value.owner != null && (detailMode || model.state.value.displayedReceipt != null)) model.refreshDetail()
    }

    private fun pickDateTime(pickup: Boolean) {
        val state = model.state.value
        if (!state.canEdit) return
        val zone = state.location?.zone ?: return
        val existing = if (pickup) state.pickup else state.returned
        val suggested = existing?.atZone(zone)
            ?: (if (pickup) ZonedDateTime.now(zone).plusDays(1) else
                state.pickup?.atZone(zone)?.plusDays(1) ?: ZonedDateTime.now(zone).plusDays(2))
        DatePickerDialog(this, { _, year, month, day ->
            TimePickerDialog(this, { _, hour, minute ->
                val local = LocalDateTime.of(year, month + 1, day, hour, minute)
                val offsets = zone.rules.getValidOffsets(local)
                if (offsets.isEmpty()) {
                    Toast.makeText(this, "Waktu lokal tidak valid. Pilih waktu lain.", Toast.LENGTH_SHORT).show()
                } else if (offsets.size > 1) {
                    AlertDialog.Builder(this).setTitle("Pilih offset waktu lokal")
                        .setItems(offsets.map { it.toString() }.toTypedArray()) { _, selected ->
                            applyTime(pickup, local.toInstant(offsets[selected]), zone)
                        }.show()
                } else applyTime(pickup, local.toInstant(offsets.single()), zone)
            }, suggested.hour, suggested.minute, true).show()
        }, suggested.year, suggested.monthValue - 1, suggested.dayOfMonth).show()
    }

    private fun applyTime(pickup: Boolean, value: Instant, zone: ZoneId) {
        if (model.state.value.location?.zone != zone || !model.state.value.canEdit) return
        if (pickup) model.selectPickup(value) else model.selectReturn(value)
    }

    private fun render(state: BookingUiState) = with(binding) {
        if (!bookingSessionAllowed(state)) {
            bookingContent.visibility = View.INVISIBLE
            return@with
        }
        bookingContent.visibility = View.VISIBLE
        bookingProgress.visibility = if (state.busy) View.VISIBLE else View.GONE
        bookingMessage.text = state.message.orEmpty()
        bookingMessage.visibility = if (state.message == null) View.GONE else View.VISIBLE
        bookingHistory.isEnabled = !state.busy
        bookingRetry.visibility = if (!state.busy && !detailMode && !state.locationsLoaded && state.attempt == null) View.VISIBLE else View.GONE
        bookingConfig.visibility = if (!detailMode && state.receipt == null) View.VISIBLE else View.GONE
        bookingDetail.visibility = if (detailMode || state.receipt != null) View.VISIBLE else View.GONE

        if (!detailMode) {
            bookingCarName.text = carTitle.ifBlank { "Kendaraan pilihan" }
            val ids = state.locations.map { it.id }
            val selected = state.locationId?.let(ids::indexOf) ?: -1
            renderingSelection = true
            if (displayedLocations != ids) {
                displayedLocations = ids
                bookingLocation.adapter = ArrayAdapter(this@BookingActivity,
                    android.R.layout.simple_spinner_dropdown_item,
                    state.locations.map { "${it.name} · ${it.city}" })
            }
            if (selected >= 0 && bookingLocation.selectedItemPosition != selected) bookingLocation.setSelection(selected, false)
            renderingSelection = false
            bookingLocation.isEnabled = state.canEdit
            bookingPickup.isEnabled = state.canEdit && state.location != null
            bookingReturn.isEnabled = state.canEdit && state.location != null
            val timezone = state.location?.timezone ?: state.quote?.timezone ?: "UTC"
            bookingLocationAddress.text = state.location?.address
                ?: if (state.attempt != null) "Lokasi sesuai permintaan tersimpan" else "Pilih lokasi rental"
            bookingPickup.text = "Pengambilan: ${formatBookingTime(state.pickup, timezone)}"
            bookingReturn.text = "Pengembalian: ${formatBookingTime(state.returned, timezone)}"
            bookingQuote.isEnabled = state.canQuote
            bookingSubmit.isEnabled = state.canSubmit
            bookingSubmit.text = if (state.attempt != null) "Coba kembali permintaan tersimpan" else "Buat reservasi"
            val quote = state.quote
            val total = quote?.total ?: state.attempt?.expectedTotal
            bookingQuoteTotal.text = total?.let(::formatBookingMoney).orEmpty()
            bookingQuoteTotal.visibility = if (total == null) View.GONE else View.VISIBLE
            bookingSummary.text = when {
                quote != null -> buildString {
                    append(if (quote.available) "Unit tersedia saat diperiksa" else "Unit tidak tersedia")
                    append("\n${quote.days} hari × ${formatBookingMoney(quote.dailyRate)}")
                    append("\nBiaya sewa: ${formatBookingMoney(quote.rentalAmount)}")
                    append("\nBiaya tambahan: ${formatBookingMoney(quote.additionalAmount)}")
                    append("\nDiskon: ${formatBookingMoney(quote.discountAmount)}")
                    append("\nHarga dan ketersediaan divalidasi kembali saat reservasi.")
                }
                state.attempt != null -> "Permintaan tersimpan. Percobaan ulang memakai periode, harga, dan identitas yang sama."
                state.availability != null -> if (state.availability.available) "Unit tersedia saat diperiksa." else "Tidak ada unit tersedia."
                else -> "Pilih periode, lalu periksa ketersediaan dan harga."
            }
        }
        val record = state.detail
        val receipt = record?.receipt ?: state.receipt
        bookingStatus.visibility = if (receipt == null) View.GONE else View.VISIBLE
        receipt?.let { bookingStatus.renderBookingStatus(it.status) }
        bookingReceiptTotal.text = receipt?.let { formatBookingMoney(it.total) } ?: "—"
        bookingReceipt.text = if (receipt == null) "Detail belum tersedia." else buildString {
            val zone = record?.timezone ?: state.quote?.timezone ?: state.location?.timezone ?: "UTC"
            append(record?.let { "${it.manufacturer} ${it.carName}" } ?: carTitle)
            append("\n${receipt.number}")
            record?.let { append("\n\n${it.locationName}\n${it.address}, ${it.city}") }
            append("\n\nPengambilan: ${formatBookingTime(receipt.period.pickup, zone)}")
            append("\nPengembalian: ${formatBookingTime(receipt.period.returned, zone)}")
            append("\n${receipt.days} hari × ${formatBookingMoney(receipt.dailyRate)}")
            receipt.expiresAt?.let { append("\nBatas reservasi: ${formatBookingTime(it, zone)}") }
            if (receipt.status == BookingStatus.PENDING_PAYMENT) append("\n\nPembayaran menggunakan Midtrans Sandbox, tanpa uang sungguhan.")
        }
        bookingPayment.visibility = if (receipt != null) View.VISIBLE else View.GONE
        bookingPayment.isEnabled = !state.busy
        bookingPayment.text = if (receipt?.status == BookingStatus.PENDING_PAYMENT) "Bayar sekarang (sandbox)" else "Lihat pembayaran"
        bookingRefresh.visibility = if (detailMode || receipt != null) View.VISIBLE else View.GONE
        bookingRefresh.isEnabled = !state.busy
        bookingCancel.visibility = if (detailMode && receipt?.status == BookingStatus.PENDING_PAYMENT) View.VISIBLE else View.GONE
        bookingOpenDetail.visibility = if (!detailMode && receipt != null) View.VISIBLE else View.GONE
        bookingOpenDetail.isEnabled = !state.busy
        renderCountdown(state)
    }

    private fun renderCountdown(state: BookingUiState) = with(binding) {
        if (state.owner == null || state.sessionChanged) {
            bookingCountdown.visibility = View.GONE
            bookingLifecycleMessage.visibility = View.GONE
            return@with
        }
        val receipt = state.displayedReceipt
        val remaining = model.remainingHoldSeconds()
        val label = bookingCountdownLabel(receipt, remaining)
        bookingCountdown.text = label.orEmpty()
        bookingCountdown.visibility = if (label == null) View.GONE else View.VISIBLE
        bookingLifecycleMessage.text = state.lifecycleError?.let { "Sinkronisasi status: $it" }.orEmpty()
        bookingLifecycleMessage.visibility = if (state.lifecycleError != null) View.VISIBLE else View.GONE
        bookingCancel.isEnabled = !state.busy && receipt?.status == BookingStatus.PENDING_PAYMENT && remaining != 0L
    }

    companion object {
        const val EXTRA_CAR_ID = "booking_car_id"
        const val EXTRA_CAR_NAME = "booking_car_name"
        const val EXTRA_BOOKING_ID = "booking_id"
    }
}
