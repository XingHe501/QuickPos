package com.quickpos.app.lookup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.quickpos.app.PosModel
import com.quickpos.app.data.isBarcode13Or14
import com.quickpos.app.ui.components.Minor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AliyunSettings(vm: PosModel) {
    val settings = vm.lookupSettings
    val configured = settings.configured
    var editingAppCode by remember { mutableStateOf(false) }
    var editingEndpoint by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }

    Minor(
        if (configured) {
            "AppCode 已配置 · 优先读取本地条码缓存，仅对未缓存的 13/14 位数字条码发起联网查询并自动入库缓存。"
        } else {
            "未配置 AppCode，当前仅查本地与条码缓存。填写后，未缓存的新条码将发送至阿里云查询并入库缓存。"
        }
    )
    Minor(
        if (settings.isCustomEndpoint) "自定义接口：${settings.endpoint}"
        else "默认接口：${settings.endpoint}"
    )

    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        OutlinedButton({ editingAppCode = true }, enabled = !vm.savingKey) {
            Text(if (configured) "更换 AppCode" else "填写 AppCode")
        }
        OutlinedButton({ editingEndpoint = true }, enabled = !vm.savingKey) {
            Text("接口地址")
        }
        if (settings.isCustomEndpoint) {
            TextButton({ vm.resetLookupEndpoint() }, enabled = !vm.savingKey) {
                Text("恢复默认地址")
            }
        }
        if (configured) {
            TextButton({ clearing = true }, enabled = !vm.savingKey) {
                Text("清除 AppCode")
            }
        }
    }

    if (vm.savingKey) LinearProgressIndicator(Modifier.fillMaxWidth())

    if (editingAppCode) {
        // Deliberately not saveable: do not persist a draft key in an Activity state bundle.
        var input by remember { mutableStateOf("") }
        val invalid = input.trim().any { it !in '!'..'~' }
        AlertDialog(
            onDismissRequest = { editingAppCode = false },
            properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
            title = { Text("阿里云 AppCode") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = input,
                        onValueChange = { if (it.length <= 256) input = it },
                        label = { Text("AppCode") },
                        singleLine = true,
                        isError = invalid,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Minor(
                        if (invalid) "仅填写 AppCode，不含空格或 APPCODE 前缀。"
                        else "密钥仅在本机使用 Android Keystore 加密保存，不随收银数据备份。"
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        vm.updateAppCode(input)
                        editingAppCode = false
                    },
                    enabled = input.isNotBlank() && !invalid
                ) { Text("保存") }
            },
            dismissButton = { TextButton({ editingAppCode = false }) { Text("取消") } }
        )
    }

    if (editingEndpoint) {
        var urlInput by remember(settings.endpoint) { mutableStateOf(settings.endpoint) }
        val validationError = remember(urlInput) {
            runCatching { normalizeAliyunEndpoint(urlInput) }.exceptionOrNull()?.message
        }
        AlertDialog(
            onDismissRequest = { editingEndpoint = false },
            title = { Text("条码查询接口地址") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = urlInput,
                        onValueChange = { if (it.length <= 512) urlInput = it },
                        label = { Text("HTTPS 接口地址（留空恢复默认）") },
                        singleLine = true,
                        isError = validationError != null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (validationError != null) {
                        Text(
                            validationError,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    } else {
                        Minor("仅支持 HTTPS 接口；需兼容 POST code= 表单与 APPCODE 请求头协议。留空保存可恢复默认地址。")
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        vm.updateLookupEndpoint(urlInput)
                        editingEndpoint = false
                    },
                    enabled = validationError == null
                ) { Text("保存") }
            },
            dismissButton = { TextButton({ editingEndpoint = false }) { Text("取消") } }
        )
    }

    if (clearing) {
        AlertDialog(
            onDismissRequest = { clearing = false },
            title = { Text("清除 AppCode？") },
            text = { Text("清除后将停止阿里云查询，已录入的商品和本地条码缓存会保留。") },
            confirmButton = {
                TextButton({
                    vm.updateAppCode("")
                    clearing = false
                }) { Text("清除") }
            },
            dismissButton = { TextButton({ clearing = false }) { Text("取消") } }
        )
    }
}

internal fun onlineLookupEnabled(settings: LookupSettings): Boolean =
    settings.source == LookupSource.ALIYUN && settings.configured

@Composable
internal fun ProductLookup(
    vm: PosModel,
    code: String,
    auto: Boolean,
    online: Boolean = onlineLookupEnabled(vm.lookupSettings),
    fill: (LookupItem) -> Unit
) {
    if (code.isBlank()) return
    val settings = vm.lookupSettings
    val source = settings.source
    val useAliyun = online && source == LookupSource.ALIYUN
    val aliyunBlocked = useAliyun && !isBarcode13Or14(code)
    key(code, source, online) {
        // Restoring a form after rotation must not spend another API call.
        var attempted by rememberSaveable { mutableStateOf(false) }
        val autoOnline = online && auto && !attempted && !aliyunBlocked
        var attempt by remember { mutableIntStateOf(if (autoOnline) 1 else 0) }
        var loading by remember { mutableStateOf(attempt != 0) }
        var result by remember { mutableStateOf<LookupResult?>(null) }
        val apply by rememberUpdatedState(fill)

        // Always check local barcode cache first (free, instant, works even offline / without AppCode).
        LaunchedEffect(code, autoOnline) {
            if (autoOnline) return@LaunchedEffect
            if (!auto) delay(120)
            val existingName = runCatching { vm.localProductName(code) }.getOrNull()
            if (existingName != null) return@LaunchedEffect
            val cached = runCatching { vm.cachedLookup(code) }.getOrNull()
            ensureActive()
            if (cached != null && !vm.busy) {
                result = LookupResult(LookupStatus.HIT, CACHE_HIT_TEXT, cached)
                apply(cached)
            }
        }

        LaunchedEffect(attempt) {
            if (attempt == 0) return@LaunchedEffect
            attempted = true
            loading = true
            LookupLog.d("[LookupUI] trigger attempt=$attempt source=$source code=$code auto=$auto")
            try {
                val response = vm.lookupWithCache(code, source)
                ensureActive()
                if (!vm.busy && source == settings.source) {
                    result = response
                    response.item?.let { apply(it) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: java.security.GeneralSecurityException) {
                LookupLog.e("[LookupUI] failed to decrypt AppCode for code=$code", e)
                result = LookupResult(LookupStatus.ERROR, "无法读取 AppCode，请在设置中重新填写")
            } catch (e: Exception) {
                LookupLog.e("[LookupUI] unexpected lookup error source=$source code=$code", e)
                result = LookupResult(LookupStatus.ERROR, "查询失败，可重试或手动填写")
            } finally {
                loading = false
            }
        }

        if (loading) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Minor(lookupLoadingText(source))
        } else {
            result?.let { res -> Minor(res.text) }
            val local = result?.state == LookupStatus.LOCAL
            if (aliyunBlocked && result == null) {
                Minor("仅 13 或 14 位数字条码支持阿里云联网查询，其他条码可直接手动填写")
            }
            if (online) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!local && result?.state != LookupStatus.HIT && !aliyunBlocked) {
                        OutlinedButton({ attempt++ }, enabled = !vm.busy) {
                            Text(if (!attempted) "查询 ${source.title}" else "重试查询")
                        }
                    }
                }
            }
        }
    }
}
