package com.quickpos.app

import android.os.Bundle
import android.os.SystemClock
import android.view.KeyCharacterMap
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.ReceiptLong
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.quickpos.app.scanner.HidScannerBuffer
import com.quickpos.app.ui.catalog.Catalog
import com.quickpos.app.ui.catalog.Categories
import com.quickpos.app.ui.catalog.Panels
import com.quickpos.app.ui.components.Minor
import com.quickpos.app.ui.history.History
import com.quickpos.app.ui.quickitems.QuickItemsScreen
import com.quickpos.app.ui.scanner.ScannerPage
import com.quickpos.app.ui.settings.SettingsScreen
import com.quickpos.app.ui.theme.BrandGreen
import com.quickpos.app.ui.theme.quickPosColorScheme

class MainActivity : ComponentActivity() {
    private val vm: PosModel by viewModels()
    private val hidBuffer = HidScannerBuffer()
    private var hidConsumedEnter = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { App(vm) }
    }

    override fun onStart() {
        super.onStart()
        vm.onAppForeground()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (!vm.acceptsHidScan() || event.deviceId == KeyCharacterMap.VIRTUAL_KEYBOARD) {
            if (event.action == KeyEvent.ACTION_DOWN) hidBuffer.clear()
            return super.dispatchKeyEvent(event)
        }
        val keyCode = event.keyCode
        if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_HOME ||
            keyCode == KeyEvent.KEYCODE_VOLUME_UP || keyCode == KeyEvent.KEYCODE_VOLUME_DOWN ||
            keyCode == KeyEvent.KEYCODE_VOLUME_MUTE || keyCode == KeyEvent.KEYCODE_POWER ||
            keyCode == KeyEvent.KEYCODE_MENU || KeyEvent.isModifierKey(keyCode)
        ) {
            return super.dispatchKeyEvent(event)
        }
        val now = if (event.eventTime > 0L) event.eventTime else SystemClock.uptimeMillis()
        if (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER || keyCode == KeyEvent.KEYCODE_TAB) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                val code = hidBuffer.onSubmit(now)
                if (code != null) {
                    hidConsumedEnter = true
                    vm.read(code, camera = false)
                    return true
                }
            } else if (event.action == KeyEvent.ACTION_UP && hidConsumedEnter) {
                hidConsumedEnter = false
                return true
            }
            return super.dispatchKeyEvent(event)
        }
        val unicode = event.unicodeChar
        if (unicode in 33..126) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                hidBuffer.onChar(unicode.toChar(), now)
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }
}

private val tabs = listOf(Page.POS, Page.GOODS, Page.HISTORY, Page.SETTINGS)
private val titles = listOf("扫码收银", "商品管理", "销售记录", "设置", "扫码录入", "批量采集", "扫码查找", "商品分类", "无码快捷")

@Composable
fun App(vm: PosModel) {
    val theme = quickPosColorScheme(vm.prefs.theme)
    val d = LocalDensity.current
    val isGoodsBatch = vm.page == Page.GOODS && vm.goodsSelection.active
    val goodsCount by vm.goodsCount.collectAsState()
    CompositionLocalProvider(LocalDensity provides Density(d.density, d.fontScale * vm.prefs.font / 100f)) {
        MaterialTheme(colorScheme = theme) {
            BackHandler(vm.page != Page.POS || vm.panel != Panel.NONE || vm.busy || isGoodsBatch) { vm.close() }
            Scaffold(
                bottomBar = {
                    if (vm.page in tabs) {
                        NavigationBar(containerColor = theme.surface, tonalElevation = 0.dp) {
                            val icons = listOf(
                                Icons.Outlined.QrCodeScanner,
                                Icons.Outlined.Inventory2,
                                Icons.AutoMirrored.Outlined.ReceiptLong,
                                Icons.Outlined.Settings
                            )
                            tabs.forEachIndexed { i, p ->
                                NavigationBarItem(
                                    selected = vm.page == p,
                                    onClick = { vm.go(p) },
                                    icon = { Icon(icons[i], null) },
                                    label = { Text(titles[i], maxLines = 1) }
                                )
                            }
                        }
                    }
                }
            ) { padding ->
                Box(Modifier.fillMaxSize().padding(padding).imePadding()) {
                    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Surface(color = theme.surface) {
                            Row(
                                Modifier.fillMaxWidth().heightIn(min = 58.dp).padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                when {
                                    isGoodsBatch -> IconButton(onClick = { vm.exitGoodsBatchMode() }, enabled = !vm.busy) {
                                        Icon(Icons.Outlined.Close, "退出批量删除")
                                    }
                                    vm.page !in tabs -> IconButton(onClick = { vm.close() }) {
                                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回")
                                    }
                                    vm.page == Page.POS -> Icon(
                                        Icons.Outlined.QrCodeScanner,
                                        null,
                                        Modifier.padding(end = 9.dp),
                                        tint = theme.primary
                                    )
                                }
                                Column(Modifier.weight(1f)) {
                                    val headerTitle = when {
                                        isGoodsBatch && vm.goodsSelection.selectAllMatched -> "全选匹配商品"
                                        isGoodsBatch && vm.goodsSelection.selectedIds.isNotEmpty() -> "已选 ${vm.goodsSelection.selectedIds.size} 种"
                                        isGoodsBatch -> "批量删除"
                                        vm.page == Page.POS -> vm.prefs.shop
                                        else -> titles[vm.page.ordinal]
                                    }
                                    Text(
                                        headerTitle,
                                        style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (isGoodsBatch && vm.goodsSelection.selectedIds.isEmpty() && !vm.goodsSelection.selectAllMatched) {
                                        Minor("点选要删除的商品")
                                    } else if (vm.page == Page.POS && vm.prefs.shop != "轻扫收银") {
                                        Minor("扫码收银")
                                    }
                                }
                                when {
                                    isGoodsBatch -> {
                                        if (vm.goodsSelection.selectedIds.isNotEmpty() || vm.goodsSelection.selectAllMatched) {
                                            TextButton(onClick = { vm.clearGoodsSelection() }, enabled = !vm.busy) {
                                                Text("清空已选", maxLines = 1, softWrap = false)
                                            }
                                        } else {
                                            TextButton(onClick = { vm.exitGoodsBatchMode() }, enabled = !vm.busy) {
                                                Text("取消", maxLines = 1, softWrap = false)
                                            }
                                        }
                                    }
                                    vm.page == Page.POS -> FilledTonalButton(onClick = { vm.go(Page.ENTRY) }) { Text("扫码录入") }
                                    vm.page == Page.ENTRY -> TextButton(onClick = { vm.go(Page.BATCH) }) { Text("批量采集") }
                                    vm.page == Page.GOODS -> Row(
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        if (goodsCount > 0) {
                                            TextButton(
                                                onClick = { vm.enterGoodsBatchMode() },
                                                enabled = !vm.busy,
                                                contentPadding = PaddingValues(horizontal = 10.dp)
                                            ) {
                                                Text("批量删除", color = theme.error, maxLines = 1, softWrap = false)
                                            }
                                        }
                                        Button(
                                            onClick = { vm.go(Page.ENTRY) },
                                            contentPadding = PaddingValues(horizontal = 14.dp)
                                        ) {
                                            Text("扫码录入", maxLines = 1, softWrap = false)
                                        }
                                    }
                                    else -> Unit
                                }
                            }
                        }
                        if (!vm.loaded && !vm.error) LinearProgressIndicator(Modifier.fillMaxWidth())
                        if (vm.loaded) {
                            when (vm.page) {
                                Page.POS, Page.ENTRY, Page.BATCH, Page.LOCATE -> ScannerPage(vm)
                                Page.GOODS -> Catalog(vm)
                                Page.HISTORY -> History(vm)
                                Page.SETTINGS -> SettingsScreen(vm)
                                Page.CATEGORIES -> Categories(vm)
                                Page.QUICK_ITEMS -> QuickItemsScreen(vm)
                            }
                        }
                    }
                    if (vm.note.isNotBlank() && vm.panel == Panel.NONE) {
                        val noteColor = when {
                            vm.error -> theme.error
                            vm.noteMuted -> theme.inverseSurface
                            else -> BrandGreen
                        }
                        val noteContentColor = if (vm.noteMuted && !vm.error) theme.inverseOnSurface else Color.White
                        Surface(
                            Modifier.align(Alignment.TopCenter).padding(8.dp),
                            shape = RoundedCornerShape(14.dp),
                            color = noteColor,
                            contentColor = noteContentColor,
                            shadowElevation = 3.dp
                        ) {
                            Text(vm.note, Modifier.padding(15.dp, 11.dp), fontWeight = FontWeight.SemiBold)
                        }
                    }
                    if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth().align(Alignment.TopCenter))
                    Panels(vm)
                }
            }
        }
    }
}
