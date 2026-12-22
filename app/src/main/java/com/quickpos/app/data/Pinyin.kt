package com.quickpos.app.data

import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteQuery
import java.io.DataInputStream

enum class CatalogSort { TIME, NAME, PRICE }

/**
 * Filter options for the product catalog and POS search sheet.
 * - [majorCategoryId] == null: all categories
 * - [majorCategoryId] == UNCATEGORIZED_CATEGORY_ID (-1L): uncategorized products only
 * - [majorCategoryId] > 0L and [subCategoryId] == null: entire major category (direct + all its subcategories)
 * - [majorCategoryId] > 0L and [subCategoryId] > 0L: specific subcategory
 */
const val UNCATEGORIZED_CATEGORY_ID = -1L

data class CatalogFilter(
    val term: String = "",
    val majorCategoryId: Long? = null,
    val subCategoryId: Long? = null,
    val sort: CatalogSort = CatalogSort.TIME
)

data class PinyinIndex(val full: String, val abbr: String)

object Pinyin {
    private const val START = 0x4E00
    private const val END = 0x9FA5
    private const val COUNT = END - START + 1
    private const val UNMAPPED = 0xFFFF
    private const val RESOURCE_PATH = "/com/quickpos/app/data/pinyin_cjk.bin"

    private class Table(
        val syllables: Array<String>,
        val primary: IntArray,
        val altOffsets: IntArray,
        val altSyllables: IntArray
    ) {
        fun readings(ch: Char): List<String> {
            val idx = ch.code - START
            if (idx !in 0 until COUNT) return emptyList()
            val pid = primary[idx]
            if (pid == UNMAPPED || pid !in syllables.indices) return emptyList()
            val pos = findFirstAlt(idx)
            if (pos < 0) return listOf(syllables[pid])
            val out = ArrayList<String>(3)
            out.add(syllables[pid])
            var i = pos
            while (i < altOffsets.size && altOffsets[i] == idx) {
                val sid = altSyllables[i]
                if (sid in syllables.indices) out.add(syllables[sid])
                i++
            }
            return out
        }

        private fun findFirstAlt(target: Int): Int {
            var lo = 0
            var hi = altOffsets.size - 1
            var found = -1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val v = altOffsets[mid]
                when {
                    v < target -> lo = mid + 1
                    v > target -> hi = mid - 1
                    else -> {
                        found = mid
                        hi = mid - 1
                    }
                }
            }
            return found
        }
    }

    private val table: Table by lazy { loadTable() }

    private fun loadTable(): Table {
        val stream = Pinyin::class.java.getResourceAsStream(RESOURCE_PATH)
            ?: Pinyin::class.java.classLoader?.getResourceAsStream(RESOURCE_PATH.removePrefix("/"))
            ?: return Table(emptyArray(), IntArray(COUNT) { UNMAPPED }, IntArray(0), IntArray(0))
        return DataInputStream(stream.buffered()).use { input ->
            val m0 = input.readByte().toInt()
            val m1 = input.readByte().toInt()
            val m2 = input.readByte().toInt()
            val m3 = input.readByte().toInt()
            require(m0 == 'Q'.code && m1 == 'S'.code && m2 == 'P'.code && m3 == 'Y'.code) { "Invalid pinyin table header" }
            val version = input.readUnsignedShort()
            require(version == 1) { "Unsupported pinyin table version: $version" }
            val sylCount = input.readUnsignedShort()
            val syllables = Array(sylCount) {
                val len = input.readUnsignedByte()
                val bytes = ByteArray(len)
                input.readFully(bytes)
                String(bytes, Charsets.US_ASCII)
            }
            val primary = IntArray(COUNT) { input.readUnsignedShort() }
            val altCount = input.readInt()
            val altOffsets = IntArray(altCount)
            val altSyllables = IntArray(altCount)
            for (i in 0 until altCount) {
                altOffsets[i] = input.readUnsignedShort()
                altSyllables[i] = input.readUnsignedShort()
            }
            Table(syllables, primary, altOffsets, altSyllables)
        }
    }

    fun isLoaded(): Boolean = table.syllables.isNotEmpty()

    fun readingsOf(ch: Char): List<String> = table.readings(ch)

    fun primaryOf(ch: Char): String? = table.readings(ch).firstOrNull()

    fun toFull(text: String): String {
        val sb = StringBuilder(text.length * 3)
        for (ch in text) {
            val py = primaryOf(ch)
            when {
                py != null -> sb.append(py)
                ch.isLetterOrDigit() && ch.code < 128 -> sb.append(ch.lowercaseChar())
                ch == 'ü' || ch == 'Ü' -> sb.append('v')
            }
        }
        return sb.toString()
    }

    fun toAbbr(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text) {
            val py = primaryOf(ch)
            when {
                py != null -> sb.append(py[0])
                ch.isLetterOrDigit() && ch.code < 128 -> sb.append(ch.lowercaseChar())
                ch == 'ü' || ch == 'Ü' -> sb.append('v')
            }
        }
        return sb.toString()
    }

    fun buildIndex(
        name: String,
        specification: String = "",
        majorCategory: String = "",
        subCategory: String = "",
        remark: String = ""
    ): PinyinIndex {
        val fullSet = LinkedHashSet<String>()
        val abbrSet = LinkedHashSet<String>()

        fun addSegment(raw: String, includePolyphones: Boolean) {
            val text = raw.trim()
            if (text.isEmpty()) return
            val primaryFullParts = ArrayList<String>(text.length)
            val primaryAbbrParts = ArrayList<String>(text.length)
            val polySlots = ArrayList<Pair<Int, String>>(4)
            var hasUmlautV = false

            for (ch in text) {
                val rs = table.readings(ch)
                if (rs.isNotEmpty()) {
                    val p = rs[0]
                    val slotIdx = primaryFullParts.size
                    primaryFullParts.add(p)
                    primaryAbbrParts.add(p[0].toString())
                    if ('v' in p) hasUmlautV = true
                    if (includePolyphones && rs.size > 1 && polySlots.size < 4) {
                        val alt = rs[1]
                        if (alt != p) polySlots.add(slotIdx to alt)
                    }
                } else if (ch.isLetterOrDigit() && ch.code < 128) {
                    val lc = ch.lowercaseChar().toString()
                    primaryFullParts.add(lc)
                    primaryAbbrParts.add(lc)
                } else if (ch == 'ü' || ch == 'Ü') {
                    primaryFullParts.add("v")
                    primaryAbbrParts.add("v")
                    hasUmlautV = true
                }
            }
            if (primaryFullParts.isEmpty()) return
            val pf = primaryFullParts.joinToString("")
            val pa = primaryAbbrParts.joinToString("")
            fullSet.add(pf)
            if (hasUmlautV) fullSet.add(pf.replace('v', 'u'))
            abbrSet.add(pa)

            if (includePolyphones && polySlots.isNotEmpty()) {
                for ((slotIdx, alt) in polySlots) {
                    val fVariant = primaryFullParts.mapIndexed { idx, s -> if (idx == slotIdx) alt else s }.joinToString("")
                    fullSet.add(fVariant)
                    if ('v' in fVariant) fullSet.add(fVariant.replace('v', 'u'))
                    if (alt[0] != primaryAbbrParts[slotIdx][0]) {
                        val aVariant = primaryAbbrParts.mapIndexed { idx, s -> if (idx == slotIdx) alt[0].toString() else s }.joinToString("")
                        abbrSet.add(aVariant)
                    }
                }
            }
        }

        val combinedNameSpec = listOf(name.trim(), specification.trim()).filter { it.isNotEmpty() }.joinToString("")
        addSegment(combinedNameSpec, includePolyphones = true)
        if (specification.isNotBlank()) addSegment(name, includePolyphones = true)
        if (majorCategory.isNotBlank()) addSegment(majorCategory, includePolyphones = true)
        if (subCategory.isNotBlank()) addSegment(subCategory, includePolyphones = true)
        if (remark.isNotBlank()) addSegment(remark.take(80), includePolyphones = false)

        return PinyinIndex(
            full = fullSet.joinToString(" ").take(1200),
            abbr = abbrSet.joinToString(" ").take(400)
        )
    }

    internal fun tokenizeQuery(raw: String): List<String> =
        raw.replace('\u3000', ' ')
            .trim()
            .split(Regex("\\s+"))
            .filter { it.isNotEmpty() }
            .take(6)

    internal fun compactToken(token: String): String {
        val sb = StringBuilder(token.length)
        for (ch in token.lowercase()) {
            when {
                ch == 'ü' -> sb.append('v')
                ch.isLetterOrDigit() -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    internal fun containsHan(text: String): Boolean = text.any { it.code in START..END }

    internal fun isAsciiAlnum(text: String): Boolean =
        text.isNotEmpty() && text.all { it in 'a'..'z' || it in '0'..'9' }

    internal fun buildSubsequenceLike(text: String): String {
        val sb = StringBuilder(text.length * 2 + 1)
        sb.append('%')
        for (ch in text) {
            when (ch) {
                '%', '_', '\\' -> sb.append('\\').append(ch)
                else -> sb.append(ch)
            }
            sb.append('%')
        }
        return sb.toString()
    }

    fun matches(
        query: String,
        barcode: String,
        name: String,
        specification: String = "",
        majorCategory: String = "",
        subCategory: String = "",
        remark: String = "",
        index: PinyinIndex = buildIndex(name, specification, majorCategory, subCategory, remark)
    ): Boolean {
        val tokens = tokenizeQuery(query)
        if (tokens.isEmpty()) return true
        val nameLower = name.lowercase()
        val specLower = specification.lowercase()
        val codeLower = barcode.lowercase()
        val remarkLower = remark.lowercase()
        val majLower = majorCategory.lowercase()
        val subLower = subCategory.lowercase()
        val fuzzyText = nameLower + specLower + majLower + subLower
        return tokens.all { rawTok ->
            val tok = rawTok.lowercase()
            val compact = compactToken(tok)
            val direct = tok in nameLower || tok in specLower || tok in codeLower ||
                tok in remarkLower || tok in majLower || tok in subLower
            if (direct) return@all true
            if (compact.isEmpty()) return@all false
            if (isAsciiAlnum(compact)) {
                if (compact in index.full || compact in index.abbr) return@all true
                val vVariant = compact.replace('u', 'v')
                if (vVariant != compact && (vVariant in index.full || vVariant in index.abbr)) return@all true
                if (compact.length in 3..10 && isSubsequence(compact, index.abbr)) return@all true
            }
            if (containsHan(compact) && compact.length in 2..12) {
                if (isSubsequence(compact, fuzzyText)) return@all true
            }
            false
        }
    }

    private fun isSubsequence(needle: String, haystack: String): Boolean {
        var i = 0
        for (ch in haystack) {
            if (i < needle.length && ch == needle[i]) i++
            if (i == needle.length) return true
        }
        return i == needle.length
    }
}

private fun appendCatalogFromWhere(filter: CatalogFilter, sql: StringBuilder, args: MutableList<Any>): List<String> {
    sql.append(
        " FROM products p " +
            "LEFT JOIN categories c ON p.category_id = c.id " +
            "LEFT JOIN categories pc ON c.parent_id = pc.id " +
            "WHERE p.deleted = 0"
    )

    when {
        filter.majorCategoryId == UNCATEGORIZED_CATEGORY_ID -> {
            sql.append(" AND p.category_id IS NULL")
        }
        filter.subCategoryId != null && filter.subCategoryId > 0L -> {
            sql.append(" AND p.category_id = ?")
            args.add(filter.subCategoryId)
        }
        filter.majorCategoryId != null && filter.majorCategoryId > 0L -> {
            sql.append(" AND (p.category_id = ? OR c.parent_id = ?)")
            args.add(filter.majorCategoryId)
            args.add(filter.majorCategoryId)
        }
    }

    val tokens = Pinyin.tokenizeQuery(filter.term)
    for (rawTok in tokens) {
        val tok = rawTok.lowercase()
        val compact = Pinyin.compactToken(tok)
        val clauses = mutableListOf<String>()

        clauses.add("instr(lower(p.name), ?) > 0")
        args.add(tok)
        clauses.add("instr(lower(p.specification), ?) > 0")
        args.add(tok)
        clauses.add("instr(lower(p.barcode), ?) > 0")
        args.add(tok)
        clauses.add("instr(lower(p.remark), ?) > 0")
        args.add(tok)
        clauses.add("instr(lower(COALESCE(c.name, '')), ?) > 0")
        args.add(tok)
        clauses.add("instr(lower(COALESCE(pc.name, '')), ?) > 0")
        args.add(tok)

        if (compact.isNotEmpty() && Pinyin.isAsciiAlnum(compact)) {
            clauses.add("instr(p.pinyin_full, ?) > 0")
            args.add(compact)
            clauses.add("instr(p.pinyin_abbr, ?) > 0")
            args.add(compact)
            val vVariant = compact.replace('u', 'v')
            if (vVariant != compact) {
                clauses.add("instr(p.pinyin_full, ?) > 0")
                args.add(vVariant)
            }
            if (compact.length in 3..10) {
                clauses.add("p.pinyin_abbr LIKE ? ESCAPE '\\'")
                args.add(Pinyin.buildSubsequenceLike(compact))
            }
        }
        if (compact.length in 2..12 && Pinyin.containsHan(compact)) {
            clauses.add("lower(p.name || p.specification || COALESCE(c.name, '') || COALESCE(pc.name, '')) LIKE ? ESCAPE '\\'")
            args.add(Pinyin.buildSubsequenceLike(compact))
        }

        sql.append(" AND (").append(clauses.joinToString(" OR ")).append(")")
    }
    return tokens
}

fun buildCatalogQuery(filter: CatalogFilter, limit: Int, offset: Int): SupportSQLiteQuery {
    val sql = StringBuilder("SELECT p.*")
    val args = mutableListOf<Any>()
    val tokens = appendCatalogFromWhere(filter, sql, args)

    sql.append(" ORDER BY ")
    if (tokens.isNotEmpty()) {
        val fullTerm = filter.term.trim().lowercase()
        val compactFull = Pinyin.compactToken(fullTerm)
        sql.append(
            "CASE " +
                "WHEN lower(p.barcode) = ? THEN 0 " +
                "WHEN instr(lower(p.name), ?) = 1 THEN 1 " +
                "WHEN instr(lower(p.name), ?) > 0 THEN 2 " +
                "WHEN instr(p.pinyin_abbr, ?) = 1 OR instr(p.pinyin_full, ?) = 1 THEN 3 " +
                "WHEN instr(p.pinyin_abbr, ?) > 0 OR instr(p.pinyin_full, ?) > 0 THEN 4 " +
                "ELSE 5 END, "
        )
        args.add(fullTerm)
        args.add(fullTerm)
        args.add(fullTerm)
        val pyKey = compactFull.ifEmpty { fullTerm }
        args.add(pyKey)
        args.add(pyKey)
        args.add(pyKey)
        args.add(pyKey)
    }

    when (filter.sort) {
        CatalogSort.NAME -> sql.append("p.name, p.id")
        CatalogSort.PRICE -> sql.append("p.sale_price, p.id")
        CatalogSort.TIME -> sql.append("p.created_at DESC, p.id DESC")
    }

    sql.append(" LIMIT ? OFFSET ?")
    args.add(limit)
    args.add(offset)

    return SimpleSQLiteQuery(sql.toString(), args.toTypedArray())
}

fun buildCatalogCountQuery(filter: CatalogFilter): SupportSQLiteQuery {
    val sql = StringBuilder("SELECT COUNT(*)")
    val args = mutableListOf<Any>()
    appendCatalogFromWhere(filter, sql, args)
    return SimpleSQLiteQuery(sql.toString(), args.toTypedArray())
}

fun buildCatalogMatchingIdsQuery(filter: CatalogFilter): SupportSQLiteQuery {
    val sql = StringBuilder("SELECT p.id")
    val args = mutableListOf<Any>()
    appendCatalogFromWhere(filter, sql, args)
    sql.append(" ORDER BY p.id")
    return SimpleSQLiteQuery(sql.toString(), args.toTypedArray())
}
