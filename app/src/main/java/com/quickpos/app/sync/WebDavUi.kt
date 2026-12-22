package com.quickpos.app.sync

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.quickpos.app.PosModel
import com.quickpos.app.data.stamp
import com.quickpos.app.ui.components.Minor

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WebDavSyncCard(vm: PosModel) {
    val dav = vm.webDavSettings
    val cacheCount by vm.barcodeCacheCount.collectAsState()
    var provider by remember(dav.provider) { mutableStateOf(dav.provider) }
    var serverUrl by rememberSaveable(dav.serverUrl) { mutableStateOf(dav.serverUrl) }
    var username by rememberSaveable(dav.username) { mutableStateOf(dav.username) }
    // Deliberately not saveable: do not persist a draft password in an Activity state bundle.
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var remoteRoot by rememberSaveable(dav.remoteRoot) { mutableStateOf(dav.remoteRoot) }
    var profileName by rememberSaveable(dav.profileName) { mutableStateOf(dav.profileName) }
    var providerMenu by remember { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf(!dav.configured) }
    var clearConfirm by remember { mutableStateOf(false) }

    val dirty = provider != dav.provider ||
        serverUrl.trim() != dav.serverUrl ||
        username.trim() != dav.username ||
        password.isNotEmpty() ||
        remoteRoot.trim() != dav.remoteRoot ||
        profileName.trim() != dav.profileName

    val resolvedPreview = remember(serverUrl, remoteRoot, profileName) {
        runCatching { buildWebDavFileUrl(serverUrl, remoteRoot, profileName) }.getOrNull()
    }
    val resolvedQsbPreview = remember(serverUrl, remoteRoot, profileName) {
        runCatching { buildWebDavQsbUrl(serverUrl, remoteRoot, profileName) }.getOrNull()
    }
    val canSubmit = !vm.busy && !vm.savingKey &&
        serverUrl.trim().startsWith("https://", ignoreCase = true) &&
        username.isNotBlank() &&
        profileName.isNotBlank() &&
        (password.isNotBlank() || dav.hasPassword)

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth().padding(14.dp)) {
            val wide = maxWidth >= 500.dp
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("WebDAV 云端同步", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Minor(
                            if (dav.configured) {
                                "${dav.provider.title} · 条码缓存 $cacheCount 条 · " +
                                    when {
                                        vm.autoSyncState == AutoSyncState.SYNCING -> "同步中…"
                                        dav.pendingUpload || dav.pendingQsbUpload -> "有待同步变更"
                                        dav.lastSyncAt > 0 -> "上次同步 ${stamp(dav.lastSyncAt)}"
                                        else -> "已保存配置"
                                    }
                            } else "未配置 · 本机条码缓存 $cacheCount 条"
                        )
                    }
                    TextButton(onClick = { expanded = !expanded }) {
                        Text(if (expanded) "收起" else "展开配置")
                    }
                }

                if (dav.configured) {
                    if (vm.autoSyncState == AutoSyncState.SYNCING) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { vm.setWebDavAutoSync(!dav.autoSync) },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("自动双向同步（JSON + .qsb）", fontWeight = FontWeight.SemiBold)
                            Minor("变更商品、条码缓存、结账或改设置后自动同步 JSON 与 .qsb 完整备份；全新设备启动自动恢复云端 .qsb 并合并最新商品。注意：.qsb 不含文件加密，请使用个人可信私密 WebDAV。")
                        }
                        Spacer(Modifier.width(8.dp))
                        Switch(checked = dav.autoSync, onCheckedChange = { vm.setWebDavAutoSync(it) })
                    }
                    if (vm.autoSyncMessage.isNotBlank()) {
                        Text(
                            vm.autoSyncMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (vm.autoSyncState == AutoSyncState.ERROR) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                    Button(
                        onClick = { vm.syncNowWebDav() },
                        enabled = !vm.busy && !vm.savingKey && !dirty && vm.autoSyncState != AutoSyncState.SYNCING,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Outlined.Sync, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("立即双向同步", fontWeight = FontWeight.Bold)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { vm.uploadWebDav() },
                            enabled = !vm.busy && !vm.savingKey && !dirty && vm.autoSyncState != AutoSyncState.SYNCING,
                            modifier = Modifier.weight(1f).heightIn(min = 42.dp),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Outlined.CloudUpload, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("上传覆盖")
                        }
                        FilledTonalButton(
                            onClick = { vm.pullWebDav() },
                            enabled = !vm.busy && !vm.savingKey && !dirty && vm.autoSyncState != AutoSyncState.SYNCING,
                            modifier = Modifier.weight(1f).heightIn(min = 42.dp),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Outlined.CloudDownload, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("拉取预览")
                        }
                    }
                    OutlinedButton(
                        onClick = { vm.pullQsbWebDav() },
                        enabled = !vm.busy && !vm.savingKey && !dirty && vm.autoSyncState != AutoSyncState.SYNCING,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Outlined.Restore, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("从云端恢复完整备份 (.qsb)")
                    }
                    if (dirty) {
                        Minor("配置有未保存修改，请先点击「保存配置」后再同步。")
                    }
                }

                if (expanded) {
                    if (dav.configured) HorizontalDivider()

                    WebDavFormRow("服务商", wide) {
                        ExposedDropdownMenuBox(
                            expanded = providerMenu,
                            onExpandedChange = { providerMenu = !providerMenu },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            OutlinedTextField(
                                value = provider.title,
                                onValueChange = {},
                                readOnly = true,
                                singleLine = true,
                                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = providerMenu) },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.menuAnchor(MenuAnchorType.PrimaryNotEditable).fillMaxWidth()
                            )
                            ExposedDropdownMenu(
                                expanded = providerMenu,
                                onDismissRequest = { providerMenu = false }
                            ) {
                                WebDavProvider.entries.forEach { item ->
                                    DropdownMenuItem(
                                        text = { Text(item.title) },
                                        onClick = {
                                            val oldDefault = provider.defaultUrl
                                            provider = item
                                            if (item == WebDavProvider.JIANGUOYUN || serverUrl.isBlank() || serverUrl == oldDefault) {
                                                serverUrl = item.defaultUrl
                                            }
                                            providerMenu = false
                                        }
                                    )
                                }
                            }
                        }
                    }

                    WebDavFormRow("WebDAV 服务器地址", wide) {
                        OutlinedTextField(
                            value = serverUrl,
                            onValueChange = { serverUrl = it.take(512) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            placeholder = { Text(provider.defaultUrl, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                            shape = RoundedCornerShape(12.dp)
                        )
                    }

                    WebDavFormRow("WebDAV 账户", wide) {
                        OutlinedTextField(
                            value = username,
                            onValueChange = { username = it.take(128) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            placeholder = { Text("邮箱或用户名", maxLines = 1) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                            shape = RoundedCornerShape(12.dp)
                        )
                    }

                    WebDavFormRow("WebDAV 密码", wide) {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedTextField(
                                value = password,
                                onValueChange = { password = it.take(256) },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                placeholder = {
                                    Text(
                                        if (dav.hasPassword) "已加密保存（留空则保持原密码）" else provider.passwordPlaceholder,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                                trailingIcon = {
                                    IconButton(onClick = { showPassword = !showPassword }) {
                                        Icon(
                                            if (showPassword) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                                            contentDescription = if (showPassword) "隐藏密码" else "显示密码"
                                        )
                                    }
                                },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                                shape = RoundedCornerShape(12.dp)
                            )
                            Row(
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    Icons.Outlined.Info,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp).padding(top = 1.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Minor(provider.passwordHint)
                            }
                        }
                    }

                    WebDavFormRow("远程根目录", wide) {
                        OutlinedTextField(
                            value = remoteRoot,
                            onValueChange = { remoteRoot = it.take(128) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            placeholder = { Text(DEFAULT_REMOTE_ROOT, maxLines = 1) },
                            shape = RoundedCornerShape(12.dp)
                        )
                    }

                    WebDavFormRow("同步配置名", wide) {
                        OutlinedTextField(
                            value = profileName,
                            onValueChange = { profileName = it.take(64) },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            placeholder = { Text(DEFAULT_SYNC_PROFILE, maxLines = 1) },
                            shape = RoundedCornerShape(12.dp)
                        )
                    }

                    if (resolvedPreview != null && resolvedQsbPreview != null) {
                        Minor("同步文件：$resolvedPreview 与 $resolvedQsbPreview（云端无此文件夹时上传将自动创建）")
                    }

                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = {
                                vm.saveWebDav(provider, serverUrl, username, password, remoteRoot, profileName)
                                password = ""
                            },
                            enabled = canSubmit && (dirty || !dav.configured),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("保存配置")
                        }
                        OutlinedButton(
                            onClick = {
                                vm.testWebDav(provider, serverUrl, username, password, remoteRoot, profileName)
                            },
                            enabled = canSubmit,
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Text("测试连接")
                        }
                        Spacer(Modifier.weight(1f))
                        if (dav.configured) {
                            TextButton(
                                onClick = { clearConfirm = true },
                                enabled = !vm.busy && !vm.savingKey
                            ) {
                                Text("清除", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
        }
    }

    if (clearConfirm) {
        AlertDialog(
            onDismissRequest = { clearConfirm = false },
            title = { Text("清除 WebDAV 配置？") },
            text = { Text("仅移除本机保存的云同步地址、账户与密码，不会删除本地或云端商品数据。") },
            confirmButton = {
                TextButton(onClick = {
                    vm.clearWebDav()
                    password = ""
                    clearConfirm = false
                }) { Text("清除") }
            },
            dismissButton = { TextButton(onClick = { clearConfirm = false }) { Text("取消") } }
        )
    }
}

@Composable
private fun WebDavFormRow(
    label: String,
    wide: Boolean,
    content: @Composable () -> Unit
) {
    if (wide) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                label,
                modifier = Modifier.width(142.dp),
                fontWeight = FontWeight.Medium,
                style = MaterialTheme.typography.bodyMedium
            )
            Box(Modifier.weight(1f)) { content() }
        }
    } else {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(
                label,
                fontWeight = FontWeight.Medium,
                style = MaterialTheme.typography.bodyMedium
            )
            content()
        }
    }
}
