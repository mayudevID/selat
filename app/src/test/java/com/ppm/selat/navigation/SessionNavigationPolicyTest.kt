package com.ppm.selat.navigation

import com.ppm.selat.core.domain.model.AuthenticationState
import com.ppm.selat.core.domain.result.AppError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionNavigationPolicyTest {
    @Test fun `authenticated Supabase session routes to original Home`() {
        assertEquals(SessionDestination.HOME, SessionNavigationPolicy().next(AuthenticationState.Authenticated("user-a"), true))
    }

    @Test fun `unauthenticated Supabase session routes to Login`() {
        assertEquals(SessionDestination.LOGIN, SessionNavigationPolicy().next(AuthenticationState.Unauthenticated, true))
    }

    @Test fun `initializing session does not navigate prematurely`() {
        assertNull(SessionNavigationPolicy().next(AuthenticationState.Initializing, true))
    }

    @Test fun `password recovery routes through recovery gate`() {
        assertEquals(SessionDestination.PASSWORD_RECOVERY, SessionNavigationPolicy().next(AuthenticationState.PasswordRecovery, true))
    }

    @Test fun `duplicate auth events do not launch the same root screen twice`() {
        val policy = SessionNavigationPolicy()
        assertEquals(SessionDestination.HOME, policy.next(AuthenticationState.Authenticated("user-a"), true))
        assertNull(policy.next(AuthenticationState.Authenticated("user-a"), true))
        assertNull(policy.next(AuthenticationState.Authenticated("user-b"), true))
    }

    @Test fun `logout and authentication loss route away from protected screen`() {
        val policy = SessionNavigationPolicy()
        policy.next(AuthenticationState.Authenticated("user-a"), true)
        assertEquals(SessionDestination.LOGIN, policy.next(AuthenticationState.Unauthenticated, true))
        val authLoss = SessionNavigationPolicy()
        authLoss.next(AuthenticationState.Authenticated("user-a"), true)
        assertEquals(SessionDestination.LOGIN, authLoss.next(AuthenticationState.SessionError(AppError.Unauthorized), true))
    }

    @Test fun `legacy checkout remains enabled only for Firebase mode`() {
        assertTrue(SessionNavigationPolicy.canOpenLegacyCheckout(false))
        assertFalse(SessionNavigationPolicy.canOpenLegacyCheckout(true))
    }

    @Test fun `Firebase unauthenticated launch retains the original onboard entry`() {
        assertEquals(SessionDestination.ONBOARD, SessionNavigationPolicy().next(AuthenticationState.Unauthenticated, false))
    }
}
