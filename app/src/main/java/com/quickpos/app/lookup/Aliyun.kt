package com.quickpos.app.lookup

import android.os.SystemClock
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.quickpos.app.data.isBarcode13Or14
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import javax.net.ssl.HttpsURLConnection

const val DEFAULT_ALIYUN_ENDPOINT = "https://lhsptmxxcx.market.alicloudapi.com/commodity/barcode/query"
private const val MAX_RESPONSE = 1024 * 1024
private const val MAX_LOG_BODY = 1000

private val DIAGNOSTIC_HEADERS = listOf(
    "X-Ca-Error-Code",
    "X-Ca-Error-Message",
    "X-Ca-Request-Id",
    "Content-Type",
    "Content-Length",
    "Location"
)

internal fun normalizeAliyunEndpoint(raw: String): String {
    val clean = raw.trim()
    if (clean.isEmpty()) return DEFAULT_ALIYUN_ENDPOINT
    require(clean.startsWith("https://", ignoreCase = true) && clean.length in 9..512) {
        "接口地址必须以 https:// 开头"
    }
    val parsed = runCatching { URL(clean) }.getOrNull()
        ?: throw IllegalArgumentException("接口地址格式无效")
    require(parsed.host.isNotBlank()) { "接口地址缺少主机名" }
    return clean
}

internal fun barcodeForm(code: String) = "code=" + URLEncoder.encode(code, "UTF-8")

private fun readLimitedText(stream: InputStream?, maxLength: Int = MAX_RESPONSE): String {
    if (stream == null) return ""
    return stream.bufferedReader(Charsets.UTF_8).use { reader ->
        val buffer = CharArray(4096)
        val text = StringBuilder()
        while (true) {
            val count = reader.read(buffer)
            if (count < 0) break
            if (text.length + count > maxLength) throw IOException("Response exceeds $maxLength chars")
            text.appendRange(buffer, 0, count)
        }
        text.toString()
    }
}

private fun HttpsURLConnection.diagnosticHeaders(): String = DIAGNOSTIC_HEADERS
    .mapNotNull { name -> getHeaderField(name)?.takeIf { it.isNotBlank() }?.let { "$name=$it" } }
    .joinToString(", ")

private fun nowMs(): Long = runCatching { SystemClock.elapsedRealtime() }.getOrElse { System.currentTimeMillis() }

internal suspend fun queryAliyun(
    code: String,
    appCode: String,
    endpoint: String = DEFAULT_ALIYUN_ENDPOINT
): LookupResult = withContext(Dispatchers.IO) {
    val cleanCode = code.trim()
    if (!isBarcode13Or14(cleanCode)) {
        LookupLog.i("[Aliyun] skipped: non-13/14-digit code='$cleanCode' (len=${cleanCode.length})")
        return@withContext LookupResult(LookupStatus.INVALID, "仅支持 13 或 14 位数字条码联网查询，可手动填写")
    }
    if (appCode.isBlank() || appCode.any { it !in '!'..'~' }) {
        LookupLog.w("[Aliyun] skipped: invalid AppCode format (len=${appCode.length}) code=$cleanCode")
        return@withContext LookupResult(LookupStatus.DISABLED, "请在设置中填写有效的 AppCode")
    }
    val targetEndpoint = runCatching { normalizeAliyunEndpoint(endpoint) }.getOrElse {
        LookupLog.w("[Aliyun] skipped: invalid endpoint", it)
        return@withContext errorResult("阿里云接口地址无效，请在设置中核对")
    }
    val startMs = nowMs()
    try {
        val connection = URL(targetEndpoint).openConnection() as HttpsURLConnection
        try {
            val form = barcodeForm(cleanCode).toByteArray(Charsets.UTF_8)
            LookupLog.i("[Aliyun] -> POST $targetEndpoint code=$cleanCode formBytes=${form.size} appCodeLen=${appCode.length}")
            connection.apply {
                requestMethod = "POST"
                instanceFollowRedirects = false
                useCaches = false
                connectTimeout = 5000
                readTimeout = 8000
                doOutput = true
                setFixedLengthStreamingMode(form.size)
                setRequestProperty("Authorization", "APPCODE $appCode")
                setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                setRequestProperty("Accept", "application/json")
            }
            connection.outputStream.use { it.write(form) }
            val status = connection.responseCode
            val elapsedMs = nowMs() - startMs
            val headers = connection.diagnosticHeaders()
            if (status !in 200..299) {
                val readResult = runCatching { readLimitedText(connection.errorStream, MAX_RESPONSE) }
                val errorBody = readResult.getOrNull().orEmpty()
                val logBody = readResult.fold(
                    onSuccess = { it.take(MAX_LOG_BODY) },
                    onFailure = { "<read errorStream failed: ${it.message}>" }
                )
                LookupLog.w(
                    "[Aliyun] <- HTTP $status ${connection.responseMessage.orEmpty()} (${elapsedMs}ms) " +
                        "code=$cleanCode headers={$headers} errorBody=$logBody"
                )
                return@withContext parseAliyunHttpError(cleanCode, status, errorBody)
            }
            val body = readLimitedText(connection.inputStream, MAX_RESPONSE)
            LookupLog.d(
                "[Aliyun] <- HTTP $status (${elapsedMs}ms) code=$cleanCode headers={$headers} " +
                    "bodyLen=${body.length} body=${body.take(MAX_LOG_BODY)}"
            )
            parseAliyun(cleanCode, body)
        } finally {
            connection.disconnect()
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: SocketTimeoutException) {
        LookupLog.e("[Aliyun] timeout (${nowMs() - startMs}ms) code=$cleanCode", e)
        errorResult("阿里云查询超时，可重试或手填")
    } catch (e: IOException) {
        LookupLog.e("[Aliyun] IO error (${nowMs() - startMs}ms) code=$cleanCode: ${e.message}", e)
        errorResult("无法连接阿里云，请检查网络或手动填写")
    }
}

private fun errorResult(text: String) = LookupResult(LookupStatus.ERROR, text)

internal fun aliyunHttpError(status: Int) = when (status) {
    401, 403 -> errorResult("阿里云鉴权失败，请检查 AppCode 和接口授权")
    429 -> LookupResult(LookupStatus.LIMIT, "阿里云查询受限，请稍后再试")
    else -> errorResult("阿里云请求失败（HTTP $status），可手动填写")
}

private fun sanitizeMsg(raw: String): String = raw.filterNot { it.isISOControl() }.trim().take(100)

private fun mapBusinessFailure(code: String, status: Int, msg: String): LookupResult? = when (status) {
    200 -> null
    201 -> {
        LookupLog.i("[Aliyun] business status=201 (missing) code=$code msg=$msg")
        LookupResult(LookupStatus.MISSING, "阿里云未查到此商品，可手动填写")
    }
    400 -> {
        LookupLog.w("[Aliyun] business status=400 (invalid param) code=$code msg=$msg")
        val detail = sanitizeMsg(msg)
        LookupResult(
            LookupStatus.INVALID,
            if (detail.isNotBlank()) "阿里云请求参数有误：$detail" else "阿里云请求参数有误，请核对条码"
        )
    }
    500 -> {
        LookupLog.w("[Aliyun] business status=500 code=$code msg=$msg")
        errorResult("阿里云系统维护中，请稍后再试")
    }
    501 -> {
        LookupLog.w("[Aliyun] business status=501 code=$code msg=$msg")
        errorResult("阿里云数据源维护中，请稍后再试")
    }
    401, 403, 429 -> {
        LookupLog.w("[Aliyun] business status=$status code=$code msg=$msg")
        aliyunHttpError(status)
    }
    else -> {
        LookupLog.w("[Aliyun] business status=$status code=$code msg=$msg")
        errorResult("阿里云查询失败（$status）：" + sanitizeMsg(msg).ifBlank { "请稍后再试" })
    }
}

internal fun parseAliyunHttpError(code: String, httpStatus: Int, errorBody: String): LookupResult {
    if (httpStatus !in listOf(401, 403, 429) && errorBody.isNotBlank()) {
        val root = runCatching { JsonParser.parseString(errorBody).asJsonObject }.getOrNull()
        val businessStatus = root?.field("code")?.toIntOrNull()
        if (businessStatus != null && businessStatus != 200) {
            mapBusinessFailure(code, businessStatus, root.field("msg"))?.let { return it }
        }
    }
    return aliyunHttpError(httpStatus)
}

private fun JsonObject.field(key: String): String = get(key)?.takeIf { it.isJsonPrimitive }
    ?.asString?.trim().orEmpty()

internal fun parseAliyun(code: String, body: String): LookupResult {
    val invalid = errorResult("阿里云返回的资料不完整，可手动填写")
    val root = try {
        JsonParser.parseString(body).asJsonObject
    } catch (e: RuntimeException) {
        LookupLog.w("[Aliyun] parse failed: invalid JSON for code=$code body=${body.take(MAX_LOG_BODY)}", e)
        return invalid
    }
    val status = root.field("code").toIntOrNull()
    val msg = root.field("msg")
    if (status == null) {
        LookupLog.w("[Aliyun] parse failed: missing numeric 'code' for code=$code body=${body.take(MAX_LOG_BODY)}")
        return invalid
    }
    mapBusinessFailure(code, status, msg)?.let { return it }
    val data = root.get("data")?.takeIf { it.isJsonObject }?.asJsonObject ?: run {
        LookupLog.w("[Aliyun] parse failed: missing 'data' object for code=$code")
        return invalid
    }
    val returnedCode = data.field("code")
    if (returnedCode != code) {
        LookupLog.w("[Aliyun] barcode mismatch expected=$code actual=$returnedCode")
        return LookupResult(LookupStatus.CHECK, "无法核对返回的商品条码，已停止回填")
    }
    val name = data.field("goodsName").take(120).ifBlank {
        LookupLog.w("[Aliyun] parse failed: blank goodsName for code=$code")
        return invalid
    }
    val item = LookupItem(
        name,
        data.field("spec").take(100),
        data.field("trademark"),
        data.field("manuName"),
        data.field("goodsType").ifBlank { data.field("gpcType") },
        data.field("note")
    )
    LookupLog.i("[Aliyun] hit code=$code goodsName=${item.name} spec=${item.spec}")
    return LookupResult(LookupStatus.HIT, "已查到阿里云资料，请核对并填写本店售价", item)
}
