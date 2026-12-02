package com.erfanbagheri.controlix.ir

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ConsumerIrManager.transmit rejects non-positive durations
 * ("Non-positive IR slice"), so normalization must never emit a 0.
 * The bundled database was historically padded with 0 by the converter.
 */
class FlipperRawNormalizeTest {

    @Test
    fun `pads odd pattern with 1 microsecond, not zero`() {
        val out = normalizeButtonPattern(intArrayOf(9000, 4500, 560))!!
        assertArrayEquals(intArrayOf(9000, 4500, 560, 1), out)
    }

    @Test
    fun `repairs zero durations from the old 0 padding`() {
        // Even-length row as stored by the converter's odd-pad.
        val stored = IntArray(134) { if (it == 133) 0 else 500 }
        val out = normalizeButtonPattern(stored)!!
        assertEquals(1, out[133])
        assertTrue(out.all { it > 0 })
    }

    @Test
    fun `slices longer than two seconds are capped`() {
        // Not at index 0: a huge leading value is a silence gap, dropped whole.
        val out = normalizeButtonPattern(intArrayOf(9000, 2_500_000, 500, 500))!!
        assertArrayEquals(intArrayOf(9000, 2_000_000, 500, 500), out)
    }

    @Test
    fun `leaves a valid pattern untouched and does not mutate input`() {
        val raw = intArrayOf(9000, 4500, 560, 560)
        val out = normalizeButtonPattern(raw)!!
        assertArrayEquals(raw, out)
        assertArrayEquals(intArrayOf(9000, 4500, 560, 560), raw)
    }

    @Test
    fun `drops a huge leading silence gap first`() {
        val out = normalizeButtonPattern(
            intArrayOf(350_000, 9000, 4500, 560)
        )!!
        assertArrayEquals(intArrayOf(9000, 4500, 560, 1), out)
    }

    @Test
    fun `rejects patterns too short to transmit`() {
        assertNull(normalizeButtonPattern(intArrayOf()))
        assertNull(normalizeButtonPattern(intArrayOf(100)))
        assertNull(normalizeButtonPattern(intArrayOf(100, 200)))
    }
}
