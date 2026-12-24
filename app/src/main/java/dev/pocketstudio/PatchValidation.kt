package dev.pocketstudio

import org.json.JSONArray

internal const val MAX_BATCH_PATCH_FILES = 10
internal const val MAX_BATCH_PATCH_INPUT_CHARS = 128 * 1024
internal const val MAX_BATCH_PATCH_CONTENT_BYTES = 64 * 1024

internal data class BatchPatchProposal(
    val path: String,
    val content: String
)

/**
 * Parses and validates an AI-proposed patch batch without accessing project files.
 * File existence and original-content reads remain the responsibility of the SAF layer.
 */
internal fun parseBatchPatchInput(rawJson: String): List<BatchPatchProposal> {
    require(rawJson.length <= MAX_BATCH_PATCH_INPUT_CHARS) {
        "Batch proposal exceeds the 128 KB input limit"
    }

    val array = JSONArray(rawJson)
    require(array.length() in 1..MAX_BATCH_PATCH_FILES) {
        "Provide between 1 and $MAX_BATCH_PATCH_FILES file replacements"
    }

    val seenPaths = mutableSetOf<String>()
    return (0 until array.length()).map { index ->
        val item = array.optJSONObject(index)
            ?: throw IllegalArgumentException("Entry ${index + 1} must be a JSON object")

        val keys = mutableSetOf<String>()
        val iterator = item.keys()
        while (iterator.hasNext()) keys.add(iterator.next())
        require(keys == setOf("path", "content")) {
            "Entry ${index + 1} must contain exactly path and content"
        }

        val pathValue = item.opt("path") as? String
            ?: throw IllegalArgumentException("Entry ${index + 1} path must be a string")
        val path = pathValue.trim()
        require(isSafeProjectRelativePatchPath(path)) {
            "Entry ${index + 1} has an unsafe project-relative path"
        }
        require(seenPaths.add(path)) { "Duplicate target path: $path" }

        val content = item.opt("content") as? String
            ?: throw IllegalArgumentException("Content for $path must be a string")
        require(content.toByteArray(Charsets.UTF_8).size <= MAX_BATCH_PATCH_CONTENT_BYTES) {
            "Replacement for $path exceeds 64 KB"
        }

        BatchPatchProposal(path, content)
    }
}

internal fun isSafeProjectRelativePatchPath(path: String): Boolean {
    if (path.isBlank() || path.startsWith("/") || path.contains('\\') || '\u0000' in path) {
        return false
    }
    if (Regex("^[A-Za-z]:").containsMatchIn(path)) return false

    return path.split("/").all { segment ->
        segment.isNotBlank() && segment != "." && segment != ".."
    }
}
