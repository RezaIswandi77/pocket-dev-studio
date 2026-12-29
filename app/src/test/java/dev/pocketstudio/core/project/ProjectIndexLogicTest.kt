package dev.pocketstudio.core.project

import org.junit.Assert.assertEquals
import org.junit.Test

class ProjectIndexLogicTest {
    @Test
    fun resolvesRelativeImportsAgainstSourceDirectory() {
        val sources = listOf(
            SourceSummary("src/ui/Home.kt", listOf("import ../data/Store"), emptyList())
        )
        val edges = buildImportRelationships(sources, listOf("src/data/Store.kt", "src/ui/Home.kt"))
        assertEquals(
            listOf(ImportEdge("src/ui/Home.kt", "src/data/Store.kt", "import ../data/Store")),
            edges
        )
    }

    @Test
    fun ignoresUnresolvedAndExternalImports() {
        val sources = listOf(
            SourceSummary("src/Main.kt", listOf("import androidx.compose.ui.Modifier", "import ./Missing"), emptyList())
        )
        assertEquals(emptyList<ImportEdge>(), buildImportRelationships(sources, listOf("src/Main.kt")))
    }

    @Test
    fun deduplicatesAndSortsImportEdges() {
        val sources = listOf(
            SourceSummary("src/B.kt", listOf("import ./A", "import ./A"), emptyList()),
            SourceSummary("src/A.kt", emptyList(), emptyList())
        )
        assertEquals(
            listOf(ImportEdge("src/B.kt", "src/A.kt", "import ./A")),
            buildImportRelationships(sources, listOf("src/B.kt", "src/A.kt"))
        )
    }


    @Test
    fun rejectsRelativeImportsThatEscapeProjectRoot() {
        val sources = listOf(
            SourceSummary("src/ui/Home.kt", listOf("import ../../../../outside/Secret"), emptyList())
        )
        val paths = listOf("outside/Secret.kt", "src/ui/Home.kt")

        assertEquals(emptyList<ImportEdge>(), buildImportRelationships(sources, paths))
    }

    @Test
    fun resolvesRelativeImportsThatReachProjectRootWithoutEscapingIt() {
        val sources = listOf(
            SourceSummary("src/ui/Home.kt", listOf("import ../../shared/Store"), emptyList())
        )
        val paths = listOf("shared/Store.kt", "src/ui/Home.kt")

        assertEquals(
            listOf(ImportEdge("src/ui/Home.kt", "shared/Store.kt", "import ../../shared/Store")),
            buildImportRelationships(sources, paths)
        )
    }

    @Test
    fun prefersExactPathBeforeExtensionFallbacks() {
        val sources = listOf(
            SourceSummary("src/Main.kt", listOf("import ./Widget"), emptyList())
        )
        val paths = listOf("src/Widget.kt", "src/Widget", "src/Main.kt")

        assertEquals(
            listOf(ImportEdge("src/Main.kt", "src/Widget", "import ./Widget")),
            buildImportRelationships(sources, paths)
        )
    }

    @Test
    fun symbolLookupExtractsKindsSortsNamesAndKeepsDifferentFiles() {
        val sources = listOf(
            SourceSummary("z/Second.kt", emptyList(), listOf("class Zebra", "fun alpha()")),
            SourceSummary("a/First.kt", emptyList(), listOf("interface Beta", "class Zebra"))
        )
        val symbols = buildSymbolLookup(sources)
        assertEquals(listOf("alpha", "Beta", "Zebra", "Zebra"), symbols.map { it.name })
        assertEquals(listOf("fun", "interface", "class", "class"), symbols.map { it.kind })
        assertEquals(listOf("a/First.kt", "z/Second.kt"), symbols.filter { it.name == "Zebra" }.map { it.path })
    }

    @Test
    fun symbolLookupDeduplicatesSameSymbolInSameFile() {
        val sources = listOf(
            SourceSummary("src/A.kt", emptyList(), listOf("class Widget", "class Widget"))
        )
        assertEquals(1, buildSymbolLookup(sources).size)
    }
}
