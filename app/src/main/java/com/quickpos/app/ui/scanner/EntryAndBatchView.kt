package com.quickpos.app.ui.scanner

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.quickpos.app.PosModel
import com.quickpos.app.data.QUICK_PRICES
import com.quickpos.app.data.money
import com.quickpos.app.ui.catalog.ProductRow
import com.quickpos.app.ui.components.Empty
import com.quickpos.app.ui.components.Field
import com.quickpos.app.ui.components.Heading
import com.quickpos.app.ui.components.Minor

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ColumnScope.EntryView(vm: PosModel) {
    DisposableEffect(Unit) { onDispose { vm.inputFocused = false } }
    Column(Modifier.weight(1f).fillMaxWidth()) {
        Surface(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            shape = RoundedCornerShape(14.dp),
            color = if (vm.lockPriceEnabled) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
            tonalElevation = 1.dp
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("锁定价格连续录入（同价批量）", fontWeight = FontWeight.Bold)
                        Minor(
                            if (vm.lockPriceEnabled) "连扫新条码将自动按 ¥${vm.lockPriceText.ifBlank { "?" }} 建档"
                            else "适合进了一批同价小商品，连扫自动建档免弹窗"
                        )
                    }
                    Switch(checked = vm.lockPriceEnabled, onCheckedChange = { vm.lockPriceEnabled = it })
                }
                if (vm.lockPriceEnabled) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Field(
                            value = vm.lockPriceText,
                            label = "锁定售价（元）",
                            mod = Modifier.weight(1f).onFocusChanged { vm.inputFocused = it.isFocused },
                            keyboard = KeyboardType.Decimal
                        ) { vm.lockPriceText = it.take(12) }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clickable { vm.lockOverwriteExisting = !vm.lockOverwriteExisting }
                        ) {
                            Checkbox(checked = vm.lockOverwriteExisting, onCheckedChange = { vm.lockOverwriteExisting = it })
                            Text("改旧价", fontSize = 13.sp)
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        QUICK_PRICES.forEach { p ->
                            FilterChip(
                                selected = vm.lockPriceText.trim() == p,
                                onClick = { vm.lockPriceText = p },
                                label = { Text("¥$p", fontWeight = FontWeight.SemiBold) }
                            )
                        }
                    }
                    Minor("断网可直接按“未命名商品”建档；优先命中本地条码缓存，未缓存且已配置阿里云时后台自动补全并入库缓存。")
                }
            }
        }
        Heading("本次已保存 ${vm.count} 种 · 最近录入", Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
        if (vm.recent.isEmpty()) {
            Box(Modifier.weight(1f)) { Empty("扫描第一件商品或手动输入条码") }
        } else {
            LazyColumn(Modifier.weight(1f)) {
                itemsIndexed(vm.recent) { _, p -> ProductRow(p) { vm.edit(p) } }
            }
        }
    }
}

@Composable
internal fun ColumnScope.BatchView(vm: PosModel) {
    val rows by remember { vm.dao.queue() }.collectAsState(initial = emptyList())
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Heading("待录入 ${rows.size} 种", Modifier.weight(1f))
        Button(onClick = { vm.batch(null) }, enabled = rows.isNotEmpty() && !vm.busy) { Text("全部保存") }
    }
    if (rows.isEmpty()) Empty("连续扫码采集条码，重复条码自动跳过")
    LazyColumn(Modifier.weight(1f)) {
        items(rows, key = { it.draft.barcode }) { item ->
            val row = item.draft
            var name by rememberSaveable(row.barcode) { mutableStateOf(row.name) }
            var price by rememberSaveable(row.barcode) { mutableStateOf(row.price) }
            Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)) {
                Minor(row.barcode + (item.existingName?.let { "  ·  已有 $it ${money(item.existingPrice ?: 0)}" } ?: "  ·  新商品"))
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Field(name, "名称（可留空）", Modifier.weight(1.6f)) {
                        name = it.take(120)
                        vm.saveDraft(row.copy(name = name, price = price))
                    }
                    Field(price, "售价", Modifier.weight(1f), KeyboardType.Decimal) {
                        price = it.take(18)
                        vm.saveDraft(row.copy(name = name, price = price))
                    }
                }
                Row(Modifier.align(Alignment.End)) {
                    TextButton(onClick = { vm.task({ vm.dao.dequeue(row.barcode) }) }) { Text("移除") }
                    TextButton(onClick = { vm.batch(row.barcode) }) { Text("保存此项") }
                }
                HorizontalDivider()
            }
        }
    }
}
