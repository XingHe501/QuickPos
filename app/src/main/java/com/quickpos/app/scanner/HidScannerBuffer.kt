package com.quickpos.app.scanner

import com.quickpos.app.data.validCode

// Collects rapid hardware keyboard keystrokes from USB / 2.4G / Bluetooth HID barcode scanners.
class HidScannerBuffer(
    private val timeoutMs: Long = 450L,
    private val minLength: Int = 3
) {
    private val buffer = StringBuilder()
    private var lastKeyAt = -1L

    fun onChar(ch: Char, nowMs: Long): Boolean {
        if (ch < '!' || ch > '~') return false
        if (lastKeyAt >= 0L && nowMs - lastKeyAt > timeoutMs) {
            buffer.setLength(0)
        }
        if (buffer.length >= 128) {
            buffer.setLength(0)
            lastKeyAt = -1L
            return false
        }
        buffer.append(ch)
        lastKeyAt = nowMs
        return true
    }

    fun onSubmit(nowMs: Long): String? {
        val expired = lastKeyAt >= 0L && nowMs - lastKeyAt > timeoutMs
        val code = if (expired) "" else buffer.toString().trim()
        clear()
        return code.takeIf { it.length >= minLength && validCode(it) }
    }

    fun hasContent(nowMs: Long): Boolean {
        if (buffer.isEmpty()) return false
        if (lastKeyAt >= 0L && nowMs - lastKeyAt > timeoutMs) {
            clear()
            return false
        }
        return true
    }

    fun clear() {
        buffer.setLength(0)
        lastKeyAt = -1L
    }
}
