package com.quickpos.app.data

import com.quickpos.app.data.db.BarcodeCache
import com.quickpos.app.data.db.Category
import com.quickpos.app.data.db.Product
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.StringReader

class PinyinAndCatalogCsvTest {
    @Test
    fun loadsOfflinePinyinDictionaryAndBuildsIndices() {
        assertTrue("Offline CJK pinyin table should load from classpath", Pinyin.isLoaded())
        assertEquals("nongfushanquan", Pinyin.toFull("农夫山泉"))
        assertEquals("nfsq", Pinyin.toAbbr("农夫山泉"))
        assertEquals("zhonghua", Pinyin.toFull("中华"))
        assertEquals("zh", Pinyin.toAbbr("中华"))
        assertEquals("xuanhemen", Pinyin.toFull("炫赫门"))
        assertEquals("xhm", Pinyin.toAbbr("炫赫门"))
        assertEquals("huanghelou", Pinyin.toFull("黄鹤楼"))
        assertEquals("hhl", Pinyin.toAbbr("黄鹤楼"))

        // Polyphone & ü (v/u) variants
        val greenTea = Pinyin.buildIndex("东方树叶（绿茶）", "500ml", "饮料", "茶饮料")
        assertTrue(greenTea.full.contains("lvcha"))
        assertTrue(greenTea.full.contains("lucha"))
        assertTrue(greenTea.abbr.contains("dfsylc"))

        val changbai = Pinyin.buildIndex("长白山（硬红）", "84mm", "香烟", "单盒")
        assertTrue(changbai.full.contains("changbaishan"))
        assertTrue(changbai.full.contains("zhangbaishan"))
        assertTrue(changbai.abbr.contains("cbs"))
        assertTrue(changbai.abbr.contains("zbs"))
    }

    @Test
    fun supportsFuzzyAndPinyinMatching() {
        val water = Product(
            barcode = "6921168509256",
            name = "农夫山泉 饮用天然水",
            specification = "550ml",
            remark = "品牌：农夫山泉；厂商：农夫山泉股份有限公司"
        )
        val coke = Product(
            barcode = "6928804011142",
            name = "可口可乐 无糖汽水",
            specification = "500ml",
            remark = "品牌：可口可乐"
        )
        val cig = Product(
            barcode = "6901028075770",
            name = "中华（软）",
            specification = "84mm 粗支软盒 20支",
            remark = "品牌：中华；厂商：上海烟草集团"
        )
        val tea = Product(
            barcode = "6921168593569",
            name = "农夫山泉 东方树叶（绿茶）",
            specification = "500ml",
            remark = "品牌：农夫山泉"
        )

        fun hit(q: String, p: Product, major: String, sub: String) =
            Pinyin.matches(q, p.barcode, p.name, p.specification, major, sub, p.remark)

        assertTrue(hit("nongfu", water, "饮料", "饮用水"))
        assertTrue(hit("nongfushanquan", water, "饮料", "饮用水"))
        assertTrue(hit("nfsq", water, "饮料", "饮用水"))
        assertTrue(hit("NFSQ", water, "饮料", "饮用水"))
        assertTrue(hit("zh", cig, "香烟", "单盒"))
        assertTrue(hit("zhonghua", cig, "香烟", "单盒"))
        assertTrue(hit("dfsy", tea, "饮料", "茶饮料"))
        assertTrue(hit("lvcha", tea, "饮料", "茶饮料"))
        assertTrue(hit("lucha", tea, "饮料", "茶饮料"))

        assertTrue(hit("kkl", coke, "饮料", "碳酸与气泡水"))
        assertTrue(hit("kkkl", coke, "饮料", "碳酸与气泡水"))
        assertTrue(hit("农水", water, "饮料", "饮用水"))
        assertTrue(hit("中软", cig, "香烟", "单盒"))
        assertTrue(hit("东绿", tea, "饮料", "茶饮料"))

        assertTrue(hit("农夫 550", water, "饮料", "饮用水"))
        assertTrue(hit("nf 550", water, "饮料", "饮用水"))
        assertTrue(hit("zh 软", cig, "香烟", "单盒"))
        assertTrue(hit("xiangyan danhe", cig, "香烟", "单盒"))
        assertTrue(hit("09256", water, "饮料", "饮用水"))
        assertTrue(hit("6901028", cig, "香烟", "单盒"))

        assertFalse(hit("zhonghua", water, "饮料", "饮用水"))
        assertFalse(hit("雪碧", coke, "饮料", "碳酸与气泡水"))
        assertFalse(hit("农夫 整条", water, "饮料", "饮用水"))
    }

    @Test
    fun buildsParameterizedCatalogFilterQueries() {
        val majorOnly = buildCatalogQuery(CatalogFilter(majorCategoryId = 10L), 61, 0)
        assertTrue(majorOnly.sql.contains("p.category_id = ? OR c.parent_id = ?"))
        assertEquals(4, majorOnly.argCount)

        val subOnly = buildCatalogQuery(CatalogFilter(majorCategoryId = 10L, subCategoryId = 25L), 61, 60)
        assertTrue(subOnly.sql.contains("AND p.category_id = ?"))
        assertEquals(3, subOnly.argCount)

        val uncategorized = buildCatalogQuery(CatalogFilter(majorCategoryId = UNCATEGORIZED_CATEGORY_ID), 61, 0)
        assertTrue(uncategorized.sql.contains("AND p.category_id IS NULL"))

        val searchQuery = buildCatalogQuery(CatalogFilter(term = "nfsq 550", sort = CatalogSort.PRICE), 61, 0)
        assertTrue(searchQuery.sql.contains("instr(p.pinyin_full, ?) > 0"))
        assertTrue(searchQuery.sql.contains("instr(p.pinyin_abbr, ?) > 0"))
        assertTrue(searchQuery.sql.contains("p.sale_price, p.id"))

        val countQuery = buildCatalogCountQuery(CatalogFilter(term = "中华", majorCategoryId = 2L))
        assertTrue(countQuery.sql.startsWith("SELECT COUNT(*)"))

        val idsQuery = buildCatalogMatchingIdsQuery(CatalogFilter(term = "中华", majorCategoryId = 2L))
        assertTrue(idsQuery.sql.startsWith("SELECT p.id"))
        assertTrue(idsQuery.sql.endsWith("ORDER BY p.id"))
        assertEquals(countQuery.argCount, idsQuery.argCount)
    }

    @Test
    fun plansNewAndLegacyCsvFormatsAndValidatesBundledCatalog() {
        val existingCats = listOf(
            Category(id = 1, name = "饮料", parent_id = 0),
            Category(id = 2, name = "茶饮料", parent_id = 1)
        )
        val existingProduct = Product(
            id = 10,
            barcode = "6900000000001",
            name = "茉莉绿茶",
            sale_price = 400,
            category_id = 2,
            specification = "500ml",
            unit = "瓶",
            remark = "常卖"
        )

        val newCsv = buildString {
            appendLine(columns.joinToString(","))
            appendLine("6900000000001,茉莉绿茶,4.00,饮料,茶饮料,500ml,瓶,常卖")
            appendLine("6900000000002,中华（软）,65.00,香烟,单盒,84mm,盒,备注")
            appendLine("6900000000003,缺大分类,5.00,,单盒,84mm,盒,")
        }
        val newPlan = planCsv(
            reader = StringReader(newCsv),
            defaultUnit = "件",
            lookupProduct = { if (it == existingProduct.barcode) existingProduct else null },
            allCategories = existingCats
        )
        assertEquals(1, newPlan.newCount)
        assertEquals(0, newPlan.updates)
        assertEquals(1, newPlan.skipped)
        assertEquals(1, newPlan.errors)
        assertEquals("香烟", newPlan.rows.single().majorCategory)
        assertEquals("单盒", newPlan.rows.single().subCategory)

        val legacy9Csv = buildString {
            appendLine(legacyCostTwoLevelColumns.joinToString(","))
            appendLine("6900000000001,茉莉绿茶,4.00,2.50,饮料,茶饮料,500ml,瓶,常卖")
            appendLine("6900000000007,旧9列商品,8.00,5.50,饮料,饮用水,550ml,瓶,含进价列")
        }
        val legacy9Plan = planCsv(
            reader = StringReader(legacy9Csv),
            defaultUnit = "件",
            lookupProduct = { if (it == existingProduct.barcode) existingProduct else null },
            allCategories = existingCats
        )
        assertEquals(1, legacy9Plan.newCount)
        assertEquals(0, legacy9Plan.updates)
        assertEquals(1, legacy9Plan.skipped)
        assertEquals(0, legacy9Plan.errors)
        assertEquals("饮料", legacy9Plan.rows.single().majorCategory)
        assertEquals("饮用水", legacy9Plan.rows.single().subCategory)
        assertEquals("含进价列", legacy9Plan.rows.single().product.remark)

        val legacy12Csv = buildString {
            appendLine(legacyTwoLevelColumns.joinToString(","))
            appendLine("6900000000001,茉莉绿茶,4.00,,饮料,茶饮料,500ml,瓶,10,2,常卖,1")
            appendLine("6900000000008,旧两级商品,6.00,,饮料,饮用水,550ml,瓶,5,1,冷饮,0")
        }
        val legacy12Plan = planCsv(
            reader = StringReader(legacy12Csv),
            defaultUnit = "件",
            lookupProduct = { if (it == existingProduct.barcode) existingProduct else null },
            allCategories = existingCats
        )
        assertEquals(1, legacy12Plan.newCount)
        assertEquals(0, legacy12Plan.updates)
        assertEquals(1, legacy12Plan.skipped)
        assertEquals(0, legacy12Plan.errors)
        assertEquals("冷饮", legacy12Plan.rows.single().product.remark)

        val legacyCsv = buildString {
            appendLine(legacyColumns.joinToString(","))
            appendLine("6900000000001,茉莉绿茶,4.00,,茶饮料,500ml,瓶,10,2,常卖,1")
            appendLine("6900000000009,旧模板商品,3.00,,零食,100g,袋,5,1,,1")
        }
        val legacyPlan = planCsv(
            reader = StringReader(legacyCsv),
            defaultUnit = "件",
            lookupProduct = { if (it == existingProduct.barcode) existingProduct else null },
            allCategories = existingCats
        )
        assertEquals(1, legacyPlan.newCount)
        assertEquals(0, legacyPlan.updates)
        assertEquals(1, legacyPlan.skipped)
        assertEquals(0, legacyPlan.errors)
        assertEquals("零食", legacyPlan.rows.single().majorCategory)
        assertEquals("", legacyPlan.rows.single().subCategory)

        // Validate bundled samples/国内商品库.csv (all 9 supermarket categories)
        val catalogFile = listOf(File("../samples/国内商品库.csv"), File("samples/国内商品库.csv"))
            .firstOrNull { it.isFile }
        assertNotNull("Expected samples/国内商品库.csv to exist", catalogFile)
        val fullPlan = catalogFile!!.bufferedReader(Charsets.UTF_8).use { reader ->
            planCsv(reader, "件", { null }, emptyList())
        }
        assertEquals(2149, fullPlan.newCount)
        assertEquals(0, fullPlan.errors)
        assertEquals(0, fullPlan.skipped)
        assertEquals(
            setOf("饮料", "香烟", "零食", "酒水", "日用百货", "粮油调味", "个人洗护", "家居清洁", "冲调饮品"),
            fullPlan.rows.map { it.majorCategory }.toSet()
        )
        assertEquals(38, fullPlan.rows.map { it.majorCategory to it.subCategory }.toSet().size)
        assertTrue(fullPlan.rows.all { it.subCategory.isNotBlank() })

        fun assertRowHit(barcode: String, vararg queries: String) {
            val row = fullPlan.rows.first { it.product.barcode == barcode }
            for (q in queries) {
                assertTrue(
                    "Expected query '$q' to match ${row.product.name}",
                    Pinyin.matches(
                        q,
                        row.product.barcode,
                        row.product.name,
                        row.product.specification,
                        row.majorCategory,
                        row.subCategory,
                        row.product.remark
                    )
                )
            }
        }
        assertRowHit("6901035603584", "qdpj", "qingdaopijiu", "青岛 500")
        assertRowHit("6922266439728", "qf rc", "qingfeng", "清风 200抽")
        assertRowHit("6902265751502", "ht jb", "haitian shengchou", "海天 生抽")
        assertRowHit("6901070600579", "ynby yg", "yunnanbaiyao", "白药 180g")
        assertRowHit("6902022134357", "lyl xyy", "lanyueliang xiyiye", "蓝月亮 2kg")
        assertRowHit("6938888888813", "xpp nc", "xiangpiaopiao naicha", "香飘飘 椰果")
        assertRowHit("6935284471076", "wl mys", "weilong moyushuang")
        assertRowHit("6902890227687", "sh wzw")
    }

    @Test
    fun barcodeCacheImportAcceptsStandardAndProductCsvFormatsAndMatchesCategories() {
        val standardCacheCsv = buildString {
            appendLine(barcodeCacheColumns.joinToString(","))
            appendLine("6900000000101,标准缓存商品,500ml,品牌A,厂商A,饮料/饮用水,普通备注")
        }
        val stdPlan = planBarcodeCacheCsv(StringReader(standardCacheCsv)) { null }
        assertEquals(1, stdPlan.newCount)
        assertEquals(0, stdPlan.errors)
        assertEquals("品牌A", stdPlan.rows.single().brand)
        assertEquals("饮料/饮用水", stdPlan.rows.single().category)

        val product8Csv = buildString {
            appendLine(columns.joinToString(","))
            appendLine("6900000000201,无售价测试商品,,饮料,茶饮料,500ml,瓶,品牌：测试牌；厂商：测试厂；常卖")
            appendLine("6900000000202,有售价测试商品,3.50,零食,膨化与薯片,70g,袋,品牌：乐事；厂商：百事食品；参考零售价")
        }
        val p8Plan = planBarcodeCacheCsv(StringReader(product8Csv)) { null }
        assertEquals(2, p8Plan.newCount)
        assertEquals(0, p8Plan.errors)
        assertEquals("测试牌", p8Plan.rows[0].brand)
        assertEquals("测试厂", p8Plan.rows[0].firm)
        assertEquals("饮料/茶饮料", p8Plan.rows[0].category)
        assertEquals("常卖", p8Plan.rows[0].note)
        assertEquals("乐事", p8Plan.rows[1].brand)
        assertEquals("零食/膨化与薯片", p8Plan.rows[1].category)
        assertEquals("参考零售价 3.50元/袋", p8Plan.rows[1].note)

        val legacy9CacheCsv = buildString {
            appendLine(legacyCostTwoLevelColumns.joinToString(","))
            appendLine("6900000000299,旧9列缓存商品,4.50,3.00,饮料,饮用水,550ml,瓶,品牌：农夫；厂商：农夫；参考零售价")
        }
        val l9Plan = planBarcodeCacheCsv(StringReader(legacy9CacheCsv)) { null }
        assertEquals(1, l9Plan.newCount)
        assertEquals(0, l9Plan.errors)
        assertEquals("饮料/饮用水", l9Plan.rows.single().category)
        assertEquals("农夫", l9Plan.rows.single().brand)
        assertEquals("参考零售价 4.50元/瓶", l9Plan.rows.single().note)

        val legacy12Csv = buildString {
            appendLine(legacyTwoLevelColumns.joinToString(","))
            appendLine("6900000000301,旧12列商品,5.00,,酒水,啤酒,500ml,瓶,10,2,品牌：青岛；厂商：青岛啤酒；参考零售价,1")
        }
        val l12Plan = planBarcodeCacheCsv(StringReader(legacy12Csv)) { null }
        assertEquals(1, l12Plan.newCount)
        assertEquals(0, l12Plan.errors)
        assertEquals("酒水/啤酒", l12Plan.rows.single().category)
        assertEquals("青岛", l12Plan.rows.single().brand)

        val legacy11Csv = buildString {
            appendLine(legacyColumns.joinToString(","))
            appendLine("6900000000401,旧11列商品,6.00,,茶饮料,500ml,瓶,10,2,冷饮,1")
        }
        val l11Plan = planBarcodeCacheCsv(StringReader(legacy11Csv)) { null }
        assertEquals(1, l11Plan.newCount)
        assertEquals(0, l11Plan.errors)
        assertEquals("茶饮料", l11Plan.rows.single().category)
        assertEquals("冷饮", l11Plan.rows.single().note)

        // Real samples/国内商品库.csv (2,149 rows) imports into barcode_cache with 0 errors and is idempotent
        val catalogFile = listOf(File("../samples/国内商品库.csv"), File("samples/国内商品库.csv"))
            .firstOrNull { it.isFile }
        assertNotNull("Expected samples/国内商品库.csv to exist", catalogFile)
        val cachePlan = catalogFile!!.bufferedReader(Charsets.UTF_8).use { reader ->
            planBarcodeCacheCsv(reader) { null }
        }
        assertEquals(2149, cachePlan.newCount)
        assertEquals(0, cachePlan.updates)
        assertEquals(0, cachePlan.skipped)
        assertEquals(0, cachePlan.errors)

        val water = cachePlan.rows.first { it.barcode == "6921168509256" }
        assertEquals("农夫山泉 饮用天然水", water.name)
        assertEquals("550ml", water.specification)
        assertEquals("农夫山泉", water.brand)
        assertEquals("农夫山泉股份有限公司", water.firm)
        assertEquals("饮料/饮用水", water.category)
        assertEquals("参考零售价 2.00元/瓶", water.note)

        val cig = cachePlan.rows.first { it.barcode == "6901028075770" }
        assertEquals("中华", cig.brand)
        assertEquals("香烟/单盒", cig.category)
        assertTrue(cig.note.contains("小盒条码"))
        assertTrue(cig.note.contains("参考指导价"))

        val cacheMap: Map<String, BarcodeCache> = cachePlan.rows.associateBy { it.barcode }
        val rePlan = catalogFile.bufferedReader(Charsets.UTF_8).use { reader ->
            planBarcodeCacheCsv(reader) { cacheMap[it] }
        }
        assertEquals(0, rePlan.newCount)
        assertEquals(0, rePlan.updates)
        assertEquals(2149, rePlan.skipped)
        assertEquals(0, rePlan.errors)

        val cats = listOf(
            Category(id = 1, name = "饮料", parent_id = 0),
            Category(id = 2, name = "饮用水", parent_id = 1),
            Category(id = 3, name = "茶饮料", parent_id = 1),
            Category(id = 4, name = "香烟", parent_id = 0),
            Category(id = 5, name = "单盒", parent_id = 4),
            Category(id = 6, name = "日用百货", parent_id = 0),
            Category(id = 7, name = "单盒", parent_id = 6)
        )
        assertEquals(2L, matchCategoryId("饮料/饮用水", cats))
        assertEquals(2L, matchCategoryId("饮料 · 饮用水", cats))
        assertEquals(5L, matchCategoryId("香烟/单盒", cats))
        assertEquals(7L, matchCategoryId("日用百货/单盒", cats))
        assertEquals(1L, matchCategoryId("饮料/不存在的小类", cats))
        assertEquals(3L, matchCategoryId("未建大类/茶饮料", cats))
        assertEquals(1L, matchCategoryId("饮料", cats))
        assertNull(matchCategoryId("完全不存在/小类", cats))
    }
}
