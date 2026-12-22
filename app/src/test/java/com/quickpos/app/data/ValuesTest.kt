package com.quickpos.app.data

import com.quickpos.app.data.db.BarcodeCache
import com.quickpos.app.data.db.Cart
import com.quickpos.app.data.db.ManualItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.StringReader
import java.io.StringWriter

class ValuesTest {
    @Test
    fun exactPrices() {
        assertEquals(30L, cents("0.1")!! + cents("0.20")!!)
        assertEquals("0.30", decimal(30))
        assertEquals("-0.04", decimal(-4))
        listOf("-1", "1.234", "2e5", "NaN", "+1", "", "12,34", "1. ", "99999999999999999").forEach { assertNull(cents(it)) }
        assertEquals(2L, average(3, 2))
        assertEquals(0L, average(0, 0))
    }

    @Test
    fun quickPricesAndUnnamedHelpers() {
        assertEquals(14, QUICK_PRICES.size)
        QUICK_PRICES.forEach { assertNotNull(cents(it)) }
        assertEquals(UNNAMED_PRODUCT, defaultName(""))
        assertEquals(UNNAMED_PRODUCT, defaultName("   "))
        assertEquals("可乐", defaultName(" 可乐 "))
        assertTrue(isUnnamed(""))
        assertTrue(isUnnamed(UNNAMED_PRODUCT))
        assertFalse(isUnnamed("可乐"))
        val extras = listOf(
            ManualItem(id = 1, name = "手输金额", unit_price = 300, quantity = 1),
            ManualItem(id = 2, name = "手输金额", unit_price = 500, quantity = 3)
        )
        assertEquals(1800L, extras.manualTotal())
        assertEquals(4L, extras.manualPieces())
    }

    @Test
    fun proportionalDiscountConservesCents() {
        val rows = listOf(1L, 2L, 5L, 200L, 0L).map { Cart(it, "0$it", "商品", "", "件", it, 1, 0) }
        for (d in 0..rows.total()) {
            val parts = shares(rows, d)
            assertEquals(d, parts.sum())
            assertTrue(parts.zip(rows).all { (part, row) -> part in 0..row.subtotal() })
        }
        val large = rows.take(2).map { it.copy(sale_price = PRICE_LIMIT, quantity = QTY_LIMIT) }
        assertEquals(large.total() - 1, shares(large, large.total() - 1).sum())
    }

    @Test
    fun csvWithQuotesAndLineBreaks() {
        val row = listOf("000013", "超市, 水", "含\"引号\"", "两行\n备注", "")
        val out = StringWriter()
        out.record(row)
        assertEquals(listOf(row), csvRecords(StringReader("\uFEFF$out")).toList())
        assertThrows(IllegalArgumentException::class.java) { csvRecords(StringReader("\"unclosed")).toList() }
    }

    @Test
    fun validates13And14DigitBarcodes() {
        assertTrue(isBarcode13Or14("6901234567890"))
        assertTrue(isBarcode13Or14("0001234567890"))
        assertTrue(isBarcode13Or14("06901234567890"))
        assertTrue(isBarcode13Or14(" 6901234567890 "))
        listOf(
            "", " ", "1", "00123456", "690123456789", "690123456789012",
            "690123456789A", "69012345678 0", "69012345678９0", "ABCDEFGHIJKLM"
        ).forEach {
            assertFalse("expected false for '$it'", isBarcode13Or14(it))
        }
    }

    @Test
    fun plansBarcodeCacheCsvWithMergeSkipAndValidation() {
        val existing = mapOf(
            "6900000000002" to BarcodeCache(
                barcode = "6900000000002",
                name = "旧名可乐",
                specification = "330ml",
                brand = "可口可乐",
                firm = "中粮",
                category = "饮料",
                note = "冰镇",
                source = "aliyun",
                updated_at = 100L
            ),
            "6900000000003" to BarcodeCache(
                barcode = "6900000000003",
                name = "矿泉水",
                specification = "550ml",
                brand = "农夫山泉",
                firm = "农夫山泉",
                category = "水饮",
                note = "",
                source = "aliyun",
                updated_at = 100L
            )
        )
        val csv = buildString {
            append("\uFEFF")
            appendLine("条码,名称,规格,品牌,厂商,分类,备注")
            appendLine("\"0001234567890\",\"气泡水, 原味\",\"500ml\",\"元气森林\",\"元气森林\",\"饮料\",\"'=测试备注\"")
            appendLine("0001234567890,重复行,,,,,")
            appendLine("6900000000002,可口可乐经典,,,,,促销装")
            appendLine("6900000000003,矿泉水,,,,,")
            appendLine(",,,,,,")
            appendLine("6900000000004,未命名商品,,,,,")
            appendLine("__MANUAL__,手输项,,,,,")
            appendLine("6900000000005,缺列")
        }
        val plan = planBarcodeCacheCsv(StringReader(csv)) { existing[it] }
        assertEquals(1, plan.newCount)
        assertEquals(1, plan.updates)
        assertEquals(2, plan.rows.size)
        assertEquals(3, plan.skipped)
        assertEquals(3, plan.errors)

        val added = plan.rows.first { it.barcode == "0001234567890" }
        assertEquals("气泡水, 原味", added.name)
        assertEquals("500ml", added.specification)
        assertEquals("元气森林", added.brand)
        assertEquals("=测试备注", added.note)
        assertEquals("csv", added.source)

        val updated = plan.rows.first { it.barcode == "6900000000002" }
        assertEquals("可口可乐经典", updated.name)
        assertEquals("330ml", updated.specification)
        assertEquals("可口可乐", updated.brand)
        assertEquals("中粮", updated.firm)
        assertEquals("饮料", updated.category)
        assertEquals("促销装", updated.note)
        assertEquals("csv", updated.source)

        assertThrows(IllegalArgumentException::class.java) {
            planBarcodeCacheCsv(StringReader("条码,名称,售价\n6901,水,2\n")) { null }
        }
    }
}
