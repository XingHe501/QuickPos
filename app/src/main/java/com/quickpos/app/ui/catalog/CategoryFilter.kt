package com.quickpos.app.ui.catalog

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.quickpos.app.data.UNCATEGORIZED_CATEGORY_ID
import com.quickpos.app.data.db.Category
import kotlinx.coroutines.delay

/** Formats the right-side category filter chip label, keeping long subcategory names readable. */
internal fun formatSelectedCategoryLabel(
    selectedMajor: Long?,
    selectedSub: Long?,
    catMap: Map<Long, Category>
): String {
    if (selectedMajor == null) return "全部分类"
    if (selectedMajor == UNCATEGORIZED_CATEGORY_ID) return "未分类"
    val majorName = catMap[selectedMajor]?.name.orEmpty()
    val subName = selectedSub?.let { catMap[it]?.name }.orEmpty()
    return when {
        subName.isNotEmpty() && majorName.isNotEmpty() -> {
            if (majorName.length + subName.length <= 7) "$majorName·$subName" else subName
        }
        subName.isNotEmpty() -> subName
        majorName.isNotEmpty() -> majorName
        else -> "全部分类"
    }
}

/** Right-side category filter trigger that opens a vertical major/subcategory list menu on click. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun CategoryFilterControl(
    selectedMajor: Long?,
    selectedSub: Long?,
    majorCategories: List<Category>,
    subCategoriesByParent: Map<Long, List<Category>>,
    catMap: Map<Long, Category>,
    onSelect: (Long?, Long?) -> Unit,
    onManageCategories: (() -> Unit)?
) {
    val scheme = MaterialTheme.colorScheme
    val menuScroll = rememberScrollState()
    var menuOpen by remember { mutableStateOf(false) }
    var expandedMajorId by remember { mutableStateOf<Long?>(null) }

    LaunchedEffect(majorCategories, subCategoriesByParent) {
        val currentExpanded = expandedMajorId
        if (currentExpanded != null && subCategoriesByParent[currentExpanded].isNullOrEmpty()) {
            expandedMajorId = null
        }
    }

    val categoryLabel = formatSelectedCategoryLabel(selectedMajor, selectedSub, catMap)

    Box {
        FilterChip(
            selected = selectedMajor != null,
            onClick = {
                expandedMajorId = selectedMajor?.takeIf {
                    it > 0L && subCategoriesByParent[it]?.isNotEmpty() == true
                }
                menuOpen = true
            },
            modifier = Modifier.widthIn(max = 176.dp),
            label = {
                Text(
                    categoryLabel,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            },
            trailingIcon = {
                Icon(
                    if (menuOpen) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                    contentDescription = if (menuOpen) "收起分类列表" else "展开分类列表",
                    modifier = Modifier.size(18.dp)
                )
            }
        )
        DropdownMenu(
            expanded = menuOpen,
            onDismissRequest = { menuOpen = false },
            scrollState = menuScroll,
            modifier = Modifier
                .widthIn(min = 216.dp, max = 300.dp)
                .heightIn(max = 480.dp),
            shape = RoundedCornerShape(14.dp),
            containerColor = scheme.surface,
            border = BorderStroke(0.8.dp, scheme.outlineVariant.copy(alpha = 0.7f))
        ) {
            CategoryMenuRow(
                label = "全部分类",
                selected = selectedMajor == null,
                onClick = {
                    onSelect(null, null)
                    menuOpen = false
                }
            )
            HorizontalDivider(thickness = 0.5.dp, color = scheme.outlineVariant.copy(alpha = 0.6f))
            majorCategories.forEach { maj ->
                val subs = subCategoriesByParent[maj.id].orEmpty()
                val isMajorBranchSelected = selectedMajor == maj.id
                val isMajorDirectSelected = isMajorBranchSelected && selectedSub == null
                if (subs.isEmpty()) {
                    CategoryMenuRow(
                        label = maj.name,
                        selected = isMajorDirectSelected,
                        onClick = {
                            onSelect(maj.id, null)
                            menuOpen = false
                        }
                    )
                } else {
                    val isExpanded = expandedMajorId == maj.id
                    val bringIntoView = remember(maj.id) { BringIntoViewRequester() }
                    LaunchedEffect(menuOpen, expandedMajorId) {
                        if (menuOpen && expandedMajorId == maj.id) {
                            // Wait one layout pass so newly revealed subcategories are included in bringIntoView bounds.
                            delay(40)
                            runCatching { bringIntoView.bringIntoView() }
                        }
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .bringIntoViewRequester(bringIntoView)
                    ) {
                        CategoryMenuRow(
                            label = maj.name,
                            selected = false,
                            branchSelected = isMajorBranchSelected,
                            expanded = isExpanded,
                            trailing = {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        "${subs.size}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isMajorBranchSelected || isExpanded) scheme.primary else scheme.onSurfaceVariant
                                    )
                                    Icon(
                                        if (isExpanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                                        contentDescription = if (isExpanded) "收起小分类" else "展开小分类",
                                        modifier = Modifier.size(18.dp),
                                        tint = if (isMajorBranchSelected || isExpanded) scheme.primary else scheme.onSurfaceVariant
                                    )
                                }
                            },
                            onClick = {
                                expandedMajorId = if (isExpanded) null else maj.id
                            }
                        )
                        if (isExpanded) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(scheme.surfaceVariant.copy(alpha = 0.25f))
                            ) {
                                CategoryMenuRow(
                                    label = "全部${maj.name}",
                                    selected = isMajorDirectSelected,
                                    indent = 14.dp,
                                    onClick = {
                                        onSelect(maj.id, null)
                                        menuOpen = false
                                    }
                                )
                                subs.forEach { sub ->
                                    CategoryMenuRow(
                                        label = sub.name,
                                        selected = isMajorBranchSelected && selectedSub == sub.id,
                                        indent = 14.dp,
                                        onClick = {
                                            onSelect(maj.id, sub.id)
                                            menuOpen = false
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
            HorizontalDivider(thickness = 0.5.dp, color = scheme.outlineVariant.copy(alpha = 0.6f))
            CategoryMenuRow(
                label = "未分类",
                selected = selectedMajor == UNCATEGORIZED_CATEGORY_ID,
                onClick = {
                    onSelect(UNCATEGORIZED_CATEGORY_ID, null)
                    menuOpen = false
                }
            )
            if (majorCategories.isEmpty() && onManageCategories != null) {
                HorizontalDivider(thickness = 0.5.dp, color = scheme.outlineVariant.copy(alpha = 0.6f))
                CategoryMenuRow(
                    label = "去管理分类（暂无分类）",
                    selected = false,
                    onClick = {
                        menuOpen = false
                        onManageCategories()
                    }
                )
            }
        }
    }
}

@Composable
private fun CategoryMenuRow(
    label: String,
    selected: Boolean,
    branchSelected: Boolean = false,
    expanded: Boolean = false,
    indent: Dp = 0.dp,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val background = when {
        selected -> scheme.primaryContainer.copy(alpha = 0.55f)
        expanded -> scheme.surfaceVariant.copy(alpha = 0.45f)
        branchSelected -> scheme.primaryContainer.copy(alpha = 0.25f)
        else -> Color.Transparent
    }
    val textColor = if (selected || branchSelected) scheme.primary else scheme.onSurface
    val weight = if (selected || branchSelected || expanded) FontWeight.SemiBold else FontWeight.Normal
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 1.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(background)
            .clickable(onClick = onClick)
            .padding(start = 10.dp + indent, end = 10.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = label,
            modifier = Modifier.weight(1f),
            color = textColor,
            fontWeight = weight,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        when {
            trailing != null -> trailing()
            selected -> Icon(
                Icons.Outlined.Check,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = scheme.primary
            )
        }
    }
}
