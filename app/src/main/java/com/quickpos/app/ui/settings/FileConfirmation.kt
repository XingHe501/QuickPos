package com.quickpos.app.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.quickpos.app.Panel
import com.quickpos.app.PosModel
import com.quickpos.app.data.applyBarcodeCachePlan
import com.quickpos.app.data.applyPlan
import com.quickpos.app.ui.components.Heading
import com.quickpos.app.ui.components.MainButton
import com.quickpos.app.ui.components.Minor

@Composable
fun FileConfirmation(vm: PosModel) {
    when (vm.panel) {
        Panel.IMPORT -> {
            val plan = vm.preview ?: return
            Heading("导入预览")
            Text(
                "新增 ${plan.newCount}   更新 ${plan.updates}   跳过 ${plan.skipped}   错误 ${plan.errors}",
                Modifier.padding(vertical = 12.dp)
            )
            Column(Modifier.heightIn(max = 160.dp).verticalScroll(rememberScrollState())) {
                plan.reasons.forEach { Text(it, color = MaterialTheme.colorScheme.error) }
            }
            Minor("仅导入有效行。匹配的条码将更新资料，空分类、规格和备注会清空原值。")
            MainButton("确认导入 ${plan.rows.size} 条", plan.rows.isNotEmpty() && !vm.busy) {
                vm.task({ vm.repo.applyPlan(plan) }) {
                    vm.preview = null
                    vm.panel = Panel.NONE
                    vm.notify("已导入 ${plan.rows.size} 条商品")
                    vm.onLocalCatalogMutated()
                }
            }
        }
        Panel.CACHE_IMPORT -> {
            val plan = vm.cachePreview ?: return
            Heading("条码缓存导入预览")
            Text(
                "新增 ${plan.newCount}   更新 ${plan.updates}   跳过 ${plan.skipped}   错误 ${plan.errors}",
                Modifier.padding(vertical = 12.dp)
            )
            if (plan.reasons.isNotEmpty()) {
                Column(Modifier.heightIn(max = 160.dp).verticalScroll(rememberScrollState())) {
                    plan.reasons.forEach { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            }
            Minor("仅导入有效行。匹配的条码将更新名称及非空字段，留空的规格、品牌、厂商、分类和备注沿用原缓存值；确认后自动同步云端。")
            MainButton("确认导入 ${plan.rows.size} 条", plan.rows.isNotEmpty() && !vm.busy) {
                vm.task({ vm.repo.applyBarcodeCachePlan(plan) }) { written ->
                    vm.cachePreview = null
                    vm.panel = Panel.NONE
                    val suffix = if (written > 0 && vm.webDavSettings.configured && vm.webDavSettings.autoSync) "，正在自动同步云端" else ""
                    vm.notify("已导入 $written 条条码缓存$suffix")
                    if (written > 0) vm.onLocalCatalogMutated()
                }
            }
        }
        Panel.SYNC_IMPORT -> {
            val plan = vm.syncPreview ?: return
            val cloud = vm.syncFromCloud
            Heading(if (cloud) "云端拉取合并预览" else "JSON 同步合并预览")
            Text(
                "商品：新增 ${plan.added} · 更新 ${plan.updated} · 删除 ${plan.deleted} · 相同 ${plan.skippedSame} · 保留本地较新 ${plan.skippedLocalNewer}",
                Modifier.padding(top = 10.dp, bottom = 4.dp),
                fontWeight = FontWeight.Medium
            )
            if (plan.quickAdded > 0 || plan.quickUpdated > 0 || plan.quickDeleted > 0) {
                Text(
                    "无码快捷：新增 ${plan.quickAdded} · 更新 ${plan.quickUpdated} · 删除 ${plan.quickDeleted}",
                    Modifier.padding(bottom = 4.dp)
                )
            }
            if (plan.cacheAdded > 0 || plan.cacheUpdated > 0) {
                Text(
                    "条码缓存：新增 ${plan.cacheAdded} · 更新 ${plan.cacheUpdated}",
                    Modifier.padding(bottom = 6.dp)
                )
            }
            if (plan.errors > 0) {
                Column(Modifier.heightIn(max = 120.dp).verticalScroll(rememberScrollState())) {
                    plan.reasons.forEach { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            }
            Row(
                Modifier.fillMaxWidth().clickable { vm.prepareJsonSync(plan.rawJson, !plan.overwriteOlder, cloud) }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(checked = plan.overwriteOlder, onCheckedChange = { vm.prepareJsonSync(plan.rawJson, it, cloud) })
                Text(if (cloud) "强制以云端数据覆盖本地较新修改" else "强制以同步包数据覆盖本地较新修改")
            }
            Minor("默认按更新时间合并商品（含新增与删除）并保留历史销售记录；条码信息缓存只增不删，避免重复查询。")
            Spacer(Modifier.height(8.dp))
            MainButton(
                if (plan.totalChanges > 0) "确认合并 ${plan.totalChanges} 项" else "暂无需要更新的内容",
                plan.totalChanges > 0 && !vm.busy
            ) {
                vm.applyJsonSync(plan)
            }
        }
        else -> {
            Heading("备份校验通过")
            Text(
                "将替换当前商品、条码缓存、订单、购物车、无码快捷项、待录入列表及设置。恢复前会在本机保留一份当前数据副本。",
                Modifier.padding(vertical = 14.dp)
            )
            MainButton("确认替换并恢复", !vm.busy) {
                vm.task({ vm.files.restore() }) {
                    vm.panel = Panel.NONE
                    vm.recent = emptyList()
                    vm.count = 0
                    vm.lastId = 0
                    vm.lastManualId = 0
                    vm.notify("已恢复备份")
                }
            }
        }
    }
}
