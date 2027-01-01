package dev.pocketstudio.core.project

import java.util.concurrent.CancellationException

internal sealed class DirectoryReadResult<out T> {
    data class Success<T>(val entries: List<T>) : DirectoryReadResult<T>()
    data class Failure(val cause: Exception) : DirectoryReadResult<Nothing>()
}

/**
 * Preserves the distinction between an empty directory and an enumeration failure.
 * Cancellation is control flow and must never be converted into an ordinary failure.
 */
internal fun <T> readDirectorySafely(read: () -> List<T>): DirectoryReadResult<T> {
    return try {
        DirectoryReadResult.Success(read())
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (failure: Exception) {
        DirectoryReadResult.Failure(failure)
    }
}


internal data class SourceSummary(val path: String, val imports: List<String>, val declarations: List<String>)
internal data class ImportEdge(val fromPath: String, val toPath: String, val importText: String)

internal fun buildImportRelationships(sources: List<SourceSummary>, sourcePaths: List<String>): List<ImportEdge> {
    // Resolve candidate paths through a hash set instead of scanning every indexed
    // path for every import. Preserve the suffix list order as resolution priority.
    val availablePaths = sourcePaths.toHashSet()
    val edges = mutableListOf<ImportEdge>()
    sources.forEach { source ->
        source.imports.forEach { raw ->
            val target = when {
                raw.contains(" from ") -> raw.substringAfter(" from ").substringBefore(';').trim()
                raw.startsWith("from ") -> raw.substringAfter("from ").substringBefore(" import ").substringBefore(';').trim()
                raw.contains("require(") -> raw.substringAfter("require(").substringBefore(")").trim()
                raw.startsWith("import ") -> raw.substringAfter("import ").substringBefore(';').trim()
                else -> ""
            }.trim().trim('"', '\'')
            if (target.isBlank() || (!target.startsWith(".") && !raw.startsWith("from "))) return@forEach
            val parent = source.path.substringBeforeLast('/', "")
            val segments = (parent.split('/') + target.split('/')).toMutableList()
            val normalized = mutableListOf<String>()
            var escapedProjectRoot = false
            segments.forEach { part ->
                when (part) {
                    "", "." -> Unit
                    ".." -> {
                        if (normalized.isEmpty()) {
                            escapedProjectRoot = true
                        } else {
                            normalized.removeAt(normalized.lastIndex)
                        }
                    }
                    else -> normalized.add(part)
                }
            }
            // A relative import that climbs above the indexed project root must
            // never be resolved against a clamped, misleading in-project path.
            if (escapedProjectRoot) return@forEach
            val base = normalized.joinToString("/")
            val suffixes = listOf("", ".kt", ".kts", ".java", ".js", ".jsx", ".ts", ".tsx", ".py", ".go", ".rs", ".php", ".dart", ".swift", ".c", ".cpp", ".h", "/index.js", "/index.ts", "/index.tsx", "/__init__.py")
            val match = suffixes.firstNotNullOfOrNull { suffix ->
                (base + suffix).takeIf { it in availablePaths }
            }
            if (match != null && match != source.path) edges.add(ImportEdge(source.path, match, raw))
        }
    }
    return edges.distinctBy { Triple(it.fromPath, it.toPath, it.importText) }
        .sortedWith(compareBy<ImportEdge> { it.fromPath.lowercase() }.thenBy { it.toPath.lowercase() })
}

internal data class SymbolEntry(
    val name: String,
    val kind: String,
    val path: String,
    val declaration: String
)

internal fun buildSymbolLookup(sources: List<SourceSummary>): List<SymbolEntry> {
    val pattern = Regex("""\b(class|interface|object|enum|fun|function|def|struct|type|trait)\s+([A-Za-z_$][A-Za-z0-9_$]*)""")
    return sources.flatMap { source ->
        source.declarations.mapNotNull { declaration ->
            val match = pattern.find(declaration) ?: return@mapNotNull null
            SymbolEntry(
                name = match.groupValues[2],
                kind = match.groupValues[1],
                path = source.path,
                declaration = declaration
            )
        }
    }.distinctBy { Triple(it.name, it.kind, it.path) }
        .sortedWith(compareBy<SymbolEntry> { it.name.lowercase() }.thenBy { it.path.lowercase() })
}

/**
 * Converts a directory read result into entries for traversal. A failed root
 * enumeration aborts the scan; a failed nested enumeration is recorded so the
 * caller can retain an explicitly partial index.
 */
internal fun <T> entriesForProjectScan(
    directoryPath: String,
    result: DirectoryReadResult<ProjectScanDirectory<T>>,
    onIssue: (ProjectScanIssue) -> Unit
): ProjectScanDirectory<T> {
    return when (result) {
        is DirectoryReadResult.Success -> result.entries
        is DirectoryReadResult.Failure -> {
            if (directoryPath.isBlank()) {
                throw IllegalStateException("Unable to enumerate the selected project folder", result.cause)
            }
            onIssue(ProjectScanIssue(directoryPath, result.cause.message ?: result.cause.javaClass.simpleName))
            ProjectScanDirectory(emptyList(), truncated = true)
        }
    }
}
