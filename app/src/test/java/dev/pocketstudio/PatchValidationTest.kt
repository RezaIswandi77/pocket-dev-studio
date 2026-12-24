package dev.pocketstudio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PatchValidationTest {
    @Test
    fun acceptsValidProjectRelativeReplacement() {
        val result = parseBatchPatchInput("""[{"path":"src/App.kt","content":"updated"}]""")

        assertEquals(listOf(BatchPatchProposal("src/App.kt", "updated")), result)
    }

    @Test
    fun rejectsAbsoluteAndWindowsDrivePaths() {
        listOf("/etc/passwd", "C:/Windows/system.ini", "C:\\Windows\\system.ini").forEach { path ->
            assertFalse(isSafeProjectRelativePatchPath(path))
        }
    }

    @Test
    fun rejectsTraversalAndAmbiguousPathSegments() {
        listOf("../secret.txt", "src/../secret.txt", "src/./App.kt", "src//App.kt", "src/").forEach { path ->
            assertFalse(isSafeProjectRelativePatchPath(path))
        }
    }

    @Test
    fun acceptsNestedRelativePath() {
        assertTrue(isSafeProjectRelativePatchPath("src/features/editor/App.kt"))
    }

    @Test
    fun rejectsDuplicateTargets() {
        assertRejected("""[{"path":"src/App.kt","content":"one"},{"path":"src/App.kt","content":"two"}]""")
    }

    @Test
    fun rejectsMissingOrUnexpectedJsonProperties() {
        assertRejected("""[{"path":"src/App.kt"}]""")
        assertRejected("""[{"path":"src/App.kt","content":"x","extra":true}]""")
        assertRejected("""[{"path":"src/App.kt","content":42}]""")
    }

    @Test
    fun rejectsNonObjectEntriesAndMalformedJson() {
        assertRejected("""["not-an-object"]""")
        assertRejected("""[{"path":"src/App.kt","content":""}""")
    }

    @Test
    fun enforcesBatchFileCount() {
        assertRejected("[]")
        val elevenFiles = (1..11).joinToString(prefix = "[", postfix = "]") {
            """{"path":"file$it.kt","content":"x"}"""
        }
        assertRejected(elevenFiles)
    }

    @Test
    fun enforcesUtf8ContentByteLimit() {
        val oversized = "é".repeat((MAX_BATCH_PATCH_CONTENT_BYTES / 2) + 1)
        val json = org.json.JSONArray().put(
            org.json.JSONObject().put("path", "src/Large.kt").put("content", oversized)
        ).toString()
        assertRejected(json)
    }

    @Test
    fun enforcesRawInputLimit() {
        assertRejected(" ".repeat(MAX_BATCH_PATCH_INPUT_CHARS + 1))
    }

    private fun assertRejected(rawJson: String) {
        try {
            parseBatchPatchInput(rawJson)
            fail("Expected invalid patch input to be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected validation failure.
        } catch (_: org.json.JSONException) {
            // Expected malformed JSON failure.
        }
    }
}
