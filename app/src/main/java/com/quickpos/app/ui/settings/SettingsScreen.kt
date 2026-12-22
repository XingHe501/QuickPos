package com.quickpos.app.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Storefront
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.quickpos.app.BuildConfig
import com.quickpos.app.Page
import com.quickpos.app.Panel
import com.quickpos.app.PosModel
import com.quickpos.app.data.stamp
import com.quickpos.app.lookup.AliyunSettings
import com.quickpos.app.lookup.LookupSource
import com.quickpos.app.scanner.DEFAULT_SCAN_GAP_MS
import com.quickpos.app.scanner.MAX_SCAN_GAP_MS
import com.quickpos.app.scanner.MIN_SCAN_GAP_MS
import com.quickpos.app.scanner.PRESET_SCAN_GAPS_MS
import com.quickpos.app.scanner.parseCustomScanGapMs
import com.quickpos.app.sync.AutoSyncState
import com.quickpos.app.sync.WebDavSyncCard
import com.quickpos.app.ui.components.Action
import com.quickpos.app.ui.components.Field
import com.quickpos.app.ui.components.MainButton
import com.quickpos.app.ui.components.Minor

@Composable
private fun SettingsGroupCard(
    icon: ImageVector,
    title: String,
    summary: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = scheme.surface,
        border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.85f))
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onToggle)
                    .padding(horizontal = 14.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    modifier = Modifier.size(38.dp),
                    shape = RoundedCornerShape(11.dp),
                    color = if (expanded) scheme.primaryContainer else scheme.surfaceVariant
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            icon,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            tint = if (expanded) scheme.onPrimaryContainer else scheme.onSurfaceVariant
                        )
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(
                    if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = if (expanded) "收起" else "展开",
                    tint = scheme.onSurfaceVariant
                )
            }
            AnimatedVisibility(visible = expanded) {
                Column(Modifier.fillMaxWidth()) {
                    HorizontalDivider(thickness = 0.5.dp, color = scheme.outlineVariant.copy(alpha = 0.7f))
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        content = content
                    )
                }
            }
        }
    }
}

@Composable
private fun SubSectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary
    )
}

@Composable
private fun GroupDivider() {
    HorizontalDivider(
        thickness = 0.5.dp,
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f)
    )
}

@Composable
private fun Toggle(
    label: String,
    value: Boolean,
    description: String? = null,
    update: (Boolean) -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable { update(!value) }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            if (!description.isNullOrBlank()) Minor(description)
        }
        Switch(checked = value, onCheckedChange = update)
    }
}

@Composable
private fun NavSettingRow(label: String, description: String, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    Surface(
        modifier = Modifier.fillMaxWidth().clip(shape).clickable(onClick = onClick),
        shape = shape,
        color = scheme.surfaceVariant.copy(alpha = 0.55f)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                Minor(description)
            }
            Icon(
                Icons.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = null,
                tint = scheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun Choices(title: String, items: List<String>, selected: Int, choose: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items.forEachIndexed { index, text ->
                FilterChip(selected = index == selected, onClick = { choose(index) }, label = { Text(text) })
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(vm: PosModel) {
    val pref = vm.prefs
    var name by rememberSaveable(pref.shop) { mutableStateOf(pref.shop) }
    var unit by rememberSaveable(pref.defaultUnit) { mutableStateOf(pref.defaultUnit) }
    var kind by rememberSaveable { mutableStateOf("") }

    var expandPosScan by rememberSaveable { mutableStateOf(true) }
    var expandShop by rememberSaveable { mutableStateOf(false) }
    var expandDeviceLookup by rememberSaveable { mutableStateOf(false) }
    var expandDisplay by rememberSaveable { mutableStateOf(false) }
    var expandDataSync by rememberSaveable { mutableStateOf(false) }

    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) {
            val mode = kind
            vm.task({ vm.files.export(uri, mode) }) {
                vm.notify(
                    when (mode) {
                        "备份" -> "完整备份已写入并校验"
                        "同步" -> "商品同步包 (JSON) 已导出"
                        else -> "已导出${mode}"
                    }
                )
            }
        }
    }
    val select = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            when (kind) {
                "导入" -> vm.task({ vm.files.importPlan(uri) }) { vm.preview = it; vm.panel = Panel.IMPORT }
                "条码缓存导入" -> vm.task({ vm.files.importBarcodeCachePlan(uri) }) { vm.cachePreview = it; vm.panel = Panel.CACHE_IMPORT }
                "同步导入" -> vm.task({ vm.files.readText(uri) }) { raw -> vm.prepareJsonSync(raw, overwriteOlder = false, fromCloud = false) }
                else -> vm.task({ vm.files.prepare(uri) }) { vm.panel = Panel.RESTORE }
            }
        }
    }

    fun export(type: String) {
        if (vm.busy) return
        kind = type
        val time = stamp(System.currentTimeMillis(), "yyyyMMdd-HHmmss")
        val ext = when (type) {
            "备份" -> "qsb"
            "同步" -> "json"
            else -> "csv"
        }
        runCatching { create.launch("轻扫-$type-$time.$ext") }.onFailure { vm.notify("无法打开系统文件选择器", true) }
    }

    fun choose(type: String) {
        if (vm.busy) return
        kind = type
        runCatching { select.launch(arrayOf("*/*")) }.onFailure { vm.notify("无法打开系统文件选择器", true) }
    }

    val cooldowns = listOf(0L, 1000L, 1200L, 1500L, 2000L)
    val cooldownLabels = listOf("关闭", "1.0 秒", "1.2 秒", "1.5 秒", "2.0 秒")
    val gaps = PRESET_SCAN_GAPS_MS
    val gapPresetIdx = gaps.indexOf(pref.gap)
    val customGapSelected = gapPresetIdx < 0
    val gapLabels = gaps.map { "$it 毫秒" } + if (customGapSelected) "自定义 (${pref.gap} 毫秒)" else "自定义"
    val gapSelectedIdx = if (customGapSelected) gaps.size else gapPresetIdx
    val themes = listOf("跟随系统", "浅色", "深色")
    val sizes = listOf(90, 100, 115, 130, 150)

    val cooldownIdx = cooldowns.indexOf(pref.cooldown)
    val cooldownText = cooldownLabels.getOrElse(cooldownIdx) { "${pref.cooldown}ms" }
    val posScanSummary = "未录入弹窗${if (pref.posQuickEntry) "开" else "关"} · 连扫${if (pref.continuous) "开" else "关"} · 移出 ${pref.gap}ms · 冷却 $cooldownText"
    var customGapDialog by remember { mutableStateOf(false) }

    val shopDirty = name != pref.shop || unit != pref.defaultUnit
    val shopSummary = "${pref.shop} · 默认单位「${pref.defaultUnit}」" + if (shopDirty) " · 未保存" else ""

    val lookup = vm.lookupSettings
    val deviceSummary = "扫码枪${if (pref.hidScanner) "开" else "关"} · 查码来源：${lookup.source.title}"
    val displaySummary = "${themes.getOrElse(pref.theme) { "跟随系统" }} · 字体 ${pref.font}%"

    val backupShort = if (pref.lastBackup > 0) stamp(pref.lastBackup, "MM-dd HH:mm") else "尚未备份"
    val dav = vm.webDavSettings
    val syncState = when {
        !dav.configured -> "云同步未配置"
        vm.autoSyncState == AutoSyncState.SYNCING -> "云同步中…"
        dav.autoSync -> "云同步自动开启"
        else -> "云同步已配置"
    }
    val dataSyncSummary = "$syncState · 备份：$backupShort"

    Column(
        Modifier
            .widthIn(max = 680.dp)
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 1. 收银与扫码（高频项，默认展开）
        SettingsGroupCard(
            icon = Icons.Outlined.QrCodeScanner,
            title = "收银与扫码",
            summary = posScanSummary,
            expanded = expandPosScan,
            onToggle = { expandPosScan = !expandPosScan }
        ) {
            SubSectionLabel("收银行为")
            Toggle(
                label = "收银扫到未录入商品弹出录入",
                value = pref.posQuickEntry,
                description = "默认关闭。关闭时收银扫到未录入条码仅提示，不弹出快速录入窗口；开启后自动弹出快速录入。"
            ) { b -> vm.setting { it.copy(posQuickEntry = b) } }
            NavSettingRow(
                label = "管理无码快捷商品",
                description = "配置塑料袋、散装称重等无条码快捷按钮"
            ) { vm.go(Page.QUICK_ITEMS) }

            GroupDivider()
            SubSectionLabel("摄像头扫码与反馈")
            Toggle("连续扫码", pref.continuous, "关闭后每次扫码将暂停取景，需手动点继续。") { b -> vm.setting { it.copy(continuous = b) } }
            Toggle("扫码提示音", pref.sound) { b -> vm.setting { it.copy(sound = b) } }
            Toggle("震动反馈", pref.vibrate) { b -> vm.setting { it.copy(vibrate = b) } }
            Toggle("默认开启补光灯", pref.torch) { b -> vm.setting { it.copy(torch = b) } }
            Choices("同码防重扫冷却", cooldownLabels, cooldownIdx) { n ->
                vm.setting { it.copy(cooldown = cooldowns[n]) }
            }
            Choices("条码移出后重新识别", gapLabels, gapSelectedIdx) { n ->
                if (n < gaps.size) {
                    vm.setting { it.copy(gap = gaps[n]) }
                } else {
                    customGapDialog = true
                }
            }
        }

        // 2. 店铺资料
        SettingsGroupCard(
            icon = Icons.Outlined.Storefront,
            title = "店铺资料",
            summary = shopSummary,
            expanded = expandShop,
            onToggle = { expandShop = !expandShop }
        ) {
            Field(name, "店铺名称") { name = it.take(40) }
            Field(unit, "默认商品单位") { unit = it.take(12) }
            if (shopDirty) {
                MainButton("保存店铺资料", name.isNotBlank() && unit.isNotBlank() && !vm.busy) {
                    val shop = name.trim()
                    val u = unit.trim()
                    vm.setting { it.copy(shop = shop, defaultUnit = u, lastUnit = if (u != it.defaultUnit) "" else it.lastUnit) }
                }
            }
        }

        // 3. 外接设备与条码查询
        SettingsGroupCard(
            icon = Icons.Outlined.Devices,
            title = "外接设备与条码查询",
            summary = deviceSummary,
            expanded = expandDeviceLookup,
            onToggle = { expandDeviceLookup = !expandDeviceLookup }
        ) {
            SubSectionLabel("外接扫码枪")
            Toggle(
                label = "外接扫码枪（HID 键盘模式）",
                value = pref.hidScanner,
                description = "默认关闭。开启后可直连 USB / 2.4G / 蓝牙扫码枪（回车结尾），不弹出手机软键盘。"
            ) { b -> vm.setting { it.copy(hidScanner = b) } }

            GroupDivider()
            SubSectionLabel("商品条码查询")
            val sources = LookupSource.entries
            Choices("查询来源", sources.map { it.title }, lookup.source.ordinal) { index ->
                lookup.select(sources[index])
            }
            when (lookup.source) {
                LookupSource.OFFLINE -> Minor("只查本地商品库与本地条码缓存，未建档商品请手动填写。")
                LookupSource.ALIYUN -> {
                    AliyunSettings(vm)
                    Minor("联网查询仅对 13 或 14 位数字商品条码请求阿里云，其他一维码仍可正常扫码并手动建档。")
                }
            }
        }

        // 4. 外观与显示
        SettingsGroupCard(
            icon = Icons.Outlined.Palette,
            title = "外观与显示",
            summary = displaySummary,
            expanded = expandDisplay,
            onToggle = { expandDisplay = !expandDisplay }
        ) {
            Choices("外观模式", themes, pref.theme) { n -> vm.setting { it.copy(theme = n) } }
            Choices("字体大小", sizes.map { if (it == 150) "150% 特大" else "$it%" }, sizes.indexOf(pref.font)) { n ->
                vm.setting { it.copy(font = sizes[n]) }
            }
        }

        // 5. 数据同步与备份
        SettingsGroupCard(
            icon = Icons.Outlined.CloudSync,
            title = "数据同步与备份",
            summary = dataSyncSummary,
            expanded = expandDataSync,
            onToggle = { expandDataSync = !expandDataSync }
        ) {
            SubSectionLabel("多设备商品同步")
            WebDavSyncCard(vm)
            Minor("离线文件同步：导出 JSON 同步包发给另一台手机导入，按更新时间合并商品（含删除）、无码快捷项与条码信息缓存。")
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Action("导出同步包 (JSON)") { export("同步") }
                Action("导入同步包 (JSON)") { choose("同步导入") }
            }

            GroupDivider()
            SubSectionLabel("完整备份与恢复 (.qsb)")
            Minor("最近备份：" + if (pref.lastBackup > 0) stamp(pref.lastBackup) else "尚未备份")
            MainButton("完整备份到文件", !vm.busy) { export("备份") }
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Action("从文件恢复") { choose("恢复") }
                Action("还原上次恢复前副本") { vm.task({ vm.files.prepare(null) }) { vm.panel = Panel.RESTORE } }
            }
            Minor("请将 .qsb 文件保存到安全的本地目录（包含商品、订单、设置及条码信息缓存，未加密）。卸载应用会清除应用私有数据。")

            GroupDivider()
            SubSectionLabel("CSV 商品导入与导出")
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Action("导入商品") { choose("导入") }
                Action("导出导入模板") { export("模板") }
                Action("导出商品") { export("商品") }
            }
            Minor("UTF-8 CSV · 支持大分类与小分类（兼容旧版单分类模板），使用表格软件时请把条码列设为文本。导出销售明细已移至「销售记录」页。")

            GroupDivider()
            SubSectionLabel("条码缓存导入与导出 (CSV)")
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Action("导入条码缓存 (CSV)") { choose("条码缓存导入") }
                Action("导出缓存模板") { export("条码缓存模板") }
                Action("导出条码缓存") { export("条码缓存") }
            }
            Minor("UTF-8 CSV · 支持 7 列条码缓存模板，也兼容直接导入标准商品 CSV（无需售价，自动提取品牌、厂商与分类）。导入后直接写入 barcode_cache 并自动同步云端。")
        }

        Row(
            Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.Center
        ) {
            Minor("轻扫收银  v${BuildConfig.VERSION_NAME}  ·  数据存于本机")
        }
    }

    if (customGapDialog) {
        var gapInput by remember(pref.gap) { mutableStateOf(pref.gap.toString()) }
        val parsedGap = parseCustomScanGapMs(gapInput)
        val inputInvalid = gapInput.isNotBlank() && parsedGap == null
        AlertDialog(
            onDismissRequest = { customGapDialog = false },
            title = { Text("自定义重新识别时间") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = gapInput,
                        onValueChange = { raw ->
                            gapInput = raw.filter { it.isDigit() }.take(5)
                        },
                        label = { Text("条码移出后重新识别时间（毫秒）") },
                        suffix = { Text("毫秒") },
                        singleLine = true,
                        isError = inputInvalid,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (inputInvalid) {
                        Text(
                            "请输入 $MIN_SCAN_GAP_MS 至 $MAX_SCAN_GAP_MS 之间的整数毫秒",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                    } else {
                        Minor("条码完全移出取景框并持续该时长后允许重新识别，支持 $MIN_SCAN_GAP_MS–$MAX_SCAN_GAP_MS 毫秒（默认 $DEFAULT_SCAN_GAP_MS 毫秒）。")
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        parsedGap?.let { ms ->
                            vm.setting { it.copy(gap = ms) }
                            customGapDialog = false
                        }
                    },
                    enabled = parsedGap != null && !vm.busy
                ) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { customGapDialog = false }) { Text("取消") }
            }
        )
    }
}
