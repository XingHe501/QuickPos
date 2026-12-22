package com.quickpos.app.ui.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GoodsSelectionTest {
    @Test
    fun entersExitsAndTogglesIndividualItems() {
        var state = GoodsSelectionState()
        assertFalse(state.active)
        assertFalse(state.isSelected(1L))
        assertEquals(0, state.effectiveCount(100))

        state = state.toggleItem(1L)
        assertFalse(state.active)

        state = state.enter(initialId = 10L)
        assertTrue(state.active)
        assertTrue(state.isSelected(10L))
        assertFalse(state.isSelected(11L))
        assertEquals(1, state.effectiveCount(100))

        state = state.toggleItem(20L).toggleItem(10L)
        assertEquals(setOf(20L), state.selectedIds)
        assertEquals(1, state.effectiveCount(100))

        state = state.exit()
        assertFalse(state.active)
        assertTrue(state.selectedIds.isEmpty())
    }

    @Test
    fun togglesPageAndPreservesCrossPageSelections() {
        val page1 = listOf(1L, 2L, 3L)
        val page2 = listOf(4L, 5L)

        var state = GoodsSelectionState().enter()
        assertFalse(state.isPageFullySelected(emptyList()))
        assertFalse(state.isPageFullySelected(page1))

        state = state.togglePage(page1)
        assertTrue(state.isPageFullySelected(page1))
        assertEquals(3, state.effectiveCount(10))

        state = state.toggleItem(4L)
        assertEquals(setOf(1L, 2L, 3L, 4L), state.selectedIds)
        assertFalse(state.isPageFullySelected(page2))

        state = state.togglePage(page2)
        assertTrue(state.isPageFullySelected(page2))
        assertEquals(setOf(1L, 2L, 3L, 4L, 5L), state.selectedIds)

        state = state.togglePage(page2)
        assertEquals(setOf(1L, 2L, 3L), state.selectedIds)

        state = state.onFilterChanged()
        assertEquals(setOf(1L, 2L, 3L), state.selectedIds)
    }

    @Test
    fun selectAllMatchingHandlesExclusionsRestorationAndFilterReset() {
        val page1 = listOf(1L, 2L, 3L)
        var state = GoodsSelectionState().enter().togglePage(page1).selectAllMatching()
        assertTrue(state.selectAllMatched)
        assertEquals(120, state.effectiveCount(120))
        assertTrue(state.isSelected(999L))
        assertTrue(state.isPageFullySelected(page1))

        state = state.toggleItem(2L)
        assertFalse(state.isSelected(2L))
        assertEquals(119, state.effectiveCount(120))
        assertFalse(state.isPageFullySelected(page1))

        state = state.togglePage(page1)
        assertEquals(120, state.effectiveCount(120))
        assertTrue(state.isPageFullySelected(page1))

        state = state.togglePage(page1)
        assertFalse(state.selectAllMatched)
        assertEquals(0, state.effectiveCount(120))

        state = state.selectAllMatching().toggleItem(5L)
        assertTrue(state.selectAllMatched)
        state = state.onFilterChanged()
        assertFalse(state.selectAllMatched)
        assertTrue(state.excludedIds.isEmpty())
        assertTrue(state.selectedIds.isEmpty())
    }
}
