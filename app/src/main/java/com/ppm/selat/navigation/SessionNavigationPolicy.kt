package com.ppm.selat.navigation

import com.ppm.selat.core.domain.model.AuthenticationState

enum class SessionDestination { HOME, LOGIN, PASSWORD_RECOVERY, ONBOARD }

/** Decides the root screen from auth state and suppresses repeated navigation events. */
class SessionNavigationPolicy {
    private var lastDestination: SessionDestination? = null

    fun next(state: AuthenticationState, supabaseMode: Boolean): SessionDestination? {
        if (state == AuthenticationState.Initializing) return null
        val destination = when {
            state is AuthenticationState.Authenticated -> SessionDestination.HOME
            state == AuthenticationState.PasswordRecovery -> SessionDestination.PASSWORD_RECOVERY
            supabaseMode -> SessionDestination.LOGIN
            else -> SessionDestination.ONBOARD
        }
        if (destination == lastDestination) return null
        lastDestination = destination
        return destination
    }

    companion object {
        fun canOpenLegacyCheckout(supabaseMode: Boolean): Boolean = !supabaseMode
    }
}
