package com.quickpos.app.data

import com.quickpos.app.data.db.Cart
import com.quickpos.app.data.db.ManualItem
import com.quickpos.app.data.db.Pending
import com.quickpos.app.data.db.Product
import com.quickpos.app.data.db.QuickItem
import com.quickpos.app.data.db.Scanned
import com.quickpos.app.data.db.SyncTombstone
import com.quickpos.app.data.db.TOMBSTONE_QUICK_ITEM
import com.quickpos.app.lookup.toLookupItem

private const val BILL_LIMIT = 999_999_999_999_999L

private fun Repository.checkBillLimit() {
    val combined = Math.addExact(dao.basket().total(), dao.manualBasket().manualTotal())
    require(combined <= BILL_LIMIT) { "本单金额过大，请分单" }
}

private fun Repository.nextBillTouched(): Long {
    val maxCart = dao.basket().maxOfOrNull { it.touched } ?: 0L
    val maxManual = dao.manualBasket().maxOfOrNull { it.touched } ?: 0L
    return maxOf(System.currentTimeMillis(), maxOf(maxCart, maxManual) + 1L)
}

fun Repository.add(p: Product, scanned: Boolean = true): Cart = tx {
    val current = requireNotNull(dao.byId(p.id)) { "商品不存在" }
    require(!current.deleted) { "商品已删除" }
    val existing = dao.cartRow(p.id)
    val result = if (existing != null) {
        require(existing.quantity < QTY_LIMIT) { "单项数量已达上限" }
        existing.copy(quantity = existing.quantity + 1)
    } else {
        Cart(current.id, current.barcode, current.name, current.specification, current.unit, current.sale_price, 1, nextBillTouched())
    }
    dao.put(result)
    if (scanned) dao.record(Scanned(product_id = p.id))
    checkBillLimit()
    result
}

fun Repository.change(id: Long, delta: Long = 0, setTo: Long? = null) = tx {
    val old = requireNotNull(dao.cartRow(id)) { "商品已移除" }
    val quantity = setTo ?: Math.addExact(old.quantity, delta)
    require(quantity in 0..QTY_LIMIT) { "数量须为 0 至 999999" }
    if (quantity == 0L) dao.drop(id) else dao.put(old.copy(quantity = quantity))
    if (quantity < old.quantity) dao.unlog(id, old.quantity - quantity)
    checkBillLimit()
}

fun Repository.addManual(price: Long, label: String = "商品", quickItemId: Long? = null): ManualItem = tx {
    require(price in 1..PRICE_LIMIT) { "请输入大于 0 的有效金额" }
    val cleanLabel = label.trim().take(60).ifBlank { "商品" }
    val existing = dao.findManualMatch(cleanLabel, price, quickItemId)
    val result = if (existing != null) {
        require(existing.quantity < QTY_LIMIT) { "单项数量已达上限" }
        val updated = existing.copy(quantity = existing.quantity + 1)
        dao.putManual(updated)
        updated
    } else {
        val inserted = ManualItem(name = cleanLabel, unit_price = price, quantity = 1, quick_item_id = quickItemId, touched = nextBillTouched())
        inserted.copy(id = dao.putManual(inserted))
    }
    checkBillLimit()
    result
}

fun Repository.changeManual(id: Long, delta: Long = 0, setTo: Long? = null) = tx {
    val old = requireNotNull(dao.manualRow(id)) { "该项已移除" }
    val quantity = setTo ?: Math.addExact(old.quantity, delta)
    require(quantity in 0..QTY_LIMIT) { "数量须为 0 至 999999" }
    if (quantity == 0L) dao.dropManual(id) else dao.putManual(old.copy(quantity = quantity))
    checkBillLimit()
}

fun Repository.undo() = tx {
    val scanned = dao.latest()
    val manual = dao.latestManual()
    if (scanned == null && manual == null) throw IllegalArgumentException("没有可撤销的记录")
    val scannedTouched = scanned?.let { dao.cartRow(it.product_id)?.touched } ?: Long.MIN_VALUE
    val manualTouched = manual?.touched ?: Long.MIN_VALUE
    if (scanned != null && scannedTouched >= manualTouched) {
        change(scanned.product_id, -1)
    } else if (manual != null) {
        changeManual(manual.id, -1)
    } else {
        throw IllegalArgumentException("没有可撤销的记录")
    }
}

fun Repository.clear() = tx {
    dao.empty()
    dao.emptyManual()
    dao.clearLog()
}

fun Repository.enqueue(code: String): Boolean = tx {
    val p = dao.lookup(code)?.takeUnless { it.deleted }
    val cachedName = if (p == null) dao.barcodeCache(code)?.name.orEmpty() else ""
    dao.enqueue(Pending(code, p?.name ?: cachedName, p?.let { decimal(it.sale_price) }.orEmpty())) != -1L
}

fun Repository.batch(only: String?): List<Product> = tx {
    val items = dao.pending().filter { only == null || it.barcode == only }
    require(items.isNotEmpty()) { "待录入列表为空" }
    val pref = prefs()
    items.map { row ->
        val old = dao.lookup(row.barcode)?.takeUnless { it.deleted }
        val cached = if (old == null) dao.barcodeCache(row.barcode)?.toLookupItem() else null
        val cachedCat = if (old == null && pref.lastCategory == null && !cached?.category.isNullOrBlank()) matchCategoryId(cached.category) else pref.lastCategory
        val data = old ?: Product(
            barcode = row.barcode,
            unit = pref.lastUnit.ifBlank { pref.defaultUnit },
            category_id = cachedCat,
            specification = cached?.spec.orEmpty(),
            remark = cached?.notes().orEmpty()
        )
        val price = requireNotNull(cents(row.price)) { "请检查 ${row.barcode} 的售价" }
        val name = defaultName(row.name.ifBlank { cached?.name.orEmpty() })
        val result = save(data.copy(name = name, sale_price = price))
        dao.dequeue(row.barcode)
        result
    }
}

fun Repository.saveQuickItem(item: QuickItem): QuickItem = tx {
    val name = item.name.trim()
    require(name.length in 1..40) { "快捷商品名称须为 1 至 40 字" }
    require(item.price in 0..PRICE_LIMIT) { "价格须在 0 至 9999999.99 元之间" }
    val tomb = dao.tombstone(TOMBSTONE_QUICK_ITEM, name)?.deleted_at ?: 0L
    val now = maxOf(System.currentTimeMillis(), tomb + 1)
    if (item.id == 0L) {
        val nextOrder = (dao.quickItemList().maxOfOrNull { it.sort_order } ?: -1) + 1
        val created = item.copy(
            name = name,
            sort_order = if (item.sort_order == 0 && nextOrder > 0) nextOrder else item.sort_order,
            updated_at = now
        )
        val saved = created.copy(id = dao.insertQuickItem(created))
        dao.removeTombstone(TOMBSTONE_QUICK_ITEM, name)
        saved
    } else {
        val existing = requireNotNull(dao.quickItemById(item.id)) { "快捷商品不存在" }
        val ts = maxOf(now, existing.updated_at + 1)
        val updated = existing.copy(name = name, price = item.price, sort_order = item.sort_order, updated_at = ts)
        check(dao.updateQuickItem(updated) == 1)
        dao.removeTombstone(TOMBSTONE_QUICK_ITEM, name)
        if (existing.name != name) {
            val prevTomb = dao.tombstone(TOMBSTONE_QUICK_ITEM, existing.name)?.deleted_at ?: 0L
            dao.putTombstone(SyncTombstone(TOMBSTONE_QUICK_ITEM, existing.name, maxOf(ts, prevTomb + 1)))
        }
        updated
    }
}

fun Repository.deleteQuickItem(item: QuickItem) = tx {
    val existing = dao.quickItemById(item.id) ?: item
    val prevTomb = dao.tombstone(TOMBSTONE_QUICK_ITEM, existing.name)?.deleted_at ?: 0L
    val ts = maxOf(System.currentTimeMillis(), existing.updated_at + 1, prevTomb + 1)
    dao.deleteQuickItem(existing)
    dao.putTombstone(SyncTombstone(TOMBSTONE_QUICK_ITEM, existing.name, ts))
}

fun Repository.reorderQuickItems(orderedIds: List<Long>) = tx {
    val byId = dao.quickItemList().associateBy { it.id }
    val now = System.currentTimeMillis()
    var order = 0
    val seen = hashSetOf<Long>()
    for (id in orderedIds) {
        val item = byId[id] ?: continue
        if (!seen.add(id)) continue
        if (item.sort_order != order) {
            dao.updateQuickItem(item.copy(sort_order = order, updated_at = maxOf(now, item.updated_at + 1)))
        }
        order++
    }
    byId.values.filter { it.id !in seen }.sortedBy { it.sort_order }.forEach { item ->
        if (item.sort_order != order) {
            dao.updateQuickItem(item.copy(sort_order = order, updated_at = maxOf(now, item.updated_at + 1)))
        }
        order++
    }
}

fun Repository.seedDefaultQuickItemsIfNeeded() = tx {
    val pref = prefs()
    if (pref.quickSeeded) return@tx
    if (dao.quickItemList().isEmpty()) {
        listOf(
            "小塑料袋" to 20L,
            "大塑料袋" to 50L,
            "散装鸡蛋" to 100L,
            "矿泉水" to 200L,
            "散装蔬菜" to 300L,
            "散装零食" to 500L
        ).forEachIndexed { index, (name, price) ->
            dao.insertQuickItem(QuickItem(name = name, price = price, sort_order = index, updated_at = 1L))
        }
    }
    dao.put(pref.copy(quickSeeded = true))
}
