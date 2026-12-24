package dev.pocketstudio

import org.json.JSONArray

internal data class PatchProposal(
    val path: String,
    val content: String
)

internal const val MAX_BATCH_PATCH_INPUT_CHARS = 128 * 1024
internal const val MAX_BATCH_PATCH_FILES = 10
internal const val MAX_PATCH_CONTENT_CHARS = 64 * 1024

/**
 * Parses and validates the untrusted JSON proposal before any project file is read.
 * This function is deliberately independent of Android storage APIs.
 */
internal fun parseBatchPatchProposals(rawJson: String): List<PatchProposal> {
    require(rawJson.length <= MAX_BATCH_PATCH_INPUT_CHARS) {
        "Batch proposal exceeds the 128 KB input limit"
    }

    val array = JSONArray(rawJson)
    require(array.length() in 1..MAX_BATCH_PATCH_FILES) {
        "Provide between 1 and $MAX_BATCH_PATCH_FILES file replacements"
    }

    val seen = mutableSetOf<String>()
    return (0 until array.length()).map { index ->
        val item = array.optJSONObject(index)
            ?: throw IllegalArgumentException("Entry ${index + 1} must be a JSON object")

        require(item.length() == 2 && item.has("path") && item.has("content")) {
            "Entry ${index + 1} must contain exactly path and content"
        }

        val rawPath = item.opt("path") as? String
            ?: throw IllegalArgumentException("Entry ${index + 1} path must be a string")
        val path = rawPath.trim()
        require(isSafeProjectRelativePatchPath(path)) {
            "Entry ${index + 1} has an unsafe project-relative path"
        }
        require(seen.add(path)) { "Duplicate target path: $path" }

        val replacement = item.opt("content") as? String
            ?: throw IllegalArgumentException("Content for $path must be a string")
        require(replacement.length <= MAX_PATCH_CONTENT_CHARS) {
            "Replacement for $path exceeds 64 KB"
        }

        PatchProposal(path, replacement)
    }
}

internal fun isSafeProjectRelativePatchPath(path: String): Boolean {
    if (path.isBlank() || path.startsWith("/") || path.contains('\\') || '\u0000' in path) return false
    if (Regex("^[A-Za-z]:").containsMatchIn(path)) return false
    return path.split("/").all { segment ->
        segment.isNotBlank() && segment != "." && segment != ".."
    }
}
