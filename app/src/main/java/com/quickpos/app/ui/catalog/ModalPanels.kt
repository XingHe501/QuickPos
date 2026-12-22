package com.quickpos.app.ui.catalog

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.quickpos.app.Page
import com.quickpos.app.Panel
import com.quickpos.app.PosModel
import com.quickpos.app.data.change
import com.quickpos.app.data.changeManual
import com.quickpos.app.data.clear
import com.quickpos.app.ui.components.Field
import com.quickpos.app.ui.components.Heading
import com.quickpos.app.ui.components.MainButton
import com.quickpos.app.ui.components.Minor
import com.quickpos.app.ui.settings.FileConfirmation

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Panels(vm: PosModel) {
    val panel = vm.panel
    if (panel == Panel.NONE) return
    val state = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { !vm.busy || it != SheetValue.Hidden }
    )
    ModalBottomSheet(onDismissRequest = { vm.close() }, sheetState = state) {
        Column(Modifier.fillMaxWidth().imePadding().padding(start = 18.dp, end = 18.dp, bottom = 16.dp)) {
            if (vm.error) Text(vm.note, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(bottom = 8.dp))
            if (vm.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            key(panel) {
                when (panel) {
                    Panel.EDIT, Panel.QUICK -> Editor(vm)
                    Panel.SEARCH -> Box(Modifier.weight(1f, fill = false).heightIn(max = 580.dp)) { Catalog(vm, true) }
                    Panel.MANUAL, Panel.QUANTITY, Panel.MANUAL_QTY -> {
                        val qty = vm.quantityItem
                        val manualQty = vm.manualQtyItem
                        val manual = panel == Panel.MANUAL
                        var text by rememberSaveable {
                            mutableStateOf(
                                when (panel) {
                                    Panel.QUANTITY -> qty?.quantity?.toString().orEmpty()
                                    Panel.MANUAL_QTY -> manualQty?.quantity?.toString().orEmpty()
                                    else -> ""
                                }
                            )
                        }
                        Field(
                            text,
                            if (manual) "商品条码" else "购买数量（0 移除）",
                            keyboard = if (manual) KeyboardType.Ascii else KeyboardType.Number
                        ) { text = it }
                        Spacer(Modifier.height(12.dp))
                        MainButton("确认", !vm.busy) {
                            val n = text.toLongOrNull()
                            if (manual) vm.read(text)
                            else if (n == null) vm.notify("请填写整数", true)
                            else if (panel == Panel.QUANTITY && qty != null) vm.task({ vm.repo.change(qty.product_id, setTo = n) }) { vm.panel = Panel.NONE }
                            else if (panel == Panel.MANUAL_QTY && manualQty != null) vm.task({ vm.repo.changeManual(manualQty.id, setTo = n) }) { vm.panel = Panel.NONE }
                        }
                    }
                    Panel.DELETE, Panel.CLEAR -> {
                        val clear = panel == Panel.CLEAR
                        Heading(if (clear) "确认清空当前算账清单？" else "删除 ${vm.selected.name}？")
                        Text(
                            if (clear) "将清空扫码商品及手输金额，清空后无法撤销。"
                            else "仅从当前商品列表中移除，保留历史销售记录及条码信息缓存。",
                            Modifier.padding(vertical = 12.dp)
                        )
                        MainButton(if (clear) "确认清空" else "确认删除", !vm.busy) {
                            if (clear) {
                                vm.task({ vm.repo.clear() }) {
                                    vm.calcInput = ""
                                    vm.panel = Panel.NONE
                                    vm.notify("操作完成")
                                }
                            } else {
                                vm.deleteSelectedProduct()
                            }
                        }
                    }
                    Panel.BATCH_DELETE -> {
                        val plan = vm.batchDeletePreview
                        if (plan != null) {
                            val scheme = MaterialTheme.colorScheme
                            Heading("确认批量删除 ${plan.deletable.size} 种商品？")
                            Text(
                                "仅从当前商品列表中移除，保留历史销售记录及条码信息缓存。",
                                modifier = Modifier.padding(top = 10.dp, bottom = 6.dp)
                            )
                            val previewNames = plan.deletable.take(4).joinToString("、") { it.name }
                            val previewText = if (plan.deletable.size > 4) {
                                "包含：$previewNames 等 ${plan.deletable.size} 种商品"
                            } else {
                                "包含：$previewNames"
                            }
                            Minor(previewText, Modifier.padding(bottom = 8.dp))
                            if (plan.inCartSkipped.isNotEmpty()) {
                                val skippedNames = plan.inCartSkipped.take(3).joinToString("、") { it.name }
                                val skippedSuffix = if (plan.inCartSkipped.size > 3) " 等" else ""
                                Surface(
                                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                                    shape = RoundedCornerShape(10.dp),
                                    color = scheme.errorContainer.copy(alpha = 0.5f)
                                ) {
                                    Text(
                                        "其中 ${plan.inCartSkipped.size} 种仍在算账清单中，将跳过不删：$skippedNames$skippedSuffix",
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = scheme.onErrorContainer
                                    )
                                }
                            } else {
                                Spacer(Modifier.height(6.dp))
                            }
                            Button(
                                onClick = { vm.confirmBatchDelete() },
                                enabled = !vm.busy,
                                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = scheme.error,
                                    contentColor = scheme.onError
                                )
                            ) {
                                Text("确认删除（${plan.deletable.size} 种）", fontSize = 17.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    Panel.IMPORT, Panel.CACHE_IMPORT, Panel.RESTORE, Panel.SYNC_IMPORT -> FileConfirmation(vm)
                    Panel.NONE -> Unit
                }
            }
            if (panel != Panel.SEARCH) {
                TextButton(onClick = { vm.close() }, modifier = Modifier.fillMaxWidth(), enabled = !vm.busy) {
                    Text(if (panel == Panel.QUICK || (panel == Panel.EDIT && vm.page == Page.ENTRY)) "跳过" else "取消")
                }
            }
        }
    }
}
