package com.ppm.selat.payment.sandbox

import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import androidx.lifecycle.ViewModelStore
import com.ppm.selat.MainDispatcherRule
import com.ppm.selat.core.domain.model.*
import com.ppm.selat.core.domain.repository.IBookingRepository
import com.ppm.selat.core.domain.repository.ISandboxPaymentRepository
import com.ppm.selat.core.domain.usecase.AuthUseCase
import com.ppm.selat.core.domain.usecase.BookingUseCase
import com.ppm.selat.core.domain.usecase.SandboxPaymentUseCase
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

@OptIn(ExperimentalCoroutinesApi::class)
class SandboxPaymentViewModelTest {
    @get:Rule val main = MainDispatcherRule()
    @get:Rule val instant = InstantTaskExecutorRule()
    private val stores = mutableListOf<ViewModelStore>()
    private val bookingId = "56000000-0000-4000-8000-000000000001"
    private val paymentId = "57000000-0000-4000-8000-000000000001"
    private val secondId = "57000000-0000-4000-8000-000000000002"
    private val deadline = Instant.parse("2027-01-01T00:15:00Z")
    private val authState = MutableStateFlow<AuthenticationState>(AuthenticationState.Authenticated("owner-a"))
    private val checkout = SandboxCheckout.parse("https://app.sandbox.midtrans.com/snap/v3/redirection/fixture-token")
    private var elapsed = 0L
    private val booking = FakeBooking()
    private val payment = FakePayment()

    @After fun cleanup() { stores.forEach(ViewModelStore::clear) }

    private fun model(): SandboxPaymentViewModel {
        val auth = Mockito.mock(AuthUseCase::class.java)
        Mockito.`when`(auth.observeAuthenticationState()).thenReturn(authState)
        val vm = SandboxPaymentViewModel(SandboxPaymentUseCase(payment), BookingUseCase(booking), auth) { elapsed }
        val store = ViewModelStore()
        store.put("payment", vm)
        stores += store
        vm.open(bookingId)
        vm.foregroundStarted()
        return vm
    }

    private fun row(
        status: SandboxPaymentStatus = SandboxPaymentStatus.PENDING,
        bookingStatus: BookingStatus = booking.status,
        checkoutState: CheckoutState = CheckoutState.READY,
        review: Boolean = false,
        id: String = paymentId,
        amount: Long = 900000,
    ) = SandboxPaymentAttempt(id, bookingId, amount, "IDR", status, bookingStatus, checkoutState,
        deadline.minusSeconds(60), deadline,
        if (status == SandboxPaymentStatus.SUCCEEDED) deadline.minusSeconds(120) else null,
        null, review, if (review) "BOOKING_NO_LONGER_PAYABLE" else null)

    private inner class FakeBooking : IBookingRepository {
        var status = BookingStatus.PENDING_PAYMENT
        var error: BookingError? = null
        var reads = 0
        override suspend fun detail(owner: String, id: String): BookingResult<BookingRecord> {
            reads++
            error?.let { return BookingResult.Failure(it) }
            val receipt = BookingReceipt(id, "SLT-TEST",
                RentalPeriod("30000000-0000-4000-8000-000000000001", "20000000-0000-4000-8000-000000000001",
                    deadline.plusSeconds(86400), deadline.plusSeconds(172800)),
                2, 450000L, 900000L, "IDR", status, deadline, deadline.minusSeconds(900), false)
            return BookingResult.Success(BookingRecord(receipt, "Avanza", "Toyota", "Jakarta", "Alamat",
                "Jakarta", "Asia/Jakarta", null))
        }
        override suspend fun locations(owner: String, carId: String): BookingResult<List<BookingLocation>> = error("unexpected")
        override suspend fun availability(owner: String, period: RentalPeriod): BookingResult<BookingAvailability> = error("unexpected")
        override suspend fun quote(owner: String, period: RentalPeriod): BookingResult<BookingQuote> = error("unexpected")
        override suspend fun create(owner: String, attempt: BookingAttempt): BookingResult<BookingReceipt> = error("unexpected")
        override suspend fun history(owner: String, limit: Int, offset: Int): BookingResult<List<BookingRecord>> = error("unexpected")
        override suspend fun cancel(owner: String, id: String): BookingResult<BookingReceipt> = error("unexpected")
        override suspend fun lifecycle(owner: String, ids: List<String>): BookingResult<BookingLifecycleSnapshot> = error("unexpected")
    }

    private inner class FakePayment : ISandboxPaymentRepository {
        var rows: List<SandboxPaymentAttempt> = emptyList()
        var prepareError: SandboxPaymentError? = null
        var listError: SandboxPaymentError? = null
        var verifyError: SandboxPaymentError? = null
        var prepareHold: CompletableDeferred<Unit>? = null
        var listHold: CompletableDeferred<Unit>? = null
        var providerFound = true
        var prepared: PreparedSandboxPayment? = null
        var onVerify: (() -> Unit)? = null
        val creates = mutableListOf<Pair<String, String>>()
        val verifications = mutableListOf<String>()
        var lists = 0

        override suspend fun prepare(owner: String, bookingId: String): SandboxPaymentResult<PreparedSandboxPayment> {
            creates += owner to bookingId
            prepareHold?.await()
            prepareError?.let { return SandboxPaymentResult.Failure(it) }
            val value = prepared ?: PreparedSandboxPayment(row(), checkout)
            rows = listOf(value.attempt) + rows.filter { it.id != value.attempt.id }
            return SandboxPaymentResult.Success(value)
        }
        override suspend fun list(owner: String, bookingId: String): SandboxPaymentResult<List<SandboxPaymentAttempt>> {
            lists++
            listHold?.await()
            listError?.let { return SandboxPaymentResult.Failure(it) }
            return SandboxPaymentResult.Success(rows)
        }
        override suspend fun verify(owner: String, bookingId: String, paymentId: String): SandboxPaymentResult<VerifiedSandboxPayment> {
            verifications += paymentId
            onVerify?.invoke()
            verifyError?.let { return SandboxPaymentResult.Failure(it) }
            return SandboxPaymentResult.Success(VerifiedSandboxPayment(rows.first { it.id == paymentId }, providerFound))
        }
    }

    @Test fun `waits for authenticated booking and list before allowing explicit prepare`() = runTest(main.dispatcher) {
        authState.value = AuthenticationState.Initializing
        val vm = model()
        runCurrent()
        assertFalse(vm.state.value.canPrepare)
        assertEquals(0, payment.lists)
        authState.value = AuthenticationState.Authenticated("owner-a")
        runCurrent()
        assertTrue(vm.state.value.canPrepare)
        assertTrue(payment.creates.isEmpty())
        assertEquals(bookingId, vm.state.value.record?.receipt?.id)
    }

    @Test fun `terminal booking retains payment history but cannot prepare`() = runTest(main.dispatcher) {
        booking.status = BookingStatus.CANCELLED
        payment.rows = listOf(row(status = SandboxPaymentStatus.CANCELLED))
        val vm = model()
        runCurrent()
        assertTrue(vm.state.value.loaded)
        assertEquals(1, vm.state.value.attempts.size)
        assertFalse(vm.state.value.canPrepare)
        vm.prepare(); runCurrent()
        assertTrue(payment.creates.isEmpty())
    }

    @Test fun `duplicate prepare blocked and checkout consumed exactly once by explicit action`() = runTest(main.dispatcher) {
        val vm = model()
        runCurrent()
        payment.prepareHold = CompletableDeferred()
        vm.prepare(); vm.prepare(); runCurrent()
        assertEquals(listOf("owner-a" to bookingId), payment.creates)
        assertTrue(vm.state.value.busy)
        assertNull(vm.takeCheckout())
        payment.prepareHold!!.complete(Unit)
        runCurrent()
        assertTrue(vm.state.value.checkoutAvailable)
        assertEquals(checkout.url, vm.takeCheckout()?.url)
        assertNull(vm.takeCheckout())
        assertFalse(vm.state.value.checkoutAvailable)
        assertEquals(BookingStatus.PENDING_PAYMENT, vm.state.value.record?.receipt?.status)
    }

    @Test fun `expired transient checkout capability requires explicit prepare again`() = runTest(main.dispatcher) {
        val vm = model(); runCurrent()
        vm.prepare(); runCurrent()
        elapsed = SandboxPaymentViewModel.LEASE_MILLIS + 1
        assertNull(vm.takeCheckout())
        assertFalse(vm.state.value.checkoutAvailable)
        assertEquals(1, payment.creates.size)
        assertTrue(vm.state.value.canPrepare)
        vm.prepare(); runCurrent()
        assertEquals(2, payment.creates.size)
        assertEquals(paymentId, vm.state.value.pending?.id)
        assertTrue(vm.state.value.checkoutAvailable)
    }

    @Test fun `uncertain create reloads durable unknown attempt and never automatically creates again`() = runTest(main.dispatcher) {
        val vm = model(); runCurrent()
        payment.prepareError = SandboxPaymentError.CHECKOUT_UNCERTAIN
        vm.prepare(); runCurrent()
        assertFalse(vm.state.value.loaded)
        assertFalse(vm.state.value.checkoutAvailable)
        payment.rows = listOf(row(checkoutState = CheckoutState.UNKNOWN))
        payment.providerFound = false
        elapsed = 30000L
        vm.tick(); runCurrent()
        assertEquals(CheckoutState.UNKNOWN, vm.state.value.pending?.checkoutState)
        assertFalse(vm.state.value.canPrepare)
        vm.prepare(); runCurrent()
        assertEquals(1, payment.creates.size)
    }

    @Test fun `unselected provider status is pending and backs off without mutation`() = runTest(main.dispatcher) {
        payment.rows = listOf(row())
        payment.providerFound = false
        val vm = model(); runCurrent()
        assertEquals(SandboxPaymentStatus.PENDING, vm.state.value.pending?.status)
        assertTrue(vm.state.value.loaded)
        assertEquals(1, payment.verifications.size)
        elapsed = 15000L; vm.tick(); runCurrent()
        assertEquals(1, payment.verifications.size)
        elapsed = 30000L; vm.tick(); runCurrent()
        assertEquals(2, payment.verifications.size)
        elapsed = 60000L; vm.tick(); runCurrent()
        assertEquals(2, payment.verifications.size)
        assertTrue(payment.creates.isEmpty())
    }

    @Test fun `late successful payment is review not confirmed booking`() = runTest(main.dispatcher) {
        booking.status = BookingStatus.EXPIRED
        payment.rows = listOf(row(status = SandboxPaymentStatus.SUCCEEDED, review = true))
        val vm = model(); runCurrent()
        assertTrue(vm.state.value.needsReview)
        assertEquals(SandboxPaymentStatus.SUCCEEDED, vm.state.value.attempts.single().status)
        assertEquals(BookingStatus.EXPIRED, vm.state.value.record?.receipt?.status)
        assertFalse(vm.state.value.canPrepare)
    }

    @Test fun `verified status rereads booking rather than inferring confirmation`() = runTest(main.dispatcher) {
        payment.rows = listOf(row())
        payment.onVerify = {
            booking.status = BookingStatus.CONFIRMED
            payment.rows = listOf(row(status = SandboxPaymentStatus.SUCCEEDED))
        }
        val vm = model(); runCurrent()
        assertEquals(2, booking.reads)
        assertEquals(BookingStatus.CONFIRMED, vm.state.value.record?.receipt?.status)
        assertEquals(SandboxPaymentStatus.SUCCEEDED, vm.state.value.attempts.single().status)
        assertFalse(vm.state.value.canPrepare)
    }

    @Test fun `account switch discards in flight create and private data`() = runTest(main.dispatcher) {
        val vm = model(); runCurrent()
        payment.prepareHold = CompletableDeferred()
        vm.prepare(); runCurrent()
        authState.value = AuthenticationState.Authenticated("owner-b")
        runCurrent()
        payment.prepareHold!!.complete(Unit)
        runCurrent()
        assertTrue(vm.state.value.sessionChanged)
        assertNull(vm.state.value.owner)
        assertNull(vm.state.value.record)
        assertTrue(vm.state.value.attempts.isEmpty())
        assertNull(vm.takeCheckout())
        assertEquals(listOf("owner-a" to bookingId), payment.creates)
    }

    @Test fun `background during prepare never restores a checkout capability after resume`() = runTest(main.dispatcher) {
        val vm = model(); runCurrent()
        payment.prepareHold = CompletableDeferred()
        vm.prepare(); runCurrent()
        vm.foregroundStopped()
        vm.foregroundStarted()
        payment.prepareHold!!.complete(Unit)
        runCurrent()
        assertNotNull(vm.state.value.pending)
        assertFalse(vm.state.value.checkoutAvailable)
        assertNull(vm.takeCheckout())
        assertEquals(1, payment.creates.size)
    }

    @Test fun `foreground stop cancels reads and resume refreshes provider status`() = runTest(main.dispatcher) {
        payment.rows = listOf(row())
        val vm = model(); runCurrent()
        payment.listHold = CompletableDeferred()
        vm.refresh(); runCurrent()
        assertTrue(vm.state.value.busy)
        vm.foregroundStopped()
        payment.listHold!!.complete(Unit)
        runCurrent()
        val before = payment.lists
        elapsed = 100000L
        vm.tick(); runCurrent()
        assertEquals(before, payment.lists)
        assertFalse(vm.state.value.busy)
        payment.listHold = null
        booking.status = BookingStatus.CONFIRMED
        payment.rows = listOf(row(status = SandboxPaymentStatus.SUCCEEDED))
        vm.foregroundStarted(); runCurrent()
        assertEquals(BookingStatus.CONFIRMED, vm.state.value.record?.receipt?.status)
        assertNull(vm.takeCheckout())
    }

    @Test fun `amount mismatch blocks checkout and direct prepare from stale data`() = runTest(main.dispatcher) {
        val vm = model(); runCurrent()
        payment.prepared = PreparedSandboxPayment(row(amount = 1), checkout)
        vm.prepare(); runCurrent()
        assertFalse(vm.state.value.loaded)
        assertFalse(vm.state.value.canPrepare)
        assertNull(vm.takeCheckout())
        vm.refresh(); runCurrent()
        assertFalse(vm.state.value.canPrepare)
        assertEquals(SandboxPaymentError.PROVIDER_MISMATCH.message, vm.state.value.refreshError)
    }

    @Test fun `selected historical attempt can be reconciled without initiating another payment`() = runTest(main.dispatcher) {
        payment.rows = listOf(row(status = SandboxPaymentStatus.FAILED, id = secondId),
            row(status = SandboxPaymentStatus.CANCELLED))
        val vm = model(); runCurrent()
        assertTrue(payment.verifications.isEmpty())
        vm.refresh(paymentId); runCurrent()
        assertEquals(listOf(paymentId), payment.verifications)
        assertTrue(payment.creates.isEmpty())
    }
}
