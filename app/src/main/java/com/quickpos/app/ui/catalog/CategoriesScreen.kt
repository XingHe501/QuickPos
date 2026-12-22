package com.quickpos.app.ui.catalog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.quickpos.app.PosModel
import com.quickpos.app.data.db.Category
import com.quickpos.app.ui.components.Action
import com.quickpos.app.ui.components.Empty
import com.quickpos.app.ui.components.Field
import com.quickpos.app.ui.components.MainButton
import com.quickpos.app.ui.components.Minor

@Composable
fun Categories(vm: PosModel) {
    val list by vm.categories.collectAsState()
    val majors = remember(list) { list.filter { it.parent_id == 0L } }
    val subsByParent = remember(list) { list.filter { it.parent_id > 0L }.groupBy { it.parent_id } }
    val catMap = remember(list) { list.associateBy { it.id } }

    var editing by remember { mutableStateOf(Category(name = "", parent_id = 0L)) }
    var name by rememberSaveable { mutableStateOf("") }
    var addingSub by rememberSaveable { mutableStateOf(false) }
    var selectedParentId by rememberSaveable { mutableStateOf<Long?>(null) }
    var parentMenu by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Category?>(null) }

    LaunchedEffect(majors) {
        if (majors.isEmpty()) {
            addingSub = false
            selectedParentId = null
        } else if (selectedParentId == null || majors.none { it.id == selectedParentId }) {
            selectedParentId = majors.first().id
        }
    }

    val isRenaming = editing.id != 0L
    val effectiveParentId = if (isRenaming) editing.parent_id else if (addingSub) (selectedParentId ?: 0L) else 0L
    val parentName = effectiveParentId.takeIf { it > 0L }?.let { catMap[it]?.name }.orEmpty()

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!isRenaming) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                FilterChip(
                    selected = !addingSub,
                    onClick = { addingSub = false },
                    label = { Text("新增大分类") }
                )
                FilterChip(
                    selected = addingSub,
                    enabled = majors.isNotEmpty(),
                    onClick = {
                        addingSub = true
                        if (selectedParentId == null) selectedParentId = majors.firstOrNull()?.id
                    },
                    label = { Text("新增小分类") }
                )
            }
            if (addingSub && majors.isNotEmpty()) {
                Box {
                    Action("所属大分类：${parentName.ifEmpty { "请选择" }}") { parentMenu = true }
                    DropdownMenu(expanded = parentMenu, onDismissRequest = { parentMenu = false }) {
                        majors.forEach { m ->
                            DropdownMenuItem(
                                text = { Text(m.name) },
                                onClick = { selectedParentId = m.id; parentMenu = false }
                            )
                        }
                    }
                }
            }
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val hint = if (editing.parent_id == 0L) "正在修改大分类「${editing.name}」"
                else "正在修改「$parentName」下的小分类「${editing.name}」"
                Text(hint, Modifier.weight(1f), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
                TextButton(onClick = { editing = Category(name = ""); name = "" }) { Text("取消") }
            }
        }

        Field(
            name,
            when {
                isRenaming -> "新分类名称"
                addingSub -> "小分类名称（归属：$parentName）"
                else -> "大分类名称"
            }
        ) { name = it }

        MainButton(
            when {
                isRenaming -> "保存分类名称"
                addingSub -> "新增小分类"
                else -> "新增大分类"
            },
            !vm.busy && (!addingSub || isRenaming || effectiveParentId > 0L)
        ) {
            val row = if (isRenaming) editing else Category(name = "", parent_id = effectiveParentId)
            val text = name
            vm.task({ vm.repo.category(row, text) }) {
                name = ""
                editing = Category(name = "")
                if (row.id != 0L) vm.onLocalCatalogMutated()
            }
        }

        if (majors.isEmpty()) {
            Box(Modifier.weight(1f)) { Empty("暂无分类，可先新增大分类（如：饮料、零食）") }
        } else {
            LazyColumn(Modifier.weight(1f)) {
                majors.forEach { major ->
                    val subs = subsByParent[major.id].orEmpty()
                    item(key = "major_${major.id}") {
                        Row(
                            Modifier.fillMaxWidth().padding(top = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(major.name, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                                Minor(if (subs.isEmpty()) "大分类 · 暂无小分类" else "大分类 · ${subs.size} 个小分类")
                            }
                            TextButton(onClick = {
                                editing = Category(name = "")
                                addingSub = true
                                selectedParentId = major.id
                                name = ""
                            }) { Text("+小类") }
                            TextButton(onClick = { editing = major; name = major.name }) { Text("改名") }
                            TextButton(onClick = { deleting = major }) { Text("删除") }
                        }
                    }
                    items(subs, key = { "sub_${it.id}" }) { sub ->
                        Row(
                            Modifier.fillMaxWidth().padding(start = 20.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("└ ${sub.name}", Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            TextButton(onClick = { editing = sub; name = sub.name }) { Text("改名") }
                            TextButton(onClick = { deleting = sub }) { Text("删除") }
                        }
                    }
                    item(key = "div_${major.id}") { HorizontalDivider(Modifier.padding(top = 4.dp)) }
                }
            }
        }
    }

    deleting?.let { c ->
        val subCount = if (c.parent_id == 0L) subsByParent[c.id]?.size ?: 0 else 0
        val desc = when {
            c.parent_id == 0L && subCount > 0 -> "将同时删除其下 $subCount 个小分类，相关商品会变为未分类。"
            c.parent_id == 0L -> "此大分类下的商品会变为未分类。"
            else -> "此小分类下的商品会变为未分类。"
        }
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("删除${if (c.parent_id == 0L) "大分类" else "小分类"} ${c.name}？") },
            text = { Text(desc) },
            confirmButton = {
                TextButton(onClick = {
                    vm.task({ vm.repo.removeCategory(c) }) {
                        deleting = null
                        name = ""
                        editing = Category(name = "")
                        vm.onLocalCatalogMutated()
                    }
                }) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("取消") } }
        )
    }
}
