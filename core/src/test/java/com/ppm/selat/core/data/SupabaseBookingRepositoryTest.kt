package com.ppm.selat.core.data

import com.ppm.selat.core.domain.model.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.time.Instant

class SupabaseBookingRepositoryTest {
    private val car = "30000000-0000-4000-8000-000000000001"
    private val location = "20000000-0000-4000-8000-000000000001"
    private val bookingId = "60000000-0000-4000-8000-000000000001"
    private val period = RentalPeriod(car, location, Instant.parse("2027-01-20T02:00:00Z"),
        Instant.parse("2027-01-21T03:00:00Z"))
    private val periodJson = """"car_id":"$car","rental_location_id":"$location","pickup_at":"2027-01-20T09:00:00+07:00","return_at":"2027-01-21T10:00:00+07:00""""
    private val receiptJson = """{"booking_id":"$bookingId","booking_number":"SLT-2701-00000001",$periodJson,
        "rental_days":2,"daily_rate_snapshot":3000000000,"total_amount":6000000000,"currency":"IDR",
        "status":"pending_payment","expires_at":"2027-01-01T00:15:00Z","created_at":"2027-01-01T00:00:00Z"}"""
    private fun envelope(replayed: Boolean = false) = """{"ok":true,"replayed":$replayed,"booking":$receiptJson}"""
    private val recordJson = receiptJson.dropLast(1) + ""","car_name":"Avanza","manufacturer_name":"Toyota",
        "location_name":"Jakarta","location_address":"Alamat","location_city":"Jakarta",
        "location_timezone":"Asia/Jakarta","primary_image_reference":null}"""

    private class Fake : BookingRpcTransport {
        var result = BookingRpcResponse(200, "[]")
        var failure: Exception? = null
        var owner = ""
        var name = ""
        var params: JsonObject? = null
        var calls = 0
        override suspend fun call(owner: String, name: String, parameters: JsonObject): BookingRpcResponse {
            this.owner = owner; this.name = name; this.params = parameters; calls++
            failure?.let { throw it }
            return result
        }
    }

    @Test fun `locations return public location and validated timezone`() = runTest {
        val fake = Fake().apply { result = BookingRpcResponse(200,
            """[{"location_id":"$location","name":"Jakarta","address":"Alamat","city":"Jakarta","timezone":"Asia/Jakarta"}]""") }
        val result = SupabaseBookingRepository(fake).locations("owner", car)
        assertTrue(result is BookingResult.Success)
        assertEquals(location, (result as BookingResult.Success).value.single().id)
        assertEquals("get_eligible_rental_locations", fake.name)
        assertEquals(setOf("p_car_id"), fake.params!!.keys)
    }

    @Test fun `availability and quote use instants and authoritative long amounts`() = runTest {
        val fake = Fake()
        val repo = SupabaseBookingRepository(fake)
        fake.result = BookingRpcResponse(200, """[{$periodJson,"is_available":true,"available_unit_count":2,"evaluated_at":"2027-01-01T00:00:00Z"}]""")
        val available = repo.availability("owner", period) as BookingResult.Success
        assertEquals(2L, available.value.unitCount)
        assertEquals("check_vehicle_availability", fake.name)
        assertEquals(period.pickup.toString(), fake.params!!["p_pickup_at"]!!.jsonPrimitive.content)
        fake.result = BookingRpcResponse(200, """[{$periodJson,"rental_days":2,"daily_rate":3000000000,
          "rental_amount":6000000000,"additional_amount":0,"discount_amount":0,"total_amount":6000000000,
          "currency":"IDR","is_available":true,"evaluated_at":"2027-01-01T00:00:00Z","location_timezone":"Asia/Jakarta"}]""")
        val quote = repo.quote("owner", period) as BookingResult.Success
        assertEquals(6000000000L, quote.value.total)
        assertEquals(2, quote.value.days)
        assertEquals("get_booking_quote", fake.name)
    }

    @Test fun `create uses same key and expected quote without client owner or status fields`() = runTest {
        val fake = Fake().apply { result = BookingRpcResponse(200, envelope()) }
        val repo = SupabaseBookingRepository(fake)
        val attempt = BookingAttempt(period, 6000000000L, "same-key")
        val created = repo.create("owner", attempt) as BookingResult.Success
        val firstParams = fake.params
        assertEquals(bookingId, created.value.id)
        assertEquals(BookingStatus.PENDING_PAYMENT, created.value.status)
        assertEquals("owner", fake.owner)
        assertEquals("create_booking", fake.name)
        assertEquals(setOf("p_car_id","p_rental_location_id","p_pickup_at","p_return_at",
            "p_idempotency_key","p_expected_total_amount"), firstParams!!.keys)
        fake.result = BookingRpcResponse(200, envelope(true))
        val replay = repo.create("owner", attempt) as BookingResult.Success
        assertTrue(replay.value.replayed)
        assertEquals(created.value.id, replay.value.id)
        assertEquals(firstParams, fake.params)
    }

    @Test fun `business failures with HTTP success retain typed errors`() = runTest {
        val fake = Fake()
        val repo = SupabaseBookingRepository(fake)
        for (error in listOf(BookingError.PRICE_CHANGED, BookingError.NO_AVAILABLE_UNIT,
            BookingError.BOOKING_CONTENTION, BookingError.IDEMPOTENCY_CONFLICT)) {
            fake.result = BookingRpcResponse(200, """{"ok":false,"code":"${error.name}"}""")
            assertEquals(BookingResult.Failure(error), repo.create("owner", BookingAttempt(period, 10, "key")))
        }
    }

    @Test fun `history detail and cancel decode owner visible data and enforce identifier`() = runTest {
        val fake = Fake().apply { result = BookingRpcResponse(200, "[$recordJson]") }
        val repo = SupabaseBookingRepository(fake)
        val history = repo.history("owner", 20, 40) as BookingResult.Success
        assertEquals("Avanza", history.value.single().carName)
        assertEquals("40", fake.params!!["p_offset"]!!.jsonPrimitive.content)
        assertEquals(bookingId, (repo.detail("owner", bookingId) as BookingResult.Success).value.receipt.id)
        assertEquals(BookingResult.Failure(BookingError.BOOKING_NOT_FOUND), repo.detail("owner", "invalid"))
        fake.result = BookingRpcResponse(200, envelope().replace("pending_payment", "cancelled"))
        val cancelled = repo.cancel("owner", bookingId) as BookingResult.Success
        assertEquals(BookingStatus.CANCELLED, cancelled.value.status)
        assertEquals("cancel_booking", fake.name)
    }

    @Test fun `HTTP errors and malformed payloads do not expose server detail`() = runTest {
        val fake = Fake()
        val repo = SupabaseBookingRepository(fake)
        fake.result = BookingRpcResponse(400, """{"code":"P6A14","message":"private"}""")
        assertEquals(BookingResult.Failure(BookingError.BOOKING_NOT_FOUND), repo.detail("owner", bookingId))
        fake.result = BookingRpcResponse(401, "{}")
        assertEquals(BookingResult.Failure(BookingError.AUTHENTICATION_REQUIRED), repo.history("owner", 20, 0))
        fake.result = BookingRpcResponse(200, """{"ok":true}""")
        assertEquals(BookingResult.Failure(BookingError.INVALID_RESPONSE), repo.create("owner", BookingAttempt(period, 10, "key")))
        fake.failure = IOException("private")
        assertEquals(BookingResult.Failure(BookingError.NETWORK), repo.history("owner", 20, 0))
        fake.failure = SocketTimeoutException("private")
        assertEquals(BookingResult.Failure(BookingError.TIMEOUT), repo.history("owner", 20, 0))
        fake.failure = CancellationException()
        try { repo.history("owner", 20, 0); fail("Cancellation must propagate") }
        catch (_: CancellationException) { }
    }

    @Test fun `lifecycle maps server clock and persisted status and sends unique IDs`() = runTest {
        val fake = Fake().apply { result = BookingRpcResponse(200,
            """{"evaluated_at":"2027-01-01T00:16:00Z","bookings":[{"booking_id":"$bookingId",
              "status":"pending_payment","expires_at":"2027-01-01T00:15:00Z"}]}""") }
        val repo = SupabaseBookingRepository(fake)
        val result = repo.lifecycle("owner", listOf(bookingId, bookingId)) as BookingResult.Success
        assertEquals(Instant.parse("2027-01-01T00:16:00Z"), result.value.evaluatedAt)
        assertEquals(BookingStatus.PENDING_PAYMENT, result.value.bookings.single().status)
        assertEquals("get_booking_lifecycle", fake.name)
        assertEquals("""{"p_booking_ids":["$bookingId"]}""", fake.params.toString())
    }

    @Test fun `lifecycle rejects invalid batch and missing or unexpected ownership results`() = runTest {
        val fake = Fake()
        val repo = SupabaseBookingRepository(fake)
        assertEquals(BookingResult.Failure(BookingError.INVALID_LIFECYCLE_REQUEST),
            repo.lifecycle("owner", emptyList()))
        assertEquals(BookingResult.Failure(BookingError.INVALID_LIFECYCLE_REQUEST),
            repo.lifecycle("owner", listOf("bad-id")))
        assertEquals(0, fake.calls)
        fake.result = BookingRpcResponse(200, """{"evaluated_at":"2027-01-01T00:16:00Z","bookings":[]}""")
        assertEquals(BookingResult.Failure(BookingError.BOOKING_NOT_FOUND),
            repo.lifecycle("owner", listOf(bookingId)))
        fake.result = BookingRpcResponse(200, """{"evaluated_at":"2027-01-01T00:16:00Z","bookings":[
            {"booking_id":"$car","status":"expired","expires_at":null}]}""")
        assertEquals(BookingResult.Failure(BookingError.INVALID_RESPONSE),
            repo.lifecycle("owner", listOf(bookingId)))
        fake.result = BookingRpcResponse(400, """{"code":"P6C01","message":"INVALID_LIFECYCLE_REQUEST"}""")
        assertEquals(BookingResult.Failure(BookingError.INVALID_LIFECYCLE_REQUEST),
            repo.lifecycle("owner", listOf(bookingId)))
    }
}
