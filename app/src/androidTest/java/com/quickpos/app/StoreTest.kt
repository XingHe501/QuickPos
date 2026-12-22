package com.quickpos.app

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.quickpos.app.data.CatalogFilter
import com.quickpos.app.data.Repository
import com.quickpos.app.data.StoreFiles
import com.quickpos.app.data.UNCATEGORIZED_CATEGORY_ID
import com.quickpos.app.data.add
import com.quickpos.app.data.addManual
import com.quickpos.app.data.applyBarcodeCachePlan
import com.quickpos.app.data.applyPlan
import com.quickpos.app.data.barcodeCacheColumns
import com.quickpos.app.data.batch
import com.quickpos.app.data.buildCatalogQuery
import com.quickpos.app.data.change
import com.quickpos.app.data.changeManual
import com.quickpos.app.data.checkout
import com.quickpos.app.data.clear
import com.quickpos.app.data.columns
import com.quickpos.app.data.csvRecords
import com.quickpos.app.data.db.Category
import com.quickpos.app.data.db.Product
import com.quickpos.app.data.db.QuickItem
import com.quickpos.app.data.db.StoreDb
import com.quickpos.app.data.db.Summary
import com.quickpos.app.data.db.TOMBSTONE_PRODUCT
import com.quickpos.app.data.enqueue
import com.quickpos.app.data.exportCsv
import com.quickpos.app.data.legacyColumns
import com.quickpos.app.data.manualPieces
import com.quickpos.app.data.manualTotal
import com.quickpos.app.data.pieces
import com.quickpos.app.data.planBarcodeCacheCsv
import com.quickpos.app.data.planCsv
import com.quickpos.app.data.reorderQuickItems
import com.quickpos.app.data.saveQuickItem
import com.quickpos.app.data.seedDefaultQuickItemsIfNeeded
import com.quickpos.app.data.total
import com.quickpos.app.data.undo
import com.quickpos.app.sync.applySyncPlan
import com.quickpos.app.sync.exportSyncJson
import com.quickpos.app.sync.exportSyncPayload
import com.quickpos.app.sync.planSync
import com.quickpos.app.ui.catalog.GoodsSelectionState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.StringReader
import java.io.StringWriter
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class StoreTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var repo: Repository
    private val dao get() = repo.dao

    private fun open() {
        repo = Repository(Room.databaseBuilder(context, StoreDb::class.java, "test-register.db").build())
    }

    @Before
    fun setup() {
        context.deleteDatabase("test-register.db")
        open()
    }

    @After
    fun cleanup() {
        repo.db.close()
        context.deleteDatabase("test-register.db")
    }

    private fun product(n: Int) = Product(barcode = n.toString().padStart(13, '0'), name = "测试$n", sale_price = n * 10L)

    @Test
    fun permissionBoundary() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val perms = app.packageManager.getPackageInfo(
            app.packageName,
            android.content.pm.PackageManager.GET_PERMISSIONS
        ).requestedPermissions.orEmpty()
        assertTrue(perms.contains("android.permission.INTERNET"))
        assertTrue(perms.contains("android.permission.CAMERA"))
        assertFalse(perms.contains("android.permission.ACCESS_NETWORK_STATE"))
        assertFalse(perms.contains("android.permission.READ_EXTERNAL_STORAGE"))
        assertFalse(perms.contains("android.permission.WRITE_EXTERNAL_STORAGE"))
        assertFalse(perms.contains("android.permission.ACCESS_FINE_LOCATION"))
    }

    @Test
    fun continuousEntryAndRecovery() {
        repeat(50) { repo.save(product(it + 1)) }
        assertTrue(runCatching { repo.save(product(1)) }.isFailure)
        val p = dao.lookup("0000000000001")!!
        repeat(100) { repo.add(if (it % 2 == 0) p else dao.lookup(product(2).barcode)!!) }
        assertEquals(100L, dao.basket().pieces())
        assertEquals(1500L, dao.basket().total())
        repo.db.close()
        open()
        assertEquals(100L, dao.basket().pieces())
        repo.undo()
        assertEquals(99L, dao.basket().pieces())
        repo.enqueue("0000")
        assertFalse(repo.enqueue("0000"))
        assertEquals(1, dao.pending().size)
        dao.edit(dao.pending().first().copy(name = "水", price = "0.10"))
        repo.batch(null)
        assertEquals(10L, dao.lookup("0000")!!.sale_price)
    }

    @Test
    fun transactionAndSnapshot() = runBlocking {
        val p = repo.save(product(1))
        repo.add(p)
        repo.add(repo.save(product(2)))
        val expected = dao.basket()
        assertEquals(30L, expected.total())
        val pool = Executors.newFixedThreadPool(2)
        val results = (1..2).map { pool.submit<Boolean> { runCatching { repo.checkout(expected) }.isSuccess } }
        assertEquals(1, results.count { it.get(10, TimeUnit.SECONDS) })
        pool.shutdown()
        assertTrue(dao.basket().isEmpty())
        repo.save(dao.byId(p.id)!!.copy(name = "新名称", sale_price = 888))
        val order = dao.orders(0, Long.MAX_VALUE, 0).first().single()
        assertEquals(30L, order.payable_amount)
        val line = dao.lines(order.id).first().single { it.product_id == p.id }
        assertEquals("测试1", line.product_name)
        assertEquals(10L, line.sale_price)
    }

    @Test
    fun oneTapCheckoutRecordsOnlyDisplayedCart() = runBlocking {
        val first = repo.save(product(1))
        repo.add(first)
        val stale = dao.basket()
        repo.add(repo.save(product(2)))
        val rows = dao.basket()
        assertTrue(runCatching { repo.checkout(stale) }.isFailure)
        assertEquals(rows, dao.basket())
        val sale = repo.checkout(rows)
        assertTrue(dao.basket().isEmpty())
        assertNull(dao.latest())
        assertTrue(runCatching { repo.checkout(rows) }.isFailure)
        assertEquals(sale, dao.orders(0, Long.MAX_VALUE, 0).first().single())
        assertEquals(30L, sale.total_amount)
        assertEquals(30L, sale.payable_amount)
        assertEquals(30L, sale.received_amount)
        assertEquals(0L, sale.discount_amount)
        assertEquals(0L, sale.change_amount)
        assertEquals(2L, sale.total_quantity)
        assertEquals(listOf(10L, 20L), dao.lines(sale.id).first().map { it.subtotal }.sorted())
        repo.add(first)
        repo.checkout(dao.basket())
        assertEquals(Summary(40L, 3L, 2L), dao.summary(0, Long.MAX_VALUE).first())
    }

    @Test
    fun salesExportKeepsExactAmountsAndLeadingZeros() = runBlocking {
        val product = repo.save(product(1))
        repo.add(product)
        repo.add(product)
        repo.checkout(dao.basket())
        repo.add(product)
        repo.checkout(dao.basket())
        assertEquals(Summary(30L, 3L, 2L), dao.summary(0, Long.MAX_VALUE).first())
        assertEquals(3L, dao.best(0, Long.MAX_VALUE).first().single().quantity)
        val out = StringWriter()
        repo.exportCsv(out, "销售")
        val rows = csvRecords(StringReader(out.toString())).toList()
        assertEquals(3, rows.size)
        assertEquals(
            listOf("订单号", "时间", "条码", "商品名称", "规格", "单位", "单价", "数量", "小计", "分摊优惠", "折后小计", "订单应收", "订单实收", "找零"),
            rows.first()
        )
        assertTrue(rows.all { it.size == 14 })
        assertEquals(product.barcode, rows[1][2])
        assertEquals(listOf("0.10", "2", "0.20", "0.00", "0.20", "0.20", "0.20", "0.00"), rows[1].drop(6))
    }

    @Test
    fun injectedWriteFailureRollsBack() {
        val p = repo.save(product(1))
        repo.add(p)
        val expected = dao.basket()
        val sql = repo.db.openHelper.writableDatabase
        sql.execSQL("CREATE TRIGGER abort_clear BEFORE DELETE ON cart_items BEGIN SELECT RAISE(ABORT, 'test failure'); END")
        assertTrue(runCatching { repo.checkout(expected) }.isFailure)
        assertEquals(expected, dao.basket())
        sql.query("SELECT COUNT(*) FROM orders").use {
            it.moveToFirst()
            assertEquals(0, it.getInt(0))
        }
        assertNotNull(dao.latest())
    }

    @Test
    fun importValidateAndBackup() = runBlocking {
        repo.save(product(1))
        val csv = columns.joinToString(",") + "\n0000000000001,农夫山泉饮用天然水,3.20,饮料,饮用水,550ml,瓶,\n0001,中华软,65.00,香烟,单盒,84mm,盒,\n0001,中华软,65.00,香烟,单盒,84mm,盒,\n002,坏价格,-3,,,,,\n003,,10,,,,,\n"
        val plan = repo.planCsv(StringReader(csv))
        assertEquals(listOf(1, 1, 1, 2), listOf(plan.newCount, plan.updates, plan.skipped, plan.errors))
        repo.applyPlan(plan)
        val drinkMajor = dao.categoryByParentAndName(0L, "饮料")!!
        val waterSub = dao.categoryByParentAndName(drinkMajor.id, "饮用水")!!
        val smokeMajor = dao.categoryByParentAndName(0L, "香烟")!!
        assertEquals(listOf("0000000000001"), dao.catalog(buildCatalogQuery(CatalogFilter(majorCategoryId = drinkMajor.id), 61, 0)).first().map { it.barcode })
        assertEquals(listOf("0000000000001"), dao.catalog(buildCatalogQuery(CatalogFilter(majorCategoryId = drinkMajor.id, subCategoryId = waterSub.id), 61, 0)).first().map { it.barcode })
        assertEquals(listOf("0001"), dao.catalog(buildCatalogQuery(CatalogFilter(majorCategoryId = smokeMajor.id), 61, 0)).first().map { it.barcode })
        assertEquals(listOf("0000000000001"), dao.catalog(buildCatalogQuery(CatalogFilter(term = "nfsq"), 61, 0)).first().map { it.barcode })
        assertEquals(listOf("0000000000001"), dao.catalog(buildCatalogQuery(CatalogFilter(term = "农水"), 61, 0)).first().map { it.barcode })
        assertEquals(listOf("0001"), dao.catalog(buildCatalogQuery(CatalogFilter(term = "zhonghua"), 61, 0)).first().map { it.barcode })
        assertTrue(dao.catalog(buildCatalogQuery(CatalogFilter(majorCategoryId = UNCATEGORIZED_CATEGORY_ID), 61, 0)).first().isEmpty())
        val legacyCsv = legacyColumns.joinToString(",") + "\n0009,旧表零食,2.10,,零食,,盒,,,,1\n"
        val legacyPlan = repo.planCsv(StringReader(legacyCsv))
        assertEquals(listOf(1, 0, 0, 0), listOf(legacyPlan.newCount, legacyPlan.updates, legacyPlan.skipped, legacyPlan.errors))
        repo.applyPlan(legacyPlan)
        val exported = StringWriter()
        repo.exportCsv(exported, "商品")
        val exportedRows = csvRecords(StringReader(exported.toString())).toList()
        assertEquals(columns, exportedRows.first())
        assertTrue(exportedRows.any { it[0] == "0000000000001" && it[3] == "饮料" && it[4] == "饮用水" })
        repo.add(dao.lookup("0009")!!)
        repo.enqueue("0002")
        val files = StoreFiles(context, repo)
        val backup = File(context.cacheDir, "register-test.qsb")
        try {
            files.write(backup)
            files.verify(backup)
            repo.clear()
            dao.dequeue("0002")
            repo.tx { files.load(backup, repo.db.openHelper.writableDatabase) }
            assertEquals(210L, dao.basket().total())
            assertEquals(1, dao.pending().size)
            backup.writeBytes(backup.readBytes().dropLast(1).toByteArray())
            assertTrue(runCatching { files.verify(backup) }.isFailure)
            assertEquals(210L, dao.basket().total())
        } finally {
            backup.delete()
        }
    }

    @Test
    fun mixedBillingAndJsonTimestampSync() = runBlocking {
        val coke = repo.save(product(1).copy(name = "可乐", sale_price = 300))
        val bag = repo.saveQuickItem(QuickItem(name = "塑料袋", price = 50))
        val cokeRow = repo.add(coke)
        val m3 = repo.addManual(300, "手输金额")
        val m5 = repo.addManual(500, "手输金额")
        val bagRow = repo.addManual(bag.price, bag.name, bag.id)
        assertTrue(cokeRow.touched < m3.touched)
        assertTrue(m3.touched < m5.touched)
        assertTrue(m5.touched < bagRow.touched)
        repo.change(coke.id, setTo = 2)
        repo.change(coke.id, delta = -1)
        repo.changeManual(m5.id, setTo = 3)
        repo.add(coke)
        repo.change(coke.id, delta = -1)
        repo.addManual(bag.price, bag.name, bag.id)
        repo.changeManual(bagRow.id, delta = -1)
        assertEquals(cokeRow.touched, dao.cartRow(coke.id)!!.touched)
        assertEquals(m5.touched, dao.manualRow(m5.id)!!.touched)
        assertEquals(bagRow.touched, dao.manualRow(bagRow.id)!!.touched)
        assertEquals(300L, dao.basket().total())
        assertEquals(1850L, dao.manualBasket().manualTotal())
        assertEquals(5L, dao.manualBasket().manualPieces())
        val sale = repo.checkout(dao.basket(), dao.manualBasket())
        assertEquals(2150L, sale.payable_amount)
        assertEquals(6L, sale.total_quantity)
        assertTrue(dao.basket().isEmpty())
        assertTrue(dao.manualBasket().isEmpty())
        assertEquals(1, dao.allActiveProducts().size)

        val exported = exportSyncJson(repo)
        val latest = dao.byId(coke.id)!!
        repo.save(latest.copy(sale_price = 350))
        val keepPlan = planSync(repo, exported, overwriteOlder = false)
        assertEquals(0, keepPlan.updated)
        assertEquals(1, keepPlan.skippedLocalNewer)
        val forcePlan = planSync(repo, exported, overwriteOlder = true)
        assertEquals(1, forcePlan.updated)
        applySyncPlan(repo, forcePlan)
        assertEquals(300L, dao.lookup(coke.barcode)!!.sale_price)
        assertNotNull(m3.id)
    }

    @Test
    fun barcodeEditDefaultsAndQuickReorder() {
        assertFalse(repo.prefs().hidScanner)
        assertFalse(repo.prefs().posQuickEntry)
        assertEquals(0L, repo.prefs().cooldown)
        assertEquals(200L, repo.prefs().gap)
        repo.settings { it.copy(posQuickEntry = true, gap = 750L) }
        assertTrue(repo.prefs().posQuickEntry)
        assertEquals(750L, repo.prefs().gap)
        val gapBackup = File(context.cacheDir, "custom-gap-test.qsb")
        try {
            val files = StoreFiles(context, repo)
            files.write(gapBackup)
            files.verify(gapBackup)
        } finally {
            gapBackup.delete()
        }
        val a = repo.save(product(1).copy(barcode = "690001", name = "矿泉水", sale_price = 200))
        val b = repo.save(product(2).copy(barcode = "690002", name = "雪碧", sale_price = 300))
        repo.add(a)
        assertTrue(runCatching { repo.save(a.copy(barcode = "690002")) }.isFailure)
        val renamed = repo.save(a.copy(barcode = "690099"))
        assertNull(dao.lookup("690001"))
        assertEquals(a.id, dao.lookup("690099")!!.id)
        assertEquals("690099", dao.cartRow(a.id)!!.barcode)
        repo.delete(b)
        val reused = repo.save(renamed.copy(barcode = "690002"))
        assertEquals(a.id, dao.lookup("690002")!!.id)
        assertEquals("690002", reused.barcode)

        val q1 = repo.saveQuickItem(QuickItem(name = "A", price = 100))
        val q2 = repo.saveQuickItem(QuickItem(name = "B", price = 200))
        val q3 = repo.saveQuickItem(QuickItem(name = "C", price = 300))
        repo.reorderQuickItems(listOf(q3.id, q1.id, q2.id))
        assertEquals(listOf("C", "A", "B"), dao.quickItemList().map { it.name })
    }

    @Test
    fun barcodeCacheSurvivesDeleteSyncsDeletionsAndQsbBackup() {
        val cacheWrite = repo.saveBarcodeCache(
            barcode = "6901234567890",
            name = "可口可乐",
            specification = "330ml",
            brand = "可口可乐",
            firm = "中粮",
            category = "饮料",
            note = "常温",
            source = "aliyun"
        )
        assertNotNull(cacheWrite)
        assertTrue(cacheWrite!!.changed)
        assertFalse(
            repo.saveBarcodeCache(
                barcode = "6901234567890",
                name = "可口可乐",
                specification = "330ml",
                brand = "可口可乐",
                firm = "中粮",
                category = "饮料",
                note = "常温",
                source = "aliyun"
            )!!.changed
        )

        val coke = repo.save(Product(barcode = "6901234567890", name = "可口可乐", sale_price = 300))
        val snapshotBeforeDelete = exportSyncJson(repo)

        context.deleteDatabase("test-device-b.db")
        val dbB = Room.databaseBuilder(context, StoreDb::class.java, "test-device-b.db").build()
        try {
            val repoB = Repository(dbB)
            val initPlan = planSync(repoB, snapshotBeforeDelete)
            assertEquals(1, initPlan.added)
            assertEquals(1, initPlan.cacheAdded)
            applySyncPlan(repoB, initPlan)
            assertNotNull(repoB.dao.lookup("6901234567890")?.takeUnless { it.deleted })
            assertEquals("可口可乐", repoB.dao.barcodeCache("6901234567890")?.name)

            repo.delete(coke)
            assertTrue(dao.allActiveProducts().isEmpty())
            assertNotNull(dao.tombstone(TOMBSTONE_PRODUCT, "6901234567890"))
            assertEquals("可口可乐", dao.barcodeCache("6901234567890")?.name)

            val snapshotAfterDelete = exportSyncJson(repo)
            val delPlan = planSync(repoB, snapshotAfterDelete)
            assertEquals(1, delPlan.deleted)
            applySyncPlan(repoB, delPlan)
            assertTrue(repoB.dao.allActiveProducts().isEmpty())
            assertEquals("可口可乐", repoB.dao.barcodeCache("6901234567890")?.name)

            val stalePlan = planSync(repoB, snapshotBeforeDelete, overwriteOlder = false)
            assertEquals(0, stalePlan.added)
            assertTrue(stalePlan.skippedLocalNewer >= 1)

            repo.save(Product(barcode = "6901234567890", name = "可口可乐", sale_price = 350))
            assertNull(dao.tombstone(TOMBSTONE_PRODUCT, "6901234567890"))
            val snapshotReadded = exportSyncJson(repo)
            val readdPlan = planSync(repoB, snapshotReadded)
            assertEquals(1, readdPlan.added)
            applySyncPlan(repoB, readdPlan)
            assertEquals(350L, repoB.dao.lookup("6901234567890")?.takeUnless { it.deleted }?.sale_price)
        } finally {
            dbB.close()
            context.deleteDatabase("test-device-b.db")
        }

        val other = repo.save(Product(barcode = "6909999999999", name = "矿泉水", sale_price = 200))
        repo.delete(other)
        val files = StoreFiles(context, repo)
        val backup = File(context.cacheDir, "cache-sync-test.qsb")
        try {
            files.write(backup)
            files.verify(backup)
            repo.db.openHelper.writableDatabase.execSQL("DELETE FROM barcode_cache")
            repo.db.openHelper.writableDatabase.execSQL("DELETE FROM sync_tombstones")
            assertNull(dao.barcodeCache("6901234567890"))
            assertNull(dao.tombstone(TOMBSTONE_PRODUCT, "6909999999999"))
            repo.tx { files.load(backup, repo.db.openHelper.writableDatabase) }
            assertEquals("可口可乐", dao.barcodeCache("6901234567890")?.name)
            assertNotNull(dao.tombstone(TOMBSTONE_PRODUCT, "6909999999999"))
        } finally {
            backup.delete()
        }

        val freshName = "test-fresh-qsb.db"
        context.deleteDatabase(freshName)
        val freshDb = Room.databaseBuilder(context, StoreDb::class.java, freshName).build()
        val snapFile = File(context.cacheDir, "fresh-restore-test.qsb")
        try {
            val freshRepo = Repository(freshDb)
            freshRepo.seedDefaultQuickItemsIfNeeded()
            val freshFiles = StoreFiles(context, freshRepo)
            assertTrue(freshFiles.isDatabaseBlank())

            val sha1 = files.writeSnapshotFile(snapFile)
            val sha2 = files.writeSnapshotFile(snapFile)
            assertEquals(64, sha1.length)
            assertEquals(sha1, sha2)

            assertTrue(freshFiles.restoreIfBlankFromFile(snapFile))
            assertFalse(freshFiles.isDatabaseBlank())
            assertEquals("可口可乐", freshRepo.dao.barcodeCache("6901234567890")?.name)
            assertNotNull(freshRepo.dao.lookup("6901234567890")?.takeUnless { it.deleted })

            assertFalse(freshFiles.restoreIfBlankFromFile(snapFile))
        } finally {
            snapFile.delete()
            freshDb.close()
            context.deleteDatabase(freshName)
        }
    }

    @Test
    fun importsAndExportsBarcodeCacheCsvWithoutTouchingProducts() {
        val template = StringWriter().also { repo.exportCsv(it, "条码缓存模板") }.toString()
        assertEquals(listOf(barcodeCacheColumns), csvRecords(StringReader(template)).toList())

        val csv = buildString {
            append(template)
            appendLine("0069012345678,无糖乌龙茶,500ml,三得利,三得利中国,茶饮,冷藏更佳")
        }
        val plan = repo.planBarcodeCacheCsv(StringReader(csv))
        assertEquals(1, plan.newCount)
        assertEquals(0, plan.errors)
        assertEquals(1, repo.applyBarcodeCachePlan(plan))

        assertNull(dao.lookup("0069012345678"))
        val cached = dao.barcodeCache("0069012345678")
        assertNotNull(cached)
        assertEquals("无糖乌龙茶", cached!!.name)
        assertEquals("三得利", cached.brand)
        assertEquals("csv", cached.source)

        val syncPayload = exportSyncPayload(repo)
        assertEquals(1, syncPayload.barcode_cache?.count { it.barcode == "0069012345678" })

        val exported = StringWriter().also { repo.exportCsv(it, "条码缓存") }.toString()
        val rePlan = repo.planBarcodeCacheCsv(StringReader(exported))
        assertEquals(0, rePlan.newCount)
        assertEquals(0, rePlan.updates)
        assertEquals(1, rePlan.skipped)
        assertEquals(0, rePlan.errors)
    }

    @Test
    fun batchDeletePreservesCartItemsCacheAndWritesTombstones() {
        repo.category(Category(name = "饮料", parent_id = 0L), "饮料")
        val drinkCat = dao.categoryByParentAndName(0L, "饮料")!!
        repo.category(Category(name = "零食", parent_id = 0L), "零食")
        val snackCat = dao.categoryByParentAndName(0L, "零食")!!

        val drink1 = repo.save(Product(barcode = "6900000000101", name = "可乐", sale_price = 300, category_id = drinkCat.id))
        val drink2 = repo.save(Product(barcode = "6900000000102", name = "雪碧", sale_price = 300, category_id = drinkCat.id))
        val snack1 = repo.save(Product(barcode = "6900000000103", name = "薯片", sale_price = 600, category_id = snackCat.id))
        repo.saveBarcodeCache(barcode = drink1.barcode, name = drink1.name, category = "饮料", source = "local")

        repo.add(snack1)
        repo.checkout(dao.basket())
        repo.add(drink2)

        val drinkPlan = repo.planBatchDeleteForFilter(
            filter = CatalogFilter(majorCategoryId = drinkCat.id),
            excludedIds = emptySet()
        )
        assertEquals(listOf(drink1.id), drinkPlan.deletable.map { it.id })
        assertEquals(listOf(drink2.id), drinkPlan.inCartSkipped.map { it.id })

        val cartOnlyResult = repo.deleteBatch(listOf(drink2.id))
        assertTrue(cartOnlyResult.deletedIds.isEmpty())
        assertEquals(1, cartOnlyResult.skippedInCartCount)

        val res = repo.deleteBatch(listOf(drink1.id, drink2.id, snack1.id, 999_999L))
        assertEquals(listOf(drink1.id, snack1.id), res.deletedIds.sorted())
        assertEquals(1, res.skippedInCartCount)
        assertEquals(1, res.missingCount)

        assertEquals(listOf(drink2.id), dao.allActiveProducts().map { it.id })
        assertNotNull(dao.tombstone(TOMBSTONE_PRODUCT, drink1.barcode))
        assertNotNull(dao.tombstone(TOMBSTONE_PRODUCT, snack1.barcode))
        assertNull(dao.tombstone(TOMBSTONE_PRODUCT, drink2.barcode))
        assertEquals("可乐", dao.barcodeCache(drink1.barcode)?.name)

        val bulkIds = (1..560).map { idx ->
            repo.save(
                Product(
                    barcode = (6910000000000L + idx).toString(),
                    name = "批量测试品$idx",
                    sale_price = 100L + idx,
                    category_id = snackCat.id
                )
            ).id
        }
        val bulkPlan = repo.planBatchDeleteForFilter(
            filter = CatalogFilter(majorCategoryId = snackCat.id),
            excludedIds = setOf(bulkIds.first())
        )
        assertEquals(559, bulkPlan.deletable.size)
        val bulkRes = repo.deleteBatch(bulkPlan.deletable.map { it.id })
        assertEquals(559, bulkRes.deletedIds.size)
        assertEquals(setOf(drink2.id, bulkIds.first()), dao.allActiveProducts().map { it.id }.toSet())
        val syncDeleted = exportSyncPayload(repo).deleted_products.orEmpty().map { it.barcode }.toSet()
        assertTrue(drink1.barcode in syncDeleted)
        assertTrue(snack1.barcode in syncDeleted)
        assertFalse(drink2.barcode in syncDeleted)
    }

    @Test
    fun goodsSelectionStateTransitions() {
        val page1 = listOf(1L, 2L, 3L)
        val page2 = listOf(4L, 5L)
        var sel = GoodsSelectionState().enter(initialId = 1L)
        assertTrue(sel.active)
        assertEquals(1, sel.effectiveCount(5))
        sel = sel.togglePage(page1)
        assertTrue(sel.isPageFullySelected(page1))
        sel = sel.toggleItem(4L)
        assertEquals(setOf(1L, 2L, 3L, 4L), sel.selectedIds)
        assertFalse(sel.isPageFullySelected(page2))
        sel = sel.onFilterChanged()
        assertEquals(setOf(1L, 2L, 3L, 4L), sel.selectedIds)
        sel = sel.selectAllMatching()
        assertEquals(100, sel.effectiveCount(100))
        sel = sel.toggleItem(2L)
        assertEquals(99, sel.effectiveCount(100))
        assertFalse(sel.isPageFullySelected(page1))
        sel = sel.togglePage(page1)
        assertEquals(100, sel.effectiveCount(100))
        sel = sel.onFilterChanged()
        assertFalse(sel.selectAllMatched)
        assertEquals(0, sel.effectiveCount(100))
        sel = sel.exit()
        assertFalse(sel.active)
    }
}
