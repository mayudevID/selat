package com.ppm.selat.core.data

import com.ppm.selat.core.domain.model.*
import com.ppm.selat.core.domain.repository.IBookingRepository
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*
import java.io.IOException
import java.io.InterruptedIOException
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId

internal class SupabaseBookingRepository(private val rpc: BookingRpcTransport) : IBookingRepository {
    private fun periodParams(period: RentalPeriod) = buildJsonObject {
        put("p_car_id", period.carId)
        put("p_rental_location_id", period.locationId)
        put("p_pickup_at", period.pickup.toString())
        put("p_return_at", period.returned.toString())
    }
    private fun idParams(name: String, id: String) = buildJsonObject { put(name, id) }

    override suspend fun locations(owner: String, carId: String) =
        read(owner, "get_eligible_rental_locations", idParams("p_car_id", carId)) { result ->
            result.jsonArray.map { item ->
                val row = item.jsonObject
                BookingLocation(row.id("location_id"), row.string("name"), row.string("address"),
                    row.string("city"), row.string("timezone").also { ZoneId.of(it) })
            }
        }

    override suspend fun availability(owner: String, period: RentalPeriod) =
        read(owner, "check_vehicle_availability", periodParams(period)) {
            val row = it.one()
            require(row.period() == period)
            val count = row.number("available_unit_count")
            BookingAvailability(row.flag("is_available").also { require(it == (count > 0)) },
                count, row.instant("evaluated_at"))
        }

    override suspend fun quote(owner: String, period: RentalPeriod) =
        read(owner, "get_booking_quote", periodParams(period)) {
            val row = it.one()
            require(row.period() == period)
            BookingQuote(period, row.days(), row.number("daily_rate"), row.number("rental_amount"),
                row.number("additional_amount"), row.number("discount_amount"), row.number("total_amount"),
                row.currency(), row.flag("is_available"), row.instant("evaluated_at"),
                row.string("location_timezone").also { ZoneId.of(it) }).also { quote ->
                require(Math.multiplyExact(quote.dailyRate, quote.days.toLong()) == quote.rentalAmount)
                require(Math.subtractExact(Math.addExact(quote.rentalAmount, quote.additionalAmount),
                    quote.discountAmount) == quote.total)
            }
        }

    override suspend fun create(owner: String, attempt: BookingAttempt) =
        mutation(owner, "create_booking", buildJsonObject {
            periodParams(attempt.period).forEach { (k, v) -> put(k, v) }
            put("p_idempotency_key", attempt.key)
            put("p_expected_total_amount", attempt.expectedTotal)
        }) { receipt ->
            require(receipt.period == attempt.period && receipt.total == attempt.expectedTotal)
        }

    override suspend fun history(owner: String, limit: Int, offset: Int): BookingResult<List<BookingRecord>> {
        if (limit !in 1..50 || offset !in 0..1000) return BookingResult.Failure(BookingError.INVALID_PAGINATION)
        return read(owner, "get_my_bookings", buildJsonObject {
            put("p_limit", limit)
            put("p_offset", offset)
        }) { it.jsonArray.map { row -> row.jsonObject.record() } }
    }

    override suspend fun detail(owner: String, id: String): BookingResult<BookingRecord> {
        if (!isBookingUuid(id)) return BookingResult.Failure(BookingError.BOOKING_NOT_FOUND)
        return read(owner, "get_booking_details", idParams("p_booking_id", id)) {
            it.one().record().also { row -> require(row.receipt.id == id) }
        }
    }

    override suspend fun cancel(owner: String, id: String): BookingResult<BookingReceipt> {
        if (!isBookingUuid(id)) return BookingResult.Failure(BookingError.BOOKING_NOT_FOUND)
        return mutation(owner, "cancel_booking", idParams("p_booking_id", id)) { require(it.id == id) }
    }

    override suspend fun lifecycle(owner: String, ids: List<String>): BookingResult<BookingLifecycleSnapshot> {
        val unique = ids.distinct()
        if (unique.size !in 1..1020 || unique.any { !isBookingUuid(it) }) {
            return BookingResult.Failure(BookingError.INVALID_LIFECYCLE_REQUEST)
        }
        return read(owner, "get_booking_lifecycle", buildJsonObject {
            put("p_booking_ids", JsonArray(unique.map { JsonPrimitive(it) }))
        }) {
            val root = it.jsonObject
            val entries = root.getValue("bookings").jsonArray.map { item ->
                val row = item.jsonObject
                BookingLifecycleEntry(row.id("booking_id"), BookingStatus.parse(row.string("status")),
                    row.optional("expires_at")?.let { timestamp -> OffsetDateTime.parse(timestamp).toInstant() })
            }
            // Partial data cannot silently overwrite a view of an owned booking.
            // The server deliberately omits foreign/missing IDs.
            val requested = unique.toSet()
            require(entries.all { it.id in requested } && entries.map { it.id }.distinct().size == entries.size)
            if (entries.size != requested.size) throw BookingRpcFailure(BookingError.BOOKING_NOT_FOUND)
            BookingLifecycleSnapshot(root.instant("evaluated_at"), entries)
        }
    }

    private suspend fun mutation(owner: String, name: String, params: JsonObject,
                                 validate: (BookingReceipt) -> Unit): BookingResult<BookingReceipt> =
        read(owner, name, params) {
            val envelope = it.jsonObject
            if (!envelope.flag("ok")) throw BookingRpcFailure(BookingError.fromCode(envelope.optional("code")))
            envelope.getValue("booking").jsonObject.receipt(envelope.flag("replayed")).also(validate)
        }

    private suspend fun <T> read(owner: String, name: String, params: JsonObject,
                                 decode: (JsonElement) -> T): BookingResult<T> = try {
        val response = rpc.call(owner, name, params)
        if (response.status !in 200..299) {
            val code = runCatching { Json.parseToJsonElement(response.body).jsonObject.optional("code") }.getOrNull()
            throw BookingRpcFailure(when {
                code?.startsWith("P6A") == true || code == "P6C01" -> BookingError.fromCode(code)
                response.status == 401 || response.status == 403 -> BookingError.AUTHENTICATION_REQUIRED
                response.status == 408 || response.status == 504 -> BookingError.TIMEOUT
                else -> BookingError.BOOKING_INTERNAL_ERROR
            })
        }
        BookingResult.Success(decode(Json.parseToJsonElement(response.body)))
    } catch (e: CancellationException) {
        throw e
    } catch (e: BookingRpcFailure) {
        BookingResult.Failure(e.error)
    } catch (e: InterruptedIOException) {
        BookingResult.Failure(BookingError.TIMEOUT)
    } catch (e: IOException) {
        BookingResult.Failure(BookingError.NETWORK)
    } catch (e: Exception) {
        BookingResult.Failure(BookingError.INVALID_RESPONSE)
    }

    private fun JsonElement.one() = jsonArray.single().jsonObject
    private fun JsonObject.optional(key: String) = get(key)?.jsonPrimitive?.contentOrNull
    private fun JsonObject.string(key: String) = requireNotNull(optional(key))
    private fun JsonObject.id(key: String) = string(key).also { require(isBookingUuid(it)) }
    private fun JsonObject.number(key: String) = getValue(key).jsonPrimitive.long.also { require(it >= 0) }
    private fun JsonObject.days() = getValue("rental_days").jsonPrimitive.int.also { require(it > 0) }
    private fun JsonObject.flag(key: String) = getValue(key).jsonPrimitive.boolean
    private fun JsonObject.instant(key: String) = OffsetDateTime.parse(string(key)).toInstant()
    private fun JsonObject.currency() = string("currency").also { require(it == "IDR") }
    private fun JsonObject.period() = RentalPeriod(id("car_id"), id("rental_location_id"),
        instant("pickup_at"), instant("return_at")).also { require(it.returned.isAfter(it.pickup)) }
    private fun JsonObject.receipt(replayed: Boolean = false) = BookingReceipt(
        id("booking_id"), string("booking_number"), period(), days(), number("daily_rate_snapshot"),
        number("total_amount"), currency(), BookingStatus.parse(string("status")),
        optional("expires_at")?.let { OffsetDateTime.parse(it).toInstant() }, instant("created_at"), replayed)
    private fun JsonObject.record() = BookingRecord(receipt(), string("car_name"), string("manufacturer_name"),
        string("location_name"), string("location_address"), string("location_city"),
        string("location_timezone").also { ZoneId.of(it) }, optional("primary_image_reference"))
}
