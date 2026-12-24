package dev.pocketstudio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectWorkflowLogicTest {
    private fun index(
        files: List<String>,
        sources: List<SourceSummary> = emptyList(),
        edges: List<ImportEdge> = emptyList(),
        manifests: List<ManifestInfo> = emptyList()
    ) = ProjectIndex(
        files = files,
        extensionCounts = emptyMap(),
        indicators = emptyList(),
        manifests = manifests,
        sourceContexts = sources,
        importEdges = edges,
        truncated = false
    )

    @Test
    fun plannerRanksPathAndDeclarationMatchesAndExpandsImports() {
        val project = index(
            files = listOf("src/ui/EditorScreen.kt", "src/data/EditorStore.kt", "README.md", "src/App.kt"),
            sources = listOf(
                SourceSummary("src/ui/EditorScreen.kt", listOf("import ../data/EditorStore"), listOf("class EditorScreen")),
                SourceSummary("src/data/EditorStore.kt", emptyList(), listOf("class EditorStore")),
                SourceSummary("src/App.kt", emptyList(), listOf("class App"))
            ),
            edges = listOf(
                ImportEdge("src/ui/EditorScreen.kt", "src/data/EditorStore.kt", "import ../data/EditorStore")
            )
        )

        val plan = buildAgentTaskPlan("Improve editor screen", project)

        assertEquals("Improve editor screen", plan.goal)
        assertEquals(listOf("src/ui/EditorScreen.kt", "src/data/EditorStore.kt"), plan.candidatePaths)
        assertEquals(5, plan.steps.size)
    }

    @Test
    fun plannerCapsGoalAndReturnsFallbackWhenNoFilesMatch() {
        val plan = buildAgentTaskPlan("x".repeat(600), index(listOf("README.md")))

        assertEquals(500, plan.goal.length)
        assertTrue(plan.candidatePaths.isEmpty())
        assertTrue(plan.steps[1].detail.contains("No high-confidence"))
    }

    @Test
    fun promptIncludesTaskPlanAndContextAndStaysBounded() {
        val plan = AgentTaskPlan(
            goal = "Add editor search",
            steps = listOf(AgentTaskStep("Inspect", "Review call sites")),
            candidatePaths = listOf("src/Editor.kt")
        )

        val prompt = buildAgentRequestPrompt(plan, "source context")

        assertTrue(prompt.contains("Add editor search"))
        assertTrue(prompt.contains("src/Editor.kt"))
        assertTrue(prompt.contains("source context"))
        assertTrue(prompt.contains("Do not claim tests were run."))
        assertTrue(prompt.contains("path (project-relative string), content (complete file content string)"))
        assertTrue(prompt.contains("content key is required by the patch review parser"))
        assertTrue(!prompt.contains("replacement (complete file content string)"))
        assertTrue(prompt.length <= 48_000)
    }

    @Test
    fun verificationCommandsDetectGradleWrapperAndAppModule() {
        val commands = buildVerificationCommands(
            index(listOf("gradlew", "app/build.gradle.kts", "src/Main.kt"))
        )

        assertEquals(
            listOf("git diff --check", "./gradlew test", "./gradlew :app:assembleDebug"),
            commands
        )
    }

    @Test
    fun verificationCommandsUseDetectedPackageManagerScripts() {
        val commands = buildVerificationCommands(
            index(
                files = listOf("package.json", "pnpm-lock.yaml", "src/index.ts"),
                manifests = listOf(
                    ManifestInfo("package.json", listOf("script test: vitest", "script lint: eslint", "script build: vite build"))
                )
            )
        )

        assertEquals(
            listOf("git diff --check", "pnpm run test", "pnpm run lint", "pnpm run build"),
            commands
        )
    }

    @Test
    fun verificationCommandsDetectsPythonAndFlutterChecks() {
        val python = buildVerificationCommands(index(listOf("pyproject.toml", "src/main.py")))
        assertTrue(python.contains("python -m pytest"))

        val flutter = buildVerificationCommands(index(listOf("pubspec.yaml", "test/widget_test.dart")))
        assertTrue(flutter.contains("flutter analyze"))
        assertTrue(flutter.contains("flutter test"))
    }

    private fun patchJson(vararg entries: Pair<String, String>): String =
        org.json.JSONArray().apply {
            entries.forEach { (path, replacement) ->
                put(org.json.JSONObject().put("path", path).put("content", replacement))
            }
        }.toString()

    @Test
    fun parsesValidBatchAndPreservesReplacementContent() {
        val proposals = parseBatchPatchProposals(
            patchJson("src/Main.kt" to "fun main() {}")
        )

        assertEquals(listOf(PatchProposal("src/Main.kt", "fun main() {}")), proposals)
    }

    @Test
    fun rejectsMalformedJson() {
        org.junit.Assert.assertThrows(Exception::class.java) {
            parseBatchPatchProposals("[")
        }
    }

    @Test
    fun rejectsAbsoluteTraversalAndMalformedPaths() {
        val unsafePaths = listOf(
            "/etc/passwd",
            "../outside.txt",
            "src/../../outside.txt",
            "src\\\\..\\\\secret.txt",
            "src//Main.kt",
            "src/./Main.kt",
            "C:/Windows/system.ini",
            "   "
        )

        unsafePaths.forEach { path ->
            org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
                parseBatchPatchProposals(patchJson(path to "content"))
            }
        }
    }

    @Test
    fun acceptsNestedProjectRelativePaths() {
        assertEquals(
            true,
            isSafeProjectRelativePatchPath("app/src/main/MainActivity.kt")
        )
    }

    @Test
    fun rejectsDuplicateTargets() {
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            parseBatchPatchProposals(
                patchJson("src/Main.kt" to "first", "src/Main.kt" to "second")
            )
        }
    }

    @Test
    fun rejectsMoreThanTenFiles() {
        val entries = (1..11).map { "src/File$it.kt" to "content" }.toTypedArray()

        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            parseBatchPatchProposals(patchJson(*entries))
        }
    }

    @Test
    fun acceptsTenFiles() {
        val entries = (1..10).map { "src/File$it.kt" to "content" }.toTypedArray()

        assertEquals(10, parseBatchPatchProposals(patchJson(*entries)).size)
    }

    @Test
    fun rejectsReplacementOver64KiB() {
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            parseBatchPatchProposals(patchJson("src/Large.kt" to "x".repeat(64 * 1024 + 1)))
        }
    }

    @Test
    fun rejectsInputOver128KiB() {
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            parseBatchPatchProposals(patchJson("src/Large.kt" to "x".repeat(128 * 1024)))
        }
    }

    @Test
    fun rejectsNonStringFieldsAndUnexpectedProperties() {
        val nonString = org.json.JSONArray().put(
            org.json.JSONObject().put("path", 42).put("content", "text")
        ).toString()
        val extraField = org.json.JSONArray().put(
            org.json.JSONObject().put("path", "src/Main.kt").put("content", "text").put("note", "extra")
        ).toString()

        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            parseBatchPatchProposals(nonString)
        }
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            parseBatchPatchProposals(extraField)
        }
    }
}
