package com.quickpos.app.ui.catalog

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.quickpos.app.Page
import com.quickpos.app.Panel
import com.quickpos.app.PosModel
import com.quickpos.app.data.QUICK_PRICES
import com.quickpos.app.data.cents
import com.quickpos.app.data.decimal
import com.quickpos.app.data.matchCategoryId
import com.quickpos.app.lookup.ProductLookup
import com.quickpos.app.lookup.onlineLookupEnabled
import com.quickpos.app.ui.components.Action
import com.quickpos.app.ui.components.Field
import com.quickpos.app.ui.components.MainButton
import com.quickpos.app.ui.components.Minor
import kotlinx.coroutines.delay

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ColumnScope.Editor(vm: PosModel) {
    val p = vm.selected
    val quick = vm.unknown
    val existing = p.id != 0L
    val online = !existing && onlineLookupEnabled(vm.lookupSettings)
    val entry = vm.page == Page.ENTRY
    val categories by vm.categories.collectAsState()
    var code by rememberSaveable { mutableStateOf(p.barcode) }
    var name by rememberSaveable { mutableStateOf(p.name) }
    var price by rememberSaveable { mutableStateOf(if (existing) decimal(p.sale_price) else "") }
    var unit by rememberSaveable { mutableStateOf(p.unit) }
    var spec by rememberSaveable { mutableStateOf(p.specification) }
    var remark by rememberSaveable { mutableStateOf(p.remark) }
    var category by rememberSaveable { mutableStateOf(p.category_id) }
    var filledName by rememberSaveable { mutableStateOf("") }
    var filledSpec by rememberSaveable { mutableStateOf("") }
    var filledRemark by rememberSaveable { mutableStateOf("") }
    var filledCategory by rememberSaveable { mutableStateOf<Long?>(null) }
    var extra by rememberSaveable { mutableStateOf(existing || vm.page == Page.GOODS) }
    var majorMenu by remember { mutableStateOf(false) }
    var subMenu by remember { mutableStateOf(false) }
    val catMap = remember(categories) { categories.associateBy { it.id } }
    val majorCategories = remember(categories) { categories.filter { it.parent_id == 0L } }
    val subCategoriesByParent = remember(categories) {
        categories.filter { it.parent_id > 0L }.groupBy { it.parent_id }
    }
    var nameFocused by remember { mutableStateOf(false) }
    val nameFocus = remember { FocusRequester() }
    val priceFocus = remember { FocusRequester() }

    LaunchedEffect(p.barcode, existing) {
        if (!existing && p.barcode.isNotBlank()) {
            delay(180)
            runCatching { priceFocus.requestFocus() }
        }
    }

    fun submit(overridePrice: String = price) {
        val sell = cents(overridePrice)
        if (sell == null) {
            vm.notify("请填写有效价格，最多两位小数", true)
        } else {
            vm.saveProduct(
                p.copy(
                    barcode = code.trim(),
                    name = name,
                    sale_price = sell,
                    unit = unit.ifBlank { vm.prefs.defaultUnit },
                    specification = spec,
                    remark = remark,
                    category_id = category
                )
            )
        }
    }

    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            when {
                quick -> "快速录入"
                existing -> "修改商品"
                else -> "新增商品"
            },
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            color = if (quick) Color(0xffE88119) else scheme.primary,
            maxLines = 1,
            softWrap = false
        )
        val nameBoxShape = RoundedCornerShape(12.dp)
        val hasName = name.isNotBlank()
        Surface(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 42.dp)
                .clip(nameBoxShape)
                .clickable { runCatching { nameFocus.requestFocus() } },
            shape = nameBoxShape,
            color = when {
                nameFocused -> scheme.surface
                hasName -> scheme.primaryContainer.copy(alpha = 0.65f)
                else -> scheme.surfaceVariant.copy(alpha = 0.72f)
            },
            border = BorderStroke(
                width = if (nameFocused) 1.8.dp else if (hasName) 1.2.dp else 1.dp,
                color = when {
                    nameFocused -> scheme.primary
                    hasName -> scheme.primary.copy(alpha = 0.55f)
                    else -> scheme.outlineVariant
                }
            )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.CenterStart
                ) {
                    if (name.isEmpty()) {
                        Text(
                            "商品名称（可留空）",
                            fontSize = 14.sp,
                            color = scheme.onSurfaceVariant.copy(alpha = 0.8f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    BasicTextField(
                        value = name,
                        onValueChange = { next -> name = next.replace("\r", "").replace("\n", "").take(120) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(nameFocus)
                            .onFocusChanged { nameFocused = it.isFocused },
                        textStyle = TextStyle(
                            color = if (!nameFocused && hasName) scheme.onPrimaryContainer else scheme.onSurface,
                            fontSize = 16.sp,
                            lineHeight = 20.sp,
                            fontWeight = FontWeight.Bold
                        ),
                        cursorBrush = SolidColor(scheme.primary),
                        maxLines = 2,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        keyboardActions = KeyboardActions(onNext = { runCatching { priceFocus.requestFocus() } })
                    )
                }
                if (name.isNotEmpty()) {
                    val clearShape = RoundedCornerShape(8.dp)
                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .clip(clearShape)
                            .clickable(role = Role.Button) { name = "" },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Outlined.Close,
                            contentDescription = "清空名称",
                            modifier = Modifier.size(16.dp),
                            tint = if (!nameFocused && hasName) scheme.onPrimaryContainer.copy(alpha = 0.75f) else scheme.onSurfaceVariant
                        )
                    }
                } else {
                    Icon(
                        Icons.Outlined.Edit,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp).padding(end = 2.dp),
                        tint = scheme.onSurfaceVariant.copy(alpha = 0.7f)
                    )
                }
            }
        }
    }

    Column(
        Modifier
            .weight(1f, fill = false)
            .verticalScroll(rememberScrollState())
            .padding(vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp)
    ) {
        Field(code, "商品条码 *", keyboard = KeyboardType.Ascii) { newCode ->
            if (!existing && code.trim() != newCode.trim()) {
                if (name == filledName) name = ""
                if (spec == filledSpec) spec = ""
                if (remark == filledRemark) remark = ""
                if (category == filledCategory) category = null
                filledName = ""
                filledSpec = ""
                filledRemark = ""
                filledCategory = null
            }
            code = newCode
        }
        if (!existing) {
            val requestedCode = code.trim()
            ProductLookup(vm, requestedCode, p.barcode.isNotBlank(), online = online) { item ->
                if (requestedCode != code.trim()) return@ProductLookup
                if (name.isBlank()) {
                    filledName = item.name
                    name = filledName
                }
                if (spec.isBlank()) {
                    filledSpec = item.spec
                    spec = filledSpec
                }
                if (remark.isBlank()) {
                    filledRemark = item.notes()
                    remark = filledRemark
                }
                if (category == null) {
                    filledCategory = matchCategoryId(item.category, categories)
                    category = filledCategory
                }
            }
        }
        OutlinedTextField(
            value = price,
            onValueChange = { price = it },
            modifier = Modifier.fillMaxWidth().focusRequester(priceFocus),
            singleLine = true,
            label = { Text("售价（元）*", maxLines = 1) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (!vm.busy) submit() }),
            shape = RoundedCornerShape(12.dp)
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Minor("常用售价（点选快填）", Modifier.weight(1f))
            if (!existing) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clickable { vm.instantCapsuleSave = !vm.instantCapsuleSave }
                ) {
                    Checkbox(checked = vm.instantCapsuleSave, onCheckedChange = { vm.instantCapsuleSave = it })
                    Minor("点选即保存")
                }
            }
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            QUICK_PRICES.forEach { preset ->
                val selected = price.trim() == preset || (cents(price) != null && cents(price) == cents(preset))
                FilterChip(
                    selected = selected,
                    onClick = {
                        price = preset
                        if (!existing && vm.instantCapsuleSave && !vm.busy) submit(preset)
                    },
                    label = { Text("¥$preset", fontWeight = FontWeight.SemiBold) }
                )
            }
        }
        val showInlineLookupFields = online || filledSpec.isNotBlank() || filledRemark.isNotBlank()
        if (showInlineLookupFields) {
            Field(spec, "规格") { spec = it }
            Field(remark, "备注 · 品牌、厂商、分类") { remark = it }
        }
        if (!quick) {
            TextButton(onClick = { extra = !extra }) { Text(if (extra) "收起其他资料" else "更多资料 · 单位、规格、分类") }
            if (extra) {
                if (!showInlineLookupFields) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Field(unit, "单位", Modifier.weight(1f)) { unit = it }
                        Field(spec, "规格，如 500ml", Modifier.weight(1f)) { spec = it }
                    }
                } else {
                    Field(unit, "单位") { unit = it }
                }
                val currentCat = category?.let { catMap[it] }
                val currentMajorId = when {
                    currentCat == null -> null
                    currentCat.parent_id == 0L -> currentCat.id
                    else -> currentCat.parent_id
                }
                val currentSubId = if (currentCat != null && currentCat.parent_id > 0L) currentCat.id else null
                val availableSubs = currentMajorId?.let { subCategoriesByParent[it] }.orEmpty()
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box {
                        Action("大分类：" + (currentMajorId?.let { catMap[it]?.name } ?: "未分类")) { majorMenu = true }
                        DropdownMenu(expanded = majorMenu, onDismissRequest = { majorMenu = false }) {
                            DropdownMenuItem(text = { Text("未分类") }, onClick = { category = null; majorMenu = false })
                            majorCategories.forEach { m ->
                                DropdownMenuItem(
                                    text = { Text(m.name) },
                                    onClick = {
                                        if (currentMajorId != m.id) category = m.id
                                        majorMenu = false
                                    }
                                )
                            }
                        }
                    }
                    if (currentMajorId != null && availableSubs.isNotEmpty()) {
                        Box {
                            Action("小分类：" + (currentSubId?.let { catMap[it]?.name } ?: "不限")) { subMenu = true }
                            DropdownMenu(expanded = subMenu, onDismissRequest = { subMenu = false }) {
                                DropdownMenuItem(
                                    text = { Text("不限（仅归大分类）") },
                                    onClick = { category = currentMajorId; subMenu = false }
                                )
                                availableSubs.forEach { s ->
                                    DropdownMenuItem(
                                        text = { Text(s.name) },
                                        onClick = { category = s.id; subMenu = false }
                                    )
                                }
                            }
                        }
                    }
                }
                if (!showInlineLookupFields) Field(remark, "备注") { remark = it }
                if (existing) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { vm.panel = Panel.DELETE }) {
                            Text("删除商品", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }

    MainButton(
        when {
            quick -> "保存并加入算账"
            entry && existing -> "保存修改并继续"
            entry -> "保存并继续连扫"
            else -> "保存商品"
        },
        !vm.busy
    ) { submit() }
}
