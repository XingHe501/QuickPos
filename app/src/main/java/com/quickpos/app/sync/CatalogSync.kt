package com.quickpos.app.sync

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.quickpos.app.data.MANUAL_BARCODE
import com.quickpos.app.data.PRICE_LIMIT
import com.quickpos.app.data.Pinyin
import com.quickpos.app.data.Repository
import com.quickpos.app.data.categoryPath
import com.quickpos.app.data.db.BarcodeCache
import com.quickpos.app.data.db.Product
import com.quickpos.app.data.db.QuickItem
import com.quickpos.app.data.db.SyncTombstone
import com.quickpos.app.data.db.TOMBSTONE_PRODUCT
import com.quickpos.app.data.db.TOMBSTONE_QUICK_ITEM
import com.quickpos.app.data.defaultName
import com.quickpos.app.data.isUnnamed
import com.quickpos.app.data.validCode

const val SYNC_FORMAT = "QuickPOS-Sync/1"
const val SYNC_FORMAT_V2 = "QuickPOS-Sync/2"
private val SUPPORTED_SYNC_FORMATS = setOf(SYNC_FORMAT, SYNC_FORMAT_V2)

data class SyncPayload(
    val format: String = SYNC_FORMAT,
    val exported_at: Long = System.currentTimeMillis(),
    val products: List<SyncProduct>? = emptyList(),
    val deleted_products: List<SyncDeletedProduct>? = emptyList(),
    val quick_items: List<SyncQuickItem>? = emptyList(),
    val deleted_quick_items: List<SyncDeletedQuickItem>? = emptyList(),
    val barcode_cache: List<SyncBarcodeCache>? = emptyList()
)

data class SyncProduct(
    val barcode: String = "",
    val name: String = "",
    val sale_price: Long = 0L,
    val major_category: String? = null,
    val category: String = "",
    val specification: String = "",
    val unit: String = "件",
    val remark: String = "",
    val updated_at: Long = 0L
)

data class SyncDeletedProduct(
    val barcode: String = "",
    val deleted_at: Long = 0L
)

data class SyncQuickItem(
    val name: String = "",
    val price: Long = 0L,
    val sort_order: Int = 0,
    val updated_at: Long = 0L
)

data class SyncDeletedQuickItem(
    val name: String = "",
    val deleted_at: Long = 0L
)

data class SyncBarcodeCache(
    val barcode: String = "",
    val name: String = "",
    val specification: String = "",
    val brand: String = "",
    val firm: String = "",
    val category: String = "",
    val note: String = "",
    val source: String = "",
    val updated_at: Long = 0L
)

data class SyncProductAction(val item: SyncProduct, val isNew: Boolean)
data class SyncProductDeleteAction(val barcode: String, val deletedAt: Long, val activeLocal: Boolean)
data class SyncQuickAction(val item: SyncQuickItem, val isNew: Boolean)
data class SyncQuickDeleteAction(val name: String, val deletedAt: Long, val activeLocal: Boolean)
data class SyncCacheAction(val item: SyncBarcodeCache, val isNew: Boolean)

data class SyncPlan(
    val productActions: List<SyncProductAction>,
    val productDeleteActions: List<SyncProductDeleteAction> = emptyList(),
    val quickActions: List<SyncQuickAction>,
    val quickDeleteActions: List<SyncQuickDeleteAction> = emptyList(),
    val cacheActions: List<SyncCacheAction> = emptyList(),
    val added: Int,
    val updated: Int,
    val deleted: Int = 0,
    val skippedSame: Int,
    val skippedLocalNewer: Int,
    val quickAdded: Int,
    val quickUpdated: Int,
    val quickDeleted: Int = 0,
    val cacheAdded: Int = 0,
    val cacheUpdated: Int = 0,
    val errors: Int,
    val reasons: List<String>,
    val rawJson: String,
    val overwriteOlder: Boolean
) {
    val totalChanges: Int
        get() = added + updated + deleted + quickAdded + quickUpdated + quickDeleted + cacheAdded + cacheUpdated
    val hasApplyWork: Boolean
        get() = productActions.isNotEmpty() || productDeleteActions.isNotEmpty() ||
            quickActions.isNotEmpty() || quickDeleteActions.isNotEmpty() ||
            cacheActions.isNotEmpty()
}

private val syncGson: Gson = GsonBuilder().setPrettyPrinting().create()

fun serializeSyncPayload(payload: SyncPayload): String = syncGson.toJson(payload)

fun parseSyncPayload(json: String): SyncPayload {
    val text = json.trim().removePrefix("\uFEFF")
    require(text.isNotEmpty()) { "同步文件内容为空" }
    val payload = runCatching { syncGson.fromJson(text, SyncPayload::class.java) }
        .getOrNull() ?: throw IllegalArgumentException("JSON 格式无效，请选择轻扫同步文件")
    require(payload.format in SUPPORTED_SYNC_FORMATS) { "不支持的同步文件格式，请导出最新的同步包" }
    return payload
}

private fun isSyncableBarcode(code: String): Boolean =
    validCode(code) && code != MANUAL_BARCODE && !code.startsWith("__DEL_")

internal fun resolveSyncCategories(rawMajor: String?, rawCategory: String?): Pair<String, String> {
    val major = rawMajor.orEmpty().trim().take(40)
    val cat = rawCategory.orEmpty().trim().take(40)
    return if (major.isNotEmpty()) major to cat else cat to ""
}

internal fun sameSyncState(a: SyncPayload, b: SyncPayload): Boolean {
    fun normProducts(p: SyncPayload): Map<String, SyncProduct> =
        (p.products ?: emptyList()).associateBy { it.barcode.trim() }
            .mapValues { (k, v) ->
                val (maj, sub) = resolveSyncCategories(v.major_category, v.category)
                v.copy(
                    barcode = k,
                    major_category = if (sub.isNotEmpty()) maj else "",
                    category = if (sub.isNotEmpty()) sub else maj
                )
            }
    fun normDeletedProducts(p: SyncPayload): Map<String, Long> =
        (p.deleted_products ?: emptyList()).associate { it.barcode.trim() to it.deleted_at }
    fun normQuick(p: SyncPayload): Map<String, SyncQuickItem> =
        (p.quick_items ?: emptyList()).associateBy { it.name.trim() }
            .mapValues { (k, v) -> v.copy(name = k) }
    fun normDeletedQuick(p: SyncPayload): Map<String, Long> =
        (p.deleted_quick_items ?: emptyList()).associate { it.name.trim() to it.deleted_at }
    fun normCache(p: SyncPayload): Map<String, SyncBarcodeCache> =
        (p.barcode_cache ?: emptyList()).associateBy { it.barcode.trim() }
            .mapValues { (k, v) -> v.copy(barcode = k) }
    return normProducts(a) == normProducts(b) &&
        normDeletedProducts(a) == normDeletedProducts(b) &&
        normQuick(a) == normQuick(b) &&
        normDeletedQuick(a) == normDeletedQuick(b) &&
        normCache(a) == normCache(b)
}

fun exportSyncPayload(repo: Repository): SyncPayload = repo.tx {
    val catMap = repo.dao.allCategories().associateBy { it.id }
    val activeProducts = repo.dao.allActiveProducts()
        .filter { isSyncableBarcode(it.barcode) }
        .sortedBy { it.barcode }
    val activeBarcodes = activeProducts.mapTo(hashSetOf()) { it.barcode }
    val products = activeProducts.map { p ->
        val (major, sub) = categoryPath(p.category_id, catMap)
        SyncProduct(
            barcode = p.barcode,
            name = p.name,
            sale_price = p.sale_price,
            major_category = if (sub.isNotEmpty()) major else null,
            category = if (sub.isNotEmpty()) sub else major,
            specification = p.specification,
            unit = p.unit,
            remark = p.remark,
            updated_at = p.updated_at
        )
    }

    val deletedProductMap = linkedMapOf<String, Long>()
    repo.dao.tombstones(TOMBSTONE_PRODUCT).forEach { tomb ->
        if (isSyncableBarcode(tomb.key) && tomb.key !in activeBarcodes) {
            val prev = deletedProductMap[tomb.key] ?: 0L
            deletedProductMap[tomb.key] = maxOf(prev, tomb.deleted_at)
        }
    }
    repo.dao.allDeletedProducts().forEach { p ->
        if (isSyncableBarcode(p.barcode) && p.barcode !in activeBarcodes) {
            val prev = deletedProductMap[p.barcode] ?: 0L
            deletedProductMap[p.barcode] = maxOf(prev, p.updated_at)
        }
    }
    val deletedProducts = deletedProductMap.entries
        .sortedBy { it.key }
        .map { (barcode, deletedAt) -> SyncDeletedProduct(barcode = barcode, deleted_at = deletedAt) }

    val quickList = repo.dao.quickItemList()
    val activeQuickNames = quickList.mapTo(hashSetOf()) { it.name }
    val quickItems = quickList.map { q ->
        SyncQuickItem(
            name = q.name,
            price = q.price,
            sort_order = q.sort_order,
            updated_at = q.updated_at
        )
    }
    val deletedQuickItems = repo.dao.tombstones(TOMBSTONE_QUICK_ITEM)
        .filter { it.key.isNotBlank() && it.key !in activeQuickNames }
        .sortedBy { it.key }
        .map { SyncDeletedQuickItem(name = it.key, deleted_at = it.deleted_at) }

    val barcodeCache = repo.dao.allBarcodeCache()
        .filter { isSyncableBarcode(it.barcode) && it.name.isNotBlank() && !isUnnamed(it.name) }
        .sortedBy { it.barcode }
        .map { c ->
            SyncBarcodeCache(
                barcode = c.barcode,
                name = c.name,
                specification = c.specification,
                brand = c.brand,
                firm = c.firm,
                category = c.category,
                note = c.note,
                source = c.source,
                updated_at = c.updated_at
            )
        }

    SyncPayload(
        format = SYNC_FORMAT,
        exported_at = System.currentTimeMillis(),
        products = products,
        deleted_products = deletedProducts,
        quick_items = quickItems,
        deleted_quick_items = deletedQuickItems,
        barcode_cache = barcodeCache
    )
}

fun exportSyncJson(repo: Repository): String = serializeSyncPayload(exportSyncPayload(repo))

fun planSync(repo: Repository, json: String, overwriteOlder: Boolean = false): SyncPlan {
    val payload = parseSyncPayload(json)
    return planSync(repo, payload, json, overwriteOlder)
}

fun planSync(
    repo: Repository,
    payload: SyncPayload,
    rawJson: String = serializeSyncPayload(payload),
    overwriteOlder: Boolean = false
): SyncPlan {
    val defaultUnit = repo.prefs().defaultUnit.ifBlank { "件" }
    val catMap = repo.dao.allCategories().associateBy { it.id }

    val productActions = mutableListOf<SyncProductAction>()
    val productDeleteActions = mutableListOf<SyncProductDeleteAction>()
    val quickActions = mutableListOf<SyncQuickAction>()
    val quickDeleteActions = mutableListOf<SyncQuickDeleteAction>()
    val cacheActions = mutableListOf<SyncCacheAction>()
    val reasons = mutableListOf<String>()
    var added = 0
    var updated = 0
    var deleted = 0
    var skippedSame = 0
    var skippedLocalNewer = 0
    var quickAdded = 0
    var quickUpdated = 0
    var quickDeleted = 0
    var cacheAdded = 0
    var cacheUpdated = 0
    var errors = 0

    // Deduplicate incoming active products by barcode, keeping the one with highest updated_at.
    val dedupedProducts = linkedMapOf<String, SyncProduct>()
    (payload.products ?: emptyList()).forEachIndexed { idx, raw ->
        val code = raw.barcode.trim()
        if (!isSyncableBarcode(code)) {
            errors++
            if (reasons.size < 6) reasons.add("第 ${idx + 1} 条商品：条码无效")
            return@forEachIndexed
        }
        if (raw.sale_price !in 0..PRICE_LIMIT) {
            errors++
            if (reasons.size < 6) reasons.add("条码 $code：价格超出范围")
            return@forEachIndexed
        }
        val (cleanMajor, cleanSub) = resolveSyncCategories(raw.major_category, raw.category)
        val clean = raw.copy(
            barcode = code,
            name = defaultName(raw.name).take(120),
            major_category = if (cleanSub.isNotEmpty()) cleanMajor else null,
            category = if (cleanSub.isNotEmpty()) cleanSub else cleanMajor,
            specification = raw.specification.trim().take(100),
            unit = raw.unit.trim().take(12).ifBlank { defaultUnit },
            remark = raw.remark.trim().take(500)
        )
        val prev = dedupedProducts[code]
        if (prev == null || clean.updated_at >= prev.updated_at) {
            dedupedProducts[code] = clean
        }
    }

    // Deduplicate incoming product tombstones and reconcile same-payload conflicts by timestamp.
    val dedupedDeletedProducts = linkedMapOf<String, Long>()
    (payload.deleted_products ?: emptyList()).forEach { raw ->
        val code = raw.barcode.trim()
        if (!isSyncableBarcode(code) || raw.deleted_at < 0L) return@forEach
        val prev = dedupedDeletedProducts[code]
        if (prev == null || raw.deleted_at > prev) {
            dedupedDeletedProducts[code] = raw.deleted_at
        }
    }
    val conflictProductCodes = dedupedProducts.keys.intersect(dedupedDeletedProducts.keys).toList()
    for (code in conflictProductCodes) {
        val activeTs = dedupedProducts.getValue(code).updated_at
        val delTs = dedupedDeletedProducts.getValue(code)
        if (delTs > activeTs) dedupedProducts.remove(code) else dedupedDeletedProducts.remove(code)
    }

    for (incoming in dedupedProducts.values) {
        val rawLocal = repo.dao.lookup(incoming.barcode)
        val local = rawLocal?.takeUnless { it.deleted }
        val localTomb = repo.dao.tombstone(TOMBSTONE_PRODUCT, incoming.barcode)?.deleted_at ?: 0L
        val localDeletedAt = maxOf(localTomb, rawLocal?.takeIf { it.deleted }?.updated_at ?: 0L)
        if (local == null) {
            if (localDeletedAt == 0L || overwriteOlder || incoming.updated_at > localDeletedAt) {
                productActions.add(SyncProductAction(incoming, isNew = true))
                added++
            } else {
                skippedLocalNewer++
            }
        } else {
            val localCatPath = categoryPath(local.category_id, catMap)
            val incomingCatPath = resolveSyncCategories(incoming.major_category, incoming.category)
            val same = local.name == incoming.name &&
                local.sale_price == incoming.sale_price &&
                localCatPath == incomingCatPath &&
                local.specification == incoming.specification &&
                local.unit == incoming.unit &&
                local.remark == incoming.remark
            when {
                same -> skippedSame++
                overwriteOlder || incoming.updated_at > local.updated_at -> {
                    productActions.add(SyncProductAction(incoming, isNew = false))
                    updated++
                }
                else -> skippedLocalNewer++
            }
        }
    }

    for ((code, deletedAt) in dedupedDeletedProducts) {
        val rawLocal = repo.dao.lookup(code)
        val local = rawLocal?.takeUnless { it.deleted }
        val localTomb = repo.dao.tombstone(TOMBSTONE_PRODUCT, code)?.deleted_at ?: 0L
        if (local != null) {
            if (overwriteOlder || deletedAt > local.updated_at) {
                productDeleteActions.add(SyncProductDeleteAction(code, deletedAt, activeLocal = true))
                deleted++
            } else {
                skippedLocalNewer++
            }
        } else {
            val existingDelTs = maxOf(localTomb, rawLocal?.takeIf { it.deleted }?.updated_at ?: 0L)
            if (deletedAt > existingDelTs) {
                productDeleteActions.add(SyncProductDeleteAction(code, deletedAt, activeLocal = false))
            }
        }
    }

    // Quick items & quick item tombstones
    val dedupedQuick = linkedMapOf<String, SyncQuickItem>()
    (payload.quick_items ?: emptyList()).forEach { raw ->
        val name = raw.name.trim().take(40)
        if (name.isEmpty() || raw.price !in 0..PRICE_LIMIT) {
            errors++
            if (reasons.size < 6) reasons.add("无码快捷项「$name」无效")
            return@forEach
        }
        val clean = raw.copy(name = name)
        val prev = dedupedQuick[name]
        if (prev == null || clean.updated_at >= prev.updated_at) {
            dedupedQuick[name] = clean
        }
    }

    val dedupedDeletedQuick = linkedMapOf<String, Long>()
    (payload.deleted_quick_items ?: emptyList()).forEach { raw ->
        val name = raw.name.trim().take(40)
        if (name.isEmpty() || raw.deleted_at < 0L) return@forEach
        val prev = dedupedDeletedQuick[name]
        if (prev == null || raw.deleted_at > prev) {
            dedupedDeletedQuick[name] = raw.deleted_at
        }
    }
    val conflictQuickNames = dedupedQuick.keys.intersect(dedupedDeletedQuick.keys).toList()
    for (name in conflictQuickNames) {
        val activeTs = dedupedQuick.getValue(name).updated_at
        val delTs = dedupedDeletedQuick.getValue(name)
        if (delTs > activeTs) dedupedQuick.remove(name) else dedupedDeletedQuick.remove(name)
    }

    for (incoming in dedupedQuick.values) {
        val local = repo.dao.quickItemByName(incoming.name)
        val localDeletedAt = repo.dao.tombstone(TOMBSTONE_QUICK_ITEM, incoming.name)?.deleted_at ?: 0L
        if (local == null) {
            if (localDeletedAt == 0L || overwriteOlder || incoming.updated_at > localDeletedAt) {
                quickActions.add(SyncQuickAction(incoming, isNew = true))
                quickAdded++
            } else {
                skippedLocalNewer++
            }
        } else if (local.price != incoming.price || local.sort_order != incoming.sort_order) {
            if (overwriteOlder || incoming.updated_at > local.updated_at) {
                quickActions.add(SyncQuickAction(incoming, isNew = false))
                quickUpdated++
            } else {
                skippedLocalNewer++
            }
        } else {
            skippedSame++
        }
    }

    for ((name, deletedAt) in dedupedDeletedQuick) {
        val local = repo.dao.quickItemByName(name)
        val localTomb = repo.dao.tombstone(TOMBSTONE_QUICK_ITEM, name)?.deleted_at ?: 0L
        if (local != null) {
            if (overwriteOlder || deletedAt > local.updated_at) {
                quickDeleteActions.add(SyncQuickDeleteAction(name, deletedAt, activeLocal = true))
                quickDeleted++
            } else {
                skippedLocalNewer++
            }
        } else if (deletedAt > localTomb) {
            quickDeleteActions.add(SyncQuickDeleteAction(name, deletedAt, activeLocal = false))
        }
    }

    // Barcode metadata cache: append/merge only, never deleted when products are deleted.
    val dedupedCache = linkedMapOf<String, SyncBarcodeCache>()
    (payload.barcode_cache ?: emptyList()).forEach { raw ->
        val code = raw.barcode.trim()
        val cleanName = raw.name.trim().take(120)
        if (!isSyncableBarcode(code) || cleanName.isBlank() || isUnnamed(cleanName)) return@forEach
        val clean = SyncBarcodeCache(
            barcode = code,
            name = cleanName,
            specification = raw.specification.trim().take(100),
            brand = raw.brand.trim().take(120),
            firm = raw.firm.trim().take(120),
            category = raw.category.trim().take(120),
            note = raw.note.trim().take(500),
            source = raw.source.trim().take(32),
            updated_at = maxOf(raw.updated_at, 0L)
        )
        val prev = dedupedCache[code]
        if (prev == null || clean.updated_at >= prev.updated_at) {
            dedupedCache[code] = clean
        }
    }

    for (incoming in dedupedCache.values) {
        val local = repo.dao.barcodeCache(incoming.barcode)
        if (local == null) {
            cacheActions.add(SyncCacheAction(incoming, isNew = true))
            cacheAdded++
        } else {
            val same = local.name == incoming.name &&
                local.specification == incoming.specification &&
                local.brand == incoming.brand &&
                local.firm == incoming.firm &&
                local.category == incoming.category &&
                local.note == incoming.note &&
                local.source == incoming.source
            val preferRemoteSource = local.source == "local" &&
                incoming.source.isNotBlank() &&
                incoming.source != "local"
            when {
                same -> skippedSame++
                overwriteOlder || incoming.updated_at > local.updated_at || preferRemoteSource -> {
                    cacheActions.add(SyncCacheAction(incoming, isNew = false))
                    cacheUpdated++
                }
                else -> skippedLocalNewer++
            }
        }
    }

    return SyncPlan(
        productActions = productActions,
        productDeleteActions = productDeleteActions,
        quickActions = quickActions,
        quickDeleteActions = quickDeleteActions,
        cacheActions = cacheActions,
        added = added,
        updated = updated,
        deleted = deleted,
        skippedSame = skippedSame,
        skippedLocalNewer = skippedLocalNewer,
        quickAdded = quickAdded,
        quickUpdated = quickUpdated,
        quickDeleted = quickDeleted,
        cacheAdded = cacheAdded,
        cacheUpdated = cacheUpdated,
        errors = errors,
        reasons = reasons,
        rawJson = rawJson,
        overwriteOlder = overwriteOlder
    )
}

fun applySyncPlan(repo: Repository, plan: SyncPlan) = repo.tx {
    val now = System.currentTimeMillis()
    for (action in plan.productActions) {
        val item = action.item
        val (major, sub) = resolveSyncCategories(item.major_category, item.category)
        val catId = repo.resolveOrCreateCategory(major, sub)
        val py = Pinyin.buildIndex(item.name, item.specification, major, sub, item.remark)
        val existing = repo.dao.lookup(item.barcode)
        val localTomb = repo.dao.tombstone(TOMBSTONE_PRODUCT, item.barcode)?.deleted_at ?: 0L
        val ts = if (plan.overwriteOlder) {
            maxOf(now, (existing?.updated_at ?: 0L) + 1, localTomb + 1, item.updated_at)
        } else {
            maxOf(item.updated_at, existing?.updated_at ?: 0L, localTomb + 1, 1L)
        }
        if (existing == null) {
            repo.dao.insert(
                Product(
                    barcode = item.barcode,
                    name = item.name,
                    sale_price = item.sale_price,
                    category_id = catId,
                    specification = item.specification,
                    unit = item.unit,
                    remark = item.remark,
                    deleted = false,
                    created_at = ts,
                    updated_at = ts,
                    pinyin_full = py.full,
                    pinyin_abbr = py.abbr
                )
            )
        } else {
            check(
                repo.dao.update(
                    existing.copy(
                        name = item.name,
                        sale_price = item.sale_price,
                        category_id = catId,
                        specification = item.specification,
                        unit = item.unit,
                        remark = item.remark,
                        deleted = false,
                        updated_at = ts,
                        pinyin_full = py.full,
                        pinyin_abbr = py.abbr
                    )
                ) == 1
            )
        }
        repo.dao.removeTombstone(TOMBSTONE_PRODUCT, item.barcode)
    }

    for (action in plan.productDeleteActions) {
        val existing = repo.dao.lookup(action.barcode)
        val prevTomb = repo.dao.tombstone(TOMBSTONE_PRODUCT, action.barcode)?.deleted_at ?: 0L
        val ts = if (plan.overwriteOlder && existing != null && !existing.deleted) {
            maxOf(now, existing.updated_at + 1, prevTomb + 1, action.deletedAt)
        } else {
            maxOf(action.deletedAt, prevTomb, if (existing != null && !existing.deleted) existing.updated_at + 1 else 0L, 1L)
        }
        if (existing != null && !existing.deleted) {
            check(
                repo.dao.update(
                    existing.copy(
                        deleted = true,
                        updated_at = ts
                    )
                ) == 1
            )
        }
        repo.dao.putTombstone(SyncTombstone(TOMBSTONE_PRODUCT, action.barcode, ts))
        // Intentionally never touch barcode_cache: product deletion only removes from the active product list.
    }

    for (action in plan.quickActions) {
        val item = action.item
        val existing = repo.dao.quickItemByName(item.name)
        val localTomb = repo.dao.tombstone(TOMBSTONE_QUICK_ITEM, item.name)?.deleted_at ?: 0L
        val ts = if (plan.overwriteOlder) {
            maxOf(now, (existing?.updated_at ?: 0L) + 1, localTomb + 1, item.updated_at)
        } else {
            maxOf(item.updated_at, existing?.updated_at ?: 0L, localTomb + 1, 1L)
        }
        if (existing == null) {
            repo.dao.insertQuickItem(
                QuickItem(
                    name = item.name,
                    price = item.price,
                    sort_order = item.sort_order,
                    updated_at = ts
                )
            )
        } else {
            check(
                repo.dao.updateQuickItem(
                    existing.copy(
                        price = item.price,
                        sort_order = item.sort_order,
                        updated_at = ts
                    )
                ) == 1
            )
        }
        repo.dao.removeTombstone(TOMBSTONE_QUICK_ITEM, item.name)
    }

    for (action in plan.quickDeleteActions) {
        val existing = repo.dao.quickItemByName(action.name)
        val prevTomb = repo.dao.tombstone(TOMBSTONE_QUICK_ITEM, action.name)?.deleted_at ?: 0L
        val ts = if (plan.overwriteOlder && existing != null) {
            maxOf(now, existing.updated_at + 1, prevTomb + 1, action.deletedAt)
        } else {
            maxOf(action.deletedAt, prevTomb, if (existing != null) existing.updated_at + 1 else 0L, 1L)
        }
        if (existing != null) {
            repo.dao.deleteQuickItem(existing)
        }
        repo.dao.putTombstone(SyncTombstone(TOMBSTONE_QUICK_ITEM, action.name, ts))
    }

    for (action in plan.cacheActions) {
        val item = action.item
        val existing = repo.dao.barcodeCache(item.barcode)
        val ts = if (plan.overwriteOlder && existing != null) {
            maxOf(now, existing.updated_at + 1, item.updated_at)
        } else {
            maxOf(item.updated_at, existing?.updated_at ?: 0L, 1L)
        }
        repo.dao.putBarcodeCache(
            BarcodeCache(
                barcode = item.barcode,
                name = item.name,
                specification = item.specification,
                brand = item.brand,
                firm = item.firm,
                category = item.category,
                note = item.note,
                source = item.source,
                updated_at = ts
            )
        )
    }
}
