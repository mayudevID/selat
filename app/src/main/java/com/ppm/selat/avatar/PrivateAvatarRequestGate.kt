package com.ppm.selat.avatar

/** Prevents private image bytes from an older owner/path/request from being published. */
class PrivateAvatarRequestGate {
    class Token internal constructor(val ownerId: String, val path: String, val generation: Long, val attempt: Long)

    private var identity: Pair<String, String>? = null
    private var generation = 0L
    private var attempt = 0L

    fun update(ownerId: String?, path: String?): Token? {
        val next = if (ownerId.isNullOrBlank() || !isOwnedPath(ownerId, path)) null else ownerId to path!!
        if (next != identity) {
            identity = next
            generation++
            attempt = 0
        }
        return next?.let { Token(it.first, it.second, generation, attempt) }
    }

    fun beginRequest(ownerId: String, path: String): Token? {
        if (identity != (ownerId to path) || !isOwnedPath(ownerId, path)) return null
        attempt++
        return Token(ownerId, path, generation, attempt)
    }

    fun isCurrent(token: Token, ownerId: String?, path: String?): Boolean =
        identity == (ownerId to path) && token.ownerId == ownerId && token.path == path &&
            token.generation == generation && token.attempt == attempt

    fun invalidate() {
        identity = null
        generation++
        attempt = 0
    }

    private fun isOwnedPath(ownerId: String, path: String?): Boolean {
        if (path.isNullOrBlank() || path.startsWith('/') || '\\' in path || path.any(Char::isWhitespace)) return false
        val segments = path.split('/')
        return segments.size >= 2 && segments.first() == ownerId &&
            segments.drop(1).all { it.isNotEmpty() && it != "." && it != ".." }
    }
}
