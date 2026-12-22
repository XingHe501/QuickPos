package com.quickpos.app.data

import com.quickpos.app.data.db.BarcodeCache
import com.quickpos.app.data.db.Category
import com.quickpos.app.data.db.Product
import java.io.PushbackReader
import java.io.Reader
import java.io.Writer

val columns = listOf("条码", "名称", "售价", "大分类", "小分类", "规格", "单位", "备注")
val legacyCostTwoLevelColumns = listOf("条码", "名称", "售价", "进价", "大分类", "小分类", "规格", "单位", "备注")
val legacyTwoLevelColumns = listOf("条码", "名称", "售价", "进价", "大分类", "小分类", "规格", "单位", "库存", "预警数量", "备注", "上架")
val legacyColumns = listOf("条码", "名称", "售价", "进价", "分类", "规格", "单位", "库存", "预警数量", "备注", "上架")
val barcodeCacheColumns = listOf("条码", "名称", "规格", "品牌", "厂商", "分类", "备注")

data class Candidate(val product: Product, val majorCategory: String, val subCategory: String = "")
data class ImportPlan(val rows: List<Candidate>, val newCount: Int, val updates: Int, val skipped: Int, val errors: Int, val reasons: List<String>)
data class BarcodeCacheImportPlan(val rows: List<BarcodeCache>, val newCount: Int, val updates: Int, val skipped: Int, val errors: Int, val reasons: List<String>)

internal fun csvRecords(reader: Reader) = sequence<List<String>> {
    val input = PushbackReader(reader, 1)
    var row = mutableListOf<String>()
    val field = StringBuilder()
    var quoted = false
    var closed = false
    var first = true
    fun appendCell() {
        require(row.size < 32) { "列数过多，请使用标准模板" }
        row.add(field.toString())
        field.setLength(0)
        closed = false
    }
    while (true) {
        val n = input.read()
        if (n < 0) break
        val ch = n.toChar()
        if (first) {
            first = false
            if (ch == '\uFEFF') continue
        }
        require(field.length < 4096) { "单个字段过长" }
        if (quoted) {
            if (ch == '"') {
                val next = input.read()
                if (next == 34) field.append('"') else {
                    quoted = false
                    closed = true
                    if (next >= 0) input.unread(next)
                }
            } else {
                field.append(ch)
            }
        } else when (ch) {
            ',' -> appendCell()
            '\n', '\r' -> {
                if (ch == '\r') {
                    val next = input.read()
                    if (next >= 0 && next != 10) input.unread(next)
                }
                appendCell()
                yield(row)
                row = mutableListOf()
            }
            '"' -> {
                require(!closed && field.isEmpty()) { "CSV 引号位置错误" }
                quoted = true
            }
            else -> {
                require(!closed) { "CSV 引号后有多余字符" }
                field.append(ch)
            }
        }
    }
    require(!quoted) { "CSV 引号未闭合" }
    if (field.isNotEmpty() || row.isNotEmpty() || closed) {
        appendCell()
        yield(row)
    }
}

private fun safeCell(s: String): String =
    if (s.startsWith("'") || s.trimStart().firstOrNull()?.let { it in "=+-@" } == true) "'$s" else s

private fun unescape(s: String): String =
    if (s.startsWith("'") && safeCell(s.drop(1)) == s) s.drop(1) else s

internal fun Writer.record(row: List<String>) {
    write(row.joinToString(",") { "\"" + safeCell(it).replace("\"", "\"\"") + "\"" } + "\r\n")
}

fun Repository.exportCsv(out: Writer, kind: String) {
    out.write("\uFEFF")
    if (kind == "条码缓存模板" || kind == "条码缓存") {
        out.record(barcodeCacheColumns)
        if (kind == "条码缓存模板") return
        db.openHelper.readableDatabase.query("SELECT barcode,name,specification,brand,firm,category,note FROM barcode_cache ORDER BY barcode").use { c ->
            while (c.moveToNext()) out.record((0 until c.columnCount).map { i -> if (c.isNull(i)) "" else c.getString(i) })
        }
        return
    }
    val sales = kind == "销售"
    out.record(
        if (sales) listOf("订单号", "时间", "条码", "商品名称", "规格", "单位", "单价", "数量", "小计", "分摊优惠", "折后小计", "订单应收", "订单实收", "找零")
        else columns
    )
    if (kind == "模板") return
    val sql = if (sales) {
        "SELECT o.order_no,o.created_at,i.barcode,i.product_name,i.specification,i.unit,i.sale_price,i.quantity,i.subtotal,i.discount,i.subtotal-i.discount,o.payable_amount,o.received_amount,o.change_amount FROM orders o JOIN order_items i ON i.order_id=o.id ORDER BY o.id,i.id"
    } else {
        "SELECT p.barcode,p.name,p.sale_price,CASE WHEN c.parent_id>0 THEN COALESCE(pc.name,'') ELSE COALESCE(c.name,'') END,CASE WHEN c.parent_id>0 THEN COALESCE(c.name,'') ELSE '' END,p.specification,p.unit,p.remark FROM products p LEFT JOIN categories c ON p.category_id=c.id LEFT JOIN categories pc ON c.parent_id=pc.id WHERE p.deleted=0 ORDER BY p.id"
    }
    val amounts = if (sales) setOf(6, 8, 9, 10, 11, 12, 13) else setOf(2)
    db.openHelper.readableDatabase.query(sql).use { c ->
        while (c.moveToNext()) out.record(
            (0 until c.columnCount).map { i ->
                when {
                    c.isNull(i) -> ""
                    sales && i == 1 -> stamp(c.getLong(i))
                    i in amounts -> decimal(c.getLong(i))
                    else -> c.getString(i)
                }
            }
        )
    }
}

internal fun planCsv(
    reader: Reader,
    defaultUnit: String,
    lookupProduct: (String) -> Product?,
    allCategories: List<Category>
): ImportPlan {
    val entries = csvRecords(reader).iterator()
    val header = if (entries.hasNext()) entries.next().map { it.trim() } else emptyList()
    val isLegacySingle = header == legacyColumns
    val isLegacyTwoLevel = header == legacyTwoLevelColumns
    val isLegacyCostTwoLevel = header == legacyCostTwoLevelColumns
    require(header == columns || isLegacyCostTwoLevel || isLegacyTwoLevel || isLegacySingle) { "请使用标准模板，保留全部列名及顺序" }
    val activeCols = when {
        isLegacySingle -> legacyColumns
        isLegacyTwoLevel -> legacyTwoLevelColumns
        isLegacyCostTwoLevel -> legacyCostTwoLevelColumns
        else -> columns
    }
    val catMap = allCategories.associateBy { it.id }
    val majorByName = allCategories.filter { it.parent_id == 0L }.associateBy { it.name }
    val subByParentAndName = allCategories.filter { it.parent_id > 0L }.associateBy { it.parent_id to it.name }
    val firstSubByName = allCategories.filter { it.parent_id > 0L }.groupBy { it.name }.mapValues { it.value.first() }
    var added = 0
    var updates = 0
    var skipped = 0
    var errors = 0
    var line = 1
    val reasons = mutableListOf<String>()
    val candidates = mutableListOf<Candidate>()
    val seen = hashSetOf<String>()
    for (raw in entries) {
        line++
        require(line <= 100001) { "单次最多导入 10 万行，请分批导入" }
        if (raw.all { it.isBlank() }) {
            skipped++
            continue
        }
        try {
            require(raw.size == activeCols.size) { "列数不符" }
            val f = raw.map { unescape(it).trim() }
            val code = f[0]
            val old = lookupProduct(code)?.takeUnless { it.deleted }
            val p = old ?: Product(barcode = code, unit = defaultUnit)
            fun amount(i: Int) = requireNotNull(cents(f[i])) { "${activeCols[i]}无效" }
            val majorCat: String
            val subCat: String
            val specIdx: Int
            val remarkIdx: Int
            if (isLegacySingle) {
                val rawCat = f[4]
                require(rawCat.length <= 40) { "分类名称过长" }
                if (rawCat.isBlank()) {
                    majorCat = ""
                    subCat = ""
                } else if (majorByName.containsKey(rawCat)) {
                    majorCat = rawCat
                    subCat = ""
                } else {
                    val existingSub = firstSubByName[rawCat]
                    val parentName = existingSub?.let { catMap[it.parent_id]?.name }.orEmpty()
                    if (existingSub != null && parentName.isNotEmpty()) {
                        majorCat = parentName
                        subCat = existingSub.name
                    } else {
                        majorCat = rawCat
                        subCat = ""
                    }
                }
                specIdx = 5
                remarkIdx = 9
            } else if (header == columns) {
                majorCat = f[3]
                subCat = f[4]
                require(majorCat.length <= 40) { "大分类名称过长" }
                require(subCat.length <= 40) { "小分类名称过长" }
                require(subCat.isBlank() || majorCat.isNotBlank()) { "填写小分类时请同时填写大分类" }
                specIdx = 5
                remarkIdx = 7
            } else {
                majorCat = f[4]
                subCat = f[5]
                require(majorCat.length <= 40) { "大分类名称过长" }
                require(subCat.length <= 40) { "小分类名称过长" }
                require(subCat.isBlank() || majorCat.isNotBlank()) { "填写小分类时请同时填写大分类" }
                specIdx = 6
                remarkIdx = if (isLegacyTwoLevel) 10 else 8
            }
            val resolvedCatId = when {
                majorCat.isBlank() -> null
                subCat.isBlank() -> majorByName[majorCat]?.id
                else -> majorByName[majorCat]?.let { parent -> subByParentAndName[parent.id to subCat]?.id }
            }
            val item = p.copy(
                name = f[1],
                sale_price = amount(2),
                category_id = resolvedCatId,
                specification = f[specIdx],
                unit = f[specIdx + 1].ifBlank { p.unit },
                remark = f[remarkIdx]
            )
            validate(item)
            val unchanged = old != null &&
                old.name == item.name &&
                old.sale_price == item.sale_price &&
                old.specification == item.specification &&
                old.unit == item.unit &&
                old.remark == item.remark &&
                categoryPath(old.category_id, catMap) == (majorCat to subCat)
            if (!seen.add(code) || unchanged) {
                skipped++
                continue
            }
            if (old == null) added++ else updates++
            candidates.add(Candidate(item, majorCat, subCat))
        } catch (e: IllegalArgumentException) {
            errors++
            if (reasons.size < 6) reasons.add("第 $line 行：${e.message}")
        }
    }
    return ImportPlan(candidates, added, updates, skipped, errors, reasons)
}

fun Repository.planCsv(reader: Reader): ImportPlan = planCsv(
    reader = reader,
    defaultUnit = prefs().defaultUnit,
    lookupProduct = { dao.lookup(it) },
    allCategories = dao.allCategories()
)

fun Repository.applyPlan(plan: ImportPlan) = tx {
    plan.rows.forEach { row ->
        val id = resolveOrCreateCategory(row.majorCategory, row.subCategory)
        save(row.product.copy(category_id = id))
    }
}

private data class ParsedRemarkFields(
    val brand: String,
    val firm: String,
    val fallbackCategory: String,
    val note: String
)

private fun parseProductRemarkForCache(rawRemark: String, salePriceRaw: String, unit: String): ParsedRemarkFields {
    var brand = ""
    var firm = ""
    var fallbackCategory = ""
    val noteParts = mutableListOf<String>()
    val priceCents = if (salePriceRaw.isNotBlank()) cents(salePriceRaw) else null
    for (segment in rawRemark.split('；', ';')) {
        val part = segment.trim()
        if (part.isEmpty()) continue
        when {
            (part.startsWith("品牌：") || part.startsWith("品牌:")) && brand.isEmpty() ->
                brand = part.substring(3).trim()
            (part.startsWith("厂商：") || part.startsWith("厂商:")) && firm.isEmpty() ->
                firm = part.substring(3).trim()
            (part.startsWith("分类：") || part.startsWith("分类:")) && fallbackCategory.isEmpty() ->
                fallbackCategory = part.substring(3).trim()
            part.startsWith("备注：") || part.startsWith("备注:") ->
                part.substring(3).trim().takeIf { it.isNotEmpty() }?.let { noteParts.add(it) }
            (part == "参考零售价" || part == "参考指导价") && priceCents != null -> {
                val formatted = decimal(priceCents)
                noteParts.add(if (unit.isNotBlank()) "$part ${formatted}元/$unit" else "$part ${formatted}元")
            }
            else -> noteParts.add(part)
        }
    }
    return ParsedRemarkFields(brand, firm, fallbackCategory, noteParts.joinToString("；"))
}

internal fun planBarcodeCacheCsv(reader: Reader, existingLookup: (String) -> BarcodeCache?): BarcodeCacheImportPlan {
    val entries = csvRecords(reader).iterator()
    val header = if (entries.hasNext()) entries.next().map { it.trim() } else emptyList()
    val isCacheFormat = header == barcodeCacheColumns
    val isProduct8 = header == columns
    val isProduct9 = header == legacyCostTwoLevelColumns
    val isProduct12 = header == legacyTwoLevelColumns
    val isProduct11 = header == legacyColumns
    require(isCacheFormat || isProduct8 || isProduct9 || isProduct12 || isProduct11) {
        "请使用条码缓存模板或标准商品导入模板，保留全部列名及顺序"
    }
    val expectedSize = header.size
    var added = 0
    var updates = 0
    var skipped = 0
    var errors = 0
    var line = 1
    val reasons = mutableListOf<String>()
    val rows = mutableListOf<BarcodeCache>()
    val seen = hashSetOf<String>()
    for (raw in entries) {
        line++
        require(line <= 100001) { "单次最多导入 10 万行，请分批导入" }
        if (raw.all { it.isBlank() }) {
            skipped++
            continue
        }
        try {
            require(raw.size == expectedSize) { "列数不符" }
            val f = raw.map { unescape(it).trim() }
            val code = f[0]
            require(validCode(code) && code != MANUAL_BARCODE && !code.startsWith("__DEL_")) { "条码无效" }
            val name = f[1]
            require(name.isNotBlank() && !isUnnamed(name)) { "名称无效" }
            require(name.length <= 120) { "名称过长" }
            val spec: String
            val brand: String
            val firm: String
            val category: String
            val note: String
            if (isCacheFormat) {
                spec = f[2]
                brand = f[3]
                firm = f[4]
                category = f[5]
                note = f[6]
            } else {
                val rawCategory = when {
                    isProduct11 -> f[4]
                    isProduct8 -> {
                        val majorCat = f[3]
                        val subCat = f[4]
                        when {
                            majorCat.isNotBlank() && subCat.isNotBlank() -> "$majorCat/$subCat"
                            majorCat.isNotBlank() -> majorCat
                            else -> subCat
                        }
                    }
                    else -> {
                        val majorCat = f[4]
                        val subCat = f[5]
                        when {
                            majorCat.isNotBlank() && subCat.isNotBlank() -> "$majorCat/$subCat"
                            majorCat.isNotBlank() -> majorCat
                            else -> subCat
                        }
                    }
                }
                val specIdx = if (isProduct11 || isProduct8) 5 else 6
                val remarkIdx = when {
                    isProduct8 -> 7
                    isProduct11 -> 9
                    isProduct12 -> 10
                    else -> 8
                }
                spec = f[specIdx]
                val parsed = parseProductRemarkForCache(f[remarkIdx], f[2], f[specIdx + 1])
                brand = parsed.brand
                firm = parsed.firm
                category = rawCategory.ifBlank { parsed.fallbackCategory }
                note = parsed.note
            }
            require(spec.length <= 100) { "规格过长" }
            require(brand.length <= 120) { "品牌过长" }
            require(firm.length <= 120) { "厂商过长" }
            require(category.length <= 120) { "分类过长" }
            require(note.length <= 500) { "备注过长" }
            if (!seen.add(code)) {
                skipped++
                continue
            }
            val old = existingLookup(code)
            val mergedSpec = if (old != null && spec.isBlank()) old.specification else spec
            val mergedBrand = if (old != null && brand.isBlank()) old.brand else brand
            val mergedFirm = if (old != null && firm.isBlank()) old.firm else firm
            val mergedCategory = if (old != null && category.isBlank()) old.category else category
            val mergedNote = if (old != null && note.isBlank()) old.note else note
            if (old != null &&
                old.name == name &&
                old.specification == mergedSpec &&
                old.brand == mergedBrand &&
                old.firm == mergedFirm &&
                old.category == mergedCategory &&
                old.note == mergedNote
            ) {
                skipped++
                continue
            }
            val item = BarcodeCache(
                barcode = code,
                name = name,
                specification = mergedSpec,
                brand = mergedBrand,
                firm = mergedFirm,
                category = mergedCategory,
                note = mergedNote,
                source = "csv"
            )
            if (old == null) added++ else updates++
            rows.add(item)
        } catch (e: IllegalArgumentException) {
            errors++
            if (reasons.size < 6) reasons.add("第 $line 行：${e.message}")
        }
    }
    return BarcodeCacheImportPlan(rows, added, updates, skipped, errors, reasons)
}

fun Repository.planBarcodeCacheCsv(reader: Reader): BarcodeCacheImportPlan =
    planBarcodeCacheCsv(reader) { dao.barcodeCache(it) }

fun Repository.applyBarcodeCachePlan(plan: BarcodeCacheImportPlan): Int = tx {
    var written = 0
    for (row in plan.rows) {
        val result = saveBarcodeCache(
            barcode = row.barcode,
            name = row.name,
            specification = row.specification,
            brand = row.brand,
            firm = row.firm,
            category = row.category,
            note = row.note,
            source = row.source.ifBlank { "csv" }
        )
        if (result?.changed == true) written++
    }
    written
}
