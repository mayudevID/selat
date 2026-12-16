package com.ppm.selat.core.data

import com.ppm.selat.core.domain.model.CarCatalogFilter
import com.ppm.selat.core.domain.result.Resource
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.postgrest.Postgrest
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

/** Verifies the encoded PostgREST requests produced by the production Supabase Kotlin SDK. */
class SupabaseCatalogSdkQueryTest {
    @Test fun `manufacturer name search escapes special characters and combines typed filters`() = runTest {
        val requests = mutableListOf<Pair<String, String>>()
        val manufacturerId = "20000000-0000-4000-8000-000000000001"
        val engine = MockEngine { request ->
            requests += request.url.encodedPath to request.url.encodedQuery
            val body = if (request.url.encodedPath == "/rest/v1/manufacturers") {
                """[{"id":"$manufacturerId","name":"Toyota","slug":"toyota"}]"""
            } else "[]"
            respond(
                content = body,
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        val client = createSupabaseClient("http://localhost", "test-publishable-key") {
            httpEngine = engine
            install(Postgrest)
        }
        try {
            val query = "%_\\,()' O'Connor \"quoted\" 東京 Berlin"
            val result = SupabaseCarCatalogRepository(SupabaseCatalogRemoteDataSource(client))
                .getCars(CarCatalogFilter(query, manufacturerId, " SUV "), 0, 20)
                .toList().last()
            assertTrue(result is Resource.Success)
            assertTrue((result as Resource.Success).data?.items.isNullOrEmpty())

            val manufacturerRequest = requests.single { it.first == "/rest/v1/manufacturers" }
            val manufacturerParameters = decodeQuery(manufacturerRequest.second)
            val searchValue = manufacturerParameters["name"]
            assertNotNull(searchValue)
            assertTrue(searchValue!!.startsWith("ilike.\""))
            assertTrue(searchValue.contains("東京 Berlin"))
            assertTrue(searchValue.contains("O'Connor"))
            assertTrue(manufacturerRequest.second.contains("%25"))
            assertTrue(manufacturerRequest.second.contains("%5C"))
            assertTrue(manufacturerRequest.second.contains("%2C"))
            assertTrue(manufacturerRequest.second.contains("%28"))
            assertTrue(manufacturerRequest.second.contains("%29"))
            assertTrue(manufacturerRequest.second.contains("%22"))

            val carRequest = requests.single { it.first == "/rest/v1/cars" }
            val carParameters = decodeQuery(carRequest.second)
            assertEquals("eq.$manufacturerId", carParameters["manufacturer_id"])
            assertEquals("eq.suv", carParameters["vehicle_type"])
            val orFilter = carParameters["or"]
            assertNotNull(orFilter)
            assertTrue(orFilter!!.contains("manufacturer_id.in.($manufacturerId)"))
            assertTrue(orFilter.contains("name.ilike."))
        } finally {
            client.close()
        }
    }

    private fun decodeQuery(encoded: String): Map<String, String> = encoded.split('&').associate { part ->
        val keyValue = part.split('=', limit = 2)
        java.net.URLDecoder.decode(keyValue[0], Charsets.UTF_8) to
            java.net.URLDecoder.decode(keyValue.getOrElse(1) { "" }, Charsets.UTF_8)
    }
}
