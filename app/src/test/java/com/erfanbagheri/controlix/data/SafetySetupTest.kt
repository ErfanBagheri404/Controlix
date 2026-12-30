package com.erfanbagheri.controlix.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SafetySetupTest {
    @Test
    fun `fans heaters and fireplaces use manual press-to-test setup`() {
        assertTrue(ManualSafety.appliesTo("fans"))
        assertTrue(ManualSafety.appliesTo("heaters"))
        assertTrue(ManualSafety.appliesTo("fireplaces"))
        assertTrue(ManualSafety.appliesTo(" Fans "))
        assertFalse(ManualSafety.appliesTo("tvs"))
        assertFalse(ManualSafety.appliesTo("acs"))
        assertFalse(ManualSafety.appliesTo(""))
    }

    @Test
    fun `a remote with speed moves to the speed test after power`() {
        assertEquals(ManualSafety.Stage.Speed, ManualSafety.nextStage(hasSpeed = true))
        assertEquals(ManualSafety.Stage.Done, ManualSafety.nextStage(hasSpeed = false))
    }

    @Test
    fun `power keys exclude fan speed and light switches`() {
        for (name in listOf("Power", "POWER", "Off", "On", "ON/OFF", "Power_on", "Power_Off", "POWERToggle")) {
            assertTrue("expected power key: $name", ButtonNames.safetyPower(name))
        }
        for (name in listOf("POWER FULL", "Power_Speed", "Power_fan", "Vent_on_off", "Light_on_off", "Powerful", "Fan")) {
            assertFalse("not a power key: $name", ButtonNames.safetyPower(name))
        }
    }

    @Test
    fun `speed keys cover fan steps without taking mode or heat keys`() {
        for (name in listOf("Speed", "Speed_Up", "Speed_Down", "Fan_Speed", "Fan_up", "Fan_down", "FAN HIGH", "FAN LOW", "Slower", "Faster")) {
            assertTrue("expected speed key: $name", ButtonNames.speed(name))
        }
        for (name in listOf("Power", "Fan", "FAN ONLY", "Cool", "Heat", "Timer", "Oscillate", "Temp+")) {
            assertFalse("not a speed key: $name", ButtonNames.speed(name))
        }
    }
}
