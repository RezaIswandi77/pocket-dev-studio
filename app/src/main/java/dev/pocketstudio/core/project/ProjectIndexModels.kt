package dev.pocketstudio.core.project

/**
 * Compact metadata extracted from a project manifest.
 */
internal data class ManifestInfo(val path: String, val summary: List<String>)

/**
 * Bounded, read-only snapshot of the selected project used by workspace features.
 */
internal data class ProjectScanIssue(val directoryPath: String, val message: String)

internal data class ProjectScanDirectory<T>(val entries: List<T>, val truncated: Boolean)

internal data class ProjectIndex(
    val files: List<String>,
    val extensionCounts: Map<String, Int>,
    val indicators: List<String>,
    val manifests: List<ManifestInfo>,
    val sourceContexts: List<SourceSummary>,
    val importEdges: List<ImportEdge>,
    val truncated: Boolean,
    val scanIssues: List<ProjectScanIssue> = emptyList()
)
