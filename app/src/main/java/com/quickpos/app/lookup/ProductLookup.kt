package com.quickpos.app.lookup

import com.quickpos.app.data.db.BarcodeCache
import com.quickpos.app.data.isBarcode13Or14
import com.quickpos.app.data.validCode
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal enum class LookupSource(val title: String) {
    OFFLINE("仅本地"),
    ALIYUN("阿里云");

    companion object {
        fun fromSetting(value: String?) = entries.firstOrNull { it.name == value } ?: OFFLINE
    }
}

internal data class LookupItem(
    val name: String,
    val spec: String,
    val brand: String,
    val firm: String,
    val category: String,
    val note: String = ""
) {
    fun notes(): String {
        val cleanNote = note.trim()
        if (brand.isBlank() && firm.isBlank() && category.isBlank() &&
            (cleanNote.startsWith("品牌：") || cleanNote.startsWith("厂商：") ||
                cleanNote.startsWith("分类：") || cleanNote.startsWith("备注："))
        ) {
            return cleanNote.take(500)
        }
        return listOf("品牌" to brand, "厂商" to firm, "分类" to category, "备注" to cleanNote)
            .filter { it.second.isNotBlank() }
            .joinToString("；") { "${it.first}：${it.second}" }
            .take(500)
    }
}

internal fun BarcodeCache.toLookupItem(): LookupItem = LookupItem(
    name = name,
    spec = specification,
    brand = brand,
    firm = firm,
    category = category,
    note = note
)

internal const val CACHE_HIT_TEXT = "已命中本地条码缓存，请核对并填写本店售价"

internal enum class LookupStatus { HIT, MISSING, ERROR, LIMIT, CHECK, INVALID, LOCAL, DISABLED }
internal data class LookupResult(val state: LookupStatus, val text: String, val item: LookupItem? = null)

internal fun lookupLoadingText(source: LookupSource): String =
    "正在查询条码缓存 / ${source.title}，可直接填写并保存"

// The local check covers manually entered codes as well as retries from the scan sheet.
// Barcode cache is always checked before any network lookup so the same barcode is never queried repeatedly.
internal suspend fun lookupProduct(
    raw: String,
    source: LookupSource,
    localName: suspend (String) -> String?,
    readAppCode: suspend () -> String,
    readEndpoint: () -> String = { DEFAULT_ALIYUN_ENDPOINT },
    aliyun: suspend (String, String, String) -> LookupResult,
    cachedLookup: suspend (String) -> LookupItem? = { null },
    saveCache: suspend (String, LookupItem, LookupSource) -> Unit = { _, _, _ -> }
): LookupResult {
    val code = raw.trim()
    LookupLog.i("[Lookup] start source=$source code=$code")
    if (!validCode(code)) {
        LookupLog.w("[Lookup] invalid code='$code' (rawLen=${raw.length})")
        return LookupResult(LookupStatus.INVALID, "请核对商品条码")
    }
    localName(code)?.let {
        LookupLog.i("[Lookup] local hit code=$code name=$it")
        return LookupResult(LookupStatus.LOCAL, "本地已有「$it」，请在商品管理中修改")
    }
    currentCoroutineContext().ensureActive()
    cachedLookup(code)?.let { cached ->
        LookupLog.i("[Lookup] cache hit code=$code name=${cached.name}")
        return LookupResult(LookupStatus.HIT, CACHE_HIT_TEXT, cached)
    }
    currentCoroutineContext().ensureActive()
    val result = when (source) {
        LookupSource.OFFLINE -> LookupResult(LookupStatus.DISABLED, "本地未建档，请手动填写")
        LookupSource.ALIYUN -> {
            if (!isBarcode13Or14(code)) {
                LookupLog.i("[Lookup] aliyun skipped: non-13/14-digit code=$code")
                LookupResult(LookupStatus.INVALID, "仅支持 13 或 14 位数字条码联网查询，可手动填写")
            } else {
                val key = readAppCode().trim()
                currentCoroutineContext().ensureActive()
                if (key.isEmpty()) {
                    LookupLog.w("[Lookup] aliyun skipped: AppCode not configured code=$code")
                    LookupResult(LookupStatus.DISABLED, "未设置 AppCode，请手动填写")
                } else {
                    aliyun(code, key, readEndpoint())
                }
            }
        }
    }
    if (result.state == LookupStatus.HIT && result.item != null) {
        withContext(NonCancellable) {
            runCatching { saveCache(code, result.item, source) }
                .onFailure { LookupLog.e("[Lookup] failed to save barcode cache code=$code", it) }
        }
    }
    LookupLog.i("[Lookup] done source=$source code=$code state=${result.state} text=${result.text}")
    return result
}
