package com.quickpos.app.ui.quickitems

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.DragHandle
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.quickpos.app.PosModel
import com.quickpos.app.data.cents
import com.quickpos.app.data.db.QuickItem
import com.quickpos.app.data.decimal
import com.quickpos.app.data.deleteQuickItem
import com.quickpos.app.data.money
import com.quickpos.app.data.reorderQuickItems
import com.quickpos.app.data.saveQuickItem
import com.quickpos.app.ui.components.Empty
import com.quickpos.app.ui.components.Field
import com.quickpos.app.ui.components.Heading
import com.quickpos.app.ui.components.MainButton
import com.quickpos.app.ui.components.Minor
import kotlinx.coroutines.launch

private val QUICK_ITEM_PRESETS = listOf("0.2", "0.5", "1", "1.5", "2", "3", "4", "5", "8", "10", "15", "20")

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QuickItemsScreen(vm: PosModel) {
    val dbList by vm.quickItems.collectAsState()
    var items by remember { mutableStateOf(dbList) }
    var draggingId by remember { mutableStateOf<Long?>(null) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()

    LaunchedEffect(dbList, draggingId) {
        if (draggingId == null) items = dbList
    }

    var editing by remember { mutableStateOf<QuickItem?>(null) }
    var name by rememberSaveable { mutableStateOf("") }
    var price by rememberSaveable { mutableStateOf("") }
    var deleting by remember { mutableStateOf<QuickItem?>(null) }

    fun handleDragDelta(itemId: Long, deltaY: Float) {
        dragOffsetY += deltaY
        val snapshot = items
        val currentIdx = snapshot.indexOfFirst { it.id == itemId }
        val currentInfo = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == itemId }
        if (currentIdx < 0 || currentInfo == null) return
        val draggedCenter = currentInfo.offset + dragOffsetY + currentInfo.size / 2f
        val targetInfo = listState.layoutInfo.visibleItemsInfo.firstOrNull { other ->
            other.key != itemId &&
                draggedCenter >= other.offset &&
                draggedCenter <= other.offset + other.size
        }
        if (targetInfo != null && targetInfo.index in snapshot.indices && targetInfo.index != currentIdx) {
            val updated = snapshot.toMutableList()
            val moved = updated.removeAt(currentIdx)
            updated.add(targetInfo.index, moved)
            items = updated
            dragOffsetY += (currentInfo.offset - targetInfo.offset)
        }
        val viewportStart = listState.layoutInfo.viewportStartOffset
        val viewportEnd = listState.layoutInfo.viewportEndOffset
        if (draggedCenter < viewportStart + 72f) {
            scope.launch { listState.scrollBy(-14f) }
        } else if (draggedCenter > viewportEnd - 72f) {
            scope.launch { listState.scrollBy(14f) }
        }
    }

    fun finishDrag() {
        if (draggingId == null) return
        val orderedIds = items.map { it.id }
        draggingId = null
        dragOffsetY = 0f
        if (orderedIds != dbList.map { it.id }) {
            vm.task({ vm.repo.reorderQuickItems(orderedIds) }) { vm.onLocalCatalogMutated() }
        }
    }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Heading(if (editing == null) "新增无码 / 散货快捷按钮" else "编辑快捷按钮")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Field(name, "名称（如塑料袋、散装鸡蛋）", Modifier.weight(1.5f)) { name = it.take(40) }
            Field(price, "单价（元）", Modifier.weight(1f), KeyboardType.Decimal) { price = it.take(12) }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            QUICK_ITEM_PRESETS.forEach { preset ->
                FilterChip(
                    selected = price.trim() == preset,
                    onClick = { price = preset },
                    label = { Text("¥$preset") }
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f)) {
                MainButton(if (editing == null) "添加快捷商品" else "保存修改", !vm.busy) {
                    val parsedPrice = cents(price)
                    if (name.trim().isEmpty()) {
                        vm.notify("请填写快捷商品名称", true)
                    } else if (parsedPrice == null) {
                        vm.notify("请填写有效单价，最多两位小数", true)
                    } else {
                        val target = editing?.copy(name = name.trim(), price = parsedPrice)
                            ?: QuickItem(name = name.trim(), price = parsedPrice)
                        vm.task({ vm.repo.saveQuickItem(target) }) {
                            name = ""
                            price = ""
                            editing = null
                            vm.notify("已保存快捷商品「${it.name}」")
                            vm.onLocalCatalogMutated()
                        }
                    }
                }
            }
            if (editing != null) {
                OutlinedButton(
                    onClick = { editing = null; name = ""; price = "" },
                    modifier = Modifier.heightIn(min = 52.dp)
                ) { Text("取消") }
            }
        }
        HorizontalDivider()
        Minor("共 ${items.size} 个无码快捷按钮 · 拖动左侧图标或长按条目可调整顺序")
        if (items.isEmpty()) {
            Box(Modifier.weight(1f)) { Empty("暂无无码快捷商品，在上方添加后即可在算账页一键加入") }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                state = listState,
                userScrollEnabled = draggingId == null
            ) {
                items(items, key = { it.id }) { item ->
                    val isDragging = draggingId == item.id
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .zIndex(if (isDragging) 1f else 0f)
                            .graphicsLayer { translationY = if (isDragging) dragOffsetY else 0f }
                            .pointerInput(item.id, vm.busy) {
                                if (vm.busy) return@pointerInput
                                detectDragGesturesAfterLongPress(
                                    onDragStart = {
                                        draggingId = item.id
                                        dragOffsetY = 0f
                                    },
                                    onDrag = { change, dragAmount ->
                                        change.consume()
                                        handleDragDelta(item.id, dragAmount.y)
                                    },
                                    onDragEnd = { finishDrag() },
                                    onDragCancel = { finishDrag() }
                                )
                            },
                        shape = RoundedCornerShape(if (isDragging) 12.dp else 0.dp),
                        color = if (isDragging) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                        shadowElevation = if (isDragging) 6.dp else 0.dp
                    ) {
                        Column(Modifier.fillMaxWidth()) {
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .pointerInput(item.id, vm.busy) {
                                            if (vm.busy) return@pointerInput
                                            detectDragGestures(
                                                onDragStart = {
                                                    draggingId = item.id
                                                    dragOffsetY = 0f
                                                },
                                                onDrag = { change, dragAmount ->
                                                    change.consume()
                                                    handleDragDelta(item.id, dragAmount.y)
                                                },
                                                onDragEnd = { finishDrag() },
                                                onDragCancel = { finishDrag() }
                                            )
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        Icons.Outlined.DragHandle,
                                        contentDescription = "拖动排序",
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Column(Modifier.weight(1f)) {
                                    Text(item.name, fontWeight = FontWeight.SemiBold)
                                    Text(money(item.price), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                                }
                                IconButton(
                                    onClick = { editing = item; name = item.name; price = decimal(item.price) },
                                    enabled = !vm.busy && draggingId == null
                                ) { Icon(Icons.Outlined.Edit, "编辑") }
                                IconButton(
                                    onClick = { deleting = item },
                                    enabled = !vm.busy && draggingId == null
                                ) { Icon(Icons.Outlined.DeleteOutline, "删除", tint = MaterialTheme.colorScheme.error) }
                            }
                            if (!isDragging) HorizontalDivider()
                        }
                    }
                }
            }
        }
    }

    deleting?.let { item ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("删除「${item.name}」？") },
            text = { Text("删除后将从算账页的无码快捷区中移除。") },
            confirmButton = {
                TextButton(onClick = {
                    vm.task({ vm.repo.deleteQuickItem(item) }) {
                        if (editing?.id == item.id) {
                            editing = null
                            name = ""
                            price = ""
                        }
                        deleting = null
                        vm.notify("已删除快捷商品")
                        vm.onLocalCatalogMutated()
                    }
                }) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("取消") } }
        )
    }
}
