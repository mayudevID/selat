package com.ppm.selat.migration

import java.net.URI
import java.net.URLDecoder

internal sealed interface AuthCallback {
    data class PkceCode(val code: String, val recovery: Boolean) : AuthCallback
    data object EmailChangeInformation : AuthCallback
    data class Error(val description: String?) : AuthCallback
    data object Invalid : AuthCallback
}

/** Reads callback metadata only. Tokens in the fragment are never accepted as a session. */
internal fun parseAuthCallback(rawUri: String?): AuthCallback {
    val uri = runCatching { URI(rawUri) }.getOrNull() ?: return AuthCallback.Invalid
    if (uri.isOpaque || !uri.scheme.equals("com.ppm.selat", true) ||
        !uri.rawAuthority.equals("auth-callback", true) || uri.rawUserInfo != null || uri.port != -1 ||
        uri.host != "auth-callback" || uri.rawPath.orEmpty() !in setOf("", "/")
    ) {
        return AuthCallback.Invalid
    }
    val query = parseParameters(uri.rawQuery)
    val fragment = parseParameters(uri.rawFragment)
    val errorParameters = query + fragment
    val error = listOf("error_description", "error", "error_code")
        .firstNotNullOfOrNull { key -> errorParameters[key]?.firstOrNull()?.takeIf(String::isNotBlank) }
    if (error != null) return AuthCallback.Error(error)

    val code = query["code"]?.singleOrNull()?.takeIf { it.isNotBlank() && it.length <= 4096 }
    if (code != null) {
        val recovery = (query["type"]?.singleOrNull() ?: fragment["type"]?.singleOrNull()) == "recovery"
        return AuthCallback.PkceCode(code, recovery)
    }
    if ((query["type"]?.singleOrNull() ?: fragment["type"]?.singleOrNull()) == "email_change") {
        return AuthCallback.EmailChangeInformation
    }
    return AuthCallback.Invalid
}

private fun parseParameters(value: String?): Map<String, List<String>> = value.orEmpty()
    .split('&')
    .filter(String::isNotEmpty)
    .mapNotNull { part ->
        val separator = part.indexOf('=')
        val key = decode(if (separator < 0) part else part.substring(0, separator)) ?: return@mapNotNull null
        val item = decode(if (separator < 0) "" else part.substring(separator + 1)) ?: return@mapNotNull null
        key to item
    }
    .groupBy({ it.first }, { it.second })

private fun decode(value: String): String? = runCatching { URLDecoder.decode(value, Charsets.UTF_8.name()) }.getOrNull()
