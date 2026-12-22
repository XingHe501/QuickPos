package com.quickpos.app.data

import com.quickpos.app.data.db.Cart
import com.quickpos.app.data.db.ManualItem
import com.quickpos.app.data.db.Product
import java.math.BigInteger
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

const val PRICE_LIMIT = 999_999_999L
const val QTY_LIMIT = 999_999L
const val UNNAMED_PRODUCT = "未命名商品"
const val MANUAL_BARCODE = "__MANUAL__"
val QUICK_PRICES = listOf("1", "1.5", "2", "2.5", "3", "3.5", "4", "5", "6", "8", "10", "12", "15", "20")
private val pricePattern = Regex("[0-9]{1,16}(?:\\.[0-9]{1,2})?")

fun defaultName(raw: String): String = raw.trim().ifBlank { UNNAMED_PRODUCT }
fun isUnnamed(name: String): Boolean = name.isBlank() || name.trim() == UNNAMED_PRODUCT

fun cents(s: String): Long? {
    val text = s.trim()
    if (!pricePattern.matches(text)) return null
    return text.substringBefore('.').toLong() * 100L + text.substringAfter('.', "").padEnd(2, '0').toLong()
}

fun decimal(value: Long): String {
    val digits = value.toString().removePrefix("-").padStart(3, '0')
    return (if (value < 0) "-" else "") + digits.dropLast(2) + "." + digits.takeLast(2)
}

fun money(value: Long) = "¥" + decimal(value)

fun stamp(ms: Long, pattern: String = "yyyy-MM-dd HH:mm:ss"): String =
    Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern(pattern))

fun List<Cart>.total() = fold(0L) { n, item -> Math.addExact(n, item.subtotal()) }
fun List<Cart>.pieces() = sumOf { it.quantity }
fun List<ManualItem>.manualTotal() = fold(0L) { n, item -> Math.addExact(n, item.subtotal()) }
fun List<ManualItem>.manualPieces() = sumOf { it.quantity }

fun validCode(code: String) = code.length in 1..128 && code == code.trim() && code.none { it.isISOControl() }

fun isBarcode13Or14(code: String): Boolean {
    val trimmed = code.trim()
    return (trimmed.length == 13 || trimmed.length == 14) && trimmed.all { it in '0'..'9' }
}

fun validate(p: Product) {
    require(validCode(p.barcode) && p.barcode != MANUAL_BARCODE) { "条码不能为空、含控制符或超过 128 位" }
    require(p.name.isNotBlank() && p.name.length <= 120) { "请填写商品名称（最多 120 字）" }
    require(p.sale_price in 0..PRICE_LIMIT) { "价格须在 0 至 9999999.99 元之间" }
    require(p.unit.isNotBlank() && p.unit.length <= 12 && p.specification.length <= 100 && p.remark.length <= 500) {
        "请检查单位、规格或备注长度"
    }
}

fun shares(rows: List<Cart>, discount: Long): List<Long> {
    val total = rows.total()
    require(discount in 0..total) { "优惠不能超过合计" }
    if (total == 0L) return rows.map { 0L }
    var accumulated = 0L
    var previous = 0L
    return rows.map {
        accumulated += it.subtotal()
        val current = BigInteger.valueOf(accumulated)
            .multiply(BigInteger.valueOf(discount))
            .divide(BigInteger.valueOf(total))
            .longValueExact()
        (current - previous).also { previous = current }
    }
}
