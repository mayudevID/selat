package com.ppm.selat.booking

import android.content.SharedPreferences
import com.ppm.selat.core.domain.model.BookingAttempt
import com.ppm.selat.core.domain.model.RentalPeriod
import java.security.MessageDigest
import java.time.Instant

/** Persists only a pending request fingerprint, never an auth credential or payment. */
interface BookingAttemptStore {
    fun load(owner: String, carId: String): BookingAttempt?
    fun save(owner: String, attempt: BookingAttempt): Boolean
    fun clear(owner: String, attempt: BookingAttempt): Boolean
}

class PreferenceBookingAttemptStore(
    private val preferences: SharedPreferences,
    private val endpoint: String,
) : BookingAttemptStore {
    private fun key(owner: String, carId: String): String {
        val hash = MessageDigest.getInstance("SHA-256")
            .digest("$endpoint|$owner|$carId".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        return "booking_attempt_$hash"
    }

    @Synchronized
    override fun load(owner: String, carId: String): BookingAttempt? {
        val value = preferences.getString(key(owner, carId), null) ?: return null
        val fields = value.split('|')
        require(fields.size == 5)
        return BookingAttempt(RentalPeriod(carId, fields[0], Instant.parse(fields[1]),
            Instant.parse(fields[2])), fields[3].toLong(), fields[4])
    }

    @Synchronized
    override fun save(owner: String, attempt: BookingAttempt): Boolean {
        val previous = load(owner, attempt.period.carId)
        if (previous != null) return previous == attempt
        val period = attempt.period
        return preferences.edit().putString(key(owner, period.carId),
            listOf(period.locationId, period.pickup.toString(), period.returned.toString(),
                attempt.expectedTotal.toString(), attempt.key).joinToString("|")).commit()
    }

    @Synchronized
    override fun clear(owner: String, attempt: BookingAttempt): Boolean {
        if (load(owner, attempt.period.carId) != attempt) return false
        return preferences.edit().remove(key(owner, attempt.period.carId)).commit()
    }
}
