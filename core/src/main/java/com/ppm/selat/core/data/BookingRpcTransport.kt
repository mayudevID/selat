package com.ppm.selat.core.data

import com.ppm.selat.core.data.source.remote.supabase.SupabaseClientProvider
import com.ppm.selat.core.data.source.remote.supabase.SupabaseClientSettings
import com.ppm.selat.core.domain.model.BookingError
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal data class BookingRpcResponse(val status: Int, val body: String)
internal class BookingRpcFailure(val error: BookingError) : Exception()
internal interface BookingRpcTransport {
    suspend fun call(owner: String, name: String, parameters: JsonObject): BookingRpcResponse
}

/** Uses the existing Supabase Auth session and PostgREST RPC endpoint. Pin the
 * caller's JWT to this request rather than re-reading a potentially switched
 * session while the request is being sent. No administrative key is used. */
internal data class BookingSessionCredentials(val owner: String, val accessToken: String)

internal class SupabaseBookingRpcTransport(
    private val sessionProvider: () -> BookingSessionCredentials?,
    private val currentOwner: () -> String?,
    settings: SupabaseClientSettings,
    httpClient: OkHttpClient,
) : BookingRpcTransport, PaymentEdgeTransport {
    constructor(client: SupabaseClient, settings: SupabaseClientSettings, httpClient: OkHttpClient) : this(
        sessionProvider = {
            client.auth.currentSessionOrNull()?.let { session ->
                session.user?.id?.let { BookingSessionCredentials(it, session.accessToken) }
            }
        },
        currentOwner = { client.auth.currentUserOrNull()?.id },
        settings = settings,
        httpClient = httpClient,
    )

    private val config = SupabaseClientProvider.validate(settings)
    private val http = httpClient.newBuilder()
        .followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .callTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
        .build()

    override suspend fun call(owner: String, name: String, parameters: JsonObject): BookingRpcResponse =
        send(owner, "/rest/v1/rpc/$name", parameters)

    override suspend fun callFunction(owner: String, route: PaymentEdgeRoute, parameters: JsonObject): BookingRpcResponse =
        send(owner, "/functions/v1/${route.path}", parameters)

    private suspend fun send(owner: String, path: String, parameters: JsonObject): BookingRpcResponse {
        val session = sessionProvider() ?: throw BookingRpcFailure(BookingError.AUTHENTICATION_REQUIRED)
        if (session.owner != owner) throw BookingRpcFailure(BookingError.AUTHENTICATION_REQUIRED)
        val token = session.accessToken
        val request = Request.Builder()
            .url("${config.url}$path")
            .header("apikey", config.publishableKey)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/json")
            .post(parameters.toString().toRequestBody("application/json".toMediaType()))
            .build()
        val result = suspendCancellableCoroutine<BookingRpcResponse> { continuation ->
            val call = http.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }
                override fun onResponse(call: Call, response: Response) {
                    response.use {
                        try {
                            val value = BookingRpcResponse(it.code, it.body?.string().orEmpty())
                            if (continuation.isActive) continuation.resume(value)
                        } catch (e: IOException) {
                            if (continuation.isActive) continuation.resumeWithException(e)
                        }
                    }
                }
            })
        }
        if (currentOwner() != owner) throw BookingRpcFailure(BookingError.AUTHENTICATION_REQUIRED)
        return result
    }
}
