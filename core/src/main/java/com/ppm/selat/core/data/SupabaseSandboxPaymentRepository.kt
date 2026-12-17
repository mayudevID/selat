package com.ppm.selat.core.data

import com.ppm.selat.core.domain.model.*
import com.ppm.selat.core.domain.repository.ISandboxPaymentRepository
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*
import java.io.IOException
import java.io.InterruptedIOException
import java.time.Instant
import java.time.OffsetDateTime

internal enum class PaymentEdgeRoute(val path: String) {
    CREATE("payment-create"), STATUS("payment-status")
}

internal interface PaymentEdgeTransport {
    suspend fun callFunction(owner: String, route: PaymentEdgeRoute, parameters: JsonObject): BookingRpcResponse
}

internal class SupabaseSandboxPaymentRepository(
    private val transport: PaymentEdgeTransport,
) : ISandboxPaymentRepository {
    override suspend fun prepare(owner: String, bookingId: String): SandboxPaymentResult<PreparedSandboxPayment> {
        if (!isBookingUuid(bookingId)) return invalidId()
        return request(owner, PaymentEdgeRoute.CREATE, parameters(bookingId)) { root ->
            val row = root.getValue("payment").jsonObject
            val attempt = row.attempt(bookingId)
            val capability = row.optionalString("checkout_url")?.let(SandboxCheckout::parse)
            if (capability != null) {
                require(attempt.status == SandboxPaymentStatus.PENDING &&
                    attempt.bookingStatus == BookingStatus.PENDING_PAYMENT &&
                    attempt.checkoutState == CheckoutState.READY && !attempt.reviewRequired &&
                    attempt.bookingExpiresAt != null)
            }
            PreparedSandboxPayment(attempt, capability)
        }
    }

    override suspend fun list(owner: String, bookingId: String): SandboxPaymentResult<List<SandboxPaymentAttempt>> {
        if (!isBookingUuid(bookingId)) return invalidId()
        return request(owner, PaymentEdgeRoute.STATUS, parameters(bookingId)) { root ->
            val rows = root.getValue("payments").jsonArray
            require(rows.size <= 50)
            val attempts = rows.map { row -> row.jsonObject.statusAttempt(bookingId) }
            require(attempts.map { it.id }.distinct().size == attempts.size)
            require(attempts.count { it.status == SandboxPaymentStatus.PENDING } <= 1)
            attempts
        }
    }

    override suspend fun verify(owner: String, bookingId: String, paymentId: String): SandboxPaymentResult<VerifiedSandboxPayment> {
        if (!isBookingUuid(bookingId) || !isBookingUuid(paymentId)) return invalidId()
        return request(owner, PaymentEdgeRoute.STATUS, parameters(bookingId, paymentId)) { root ->
            val attempt = root.getValue("payment").jsonObject.statusAttempt(bookingId)
            require(attempt.id == paymentId)
            VerifiedSandboxPayment(attempt, root.getValue("provider_found").jsonPrimitive.boolean)
        }
    }

    private fun invalidId() = SandboxPaymentResult.Failure(SandboxPaymentError.INVALID_ID)
    private fun parameters(bookingId: String, paymentId: String? = null) = buildJsonObject {
        put("booking_id", bookingId)
        if (paymentId != null) put("payment_id", paymentId)
    }

    private suspend fun <T> request(owner: String, route: PaymentEdgeRoute, params: JsonObject,
        decode: (JsonObject) -> T): SandboxPaymentResult<T> = try {
        val response = transport.callFunction(owner, route, params)
        val root = runCatching { Json.parseToJsonElement(response.body).jsonObject }.getOrNull()
        if (response.status !in 200..299 || root?.get("ok")?.jsonPrimitive?.booleanOrNull == false) {
            val code = root?.get("code")?.jsonPrimitive?.contentOrNull
            SandboxPaymentResult.Failure(when {
                response.status == 401 || response.status == 403 -> SandboxPaymentError.AUTHENTICATION_REQUIRED
                code != null -> SandboxPaymentError.fromCode(code)
                response.status == 408 || response.status == 504 -> SandboxPaymentError.TIMEOUT
                response.status == 429 || response.status >= 500 -> SandboxPaymentError.UPSTREAM_UNAVAILABLE
                else -> SandboxPaymentError.PAYMENT_INTERNAL_ERROR
            })
        } else {
            requireNotNull(root)
            require(root.getValue("ok").jsonPrimitive.boolean)
            SandboxPaymentResult.Success(decode(root))
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: BookingRpcFailure) {
        SandboxPaymentResult.Failure(if (e.error == BookingError.AUTHENTICATION_REQUIRED)
            SandboxPaymentError.AUTHENTICATION_REQUIRED else SandboxPaymentError.PAYMENT_INTERNAL_ERROR)
    } catch (e: InterruptedIOException) {
        SandboxPaymentResult.Failure(SandboxPaymentError.TIMEOUT)
    } catch (e: IOException) {
        SandboxPaymentResult.Failure(SandboxPaymentError.NETWORK)
    } catch (_: Exception) {
        SandboxPaymentResult.Failure(SandboxPaymentError.INVALID_RESPONSE)
    }

    private fun JsonObject.optionalString(key: String): String? {
        val primitive = get(key)?.jsonPrimitive ?: return null
        if (primitive is JsonNull) return null
        require(primitive.isString)
        return primitive.content
    }
    private fun JsonObject.string(key: String) = requireNotNull(optionalString(key))
    private fun JsonObject.id(key: String) = string(key).also { require(isBookingUuid(it)) }
    private fun JsonObject.timestamp(key: String): Instant? = optionalString(key)?.let { OffsetDateTime.parse(it).toInstant() }
    private fun JsonObject.statusAttempt(bookingId: String): SandboxPaymentAttempt {
        require(optionalString("checkout_url") == null && optionalString("checkout_token") == null)
        return attempt(bookingId)
    }
    private fun JsonObject.attempt(bookingId: String): SandboxPaymentAttempt {
        require(id("booking_id") == bookingId)
        val amount = string("amount").also { require(Regex("[0-9]{1,16}").matches(it)) }.toLong()
        require(amount in 1L..9007199254740991L)
        val review = getValue("review_required").jsonPrimitive.boolean
        val reason = optionalString("review_reason")
        require(review == (reason != null))
        val status = SandboxPaymentStatus.parse(string("status"))
        val paid = timestamp("paid_at")
        require(status != SandboxPaymentStatus.SUCCEEDED || paid != null)
        return SandboxPaymentAttempt(id("payment_id"), bookingId, amount,
            string("currency").also { require(it == "IDR") }, status,
            BookingStatus.parse(string("booking_status")), CheckoutState.parse(string("checkout_state")),
            requireNotNull(timestamp("expires_at")), timestamp("booking_expires_at"), paid,
            timestamp("verified_at"), review, reason)
    }
}
