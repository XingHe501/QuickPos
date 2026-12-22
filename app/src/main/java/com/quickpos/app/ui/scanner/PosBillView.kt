package com.quickpos.app.ui.scanner

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Backspace
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.quickpos.app.Page
import com.quickpos.app.Panel
import com.quickpos.app.PosModel
import com.quickpos.app.data.cents
import com.quickpos.app.data.change
import com.quickpos.app.data.changeManual
import com.quickpos.app.data.db.Cart
import com.quickpos.app.data.db.ManualItem
import com.quickpos.app.data.db.QuickItem
import com.quickpos.app.data.manualPieces
import com.quickpos.app.data.manualTotal
import com.quickpos.app.data.money
import com.quickpos.app.data.pieces
import com.quickpos.app.data.total
import com.quickpos.app.data.undo
import com.quickpos.app.ui.components.Empty
import com.quickpos.app.ui.components.Heading
import com.quickpos.app.ui.components.Minor

private sealed interface BillEntry {
    val key: String
    val touched: Long

    data class ScannedRow(val row: Cart) : BillEntry {
        override val key = "p_${row.product_id}"
        override val touched = row.touched
    }

    data class ManualRow(val row: ManualItem) : BillEntry {
        override val key = "m_${row.id}"
        override val touched = row.touched
    }
}

@Composable
internal fun ColumnScope.MixedBillView(vm: PosModel) {
    val cart by vm.cart.collectAsState()
    val manual by vm.manualCart.collectAsState()
    val quickItems by vm.quickItems.collectAsState()
    val entries = remember(cart, manual) {
        (cart.map { BillEntry.ScannedRow(it) } + manual.map { BillEntry.ManualRow(it) })
            .sortedWith(compareByDescending<BillEntry> { it.touched }.thenBy { it.key })
    }
    val totalPieces = cart.pieces() + manual.manualPieces()
    val totalCents = cart.total() + manual.manualTotal()
    val pendingCents = remember(vm.calcInput) {
        if (vm.calcInput.isBlank()) 0L else cents(vm.calcInput) ?: 0L
    }
    val hasAny = entries.isNotEmpty() || pendingCents > 0L
    val listState = rememberLazyListState()
    val topTouched = entries.firstOrNull()?.touched ?: 0L
    var lastTopTouched by remember { mutableLongStateOf(topTouched) }
    LaunchedEffect(topTouched) {
        if (topTouched > lastTopTouched) {
            listState.scrollToItem(0)
        }
        lastTopTouched = topTouched
    }
    var handledAddSeq by remember { mutableLongStateOf(vm.lastAddSeq) }
    LaunchedEffect(vm.lastAddSeq) {
        if (vm.lastAddSeq <= handledAddSeq) return@LaunchedEffect
        handledAddSeq = vm.lastAddSeq
        val targetKey = when {
            vm.lastId != 0L -> "p_${vm.lastId}"
            vm.lastManualId != 0L -> "m_${vm.lastManualId}"
            else -> return@LaunchedEffect
        }
        val idx = entries.indexOfFirst { it.key == targetKey }
        if (idx >= 0 && listState.layoutInfo.visibleItemsInfo.none { it.index == idx }) {
            listState.animateScrollToItem(idx)
        }
    }

    CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 36.dp).padding(horizontal = 10.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Heading("算账清单", Modifier.weight(1f))
            TextButton(
                onClick = { vm.task({ vm.repo.undo() }) { vm.notify("已撤销上一项") } },
                enabled = entries.isNotEmpty() && !vm.busy,
                modifier = Modifier.heightIn(min = 30.dp),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
            ) { Text("撤销", fontSize = 13.sp, maxLines = 1) }
            FilledTonalButton(
                onClick = { vm.panel = Panel.SEARCH },
                enabled = !vm.busy,
                modifier = Modifier.heightIn(min = 30.dp),
                shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
            ) {
                Icon(Icons.Outlined.Search, null, Modifier.size(15.dp))
                Spacer(Modifier.width(3.dp))
                Text("搜商品", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        }
    }
    HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))

    Box(Modifier.weight(1f).fillMaxWidth()) {
        if (entries.isEmpty()) {
            Empty("可连续扫码、手输金额或点击无码快捷项统一算总价")
        }
        LazyColumn(Modifier.fillMaxSize(), state = listState) {
            items(entries, key = { it.key }) { entry ->
                when (entry) {
                    is BillEntry.ScannedRow -> {
                        val row = entry.row
                        val id = row.product_id
                        BillRowCard(
                            title = (row.name + " " + row.specification).trim(),
                            subtitle = "${money(row.sale_price)}/${row.unit}",
                            subtotal = money(row.subtotal()),
                            quantity = row.quantity,
                            highlighted = id == vm.lastId,
                            onMinus = { vm.task({ vm.repo.change(id, -1) }) },
                            onPlus = { vm.task({ vm.repo.change(id, 1) }) },
                            onSetQty = { q -> vm.task({ vm.repo.change(id, setTo = q) }) },
                            onTapQty = { vm.quantityItem = row; vm.panel = Panel.QUANTITY },
                            onDelete = { vm.task({ vm.repo.change(id, setTo = 0) }) }
                        )
                    }
                    is BillEntry.ManualRow -> {
                        val row = entry.row
                        val id = row.id
                        val isPlainManual = row.quick_item_id == null && (row.name == "手输金额" || row.name == "商品")
                        BillRowCard(
                            title = if (isPlainManual) money(row.unit_price) else row.name,
                            subtitle = if (isPlainManual) "" else money(row.unit_price),
                            subtotal = money(row.subtotal()),
                            quantity = row.quantity,
                            highlighted = id == vm.lastManualId,
                            onMinus = { vm.task({ vm.repo.changeManual(id, -1) }) },
                            onPlus = { vm.task({ vm.repo.changeManual(id, 1) }) },
                            onSetQty = { q -> vm.task({ vm.repo.changeManual(id, setTo = q) }) },
                            onTapQty = { vm.manualQtyItem = row; vm.panel = Panel.MANUAL_QTY },
                            onDelete = { vm.task({ vm.repo.changeManual(id, setTo = 0) }) }
                        )
                    }
                }
            }
        }
    }

    // Live total bar: Clear (left) | Total (center) | Checkout (right)
    Surface(shadowElevation = 4.dp, tonalElevation = 2.dp) {
        val clearEnabled = hasAny && !vm.busy
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedButton(
                onClick = { vm.panel = Panel.CLEAR },
                enabled = clearEnabled,
                modifier = Modifier.heightIn(min = 46.dp),
                contentPadding = PaddingValues(horizontal = 14.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                border = BorderStroke(
                    1.dp,
                    if (clearEnabled) MaterialTheme.colorScheme.error.copy(alpha = 0.55f)
                    else MaterialTheme.colorScheme.outlineVariant
                )
            ) {
                Text("清空", fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                val hint = if (pendingCents > 0L) "共 $totalPieces 件 · 待加 +${money(pendingCents)}" else "共 $totalPieces 件 · 合计"
                Text(
                    hint,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val displayTotal = totalCents + pendingCents
                Text(
                    money(displayTotal),
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = when {
                        displayTotal < 1_000_000L -> 26.sp
                        displayTotal < 10_000_000L -> 22.sp
                        else -> 18.sp
                    },
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Button(
                onClick = { vm.checkout(cart, manual) },
                enabled = hasAny && !vm.busy,
                modifier = Modifier.heightIn(min = 46.dp).widthIn(min = 96.dp),
                contentPadding = PaddingValues(horizontal = 18.dp),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("结账", fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
    }

    // Bottom mixed-billing dock: Numeric Keypad / Quick Unbarcoded Items / Collapse
    Surface(color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)) {
        Column(Modifier.fillMaxWidth()) {
            CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(
                        selected = vm.billDock == 0,
                        onClick = { vm.billDock = if (vm.billDock == 0) 2 else 0 },
                        modifier = Modifier.heightIn(min = 32.dp),
                        label = { Text("手输金额", maxLines = 1, fontSize = 13.sp) }
                    )
                    FilterChip(
                        selected = vm.billDock == 1,
                        onClick = { vm.billDock = if (vm.billDock == 1) 2 else 1 },
                        modifier = Modifier.heightIn(min = 32.dp),
                        label = { Text("无码快捷", maxLines = 1, fontSize = 13.sp) }
                    )
                    if (vm.billDock != 2) {
                        TextButton(
                            onClick = { vm.billDock = 2 },
                            modifier = Modifier.heightIn(min = 32.dp),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                        ) { Text("收起", fontSize = 13.sp, maxLines = 1) }
                    }
                    Spacer(Modifier.weight(1f))
                    if (vm.calcInput.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Text(
                                "+ ¥${vm.calcInput}",
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                fontSize = 15.sp
                            )
                        }
                    } else if (vm.billDock == 1) {
                        TextButton(
                            onClick = { vm.go(Page.QUICK_ITEMS) },
                            modifier = Modifier.heightIn(min = 32.dp),
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                        ) { Text("管理快捷", fontSize = 13.sp, maxLines = 1) }
                    }
                }
            }

            when (vm.billDock) {
                0 -> MixedCalcKeypad(vm)
                1 -> Column(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 180.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(start = 10.dp, end = 10.dp, bottom = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    QuickItemsGrid(quickItems, onTap = { vm.tapQuickItem(it) }, onManage = { vm.go(Page.QUICK_ITEMS) })
                }
            }
        }
    }
}

@Composable
private fun QuickItemsGrid(
    items: List<QuickItem>,
    onTap: (QuickItem) -> Unit,
    onManage: () -> Unit
) {
    if (items.isEmpty()) {
        Surface(
            modifier = Modifier.fillMaxWidth().clickable(onClick = onManage),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant
        ) {
            Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("暂无无码快捷商品", fontWeight = FontWeight.SemiBold)
                Minor("点此添加塑料袋、散装鸡蛋、散装零食等高频按钮")
            }
        }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        items.chunked(3).forEach { rowItems ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                rowItems.forEach { item ->
                    val shape = RoundedCornerShape(12.dp)
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 50.dp)
                            .clip(shape)
                            .clickable { onTap(item) },
                        shape = shape,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(
                                item.name,
                                fontSize = 14.sp,
                                lineHeight = 17.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Spacer(Modifier.height(1.dp))
                            Text(
                                money(item.price),
                                fontSize = 15.sp,
                                lineHeight = 18.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1
                            )
                        }
                    }
                }
                repeat(3 - rowItems.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun BillRowCard(
    title: String,
    subtitle: String,
    subtotal: String,
    quantity: Long,
    highlighted: Boolean,
    onMinus: () -> Unit,
    onPlus: () -> Unit,
    onSetQty: (Long) -> Unit,
    onTapQty: () -> Unit,
    onDelete: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val neutralBg = if (highlighted) scheme.surface.copy(alpha = 0.88f) else scheme.surfaceVariant
    val neutralFg = if (highlighted) scheme.onSurface else scheme.onSurfaceVariant
    val plusBg = if (highlighted) scheme.primary else scheme.primaryContainer
    val plusFg = if (highlighted) scheme.onPrimary else scheme.onPrimaryContainer

    Surface(color = if (highlighted) scheme.primaryContainer else scheme.surface) {
        Column(Modifier.fillMaxWidth()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .drawBehind {
                        if (highlighted) {
                            drawRect(color = scheme.primary, size = Size(3.dp.toPx(), size.height))
                        }
                    }
                    .padding(start = 10.dp, end = 10.dp, top = 5.dp, bottom = 5.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            title,
                            modifier = Modifier.weight(1f, fill = false),
                            fontSize = 14.sp,
                            lineHeight = 18.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (subtitle.isNotBlank()) {
                            Spacer(Modifier.width(6.dp))
                            Text(
                                subtitle,
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                color = scheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        subtotal,
                        fontSize = 15.sp,
                        lineHeight = 19.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (highlighted) scheme.onPrimaryContainer else scheme.onSurface,
                        maxLines = 1,
                        softWrap = false
                    )
                }

                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    val deleteShape = RoundedCornerShape(8.dp)
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(deleteShape)
                            .clickable(role = Role.Button, onClick = onDelete),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Outlined.DeleteOutline,
                            contentDescription = "删除",
                            tint = scheme.error.copy(alpha = 0.82f),
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    Spacer(Modifier.width(6.dp))
                    Spacer(Modifier.weight(1f))

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val chipShape = RoundedCornerShape(7.dp)
                        listOf(2L, 3L, 5L).forEach { mult ->
                            val selected = quantity == mult
                            Surface(
                                modifier = Modifier
                                    .heightIn(min = 28.dp)
                                    .widthIn(min = 32.dp)
                                    .clip(chipShape)
                                    .clickable(role = Role.Button) { onSetQty(mult) },
                                shape = chipShape,
                                color = if (selected) scheme.primary else neutralBg,
                                contentColor = if (selected) scheme.onPrimary else neutralFg,
                                border = if (!selected && highlighted) BorderStroke(0.5.dp, scheme.outlineVariant.copy(alpha = 0.6f)) else null
                            ) {
                                Box(Modifier.padding(horizontal = 7.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
                                    Text(
                                        "×$mult",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp,
                                        lineHeight = 14.sp,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.width(8.dp))

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val btnShape = RoundedCornerShape(8.dp)
                        Surface(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(btnShape)
                                .clickable(role = Role.Button, onClick = onMinus),
                            shape = btnShape,
                            color = neutralBg,
                            contentColor = neutralFg,
                            border = if (highlighted) BorderStroke(0.5.dp, scheme.outlineVariant.copy(alpha = 0.6f)) else null
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Outlined.Remove, contentDescription = "减少", modifier = Modifier.size(16.dp))
                            }
                        }
                        Surface(
                            modifier = Modifier
                                .heightIn(min = 30.dp)
                                .widthIn(min = 36.dp)
                                .clip(btnShape)
                                .clickable(role = Role.Button, onClick = onTapQty),
                            shape = btnShape,
                            color = scheme.surface,
                            contentColor = scheme.onSurface,
                            border = BorderStroke(1.dp, scheme.outlineVariant)
                        ) {
                            Box(Modifier.padding(horizontal = 6.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
                                Text(
                                    quantity.toString(),
                                    fontSize = 14.sp,
                                    lineHeight = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                        Surface(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(btnShape)
                                .clickable(role = Role.Button, onClick = onPlus),
                            shape = btnShape,
                            color = plusBg,
                            contentColor = plusFg
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(Icons.Outlined.Add, contentDescription = "增加", modifier = Modifier.size(16.dp))
                            }
                        }
                    }
                }
            }
            HorizontalDivider(thickness = 0.5.dp, color = scheme.outlineVariant.copy(alpha = 0.6f))
        }
    }
}

@Composable
private fun MixedCalcKeypad(vm: PosModel) {
    val gap = 5.dp
    val keyHeight = 40.dp
    val tallHeight = keyHeight * 2 + gap
    Row(
        Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(gap)
    ) {
        Column(Modifier.weight(3f), verticalArrangement = Arrangement.spacedBy(gap)) {
            listOf(
                listOf("7", "8", "9"),
                listOf("4", "5", "6"),
                listOf("1", "2", "3"),
                listOf("0", ".", ".5")
            ).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                    row.forEach { k ->
                        Surface(
                            modifier = Modifier.weight(1f).height(keyHeight),
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surface,
                            tonalElevation = 1.dp,
                            onClick = { vm.pressCalcKey(k) }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(k, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            }
        }
        Column(Modifier.weight(1.1f), verticalArrangement = Arrangement.spacedBy(gap)) {
            Surface(
                modifier = Modifier.fillMaxWidth().height(keyHeight),
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
                onClick = { vm.pressCalcKey("⌫") }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(Icons.AutoMirrored.Outlined.Backspace, "退格", Modifier.size(20.dp))
                }
            }
            Surface(
                modifier = Modifier.fillMaxWidth().height(keyHeight),
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.secondaryContainer,
                onClick = { vm.pressCalcKey("C") }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text("清空", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
            }
            Button(
                onClick = { vm.commitCalcInput() },
                enabled = vm.calcInput.isNotBlank() && !vm.busy,
                modifier = Modifier.fillMaxWidth().height(tallHeight),
                shape = RoundedCornerShape(12.dp),
                contentPadding = PaddingValues(0.dp)
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("+", fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, lineHeight = 26.sp)
                    Text("加入", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
