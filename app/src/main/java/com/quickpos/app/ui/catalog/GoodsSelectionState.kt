package com.quickpos.app.ui.catalog

/** Pure multi-selection state for batch actions on the goods catalog screen. */
internal data class GoodsSelectionState(
    val active: Boolean = false,
    val selectedIds: Set<Long> = emptySet(),
    val selectAllMatched: Boolean = false,
    val excludedIds: Set<Long> = emptySet()
) {
    fun isSelected(id: Long): Boolean =
        if (!active) false else if (selectAllMatched) id !in excludedIds else id in selectedIds

    fun effectiveCount(matchedCount: Int): Int = when {
        !active -> 0
        selectAllMatched -> (matchedCount - excludedIds.size).coerceAtLeast(0)
        else -> selectedIds.size
    }

    fun isPageFullySelected(pageIds: List<Long>): Boolean =
        active && pageIds.isNotEmpty() && pageIds.all { isSelected(it) }

    fun enter(initialId: Long? = null): GoodsSelectionState = GoodsSelectionState(
        active = true,
        selectedIds = if (initialId != null) setOf(initialId) else emptySet()
    )

    fun exit(): GoodsSelectionState = GoodsSelectionState()

    fun clear(): GoodsSelectionState = copy(
        selectedIds = emptySet(),
        selectAllMatched = false,
        excludedIds = emptySet()
    )

    fun toggleItem(id: Long): GoodsSelectionState {
        if (!active) return this
        return if (selectAllMatched) {
            val next = if (id in excludedIds) excludedIds - id else excludedIds + id
            copy(excludedIds = next)
        } else {
            val next = if (id in selectedIds) selectedIds - id else selectedIds + id
            copy(selectedIds = next)
        }
    }

    fun togglePage(pageIds: List<Long>): GoodsSelectionState {
        if (!active || pageIds.isEmpty()) return this
        val pageFullySelected = isPageFullySelected(pageIds)
        return if (selectAllMatched) {
            if (pageFullySelected) clear()
            else copy(excludedIds = excludedIds - pageIds.toSet())
        } else {
            val next = if (pageFullySelected) selectedIds - pageIds.toSet() else selectedIds + pageIds
            copy(selectedIds = next)
        }
    }

    fun selectAllMatching(): GoodsSelectionState =
        if (!active) this else copy(selectedIds = emptySet(), selectAllMatched = true, excludedIds = emptySet())

    fun onFilterChanged(): GoodsSelectionState =
        if (selectAllMatched) clear() else this
}
