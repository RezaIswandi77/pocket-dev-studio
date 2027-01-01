package dev.pocketstudio.core.project

/**
 * Bounds work performed while traversing a user-selected project tree.
 *
 * DocumentFile.listFiles() materializes the provider's child array, so this
 * budget bounds traversal and processing after enumeration, not provider-side
 * allocation. Depth remains a separate limit at the traversal call site.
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
