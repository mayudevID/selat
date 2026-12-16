package com.ppm.selat.core.data.source.remote.supabase

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.Base64

class SupabaseClientProviderTest {

    @Test
    fun `accepts HTTPS configuration for any build`() {
        val result = SupabaseClientProvider.validate(
            SupabaseClientSettings("https://project.supabase.co", "sb_publishable_test", false),
        )

        assertEquals("https://project.supabase.co", result.url)
    }

    @Test
    fun `allows local emulator HTTP only in debug`() {
        val result = SupabaseClientProvider.validate(
            SupabaseClientSettings("http://10.0.2.2:54321", "sb_publishable_test", true),
        )

        assertEquals("http://10.0.2.2:54321", result.url)
        assertThrows(IllegalStateException::class.java) {
            SupabaseClientProvider.validate(
                SupabaseClientSettings("http://10.0.2.2:54321", "sb_publishable_test", false),
            )
        }
    }

    @Test
    fun `rejects nonlocal cleartext endpoints in debug`() {
        assertThrows(IllegalStateException::class.java) {
            SupabaseClientProvider.validate(
                SupabaseClientSettings("http://192.168.1.12:54321", "sb_publishable_test", true),
            )
        }
    }

    @Test
    fun `rejects incomplete endpoint and key configuration`() {
        assertThrows(IllegalStateException::class.java) {
            SupabaseClientProvider.validate(SupabaseClientSettings("", "", true))
        }
        assertThrows(IllegalStateException::class.java) {
            SupabaseClientProvider.validate(
                SupabaseClientSettings("https://project.supabase.co", " ", false),
            )
        }
    }

    @Test
    fun `rejects service role and secret keys`() {
        assertThrows(IllegalStateException::class.java) {
            SupabaseClientProvider.validate(
                SupabaseClientSettings("https://project.supabase.co", "sb_secret_test", false),
            )
        }

        val payload = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("{\"role\":\"service_role\"}".toByteArray())
        val serviceRoleJwt = "header.$payload.signature"
        assertThrows(IllegalStateException::class.java) {
            SupabaseClientProvider.validate(
                SupabaseClientSettings("https://project.supabase.co", serviceRoleJwt, false),
            )
        }
    }

    @Test
    fun `rejects endpoint credentials query and path`() {
        listOf(
            "https://user:password@project.supabase.co",
            "https://project.supabase.co?token=value",
            "https://project.supabase.co/rest/v1",
        ).forEach { url ->
            assertThrows(IllegalStateException::class.java) {
                SupabaseClientProvider.validate(
                    SupabaseClientSettings(url, "sb_publishable_test", false),
                )
            }
        }
    }
}
