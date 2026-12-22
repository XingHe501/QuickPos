package com.quickpos.app.sync

import java.net.URL
import java.net.URLEncoder

const val DEFAULT_REMOTE_ROOT = "quickpos-sync"
const val DEFAULT_SYNC_PROFILE = "default"

enum class WebDavProvider(
    val title: String,
    val defaultUrl: String,
    val passwordPlaceholder: String,
    val passwordHint: String
) {
    JIANGUOYUN(
        title = "坚果云",
        defaultUrl = "https://dav.jianguoyun.com/dav/",
        passwordPlaceholder = "应用密码（坚果云请使用「第三方应用密码」）",
        passwordHint = "请在坚果云「安全选项」中生成「第三方应用密码」，不要使用登录密码。"
    ),
    NEXTCLOUD(
        title = "Nextcloud / OwnCloud",
        defaultUrl = "https://",
        passwordPlaceholder = "应用密码或账户密码",
        passwordHint = "建议使用网盘安全设置中生成的「应用密码」。"
    ),
    INFINICLOUD(
        title = "InfiniCLOUD",
        defaultUrl = "https://",
        passwordPlaceholder = "WebDAV 应用密码",
        passwordHint = "请填写 InfiniCLOUD 提供的 WebDAV 地址及应用密码。"
    ),
    CUSTOM(
        title = "自定义",
        defaultUrl = "https://",
        passwordPlaceholder = "WebDAV 密码或应用密码",
        passwordHint = "仅支持 HTTPS WebDAV 服务器，密码仅在本机加密保存。"
    );

    companion object {
        fun fromName(name: String?): WebDavProvider =
            entries.firstOrNull { it.name == name } ?: JIANGUOYUN
    }
}

data class WebDavConfig(
    val provider: WebDavProvider = WebDavProvider.JIANGUOYUN,
    val serverUrl: String = WebDavProvider.JIANGUOYUN.defaultUrl,
    val username: String = "",
    val remoteRoot: String = DEFAULT_REMOTE_ROOT,
    val profileName: String = DEFAULT_SYNC_PROFILE
) {
    fun fileUrl(): String = buildWebDavFileUrl(serverUrl, remoteRoot, profileName)
    fun qsbFileUrl(): String = buildWebDavQsbUrl(serverUrl, remoteRoot, profileName)
}

internal fun normalizeServerUrl(raw: String): String {
    val clean = raw.trim()
    require(clean.startsWith("https://", ignoreCase = true) && clean.length in 9..512) {
        "WebDAV 服务器地址必须以 https:// 开头"
    }
    val parsed = runCatching { URL(clean) }.getOrNull()
        ?: throw IllegalArgumentException("WebDAV 服务器地址格式无效")
    require(parsed.host.isNotBlank()) { "WebDAV 服务器地址缺少主机名" }
    return if (clean.endsWith("/")) clean else "$clean/"
}

internal fun normalizeRemoteRoot(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    val segments = trimmed.split('/').filter { it.isNotEmpty() }
    for (seg in segments) {
        require(seg != "." && seg != ".." && !seg.contains('\\') && seg.none { it.isISOControl() }) {
            "远程根目录不能包含非法路径字符"
        }
    }
    val joined = segments.joinToString("/")
    require(joined.length <= 128) { "远程根目录过长" }
    return joined
}

internal fun normalizeProfileName(raw: String): String {
    val clean = raw.trim()
    require(clean.length in 1..64) { "同步配置名须为 1 至 64 个字符" }
    require(
        clean != "." && clean != ".." &&
            !clean.contains('/') && !clean.contains('\\') &&
            clean.none { it.isISOControl() || it.isWhitespace() }
    ) { "同步配置名不能包含空格或路径符号" }
    return clean
}

private fun encodePathSegment(seg: String): String =
    URLEncoder.encode(seg, "UTF-8").replace("+", "%20")

internal fun buildWebDavDirUrls(serverUrl: String, remoteRoot: String): List<String> {
    val base = normalizeServerUrl(serverUrl)
    val root = normalizeRemoteRoot(remoteRoot)
    if (root.isEmpty()) return emptyList()
    val result = mutableListOf<String>()
    var prefix = base
    for (seg in root.split('/')) {
        prefix += "${encodePathSegment(seg)}/"
        result.add(prefix)
    }
    return result
}

private fun profileStem(profile: String): String = when {
    profile.endsWith(".json", ignoreCase = true) -> profile.dropLast(5)
    profile.endsWith(".qsb", ignoreCase = true) -> profile.dropLast(4)
    else -> profile
}.ifEmpty { DEFAULT_SYNC_PROFILE }

internal fun buildWebDavFileUrl(serverUrl: String, remoteRoot: String, profileName: String): String {
    val base = normalizeServerUrl(serverUrl)
    val root = normalizeRemoteRoot(remoteRoot)
    val profile = normalizeProfileName(profileName)
    val dirPart = if (root.isEmpty()) "" else root.split('/').joinToString("/") { encodePathSegment(it) } + "/"
    val fileName = "${profileStem(profile)}.json"
    return base + dirPart + encodePathSegment(fileName)
}

internal fun buildWebDavQsbUrl(serverUrl: String, remoteRoot: String, profileName: String): String {
    val base = normalizeServerUrl(serverUrl)
    val root = normalizeRemoteRoot(remoteRoot)
    val profile = normalizeProfileName(profileName)
    val dirPart = if (root.isEmpty()) "" else root.split('/').joinToString("/") { encodePathSegment(it) } + "/"
    val fileName = "${profileStem(profile)}.qsb"
    return base + dirPart + encodePathSegment(fileName)
}

enum class AutoSyncState { IDLE, SYNCING, OK, ERROR }

data class CloudUploadSummary(
    val products: Int,
    val deletedProducts: Int = 0,
    val quickItems: Int,
    val barcodeCache: Int = 0,
    val createdFolder: Boolean = false,
    val qsbUploaded: Boolean = false,
    val qsbBytes: Long = 0L
)

data class BidirectionalSyncResult(
    val pulledRemote: Boolean,
    val added: Int = 0,
    val updated: Int = 0,
    val deleted: Int = 0,
    val quickAdded: Int = 0,
    val quickUpdated: Int = 0,
    val quickDeleted: Int = 0,
    val cacheAdded: Int = 0,
    val cacheUpdated: Int = 0,
    val uploaded: Boolean = false,
    val restoredQsb: Boolean = false,
    val uploadedQsb: Boolean = false,
    val createdFolder: Boolean = false,
    val uploadedProducts: Int = 0,
    val uploadedCache: Int = 0
) {
    val pulledChanges: Int
        get() = added + updated + deleted + quickAdded + quickUpdated + quickDeleted + cacheAdded + cacheUpdated +
            (if (restoredQsb) 1 else 0)

    fun summaryText(): String {
        val parts = mutableListOf<String>()
        if (restoredQsb) parts.add("已恢复云端 .qsb")
        if (added > 0) parts.add("新增商品 $added")
        if (updated > 0) parts.add("更新商品 $updated")
        if (deleted > 0) parts.add("删除商品 $deleted")
        val quickDelta = quickAdded + quickUpdated + quickDeleted
        if (quickDelta > 0) parts.add("快捷项变更 $quickDelta")
        val cacheDelta = cacheAdded + cacheUpdated
        if (cacheDelta > 0) parts.add("条码缓存 +$cacheDelta")
        val uploadLabel = when {
            uploaded && uploadedQsb -> "JSON 与 .qsb"
            uploaded -> "JSON"
            uploadedQsb -> ".qsb"
            else -> ""
        }
        return when {
            parts.isEmpty() && uploaded && uploadedQsb ->
                (if (createdFolder) "已创建云端目录并同步" else "云端已同步") +
                    "：$uploadedProducts 种商品，$uploadedCache 条条码缓存（JSON + .qsb）"
            parts.isEmpty() && uploaded ->
                (if (createdFolder) "已创建云端目录并同步" else "云端已同步") +
                    "：$uploadedProducts 种商品，$uploadedCache 条条码缓存"
            parts.isEmpty() && uploadedQsb -> "同步完成：已更新云端 .qsb 备份"
            parts.isEmpty() -> "同步完成：本地与云端已是最新"
            uploadLabel.isNotEmpty() -> "双向同步完成：${parts.joinToString("、")}，已上传 $uploadLabel"
            else -> "同步完成：${parts.joinToString("、")}"
        }
    }
}
