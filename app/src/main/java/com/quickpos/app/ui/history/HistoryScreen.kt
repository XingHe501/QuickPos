package com.quickpos.app.ui.history

import android.app.DatePickerDialog
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.quickpos.app.PosModel
import com.quickpos.app.data.average
import com.quickpos.app.data.db.Sale
import com.quickpos.app.data.db.Summary
import com.quickpos.app.data.money
import com.quickpos.app.data.stamp
import com.quickpos.app.data.startMs
import com.quickpos.app.ui.components.Action
import com.quickpos.app.ui.components.Empty
import com.quickpos.app.ui.components.Heading
import com.quickpos.app.ui.components.Minor
import com.quickpos.app.ui.components.Pager
import com.quickpos.app.ui.components.PairRow
import com.quickpos.app.ui.components.WrapRow
import java.time.LocalDate

@Composable
private fun DateControl(label: String, date: LocalDate, onSelect: (LocalDate) -> Unit) {
    val context = LocalContext.current
    Action("$label $date") {
        DatePickerDialog(
            context,
            { _, year, month, d -> onSelect(LocalDate.of(year, month + 1, d)) },
            date.year,
            date.monthValue - 1,
            date.dayOfMonth
        ).show()
    }
}

@Composable
fun History(vm: PosModel) {
    var option by rememberSaveable { mutableIntStateOf(0) }
    val today = LocalDate.now()
    var first by rememberSaveable { mutableStateOf(today.toString()) }
    var last by rememberSaveable { mutableStateOf(today.toString()) }
    val start = when (option) {
        1 -> today.minusDays(1)
        2 -> today.minusDays(6)
        3 -> today.withDayOfMonth(1)
        4 -> LocalDate.parse(first)
        else -> today
    }
    val end = when (option) {
        1 -> start
        4 -> LocalDate.parse(last)
        else -> today
    }
    var selected by remember { mutableStateOf<Sale?>(null) }
    val exportSales = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) {
            vm.task({ vm.files.export(uri, "销售") }) { vm.notify("已导出销售明细") }
        }
    }
    fun triggerExportSales() {
        if (vm.busy) return
        val time = stamp(System.currentTimeMillis(), "yyyyMMdd-HHmmss")
        runCatching { exportSales.launch("轻扫-销售-$time.csv") }.onFailure { vm.notify("无法打开系统文件选择器", true) }
    }

    WrapRow {
        listOf("今日", "昨日", "近 7 天", "本月", "自定义").forEachIndexed { i, title ->
            FilterChip(selected = option == i, onClick = { option = i }, label = { Text(title) })
        }
    }
    if (option == 4) {
        WrapRow {
            DateControl("从", start) { first = it.toString() }
            DateControl("至", end) { last = it.toString() }
        }
    }
    if (end < start) {
        Empty("结束日期不能早于开始日期")
        return
    }
    key(start, end) {
        val from = start.startMs()
        val until = end.plusDays(1).startMs()
        var page by remember { mutableIntStateOf(0) }
        val dao = vm.dao
        val summary by remember { dao.summary(from, until) }.collectAsState(initial = Summary(0, 0, 0))
        val best by remember { dao.best(from, until) }.collectAsState(initial = emptyList())
        val orders by remember(page) { dao.orders(from, until, page * 60) }.collectAsState(initial = emptyList())
        var showRanking by rememberSaveable { mutableStateOf(false) }

        LazyColumn(
            Modifier.widthIn(max = 820.dp).fillMaxSize(),
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp)
        ) {
            item {
                Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.large) {
                    Column(Modifier.fillMaxWidth().padding(18.dp)) {
                        Text("销售额")
                        Text(money(summary.amount), fontWeight = FontWeight.Bold, fontSize = 32.sp)
                        Text("${summary.countOrders} 单   /   ${summary.pieces} 件   /   客单 ${money(average(summary.amount, summary.countOrders))}")
                        Spacer(Modifier.height(4.dp))
                        TextButton(onClick = { showRanking = !showRanking }) { Text(if (showRanking) "收起销量排行" else "查看销量排行") }
                        if (showRanking) {
                            HorizontalDivider()
                            Heading("销量前十")
                            best.forEachIndexed { index, r -> PairRow("${index + 1}. ${r.name}", "${r.quantity} 件") }
                        }
                    }
                }
            }
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Heading("订单明细", Modifier.weight(1f))
                    Action("导出销售明细") { triggerExportSales() }
                }
            }
            if (orders.isEmpty()) item { Minor("该时段暂无订单") }
            items(orders, key = { it.id }) { o ->
                Surface(Modifier.fillMaxWidth().clickable { selected = o }, shape = MaterialTheme.shapes.medium) {
                    Column(Modifier.padding(13.dp)) {
                        PairRow(stamp(o.created_at, "MM-dd HH:mm:ss"), money(o.payable_amount))
                        Minor("${o.order_no} · ${o.total_quantity} 件")
                    }
                }
            }
            item { Pager(page, (page + 1) * 60 < summary.countOrders) { page = it } }
        }
    }
    selected?.let { sale ->
        val lines by remember(sale.id) { vm.dao.lines(sale.id) }.collectAsState(initial = emptyList())
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text("订单详情") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Minor(sale.order_no)
                    Minor(stamp(sale.created_at))
                    lines.forEach {
                        PairRow("${it.product_name} ${it.specification}\n${money(it.sale_price)} × ${it.quantity}${it.unit}", money(it.subtotal))
                        Minor(it.barcode)
                    }
                    HorizontalDivider()
                    PairRow("总价", money(sale.total_amount))
                }
            },
            confirmButton = { TextButton(onClick = { selected = null }) { Text("关闭") } }
        )
    }
}
