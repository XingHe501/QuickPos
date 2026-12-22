package com.quickpos.app.ui.catalog

import com.quickpos.app.data.UNCATEGORIZED_CATEGORY_ID
import com.quickpos.app.data.db.Category
import org.junit.Assert.assertEquals
import org.junit.Test

class CatalogCategoryLabelTest {
    private val catMap = mapOf(
        1L to Category(id = 1L, name = "饮料", parent_id = 0L),
        2L to Category(id = 2L, name = "茶饮料", parent_id = 1L),
        3L to Category(id = 3L, name = "碳酸与气泡水", parent_id = 1L),
        4L to Category(id = 4L, name = "日用百货", parent_id = 0L),
        5L to Category(id = 5L, name = "厨用耗材与家居日杂", parent_id = 4L)
    )

    @Test
    fun formatsSelectedCategoryLabel() {
        assertEquals("全部分类", formatSelectedCategoryLabel(null, null, catMap))
        assertEquals("未分类", formatSelectedCategoryLabel(UNCATEGORIZED_CATEGORY_ID, null, catMap))
        assertEquals("饮料", formatSelectedCategoryLabel(1L, null, catMap))
        assertEquals("饮料·茶饮料", formatSelectedCategoryLabel(1L, 2L, catMap))
        assertEquals("碳酸与气泡水", formatSelectedCategoryLabel(1L, 3L, catMap))
        assertEquals("厨用耗材与家居日杂", formatSelectedCategoryLabel(4L, 5L, catMap))
        assertEquals("全部分类", formatSelectedCategoryLabel(999L, null, catMap))
    }
}
