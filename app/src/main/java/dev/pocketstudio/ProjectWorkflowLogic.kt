package dev.pocketstudio

import dev.pocketstudio.core.project.ProjectIndex

internal data class AgentTaskStep(val title: String, val detail: String)
internal data class AgentTaskPlan(
    val goal: String,
    val steps: List<AgentTaskStep>,
    val candidatePaths: List<String>
)

internal fun buildAgentRequestPrompt(plan: AgentTaskPlan, contextBundle: String): String = buildString {
    appendLine("You are a careful software engineering assistant working on an existing project.")
    appendLine("TASK")
    appendLine(plan.goal)
    appendLine()
    appendLine("LOCAL PLAN (heuristic suggestions; verify independently)")
    plan.steps.forEachIndexed { index, step ->
        appendLine("${index + 1}. ${step.title}: ${step.detail}")
    }
    appendLine()
    appendLine("CANDIDATE FILES")
    if (plan.candidatePaths.isEmpty()) appendLine("No high-confidence file candidates were identified.")
    else plan.candidatePaths.forEach { appendLine("- $it") }
    appendLine()
    appendLine("REQUIRED BEHAVIOR")
    appendLine("- Inspect the supplied context before proposing changes.")
    appendLine("- Do not assume files or APIs that are not shown.")
    appendLine("- Explain assumptions, risks, missing context, and verification steps.")
    appendLine("- Prefer the smallest safe change; preserve existing project conventions.")
    appendLine("- Do not claim tests were run.")
    appendLine("- Return a JSON array only when proposing file replacements. Each item must have exactly: path (project-relative string), content (complete file content string). The content key is required by the patch review parser.")
    appendLine("- Only propose replacements for existing files. Do not include markdown fences around JSON.")
    appendLine("- If context is insufficient, ask for specific additional files instead of guessing.")
    appendLine()
    appendLine("PROJECT SOURCE CONTEXT")
    appendLine(contextBundle)
}.take(48_000)

/**
 * Ranks indexed files using simple token overlap and expands the shortlist
 * with directly connected imports. This is a heuristic, not semantic search.
 */
internal fun buildAgentTaskPlan(goal: String, index: ProjectIndex): AgentTaskPlan {
    val stopWords = setOf("the", "and", "for", "with", "from", "into", "this", "that", "buat", "untuk", "dengan", "yang", "dan", "pada", "dari", "agar", "bisa", "add", "fix", "make")
    val terms = Regex("[A-Za-z0-9_]{3,}")
        .findAll(goal.lowercase())
        .map { it.value }
        .filter { it !in stopWords }
        .distinct()
        .take(16)
        .toList()
    val sourceByPath = index.sourceContexts.associateBy { it.path }
    val scored = index.files.mapNotNull { path ->
        val source = sourceByPath[path]
        val searchable = buildString {
            append(path.lowercase()).append(' ')
            source?.declarations?.forEach { append(it.lowercase()).append(' ') }
            source?.imports?.forEach { append(it.lowercase()).append(' ') }
        }
        val matches = terms.count { term -> searchable.contains(term) }
        if (matches == 0) null else path to matches
    }.sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })
    val initial = scored.take(6).map { it.first }
    val connected = index.importEdges
        .filter { it.fromPath in initial || it.toPath in initial }
        .flatMap { listOf(it.fromPath, it.toPath) }
    val candidates = (initial + connected).distinct().take(8)
    val focus = if (candidates.isEmpty()) {
        "No high-confidence file candidates were found. Search the indexed paths and identify the entry point manually."
    } else {
        "Start with ${candidates.take(4).joinToString()}, then inspect directly connected imports before deciding the change boundary."
    }
    val steps = listOf(
        AgentTaskStep("Clarify acceptance criteria", "Translate the goal into observable behavior, edge cases, compatibility constraints and a definition of done."),
        AgentTaskStep("Inspect likely source files", focus),
        AgentTaskStep("Trace dependencies and risks", "Check callers, imported modules, tests, configuration and data contracts. The current import graph is heuristic and may be incomplete."),
        AgentTaskStep("Prepare a bounded change proposal", "Draft complete replacement content for affected existing files, or split new-file creation into a separately reviewed operation. Do not write files during planning."),
        AgentTaskStep("Review and verify", "Inspect every diff, approve changes explicitly, run focused tests or build commands, then review the resulting Git diff.")
    )
    return AgentTaskPlan(goal.trim().take(500), steps, candidates)
}

internal fun buildVerificationCommands(index: ProjectIndex): List<String> {
    val paths = index.files.map { it.lowercase() }.toSet()
    val commands = linkedSetOf<String>()
    commands.add("git diff --check")

    if ("gradlew" in paths) {
        commands.add("./gradlew test")
        if (paths.any { it.endsWith("app/build.gradle") || it.endsWith("app/build.gradle.kts") }) {
            commands.add("./gradlew :app:assembleDebug")
        }
    } else if (paths.any { it.endsWith("build.gradle") || it.endsWith("build.gradle.kts") }) {
        commands.add("gradle test")
    }

    val packageManager = when {
        "pnpm-lock.yaml" in paths -> "pnpm"
        "yarn.lock" in paths -> "yarn"
        else -> "npm"
    }
    val packageManifest = index.manifests.firstOrNull { it.path.substringAfterLast('/').equals("package.json", true) }
    val scripts = packageManifest?.summary.orEmpty()
        .mapNotNull { line ->
            Regex("^script ([A-Za-z0-9:_-]+):").find(line)?.groupValues?.get(1)
        }.toSet()
    listOf("test", "lint", "typecheck", "build").filter { it in scripts }.forEach { script ->
        commands.add(
            when {
                packageManager == "yarn" -> "yarn $script"
                packageManager == "pnpm" -> "pnpm run $script"
                else -> "npm run $script"
            }
        )
    }

    if ("pom.xml" in paths) commands.add("mvn test")
    if ("cargo.toml" in paths) commands.add("cargo test")
    if (paths.any { it == "pyproject.toml" || it.endsWith("/pyproject.toml") } ||
        paths.any { it == "pytest.ini" || it.endsWith("/pytest.ini") }) {
        commands.add("python -m pytest")
    }
    if ("pubspec.yaml" in paths) {
        commands.add("flutter analyze")
        if (paths.any { it.startsWith("test/") }) commands.add("flutter test")
    }
    return commands.take(8)
}
