package io.github.wiiznokes.gitnote

import io.github.wiiznokes.gitnote.ui.viewmodel.edit.historyEntriesToDrop
import kotlin.test.Test
import kotlin.test.assertEquals

class HistoryCapTest {

    @Test
    fun smallHistoryIsKept() {
        assertEquals(0, historyEntriesToDrop(listOf(10, 11, 12)))
        assertEquals(0, historyEntriesToDrop(emptyList()))
        assertEquals(0, historyEntriesToDrop(listOf(5)))
    }

    @Test
    fun entryCapDropsOldestAfterTheFirst() {
        val sizes = List(150) { 10 }
        // 150 entries, cap 100 -> drop 50
        assertEquals(50, historyEntriesToDrop(sizes, maxEntries = 100, maxChars = Int.MAX_VALUE))
    }

    @Test
    fun charCapDropsUntilUnderBudget() {
        val sizes = List(10) { 1_000_000 }
        // 10M chars, budget 8M -> drop 2 entries (first one is kept)
        assertEquals(2, historyEntriesToDrop(sizes, maxEntries = 100, maxChars = 8_000_000))
    }

    @Test
    fun firstAndLastAreAlwaysKept() {
        // even a single huge note keeps its first and last snapshot
        val sizes = listOf(50_000_000, 50_000_000, 50_000_000)
        assertEquals(1, historyEntriesToDrop(sizes, maxEntries = 100, maxChars = 8_000_000))
        assertEquals(0, historyEntriesToDrop(listOf(50_000_000, 50_000_000)))
    }
}
