package com.quickpos.app.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogSyncTest {
    @Test
    fun serializesAndParsesSyncPayloadRoundTrip() {
        val original = SyncPayload(
            format = SYNC_FORMAT,
            exported_at = 1700000000000L,
            products = listOf(
                SyncProduct(
                    barcode = "6901234567890",
                    name = "矿泉水",
                    sale_price = 200L,
                    category = "饮料",
                    specification = "550ml",
                    unit = "瓶",
                    remark = "常卖",
                    updated_at = 1700000000123L
                )
            ),
            quick_items = listOf(
                SyncQuickItem(name = "塑料袋", price = 50L, sort_order = 0, updated_at = 1700000000123L)
            )
        )
        val json = serializeSyncPayload(original)
        val parsed = parseSyncPayload("\uFEFF$json")
        assertEquals(SYNC_FORMAT, parsed.format)
        assertEquals(1, parsed.products?.size)
        assertEquals("6901234567890", parsed.products?.first()?.barcode)
        assertEquals(200L, parsed.products?.first()?.sale_price)
        assertEquals(1, parsed.quick_items?.size)
        assertEquals("塑料袋", parsed.quick_items?.first()?.name)
    }

    @Test
    fun roundTripsTwoLevelCategoryAndLegacySyncJson() {
        val twoLevel = SyncPayload(
            format = SYNC_FORMAT,
            exported_at = 1700000002000L,
            products = listOf(
                SyncProduct(
                    barcode = "6921168509256",
                    name = "农夫山泉",
                    sale_price = 200L,
                    major_category = "饮料",
                    category = "饮用水",
                    updated_at = 100L
                ),
                SyncProduct(
                    barcode = "6901028075770",
                    name = "中华（软）",
                    sale_price = 6500L,
                    major_category = "香烟",
                    category = "单盒",
                    updated_at = 200L
                )
            )
        )
        val parsed = parseSyncPayload(serializeSyncPayload(twoLevel))
        assertEquals("饮料", parsed.products?.first()?.major_category)
        assertEquals("饮用水", parsed.products?.first()?.category)
        assertEquals("饮料" to "饮用水", resolveSyncCategories(parsed.products?.first()?.major_category, parsed.products?.first()?.category))

        val legacyJson = """{"format":"QuickPOS-Sync/1","exported_at":1,"products":[{"barcode":"6901","name":"水","sale_price":200,"cost_price":120,"category":"饮料","is_active":false,"updated_at":10}]}"""
        val legacyParsed = parseSyncPayload(legacyJson)
        val legacyProd = legacyParsed.products!!.single()
        assertEquals("饮料" to "", resolveSyncCategories(legacyProd.major_category, legacyProd.category))
        assertTrue(
            sameSyncState(
                legacyParsed,
                SyncPayload(
                    format = SYNC_FORMAT,
                    exported_at = 2,
                    products = listOf(SyncProduct(barcode = "6901", name = "水", sale_price = 200, major_category = "", category = "饮料", updated_at = 10))
                )
            )
        )
    }

    @Test
    fun rejectsInvalidOrWrongFormatSyncJson() {
        assertThrows(IllegalArgumentException::class.java) { parseSyncPayload("") }
        assertThrows(IllegalArgumentException::class.java) { parseSyncPayload("{bad") }
        assertThrows(IllegalArgumentException::class.java) {
            parseSyncPayload("""{"format":"Other/1","products":[]}""")
        }
    }

    @Test
    fun buildsBasicAuthHeader() {
        assertEquals("Basic dXNlcjpwYXNz", basicAuthHeader("user", "pass"))
    }

    @Test
    fun buildsAndValidatesWebDavUrls() {
        assertEquals(
            "https://dav.jianguoyun.com/dav/quickpos-sync/default.json",
            buildWebDavFileUrl("https://dav.jianguoyun.com/dav", "quickpos-sync", "default")
        )
        assertEquals(
            "https://dav.jianguoyun.com/dav/pos/store1/main.json",
            buildWebDavFileUrl("https://dav.jianguoyun.com/dav/", "/pos/store1/", "main")
        )
        assertEquals(
            listOf(
                "https://dav.jianguoyun.com/dav/pos/",
                "https://dav.jianguoyun.com/dav/pos/store1/"
            ),
            buildWebDavDirUrls("https://dav.jianguoyun.com/dav/", "/pos/store1/")
        )
        assertEquals(
            "https://dav.jianguoyun.com/dav/default.json",
            buildWebDavFileUrl("https://dav.jianguoyun.com/dav/", "", "default")
        )
        assertEquals(
            "https://dav.jianguoyun.com/dav/quickpos-sync/default.qsb",
            buildWebDavQsbUrl("https://dav.jianguoyun.com/dav", "quickpos-sync", "default")
        )
        assertEquals(
            "https://dav.jianguoyun.com/dav/pos/store1/main.qsb",
            buildWebDavQsbUrl("https://dav.jianguoyun.com/dav/", "/pos/store1/", "main.json")
        )
        assertEquals(
            "https://dav.jianguoyun.com/dav/pos/store1/main.json",
            buildWebDavFileUrl("https://dav.jianguoyun.com/dav/", "/pos/store1/", "main.qsb")
        )
        assertThrows(IllegalArgumentException::class.java) {
            buildWebDavFileUrl("http://dav.jianguoyun.com/dav/", "quickpos-sync", "default")
        }
        assertThrows(IllegalArgumentException::class.java) {
            buildWebDavFileUrl("https://dav.jianguoyun.com/dav/", "../secret", "default")
        }
        assertThrows(IllegalArgumentException::class.java) {
            buildWebDavFileUrl("https://dav.jianguoyun.com/dav/", "quickpos-sync", "a/b")
        }
        assertEquals(201, parseHttpStatusCode("HTTP/1.1 201 Created"))
        assertEquals(207, parseHttpStatusCode("HTTP/1.1 207 Multi-Status"))
        assertEquals(405, parseHttpStatusCode("HTTP/1.1 405 Method Not Allowed"))
        assertEquals(0, parseHttpStatusCode(null))
        assertTrue(isMkcolCreatedOrExists(201))
        assertTrue(isMkcolCreatedOrExists(405))
        assertFalse(isMkcolCreatedOrExists(401))
        assertFalse(isMkcolCreatedOrExists(409))
    }

    @Test
    fun roundTripsDeletionsAndBarcodeCacheAndComparesCanonicalState() {
        val a = SyncPayload(
            format = SYNC_FORMAT,
            exported_at = 1700000001000L,
            products = listOf(
                SyncProduct(barcode = "6901", name = "水", sale_price = 200L, updated_at = 100L),
                SyncProduct(barcode = "6902", name = "茶", sale_price = 400L, updated_at = 200L)
            ),
            deleted_products = listOf(
                SyncDeletedProduct(barcode = "6903", deleted_at = 300L)
            ),
            quick_items = listOf(
                SyncQuickItem(name = "塑料袋", price = 50L, sort_order = 0, updated_at = 100L)
            ),
            deleted_quick_items = listOf(
                SyncDeletedQuickItem(name = "散装冰棍", deleted_at = 250L)
            ),
            barcode_cache = listOf(
                SyncBarcodeCache(
                    barcode = "6903",
                    name = "可乐",
                    specification = "330ml",
                    brand = "可口可乐",
                    firm = "中粮",
                    category = "饮料",
                    note = "冰镇",
                    source = "aliyun",
                    updated_at = 150L
                )
            )
        )
        val parsed = parseSyncPayload(serializeSyncPayload(a))
        assertEquals(1, parsed.deleted_products?.size)
        assertEquals("6903", parsed.deleted_products?.first()?.barcode)
        assertEquals(300L, parsed.deleted_products?.first()?.deleted_at)
        assertEquals(1, parsed.deleted_quick_items?.size)
        assertEquals("散装冰棍", parsed.deleted_quick_items?.first()?.name)
        assertEquals(1, parsed.barcode_cache?.size)
        assertEquals("可乐", parsed.barcode_cache?.first()?.name)

        val reordered = a.copy(
            exported_at = 1799999999999L,
            products = a.products?.reversed()
        )
        assertTrue(sameSyncState(a, reordered))

        val legacy = SyncPayload(
            format = SYNC_FORMAT,
            exported_at = 1L,
            products = emptyList(),
            deleted_products = null,
            quick_items = emptyList(),
            deleted_quick_items = null,
            barcode_cache = null
        )
        assertTrue(sameSyncState(legacy, SyncPayload(format = SYNC_FORMAT, exported_at = 2L)))

        assertFalse(sameSyncState(a, a.copy(deleted_products = emptyList())))
        assertFalse(sameSyncState(a, a.copy(barcode_cache = emptyList())))
    }

    @Test
    fun formatsBidirectionalSyncSummaries() {
        val upToDate = BidirectionalSyncResult(pulledRemote = true, uploaded = false)
        assertTrue(upToDate.summaryText().contains("最新"))

        val pushedOnly = BidirectionalSyncResult(
            pulledRemote = false,
            uploaded = true,
            createdFolder = true,
            uploadedProducts = 12,
            uploadedCache = 20
        )
        assertTrue(pushedOnly.summaryText().contains("12"))
        assertTrue(pushedOnly.summaryText().contains("20"))

        val merged = BidirectionalSyncResult(
            pulledRemote = true,
            added = 2,
            deleted = 1,
            cacheAdded = 3,
            uploaded = true,
            uploadedQsb = true
        )
        val summary = merged.summaryText()
        assertTrue(summary.contains("新增商品 2"))
        assertTrue(summary.contains("删除商品 1"))
        assertTrue(summary.contains("条码缓存 +3"))
        assertTrue(summary.contains("JSON 与 .qsb"))

        val qsbOnly = BidirectionalSyncResult(pulledRemote = true, uploaded = false, uploadedQsb = true)
        assertTrue(qsbOnly.summaryText().contains(".qsb"))

        val restored = BidirectionalSyncResult(pulledRemote = true, restoredQsb = true)
        assertTrue(restored.summaryText().contains("恢复云端 .qsb"))
        assertTrue(restored.pulledChanges >= 1)
    }
}
