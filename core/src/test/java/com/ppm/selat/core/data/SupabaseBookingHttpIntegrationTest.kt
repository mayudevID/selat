package com.ppm.selat.core.data

import com.ppm.selat.core.data.source.remote.supabase.SupabaseClientSettings
import com.ppm.selat.core.domain.model.*
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

/** Opt-in JVM integration: actual Auth-issued JWTs, production HTTP transport,
 * repository and disposable Supabase. Does not require an Android emulator. */
class SupabaseBookingHttpIntegrationTest {
    private fun env(name: String): String = requireNotNull(System.getenv(name)) { "Missing fixture configuration: $name" }

    @Test fun `actual authenticated booking lifecycle contract`() = runTest {
        assumeTrue("Disposable backend integration is opt-in", System.getenv("SELAT_BOOKING_CONTRACT_TEST") == "1")
        val url = env("SELAT_CONTRACT_URL")
        require(java.net.URI(url).let { it.scheme == "http" && it.host in setOf("localhost", "127.0.0.1", "::1") })
        val key = env("SELAT_CONTRACT_KEY")
        val owner = env("SELAT_CONTRACT_OWNER_A")
        val other = env("SELAT_CONTRACT_OWNER_B")
        val http = OkHttpClient()
        val settings = SupabaseClientSettings(url, key, true)
        fun repo(user: String, token: String) = SupabaseBookingRepository(SupabaseBookingRpcTransport(
            { BookingSessionCredentials(user, token) }, { user }, settings, http))
        val first = repo(owner, env("SELAT_CONTRACT_TOKEN_A"))
        val second = repo(other, env("SELAT_CONTRACT_TOKEN_B"))
        val car = env("SELAT_CONTRACT_CAR")
        val location = env("SELAT_CONTRACT_LOCATION")
        val pickup = Instant.now().truncatedTo(ChronoUnit.SECONDS).plus(10, ChronoUnit.DAYS)
        val period = RentalPeriod(car, location, pickup, pickup.plus(25, ChronoUnit.HOURS))
        try {
            assertEquals(location, success(first.locations(owner, car)).single().id)
            assertEquals(1L, success(first.availability(owner, period)).unitCount)
            val quote = success(first.quote(owner, period))
            assertEquals(2, quote.days)
            assertEquals(900000L, quote.total)
            val attempt = BookingAttempt(period, quote.total, UUID.randomUUID().toString())
            val receipt = success(first.create(owner, attempt))
            assertEquals(BookingStatus.PENDING_PAYMENT, receipt.status)
            assertEquals(receipt.id, success(first.create(owner, attempt)).id)
            assertFalse(success(first.availability(owner, period)).available)
            assertEquals(receipt.id, success(first.history(owner, 20, 0)).single().receipt.id)
            assertEquals(receipt.id, success(first.detail(owner, receipt.id)).receipt.id)
            val lifecycle = success(first.lifecycle(owner, listOf(receipt.id)))
            assertEquals(BookingStatus.PENDING_PAYMENT, lifecycle.bookings.single().status)
            assertNotNull(lifecycle.bookings.single().expiresAt)
            assertTrue(lifecycle.evaluatedAt.isAfter(receipt.createdAt.minusSeconds(1)))
            assertEquals(BookingResult.Failure(BookingError.BOOKING_NOT_FOUND), second.detail(other, receipt.id))
            assertEquals(BookingResult.Failure(BookingError.BOOKING_NOT_FOUND), second.lifecycle(other, listOf(receipt.id)))
            assertEquals(BookingResult.Failure(BookingError.BOOKING_NOT_FOUND), second.cancel(other, receipt.id))
            assertEquals(BookingResult.Failure(BookingError.AUTHENTICATION_REQUIRED), first.history(other, 20, 0))
            assertEquals(BookingStatus.CANCELLED, success(first.cancel(owner, receipt.id)).status)
            assertEquals(BookingStatus.CANCELLED, success(first.lifecycle(owner, listOf(receipt.id))).bookings.single().status)
            assertTrue(success(second.availability(other, period)).available)
            assertEquals(BookingStatus.PENDING_PAYMENT, success(second.create(other,
                BookingAttempt(period, quote.total, UUID.randomUUID().toString()))).status)
        } finally {
            http.dispatcher.executorService.shutdown()
            http.connectionPool.evictAll()
        }
    }

    private fun <T> success(result: BookingResult<T>): T = when (result) {
        is BookingResult.Success -> result.value
        is BookingResult.Failure -> throw AssertionError("Expected RPC success; received ${result.error.name}")
    }
}
