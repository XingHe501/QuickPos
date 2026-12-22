package com.quickpos.app.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HidScannerBufferTest {
    @Test
    fun collectsRapidBarcodeAndSubmitsOnEnter() {
        val hid = HidScannerBuffer(timeoutMs = 450L, minLength = 3)
        val barcode = "6901234567890"
        barcode.forEachIndexed { idx, ch ->
            assertTrue(hid.onChar(ch, 1000L + idx * 15L))
        }
        assertTrue(hid.hasContent(1300L))
        assertEquals(barcode, hid.onSubmit(1220L))
        assertFalse(hid.hasContent(1230L))
        assertNull(hid.onSubmit(1240L))
    }

    @Test
    fun resetsBufferAfterIdleTimeout() {
        val hid = HidScannerBuffer(timeoutMs = 400L, minLength = 3)
        hid.onChar('9', 0L)
        hid.onChar('9', 20L)
        "692001".forEachIndexed { idx, ch -> hid.onChar(ch, 1000L + idx * 10L) }
        assertEquals("692001", hid.onSubmit(1080L))
    }

    @Test
    fun rejectsShortAndExpiredAndControlInput() {
        val hid = HidScannerBuffer(timeoutMs = 300L, minLength = 3)
        assertFalse(hid.onChar('\n', 0L))
        assertFalse(hid.onChar(' ', 10L))
        hid.onChar('1', 100L)
        hid.onChar('2', 120L)
        assertNull(hid.onSubmit(140L))

        "AB-123".forEachIndexed { i, c -> hid.onChar(c, 500L + i * 20L) }
        assertNull(hid.onSubmit(1200L))
    }
}
