package com.quickpos.app.ui.catalog

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.quickpos.app.Page
import com.quickpos.app.PosModel
import com.quickpos.app.data.CatalogFilter
import com.quickpos.app.data.CatalogSort
import com.quickpos.app.data.buildCatalogCountQuery
import com.quickpos.app.data.buildCatalogQuery
import com.quickpos.app.data.categoryDisplayLabel
import com.quickpos.app.data.db.Product
import com.quickpos.app.data.money
import com.quickpos.app.ui.components.Action
import com.quickpos.app.ui.components.Empty
import com.quickpos.app.ui.components.Heading
import com.quickpos.app.ui.components.Minor
import com.quickpos.app.ui.components.Pager
import com.quickpos.app.ui.components.WrapRow
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun ProductRow(p: Product, categoryLabel: String = "", click: () -> Unit) {
    Surface(Modifier.fillMaxWidth().clickable(onClick = click)) {
        ProductRowContent(p, categoryLabel)
    }
    HorizontalDivider()
}

@Composable
private fun SelectableProductRow(
    p: Product,
    categoryLabel: String,
    selected: Boolean,
    onToggle: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        color = if (selected) scheme.primaryContainer.copy(alpha = 0.28f) else scheme.surface,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Checkbox, onClick = onToggle)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 6.dp, end = 15.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(
                checked = selected,
                onCheckedChange = null,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
            Spacer(Modifier.width(4.dp))
            ProductRowContent(p, categoryLabel, modifier = Modifier.weight(1f))
        }
    }
    HorizontalDivider()
}

@Composable
private fun ProductRowContent(
    p: Product,
    categoryLabel: String = "",
    modifier: Modifier = Modifier.padding(15.dp, 12.dp)
) {
    val scheme = MaterialTheme.colorScheme
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Heading(listOf(p.name, p.specification).filter { it.isNotBlank() }.joinToString(" "))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (categoryLabel.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = scheme.secondaryContainer.copy(alpha = 0.72f)
                    ) {
                        Text(
                            categoryLabel,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSecondaryContainer,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Minor(p.barcode)
            }
        }
        Spacer(Modifier.width(8.dp))
        Text(money(p.sale_price), fontWeight = FontWeight.Bold, color = scheme.primary)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SwipeableProductRow(
    p: Product,
    categoryLabel: String,
    revealed: Boolean,
    onDragBegin: () -> Unit,
    onRevealChange: (Boolean) -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onDelete: () -> Unit
) {
    val actionWidth = 84.dp
    val actionWidthPx = with(LocalDensity.current) { actionWidth.toPx() }
    val offsetX = remember(p.id) { Animatable(if (revealed) -actionWidthPx else 0f) }
    var dragging by remember(p.id) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(revealed, dragging, actionWidthPx) {
        if (!dragging) {
            offsetX.animateTo(if (revealed) -actionWidthPx else 0f, animationSpec = tween(180))
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .clipToBounds()
    ) {
        val actionVisible = offsetX.value < -1f
        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .width(actionWidth)
                .fillMaxHeight()
                .background(MaterialTheme.colorScheme.error)
                .clickable(enabled = actionVisible, role = Role.Button) {
                    onRevealChange(false)
                    onDelete()
                },
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Icon(
                    Icons.Outlined.DeleteOutline,
                    contentDescription = "删除商品",
                    tint = MaterialTheme.colorScheme.onError,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    "删除",
                    color = MaterialTheme.colorScheme.onError,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        Surface(
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxWidth()
                .offset { IntOffset(offsetX.value.roundToInt(), 0) }
                .pointerInput(p.id, actionWidthPx) {
                    detectHorizontalDragGestures(
                        onDragStart = {
                            dragging = true
                            onDragBegin()
                        },
                        onDragEnd = {
                            dragging = false
                            val open = offsetX.value <= -actionWidthPx * 0.4f
                            onRevealChange(open)
                            scope.launch {
                                offsetX.animateTo(if (open) -actionWidthPx else 0f, animationSpec = tween(180))
                            }
                        },
                        onDragCancel = {
                            dragging = false
                            val open = offsetX.value <= -actionWidthPx * 0.4f
                            onRevealChange(open)
                            scope.launch {
                                offsetX.animateTo(if (open) -actionWidthPx else 0f, animationSpec = tween(180))
                            }
                        },
                        onHorizontalDrag = { change, dragAmount ->
                            val current = offsetX.value
                            val next = (current + dragAmount).coerceIn(-actionWidthPx, 0f)
                            if (next != current) {
                                change.consume()
                                scope.launch { offsetX.snapTo(next) }
                            }
                        }
                    )
                }
                .combinedClickable(
                    onClick = {
                        if (revealed || offsetX.value < -1f) {
                            onRevealChange(false)
                        } else {
                            onClick()
                        }
                    },
                    onLongClick = {
                        if (!dragging && offsetX.value > -1f) {
                            onLongClick()
                        }
                    }
                )
        ) {
            ProductRowContent(p, categoryLabel)
        }
    }
    HorizontalDivider()
}

@Composable
fun Catalog(vm: PosModel, pick: Boolean = false) {
    var search by rememberSaveable { mutableStateOf("") }
    var term by remember { mutableStateOf("") }
    var sort by rememberSaveable { mutableIntStateOf(0) }
    var selectedMajor by rememberSaveable { mutableStateOf<Long?>(null) }
    var selectedSub by rememberSaveable { mutableStateOf<Long?>(null) }
    var page by rememberSaveable { mutableIntStateOf(0) }
    var revealedId by remember { mutableStateOf<Long?>(null) }
    val haptic = LocalHapticFeedback.current
    val selection = if (pick) GoodsSelectionState() else vm.goodsSelection
    val batchMode = !pick && selection.active
    val total by remember { vm.dao.count() }.collectAsState(initial = 0)
    val categories by vm.categories.collectAsState()
    val catMap = remember(categories) { categories.associateBy { it.id } }
    val majorCategories = remember(categories) { categories.filter { it.parent_id == 0L } }
    val subCategoriesByParent = remember(categories) {
        categories.filter { it.parent_id > 0L }.groupBy { it.parent_id }
    }

    LaunchedEffect(categories) {
        val maj = selectedMajor
        if (maj != null && maj > 0L && catMap[maj]?.parent_id != 0L) {
            selectedMajor = null
            selectedSub = null
            page = 0
        } else {
            val sub = selectedSub
            if (sub != null && (catMap[sub] == null || catMap[sub]?.parent_id != maj)) {
                selectedSub = null
                page = 0
            }
        }
    }
    LaunchedEffect(search) {
        delay(150)
        term = search.trim()
        page = 0
    }
    val catalogSort = when (sort) {
        1 -> CatalogSort.NAME
        2 -> CatalogSort.PRICE
        else -> CatalogSort.TIME
    }
    val catalogFilter = remember(term, selectedMajor, selectedSub, catalogSort) {
        CatalogFilter(
            term = term,
            majorCategoryId = selectedMajor,
            subCategoryId = selectedSub,
            sort = catalogSort
        )
    }
    val filterScope = Triple(term, selectedMajor, selectedSub)
    var lastFilterScope by remember { mutableStateOf(filterScope) }
    LaunchedEffect(filterScope) {
        if (filterScope != lastFilterScope) {
            lastFilterScope = filterScope
            if (!pick) vm.onGoodsFilterChanged()
        }
    }
    val hasActiveFilter = term.isNotEmpty() || selectedMajor != null || selectedSub != null
    LaunchedEffect(catalogFilter, page, batchMode) { revealedId = null }
    val products by remember(catalogFilter, page) {
        vm.dao.catalog(buildCatalogQuery(catalogFilter, 61, page * 60))
    }.collectAsState(initial = emptyList())
    val matchedCountState by remember(catalogFilter) {
        vm.dao.catalogCount(buildCatalogCountQuery(catalogFilter))
    }.collectAsState(initial = null)
    val matchedCount = matchedCountState ?: 0
    LaunchedEffect(matchedCountState) {
        val actual = matchedCountState ?: return@LaunchedEffect
        val maxPage = if (actual <= 0) 0 else (actual - 1) / 60
        if (page > maxPage) page = maxPage
    }
    val pageItems = remember(products) { products.take(60) }
    val pageIds = remember(pageItems) { pageItems.map { it.id } }

    Column(Modifier.fillMaxSize()) {
        val searchPlaceholder = if (hasActiveFilter) {
            "搜名称 / 拼音 / 首字母 / 条码 · 匹配 $matchedCount / $total"
        } else {
            "搜名称、拼音、首字母或条码 · 共 $total 种"
        }
        OutlinedTextField(
            value = search,
            onValueChange = {
                if (!pick && it.trim() != search.trim()) vm.onGoodsFilterChanged()
                search = it
            },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 5.dp),
            singleLine = true,
            label = { Text(searchPlaceholder, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(20.dp)) },
            trailingIcon = if (search.isNotEmpty()) {
                {
                    IconButton(onClick = {
                        if (!pick) vm.onGoodsFilterChanged()
                        search = ""
                        term = ""
                        page = 0
                    }) {
                        Icon(Icons.Outlined.Close, contentDescription = "清空搜索", modifier = Modifier.size(18.dp))
                    }
                }
            } else null,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            shape = RoundedCornerShape(12.dp)
        )
        if (!pick && !batchMode) {
            WrapRow {
                Action("扫码查找") { vm.go(Page.LOCATE) }
                Action("手动录入") { vm.edit(vm.blank()) }
                Action("无码快捷") { vm.go(Page.QUICK_ITEMS) }
                Action("分类") { vm.go(Page.CATEGORIES) }
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                listOf("最新", "名称", "价格").forEachIndexed { i, s ->
                    FilterChip(
                        selected = sort == i,
                        onClick = { sort = i; page = 0 },
                        label = { Text(s, maxLines = 1) }
                    )
                }
            }
            CategoryFilterControl(
                selectedMajor = selectedMajor,
                selectedSub = selectedSub,
                majorCategories = majorCategories,
                subCategoriesByParent = subCategoriesByParent,
                catMap = catMap,
                onSelect = { maj, sub ->
                    if (!pick && (selectedMajor != maj || selectedSub != sub)) {
                        vm.onGoodsFilterChanged()
                    }
                    selectedMajor = maj
                    selectedSub = sub
                    page = 0
                },
                onManageCategories = if (!pick && !batchMode) ({ vm.go(Page.CATEGORIES) }) else null
            )
        }
        if (batchMode && matchedCount > pageItems.size) {
            val pageAllSelected = selection.isPageFullySelected(pageIds)
            if (selection.selectAllMatched || pageAllSelected) {
                SelectAllMatchedBanner(
                    selectAllMatched = selection.selectAllMatched,
                    pageItemCount = pageItems.size,
                    matchedCount = matchedCount,
                    effectiveCount = selection.effectiveCount(matchedCount),
                    enabled = !vm.busy,
                    onSelectAll = { vm.selectAllMatchingGoods() },
                    onClearAll = { vm.clearGoodsSelection() }
                )
            }
        }
        if (pageItems.isEmpty()) {
            Box(Modifier.weight(1f)) { Empty(if (total == 0) "先扫码录入或导入商品资料" else "没有匹配的商品") }
        } else {
            androidx.compose.runtime.key(page, catalogFilter) {
                val listState = rememberLazyListState()
                LaunchedEffect(listState.isScrollInProgress) {
                    if (listState.isScrollInProgress && revealedId != null) revealedId = null
                }
                LazyColumn(Modifier.weight(1f), state = listState) {
                    items(pageItems, key = { it.id }) { p ->
                        val label = categoryDisplayLabel(p.category_id, catMap)
                        when {
                            pick -> ProductRow(p, label) { vm.read(p.barcode) }
                            batchMode -> SelectableProductRow(
                                p = p,
                                categoryLabel = label,
                                selected = selection.isSelected(p.id),
                                onToggle = { vm.toggleGoodsItem(p.id) }
                            )
                            else -> SwipeableProductRow(
                                p = p,
                                categoryLabel = label,
                                revealed = revealedId == p.id,
                                onDragBegin = { if (revealedId != p.id) revealedId = null },
                                onRevealChange = { open ->
                                    revealedId = if (open) p.id else if (revealedId == p.id) null else revealedId
                                },
                                onClick = {
                                    if (revealedId != null) revealedId = null
                                    else vm.edit(p)
                                },
                                onLongClick = {
                                    if (!vm.busy) {
                                        revealedId = null
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        vm.enterGoodsBatchMode(initialId = p.id)
                                    }
                                },
                                onDelete = {
                                    revealedId = null
                                    vm.confirmDelete(p)
                                }
                            )
                        }
                    }
                }
            }
        }
        Pager(page, products.size > 60) { page = it }
        if (batchMode) {
            BatchDeleteActionBar(
                pageIds = pageIds,
                pageAllSelected = selection.isPageFullySelected(pageIds),
                selectAllMatched = selection.selectAllMatched,
                effectiveCount = selection.effectiveCount(matchedCount),
                busy = vm.busy,
                onTogglePage = { vm.toggleGoodsPage(pageIds) },
                onDelete = { vm.prepareBatchDelete(catalogFilter) }
            )
        }
    }
}

@Composable
private fun SelectAllMatchedBanner(
    selectAllMatched: Boolean,
    pageItemCount: Int,
    matchedCount: Int,
    effectiveCount: Int,
    enabled: Boolean,
    onSelectAll: () -> Unit,
    onClearAll: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp),
        shape = RoundedCornerShape(10.dp),
        color = if (selectAllMatched) scheme.errorContainer.copy(alpha = 0.55f) else scheme.secondaryContainer.copy(alpha = 0.7f)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = if (selectAllMatched) {
                    "已选当前筛选全部 $effectiveCount 种商品"
                } else {
                    "已选本页 $pageItemCount 种，当前筛选共 $matchedCount 种"
                },
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = if (selectAllMatched) scheme.onErrorContainer else scheme.onSecondaryContainer,
                fontWeight = FontWeight.Medium
            )
            TextButton(
                onClick = if (selectAllMatched) onClearAll else onSelectAll,
                enabled = enabled,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                modifier = Modifier.heightIn(min = 32.dp)
            ) {
                Text(
                    if (selectAllMatched) "取消全选" else "选中全部 $matchedCount 种",
                    fontWeight = FontWeight.Bold,
                    color = if (selectAllMatched) scheme.error else scheme.primary
                )
            }
        }
    }
}

@Composable
private fun BatchDeleteActionBar(
    pageIds: List<Long>,
    pageAllSelected: Boolean,
    selectAllMatched: Boolean,
    effectiveCount: Int,
    busy: Boolean,
    onTogglePage: () -> Unit,
    onDelete: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        color = scheme.surface,
        tonalElevation = 3.dp,
        shadowElevation = 4.dp
    ) {
        Column(Modifier.fillMaxWidth()) {
            HorizontalDivider()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(enabled = pageIds.isNotEmpty() && !busy, role = Role.Checkbox, onClick = onTogglePage)
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Checkbox(
                        checked = pageAllSelected,
                        onCheckedChange = null,
                        enabled = pageIds.isNotEmpty() && !busy
                    )
                    Text(
                        when {
                            selectAllMatched && pageAllSelected -> "已全选"
                            pageAllSelected -> "取消本页"
                            else -> "全选本页"
                        },
                        fontWeight = FontWeight.Medium,
                        maxLines = 1
                    )
                }
                Spacer(Modifier.weight(1f))
                if (effectiveCount > 0) {
                    Text(
                        "已选 $effectiveCount 种",
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1
                    )
                }
                Button(
                    onClick = onDelete,
                    enabled = effectiveCount > 0 && !busy,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = scheme.error,
                        contentColor = scheme.onError
                    ),
                    shape = RoundedCornerShape(12.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    Icon(
                        Icons.Outlined.DeleteOutline,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        if (effectiveCount > 0) "删除 ($effectiveCount)" else "删除",
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}
