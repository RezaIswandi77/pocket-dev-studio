package dev.pocketstudio.core.project

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectScanBudgetTest {
    @Test
    fun limitsNumberOfVisitedDirectories() {
        val budget = ProjectScanBudget(maxDirectories = 2, maxEntries = 10)

        assertTrue(budget.enterDirectory())
        assertTrue(budget.enterDirectory())
        assertFalse(budget.enterDirectory())
    }

    @Test
    fun capsEntriesAcrossTheWholeTraversal() {
        val budget = ProjectScanBudget(maxDirectories = 10, maxEntries = 5)

        assertEquals(3, budget.takeEntries(3))
        assertEquals(2, budget.takeEntries(4))
        assertEquals(0, budget.takeEntries(1))
    }

    @Test
    fun exposesRemainingEntryCapacityForBoundedProviderReads() {
        val budget = ProjectScanBudget(maxDirectories = 1, maxEntries = 5)

        assertEquals(5, budget.remainingEntries())
        assertEquals(3, budget.takeEntries(3))
        assertEquals(2, budget.remainingEntries())
        assertEquals(2, budget.takeEntries(10))
        assertEquals(0, budget.remainingEntries())
    }

    @Test
    fun neverReturnsNegativeEntryAllowance() {
        val budget = ProjectScanBudget(maxDirectories = 1, maxEntries = 2)

        assertEquals(0, budget.takeEntries(-10))
        assertEquals(2, budget.takeEntries(2))
        assertEquals(0, budget.takeEntries(0))
    }
}
