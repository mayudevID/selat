package com.ppm.selat.core.data

import com.ppm.selat.core.domain.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.time.Instant

class SupabaseSandboxPaymentRepositoryTest {
    private val booking = "56000000-0000-4000-8000-000000000001"
    private val payment = "57000000-0000-4000-8000-000000000001"
    private val foreign = "57000000-0000-4000-8000-000000000002"
    private val checkout = "https://app.sandbox.midtrans.com/snap/v3/redirection/fixture-token"
    private val row = """{"payment_id":"$payment","booking_id":"$booking","amount":"9000000000",
        "currency":"IDR","status":"pending","booking_status":"pending_payment","checkout_state":"ready",
        "expires_at":"2027-01-01T07:10:00+07:00","booking_expires_at":"2027-01-01T00:15:00Z",
        "paid_at":null,"verified_at":null,"review_required":false,"review_reason":null}"""
    private fun createJson(value: String = row) = """{"ok":true,"payment":$value}"""
    private fun listJson(value: String = row) = """{"ok":true,"payments":[$value]}"""
    private fun verifyJson(value: String = row, found: Boolean = true) =
        """{"ok":true,"payment":$value,"provider_found":$found}"""
    private fun withUrl(value: String) = row.dropLast(1) + ""","checkout_url":"$value"}"""

    private class Fake : PaymentEdgeTransport {
        var result = BookingRpcResponse(200, "{}")
        var error: Exception? = null
        var owner = ""
        var route: PaymentEdgeRoute? = null
        var body: JsonObject? = null
        var calls = 0
        override suspend fun callFunction(owner: String, route: PaymentEdgeRoute, parameters: JsonObject): BookingRpcResponse {
            this.owner = owner; this.route = route; body = parameters; calls++
            error?.let { throw it }
            return result
        }
    }

    @Test fun `prepare sends only booking identity and preserves exact long amount`() = runTest {
        val fake = Fake().apply { result = BookingRpcResponse(200, createJson(withUrl(checkout))) }
        val value = (SupabaseSandboxPaymentRepository(fake).prepare("owner", booking) as SandboxPaymentResult.Success).value
        assertEquals(PaymentEdgeRoute.CREATE, fake.route)
        assertEquals("owner", fake.owner)
        assertEquals("""{"booking_id":"$booking"}""", fake.body.toString())
        assertEquals(9000000000L, value.attempt.amount)
        assertEquals(Instant.parse("2027-01-01T00:10:00Z"), value.attempt.expiresAt)
        assertEquals(checkout, value.checkout?.url)
        assertFalse(value.toString().contains("fixture-token"))
    }

    @Test fun `checkout only accepts exact sandbox HTTPS URL and live pending response`() = runTest {
        val fake = Fake()
        val repo = SupabaseSandboxPaymentRepository(fake)
        for (url in listOf("http://app.sandbox.midtrans.com/snap/v3/redirection/token",
            "https://app.midtrans.com/snap/v3/redirection/token",
            "https://app.sandbox.midtrans.com.evil.test/snap/v3/redirection/token",
            "https://app.sandbox.midtrans.com@evil.test/snap/v3/redirection/token",
            "$checkout?x=1", "$checkout#fragment", "$checkout/extra",
            "https://app.sandbox.midtrans.com:443/snap/v3/redirection/token")) {
            fake.result = BookingRpcResponse(200, createJson(withUrl(url)))
            assertEquals(SandboxPaymentResult.Failure(SandboxPaymentError.INVALID_RESPONSE), repo.prepare("owner", booking))
        }
        fake.result = BookingRpcResponse(200, createJson(withUrl(checkout).replace("pending_payment", "expired")))
        assertEquals(SandboxPaymentResult.Failure(SandboxPaymentError.INVALID_RESPONSE), repo.prepare("owner", booking))
    }

    @Test fun `creating and unknown are not equivalent to a checkout capability`() = runTest {
        val fake = Fake()
        val repo = SupabaseSandboxPaymentRepository(fake)
        for (status in listOf("creating", "unknown")) {
            fake.result = BookingRpcResponse(200, createJson(row.replace("ready", status)))
            val value = (repo.prepare("owner", booking) as SandboxPaymentResult.Success).value
            assertNull(value.checkout)
            assertEquals(CheckoutState.parse(status), value.attempt.checkoutState)
            assertEquals(SandboxPaymentStatus.PENDING, value.attempt.status)
        }
    }

    @Test fun `list and verify use only owner scoped status payloads`() = runTest {
        val fake = Fake().apply { result = BookingRpcResponse(200, listJson()) }
        val repo = SupabaseSandboxPaymentRepository(fake)
        val attempts = (repo.list("owner", booking) as SandboxPaymentResult.Success).value
        assertEquals(payment, attempts.single().id)
        assertEquals(PaymentEdgeRoute.STATUS, fake.route)
        assertEquals("""{"booking_id":"$booking"}""", fake.body.toString())
        fake.result = BookingRpcResponse(200, verifyJson(found = false))
        val verified = (repo.verify("owner", booking, payment) as SandboxPaymentResult.Success).value
        assertFalse(verified.providerFound)
        assertEquals(SandboxPaymentStatus.PENDING, verified.attempt.status)
        assertEquals("""{"booking_id":"$booking","payment_id":"$payment"}""", fake.body.toString())
    }

    @Test fun `late settlement preserves distinct payment and booking statuses and review flag`() = runTest {
        val late = row.replace("\"status\":\"pending\"", "\"status\":\"succeeded\"")
            .replace("pending_payment", "expired")
            .replace("\"paid_at\":null", "\"paid_at\":\"2027-01-01T00:16:00Z\"")
            .replace("\"review_required\":false", "\"review_required\":true")
            .replace("\"review_reason\":null", "\"review_reason\":\"BOOKING_NO_LONGER_PAYABLE\"")
        val fake = Fake().apply { result = BookingRpcResponse(200, verifyJson(late)) }
        val result = (SupabaseSandboxPaymentRepository(fake).verify("owner", booking, payment) as SandboxPaymentResult.Success).value.attempt
        assertEquals(SandboxPaymentStatus.SUCCEEDED, result.status)
        assertEquals(BookingStatus.EXPIRED, result.bookingStatus)
        assertTrue(result.reviewRequired)
    }

    @Test fun `invalid amounts and missing paid timestamp fail closed`() = runTest {
        val fake = Fake()
        val repo = SupabaseSandboxPaymentRepository(fake)
        for (value in listOf("0", "-1", "9007199254740992", "900000.00", "9e9")) {
            fake.result = BookingRpcResponse(200, createJson(row.replace("9000000000", value)))
            assertEquals(SandboxPaymentResult.Failure(SandboxPaymentError.INVALID_RESPONSE), repo.prepare("owner", booking))
        }
        fake.result = BookingRpcResponse(200, verifyJson(row.replace("\"status\":\"pending\"", "\"status\":\"succeeded\"")))
        assertEquals(SandboxPaymentResult.Failure(SandboxPaymentError.INVALID_RESPONSE), repo.verify("owner", booking, payment))
    }

    @Test fun `reject wrong identities duplicate attempts and capability in status response`() = runTest {
        val fake = Fake()
        val repo = SupabaseSandboxPaymentRepository(fake)
        fake.result = BookingRpcResponse(200, listJson(row.replace(booking, foreign)))
        assertEquals(SandboxPaymentResult.Failure(SandboxPaymentError.INVALID_RESPONSE), repo.list("owner", booking))
        fake.result = BookingRpcResponse(200, listJson("$row,$row"))
        assertEquals(SandboxPaymentResult.Failure(SandboxPaymentError.INVALID_RESPONSE), repo.list("owner", booking))
        fake.result = BookingRpcResponse(200, verifyJson(row.replace(payment, foreign)))
        assertEquals(SandboxPaymentResult.Failure(SandboxPaymentError.INVALID_RESPONSE), repo.verify("owner", booking, payment))
        fake.result = BookingRpcResponse(200, verifyJson(withUrl(checkout)))
        assertEquals(SandboxPaymentResult.Failure(SandboxPaymentError.INVALID_RESPONSE), repo.verify("owner", booking, payment))
        assertEquals(SandboxPaymentResult.Failure(SandboxPaymentError.INVALID_ID), repo.verify("owner", booking, "bad-id"))
        assertEquals(4, fake.calls)
    }

    @Test fun `typed backend errors and HTTP errors never expose raw details`() = runTest {
        val fake = Fake()
        val repo = SupabaseSandboxPaymentRepository(fake)
        for (error in listOf(SandboxPaymentError.INSUFFICIENT_HOLD_TIME, SandboxPaymentError.CHECKOUT_UNCERTAIN,
            SandboxPaymentError.PAYMENT_REVIEW_REQUIRED, SandboxPaymentError.PROVIDER_MISMATCH,
            SandboxPaymentError.SANDBOX_NOT_CONFIGURED)) {
            fake.result = BookingRpcResponse(409, """{"ok":false,"code":"${error.name}","message":"private"}""")
            assertEquals(SandboxPaymentResult.Failure(error), repo.prepare("owner", booking))
        }
        fake.result = BookingRpcResponse(401, "{}")
        assertEquals(SandboxPaymentResult.Failure(SandboxPaymentError.AUTHENTICATION_REQUIRED), repo.list("owner", booking))
        fake.result = BookingRpcResponse(503, "unavailable")
        assertEquals(SandboxPaymentResult.Failure(SandboxPaymentError.UPSTREAM_UNAVAILABLE), repo.list("owner", booking))
    }

    @Test fun `network timeout auth transport and cancellation propagate safely`() = runTest {
        val fake = Fake()
        val repo = SupabaseSandboxPaymentRepository(fake)
        fake.error = IOException("private")
        assertEquals(SandboxPaymentResult.Failure(SandboxPaymentError.NETWORK), repo.prepare("owner", booking))
        fake.error = SocketTimeoutException("private")
        assertEquals(SandboxPaymentResult.Failure(SandboxPaymentError.TIMEOUT), repo.prepare("owner", booking))
        fake.error = BookingRpcFailure(BookingError.AUTHENTICATION_REQUIRED)
        assertEquals(SandboxPaymentResult.Failure(SandboxPaymentError.AUTHENTICATION_REQUIRED), repo.prepare("owner", booking))
        fake.error = CancellationException()
        try { repo.prepare("owner", booking); fail("Cancellation must propagate") }
        catch (_: CancellationException) { }
    }

    @Test fun `malformed success or unrecognized status cannot create an optimistic result`() = runTest {
        val fake = Fake()
        val repo = SupabaseSandboxPaymentRepository(fake)
        for (value in listOf("{}", """{"ok":true}""", createJson(row.replace("pending\"", "bogus\"")))) {
            fake.result = BookingRpcResponse(200, value)
            assertEquals(SandboxPaymentResult.Failure(SandboxPaymentError.INVALID_RESPONSE), repo.prepare("owner", booking))
        }
    }
}
