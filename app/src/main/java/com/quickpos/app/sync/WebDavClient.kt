package com.quickpos.app.sync

import com.quickpos.app.data.Repository
import java.io.BufferedReader
import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.net.URL
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

private const val MAX_CLOUD_BYTES = 32 * 1024 * 1024
private const val MAX_CLOUD_QSB_BYTES = 128L * 1024 * 1024

internal fun basicAuthHeader(user: String, pass: String): String {
    val raw = "$user:$pass".toByteArray(Charsets.UTF_8)
    return "Basic " + java.util.Base64.getEncoder().encodeToString(raw)
}

internal fun parseHttpStatusCode(statusLine: String?): Int {
    if (statusLine.isNullOrBlank()) return 0
    val parts = statusLine.trim().split(Regex("\\s+"))
    if (parts.size < 2 || !parts[0].startsWith("HTTP/", ignoreCase = true)) return 0
    return parts[1].toIntOrNull() ?: 0
}

internal fun isMkcolCreatedOrExists(status: Int): Boolean =
    status in 200..299 || status == 301 || status == 302 || status == 405

// Sends a TLS+SNI+hostname-verified HTTP/1.1 WebDAV request (MKCOL / PROPFIND)
// since Android's HttpURLConnection rejects non-standard WebDAV verbs.
private fun webDavSocketRequest(
    method: String,
    targetUrl: String,
    auth: String,
    extraHeaders: Map<String, String> = emptyMap()
): Int {
    val parsed = URL(targetUrl)
    require(parsed.protocol.equals("https", ignoreCase = true)) { "仅支持 HTTPS WebDAV" }
    val host = parsed.host
    val port = if (parsed.port > 0) parsed.port else 443
    val hostToken = if (':' in host) "[$host]" else host
    val hostHeader = if (parsed.port > 0 && parsed.port != 443) "$hostToken:$port" else hostToken
    val requestTarget = parsed.file.ifEmpty { "/" }
    val socket = SSLSocketFactory.getDefault().createSocket() as SSLSocket
    try {
        socket.sslParameters = socket.sslParameters.apply {
            endpointIdentificationAlgorithm = "HTTPS"
            if (host.any { it.isLetter() } && ':' !in host) {
                serverNames = listOf(SNIHostName(host))
            }
        }
        socket.connect(InetSocketAddress(host, port), 6000)
        socket.soTimeout = 8000
        socket.startHandshake()
        if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(host, socket.session)) {
            throw IOException("SSL hostname verification failed for $host")
        }
        val req = buildString {
            append("$method $requestTarget HTTP/1.1\r\n")
            append("Host: $hostHeader\r\n")
            append("User-Agent: QuickPOS\r\n")
            append("Authorization: $auth\r\n")
            extraHeaders.forEach { (k, v) -> append("$k: $v\r\n") }
            append("Content-Length: 0\r\n")
            append("Connection: close\r\n\r\n")
        }
        socket.outputStream.write(req.toByteArray(Charsets.UTF_8))
        socket.outputStream.flush()
        val statusLine = BufferedReader(InputStreamReader(socket.inputStream, Charsets.US_ASCII)).readLine()
        return parseHttpStatusCode(statusLine)
    } finally {
        runCatching { socket.close() }
    }
}

private data class EnsureDirsResult(val createdAny: Boolean, val lastFailure: String?)

private fun ensureRemoteDirs(config: WebDavConfig, auth: String): EnsureDirsResult {
    val dirs = buildWebDavDirUrls(config.serverUrl, config.remoteRoot)
    var createdAny = false
    var lastFailure: String? = null
    for (dir in dirs) {
        val status = try {
            webDavSocketRequest("MKCOL", dir, auth)
        } catch (e: IOException) {
            lastFailure = e.message ?: "网络异常"
            continue
        }
        when {
            status == 201 -> createdAny = true
            isMkcolCreatedOrExists(status) -> Unit
            status == 401 || status == 403 -> throw IllegalArgumentException("云端鉴权失败，请检查账户和应用密码")
            else -> lastFailure = "HTTP $status"
        }
    }
    return EnsureDirsResult(createdAny, lastFailure)
}

fun testWebDavConnection(config: WebDavConfig, password: String) {
    val baseUrl = normalizeServerUrl(config.serverUrl)
    require(config.username.isNotBlank() && password.isNotBlank()) { "请填写 WebDAV 账户和密码" }
    normalizeRemoteRoot(config.remoteRoot)
    normalizeProfileName(config.profileName)
    val auth = basicAuthHeader(config.username.trim(), password.trim())
    try {
        val propStatus = webDavSocketRequest("PROPFIND", baseUrl, auth, mapOf("Depth" to "0"))
        when (propStatus) {
            in 200..299, 207 -> return
            401, 403 -> throw IllegalArgumentException("鉴权失败，请检查账户和应用密码")
            405, 501, 0 -> Unit // Fallback to OPTIONS below if server rejects PROPFIND without body.
            else -> throw IllegalArgumentException("连接失败（HTTP $propStatus），请检查服务器地址")
        }
        val conn = URL(baseUrl).openConnection() as HttpsURLConnection
        try {
            conn.apply {
                requestMethod = "OPTIONS"
                instanceFollowRedirects = false
                useCaches = false
                connectTimeout = 6000
                readTimeout = 8000
                setRequestProperty("User-Agent", "QuickPOS")
                setRequestProperty("Authorization", auth)
            }
            val status = conn.responseCode
            when (status) {
                in 200..299, 207 -> Unit
                401, 403 -> throw IllegalArgumentException("鉴权失败，请检查账户和应用密码")
                else -> throw IllegalArgumentException("连接失败（HTTP $status），请检查服务器地址")
            }
        } finally {
            conn.disconnect()
        }
    } catch (e: SocketTimeoutException) {
        throw IllegalArgumentException("连接服务器超时，请检查网络或地址", e)
    } catch (e: IOException) {
        throw IllegalArgumentException("无法连接服务器，请检查网络或地址", e)
    }
}

internal fun uploadJsonToWebDav(jsonBytes: ByteArray, config: WebDavConfig, password: String): Boolean {
    val fileUrl = config.fileUrl()
    require(config.username.isNotBlank() && password.isNotBlank()) { "请先完善 WebDAV 账户与密码" }
    val auth = basicAuthHeader(config.username.trim(), password.trim())

    // Automatically create remote root folder(s) if not yet present (e.g. quickpos-sync/).
    val dirResult = ensureRemoteDirs(config, auth)

    try {
        val putConn = URL(fileUrl).openConnection() as HttpsURLConnection
        try {
            putConn.apply {
                requestMethod = "PUT"
                instanceFollowRedirects = false
                useCaches = false
                connectTimeout = 6000
                readTimeout = 20000
                doOutput = true
                setFixedLengthStreamingMode(jsonBytes.size)
                setRequestProperty("User-Agent", "QuickPOS")
                setRequestProperty("Authorization", auth)
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            }
            putConn.outputStream.use { it.write(jsonBytes) }
            val status = putConn.responseCode
            when (status) {
                in 200..299 -> Unit
                401, 403 -> throw IllegalArgumentException("云端写入鉴权失败，请检查账户和应用密码")
                409 -> {
                    val detail = dirResult.lastFailure?.let { "（$it）" }.orEmpty()
                    throw IllegalArgumentException("云端目录不存在且自动创建失败$detail，请检查远程根目录")
                }
                else -> throw IllegalArgumentException("上传云端商品库失败（HTTP $status）")
            }
        } finally {
            putConn.disconnect()
        }
    } catch (e: SocketTimeoutException) {
        throw IllegalArgumentException("上传云端超时，请稍后重试", e)
    } catch (e: IOException) {
        throw IllegalArgumentException("上传云端失败，请检查网络或地址", e)
    }

    return dirResult.createdAny
}

fun uploadToWebDav(repo: Repository, config: WebDavConfig, password: String): CloudUploadSummary {
    val payload = exportSyncPayload(repo)
    val jsonBytes = serializeSyncPayload(payload).toByteArray(Charsets.UTF_8)
    val createdFolder = uploadJsonToWebDav(jsonBytes, config, password)
    return CloudUploadSummary(
        products = payload.products?.size ?: 0,
        deletedProducts = payload.deleted_products?.size ?: 0,
        quickItems = payload.quick_items?.size ?: 0,
        barcodeCache = payload.barcode_cache?.size ?: 0,
        createdFolder = createdFolder
    )
}

fun pullFromWebDavOrNull(config: WebDavConfig, password: String): String? {
    val fileUrl = config.fileUrl()
    require(config.username.isNotBlank() && password.isNotBlank()) { "请先完善 WebDAV 账户与密码" }
    val auth = basicAuthHeader(config.username.trim(), password.trim())

    try {
        val getConn = URL(fileUrl).openConnection() as HttpsURLConnection
        try {
            getConn.apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                useCaches = false
                connectTimeout = 6000
                readTimeout = 15000
                setRequestProperty("User-Agent", "QuickPOS")
                setRequestProperty("Authorization", auth)
                setRequestProperty("Accept", "application/json")
            }
            val status = getConn.responseCode
            return when (status) {
                in 200..299 -> {
                    val body = getConn.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                        val sb = StringBuilder()
                        val buf = CharArray(8192)
                        while (true) {
                            val n = reader.read(buf)
                            if (n < 0) break
                            require(sb.length + n <= MAX_CLOUD_BYTES) { "云端同步文件过大" }
                            sb.append(buf, 0, n)
                        }
                        sb.toString()
                    }
                    require(body.isNotBlank()) { "云端同步文件为空" }
                    body
                }
                404 -> null
                401, 403 -> throw IllegalArgumentException("云端鉴权失败，请检查账户和应用密码")
                else -> throw IllegalArgumentException("拉取云端商品库失败（HTTP $status）")
            }
        } finally {
            getConn.disconnect()
        }
    } catch (e: SocketTimeoutException) {
        throw IllegalArgumentException("连接云端超时，请检查网络后重试", e)
    } catch (e: IOException) {
        throw IllegalArgumentException("无法连接云端服务器，请检查网络或地址", e)
    }
}

fun pullFromWebDav(config: WebDavConfig, password: String): String =
    pullFromWebDavOrNull(config, password)
        ?: throw IllegalArgumentException("云端暂无「${config.profileName}」同步数据，请先在其他设备点击上传")

internal fun remoteFileExistsOnWebDav(targetUrl: String, config: WebDavConfig, password: String): Boolean {
    require(config.username.isNotBlank() && password.isNotBlank()) { "请先完善 WebDAV 账户与密码" }
    val auth = basicAuthHeader(config.username.trim(), password.trim())
    try {
        val conn = URL(targetUrl).openConnection() as HttpsURLConnection
        try {
            conn.apply {
                requestMethod = "HEAD"
                instanceFollowRedirects = false
                useCaches = false
                connectTimeout = 6000
                readTimeout = 8000
                setRequestProperty("User-Agent", "QuickPOS")
                setRequestProperty("Authorization", auth)
            }
            val status = conn.responseCode
            return when (status) {
                in 200..299 -> true
                404 -> false
                401, 403 -> throw IllegalArgumentException("云端鉴权失败，请检查账户和应用密码")
                405, 501 -> {
                    val propStatus = webDavSocketRequest("PROPFIND", targetUrl, auth, mapOf("Depth" to "0"))
                    when (propStatus) {
                        in 200..299, 207 -> true
                        404 -> false
                        401, 403 -> throw IllegalArgumentException("云端鉴权失败，请检查账户和应用密码")
                        else -> false
                    }
                }
                else -> false
            }
        } finally {
            conn.disconnect()
        }
    } catch (e: SocketTimeoutException) {
        throw IllegalArgumentException("连接云端超时，请检查网络后重试", e)
    } catch (e: IOException) {
        throw IllegalArgumentException("无法连接云端服务器，请检查网络或地址", e)
    }
}

internal fun uploadQsbFileToWebDav(
    file: File,
    config: WebDavConfig,
    password: String,
    ensureDirs: Boolean = true
): Boolean {
    require(file.isFile && file.length() > 32L) { "本地 .qsb 备份文件无效" }
    require(file.length() <= MAX_CLOUD_QSB_BYTES) { "本地 .qsb 备份过大，超出云端上传上限" }
    val fileUrl = config.qsbFileUrl()
    require(config.username.isNotBlank() && password.isNotBlank()) { "请先完善 WebDAV 账户与密码" }
    val auth = basicAuthHeader(config.username.trim(), password.trim())
    val dirResult = if (ensureDirs) ensureRemoteDirs(config, auth) else EnsureDirsResult(false, null)

    try {
        val putConn = URL(fileUrl).openConnection() as HttpsURLConnection
        try {
            putConn.apply {
                requestMethod = "PUT"
                instanceFollowRedirects = false
                useCaches = false
                connectTimeout = 6000
                readTimeout = 30000
                doOutput = true
                setFixedLengthStreamingMode(file.length())
                setRequestProperty("User-Agent", "QuickPOS")
                setRequestProperty("Authorization", auth)
                setRequestProperty("Content-Type", "application/octet-stream")
            }
            putConn.outputStream.use { out ->
                file.inputStream().buffered().use { it.copyTo(out, 65536) }
            }
            val status = putConn.responseCode
            when (status) {
                in 200..299 -> Unit
                401, 403 -> throw IllegalArgumentException("云端写入鉴权失败，请检查账户和应用密码")
                409 -> {
                    val detail = dirResult.lastFailure?.let { "（$it）" }.orEmpty()
                    throw IllegalArgumentException("云端目录不存在且自动创建失败$detail，请检查远程根目录")
                }
                else -> throw IllegalArgumentException("上传云端 .qsb 备份失败（HTTP $status）")
            }
        } finally {
            putConn.disconnect()
        }
    } catch (e: SocketTimeoutException) {
        throw IllegalArgumentException("上传云端 .qsb 超时，请稍后重试", e)
    } catch (e: IOException) {
        throw IllegalArgumentException("上传云端 .qsb 失败，请检查网络或地址", e)
    }
    return dirResult.createdAny
}

internal fun pullQsbFromWebDavOrNull(targetFile: File, config: WebDavConfig, password: String): Boolean {
    val fileUrl = config.qsbFileUrl()
    require(config.username.isNotBlank() && password.isNotBlank()) { "请先完善 WebDAV 账户与密码" }
    val auth = basicAuthHeader(config.username.trim(), password.trim())

    try {
        val getConn = URL(fileUrl).openConnection() as HttpsURLConnection
        try {
            getConn.apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                useCaches = false
                connectTimeout = 6000
                readTimeout = 30000
                setRequestProperty("User-Agent", "QuickPOS")
                setRequestProperty("Authorization", auth)
                setRequestProperty("Accept", "application/octet-stream")
            }
            val status = getConn.responseCode
            return when (status) {
                in 200..299 -> {
                    targetFile.parentFile?.mkdirs()
                    var total = 0L
                    getConn.inputStream.buffered().use { input ->
                        targetFile.outputStream().buffered().use { out ->
                            val buf = ByteArray(65536)
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                total += n
                                require(total <= MAX_CLOUD_QSB_BYTES) { "云端 .qsb 备份文件过大" }
                                out.write(buf, 0, n)
                            }
                        }
                    }
                    if (total <= 32L) {
                        targetFile.delete()
                        throw IllegalArgumentException("云端 .qsb 备份文件为空或不完整")
                    }
                    true
                }
                404 -> {
                    targetFile.delete()
                    false
                }
                401, 403 -> throw IllegalArgumentException("云端鉴权失败，请检查账户和应用密码")
                else -> throw IllegalArgumentException("拉取云端 .qsb 备份失败（HTTP $status）")
            }
        } finally {
            getConn.disconnect()
        }
    } catch (e: SocketTimeoutException) {
        targetFile.delete()
        throw IllegalArgumentException("连接云端超时，请检查网络后重试", e)
    } catch (e: IOException) {
        targetFile.delete()
        throw IllegalArgumentException("无法连接云端服务器，请检查网络或地址", e)
    } catch (e: Exception) {
        targetFile.delete()
        throw e
    }
}
