package com.erfanbagheri.controlix.ir

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ConsumerIrService caps the SUM of a transmit() pattern at 2 s, so long
 * captures (AC remotes, projector frames) must be split instead of failing.
 */
class TransmitChunkTest {

    @Test
    fun `short pattern goes out in one call`() {
        val p = intArrayOf(9000, 4500, 560, 560)
        val chunks = splitForTransmit(p)
        assertEquals(1, chunks.size)
        assertSame(p, chunks[0])
    }

    @Test
    fun `total of exactly two seconds stays in one call`() {
        val p = intArrayOf(1_000_000, 1_000_000)
        assertEquals(1, splitForTransmit(p).size)
    }

    @Test
    fun `long pattern splits and preserves every duration in order`() {
        // 2.26 s capture: 9000 4500 then 1000 repeats of 560 1690.
        val p = IntArray(4 + 2000) { i ->
            when (i) {
                0 -> 9000
                1 -> 4500
                else -> if (i % 2 == 0) 560 else 1690
            }
        }
        val chunks = splitForTransmit(p)
        assertTrue(chunks.size > 1)
        assertArrayEquals(p, chunks.flatMap { it.toList() }.toIntArray())
        assertTrue(chunks.all { chunk -> chunk.sumOf { it.toLong() } <= MAX_XMIT_US })
    }

    @Test
    fun `single slice at the limit gets its own chunk`() {
        val chunks = splitForTransmit(intArrayOf(2_000_000, 1))
        assertEquals(2, chunks.size)
        assertArrayEquals(intArrayOf(2_000_000), chunks[0])
        assertArrayEquals(intArrayOf(1), chunks[1])
    }

    @Test
    fun `odd pattern splits without dropping its trailing slice`() {
        val chunks = splitForTransmit(intArrayOf(1_500_000, 600_000, 100))
        assertEquals(2, chunks.size)
        assertArrayEquals(intArrayOf(1_500_000), chunks[0])
        assertArrayEquals(intArrayOf(600_000, 100), chunks[1])
    }
}
