package com.erfanbagheri.controlix.feature

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Issue #28 — ordered-broadcast outcome codes shared with Tasker/MacroDroid. */
class ExternalOutcomeTest {

    @Test
    fun `result codes match the IR Blaster convention`() {
        assertEquals(-1, ExternalOutcome.SENT.code)
        assertEquals(1, ExternalOutcome.DISABLED.code)
        assertEquals(2, ExternalOutcome.BAD_REQUEST.code)
        assertEquals(3, ExternalOutcome.BUSY.code)
        assertEquals(4, ExternalOutcome.NO_IR.code)
        assertEquals(5, ExternalOutcome.FAILED.code)
        assertEquals(6, ExternalOutcome.UNAUTHORIZED.code)
        assertEquals(7, ExternalOutcome.BLOCKED.code)
    }
}

/** Issue #28 — overlapping requests are rejected, never queued. */
class TransmitGateTest {

    @Test
    fun `a second caller is rejected while the gate is held`() {
        val gate = TransmitGate()
        assertTrue(gate.tryAcquire())
        assertFalse(gate.tryAcquire())
        gate.release()
        assertTrue(gate.tryAcquire())
    }
}

/** Issue #28 — heater/fan/fireplace power keys need an explicit opt-in. */
class HazardousPowerTest {

    @Test
    fun `hazardous power buttons are blocked by default`() {
        assertTrue(HazardousPower.isBlocked("heaters", "POWER", allowed = false))
        assertTrue(HazardousPower.isBlocked("fans", "Power", allowed = false))
        assertTrue(HazardousPower.isBlocked("fireplaces", "On/Off", allowed = false))
    }

    @Test
    fun `non-power buttons and safe categories pass`() {
        assertFalse(HazardousPower.isBlocked("heaters", "Speed", allowed = false))
        assertFalse(HazardousPower.isBlocked("fans", "Oscillate", allowed = false))
        assertFalse(HazardousPower.isBlocked("tvs", "POWER", allowed = false))
        assertFalse(HazardousPower.isBlocked(null, "POWER", allowed = false))
    }

    @Test
    fun `explicit opt-in allows hazardous power buttons`() {
        assertFalse(HazardousPower.isBlocked("heaters", "POWER", allowed = true))
        assertFalse(HazardousPower.isBlocked("fans", "power", allowed = true))
    }
}
