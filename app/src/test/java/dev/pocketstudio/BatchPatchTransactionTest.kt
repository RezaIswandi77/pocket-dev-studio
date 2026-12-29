package dev.pocketstudio

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class BatchPatchTransactionTest {
    private class FakeAccess(initial: Map<String, String>) : BatchPatchFileAccess<String> {
        val files = initial.toMutableMap()
        val writes = mutableListOf<Pair<String, String>>()
        var failWritePath: String? = null
        var failRollbackPath: String? = null
        var failWithErrorPath: String? = null
        var failRollbackWithErrorPath: String? = null
        private var writeFailureTriggered = false

        override fun resolve(path: String): String? = path.takeIf(files::containsKey)

        override fun read(target: String): String? = files[target]

        override fun write(target: String, content: String) {
            if (target == failWithErrorPath && content.startsWith("new-")) {
                throw AssertionError("simulated fatal error")
            }
            if (target == failWritePath && content.startsWith("new-") && !writeFailureTriggered) {
                writeFailureTriggered = true
                files[target] = "partial"
                throw IOException("simulated interrupted write")
            }
            if (target == failRollbackWithErrorPath && content.startsWith("old-")) {
                throw AssertionError("simulated fatal rollback error")
            }
            if (target == failRollbackPath && content.startsWith("old-")) {
                throw IOException("simulated rollback failure")
            }
            files[target] = content
            writes.add(target to content)
        }
    }

    private fun patch(path: String, original: String, replacement: String) =
        BatchFilePatch(path, replacement, original)

    @Test
    fun appliesEveryReplacementAfterPreflight() {
        val access = FakeAccess(mapOf("a.kt" to "old-a", "b.kt" to "old-b"))

        val count = applyReviewedBatchPatches(
            listOf(patch("a.kt", "old-a", "new-a"), patch("b.kt", "old-b", "new-b")),
            access
        )

        assertEquals(2, count)
        assertEquals("new-a", access.files["a.kt"])
        assertEquals("new-b", access.files["b.kt"])
    }

    @Test
    fun staleSecondFilePreventsAllWrites() {
        val access = FakeAccess(mapOf("a.kt" to "old-a", "b.kt" to "changed-b"))

        try {
            applyReviewedBatchPatches(
                listOf(patch("a.kt", "old-a", "new-a"), patch("b.kt", "old-b", "new-b")),
                access
            )
            fail("Expected stale-file rejection")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message.orEmpty().contains("changed after review"))
        }

        assertTrue(access.writes.isEmpty())
        assertEquals("old-a", access.files["a.kt"])
    }

    @Test
    fun failedPartialWriteRollsBackEveryAttemptedTargetInReverseOrder() {
        val access = FakeAccess(mapOf("a.kt" to "old-a", "b.kt" to "old-b"))
        access.failWritePath = "b.kt"

        try {
            applyReviewedBatchPatches(
                listOf(patch("a.kt", "old-a", "new-a"), patch("b.kt", "old-b", "new-b")),
                access
            )
            fail("Expected simulated write failure")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message.orEmpty().contains("rolled back where possible"))
        }

        assertEquals("old-a", access.files["a.kt"])
        assertEquals("old-b", access.files["b.kt"])
        assertEquals(listOf("b.kt" to "old-b", "a.kt" to "old-a"), access.writes.takeLast(2))
    }

    @Test
    fun reportsTargetsWhoseRollbackAlsoFails() {
        val access = FakeAccess(mapOf("a.kt" to "old-a", "b.kt" to "old-b"))
        access.failWritePath = "b.kt"
        access.failRollbackPath = "b.kt"

        try {
            applyReviewedBatchPatches(
                listOf(patch("a.kt", "old-a", "new-a"), patch("b.kt", "old-b", "new-b")),
                access
            )
            fail("Expected rollback failure report")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message.orEmpty().contains("Rollback also failed for: b.kt"))
        }

        assertEquals("old-a", access.files["a.kt"])
        assertEquals("partial", access.files["b.kt"])
    }

    @Test
    fun missingTargetPreventsAllWrites() {
        val access = FakeAccess(mapOf("a.kt" to "old-a"))

        try {
            applyReviewedBatchPatches(
                listOf(patch("a.kt", "old-a", "new-a"), patch("missing.kt", "old", "new")),
                access
            )
            fail("Expected missing-target rejection")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message.orEmpty().contains("Target disappeared"))
        }

        assertTrue(access.writes.isEmpty())
    }

    @Test
    fun doesNotCatchJvmErrorsDuringRollback() {
        val access = FakeAccess(mapOf("a.kt" to "old-a"))
        access.failWritePath = "a.kt"
        access.failRollbackWithErrorPath = "a.kt"

        try {
            applyReviewedBatchPatches(
                listOf(patch("a.kt", "old-a", "new-a")),
                access
            )
            fail("Expected fatal rollback error to propagate")
        } catch (expected: AssertionError) {
            assertEquals("simulated fatal rollback error", expected.message)
        }
    }

    @Test
    fun doesNotCatchJvmErrorsAsRecoverableWriteFailures() {
        val access = FakeAccess(mapOf("a.kt" to "old-a"))
        access.failWithErrorPath = "a.kt"

        try {
            applyReviewedBatchPatches(
                listOf(patch("a.kt", "old-a", "new-a")),
                access
            )
            fail("Expected fatal JVM error to propagate")
        } catch (expected: AssertionError) {
            assertEquals("simulated fatal error", expected.message)
        }

        assertTrue(access.writes.isEmpty())
        assertEquals("old-a", access.files["a.kt"])
    }
}
