package com.quickpos.app.data

import android.content.Context
import android.database.Cursor
import android.net.Uri
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import com.quickpos.app.data.db.StoreDb
import com.quickpos.app.scanner.MAX_SCAN_GAP_MS
import com.quickpos.app.scanner.MIN_SCAN_GAP_MS
import com.quickpos.app.sync.exportSyncJson
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.RandomAccessFile
import java.security.DigestInputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.concurrent.Callable

// Logical snapshots include committed WAL pages through SQLite itself. No DB file swap,
// no user-controlled SQL, and all restored rows go through the current constraints.
class StoreFiles(private val context: Context, private val repo: Repository) {
    private val resolver = context.contentResolver
    private val incoming = File(context.cacheDir, "checked.qsb")
    private val safety = File(context.noBackupFilesDir, "previous.qsb")
    private val tables = listOf(
        "categories",
        "products",
        "orders",
        "order_items",
        "cart_items",
        "pending_products",
        "settings",
        "scan_log",
        "quick_items",
        "manual_cart_items",
        "barcode_cache",
        "sync_tombstones"
    )
    private val signature = "QuickPOS/1"
    private val limit = 1024L * 1024 * 1024
    private val live get() = repo.db.openHelper.writableDatabase
    private fun output(uri: Uri) = requireNotNull(resolver.openOutputStream(uri, "wt")) { "无法写入所选文件" }
    private fun input(uri: Uri) = requireNotNull(resolver.openInputStream(uri)) { "无法读取所选文件" }

    fun export(uri: Uri, kind: String) {
        if (kind == "备份") {
            val file = File(context.cacheDir, "export.qsb")
            try {
                write(file)
                output(uri).use { out -> file.inputStream().use { it.copyTo(out) } }
                val digest = MessageDigest.getInstance("SHA-256")
                fun hash(stream: InputStream): ByteArray = stream.buffered().use { s ->
                    val bytes = ByteArray(65536)
                    while (true) {
                        val n = s.read(bytes)
                        if (n < 0) break
                        digest.update(bytes, 0, n)
                    }
                    digest.digest()
                }
                require(hash(file.inputStream()).contentEquals(hash(input(uri)))) { "备份写入校验失败，请换一个目录重试" }
                repo.settings { it.copy(lastBackup = System.currentTimeMillis()) }
            } finally {
                file.delete()
            }
        } else if (kind == "同步") {
            output(uri).bufferedWriter(Charsets.UTF_8).use { writer ->
                writer.write(exportSyncJson(repo))
            }
        } else {
            output(uri).bufferedWriter(Charsets.UTF_8).use { writer -> repo.exportCsv(writer, kind) }
        }
    }

    fun importPlan(uri: Uri) = input(uri).bufferedReader(Charsets.UTF_8).use { repo.planCsv(it) }

    fun importBarcodeCachePlan(uri: Uri) = input(uri).bufferedReader(Charsets.UTF_8).use { repo.planBarcodeCacheCsv(it) }

    fun readText(uri: Uri): String = input(uri).bufferedReader(Charsets.UTF_8).use { reader ->
        val sb = StringBuilder()
        val buf = CharArray(8192)
        while (true) {
            val n = reader.read(buf)
            if (n < 0) break
            require(sb.length + n <= 32 * 1024 * 1024) { "同步文件过大" }
            sb.append(buf, 0, n)
        }
        sb.toString()
    }

    internal fun write(file: File) = repo.tx {
        val sha = MessageDigest.getInstance("SHA-256")
        FileOutputStream(file).use { stream ->
            val digest = DigestOutputStream(stream.buffered(), sha)
            val out = DataOutputStream(digest)
            out.writeUTF(signature)
            for (table in tables) {
                out.writeUTF(table)
                live.query("SELECT * FROM $table").use { c ->
                    val keys = c.columnNames.sorted()
                    val idx = keys.map { c.getColumnIndexOrThrow(it) }
                    out.writeUTF(keys.joinToString(","))
                    while (c.moveToNext()) {
                        out.writeBoolean(true)
                        for (i in idx) when (c.getType(i)) {
                            Cursor.FIELD_TYPE_NULL -> out.writeByte(0)
                            Cursor.FIELD_TYPE_INTEGER -> {
                                out.writeByte(1)
                                out.writeLong(c.getLong(i))
                            }
                            Cursor.FIELD_TYPE_STRING -> {
                                out.writeByte(2)
                                out.writeUTF(c.getString(i))
                            }
                            else -> error("不支持的数据类型")
                        }
                    }
                    out.writeBoolean(false)
                }
                require(out.size().toLong() < limit - 32) { "备份超过 1 GB 限制" }
            }
            digest.on(false)
            out.write(sha.digest())
            out.flush()
            stream.fd.sync()
        }
    }

    fun prepare(uri: Uri?) {
        require(uri != null || safety.isFile) { "暂无恢复前副本" }
        (if (uri == null) safety.inputStream() else input(uri)).use { source ->
            incoming.outputStream().use { dest ->
                val buf = ByteArray(65536)
                var size = 0L
                while (true) {
                    val n = source.read(buf)
                    if (n < 0) break
                    size += n
                    require(size <= limit) { "备份文件超过 1 GB" }
                    dest.write(buf, 0, n)
                }
            }
        }
        verify(incoming)
    }

    fun prepareFromFile(sourceFile: File) {
        require(sourceFile.isFile && sourceFile.length() > 32) { "云端备份文件无效" }
        sourceFile.inputStream().use { source ->
            incoming.outputStream().use { dest ->
                val buf = ByteArray(65536)
                var size = 0L
                while (true) {
                    val n = source.read(buf)
                    if (n < 0) break
                    size += n
                    require(size <= limit) { "备份文件超过 1 GB" }
                    dest.write(buf, 0, n)
                }
            }
        }
        verify(incoming)
    }

    fun isDatabaseBlank(): Boolean = repo.tx {
        fun count(sql: String): Long = live.query(sql).use { if (it.moveToFirst()) it.getLong(0) else 0L }
        count("SELECT COUNT(*) FROM products WHERE barcode!='$MANUAL_BARCODE'") == 0L &&
            count("SELECT COUNT(*) FROM categories") == 0L &&
            count("SELECT COUNT(*) FROM orders") == 0L &&
            count("SELECT COUNT(*) FROM pending_products") == 0L &&
            count("SELECT COUNT(*) FROM cart_items") == 0L &&
            count("SELECT COUNT(*) FROM manual_cart_items") == 0L &&
            count("SELECT COUNT(*) FROM barcode_cache") == 0L &&
            count("SELECT COUNT(*) FROM sync_tombstones") == 0L &&
            count("SELECT COUNT(*) FROM quick_items WHERE updated_at>1") == 0L
    }

    fun writeSnapshotFile(target: File): String {
        write(target)
        return snapshotSha256Hex(target)
    }

    fun snapshotSha256Hex(file: File): String {
        val len = file.length()
        require(len >= 32L) { "备份文件不完整" }
        val tail = ByteArray(32)
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(len - 32L)
            raf.readFully(tail)
        }
        return tail.joinToString("") { "%02x".format(it) }
    }

    fun restoreIfBlankFromFile(sourceFile: File): Boolean {
        verify(sourceFile)
        return repo.tx {
            if (!isDatabaseBlank()) return@tx false
            load(sourceFile, live)
            repo.backfillPinyinIfNeeded()
            true
        }
    }

    fun tempCloudFile(name: String): File = File(context.cacheDir, name)

    internal fun verify(file: File) {
        val name = "pos-verify.db"
        val test = Room.databaseBuilder(context, StoreDb::class.java, name).build()
        try {
            test.runInTransaction(Callable { load(file, test.openHelper.writableDatabase) })
        } catch (e: Exception) {
            throw IllegalArgumentException("备份校验未通过，请选择完整的轻扫备份文件", e)
        } finally {
            test.close()
            context.deleteDatabase(name)
        }
    }

    fun restore() = repo.tx {
        require(incoming.isFile) { "请重新选择备份" }
        val temp = File(context.noBackupFilesDir, "previous.next")
        write(temp)
        verify(temp)
        require(temp.renameTo(safety)) { "无法保存还原前副本，已停止恢复" }
        load(incoming, live)
        repo.backfillPinyinIfNeeded()
        repo.dao.put(repo.prefs().copy(lastBackup = System.currentTimeMillis()))
        incoming.delete()
        Unit
    }

    internal fun load(file: File, db: SupportSQLiteDatabase) {
        val sha = MessageDigest.getInstance("SHA-256")
        val digest = DigestInputStream(file.inputStream().buffered(), sha)
        DataInputStream(digest).use { source ->
            require(source.readUTF() == signature)
            tables.reversed().forEach { db.execSQL("DELETE FROM $it") }
            for (table in tables) {
                require(source.readUTF() == table)
                val currentCols = db.query("SELECT * FROM $table LIMIT 0").use { it.columnNames.sorted() }
                val savedHeader = source.readUTF()
                require(savedHeader == currentCols.joinToString(","))
                val sql = "INSERT INTO $table (${currentCols.joinToString(",")}) VALUES (${currentCols.joinToString(",") { "?" }})"
                db.compileStatement(sql).use { statement ->
                    while (source.readBoolean()) {
                        var bindIdx = 1
                        for (i in currentCols.indices) {
                            when (source.readUnsignedByte()) {
                                0 -> statement.bindNull(bindIdx++)
                                1 -> statement.bindLong(bindIdx++, source.readLong())
                                2 -> statement.bindString(bindIdx++, source.readUTF())
                                else -> error("备份格式错误")
                            }
                        }
                        statement.executeInsert()
                    }
                }
            }
            digest.on(false)
            val expected = ByteArray(32)
            source.readFully(expected)
            require(source.read() == -1 && MessageDigest.isEqual(sha.digest(), expected)) { "文件校验失败" }
        }
        db.query("PRAGMA quick_check").use { require(it.moveToFirst() && it.getString(0) == "ok") }
        db.query("PRAGMA foreign_key_check").use { require(!it.moveToFirst()) }
        fun none(condition: String) {
            db.query("SELECT 1 FROM $condition LIMIT 1").use { require(!it.moveToFirst()) }
        }
        none("products WHERE typeof(barcode)!='text' OR length(barcode) NOT BETWEEN 1 AND 128 OR trim(name)='' OR sale_price NOT BETWEEN 0 AND $PRICE_LIMIT")
        none("settings WHERE id<>1 OR font NOT BETWEEN 80 AND 160 OR gap NOT BETWEEN $MIN_SCAN_GAP_MS AND $MAX_SCAN_GAP_MS OR cooldown NOT BETWEEN 0 AND 5000")
        none("cart_items c LEFT JOIN products p ON p.id=c.product_id WHERE p.id IS NULL OR c.quantity NOT BETWEEN 1 AND $QTY_LIMIT OR c.sale_price NOT BETWEEN 0 AND $PRICE_LIMIT")
        none("manual_cart_items WHERE trim(name)='' OR unit_price NOT BETWEEN 0 AND $PRICE_LIMIT OR quantity NOT BETWEEN 1 AND $QTY_LIMIT")
        none("quick_items WHERE trim(name)='' OR price NOT BETWEEN 0 AND $PRICE_LIMIT")
        none("pending_products WHERE length(barcode) NOT BETWEEN 1 AND 128 OR length(name)>120 OR length(price)>18")
        none("categories WHERE parent_id<0 OR trim(name)=''")
        none("categories c LEFT JOIN categories p ON c.parent_id=p.id WHERE c.parent_id>0 AND (p.id IS NULL OR p.parent_id<>0)")
        none("products p LEFT JOIN categories c ON p.category_id=c.id WHERE p.category_id IS NOT NULL AND c.id IS NULL")
        none("(SELECT COALESCE((SELECT SUM(sale_price*quantity) FROM cart_items),0)+COALESCE((SELECT SUM(unit_price*quantity) FROM manual_cart_items),0) AS gross) WHERE gross>999999999999999")
        none("orders o LEFT JOIN (SELECT order_id,SUM(subtotal) AS s,SUM(quantity) AS q,SUM(discount) AS d FROM order_items GROUP BY order_id) i ON i.order_id=o.id WHERE i.s IS NULL OR i.s<>o.total_amount OR i.d<>o.discount_amount OR i.q<>o.total_quantity OR o.payable_amount<>o.total_amount-o.discount_amount OR o.change_amount<>o.received_amount-o.payable_amount")
        none("order_items WHERE quantity NOT BETWEEN 1 AND $QTY_LIMIT OR subtotal<>quantity*sale_price OR discount NOT BETWEEN 0 AND subtotal")
        none("scan_log s LEFT JOIN cart_items c ON c.product_id=s.product_id WHERE c.product_id IS NULL")
        none("barcode_cache WHERE typeof(barcode)!='text' OR length(barcode) NOT BETWEEN 1 AND 128 OR trim(name)='' OR length(name)>120 OR length(specification)>100 OR length(note)>500")
        none("sync_tombstones WHERE kind NOT IN ('product','quick_item') OR length(`key`) NOT BETWEEN 1 AND 128")
    }
}
