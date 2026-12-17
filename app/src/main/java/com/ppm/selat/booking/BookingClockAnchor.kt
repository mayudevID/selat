package com.ppm.selat.booking

import java.time.Duration
import java.time.Instant

/** A display-only estimate of database time, independent of the device wall clock. */
data class BookingClockAnchor(val evaluatedAt: Instant, val receivedElapsedMillis: Long) {
    fun estimate(elapsedMillis: Long): Instant? {
        if (elapsedMillis < receivedElapsedMillis) return null
        val age = elapsedMillis - receivedElapsedMillis
        if (age > MAX_AGE_MILLIS) return null
        return evaluatedAt.plusMillis(age)
    }

    fun remainingSeconds(expiresAt: Instant?, elapsedMillis: Long): Long? {
        val deadline = expiresAt ?: return null
        val now = estimate(elapsedMillis) ?: return null
        if (!deadline.isAfter(now)) return 0L
        val duration = Duration.between(now, deadline)
        return duration.seconds + if (duration.nano > 0) 1L else 0L
    }

    companion object { const val MAX_AGE_MILLIS = 45_000L }
}
