package com.erfanbagheri.controlix.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AcPassiveGateTest {
    private fun state(
        mode: String = "Cool",
        temp: Int? = 24,
        power: Boolean = true,
        fan: String? = "Auto",
        swing: String? = null,
        preset: String? = null,
    ) = AcClimateState(mode, temp, power, fan, swing, preset)

    @Test
    fun `first state is sent and the identical state is suppressed`() {
        val gate = AcPassiveGate()
        val cool24 = state()
        assertTrue(gate.shouldSend(cool24))
        gate.markSent(cool24)
        assertFalse(gate.shouldSend(state()))
    }

    @Test
    fun `changing any state field allows a send`() {
        val gate = AcPassiveGate()
        val base = state()
        gate.markSent(base)
        for (changed in listOf(
            base.copy(mode = "Heat"),
            base.copy(temperatureC = 25),
            base.copy(temperatureC = null),
            base.copy(fan = "High"),
            base.copy(fan = null),
            base.copy(swing = "Swing"),
            base.copy(preset = "Eco"),
            base.copy(power = false),
        )) {
            assertTrue("expected change to send: $changed", gate.shouldSend(changed))
        }
    }

    @Test
    fun `failed send leaves no last state so retry is allowed`() {
        val gate = AcPassiveGate()
        val first = state()
        assertTrue(gate.shouldSend(first))
        // no markSent: simulates a failed/no-IR transmission
        assertTrue(gate.shouldSend(first))
    }

    @Test
    fun `off is sent once regardless of leftover mode or temperature`() {
        val gate = AcPassiveGate()
        val off = state(mode = "Cool", temp = 24, power = false)
        assertTrue(gate.shouldSend(off))
        gate.markSent(off)
        assertFalse(gate.shouldSend(state(mode = "Heat", temp = 30, power = false)))
        assertTrue(gate.shouldSend(state(mode = "Heat", temp = 30, power = true)))
    }

    @Test
    fun `turning on after off sends even with the same mode and temperature`() {
        val gate = AcPassiveGate()
        gate.markSent(state(power = false))
        assertTrue(gate.shouldSend(state(power = true)))
    }

    @Test
    fun `reset allows the same state again`() {
        val gate = AcPassiveGate()
        val s = state()
        gate.markSent(s)
        gate.reset()
        assertTrue(gate.shouldSend(s))
    }
}
