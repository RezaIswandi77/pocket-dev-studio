# Engineering Baseline

**Baseline date:** 2026-12-24  
**Branch:** `main`  
**Baseline commit:** `1ac81ba4eb3fa353690e3d45791c009a6d1d4ddd`

This file records the observed engineering baseline. It is not a production-readiness certification.

## Repository and build

| Area | Current state |
| --- | --- |
| Android build | One Gradle module: `:app` |
| Language | Kotlin |
| UI | Jetpack Compose |
| Android compile SDK | 35 |
| Minimum Android SDK | 26 |
| Java toolchain target | 17 |
| Android Gradle Plugin | 8.7.3 |
| Kotlin plugin | 2.0.21 |
| Gradle used in CI | 8.9 |
| Unit test framework | JUnit 4.13.2 |
| CI | GitHub Actions: manifest validation, unit tests, debug APK build, artifact upload |

## Existing isolated logic

The following source files are already outside `MainActivity.kt`:

- `ProjectIndexLogic.kt`: import relationship and symbol lookup helpers.
- `ProjectWorkflowLogic.kt`: heuristic task planning, prompt construction, verification-command suggestions.
- `SourceDiff.kt`: bounded line-diff calculation.
- `TermuxResultService.kt`: Android service receiving Termux command results.

Existing JVM unit tests cover project indexing, workflow logic, and source diff behavior.

## Main structural risk

At this baseline, `MainActivity.kt` is approximately 2,320 lines / 142 KB. It combines the Compose workspace with state management and several application/platform responsibilities, including document access, project inspection, persistence, AI provider calls, and terminal workflows.

The immediate engineering goal is not to create many packages or Gradle modules. It is to establish testable seams and extract responsibilities in small, behavior-preserving changes.

## Verified CI evidence

Workflow run [51452551839](https://github.com/RezaIswandi77/pocket-dev-studio./actions/runs/51452551839) for the baseline commit completed successfully.

Verified steps:

- Android manifest XML validation.
- JDK 17 setup.
- Android SDK platform and build-tools setup.
- `testDebugUnitTest`.
- `assembleDebug`.
- Debug APK artifact upload.

This proves those configured CI tasks succeeded for that commit. It does not prove device-level behavior, SAF compatibility across providers, release signing, security hardening, or complete functional correctness.

## Next engineering sequence

1. Establish repository hygiene and consistent text formatting.
2. Extract pure logic from the main activity and test it independently.
3. Introduce explicit interfaces/seams around Android storage and provider transport.
4. Add tests for failure paths, stale-file detection, and partial multi-file writes.
5. Add Android lint and review findings before making it a required quality gate.
6. Validate platform behavior on physical Android devices, including a low-memory device.

## Rules for updating this document

- Record commit SHAs and CI run links for verified claims.
- Distinguish automated checks from manual/device checks.
- Do not report test counts or coverage percentages unless the CI output provides them.
- Remove or revise stale statements when the source architecture changes.
