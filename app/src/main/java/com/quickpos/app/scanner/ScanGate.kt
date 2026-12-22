package com.quickpos.app.scanner

// Viewport coordinates are normalized before selecting one code. An undecoded box
// counts as possible presence; camera errors and pauses never count as absence.
data class Hit(val code: String?, val x: Float, val y: Float)

const val DEFAULT_SCAN_GAP_MS = 200L
const val MIN_SCAN_GAP_MS = 0L
const val MAX_SCAN_GAP_MS = 5000L
const val DEFAULT_SCAN_COOLDOWN_MS = 0L
val PRESET_SCAN_GAPS_MS = listOf(200L, 300L, 400L)

internal fun parseCustomScanGapMs(raw: String): Long? =
    raw.trim().toLongOrNull()?.takeIf { it in MIN_SCAN_GAP_MS..MAX_SCAN_GAP_MS }

// 同一组归一化边界用于绘制取景框和判断条码中心是否入框。
internal object ScanFrame {
    const val LEFT = 0.075f
    const val TOP = 0.20f
    const val RIGHT = 1f - LEFT
    const val BOTTOM = 1f - TOP

    fun contains(hit: Hit) = hit.x in LEFT..RIGHT && hit.y in TOP..BOTTOM
}

class ScanGate {
    private var locked: String? = null
    private var lastCode: String? = null
    private var lastAcceptedAt = -1L
    private var since = -1L
    private var lastEmpty = -1L
    private var misses = 0

    fun interrupt() {
        since = -1
        lastEmpty = -1
        misses = 0
    }

    fun reset() {
        locked = null
        lastCode = null
        lastAcceptedAt = -1L
        interrupt()
    }

    fun hold(code: String, now: Long = -1L) {
        locked = code
        if (now >= 0L) {
            lastCode = code
            lastAcceptedAt = now
        }
        interrupt()
    }

    fun frame(hits: List<Hit>, now: Long, gap: Long, cooldown: Long = 0L): String? {
        val inside = hits.filter(ScanFrame::contains)
        if (inside.isEmpty()) {
            if (since < 0 || now - lastEmpty > 300) {
                since = now
                misses = 0
            }
            lastEmpty = now
            misses++
            if (misses >= 3 && now - since >= gap.coerceIn(MIN_SCAN_GAP_MS, MAX_SCAN_GAP_MS)) locked = null
            return null
        }
        interrupt()
        val hit = inside.filter { !it.code.isNullOrEmpty() }.minByOrNull {
            val dx = it.x - 0.5f
            val dy = it.y - 0.5f
            dx * dx + dy * dy
        } ?: return null
        val code = hit.code ?: return null
        if (locked == code) return null
        // Never bounce between neighboring labels while the last read one remains.
        if (locked != null && inside.any { it.code == locked }) return null
        val effectiveCooldown = cooldown.coerceIn(0L, 5000L)
        if (effectiveCooldown > 0L && code == lastCode && lastAcceptedAt >= 0L && now - lastAcceptedAt < effectiveCooldown) return null
        hold(code, now)
        return code
    }
}
