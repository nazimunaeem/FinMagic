package com.finmagic.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class CategoryOrderTest {

    @Test
    fun moveCategoryInList_movesUpAndDownAccurately() {
        val initial = listOf("Food", "Shopping", "Transport", "Bill")

        val movedDown = SettingsViewModel.moveCategoryInList(initial, 0, 2)
        assertEquals(listOf("Shopping", "Transport", "Food", "Bill"), movedDown)

        val movedUp = SettingsViewModel.moveCategoryInList(movedDown, 3, 1)
        assertEquals(listOf("Shopping", "Bill", "Transport", "Food"), movedUp)
    }

    @Test
    fun moveCategoryInList_ignoresOutOfBoundsOrSameIndex() {
        val initial = listOf("Salary", "Received", "Interest")

        assertEquals(initial, SettingsViewModel.moveCategoryInList(initial, -1, 1))
        assertEquals(initial, SettingsViewModel.moveCategoryInList(initial, 1, 5))
        assertEquals(initial, SettingsViewModel.moveCategoryInList(initial, 1, 1))
    }

    @Test
    fun sanitizeReorderedCategories_trimsBlanksAndDeduplicatesCaseInsensitively() {
        val raw = listOf(" Food ", "", "Transport", "food", "  ", "Bill")
        assertEquals(listOf("Food", "Transport", "Bill"), SettingsViewModel.sanitizeReorderedCategories(raw))
    }
}
