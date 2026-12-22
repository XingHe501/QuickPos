package com.quickpos.app.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RawQuery
import androidx.room.Update
import androidx.room.Upsert
import androidx.sqlite.db.SupportSQLiteQuery
import kotlinx.coroutines.flow.Flow

@Dao
interface StoreDao {
    @Query("SELECT * FROM products WHERE barcode=:code")
    fun lookup(code: String): Product?

    @Query("SELECT * FROM products WHERE id=:id")
    fun byId(id: Long): Product?

    @Query("SELECT * FROM products WHERE id IN (:ids) AND deleted=0")
    fun activeProductsByIdsChunk(ids: List<Long>): List<Product>

    @Query("SELECT * FROM products WHERE deleted=0 ORDER BY id")
    fun allActiveProducts(): List<Product>

    @Query("SELECT * FROM products WHERE deleted=1 ORDER BY id")
    fun allDeletedProducts(): List<Product>

    @Query("UPDATE products SET updated_at=MAX(updated_at+1,:ts) WHERE category_id=:id AND deleted=0")
    fun touchCategoryProducts(id: Long, ts: Long)

    @Query("UPDATE products SET updated_at=MAX(updated_at+1,:ts) WHERE deleted=0 AND (category_id=:id OR category_id IN (SELECT id FROM categories WHERE parent_id=:id))")
    fun touchCategoryTreeProducts(id: Long, ts: Long)

    @Query("SELECT * FROM products WHERE deleted=0 AND (category_id=:id OR category_id IN (SELECT id FROM categories WHERE parent_id=:id))")
    fun productsInCategoryTree(id: Long): List<Product>

    @Query("SELECT * FROM products WHERE deleted=0 AND pinyin_full='' AND trim(name)!=''")
    fun productsMissingPinyin(): List<Product>

    @Query("UPDATE products SET pinyin_full=:full, pinyin_abbr=:abbr WHERE id=:id")
    fun updatePinyin(id: Long, full: String, abbr: String)

    @Insert
    fun insert(p: Product): Long

    @Update
    fun update(p: Product): Int

    @Update
    fun updateProducts(products: List<Product>): Int

    @Query("SELECT COUNT(*) FROM products WHERE deleted=0")
    fun count(): Flow<Int>

    @RawQuery(observedEntities = [Product::class, Category::class])
    fun catalog(query: SupportSQLiteQuery): Flow<List<Product>>

    @RawQuery(observedEntities = [Product::class, Category::class])
    fun catalogCount(query: SupportSQLiteQuery): Flow<Int>

    @RawQuery
    fun matchingProductIds(query: SupportSQLiteQuery): List<Long>

    @Query("SELECT * FROM categories ORDER BY parent_id,sort_order,id")
    fun categories(): Flow<List<Category>>

    @Query("SELECT * FROM categories ORDER BY parent_id,sort_order,id")
    fun allCategories(): List<Category>

    @Query("SELECT * FROM categories WHERE name=:name ORDER BY parent_id ASC,id ASC LIMIT 1")
    fun category(name: String): Category?

    @Query("SELECT * FROM categories WHERE parent_id=:parentId AND name=:name LIMIT 1")
    fun categoryByParentAndName(parentId: Long, name: String): Category?

    @Query("SELECT * FROM categories WHERE parent_id=:parentId ORDER BY sort_order,id")
    fun subCategories(parentId: Long): List<Category>

    @Query("SELECT * FROM categories WHERE id=:id")
    fun categoryAt(id: Long): Category?

    @Insert
    fun insert(c: Category): Long

    @Update
    fun update(c: Category)

    @Query("UPDATE products SET category_id=NULL WHERE category_id=:id")
    fun uncategorize(id: Long)

    @Query("UPDATE products SET category_id=NULL WHERE category_id=:id OR category_id IN (SELECT id FROM categories WHERE parent_id=:id)")
    fun uncategorizeTree(id: Long)

    @Query("DELETE FROM categories WHERE parent_id=:parentId")
    fun removeSubCategories(parentId: Long)

    @Delete
    fun remove(c: Category)

    @Query("SELECT * FROM cart_items ORDER BY touched DESC,product_id")
    fun cart(): Flow<List<Cart>>

    @Query("SELECT * FROM cart_items ORDER BY touched DESC,product_id")
    fun basket(): List<Cart>

    @Query("SELECT * FROM cart_items WHERE product_id=:id")
    fun cartRow(id: Long): Cart?

    @Upsert
    fun put(row: Cart)

    @Query("DELETE FROM cart_items WHERE product_id=:id")
    fun drop(id: Long)

    @Query("DELETE FROM cart_items")
    fun empty()

    @Query("SELECT * FROM manual_cart_items ORDER BY touched DESC,id DESC")
    fun manualCart(): Flow<List<ManualItem>>

    @Query("SELECT * FROM manual_cart_items ORDER BY touched DESC,id DESC")
    fun manualBasket(): List<ManualItem>

    @Query("SELECT * FROM manual_cart_items WHERE id=:id")
    fun manualRow(id: Long): ManualItem?

    @Query("SELECT * FROM manual_cart_items WHERE name=:name AND unit_price=:price AND ((:quickId IS NULL AND quick_item_id IS NULL) OR quick_item_id=:quickId) LIMIT 1")
    fun findManualMatch(name: String, price: Long, quickId: Long?): ManualItem?

    @Query("SELECT * FROM manual_cart_items ORDER BY touched DESC,id DESC LIMIT 1")
    fun latestManual(): ManualItem?

    @Upsert
    fun putManual(row: ManualItem): Long

    @Query("DELETE FROM manual_cart_items WHERE id=:id")
    fun dropManual(id: Long)

    @Query("DELETE FROM manual_cart_items")
    fun emptyManual()

    @Query("SELECT * FROM quick_items ORDER BY sort_order,id")
    fun quickItems(): Flow<List<QuickItem>>

    @Query("SELECT * FROM quick_items ORDER BY sort_order,id")
    fun quickItemList(): List<QuickItem>

    @Query("SELECT * FROM quick_items WHERE id=:id")
    fun quickItemById(id: Long): QuickItem?

    @Query("SELECT * FROM quick_items WHERE name=:name LIMIT 1")
    fun quickItemByName(name: String): QuickItem?

    @Insert
    fun insertQuickItem(item: QuickItem): Long

    @Update
    fun updateQuickItem(item: QuickItem): Int

    @Delete
    fun deleteQuickItem(item: QuickItem)

    @Insert
    fun record(s: Scanned)

    @Query("SELECT * FROM scan_log ORDER BY id DESC LIMIT 1")
    fun latest(): Scanned?

    @Query("DELETE FROM scan_log WHERE id IN (SELECT id FROM scan_log WHERE product_id=:id ORDER BY id DESC LIMIT :n)")
    fun unlog(id: Long, n: Long)

    @Query("DELETE FROM scan_log")
    fun clearLog()

    @Insert
    fun insert(o: Sale): Long

    @Insert
    fun insert(line: Line)

    @Query("SELECT * FROM settings WHERE id=1")
    fun prefs(): Prefs?

    @Query("SELECT * FROM settings WHERE id=1")
    fun observePrefs(): Flow<Prefs?>

    @Upsert
    fun put(p: Prefs)

    @Query("SELECT p.*,x.name AS existingName,x.sale_price AS existingPrice FROM pending_products p LEFT JOIN products x ON x.barcode=p.barcode AND x.deleted=0 ORDER BY p.created_at DESC,p.barcode")
    fun queue(): Flow<List<QueueRow>>

    @Query("SELECT * FROM pending_products ORDER BY created_at")
    fun pending(): List<Pending>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun enqueue(row: Pending): Long

    @Update
    fun edit(row: Pending)

    @Query("DELETE FROM pending_products WHERE barcode=:code")
    fun dequeue(code: String)

    @Query("SELECT * FROM orders WHERE created_at>=:from AND created_at<:until ORDER BY created_at DESC,id DESC LIMIT 60 OFFSET :offset")
    fun orders(from: Long, until: Long, offset: Int): Flow<List<Sale>>

    @Query("SELECT * FROM order_items WHERE order_id=:id ORDER BY id")
    fun lines(id: Long): Flow<List<Line>>

    @Query("SELECT COALESCE(SUM(payable_amount),0) AS amount,COALESCE(SUM(total_quantity),0) AS pieces,COUNT(*) AS countOrders FROM orders WHERE created_at>=:from AND created_at<:until")
    fun summary(from: Long, until: Long): Flow<Summary>

    @Query("SELECT MAX(i.product_name) AS name,SUM(i.quantity) AS quantity FROM order_items i JOIN orders o ON o.id=i.order_id WHERE o.created_at>=:from AND o.created_at<:until GROUP BY i.product_id ORDER BY quantity DESC LIMIT 10")
    fun best(from: Long, until: Long): Flow<List<Bestseller>>

    @Query("SELECT * FROM barcode_cache WHERE barcode=:code")
    fun barcodeCache(code: String): BarcodeCache?

    @Query("SELECT * FROM barcode_cache ORDER BY barcode")
    fun allBarcodeCache(): List<BarcodeCache>

    @Query("SELECT COUNT(*) FROM barcode_cache")
    fun barcodeCacheCount(): Flow<Int>

    @Upsert
    fun putBarcodeCache(row: BarcodeCache)

    @Query("SELECT * FROM sync_tombstones WHERE kind=:kind AND `key`=:key")
    fun tombstone(kind: String, key: String): SyncTombstone?

    @Query("SELECT * FROM sync_tombstones WHERE kind=:kind AND `key` IN (:keys)")
    fun tombstonesByKeysChunk(kind: String, keys: List<String>): List<SyncTombstone>

    @Query("SELECT * FROM sync_tombstones WHERE kind=:kind ORDER BY `key`")
    fun tombstones(kind: String): List<SyncTombstone>

    @Upsert
    fun putTombstone(row: SyncTombstone)

    @Upsert
    fun putTombstones(rows: List<SyncTombstone>)

    @Query("DELETE FROM sync_tombstones WHERE kind=:kind AND `key`=:key")
    fun removeTombstone(kind: String, key: String)
}
