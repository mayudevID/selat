package com.ppm.selat.avatar

import org.junit.Assert.*
import org.junit.Test

class PrivateAvatarRequestGateTest {
    private val pathA = "user-a/avatar-1.webp"

    @Test fun `active owner avatar can be published`() {
        val gate = PrivateAvatarRequestGate()
        gate.update("user-a", pathA)
        val request = gate.beginRequest("user-a", pathA)!!
        assertTrue(gate.isCurrent(request, "user-a", pathA))
    }

    @Test fun `missing and malformed avatar paths are not loadable`() {
        val gate = PrivateAvatarRequestGate()
        assertNull(gate.update("user-a", null))
        assertNull(gate.update("user-a", ""))
        assertNull(gate.update("user-a", "user-b/private.webp"))
        assertNull(gate.update("user-a", "user-a/../private.webp"))
        assertNull(gate.update("user-a", "/user-a/private.webp"))
        assertNull(gate.update("user-a", "user-a\\private.webp"))
    }

    @Test fun `failed download can be retried and old attempt is rejected`() {
        val gate = PrivateAvatarRequestGate()
        gate.update("user-a", pathA)
        val failedAttempt = gate.beginRequest("user-a", pathA)!!
        val retry = gate.beginRequest("user-a", pathA)!!
        assertFalse(gate.isCurrent(failedAttempt, "user-a", pathA))
        assertTrue(gate.isCurrent(retry, "user-a", pathA))
    }

    @Test fun `avatar replacement invalidates previous bytes`() {
        val gate = PrivateAvatarRequestGate()
        gate.update("user-a", pathA)
        val old = gate.beginRequest("user-a", pathA)!!
        val newPath = "user-a/avatar-2.webp"
        gate.update("user-a", newPath)
        assertFalse(gate.isCurrent(old, "user-a", pathA))
        assertTrue(gate.isCurrent(gate.beginRequest("user-a", newPath)!!, "user-a", newPath))
    }

    @Test fun `logout and account switch reject previous account response`() {
        val gate = PrivateAvatarRequestGate()
        gate.update("user-a", pathA)
        val requestA = gate.beginRequest("user-a", pathA)!!
        gate.update("user-b", "user-b/avatar.webp")
        assertFalse(gate.isCurrent(requestA, "user-a", pathA))
        gate.update(null, null)
        assertFalse(gate.isCurrent(requestA, null, null))
    }

    @Test fun `late A response after B is active cannot be published`() {
        val gate = PrivateAvatarRequestGate()
        gate.update("user-a", pathA)
        val requestA = gate.beginRequest("user-a", pathA)!!
        gate.update("user-b", "user-b/avatar.webp")
        assertFalse(gate.isCurrent(requestA, "user-b", "user-b/avatar.webp"))
    }

    @Test fun `changing path during download rejects old result`() {
        val gate = PrivateAvatarRequestGate()
        gate.update("user-a", pathA)
        val request = gate.beginRequest("user-a", pathA)!!
        gate.update("user-a", "user-a/replaced.webp")
        assertFalse(gate.isCurrent(request, "user-a", "user-a/replaced.webp"))
    }

    @Test fun `activity destruction invalidates in-flight request`() {
        val gate = PrivateAvatarRequestGate()
        gate.update("user-a", pathA)
        val request = gate.beginRequest("user-a", pathA)!!
        gate.invalidate()
        assertFalse(gate.isCurrent(request, "user-a", pathA))
    }
}
