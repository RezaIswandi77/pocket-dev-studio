package dev.pocketstudio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SourceDiffTest {
    @Test
    fun identicalContentProducesNoChangedLines() {
        assertEquals(emptyList<DiffLine>(), buildLineDiff("alpha\nbeta", "alpha\nbeta"))
    }

    @Test
    fun replacementProducesRemovalAndAddition() {
        assertEquals(
            listOf(DiffLine("-", "old"), DiffLine("+", "new")),
            buildLineDiff("old", "new")
        )
    }

    @Test
    fun insertionPreservesUnchangedContextByOmittingIt() {
        assertEquals(
            listOf(DiffLine("+", "inserted")),
            buildLineDiff("first\nlast", "first\ninserted\nlast")
        )
    }

    @Test
    fun deletionIsReported() {
        assertEquals(
            listOf(DiffLine("-", "middle")),
            buildLineDiff("first\nmiddle\nlast", "first\nlast")
        )
    }

    @Test
    fun trailingNewlineDifferenceIsVisible() {
        assertEquals(
            listOf(DiffLine("+", "")),
            buildLineDiff("alpha", "alpha\n")
        )
    }

    @Test
    fun emptyFileCanBeCompared() {
        assertEquals(
            listOf(DiffLine("+", "content")),
            buildLineDiff("", "content")
        )
    }

    @Test
    fun worstCaseWithinLineBudgetKeepsEveryChangedLine() {
        val before = (1..180).joinToString("\n") { "old-$it" }
        val after = (1..180).joinToString("\n") { "new-$it" }

        val result = buildLineDiff(before, after)

        assertEquals(360, result?.size)
        assertEquals(180, result?.count { it.prefix == "-" })
        assertEquals(180, result?.count { it.prefix == "+" })
    }

    @Test
    fun oversizedInputIsRejectedWithinBound() {
        val oversized = (1..181).joinToString("\n") { "line-$it" }
        assertNull(buildLineDiff(oversized, "small"))
        assertNull(buildLineDiff("small", oversized))
    }

    @Test
    fun longChangedLinesAreTruncatedForReview() {
        val changed = "x".repeat(300)
        val result = buildLineDiff("old", changed)
        assertEquals(240, result?.last()?.text?.length)
    }

    @Test
    fun truncationDoesNotSplitUnicodeSurrogatePairs() {
        val changed = "😀".repeat(241)
        val result = buildLineDiff("old", changed)?.last()?.text

        assertEquals(240, result?.let { it.codePointCount(0, it.length) })
        assertEquals("😀", result?.takeLast(2))
    }
}
