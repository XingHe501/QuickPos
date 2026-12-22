package com.quickpos.app.lookup

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ProductLookupTest {
    private val code = "0001234567890"
    private val code14 = "06901234567890"
    private val success = """{"code":200,"msg":"成功","data":{"code":"0001234567890","goodsName":" 牛奶 ","spec":"250ml","trademark":"牧场","manuName":"乳业","goodsType":"饮品","note":"常温","sale_price":100}}"""

    @Test
    fun localProductStopsLookupBeforeReadingKey() = runBlocking {
        for (source in LookupSource.entries) {
            val result = lookupProduct(
                raw = code,
                source = source,
                localName = { assertEquals(code, it); "本店牛奶" },
                readAppCode = { error("不应读取密钥") },
                aliyun = { _, _, _ -> error("不应请求阿里云") }
            )
            assertEquals(LookupStatus.LOCAL, result.state)
            assertNull(result.item)
        }
    }

    @Test
    fun defaultSourceIsOfflineAndBlankKeyDoesNotCallNetwork() = runBlocking {
        val default = LookupSource.fromSetting(null)
        assertEquals(LookupSource.OFFLINE, default)
        for (source in listOf(default, LookupSource.ALIYUN)) {
            val result = lookupProduct(
                raw = code,
                source = source,
                localName = { null },
                readAppCode = { check(source == LookupSource.ALIYUN); "  " },
                aliyun = { _, _, _ -> error("未配置") }
            )
            assertEquals(LookupStatus.DISABLED, result.state)
        }
    }

    @Test
    fun validatesAndForwardsCustomHttpsEndpoint() = runBlocking {
        assertEquals(DEFAULT_ALIYUN_ENDPOINT, normalizeAliyunEndpoint(""))
        assertEquals(DEFAULT_ALIYUN_ENDPOINT, normalizeAliyunEndpoint("   "))
        assertEquals(
            "https://proxy.example.com/barcode/query",
            normalizeAliyunEndpoint(" https://proxy.example.com/barcode/query ")
        )
        assertThrows(IllegalArgumentException::class.java) {
            normalizeAliyunEndpoint("http://proxy.example.com/barcode/query")
        }
        assertThrows(IllegalArgumentException::class.java) {
            normalizeAliyunEndpoint("https://")
        }

        val calls = mutableListOf<String>()
        lookupProduct(
            raw = " $code ",
            source = LookupSource.fromSetting("ALIYUN"),
            localName = { calls.add("local:$it"); null },
            readAppCode = { calls.add("key"); " example " },
            readEndpoint = { "https://proxy.example.com/barcode/query" },
            aliyun = { barcode, key, endpoint ->
                assertEquals("example", key)
                assertEquals("https://proxy.example.com/barcode/query", endpoint)
                calls.add("aliyun:$barcode")
                aliyunHttpError(403)
            }
        )
        assertEquals(listOf("local:$code", "key", "aliyun:$code"), calls)
        assertEquals("code=$code", barcodeForm(code))
        assertEquals("code=00%2B%26+%3D", barcodeForm("00+& ="))
    }

    @Test
    fun aliyunOnlyQueries13Or14DigitNumericBarcodes() = runBlocking {
        for (valid in listOf(code, code14)) {
            var aliyunCalled = false
            val res = lookupProduct(
                raw = valid,
                source = LookupSource.ALIYUN,
                localName = { null },
                readAppCode = { "secret-key" },
                aliyun = { c, _, _ ->
                    aliyunCalled = true
                    assertEquals(valid, c)
                    LookupResult(LookupStatus.MISSING, "未查到")
                }
            )
            assertTrue("expected Aliyun call for $valid", aliyunCalled)
            assertEquals(LookupStatus.MISSING, res.state)
        }

        val rejected = listOf("1", "00123456", "690123456789", "690123456789012", "690123456789A", "69012345678９0")
        for (bad in rejected) {
            val res = lookupProduct(
                raw = bad,
                source = LookupSource.ALIYUN,
                localName = { null },
                readAppCode = { error("非 13/14 位条码不应读取密钥: $bad") },
                aliyun = { _, _, _ -> error("非 13/14 位条码不应请求阿里云: $bad") }
            )
            assertEquals("expected INVALID for $bad", LookupStatus.INVALID, res.state)
            assertNull(res.item)

            val direct = queryAliyun(bad, "secret-key")
            assertEquals(LookupStatus.INVALID, direct.state)
            assertNull(direct.item)
        }

        // Existing local products and local barcode cache still hit for short barcodes without calling Aliyun.
        val localShort = lookupProduct(
            raw = "00123456",
            source = LookupSource.ALIYUN,
            localName = { "口香糖" },
            readAppCode = { error("本地命中不应读密钥") },
            aliyun = { _, _, _ -> error("本地命中不应请求阿里云") }
        )
        assertEquals(LookupStatus.LOCAL, localShort.state)

        val cachedShort = lookupProduct(
            raw = "00123456",
            source = LookupSource.ALIYUN,
            localName = { null },
            readAppCode = { error("缓存命中不应读密钥") },
            aliyun = { _, _, _ -> error("缓存命中不应请求阿里云") },
            cachedLookup = { LookupItem("口香糖", "15g", "", "", "") }
        )
        assertEquals(LookupStatus.HIT, cachedShort.state)
        assertEquals("口香糖", cachedShort.item?.name)
    }

    @Test
    fun matchedProductReturnsCatalogueFields() {
        val response = parseAliyun(code, success)
        assertEquals(LookupStatus.HIT, response.state)
        assertEquals(LookupItem("牛奶", "250ml", "牧场", "乳业", "饮品", "常温"), response.item)
        assertTrue(response.item!!.notes().contains("常温"))
    }

    @Test
    fun mismatchedMissingAndMalformedResponsesNeverFill() {
        assertEquals(LookupStatus.CHECK, parseAliyun("123456", success).state)
        for (body in listOf(
            "<html>", "null", "[]", "{}", "{", """{"code":200,"data":{}}""",
            success.replace(" 牛奶 ", " "), success.replace(code, "123456")
        )) {
            val result = parseAliyun(code, body)
            assertNull(result.item)
            assertNotEquals(LookupStatus.HIT, result.state)
        }
    }

    @Test
    fun distinguishesBusinessFailuresFromHttpFailures() {
        for ((number, state) in mapOf(
            201 to LookupStatus.MISSING,
            400 to LookupStatus.INVALID,
            500 to LookupStatus.ERROR,
            501 to LookupStatus.ERROR,
            999 to LookupStatus.ERROR
        )) {
            val response = parseAliyun(code, """{"code":$number,"msg":"请稍候"}""")
            assertEquals(state, response.state)
            assertNull(response.item)
            if (number == 999) assertTrue(response.text.contains("请稍候"))
        }
        assertTrue(aliyunHttpError(401).text.contains("AppCode"))
        assertTrue(aliyunHttpError(403).text.contains("AppCode"))
        assertEquals(LookupStatus.LIMIT, aliyunHttpError(429).state)
    }

    @Test
    fun parsesJsonBusinessErrorsReturnedWithNon2xxHttpStatus() {
        val real400Body = """{"data":{},"msg":"条形码[1]不正确，请输入13或14位的国内条形码","success":false,"code":400,"charge":false}"""
        val invalid = parseAliyunHttpError("1", 400, real400Body)
        assertEquals(LookupStatus.INVALID, invalid.state)
        assertNull(invalid.item)
        assertTrue(invalid.text.contains("请输入13或14位的国内条形码"))

        val maintenance = parseAliyunHttpError(code, 500, """{"code":500,"msg":"系统维护"}""")
        assertEquals(LookupStatus.ERROR, maintenance.state)
        assertTrue(maintenance.text.contains("维护"))

        val gateway400 = parseAliyunHttpError(code, 400, "")
        assertEquals(LookupStatus.ERROR, gateway400.state)
        assertTrue(gateway400.text.contains("HTTP 400"))

        val html400 = parseAliyunHttpError(code, 400, "<html>Bad Request</html>")
        assertEquals(LookupStatus.ERROR, html400.state)
        assertTrue(html400.text.contains("HTTP 400"))

        val spoofed = parseAliyunHttpError(code, 400, success)
        assertEquals(LookupStatus.ERROR, spoofed.state)
        assertNull(spoofed.item)

        assertTrue(parseAliyunHttpError(code, 401, real400Body).text.contains("AppCode"))
        assertEquals(LookupStatus.LIMIT, parseAliyunHttpError(code, 429, real400Body).state)
    }

    @Test
    fun barcodeCacheHitAvoidsAllNetworkCallsEvenOffline() = runBlocking {
        val cachedItem = LookupItem("可口可乐", "330ml", "可口可乐", "中粮", "饮料")
        for (source in LookupSource.entries) {
            var savedCalled = false
            val result = lookupProduct(
                raw = " $code ",
                source = source,
                localName = { null },
                readAppCode = { error("命中缓存时不应读取密钥") },
                aliyun = { _, _, _ -> error("命中缓存时不应请求阿里云") },
                cachedLookup = { assertEquals(code, it); cachedItem },
                saveCache = { _, _, _ -> savedCalled = true }
            )
            assertEquals(LookupStatus.HIT, result.state)
            assertEquals(CACHE_HIT_TEXT, result.text)
            assertEquals(cachedItem, result.item)
            assertEquals(false, savedCalled)
        }
    }

    @Test
    fun externalHitPersistsToCacheAndPreventsRepeatQueries() = runBlocking {
        val cache = mutableMapOf<String, LookupItem>()
        var aliyunCalls = 0

        val first = lookupProduct(
            raw = code,
            source = LookupSource.ALIYUN,
            localName = { null },
            readAppCode = { "secret-code" },
            aliyun = { c, _, _ ->
                aliyunCalls++
                parseAliyun(c, success)
            },
            cachedLookup = { cache[it] },
            saveCache = { c, item, _ -> cache[c] = item }
        )
        assertEquals(LookupStatus.HIT, first.state)
        assertEquals(1, aliyunCalls)
        assertEquals("牛奶", cache[code]?.name)

        for (source in LookupSource.entries) {
            val again = lookupProduct(
                raw = code,
                source = source,
                localName = { null },
                readAppCode = { error("不应再次读取密钥") },
                aliyun = { _, _, _ -> aliyunCalls++; error("不应重复查询阿里云") },
                cachedLookup = { cache[it] },
                saveCache = { _, _, _ -> error("缓存命中不应重复写入") }
            )
            assertEquals(LookupStatus.HIT, again.state)
            assertEquals("牛奶", again.item?.name)
        }
        assertEquals(1, aliyunCalls)
    }

    @Test
    fun failedOrMissingLookupNeverPollutesCache() = runBlocking {
        val cache = mutableMapOf<String, LookupItem>()
        val nonHits = listOf(
            LookupResult(LookupStatus.MISSING, "未查到"),
            LookupResult(LookupStatus.ERROR, "失败"),
            LookupResult(LookupStatus.LIMIT, "限流"),
            LookupResult(LookupStatus.CHECK, "需核对")
        )
        for (res in nonHits) {
            lookupProduct(
                raw = code,
                source = LookupSource.ALIYUN,
                localName = { null },
                readAppCode = { "secret" },
                aliyun = { _, _, _ -> res },
                cachedLookup = { cache[it] },
                saveCache = { c, item, _ -> cache[c] = item }
            )
        }
        assertTrue(cache.isEmpty())
    }

    @Test
    fun notesDoesNotDoublePrefixMigratedRemark() {
        val migrated = LookupItem("水", "550ml", "", "", "", "品牌：农夫山泉；厂商：农夫山泉")
        assertEquals("品牌：农夫山泉；厂商：农夫山泉", migrated.notes())
        val plain = LookupItem("水", "550ml", "", "", "", "常温保存")
        assertEquals("备注：常温保存", plain.notes())
    }
}
