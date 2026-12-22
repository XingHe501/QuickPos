package com.quickpos.app.data

import com.quickpos.app.data.db.Cart
import com.quickpos.app.data.db.Line
import com.quickpos.app.data.db.ManualItem
import com.quickpos.app.data.db.Product
import com.quickpos.app.data.db.Sale
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

// 事务内核对店员看到的购物车与手输/散货清单，按商品合计一次性记账。
fun Repository.checkout(expected: List<Cart>, expectedExtras: List<ManualItem> = emptyList()): Sale = tx {
    val rows = dao.basket()
    val extras = dao.manualBasket()
    require((rows.isNotEmpty() || extras.isNotEmpty()) && rows == expected && extras == expectedExtras) {
        "算账清单已变化或已结账，请核对当前商品"
    }
    val total = Math.addExact(rows.total(), extras.manualTotal())
    val totalQty = Math.addExact(rows.pieces(), extras.manualPieces())
    val now = System.currentTimeMillis()
    val number = stamp(now, "yyyyMMddHHmmss") + "-" + UUID.randomUUID().toString().replace("-", "").take(12).uppercase()
    val order = Sale(
        order_no = number,
        total_amount = total,
        discount_amount = 0L,
        payable_amount = total,
        received_amount = total,
        change_amount = 0L,
        total_quantity = totalQty,
        created_at = now
    )
    val id = dao.insert(order)
    rows.forEach { row ->
        dao.insert(
            Line(
                order_id = id,
                product_id = row.product_id,
                barcode = row.barcode,
                product_name = row.name,
                sale_price = row.sale_price,
                quantity = row.quantity,
                subtotal = row.subtotal(),
                discount = 0L,
                unit = row.unit,
                specification = row.specification
            )
        )
    }
    if (extras.isNotEmpty()) {
        val manualProductId = dao.lookup(MANUAL_BARCODE)?.id ?: dao.insert(
            Product(
                barcode = MANUAL_BARCODE,
                name = "手输/散货",
                sale_price = 0,
                unit = "项",
                deleted = true,
                created_at = now,
                updated_at = now
            )
        )
        extras.forEach { extra ->
            dao.insert(
                Line(
                    order_id = id,
                    product_id = manualProductId,
                    barcode = "",
                    product_name = extra.name,
                    sale_price = extra.unit_price,
                    quantity = extra.quantity,
                    subtotal = extra.subtotal(),
                    discount = 0L,
                    unit = "项",
                    specification = ""
                )
            )
        }
    }
    dao.clearLog()
    dao.empty()
    dao.emptyManual()
    order.copy(id = id)
}

fun LocalDate.startMs(): Long = atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
fun average(total: Long, n: Long) = if (n == 0L) 0L else total / n + if (total % n >= (n + 1) / 2) 1L else 0L
