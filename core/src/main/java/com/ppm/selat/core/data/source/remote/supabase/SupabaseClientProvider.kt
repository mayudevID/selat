package com.ppm.selat.core.data.source.remote.supabase

import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.auth.FlowType
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.logging.LogLevel
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.storage.Storage
import com.russhwolf.settings.SharedPreferencesSettings
import android.content.SharedPreferences
import io.github.jan.supabase.auth.SettingsCodeVerifierCache
import io.github.jan.supabase.auth.SettingsSessionManager
import io.ktor.client.engine.android.Android
import java.net.URI

data class SupabaseClientSettings(
    val url: String,
    val publishableKey: String,
    val isDebugBuild: Boolean,
)

object SupabaseClientProvider {

    fun create(settings: SupabaseClientSettings, sessionPreferences: SharedPreferences): SupabaseClient {
        val validated = validate(settings)
        val storage = SharedPreferencesSettings(sessionPreferences)
        val storageKey = "sb-${validated.url.removeSuffix("/").replace('/', '-').replace('.', '-')}"
        return createSupabaseClient(
            supabaseUrl = validated.url,
            supabaseKey = validated.publishableKey,
        ) {
            httpEngine = Android.create()
            defaultLogLevel = LogLevel.NONE
            install(Auth) {
                flowType = FlowType.PKCE
                scheme = "com.ppm.selat"
                host = "auth-callback"
                autoLoadFromStorage = true
                autoSaveToStorage = true
                alwaysAutoRefresh = true
                sessionManager = SettingsSessionManager(
                    settings = storage,
                    key = "$storageKey-session",
                )
                codeVerifierCache = SettingsCodeVerifierCache(
                    settings = storage,
                    key = "$storageKey-supabase_code_verifier",
                )
            }
            install(Postgrest)
            install(Storage)
        }
    }

    internal fun validate(settings: SupabaseClientSettings) = settings.copy(
        url = validateUrl(settings.url, settings.isDebugBuild),
        publishableKey = validatePublishableKey(settings.publishableKey),
    )

    private fun validateUrl(url: String, isDebugBuild: Boolean): String {
        val uri = try {
            URI(url)
        } catch (_: Exception) {
            throw IllegalStateException("Supabase configuration error: SUPABASE_URL is invalid.")
        }
        val localHttpAllowed = isDebugBuild && uri.host in LOCAL_DEVELOPMENT_HOSTS
        val validScheme = uri.scheme == "https" || (uri.scheme == "http" && localHttpAllowed)
        if (!uri.isAbsolute || !validScheme || uri.host.isNullOrBlank() ||
            uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null ||
            uri.path.orEmpty().let { it.isNotEmpty() && it != "/" }
        ) {
            throw IllegalStateException(
                "Supabase configuration error: use a project HTTPS URL; local HTTP is allowed only in debug for the Android Emulator host.",
            )
        }
        return url.trimEnd('/')
    }

    private fun validatePublishableKey(key: String): String {
        val normalized = key.trim()
        if (normalized.isEmpty()) {
            throw IllegalStateException(
                "Supabase configuration error: SUPABASE_PUBLISHABLE_KEY is not configured.",
            )
        }
        if (normalized.startsWith("sb_secret_", ignoreCase = true) || isServiceRoleJwt(normalized)) {
            throw IllegalStateException(
                "Supabase configuration error: a service role or secret key cannot be used by the Android client.",
            )
        }
        return normalized
    }

    private fun isServiceRoleJwt(key: String): Boolean {
        val payload = key.split('.').getOrNull(1) ?: return false
        return runCatching {
            val decoded = java.util.Base64.getUrlDecoder().decode(payload)
            Regex("\\\"role\\\"\\s*:\\s*\\\"service_role\\\"")
                .containsMatchIn(String(decoded, Charsets.UTF_8))
        }.getOrDefault(false)
    }

    private val LOCAL_DEVELOPMENT_HOSTS = setOf(
        "10.0.2.2",
        "127.0.0.1",
        "localhost",
        "::1",
    )
}
