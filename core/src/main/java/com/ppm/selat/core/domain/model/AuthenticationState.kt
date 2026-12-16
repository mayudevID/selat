package com.ppm.selat.core.domain.model

import com.ppm.selat.core.domain.result.AppError

sealed interface AuthenticationState {
    data object Initializing : AuthenticationState
    data object Unauthenticated : AuthenticationState
    data object AwaitingEmailVerification : AuthenticationState
    data object PasswordRecovery : AuthenticationState
    data class Authenticated(val userId: String) : AuthenticationState
    data class SessionError(val error: AppError) : AuthenticationState
}
