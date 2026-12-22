package com.quickpos.app.lookup

import com.quickpos.app.data.Repository
import com.quickpos.app.data.db.Product
import com.quickpos.app.data.isBarcode13Or14
import com.quickpos.app.data.validCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class LookupCoordinator(
    private val scope: CoroutineScope,
    private val serial: CoroutineDispatcher,
    private val repo: Repository,
    private val settings: LookupSettings,
    private val onProductEnriched: (Product) -> Unit,
    private val onCatalogMutated: () -> Unit
) {
    private val lookupLock = Mutex()
    private val inFlightLookups = mutableMapOf<String, Deferred<LookupResult>>()

    suspend fun localProductName(code: String): String? = withContext(serial) {
        repo.dao.lookup(code)?.takeUnless { it.deleted }?.name
    }

    suspend fun cachedLookup(raw: String): LookupItem? {
        val code = raw.trim()
        if (!validCode(code)) return null
        return withContext(serial) { repo.dao.barcodeCache(code)?.toLookupItem() }
    }

    private suspend fun saveLookupCache(code: String, item: LookupItem, source: LookupSource) {
        val written = withContext(serial) {
            repo.saveBarcodeCache(
                barcode = code,
                name = item.name,
                specification = item.spec,
                brand = item.brand,
                firm = item.firm,
                category = item.category,
                note = item.note,
                source = source.name.lowercase()
            )
        }
        if (written?.changed == true) {
            withContext(NonCancellable + Dispatchers.Main.immediate) {
                onCatalogMutated()
            }
        }
    }

    private suspend fun fetchExternalDeduped(code: String, source: LookupSource): LookupResult {
        val key = "${source.name}:$code"
        val deferred = lookupLock.withLock {
            inFlightLookups[key]?.takeIf { it.isActive } ?: scope.async {
                try {
                    val res = lookupProduct(
                        raw = code,
                        source = source,
                        localName = { null },
                        readAppCode = settings::readAppCode,
                        readEndpoint = { settings.endpoint },
                        aliyun = ::queryAliyun,
                        cachedLookup = ::cachedLookup,
                        saveCache = ::saveLookupCache
                    )
                    if (res.state == LookupStatus.HIT && res.item != null) {
                        val item = res.item
                        val enriched = withContext(NonCancellable + serial) {
                            repo.enrichUnnamed(code, item.name, item.spec, item.notes(), item.category)
                        }
                        if (enriched != null) {
                            withContext(NonCancellable + Dispatchers.Main.immediate) {
                                onProductEnriched(enriched)
                                onCatalogMutated()
                            }
                        }
                    }
                    res
                } finally {
                    withContext(NonCancellable) {
                        lookupLock.withLock { inFlightLookups.remove(key) }
                    }
                }
            }.also { inFlightLookups[key] = it }
        }
        return deferred.await()
    }

    suspend fun lookupWithCache(raw: String, source: LookupSource): LookupResult {
        val code = raw.trim()
        if (!validCode(code)) {
            LookupLog.w("[Lookup] invalid code='$code' (rawLen=${raw.length})")
            return LookupResult(LookupStatus.INVALID, "请核对商品条码")
        }
        localProductName(code)?.let {
            LookupLog.i("[Lookup] local hit code=$code name=$it")
            return LookupResult(LookupStatus.LOCAL, "本地已有「$it」，请在商品管理中修改")
        }
        cachedLookup(code)?.let { cached ->
            LookupLog.i("[Lookup] cache hit code=$code name=${cached.name}")
            return LookupResult(LookupStatus.HIT, CACHE_HIT_TEXT, cached)
        }
        if (source == LookupSource.OFFLINE) {
            return LookupResult(LookupStatus.DISABLED, "本地未建档，请手动填写")
        }
        if (source == LookupSource.ALIYUN && !isBarcode13Or14(code)) {
            LookupLog.i("[Lookup] aliyun skipped: non-13/14-digit code=$code")
            return LookupResult(LookupStatus.INVALID, "仅支持 13 或 14 位数字条码联网查询，可手动填写")
        }
        return fetchExternalDeduped(code, source)
    }

    fun enrichFromAliyun(code: String) {
        if (settings.source != LookupSource.ALIYUN || !settings.configured) return
        scope.launch {
            try {
                val cached = cachedLookup(code)
                if (cached != null) {
                    val updated = withContext(serial) {
                        repo.enrichUnnamed(code, cached.name, cached.spec, cached.notes(), cached.category)
                    }
                    if (updated != null) {
                        onProductEnriched(updated)
                        onCatalogMutated()
                    }
                    return@launch
                }
                if (!isBarcode13Or14(code)) {
                    LookupLog.i("[Lookup] enrichFromAliyun skipped: non-13/14-digit code=$code")
                    return@launch
                }
                fetchExternalDeduped(code, LookupSource.ALIYUN)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Offline / failure never blocks fast entry.
            }
        }
    }
}
