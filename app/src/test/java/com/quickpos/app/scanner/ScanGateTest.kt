package com.quickpos.app.scanner

import com.quickpos.app.data.db.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScanGateTest {
    private val gate = ScanGate()
    private fun read(t: Long, vararg codes: String) = gate.frame(codes.mapIndexed { i, s -> Hit(s, .5f + i * .1f, .5f) }, t, 400)

    @Test
    fun stationary() {
        assertEquals("A", read(0, "A"))
        for (i in 1..200) assertNull(read(50L * i, "A"))
        assertNull(read(10100))
        assertNull(read(10200, "A"))
        for (i in 0..4) assertNull(read(10300L + 100 * i))
        assertEquals("A", read(10800, "A"))
    }

    @Test
    fun fastSwitching() {
        for (i in 0..99) {
            val c = if (i % 2 == 0) "A" else "B"
            assertEquals(c, read(50L * i, c))
        }
    }

    @Test
    fun ignoresCodesOutsideFrameEvenWhenCloserToCenter() {
        val outside = listOf(
            Hit("left", .074f, .5f),
            Hit("right", .926f, .5f),
            Hit("top", .5f, .199f),
            Hit("bottom", .5f, .801f)
        )
        assertNull(gate.frame(outside, 0, 400))
        assertEquals("A", gate.frame(outside + Hit("A", .075f, .20f), 50, 400))
        assertEquals("B", gate.frame(outside + Hit("B", .925f, .80f), 100, 400))
    }

    @Test
    fun neighborsAndFocus() {
        assertEquals("A", read(0, "A", "B"))
        assertNull(read(100, "B", "A"))
        assertNull(read(150))
        assertNull(read(1200))
        assertNull(read(1250, "A"))
        repeat(10) { assertNull(gate.frame(listOf(Hit(null, .5f, .5f)), 1300L + it * 100, 400)) }
        assertNull(read(2400, "A"))
        assertEquals("B", read(2450, "B"))
        assertEquals("A", read(2500, "A"))
    }

    @Test
    fun sameCodeCooldownBlocksRapidRescanButAllowsOtherCodes() {
        fun scan(t: Long, vararg codes: String) = gate.frame(codes.mapIndexed { i, s -> Hit(s, .5f + i * .1f, .5f) }, t, 400, 1500)
        assertEquals("A", scan(0, "A"))
        for (i in 1..6) assertNull(scan(100L * i))
        assertNull(scan(900, "A"))
        assertNull(scan(1499, "A"))
        assertEquals("A", scan(1500, "A"))
        assertEquals("B", scan(1700, "B"))
        assertEquals("A", scan(1900, "A"))
        gate.reset()
        assertEquals("A", scan(2000, "A"))
    }

    @Test
    fun defaultsAndCustomGapValuesWorkBeyondLegacyBounds() {
        val defaults = Prefs()
        assertEquals(200L, defaults.gap)
        assertEquals(0L, defaults.cooldown)
        assertEquals(listOf(200L, 300L, 400L), PRESET_SCAN_GAPS_MS)

        assertEquals(0L, parseCustomScanGapMs("0"))
        assertEquals(200L, parseCustomScanGapMs(" 200 "))
        assertEquals(5000L, parseCustomScanGapMs("5000"))
        assertNull(parseCustomScanGapMs(""))
        assertNull(parseCustomScanGapMs("-1"))
        assertNull(parseCustomScanGapMs("5001"))
        assertNull(parseCustomScanGapMs("200ms"))

        val fastGate = ScanGate()
        assertEquals("A", fastGate.frame(listOf(Hit("A", .5f, .5f)), 0, 200L, 0L))
        assertNull(fastGate.frame(emptyList(), 50, 200L, 0L))
        assertNull(fastGate.frame(emptyList(), 150, 200L, 0L))
        assertNull(fastGate.frame(emptyList(), 250, 200L, 0L))
        assertEquals("A", fastGate.frame(listOf(Hit("A", .5f, .5f)), 280, 200L, 0L))

        val slowGate = ScanGate()
        assertEquals("A", slowGate.frame(listOf(Hit("A", .5f, .5f)), 0, 800L, 0L))
        for (t in 100L..800L step 100L) assertNull(slowGate.frame(emptyList(), t, 800L, 0L))
        assertNull(slowGate.frame(listOf(Hit("A", .5f, .5f)), 850, 800L, 0L))
        for (t in 900L..1700L step 100L) assertNull(slowGate.frame(emptyList(), t, 800L, 0L))
        assertEquals("A", slowGate.frame(listOf(Hit("A", .5f, .5f)), 1750, 800L, 0L))
    }
}
