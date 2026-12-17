package com.ppm.selat.payment.sandbox

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ppm.selat.core.domain.model.*
import com.ppm.selat.core.domain.usecase.AuthUseCase
import com.ppm.selat.core.domain.usecase.BookingUseCase
import com.ppm.selat.core.domain.usecase.SandboxPaymentUseCase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

data class SandboxPaymentUiState(
    val authentication: AuthenticationState = AuthenticationState.Initializing,
    val owner: String? = null,
    val sessionChanged: Boolean = false,
    val record: BookingRecord? = null,
    val attempts: List<SandboxPaymentAttempt> = emptyList(),
    val loaded: Boolean = false,
    val busy: Boolean = false,
    val checkoutAvailable: Boolean = false,
    val message: String? = null,
    val refreshError: String? = null,
) {
    val pending get() = attempts.firstOrNull { it.status == SandboxPaymentStatus.PENDING }
    val needsReview get() = attempts.any { it.reviewRequired ||
        (it.status == SandboxPaymentStatus.SUCCEEDED &&
            it.bookingStatus in setOf(BookingStatus.PENDING_PAYMENT, BookingStatus.EXPIRED, BookingStatus.CANCELLED)) }
    val canPrepare get() = owner != null && !sessionChanged && loaded && !busy &&
        record?.receipt?.status == BookingStatus.PENDING_PAYMENT &&
        !needsReview && attempts.none { it.status == SandboxPaymentStatus.SUCCEEDED } &&
        (pending == null || (pending?.checkoutState == CheckoutState.READY &&
            pending?.bookingStatus == BookingStatus.PENDING_PAYMENT))
}

/** Checkout is a transient capability, not saved UI state. Only an explicit
 * user action may consume it. The provider/browser cannot confirm a booking. */
class SandboxPaymentViewModel(
    private val payments: SandboxPaymentUseCase,
    private val bookings: BookingUseCase,
    auth: AuthUseCase,
    private val elapsedMillis: () -> Long = { android.os.SystemClock.elapsedRealtime() },
) : ViewModel() {
    private val mutable = MutableStateFlow(SandboxPaymentUiState())
    val state = mutable.asStateFlow()
    private var bookingId: String? = null
    private var firstOwner: String? = null
    private var foreground = false
    private var foregroundEpoch = 0L
    private var generation = 0L
    private var operation: Job? = null
    private var preparing = false
    private var nextRefresh = 0L
    private var retryInterval = BASE_INTERVAL
    private data class Lease(val owner: String, val bookingId: String, val paymentId: String,
                             val checkout: SandboxCheckout, val receivedAt: Long)
    private var lease: Lease? = null

    init {
        viewModelScope.launch {
            auth.observeAuthenticationState().collect { authentication ->
                val owner = (authentication as? AuthenticationState.Authenticated)?.userId
                if (mutable.value.sessionChanged) return@collect
                if (owner == null || (firstOwner != null && firstOwner != owner)) {
                    generation++
                    operation?.cancel()
                    operation = null
                    preparing = false
                    lease = null
                    mutable.value = SandboxPaymentUiState(authentication = authentication,
                        sessionChanged = firstOwner != null)
                    return@collect
                }
                if (firstOwner == null) firstOwner = owner
                if (mutable.value.owner == owner) {
                    update { copy(authentication = authentication) }
                } else {
                    mutable.value = SandboxPaymentUiState(authentication = authentication, owner = owner)
                    if (foreground) refresh()
                }
            }
        }
    }

    fun open(id: String) {
        if (bookingId != null) return
        if (!isBookingUuid(id)) return
        bookingId = id
        if (foreground) refresh()
    }

    fun foregroundStarted() {
        foreground = true
        foregroundEpoch++
        nextRefresh = 0L
        retryInterval = BASE_INTERVAL
        clearLease()
        refresh()
    }

    fun foregroundStopped() {
        foreground = false
        foregroundEpoch++
        clearLease()
        if (!preparing) {
            generation++
            operation?.cancel()
            operation = null
            update { copy(busy = false) }
        }
    }

    fun tick() {
        if (!foreground) return
        if (lease != null && !leaseValid()) clearLease()
        val current = mutable.value
        val shouldPoll = !current.loaded || (current.pending != null && current.pending?.reviewRequired == false) ||
            (current.record?.receipt?.status == BookingStatus.PENDING_PAYMENT && !current.needsReview)
        if (shouldPoll && !current.busy && lease == null && elapsedMillis() >= nextRefresh) refresh()
    }

    private fun owns(owner: String, id: String, version: Long) =
        generation == version && mutable.value.owner == owner && !mutable.value.sessionChanged && bookingId == id

    private inline fun update(transform: SandboxPaymentUiState.() -> SandboxPaymentUiState) {
        mutable.value = mutable.value.transform()
    }

    private fun clearLease() {
        lease = null
        if (mutable.value.checkoutAvailable) update { copy(checkoutAvailable = false) }
    }

    private fun leaseValid(): Boolean {
        val current = mutable.value
        val value = lease ?: return false
        val age = elapsedMillis() - value.receivedAt
        return foreground && age in 0L..LEASE_MILLIS && !current.busy &&
            current.owner == value.owner && bookingId == value.bookingId &&
            current.canPrepare && current.pending?.id == value.paymentId
    }

    fun takeCheckout(): SandboxCheckout? {
        val value = lease?.checkout?.takeIf { leaseValid() }
        clearLease()
        if (value != null) {
            update { copy(message = "Selesaikan pembayaran di browser, lalu kembali untuk memeriksa status. Redirect bukan bukti pembayaran.") }
        }
        return value
    }

    fun checkoutLaunchFailed() {
        update { copy(message = "Browser tidak dapat dibuka. Siapkan kembali checkout yang sama.") }
    }

    private fun runOperation(isPrepare: Boolean, block: suspend (String, String, Long) -> Boolean) {
        val current = mutable.value
        val owner = current.owner ?: return
        val id = bookingId ?: return
        if (!foreground || current.busy || current.sessionChanged) return
        clearLease()
        val version = ++generation
        preparing = isPrepare
        update { copy(busy = true, refreshError = null) }
        operation = viewModelScope.launch {
            var ok = false
            try {
                ok = block(owner, id, version)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (owns(owner, id, version)) update {
                    copy(loaded = false, refreshError = "Pembayaran belum dapat disinkronkan.")
                }
            } finally {
                if (owns(owner, id, version)) {
                    preparing = false
                    update { copy(busy = false) }
                    if (lease != null) {
                        if (leaseValid()) update { copy(checkoutAvailable = true) } else clearLease()
                    }
                    retryInterval = if (ok) BASE_INTERVAL else (retryInterval * 2).coerceAtMost(MAX_INTERVAL)
                    nextRefresh = if (!foreground) 0L else elapsedMillis() + retryInterval
                }
            }
        }
    }

    /** Read the booking from its owner-scoped RPC, then list durable attempts.
     * A verified status may change booking state; re-read the booking after
     * verification instead of inferring confirmed from payment success. */
    fun refresh(paymentId: String? = null) {
        runOperation(false) { owner, id, version ->
            val record = readBooking(owner, id, version) ?: return@runOperation false
            val rows = readAttempts(owner, id, version, record) ?: return@runOperation false
            if (!owns(owner, id, version)) return@runOperation false
            update { copy(record = record, attempts = rows, loaded = true) }
            val selected = if (paymentId != null) rows.firstOrNull { it.id == paymentId }
                else rows.firstOrNull { it.status == SandboxPaymentStatus.PENDING && !it.reviewRequired }
            if (paymentId != null && selected == null) {
                update { copy(refreshError = SandboxPaymentError.PAYMENT_NOT_FOUND.message) }
                return@runOperation false
            }
            if (selected == null) return@runOperation true
            val verified = payments.verify(owner, id, selected.id)
            if (!owns(owner, id, version)) return@runOperation false
            var verifiedOk = false
            var providerFound = false
            when (verified) {
                is SandboxPaymentResult.Success -> {
                    val attempt = verified.value.attempt
                    if (!matches(record, attempt)) {
                        update { copy(loaded = false, refreshError = SandboxPaymentError.PROVIDER_MISMATCH.message) }
                        return@runOperation false
                    }
                    update { copy(attempts = attempts.map { if (it.id == attempt.id) attempt else it },
                        message = if (!verified.value.providerFound)
                            "Midtrans belum menyediakan status transaksi. Ini bukan bukti pembayaran gagal." else null) }
                    verifiedOk = true
                    providerFound = verified.value.providerFound
                }
                is SandboxPaymentResult.Failure -> {
                    // A provider mismatch can be recorded durably even when
                    // the function returns an error. Refresh persisted rows.
                    update { copy(refreshError = verified.error.message, loaded = false) }
                }
            }
            val fresh = readBooking(owner, id, version) ?: return@runOperation false
            val freshRows = readAttempts(owner, id, version, fresh) ?: return@runOperation false
            if (!owns(owner, id, version)) return@runOperation false
            update { copy(record = fresh, attempts = freshRows, loaded = verifiedOk) }
            verifiedOk && providerFound
        }
    }

    private suspend fun readBooking(owner: String, id: String, version: Long): BookingRecord? {
        val result = bookings.detail(owner, id)
        if (!owns(owner, id, version)) return null
        return when (result) {
            is BookingResult.Success -> {
                if (result.value.receipt.id != id) {
                    update { copy(record = null, attempts = emptyList(), loaded = false,
                        refreshError = SandboxPaymentError.INVALID_RESPONSE.message) }
                    null
                } else result.value
            }
            is BookingResult.Failure -> {
                update {
                    val inaccessible = result.error == BookingError.BOOKING_NOT_FOUND ||
                        result.error == BookingError.AUTHENTICATION_REQUIRED
                    copy(record = if (inaccessible) null else record,
                        attempts = if (inaccessible) emptyList() else attempts,
                        loaded = false, refreshError = result.error.message)
                }
                null
            }
        }
    }

    private suspend fun readAttempts(owner: String, id: String, version: Long,
                                     record: BookingRecord): List<SandboxPaymentAttempt>? {
        val result = payments.list(owner, id)
        if (!owns(owner, id, version)) return null
        return when (result) {
            is SandboxPaymentResult.Success -> {
                if (result.value.any { !matches(record, it) }) {
                    update { copy(record = record, loaded = false,
                        refreshError = SandboxPaymentError.PROVIDER_MISMATCH.message) }
                    null
                } else result.value
            }
            is SandboxPaymentResult.Failure -> {
                val inaccessible = result.error == SandboxPaymentError.AUTHENTICATION_REQUIRED ||
                    result.error == SandboxPaymentError.BOOKING_NOT_FOUND
                update { copy(record = if (inaccessible) null else record,
                    attempts = if (inaccessible) emptyList() else attempts,
                    loaded = false, refreshError = result.error.message) }
                null
            }
        }
    }

    private fun matches(record: BookingRecord, attempt: SandboxPaymentAttempt): Boolean =
        record.receipt.id == attempt.bookingId && record.receipt.total == attempt.amount &&
            record.receipt.currency == attempt.currency

    fun prepare() {
        val current = mutable.value
        val record = current.record ?: return
        if (!current.canPrepare || !foreground) return
        update { copy(message = null) }
        val checkoutEpoch = foregroundEpoch
        runOperation(true) { owner, id, version ->
            when (val result = payments.prepare(owner, id)) {
                is SandboxPaymentResult.Failure -> {
                    if (!owns(owner, id, version)) return@runOperation false
                    // Reconcile via reads on the next tick/manual refresh;
                    // never automatically send payment-create again.
                    update { copy(loaded = false, message = result.error.message) }
                    false
                }
                is SandboxPaymentResult.Success -> {
                    if (!owns(owner, id, version)) return@runOperation false
                    val prepared = result.value
                    val checkout = prepared.checkout
                    val attempt = prepared.attempt
                    if (!matches(record, attempt)) {
                        update { copy(loaded = false, message = SandboxPaymentError.PROVIDER_MISMATCH.message) }
                        return@runOperation false
                    }
                    val existing = mutable.value.attempts
                    val rows = if (existing.any { it.id == attempt.id })
                        existing.map { if (it.id == attempt.id) attempt else it }
                    else listOf(attempt) + existing
                    update { copy(attempts = rows,
                        loaded = attempt.bookingStatus == record.receipt.status,
                        message = when {
                            attempt.reviewRequired -> SandboxPaymentError.PAYMENT_REVIEW_REQUIRED.message
                            checkout != null -> "Checkout sandbox siap dibuka. Tidak ada uang sungguhan."
                            attempt.checkoutState != CheckoutState.READY -> "Checkout belum dapat dipastikan. Periksa status; jangan membuat pembayaran baru."
                            else -> "Checkout tidak tersedia. Periksa status dan batas waktu reservasi."
                        }) }
                    // No capability survives leaving the screen, even if the
                    // create request finishes while it is in the background.
                    if (foreground && checkoutEpoch == foregroundEpoch && checkout != null &&
                        attempt.bookingStatus == BookingStatus.PENDING_PAYMENT &&
                        attempt.status == SandboxPaymentStatus.PENDING && !attempt.reviewRequired) {
                        lease = Lease(owner, id, attempt.id, checkout, elapsedMillis())
                    }
                    true
                }
            }
        }
    }

    companion object {
        const val BASE_INTERVAL = 15_000L
        const val MAX_INTERVAL = 60_000L
        const val LEASE_MILLIS = 15_000L
    }
}
