package com.ppm.selat.core.data

import com.ppm.selat.core.domain.model.AuthenticationState

internal fun authenticatedSessionState(
    userId: String,
    sessionType: String?,
    recoveryPending: Boolean,
    completedRecoveryUserId: String?,
): AuthenticationState = if (
    recoveryPending || (sessionType.equals("recovery", ignoreCase = true) && completedRecoveryUserId != userId)
) {
    AuthenticationState.PasswordRecovery
} else {
    AuthenticationState.Authenticated(userId)
}
