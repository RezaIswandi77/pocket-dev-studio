package dev.pocketstudio.core.project

import java.util.concurrent.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectoryReadResultTest {
    @Test
    fun emptyDirectoryIsAValidSuccessfulResult() {
        val result = entriesForProjectScan(
            "src/empty",
            readDirectorySafely { ProjectScanDirectory(emptyList<String>(), truncated = false) }
        ) { }
        assertTrue(result.entries.isEmpty())
        assertTrue(!result.truncated)
    }

    @Test
    fun providerFailureIsNotConvertedToAnEmptyDirectory() {
        val result = readDirectorySafely<List<String>> { throw IllegalStateException("permission denied") }
        assertTrue(result is DirectoryReadResult.Failure)
        assertEquals("permission denied", (result as DirectoryReadResult.Failure).cause.message)
    }

    @Test
    fun cancellationIsPropagated() {
        val cancellation = CancellationException("cancelled")
        try {
            readDirectorySafely<List<String>> { throw cancellation }
            throw AssertionError("Cancellation must propagate")
        } catch (actual: CancellationException) {
            assertSame(cancellation, actual)
        }
    }

    @Test
    fun failedRootEnumerationAbortsTheScan() {
        val failure = IllegalStateException("root unavailable")
        try {
            entriesForProjectScan<String>("", DirectoryReadResult.Failure(failure)) { }
            throw AssertionError("A failed root listing must abort indexing")
        } catch (actual: IllegalStateException) {
            assertSame(failure, actual.cause)
        }
    }

    @Test
    fun failedNestedEnumerationRecordsAnIssueAndKeepsPartialScanPossible() {
        val issues = mutableListOf<ProjectScanIssue>()
        val entries = entriesForProjectScan<String>(
            "src/generated",
            DirectoryReadResult.Failure(IllegalStateException("permission denied")),
            issues::add
        )

        assertTrue(entries.entries.isEmpty())
        assertTrue(entries.truncated)
        assertEquals(listOf(ProjectScanIssue("src/generated", "permission denied")), issues)
    }

    @Test
    fun successfulEntriesArePreserved() {
        val entries = listOf("A.kt", "B.kt")
        val result = readDirectorySafely { entries }
        assertEquals(entries, (result as DirectoryReadResult.Success).entries)
    }
}
