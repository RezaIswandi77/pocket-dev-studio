package dev.pocketstudio.core.project

/**
 * Bounds work performed while traversing a user-selected project tree.
 *
 * The scanner consumes provider cursors row-by-row and asks for no more than the
 * remaining entry allowance. This bounds the app-side child list; provider-side
 * buffering remains outside the app's control. Depth is a separate traversal limit.
 */
internal class ProjectScanBudget(
    private val maxDirectories: Int = 400,
    private val maxEntries: Int = 2_400
) {
    private var visitedDirectories = 0
    private var processedEntries = 0

    fun enterDirectory(): Boolean {
        if (visitedDirectories >= maxDirectories) return false
        visitedDirectories++
        return true
    }

    fun remainingEntries(): Int = (maxEntries - processedEntries).coerceAtLeast(0)

    fun takeEntries(available: Int): Int {
        val allowed = minOf(available.coerceAtLeast(0), maxEntries - processedEntries)
        processedEntries += allowed
        return allowed
    }
}
