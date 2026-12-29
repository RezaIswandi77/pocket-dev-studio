package dev.pocketstudio

internal data class DiffLine(val prefix: String, val text: String)

/**
 * Produces a compact line diff using a bounded LCS table.
 *
 * Returns null when either input exceeds the supported line budget, keeping
 * review responsive on large files. Unchanged lines are omitted.
 */
internal fun buildLineDiff(before: String, after: String): List<DiffLine>? {
    val oldLines = if (before.isEmpty()) emptyList() else before.split("\n")
    val newLines = if (after.isEmpty()) emptyList() else after.split("\n")
    if (oldLines.size > 180 || newLines.size > 180) return null

    val lcs = Array(oldLines.size + 1) { IntArray(newLines.size + 1) }
    for (i in oldLines.lastIndex downTo 0) {
        for (j in newLines.lastIndex downTo 0) {
            lcs[i][j] = if (oldLines[i] == newLines[j]) {
                1 + lcs[i + 1][j + 1]
            } else {
                maxOf(lcs[i + 1][j], lcs[i][j + 1])
            }
        }
    }

    val result = mutableListOf<DiffLine>()
    var i = 0
    var j = 0
    while (i < oldLines.size && j < newLines.size) {
        when {
            oldLines[i] == newLines[j] -> { i++; j++ }
            lcs[i + 1][j] >= lcs[i][j + 1] -> result.add(DiffLine("-", oldLines[i++].takeCodePoints(240)))
            else -> result.add(DiffLine("+", newLines[j++].takeCodePoints(240)))
        }
    }
    while (i < oldLines.size) result.add(DiffLine("-", oldLines[i++].takeCodePoints(240)))
    while (j < newLines.size) result.add(DiffLine("+", newLines[j++].takeCodePoints(240)))
    return result
}

/** Truncates by Unicode code point so a surrogate pair is never split. */
private fun String.takeCodePoints(maxCodePoints: Int): String {
    val end = offsetByCodePoints(0, minOf(codePointCount(0, length), maxCodePoints))
    return substring(0, end)
}
