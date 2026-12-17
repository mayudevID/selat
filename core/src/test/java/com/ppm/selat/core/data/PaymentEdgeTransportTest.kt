package com.ppm.selat.core.data

import com.ppm.selat.core.data.source.remote.supabase.SupabaseClientSettings
import com.ppm.selat.core.domain.model.BookingError
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.atomic.AtomicReference

class PaymentEdgeTransportTest {
    private val config = SupabaseClientSettings("https://example.supabase.co", "sb_publishable_test", false)
    private fun response(request: Request, code: Int = 200) = Response.Builder().request(request)
        .protocol(Protocol.HTTP_1_1).code(code).message("fixture").body("{}".toResponseBody()).build()

    @Test fun `edge routes use Supabase host pinned JWT and no service key or extra payload`() = runTest {
        val seen = AtomicReference<Request>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            seen.set(chain.request()); response(chain.request())
        }.build()
        try {
            val transport = SupabaseBookingRpcTransport({ BookingSessionCredentials("owner","jwt-fixture") },
                { "owner" }, config, client)
            val body = buildJsonObject { put("booking_id", "fixture") }
            transport.callFunction("owner", PaymentEdgeRoute.CREATE, body)
            val request = seen.get()
            assertEquals("https://example.supabase.co/functions/v1/payment-create", request.url.toString())
            assertEquals("POST", request.method)
            assertEquals("Bearer jwt-fixture", request.header("Authorization"))
            assertEquals("sb_publishable_test", request.header("apikey"))
            val buffer = Buffer(); request.body!!.writeTo(buffer)
            assertEquals(body.toString(), buffer.readUtf8())
            transport.callFunction("owner", PaymentEdgeRoute.STATUS, body)
            assertEquals("/functions/v1/payment-status", seen.get().url.encodedPath)
            transport.call("owner", "get_booking_details", body)
            assertEquals("/rest/v1/rpc/get_booking_details", seen.get().url.encodedPath)
        } finally { client.dispatcher.executorService.shutdown(); client.connectionPool.evictAll() }
    }

    @Test fun `foreign owner is rejected before sending an edge request`() = runTest {
        val client = OkHttpClient.Builder().addInterceptor { throw AssertionError("must not send") }.build()
        try {
            val transport = SupabaseBookingRpcTransport({ BookingSessionCredentials("other","jwt-fixture") },
                { "other" }, config, client)
            try {
                transport.callFunction("owner", PaymentEdgeRoute.CREATE, buildJsonObject {})
                fail("owner mismatch must fail")
            } catch (error: BookingRpcFailure) { assertEquals(BookingError.AUTHENTICATION_REQUIRED, error.error) }
        } finally { client.dispatcher.executorService.shutdown(); client.connectionPool.evictAll() }
    }

    @Test fun `session switch during response discards capability before repository sees it`() = runTest {
        val current = AtomicReference("owner")
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            current.set("other"); response(chain.request())
        }.build()
        try {
            val transport = SupabaseBookingRpcTransport({ BookingSessionCredentials("owner","jwt-fixture") },
                { current.get() }, config, client)
            try {
                transport.callFunction("owner", PaymentEdgeRoute.CREATE, buildJsonObject {})
                fail("stale response must be rejected")
            } catch (error: BookingRpcFailure) { assertEquals(BookingError.AUTHENTICATION_REQUIRED, error.error) }
        } finally { client.dispatcher.executorService.shutdown(); client.connectionPool.evictAll() }
    }
}
