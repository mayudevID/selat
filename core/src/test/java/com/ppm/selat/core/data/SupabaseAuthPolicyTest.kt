package com.ppm.selat.core.data

import com.ppm.selat.core.domain.model.AuthenticationState
import com.ppm.selat.core.domain.model.ProfileUpdate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SupabaseAuthPolicyTest {
    @Test
    fun accountSwitchInvalidatesPendingUserAWork() {
        val guard = AccountOperationGuard()
        guard.onSessionIdentityChanged("user-a")
        val pendingA = requireNotNull(guard.capture("user-a"))

        guard.onSessionIdentityChanged(null)
        guard.onSessionIdentityChanged("user-b")

        assertEquals(false, guard.stillOwns(pendingA, "user-b"))
    }

    @Test
    fun duplicateSessionEventsDoNotInvalidateCurrentWork() {
        val guard = AccountOperationGuard()
        guard.onSessionIdentityChanged("user-a")
        val pending = requireNotNull(guard.capture("user-a"))

        guard.onSessionIdentityChanged("user-a")

        assertEquals(true, guard.stillOwns(pending, "user-a"))
    }

    @Test
    fun logoutAndReloginInvalidatesOldWorkEvenForSameAccount() {
        val guard = AccountOperationGuard()
        guard.onSessionIdentityChanged("user-a")
        val pending = requireNotNull(guard.capture("user-a"))

        guard.onSessionIdentityChanged(null)
        guard.onSessionIdentityChanged("user-a")

        assertEquals(false, guard.stillOwns(pending, "user-a"))
    }

    @Test
    fun profilePatchContainsOnlyAllowedTrimmedColumns() {
        assertEquals(
            linkedMapOf("full_name" to "Ayu", "phone" to "+628123"),
            profilePatchColumns(ProfileUpdate(" Ayu ", " +628123 ")),
        )
    }

    @Test
    fun profilePatchRejectsAnInvalidFieldBeforeRequest() {
        assertThrows(IllegalArgumentException::class.java) {
            profilePatchColumns(ProfileUpdate("Ayu", "  "))
        }
    }

    @Test
    fun recoverySessionRemainsRestrictedUntilPasswordUpdateCompletes() {
        assertEquals(
            AuthenticationState.PasswordRecovery,
            authenticatedSessionState("user-a", "recovery", false, null),
        )
        assertEquals(
            AuthenticationState.Authenticated("user-a"),
            authenticatedSessionState("user-a", "recovery", false, "user-a"),
        )
        assertEquals(
            AuthenticationState.PasswordRecovery,
            authenticatedSessionState("user-a", "email", true, null),
        )
    }
}
