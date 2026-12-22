package com.quickpos.app.data.db

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "products",
    indices = [
        Index(value = ["barcode"], unique = true),
        Index("deleted", "name"),
        Index("deleted", "sale_price"),
        Index("deleted", "created_at"),
        Index("category_id")
    ]
)
data class Product(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val barcode: String = "",
    val name: String = "",
    val sale_price: Long = 0,
    val category_id: Long? = null,
    val specification: String = "",
    val unit: String = "件",
    val remark: String = "",
    val deleted: Boolean = false,
    val created_at: Long = 0,
    val updated_at: Long = 0,
    @ColumnInfo(defaultValue = "") val pinyin_full: String = "",
    @ColumnInfo(defaultValue = "") val pinyin_abbr: String = ""
)

@Entity(
    tableName = "categories",
    indices = [
        Index(value = ["parent_id", "name"], unique = true),
        Index("parent_id")
    ]
)
data class Category(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val sort_order: Int = 0,
    @ColumnInfo(defaultValue = "0") val parent_id: Long = 0
)

@Entity(
    tableName = "cart_items",
    indices = [Index(value = ["barcode"], unique = true)]
)
data class Cart(
    @PrimaryKey val product_id: Long,
    val barcode: String,
    val name: String,
    val specification: String,
    val unit: String,
    val sale_price: Long,
    val quantity: Long,
    val touched: Long
) {
    fun subtotal() = Math.multiplyExact(sale_price, quantity)
}

@Entity(
    tableName = "orders",
    indices = [
        Index(value = ["order_no"], unique = true),
        Index("created_at")
    ]
)
data class Sale(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val order_no: String,
    val total_amount: Long,
    val discount_amount: Long,
    val payable_amount: Long,
    val received_amount: Long,
    val change_amount: Long,
    val total_quantity: Long,
    val status: String = "已完成",
    val created_at: Long
)

@Entity(
    tableName = "order_items",
    indices = [Index("order_id"), Index("product_id")],
    foreignKeys = [
        ForeignKey(entity = Sale::class, parentColumns = ["id"], childColumns = ["order_id"]),
        ForeignKey(entity = Product::class, parentColumns = ["id"], childColumns = ["product_id"])
    ]
)
data class Line(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val order_id: Long,
    val product_id: Long,
    val barcode: String,
    val product_name: String,
    val sale_price: Long,
    val quantity: Long,
    val subtotal: Long,
    val discount: Long,
    val unit: String,
    val specification: String
)

@Entity(tableName = "pending_products")
data class Pending(
    @PrimaryKey val barcode: String,
    val name: String = "",
    val price: String = "",
    val created_at: Long = System.currentTimeMillis()
)

@Entity(tableName = "settings")
data class Prefs(
    @PrimaryKey val id: Int = 1,
    val shop: String = "轻扫收银",
    val sound: Boolean = true,
    val vibrate: Boolean = true,
    val continuous: Boolean = true,
    @ColumnInfo(defaultValue = "200") val gap: Long = 200,
    val torch: Boolean = false,
    val defaultUnit: String = "件",
    val lastUnit: String = "",
    val lastCategory: Long? = null,
    val font: Int = 100,
    val lastBackup: Long = 0,
    @ColumnInfo(defaultValue = "0") val theme: Int = 0,
    @ColumnInfo(defaultValue = "0") val cooldown: Long = 0,
    @ColumnInfo(defaultValue = "0") val hidScanner: Boolean = false,
    @ColumnInfo(defaultValue = "0") val quickSeeded: Boolean = false,
    @ColumnInfo(defaultValue = "0") val posQuickEntry: Boolean = false
)

@Entity(
    tableName = "scan_log",
    indices = [Index("product_id")]
)
data class Scanned(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val product_id: Long
)

@Entity(
    tableName = "quick_items",
    indices = [Index("sort_order")]
)
data class QuickItem(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val price: Long,
    val sort_order: Int = 0,
    val updated_at: Long = 0
)

@Entity(
    tableName = "manual_cart_items",
    indices = [Index("touched")]
)
data class ManualItem(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val unit_price: Long,
    val quantity: Long,
    val quick_item_id: Long? = null,
    val touched: Long = 0
) {
    fun subtotal() = Math.multiplyExact(unit_price, quantity)
}

@Entity(
    tableName = "barcode_cache",
    indices = [Index("updated_at")]
)
data class BarcodeCache(
    @PrimaryKey val barcode: String,
    val name: String = "",
    val specification: String = "",
    val brand: String = "",
    val firm: String = "",
    val category: String = "",
    val note: String = "",
    val source: String = "",
    val updated_at: Long = 0
)

@Entity(
    tableName = "sync_tombstones",
    primaryKeys = ["kind", "key"],
    indices = [Index("deleted_at")]
)
data class SyncTombstone(
    val kind: String,
    val key: String,
    val deleted_at: Long
)

const val TOMBSTONE_PRODUCT = "product"
const val TOMBSTONE_QUICK_ITEM = "quick_item"

data class Summary(val amount: Long, val pieces: Long, val countOrders: Long)
data class Bestseller(val name: String, val quantity: Long)
data class QueueRow(@Embedded val draft: Pending, val existingName: String?, val existingPrice: Long?)
