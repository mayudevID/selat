package com.ppm.selat.booking

import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import androidx.lifecycle.ViewModelStore
import com.ppm.selat.MainDispatcherRule
import com.ppm.selat.core.domain.model.*
import com.ppm.selat.core.domain.repository.IBookingRepository
import com.ppm.selat.core.domain.usecase.AuthUseCase
import com.ppm.selat.core.domain.usecase.BookingUseCase
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.mockito.Mockito
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class BookingViewModelTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val instant = InstantTaskExecutorRule()
    private val stores = mutableListOf<ViewModelStore>()
    private val car = "30000000-0000-4000-8000-000000000001"
    private val location = "20000000-0000-4000-8000-000000000001"
    private val secondLocation = "20000000-0000-4000-8000-000000000002"
    private val start = Instant.now().plus(10, ChronoUnit.DAYS).truncatedTo(ChronoUnit.SECONDS)
    private val end = start.plus(25, ChronoUnit.HOURS)
    private val authState = MutableStateFlow<AuthenticationState>(AuthenticationState.Authenticated("owner-a"))
    private val saved = MemoryStore()
    private val fake = FakeRepository()
    private var elapsed = 0L

    @After fun cleanup() { stores.forEach(ViewModelStore::clear) }

    private fun model(target: BookingScreen = BookingScreen.Configure(car)): BookingViewModel {
        val auth = Mockito.mock(AuthUseCase::class.java)
        Mockito.`when`(auth.observeAuthenticationState()).thenReturn(authState)
        val vm = BookingViewModel(BookingUseCase(fake), auth, saved, main.dispatcher) { elapsed }
        val store = ViewModelStore()
        store.put("booking", vm)
        stores += store
        vm.open(target)
        return vm
    }

    private fun choose(vm: BookingViewModel) {
        vm.selectPickup(start)
        vm.selectReturn(end)
        vm.checkQuote()
    }

    private class MemoryStore : BookingAttemptStore {
        val values = mutableMapOf<Pair<String, String>, BookingAttempt>()
        var writable = true
        override fun load(owner: String, carId: String) = values[owner to carId]
        override fun save(owner: String, attempt: BookingAttempt): Boolean {
            if (!writable) return false
            val key = owner to attempt.period.carId
            if (values[key] != null && values[key] != attempt) return false
            values[key] = attempt
            return true
        }
        override fun clear(owner: String, attempt: BookingAttempt): Boolean =
            values.remove(owner to attempt.period.carId, attempt)
    }

    private inner class FakeRepository : IBookingRepository {
        var createError: BookingError? = null
        var hold: CompletableDeferred<Unit>? = null
        var available = true
        var pageFailure = false
        val sent = mutableListOf<Pair<String, BookingAttempt>>()
        val offsets = mutableListOf<Int>()
        var quoteCalls = 0
        var cancelled = false
        val lifecycleCalls = mutableListOf<Pair<String, List<String>>>()
        var lifecycleStatus = BookingStatus.PENDING_PAYMENT
        var lifecycleError: BookingError? = null
        var lifecycleHold: CompletableDeferred<Unit>? = null
        var lifecycleNow = Instant.parse("2027-01-01T00:00:00Z")
        var lifecycleExpiry: Instant? = lifecycleNow.plusSeconds(2)
        private fun receipt(period: RentalPeriod, status: BookingStatus = BookingStatus.PENDING_PAYMENT,
                            id: String = UUID.randomUUID().toString()) =
            BookingReceipt(id, "SLT-TEST", period, 2, 450000L, 900000L, "IDR",
                status, Instant.now().plusSeconds(900), Instant.now(), false)
        private val period get() = RentalPeriod(car, location, start, end)
        private val detailId = "60000000-0000-4000-8000-000000000001"
        private fun row(id: String = detailId) = BookingRecord(
            receipt(period, if (cancelled) BookingStatus.CANCELLED else BookingStatus.PENDING_PAYMENT, id),
            "Avanza", "Toyota", "Jakarta", "Alamat", "Jakarta", "Asia/Jakarta", null)
        override suspend fun locations(owner: String, carId: String) = BookingResult.Success(listOf(
            BookingLocation(location, "Jakarta", "Alamat", "Jakarta", "Asia/Jakarta"),
            BookingLocation(secondLocation, "Bandung", "Alamat", "Bandung", "Asia/Jakarta")))
        override suspend fun availability(owner: String, period: RentalPeriod) =
            BookingResult.Success(BookingAvailability(available, if (available) 1L else 0L, Instant.now()))
        override suspend fun quote(owner: String, period: RentalPeriod): BookingResult<BookingQuote> {
            quoteCalls++
            return BookingResult.Success(BookingQuote(period, 2, 450000, 900000, 0, 0, 900000,
                "IDR", available, Instant.now(), "Asia/Jakarta"))
        }
        override suspend fun create(owner: String, attempt: BookingAttempt): BookingResult<BookingReceipt> {
            sent += owner to attempt
            hold?.await()
            return createError?.let { BookingResult.Failure(it) } ?: BookingResult.Success(receipt(attempt.period))
        }
        override suspend fun history(owner: String, limit: Int, offset: Int): BookingResult<List<BookingRecord>> {
            offsets += offset
            if (pageFailure) return BookingResult.Failure(BookingError.NETWORK)
            return BookingResult.Success((offset until minOf(offset + limit, 21)).map {
                row(UUID(0L, it.toLong() + 1L).toString())
            })
        }
        override suspend fun detail(owner: String, id: String) = BookingResult.Success(row(id))
        override suspend fun cancel(owner: String, id: String): BookingResult<BookingReceipt> {
            cancelled = true
            return BookingResult.Success(row(id).receipt)
        }
        override suspend fun lifecycle(owner: String, ids: List<String>): BookingResult<BookingLifecycleSnapshot> {
            lifecycleCalls += owner to ids
            lifecycleHold?.await()
            return lifecycleError?.let { BookingResult.Failure(it) } ?: BookingResult.Success(
                BookingLifecycleSnapshot(lifecycleNow, ids.map { BookingLifecycleEntry(it, lifecycleStatus, lifecycleExpiry) }))
        }
    }

    @Test fun `auth and valid period are required and changing input invalidates quote`() = runTest(main.dispatcher) {
        authState.value = AuthenticationState.Initializing
        val vm = model()
        runCurrent()
        assertFalse(vm.state.value.canSubmit)
        authState.value = AuthenticationState.Authenticated("owner-a")
        runCurrent()
        assertFalse(vm.state.value.canQuote)
        choose(vm); runCurrent()
        assertTrue(vm.state.value.canSubmit)
        assertEquals(900000L, vm.state.value.quote?.total)
        vm.selectLocation(secondLocation)
        assertNull(vm.state.value.quote)
        assertNull(vm.state.value.pickup)
        assertFalse(vm.state.value.canSubmit)
    }

    @Test fun `unavailable period never enables submit or requests quote`() = runTest(main.dispatcher) {
        fake.available = false
        val vm = model()
        runCurrent(); choose(vm); runCurrent()
        assertEquals(0, fake.quoteCalls)
        assertFalse(vm.state.value.canSubmit)
        vm.submit(); runCurrent()
        assertTrue(fake.sent.isEmpty())
    }

    @Test fun `duplicate submit is blocked and success clears durable attempt`() = runTest(main.dispatcher) {
        fake.hold = CompletableDeferred()
        val vm = model()
        runCurrent(); choose(vm); runCurrent()
        vm.submit(); vm.submit(); runCurrent()
        assertEquals(1, fake.sent.size)
        assertNotNull(saved.load("owner-a", car))
        fake.hold!!.complete(Unit)
        runCurrent()
        assertNotNull(vm.state.value.receipt)
        assertFalse(vm.state.value.canSubmit)
        assertNull(saved.load("owner-a", car))
    }

    @Test fun `timeout retry after ViewModel recreation preserves exact key and expected amount`() = runTest(main.dispatcher) {
        fake.createError = BookingError.TIMEOUT
        val vm = model()
        runCurrent(); choose(vm); runCurrent()
        vm.submit(); runCurrent()
        val original = fake.sent.single()
        assertNotNull(vm.state.value.attempt)
        stores.first().clear()
        val restored = model()
        runCurrent()
        assertEquals(original.second, restored.state.value.attempt)
        assertFalse(restored.state.value.canEdit)
        fake.createError = null
        restored.submit(); runCurrent()
        assertEquals(listOf(original, original), fake.sent)
        assertNotNull(restored.state.value.receipt)
    }

    @Test fun `price change requires new server quote and explicit submit`() = runTest(main.dispatcher) {
        fake.createError = BookingError.PRICE_CHANGED
        val vm = model()
        runCurrent(); choose(vm); runCurrent()
        vm.submit(); runCurrent()
        assertNull(vm.state.value.quote)
        assertNull(vm.state.value.attempt)
        assertFalse(vm.state.value.canSubmit)
        assertNull(saved.load("owner-a", car))
        vm.checkQuote(); runCurrent()
        assertEquals(2, fake.quoteCalls)
        assertTrue(vm.state.value.canSubmit)
        assertEquals(1, fake.sent.size)
    }

    @Test fun `failed persistence never sends a mutation`() = runTest(main.dispatcher) {
        saved.writable = false
        val vm = model()
        runCurrent(); choose(vm); runCurrent()
        vm.submit(); runCurrent()
        assertTrue(fake.sent.isEmpty())
        assertNotNull(vm.state.value.message)
    }

    @Test fun `account change clears private state and keeps old attempt scoped to old owner`() = runTest(main.dispatcher) {
        fake.hold = CompletableDeferred()
        val vm = model()
        runCurrent(); choose(vm); runCurrent()
        vm.submit(); runCurrent()
        authState.value = AuthenticationState.Authenticated("owner-b")
        runCurrent()
        assertTrue(vm.state.value.sessionChanged)
        assertNull(vm.state.value.owner)
        assertNull(vm.state.value.receipt)
        assertNull(vm.state.value.quote)
        assertNotNull(saved.load("owner-a", car))
        assertNull(saved.load("owner-b", car))
        fake.hold!!.complete(Unit)
        runCurrent()
        assertNull(vm.state.value.receipt)
    }

    @Test fun `history pagination failure preserves existing page and retries same offset`() = runTest(main.dispatcher) {
        val vm = model(BookingScreen.History)
        runCurrent()
        assertEquals(20, vm.state.value.records.size)
        fake.pageFailure = true
        vm.nextHistory(); runCurrent()
        assertEquals(20, vm.state.value.records.size)
        assertEquals(20, vm.state.value.nextOffset)
        fake.pageFailure = false
        vm.nextHistory(); runCurrent()
        assertEquals(21, vm.state.value.records.size)
        assertNull(vm.state.value.nextOffset)
        assertEquals(listOf(0, 20, 20), fake.offsets)
    }

    @Test fun `detail cancellation refreshes server status`() = runTest(main.dispatcher) {
        val vm = model(BookingScreen.Detail("60000000-0000-4000-8000-000000000001"))
        runCurrent()
        assertEquals(BookingStatus.PENDING_PAYMENT, vm.state.value.detail?.receipt?.status)
        vm.cancelBooking(); runCurrent()
        assertEquals(BookingStatus.CANCELLED, vm.state.value.detail?.receipt?.status)
    }

    @Test fun `countdown zero requests status immediately but never fabricates expiration`() = runTest(main.dispatcher) {
        val vm = model(BookingScreen.Detail("60000000-0000-4000-8000-000000000001"))
        runCurrent()
        vm.foregroundStarted(); runCurrent()
        assertEquals(2L, vm.remainingHoldSeconds())
        assertEquals(1, fake.lifecycleCalls.size)
        elapsed = 1000L
        vm.tickLifecycle(); runCurrent()
        assertEquals(1L, vm.remainingHoldSeconds())
        assertEquals(1, fake.lifecycleCalls.size)
        elapsed = 2000L
        fake.lifecycleNow = fake.lifecycleNow.plusSeconds(2)
        vm.tickLifecycle(); runCurrent()
        assertEquals(0L, vm.remainingHoldSeconds())
        assertEquals(BookingStatus.PENDING_PAYMENT, vm.state.value.detail?.receipt?.status)
        assertEquals(2, fake.lifecycleCalls.size)
        elapsed = 3000L
        vm.tickLifecycle(); runCurrent()
        assertEquals(2, fake.lifecycleCalls.size)
        elapsed = 17000L
        fake.lifecycleStatus = BookingStatus.EXPIRED
        vm.tickLifecycle(); runCurrent()
        assertEquals(BookingStatus.EXPIRED, vm.state.value.detail?.receipt?.status)
        assertNull(vm.remainingHoldSeconds())
        elapsed = 40000L
        vm.tickLifecycle(); runCurrent()
        assertEquals(3, fake.lifecycleCalls.size)
    }

    @Test fun `foreground stop cancels only read polling and resume immediately resynchronizes`() = runTest(main.dispatcher) {
        val vm = model(BookingScreen.Detail("60000000-0000-4000-8000-000000000001"))
        runCurrent()
        fake.lifecycleHold = CompletableDeferred()
        vm.foregroundStarted(); runCurrent()
        assertEquals(1, fake.lifecycleCalls.size)
        vm.foregroundStopped()
        fake.lifecycleStatus = BookingStatus.EXPIRED
        fake.lifecycleHold!!.complete(Unit)
        runCurrent()
        elapsed = 60000L
        vm.tickLifecycle(); runCurrent()
        assertEquals(1, fake.lifecycleCalls.size)
        assertEquals(BookingStatus.PENDING_PAYMENT, vm.state.value.detail?.receipt?.status)
        fake.lifecycleHold = null
        vm.foregroundStarted(); runCurrent()
        assertEquals(2, fake.lifecycleCalls.size)
        assertEquals(BookingStatus.EXPIRED, vm.state.value.detail?.receipt?.status)
    }

    @Test fun `network error leaves server status unchanged and stale countdown becomes unknown`() = runTest(main.dispatcher) {
        fake.lifecycleExpiry = fake.lifecycleNow.plusSeconds(120)
        val vm = model(BookingScreen.Detail("60000000-0000-4000-8000-000000000001"))
        runCurrent()
        vm.foregroundStarted(); runCurrent()
        assertEquals(120L, vm.remainingHoldSeconds())
        fake.lifecycleError = BookingError.NETWORK
        elapsed = 15000L
        vm.tickLifecycle(); runCurrent()
        assertNotNull(vm.state.value.lifecycleError)
        assertEquals(105L, vm.remainingHoldSeconds())
        elapsed = 46000L
        assertNull(vm.remainingHoldSeconds())
        assertEquals(BookingStatus.PENDING_PAYMENT, vm.state.value.detail?.receipt?.status)
        fake.lifecycleError = null
        fake.lifecycleStatus = BookingStatus.CANCELLED
        vm.tickLifecycle(); runCurrent()
        assertNull(vm.state.value.lifecycleError)
        assertEquals(BookingStatus.CANCELLED, vm.state.value.detail?.receipt?.status)
    }

    @Test fun `one history sync refreshes all loaded pages without replacing pagination`() = runTest(main.dispatcher) {
        val vm = model(BookingScreen.History)
        runCurrent()
        vm.nextHistory(); runCurrent()
        val original = vm.state.value.records.map { it.receipt.id }
        assertEquals(21, original.size)
        fake.lifecycleStatus = BookingStatus.EXPIRED
        vm.foregroundStarted(); runCurrent()
        assertEquals(original, fake.lifecycleCalls.single().second)
        assertEquals(original, vm.state.value.records.map { it.receipt.id })
        assertTrue(vm.state.value.records.all { it.receipt.status == BookingStatus.EXPIRED })
        assertNull(vm.state.value.nextOffset)
        assertEquals(listOf(0, 20), fake.offsets)
    }

    @Test fun `account switch discards pending lifecycle response and server clock`() = runTest(main.dispatcher) {
        val vm = model(BookingScreen.Detail("60000000-0000-4000-8000-000000000001"))
        runCurrent()
        fake.lifecycleHold = CompletableDeferred()
        vm.foregroundStarted(); runCurrent()
        authState.value = AuthenticationState.Authenticated("owner-b")
        runCurrent()
        fake.lifecycleHold!!.complete(Unit)
        runCurrent()
        assertTrue(vm.state.value.sessionChanged)
        assertNull(vm.state.value.clock)
        assertNull(vm.state.value.detail)
        elapsed = 60000L
        vm.tickLifecycle(); runCurrent()
        assertEquals(1, fake.lifecycleCalls.size)
    }

    @Test fun `manual cancellation cancels stale polling and keeps server confirmed result`() = runTest(main.dispatcher) {
        val vm = model(BookingScreen.Detail("60000000-0000-4000-8000-000000000001"))
        runCurrent()
        fake.lifecycleHold = CompletableDeferred()
        vm.foregroundStarted(); runCurrent()
        vm.cancelBooking(); runCurrent()
        assertEquals(BookingStatus.CANCELLED, vm.state.value.detail?.receipt?.status)
        fake.lifecycleHold!!.complete(Unit)
        runCurrent()
        assertEquals(BookingStatus.CANCELLED, vm.state.value.detail?.receipt?.status)
    }

    @Test fun `created receipt also observes server expiration without opening detail`() = runTest(main.dispatcher) {
        val vm = model()
        runCurrent(); choose(vm); runCurrent()
        vm.submit(); runCurrent()
        val id = vm.state.value.receipt!!.id
        fake.lifecycleStatus = BookingStatus.EXPIRED
        vm.foregroundStarted(); runCurrent()
        assertEquals(listOf(id), fake.lifecycleCalls.single().second)
        assertEquals(BookingStatus.EXPIRED, vm.state.value.receipt?.status)
        assertFalse(vm.state.value.canSubmit)
    }
}
