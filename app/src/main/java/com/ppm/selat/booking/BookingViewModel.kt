package com.ppm.selat.booking

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ppm.selat.core.domain.model.*
import com.ppm.selat.core.domain.usecase.AuthUseCase
import com.ppm.selat.core.domain.usecase.BookingUseCase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.util.UUID

sealed interface BookingScreen {
    data class Configure(val carId: String) : BookingScreen
    data object History : BookingScreen
    data class Detail(val id: String) : BookingScreen
}

data class BookingUiState(
    val authentication: AuthenticationState = AuthenticationState.Initializing,
    val owner: String? = null,
    val sessionChanged: Boolean = false,
    val busy: Boolean = false,
    val message: String? = null,
    val locationsLoaded: Boolean = false,
    val locations: List<BookingLocation> = emptyList(),
    val locationId: String? = null,
    val pickup: Instant? = null,
    val returned: Instant? = null,
    val availability: BookingAvailability? = null,
    val quote: BookingQuote? = null,
    val attempt: BookingAttempt? = null,
    val receipt: BookingReceipt? = null,
    val records: List<BookingRecord> = emptyList(),
    val nextOffset: Int? = null,
    val historyLoaded: Boolean = false,
    val detail: BookingRecord? = null,
    val clock: BookingClockAnchor? = null,
    val lifecycleError: String? = null,
) {
    val displayedReceipt get() = detail?.receipt ?: receipt
    val location get() = locations.firstOrNull { it.id == locationId }
    val canEdit get() = owner != null && !busy && attempt == null && receipt == null && locationsLoaded
    val canQuote get() = canEdit && location != null && pickup != null && returned != null
    val canSubmit get() = owner != null && !busy && receipt == null &&
        (attempt != null || quote?.available == true)
}

class BookingViewModel(
    private val booking: BookingUseCase,
    auth: AuthUseCase,
    private val attempts: BookingAttemptStore,
    private val storageDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val elapsedMillis: () -> Long = { android.os.SystemClock.elapsedRealtime() },
) : ViewModel() {
    private val mutable = MutableStateFlow(BookingUiState())
    val state = mutable.asStateFlow()
    private var screen: BookingScreen? = null
    private var operation: Job? = null
    private var firstOwner: String? = null
    private var lifecycleOperation: Job? = null
    private var lifecycleGeneration = 0L
    private var foreground = false
    private var nextLifecycleSyncMillis = 0L
    private val dueRefreshIds = mutableSetOf<String>()

    init {
        viewModelScope.launch {
            auth.observeAuthenticationState().collect { authentication ->
                val owner = (authentication as? AuthenticationState.Authenticated)?.userId
                val previous = mutable.value
                if (previous.sessionChanged) return@collect
                if (owner == null || (firstOwner != null && firstOwner != owner)) {
                    operation?.cancel()
                    operation = null
                    stopLifecycleRequest()
                    dueRefreshIds.clear()
                    mutable.value = BookingUiState(authentication = authentication,
                        sessionChanged = firstOwner != null)
                    return@collect
                }
                if (firstOwner == null) firstOwner = owner
                if (previous.owner == owner) {
                    mutable.value = previous.copy(authentication = authentication)
                } else {
                    mutable.value = BookingUiState(authentication = authentication, owner = owner)
                    loadScreen()
                }
            }
        }
    }

    fun open(target: BookingScreen) {
        if (screen != null) return
        screen = target
        if (mutable.value.owner != null) loadScreen()
    }

    private fun loadScreen() {
        when (screen) {
            is BookingScreen.Configure -> if (mutable.value.receipt != null) refreshDetail() else loadLocations()
            BookingScreen.History -> refreshHistory()
            is BookingScreen.Detail -> refreshDetail()
            null -> Unit
        }
    }

    fun retryInitial() = loadScreen()

    private fun runOperation(block: suspend (String) -> Unit) {
        val owner = mutable.value.owner ?: return
        if (mutable.value.busy || mutable.value.sessionChanged) return
        stopLifecycleRequest()
        mutable.value = mutable.value.copy(busy = true, message = null)
        operation = viewModelScope.launch {
            try {
                block(owner)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (owns(owner)) update { copy(message = "Permintaan tidak dapat diproses. Coba kembali.") }
            } finally {
                if (owns(owner)) {
                    update { copy(busy = false) }
                    nextLifecycleSyncMillis = 0L
                }
            }
        }
    }

    /** Invoked only while the Activity is STARTED. A stopped screen does
     * not poll, and stopping a screen never cancels a user-initiated mutation. */
    fun foregroundStarted() {
        foreground = true
        nextLifecycleSyncMillis = 0L
        tickLifecycle()
    }

    fun foregroundStopped() {
        foreground = false
        stopLifecycleRequest()
    }

    private fun stopLifecycleRequest() {
        lifecycleGeneration++
        lifecycleOperation?.cancel()
        lifecycleOperation = null
        nextLifecycleSyncMillis = 0L
    }

    fun remainingHoldSeconds(): Long? {
        val state = mutable.value
        val receipt = state.displayedReceipt ?: return null
        if (receipt.status != BookingStatus.PENDING_PAYMENT) return null
        return state.clock?.remainingSeconds(receipt.expiresAt, elapsedMillis())
    }

    /** One read-only batched request for all loaded non-terminal bookings.
     * No status is inferred from the countdown; only the server changes it. */
    fun tickLifecycle() {
        val current = mutable.value
        val owner = current.owner ?: return
        if (!foreground || current.sessionChanged || current.busy || lifecycleOperation?.isActive == true) return
        val receipts = (current.records.map { it.receipt } + listOfNotNull(current.displayedReceipt))
            .filterNot { it.status.isTerminal }.distinctBy { it.id }
        if (receipts.isEmpty()) return
        val now = elapsedMillis()
        val ids = receipts.map { it.id }
        dueRefreshIds.retainAll(ids.toSet())
        val newlyDue = receipts.filter {
            it.status == BookingStatus.PENDING_PAYMENT &&
                current.clock?.remainingSeconds(it.expiresAt, now) == 0L &&
                it.id !in dueRefreshIds
        }.map { it.id }
        if (newlyDue.isEmpty() && now < nextLifecycleSyncMillis) return
        dueRefreshIds.addAll(newlyDue)
        nextLifecycleSyncMillis = now + SYNC_INTERVAL_MILLIS
        val generation = ++lifecycleGeneration
        lifecycleOperation = viewModelScope.launch {
            try {
                when (val result = booking.lifecycle(owner, ids)) {
                    is BookingResult.Success -> {
                        if (!owns(owner) || !foreground || generation != lifecycleGeneration) return@launch
                        val entries = result.value.bookings.associateBy { it.id }
                        if (entries.keys != ids.toSet()) {
                            update { copy(lifecycleError = BookingError.BOOKING_NOT_FOUND.message) }
                            return@launch
                        }
                        fun merge(receipt: BookingReceipt): BookingReceipt =
                            entries[receipt.id]?.let { receipt.copy(status = it.status, expiresAt = it.expiresAt) } ?: receipt
                        update {
                            copy(clock = BookingClockAnchor(result.value.evaluatedAt, elapsedMillis()),
                                lifecycleError = null,
                                records = records.map { it.copy(receipt = merge(it.receipt)) },
                                receipt = receipt?.let(::merge),
                                detail = detail?.let { it.copy(receipt = merge(it.receipt)) })
                        }
                    }
                    is BookingResult.Failure -> if (owns(owner) && foreground && generation == lifecycleGeneration) {
                        update { copy(lifecycleError = result.error.message) }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (owns(owner) && foreground && generation == lifecycleGeneration) {
                    update { copy(lifecycleError = "Status belum dapat disinkronkan.") }
                }
            }
        }
    }

    private fun owns(owner: String) = mutable.value.owner == owner && !mutable.value.sessionChanged
    private inline fun update(transform: BookingUiState.() -> BookingUiState) {
        mutable.value = mutable.value.transform()
    }
    private fun failure(owner: String, result: BookingResult.Failure) {
        if (owns(owner)) update { copy(message = result.error.message) }
    }

    private fun loadLocations() {
        val carId = (screen as? BookingScreen.Configure)?.carId ?: return
        runOperation { owner ->
            if (!isBookingUuid(carId)) {
                update { copy(message = "Kendaraan tidak ditemukan.") }
                return@runOperation
            }
            val pending = withContext(storageDispatcher) { attempts.load(owner, carId) }
            if (!owns(owner)) return@runOperation
            if (pending != null) {
                update { copy(attempt = pending, locationId = pending.period.locationId,
                    pickup = pending.period.pickup, returned = pending.period.returned,
                    message = "Ada permintaan tersimpan. Lanjutkan retry dengan identitas yang sama.") }
            }
            when (val result = booking.locations(owner, carId)) {
                is BookingResult.Success -> if (owns(owner)) update {
                    copy(locations = result.value, locationsLoaded = true,
                        locationId = attempt?.period?.locationId ?: locationId?.takeIf { id ->
                            result.value.any { it.id == id }
                        } ?: result.value.firstOrNull()?.id,
                        message = if (result.value.isEmpty() && attempt == null)
                            "Tidak ada lokasi rental yang sesuai." else message)
                }
                is BookingResult.Failure -> failure(owner, result)
            }
        }
    }

    fun selectLocation(id: String) {
        val current = mutable.value
        if (!current.canEdit || current.locationId == id || current.locations.none { it.id == id }) return
        update { copy(locationId = id, pickup = null, returned = null, availability = null, quote = null, message = null) }
    }

    fun selectPickup(value: Instant) {
        if (!mutable.value.canEdit) return
        update { copy(pickup = value, returned = returned?.takeIf { it.isAfter(value) },
            availability = null, quote = null, message = null) }
    }

    fun selectReturn(value: Instant) {
        if (!mutable.value.canEdit) return
        update { copy(returned = value, availability = null, quote = null, message = null) }
    }

    fun checkQuote() {
        val current = mutable.value
        val carId = (screen as? BookingScreen.Configure)?.carId ?: return
        val period = RentalPeriod(carId, current.locationId ?: return, current.pickup ?: return, current.returned ?: return)
        if (!current.canQuote) return
        if (!period.validAt(Instant.now())) {
            update { copy(quote = null, availability = null, message = "Pilih periode pengambilan dan pengembalian yang valid.") }
            return
        }
        update { copy(quote = null, availability = null) }
        runOperation { owner ->
            when (val availability = booking.availability(owner, period)) {
                is BookingResult.Failure -> failure(owner, availability)
                is BookingResult.Success -> {
                    if (!owns(owner)) return@runOperation
                    update { copy(availability = availability.value) }
                    if (!availability.value.available) {
                        update { copy(message = BookingError.NO_AVAILABLE_UNIT.message) }
                        return@runOperation
                    }
                    when (val result = booking.quote(owner, period)) {
                        is BookingResult.Success -> if (owns(owner)) update {
                            copy(quote = result.value, message = if (result.value.available) null else BookingError.AVAILABILITY_CHANGED.message)
                        }
                        is BookingResult.Failure -> failure(owner, result)
                    }
                }
            }
        }
    }

    fun submit() {
        val current = mutable.value
        if (!current.canSubmit) return
        val attempt = current.attempt ?: current.quote?.takeIf { it.available }?.let {
            BookingAttempt(it.period, it.total, UUID.randomUUID().toString())
        } ?: return
        runOperation { owner ->
            // Commit the exact request before sending it. If the response is lost,
            // restore the same key and expected price; never silently make a new request.
            val persisted = withContext(storageDispatcher) { attempts.save(owner, attempt) }
            if (!owns(owner)) return@runOperation
            if (!persisted) {
                val existing = withContext(storageDispatcher) { attempts.load(owner, attempt.period.carId) }
                if (owns(owner)) update { copy(attempt = existing, quote = null, availability = null,
                    locationId = existing?.period?.locationId ?: locationId,
                    pickup = existing?.period?.pickup ?: pickup, returned = existing?.period?.returned ?: returned,
                    message = "Permintaan belum dapat disimpan. Coba kembali.") }
                return@runOperation
            }
            update { copy(attempt = attempt) }
            when (val result = booking.create(owner, attempt)) {
                is BookingResult.Success -> {
                    if (!owns(owner)) return@runOperation
                    update { copy(receipt = result.value, message = null) }
                    val cleared = withContext(storageDispatcher) { attempts.clear(owner, attempt) }
                    if (owns(owner) && cleared) update { copy(attempt = null) }
                }
                is BookingResult.Failure -> {
                    if (!owns(owner)) return@runOperation
                    if (!result.error.uncertain) {
                        val cleared = withContext(storageDispatcher) { attempts.clear(owner, attempt) }
                        if (owns(owner) && cleared) update { copy(attempt = null, quote = null, availability = null) }
                    }
                    failure(owner, result)
                }
            }
        }
    }

    fun refreshHistory() = loadHistory(0)
    fun nextHistory() { mutable.value.nextOffset?.let(::loadHistory) }

    private fun loadHistory(offset: Int) {
        if (screen != BookingScreen.History) return
        runOperation { owner ->
            when (val result = booking.history(owner, PAGE_SIZE, offset)) {
                is BookingResult.Success -> if (owns(owner)) update {
                    val previous = if (offset == 0) emptyList() else records
                    val next = offset + PAGE_SIZE
                    copy(records = (previous + result.value).distinctBy { it.receipt.id },
                        nextOffset = next.takeIf { result.value.size == PAGE_SIZE && next <= 1000 },
                        historyLoaded = true, lifecycleError = null)
                }
                is BookingResult.Failure -> failure(owner, result)
            }
        }
    }

    fun refreshDetail() {
        val id = (screen as? BookingScreen.Detail)?.id ?: mutable.value.receipt?.id ?: return
        runOperation { owner -> readDetail(owner, id) }
    }

    private suspend fun readDetail(owner: String, id: String) {
        when (val result = booking.detail(owner, id)) {
            is BookingResult.Success -> if (owns(owner)) update {
                copy(detail = result.value, receipt = receipt?.let { result.value.receipt }, lifecycleError = null)
            }
            is BookingResult.Failure -> failure(owner, result)
        }
    }

    fun cancelBooking() {
        val id = (screen as? BookingScreen.Detail)?.id ?: return
        if (mutable.value.detail?.receipt?.status != BookingStatus.PENDING_PAYMENT) return
        runOperation { owner ->
            when (val result = booking.cancel(owner, id)) {
                is BookingResult.Success -> if (owns(owner)) {
                    update { copy(detail = detail?.copy(receipt = result.value)) }
                    readDetail(owner, id)
                }
                is BookingResult.Failure -> if (owns(owner)) {
                    if (result.error.uncertain || result.error == BookingError.BOOKING_EXPIRED ||
                        result.error == BookingError.INVALID_BOOKING_STATUS) readDetail(owner, id)
                    failure(owner, result)
                }
            }
        }
    }

    companion object {
        const val PAGE_SIZE = 20
        const val SYNC_INTERVAL_MILLIS = 15_000L
    }
}
