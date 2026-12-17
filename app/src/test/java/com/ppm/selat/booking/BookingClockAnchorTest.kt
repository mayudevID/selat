package com.ppm.selat.booking

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class BookingClockAnchorTest {
    private val server = Instant.parse("2027-01-01T00:00:00Z")
    private val anchor = BookingClockAnchor(server, 5000L)

    @Test fun `server time advances only by monotonic elapsed time`() {
        assertEquals(server.plusMillis(1500), anchor.estimate(6500L))
        assertEquals(2L, anchor.remainingSeconds(server.plusSeconds(3), 6500L))
    }

    @Test fun `deadline is rounded up and clamped to zero`() {
        assertEquals(1L, anchor.remainingSeconds(server.plusSeconds(3), 7999L))
        assertEquals(0L, anchor.remainingSeconds(server.plusSeconds(3), 8000L))
        assertEquals(0L, anchor.remainingSeconds(server.plusSeconds(3), 9000L))
    }

    @Test fun `missing stale or reversed elapsed clock is unknown`() {
        assertNull(anchor.remainingSeconds(null, 5000L))
        assertNull(anchor.estimate(4999L))
        assertNotNull(anchor.estimate(50000L))
        assertNull(anchor.estimate(50001L))
    }
}
