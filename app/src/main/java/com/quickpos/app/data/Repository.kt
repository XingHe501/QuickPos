package com.quickpos.app.data

import com.quickpos.app.data.db.BarcodeCache
import com.quickpos.app.data.db.Category
import com.quickpos.app.data.db.Prefs
import com.quickpos.app.data.db.Product
import com.quickpos.app.data.db.StoreDb
import com.quickpos.app.data.db.SyncTombstone
import com.quickpos.app.data.db.TOMBSTONE_PRODUCT
import java.util.concurrent.Callable

data class BarcodeCacheWrite(val entry: BarcodeCache, val changed: Boolean)
data class BatchDeletePlan(val deletable: List<Product>, val inCartSkipped: List<Product>)
data class BatchDeleteResult(val deletedIds: List<Long>, val skippedInCartCount: Int, val missingCount: Int)

fun categoryPath(categoryId: Long?, catMap: Map<Long, Category>): Pair<String, String> {
    val cat = categoryId?.let { catMap[it] } ?: return "" to ""
    return if (cat.parent_id == 0L) {
        cat.name to ""
    } else {
        (catMap[cat.parent_id]?.name.orEmpty()) to cat.name
    }
}

fun categoryDisplayLabel(categoryId: Long?, catMap: Map<Long, Category>): String {
    val (major, sub) = categoryPath(categoryId, catMap)
    return when {
        major.isNotEmpty() && sub.isNotEmpty() -> "$major · $sub"
        major.isNotEmpty() -> major
        sub.isNotEmpty() -> sub
        else -> ""
    }
}

fun matchCategoryId(rawCategory: String, categories: List<Category>): Long? {
    val clean = rawCategory.trim()
    if (clean.isEmpty()) return null
    categories.firstOrNull { it.name == clean }?.let { return it.id }
    val sep = when {
        clean.contains('/') -> "/"
        clean.contains(" · ") -> " · "
        else -> return null
    }
    val major = clean.substringBefore(sep).trim()
    val sub = clean.substringAfter(sep).trim()
    if (major.isNotEmpty()) {
        val parent = categories.firstOrNull { it.parent_id == 0L && it.name == major }
        if (parent != null) {
            if (sub.isNotEmpty()) {
                categories.firstOrNull { it.parent_id == parent.id && it.name == sub }?.let { return it.id }
            }
            return parent.id
        }
    }
    return if (sub.isNotEmpty()) categories.firstOrNull { it.name == sub }?.id else null
}

// All calls originate on the single writer dispatcher or in a Room query executor.
class Repository(val db: StoreDb) {
    val dao = db.dao()
    fun <T> tx(body: () -> T): T = db.runInTransaction(Callable { body() })
    fun prefs() = dao.prefs() ?: Prefs()
    fun settings(change: (Prefs) -> Prefs) = tx { dao.put(change(prefs())) }

    internal fun computePinyin(p: Product, catMap: Map<Long, Category>? = null): PinyinIndex {
        val (major, sub) = if (p.category_id == null) {
            "" to ""
        } else if (catMap != null) {
            categoryPath(p.category_id, catMap)
        } else {
            val cat = dao.categoryAt(p.category_id)
            if (cat == null) "" to ""
            else if (cat.parent_id == 0L) cat.name to ""
            else (dao.categoryAt(cat.parent_id)?.name.orEmpty()) to cat.name
        }
        return Pinyin.buildIndex(p.name, p.specification, major, sub, p.remark)
    }

    fun resolveCategoryId(major: String, sub: String = ""): Long? {
        val maj = major.trim()
        val subName = sub.trim()
        return when {
            maj.isEmpty() && subName.isEmpty() -> null
            maj.isNotEmpty() && subName.isEmpty() -> dao.categoryByParentAndName(0L, maj)?.id
            maj.isEmpty() && subName.isNotEmpty() -> dao.category(subName)?.id
            else -> {
                val parent = dao.categoryByParentAndName(0L, maj) ?: return null
                dao.categoryByParentAndName(parent.id, subName)?.id
            }
        }
    }

    fun resolveOrCreateCategory(major: String, sub: String = ""): Long? = tx {
        val maj = major.trim()
        val subName = sub.trim()
        when {
            maj.isEmpty() && subName.isEmpty() -> null
            maj.isNotEmpty() && subName.isEmpty() -> {
                dao.categoryByParentAndName(0L, maj)?.id ?: dao.insert(Category(name = maj, parent_id = 0L))
            }
            maj.isEmpty() && subName.isNotEmpty() -> {
                dao.category(subName)?.id ?: dao.insert(Category(name = subName, parent_id = 0L))
            }
            else -> {
                val parentId = dao.categoryByParentAndName(0L, maj)?.id
                    ?: dao.insert(Category(name = maj, parent_id = 0L))
                dao.categoryByParentAndName(parentId, subName)?.id
                    ?: dao.insert(Category(name = subName, parent_id = parentId))
            }
        }
    }

    fun backfillPinyinIfNeeded(): Int = tx {
        val missing = dao.productsMissingPinyin()
        if (missing.isEmpty()) return@tx 0
        val catMap = dao.allCategories().associateBy { it.id }
        for (p in missing) {
            val py = computePinyin(p, catMap)
            dao.updatePinyin(p.id, py.full, py.abbr)
        }
        missing.size
    }

    private fun refreshPinyinForProducts(products: List<Product>) {
        if (products.isEmpty()) return
        val catMap = dao.allCategories().associateBy { it.id }
        for (p in products) {
            val latest = dao.byId(p.id)?.takeUnless { it.deleted } ?: continue
            val py = computePinyin(latest, catMap)
            dao.updatePinyin(latest.id, py.full, py.abbr)
        }
    }

    fun save(p: Product, remember: Boolean = false): Product = tx {
        val trimmed = p.copy(barcode = p.barcode.trim(), name = p.name.trim(), unit = p.unit.trim())
        validate(trimmed)
        require(trimmed.category_id == null || dao.categoryAt(trimmed.category_id) != null) { "分类已删除" }
        val py = computePinyin(trimmed)
        val indexed = trimmed.copy(pinyin_full = py.full, pinyin_abbr = py.abbr)
        val saved: Product
        if (indexed.id == 0L) {
            val old = dao.lookup(indexed.barcode)
            require(old == null || old.deleted) { "条码已存在或商品已改变，请重新扫描" }
            val tomb = dao.tombstone(TOMBSTONE_PRODUCT, indexed.barcode)
            val now = maxOf(System.currentTimeMillis(), (old?.updated_at ?: 0L) + 1, (tomb?.deleted_at ?: 0L) + 1)
            val data = indexed.copy(
                id = old?.id ?: 0,
                deleted = false,
                created_at = old?.created_at ?: now,
                updated_at = now
            )
            saved = if (old == null) data.copy(id = dao.insert(data)) else data.also { check(dao.update(it) == 1) }
            dao.removeTombstone(TOMBSTONE_PRODUCT, saved.barcode)
        } else {
            val current = dao.byId(indexed.id)
            require(current != null && !current.deleted) { "条码已存在或商品已改变，请重新扫描" }
            require(current.updated_at == indexed.updated_at) { "商品已更新，请重新打开再编辑" }
            if (current.barcode != indexed.barcode) {
                val conflict = dao.lookup(indexed.barcode)
                if (conflict != null && conflict.id != current.id) {
                    require(conflict.deleted) { "条码 ${indexed.barcode} 已被「${conflict.name}」使用" }
                    val archived = "__DEL_${conflict.id}_${conflict.barcode}".take(128)
                    check(dao.update(conflict.copy(barcode = archived)) == 1)
                }
            }
            val newTomb = dao.tombstone(TOMBSTONE_PRODUCT, indexed.barcode)
            val now = maxOf(System.currentTimeMillis(), current.updated_at + 1, (newTomb?.deleted_at ?: 0L) + 1)
            val data = indexed.copy(
                id = current.id,
                deleted = false,
                created_at = current.created_at,
                updated_at = now
            )
            check(dao.update(data) == 1)
            saved = data
            dao.removeTombstone(TOMBSTONE_PRODUCT, saved.barcode)
            if (current.barcode != saved.barcode) {
                if (current.barcode != MANUAL_BARCODE && !current.barcode.startsWith("__DEL_")) {
                    val oldTomb = dao.tombstone(TOMBSTONE_PRODUCT, current.barcode)?.deleted_at ?: 0L
                    dao.putTombstone(SyncTombstone(TOMBSTONE_PRODUCT, current.barcode, maxOf(now, oldTomb + 1)))
                }
                dao.cartRow(saved.id)?.let { row -> dao.put(row.copy(barcode = saved.barcode)) }
            }
        }
        if (remember) dao.put(prefs().copy(lastCategory = saved.category_id, lastUnit = saved.unit))
        saved
    }

    private fun activeProductsByIds(ids: Collection<Long>): List<Product> {
        if (ids.isEmpty()) return emptyList()
        return ids.distinct()
            .chunked(500)
            .flatMap { dao.activeProductsByIdsChunk(it) }
            .sortedBy { it.id }
    }

    private fun tombstonesByKeys(kind: String, keys: Collection<String>): Map<String, SyncTombstone> {
        if (keys.isEmpty()) return emptyMap()
        return keys.distinct()
            .chunked(500)
            .flatMap { dao.tombstonesByKeysChunk(kind, it) }
            .associateBy { it.key }
    }

    private fun buildSoftDeletePair(
        current: Product,
        prevTombDeletedAt: Long,
        baseNow: Long
    ): Pair<Product, SyncTombstone?> {
        val now = maxOf(baseNow, current.updated_at + 1, prevTombDeletedAt + 1)
        val updated = current.copy(deleted = true, updated_at = now)
        val tomb = if (current.barcode != MANUAL_BARCODE && !current.barcode.startsWith("__DEL_")) {
            SyncTombstone(TOMBSTONE_PRODUCT, current.barcode, now)
        } else {
            null
        }
        return updated to tomb
    }

    private fun planBatchDeleteInTx(candidateIds: Collection<Long>): BatchDeletePlan {
        val activeProducts = activeProductsByIds(candidateIds)
        if (activeProducts.isEmpty()) return BatchDeletePlan(emptyList(), emptyList())
        val inCartIds = dao.basket().mapTo(hashSetOf()) { it.product_id }
        val (inCartSkipped, deletable) = activeProducts.partition { it.id in inCartIds }
        return BatchDeletePlan(deletable = deletable, inCartSkipped = inCartSkipped)
    }

    fun delete(p: Product) = tx {
        require(dao.cartRow(p.id) == null) { "该商品还在购物车中，请先移除或结账" }
        val current = requireNotNull(dao.byId(p.id))
        val prevTomb = dao.tombstone(TOMBSTONE_PRODUCT, current.barcode)?.deleted_at ?: 0L
        val (updated, tomb) = buildSoftDeletePair(current, prevTomb, System.currentTimeMillis())
        dao.update(updated)
        if (tomb != null) dao.putTombstone(tomb)
    }

    fun planBatchDelete(candidateIds: Collection<Long>): BatchDeletePlan = tx {
        planBatchDeleteInTx(candidateIds)
    }

    fun planBatchDeleteForFilter(filter: CatalogFilter, excludedIds: Set<Long> = emptySet()): BatchDeletePlan = tx {
        val matchedIds = dao.matchingProductIds(buildCatalogMatchingIdsQuery(filter))
        val targetIds = if (excludedIds.isEmpty()) matchedIds else matchedIds.filter { it !in excludedIds }
        planBatchDeleteInTx(targetIds)
    }

    fun deleteBatch(ids: Collection<Long>): BatchDeleteResult = tx {
        val uniqueIds = ids.distinct()
        if (uniqueIds.isEmpty()) return@tx BatchDeleteResult(emptyList(), 0, 0)
        val existingList = activeProductsByIds(uniqueIds)
        val missingCount = (uniqueIds.size - existingList.size).coerceAtLeast(0)
        val inCartIds = dao.basket().mapTo(hashSetOf()) { it.product_id }
        val (skippedList, toDelete) = existingList.partition { it.id in inCartIds }
        if (toDelete.isEmpty()) {
            return@tx BatchDeleteResult(emptyList(), skippedList.size, missingCount)
        }
        val tombMap = tombstonesByKeys(TOMBSTONE_PRODUCT, toDelete.map { it.barcode })
        val baseNow = System.currentTimeMillis()
        val updatedProducts = ArrayList<Product>(toDelete.size)
        val tombstones = ArrayList<SyncTombstone>(toDelete.size)
        for (current in toDelete) {
            val prevTomb = tombMap[current.barcode]?.deleted_at ?: 0L
            val (updated, tomb) = buildSoftDeletePair(current, prevTomb, baseNow)
            updatedProducts.add(updated)
            if (tomb != null) tombstones.add(tomb)
        }
        updatedProducts.chunked(500).forEach { dao.updateProducts(it) }
        tombstones.chunked(500).forEach { dao.putTombstones(it) }
        BatchDeleteResult(
            deletedIds = toDelete.map { it.id },
            skippedInCartCount = skippedList.size,
            missingCount = missingCount
        )
    }

    fun category(c: Category, name: String) = tx {
        val clean = name.trim()
        require(clean.length in 1..40) { "分类名称须为 1 至 40 字" }
        if (c.parent_id != 0L) {
            val parent = dao.categoryAt(c.parent_id)
            require(parent != null && parent.parent_id == 0L) { "所属大分类不存在" }
        }
        val item = c.copy(name = clean)
        require(dao.categoryByParentAndName(item.parent_id, item.name)?.let { it.id == c.id } != false) { "同级分类名称重复" }
        if (c.id == 0L) {
            dao.insert(item)
        } else {
            val prev = dao.categoryAt(c.id)
            require(prev != null) { "分类已删除" }
            dao.update(item)
            if (prev.name != item.name) {
                val affected = dao.productsInCategoryTree(c.id)
                dao.touchCategoryTreeProducts(c.id, System.currentTimeMillis())
                refreshPinyinForProducts(affected)
            }
        }
        Unit
    }

    fun removeCategory(c: Category) = tx {
        val now = System.currentTimeMillis()
        val affected = dao.productsInCategoryTree(c.id)
        val subIds = if (c.parent_id == 0L) dao.subCategories(c.id).map { it.id }.toSet() else emptySet()
        dao.touchCategoryTreeProducts(c.id, now)
        if (c.parent_id == 0L) {
            dao.uncategorizeTree(c.id)
            dao.removeSubCategories(c.id)
        } else {
            dao.uncategorize(c.id)
        }
        val lastCat = prefs().lastCategory
        if (lastCat == c.id || (lastCat != null && lastCat in subIds)) {
            dao.put(prefs().copy(lastCategory = null))
        }
        dao.remove(c)
        refreshPinyinForProducts(affected)
    }

    fun saveBarcodeCache(
        barcode: String,
        name: String,
        specification: String = "",
        brand: String = "",
        firm: String = "",
        category: String = "",
        note: String = "",
        source: String = ""
    ): BarcodeCacheWrite? = tx {
        val code = barcode.trim()
        val cleanName = name.trim().take(120)
        if (!validCode(code) || code == MANUAL_BARCODE || code.startsWith("__DEL_") || cleanName.isBlank() || isUnnamed(cleanName)) {
            return@tx null
        }
        val cleanSpec = specification.trim().take(100)
        val cleanBrand = brand.trim().take(120)
        val cleanFirm = firm.trim().take(120)
        val cleanCat = category.trim().take(120)
        val cleanNote = note.trim().take(500)
        val cleanSource = source.trim().take(32)
        val existing = dao.barcodeCache(code)
        if (existing != null &&
            existing.name == cleanName &&
            existing.specification == cleanSpec &&
            existing.brand == cleanBrand &&
            existing.firm == cleanFirm &&
            existing.category == cleanCat &&
            existing.note == cleanNote &&
            existing.source == cleanSource
        ) {
            return@tx BarcodeCacheWrite(existing, changed = false)
        }
        val now = maxOf(System.currentTimeMillis(), (existing?.updated_at ?: 0L) + 1)
        val row = BarcodeCache(
            barcode = code,
            name = cleanName,
            specification = cleanSpec,
            brand = cleanBrand,
            firm = cleanFirm,
            category = cleanCat,
            note = cleanNote,
            source = cleanSource,
            updated_at = now
        )
        dao.putBarcodeCache(row)
        BarcodeCacheWrite(row, changed = true)
    }

    fun matchCategoryId(rawCategory: String): Long? =
        if (rawCategory.isBlank()) null else matchCategoryId(rawCategory, dao.allCategories())

    fun enrichUnnamed(barcode: String, name: String, spec: String, remark: String, categoryName: String = ""): Product? = tx {
        val current = dao.lookup(barcode)?.takeUnless { it.deleted } ?: return@tx null
        if (!isUnnamed(current.name)) return@tx null
        val cleanName = name.trim().take(120)
        if (cleanName.isBlank()) return@tx null
        val now = maxOf(System.currentTimeMillis(), current.updated_at + 1)
        val catId = if (current.category_id == null && categoryName.isNotBlank()) matchCategoryId(categoryName) else current.category_id
        val updatedBase = current.copy(
            name = cleanName,
            specification = if (current.specification.isBlank()) spec.trim().take(100) else current.specification,
            remark = if (current.remark.isBlank()) remark.trim().take(500) else current.remark,
            category_id = catId,
            updated_at = now
        )
        val py = computePinyin(updatedBase)
        val updated = updatedBase.copy(pinyin_full = py.full, pinyin_abbr = py.abbr)
        check(dao.update(updated) == 1)
        updated
    }
}
