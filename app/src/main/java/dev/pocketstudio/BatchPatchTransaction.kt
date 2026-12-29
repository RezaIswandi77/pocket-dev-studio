package dev.pocketstudio

/**
 * A reviewed replacement captured from the user's project.
 * The original content is retained for stale-file detection and best-effort rollback.
 */
internal data class BatchFilePatch(
    val path: String,
    val replacement: String,
    val original: String
)

/**
 * Narrow adapter around a document provider so transaction ordering and failure
 * handling can be tested without Android Storage Access Framework dependencies.
 */
internal interface BatchPatchFileAccess<T> {
    fun resolve(path: String): T?
    fun read(target: T): String?
    fun write(target: T, content: String)
}

/**
 * Applies reviewed replacements only after every target has been resolved and
 * re-read successfully. If a write fails, every attempted target is restored in
 * reverse order on a best-effort basis.
 *
 * This is deliberately not described as atomic: providers may partially write,
 * reject rollback, or expose provider-specific behavior.
 */
internal fun <T> applyReviewedBatchPatches(
    patches: List<BatchFilePatch>,
    access: BatchPatchFileAccess<T>
): Int {
    val resolved = patches.map { patch ->
        val target = access.resolve(patch.path)
            ?: error("Target disappeared: ${patch.path}")
        val current = access.read(target)
            ?: error("Cannot verify: ${patch.path}")
        if (current != patch.original) {
            error("File changed after review: ${patch.path}. Prepare the review again.")
        }
        Triple(target, patch, current)
    }

    val attempted = mutableListOf<Triple<T, BatchFilePatch, String>>()
    try {
        resolved.forEach { (target, patch, original) ->
            // Register before writing: a provider may truncate and then fail.
            attempted.add(Triple(target, patch, original))
            access.write(target, patch.replacement)
        }
    } catch (failure: Exception) {
        // Do not catch JVM Errors (for example OutOfMemoryError or AssertionError).
        // CancellationException is also an Exception; this synchronous adapter
        // does not suspend, so cancellation is not expected during provider I/O.
        val rollbackErrors = mutableListOf<Pair<String, Exception>>()
        attempted.asReversed().forEach { (target, patch, original) ->
            try {
                access.write(target, original)
            } catch (rollbackFailure: Exception) {
                rollbackErrors.add(patch.path to rollbackFailure)
            }
        }
        if (rollbackErrors.isNotEmpty()) {
            val failedPaths = rollbackErrors.joinToString { it.first }
            throw IllegalStateException(
                "Batch write failed: ${failure.message}. Rollback also failed for: $failedPaths",
                failure
            ).also { rollbackError ->
                rollbackErrors.forEach { (_, cause) -> rollbackError.addSuppressed(cause) }
            }
        }
        throw IllegalStateException(
            "Batch write failed; earlier writes were rolled back where possible: ${failure.message}",
            failure
        )
    }
    return resolved.size
}
