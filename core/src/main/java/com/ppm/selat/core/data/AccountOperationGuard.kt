package com.ppm.selat.core.data

/** Invalidates in-flight account work after logout or an identity switch. */
internal class AccountOperationGuard {
    data class Lease internal constructor(val userId: String, val generation: Long)

    private var activeUserId: String? = null
    private var generation: Long = 0

    @Synchronized
    fun onSessionIdentityChanged(userId: String?) {
        if (activeUserId != userId) {
            activeUserId = userId
            generation += 1
        }
    }

    @Synchronized
    fun capture(userId: String): Lease? =
        if (activeUserId == userId) Lease(userId, generation) else null

    @Synchronized
    fun stillOwns(lease: Lease, currentSdkUserId: String?): Boolean =
        lease.userId == activeUserId && lease.userId == currentSdkUserId && lease.generation == generation
}
