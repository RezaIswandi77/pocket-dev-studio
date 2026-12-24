# Engineering Guide

> A practical map of implementation maturity, trust boundaries, and the verification work required before Pocket Dev Studio can be treated as a dependable mobile development environment.

**Project status:** Active development  
**Scope:** Android application, local project workflows, optional remote AI integration, and Termux bridge  
**Last reviewed:** 2026-12-24

This guide is deliberately conservative. A feature being described in the README is not the same as having complete automated coverage or verified behavior across Android devices and storage providers.

## 1. Product and architecture at a glance

Pocket Dev Studio is a native Android workspace designed around constrained-device realities. The current application is a single Gradle module, `:app`.

The documented workflow has four major zones:

1. **Local workspace:** Compose UI, editor, tabs, drafts, and Android Storage Access Framework (SAF) operations.
2. **Local project intelligence:** bounded project indexing, manifest inspection, heuristic symbol/import analysis, task planning, and read-only context composition.
3. **Optional remote assistance:** an editable prompt is sent to a developer-selected OpenAI-compatible provider only after an explicit action; returned text is untrusted.
4. **Reviewed execution:** proposed file replacements are reviewed and stale-checked before approval; terminal and Git commands are prepared for inspection and require confirmation in Termux.

See [Architecture Notes](./ARCHITECTURE.md), [ADR 0001](./decisions/0001-bounded-context-and-reviewed-execution.md), and [ADR 0002](./decisions/0002-incremental-architecture-boundaries.md).

## 2. Feature maturity matrix

The matrix separates documented implementation from verification evidence. "Implemented / documented" means the project documentation describes an existing workflow; it does not mean every edge case is covered.

| Capability | Documented state | Evidence currently established | Important gap |
|---|---|---|---|
| Native editor and tabs | Implemented / documented | Included in application; CI debug build passed for recorded commit | Device-level editing, lifecycle, and recovery tests |
| SAF file and folder operations | Implemented / documented | CI build only | Provider compatibility, permission loss, rename/delete edge cases |
| Bounded project indexing | Implemented / documented | CI build only | Scan-limit, exclusion, cancellation, and large-tree tests |
| Manifest and source inspection | Implemented / documented | CI build only | Parser edge cases; heuristics can miss syntax and relationships |
| Read-only context builder | Implemented / documented | CI build only | Budget enforcement, encoding, and sensitive-content review |
| Heuristic task planner | Implemented / documented | CI build only | Ranking quality and false-positive/negative evaluation |
| AI request and provider integration | Implemented / documented | CI build only | Provider compatibility, timeout/cancellation, malformed response tests |
| Reviewed single/multi-file proposals | Implemented / documented | CI build only | Path fuzzing, stale-file races, partial write and rollback tests |
| Termux command bridge | Implemented / documented | CI build only | Permission denial, cancellation, output truncation, result delivery |
| Git command preparation | Implemented / documented | CI build only | Integration tests against temporary repositories; destructive-command safeguards |
| Project-aware verification suggestions | Implemented / documented | CI build only | Manifest/script detection accuracy and command quoting tests |

### Evidence currently available

The current CI workflow validates the Android manifest, sets up JDK 17 and Android SDK 35, runs `testDebugUnitTest`, runs Android Lint via `lintDebug`, builds the debug APK via `assembleDebug`, and uploads verification reports separately from the APK.

The workflow completed successfully for PR #3 at source commit [`395e8bda`](https://github.com/RezaIswandi77/pocket-dev-studio/commit/395e8bdaa99e39f1033b2186fae31de399fae274). See [workflow run #51527317920](https://github.com/RezaIswandi77/pocket-dev-studio/actions/runs/51527317920). This establishes that those configured checks and artifact uploads passed for that commit. It does **not** reveal complete test coverage, prove every feature above, or establish behavior on a physical device.

## 3. Trust boundaries

| Boundary | Trust assumption | Required control |
|---|---|---|
| Project files → local index | Project contents may be large, malformed, or adversarial | Bounded reads, path validation, cancellation, safe error handling |
| Local context → remote provider | Source may contain secrets or private information | Explicit send, visible/editable prompt, user review before transmission |
| Provider response → patch review | Model output is untrusted data | Strict parsing, target validation, diff preview, no automatic application |
| Reviewed proposal → storage | Files may change after review; providers may fail | Re-read originals, compare before write, report partial failure honestly |
| UI → Termux | Commands can alter or destroy user data | Visible command, working-directory review, explicit confirmation |
| Git helper → repository | Git operations may change branches or remote state | Prepare commands for review; never imply command preparation equals execution |

### Non-negotiable invariants

- No source context is sent to a remote AI provider without an explicit user action.
- Provider output never has authority to modify files by itself.
- A target changed after review must not be silently overwritten.
- A multi-file write must never be described as atomic.
- A command suggestion or prepared command must not be described as executed.
- Secrets must not be included in prompts, logs, screenshots, or commits.

These invariants should be protected by tests, not only by UI wording.

## 4. Verification strategy

Use a test pyramid: fast pure-logic tests first, Android boundary tests next, and a smaller set of end-to-end device checks last.

### Layer A — Pure Kotlin unit tests

Prioritize deterministic logic that should not need an Android device:

- Project scan filtering, depth/file limits, and extension classification.
- Import relationship extraction and symbol lookup.
- Task-planner ranking and candidate caps.
- Verification-command suggestion rules and quoting.
- Diff generation, line boundaries, and replacement parsing.
- Path normalization and rejection rules.

These tests should use small fixtures with explicit expected outputs. Include empty files, malformed manifests, Unicode paths, duplicate symbols, deep trees, generated folders, and oversized input.

### Layer B — Android boundary tests

Test behavior that crosses Android APIs using controlled fakes where possible, then validate representative cases on devices:

- SAF query/read/write behavior.
- Permission revocation and inaccessible URIs.
- Create, rename, delete, and Save As failures.
- Draft recovery across activity recreation and process death.
- Keystore credential persistence and invalidation.
- Termux intent availability, permission denial, cancellation, and result delivery.

A fake provider is useful for deterministic tests but cannot replace real-provider compatibility checks.

### Layer C — Workflow and integration tests

Test the dangerous transitions explicitly:

1. A reviewed target changes before approval: write is rejected.
2. A patch includes traversal, absolute, duplicate, or missing paths: proposal is rejected.
3. A provider returns malformed or unexpected content: no file is changed.
4. A multi-file operation fails after an earlier write: partial state and rollback result are reported accurately.
5. The user cancels a terminal command: no command is executed.
6. A Termux result is missing, delayed, or truncated: the UI reports an explicit state.
7. Git working tree contains uncommitted changes: prepared branch/pull operations surface the risk before execution.

### Layer D — Device validation

Maintain a small manual matrix across:

- Low-memory Android device (target class around 4 GB RAM).
- Android versions supported by the project.
- Internal storage and at least one document-provider-backed folder.
- Termux installed/configured and Termux unavailable.
- Offline editing and interrupted network during AI requests.

Record device model, Android version, free storage, test scenario, result, and known issue. Do not infer device compatibility from a successful CI build.

## 5. Release and quality gates

Before calling a build a candidate for wider use, require:

- [ ] Clean checkout builds with the documented JDK and Android SDK.
- [ ] `testDebugUnitTest` passes and test reports are retained.
- [ ] Android Lint findings are reviewed and relevant issues resolved or documented.
- [ ] Debug APK installs and launches on a physical device.
- [ ] Core editor and SAF workflows pass on the target device.
- [ ] Patch review rejects unsafe paths and stale targets.
- [ ] Partial multi-file failure is surfaced without overstating rollback guarantees.
- [ ] AI request cancellation, timeout, and malformed responses are handled.
- [ ] Termux permission denial and user cancellation are safe.
- [ ] No credentials or sensitive source context are written to logs or repository files.
- [ ] Known limitations and tested device matrix are published.

A green build is one gate, not a release verdict.

## 6. Recommended implementation order

1. **Protect pure logic:** expand tests around extracted project/workflow/diff logic.
2. **Harden file mutation:** test path validation, stale checks, partial failure, and rollback reporting.
3. **Stabilize platform boundaries:** isolate SAF, Keystore, and Termux behavior behind small testable interfaces.
4. **Validate remote AI:** strict response parsing, cancellation, timeouts, and provider error states.
5. **Measure on device:** memory, startup, scan latency, editor responsiveness, and thermal behavior.
6. **Refactor incrementally:** follow ADR 0002; do not split Gradle modules until boundaries and dependency direction are proven.

## 7. Architecture quality rules

- Keep pure domain logic independent of Compose and Android framework classes where practical.
- Keep Android-specific behavior behind explicit platform boundaries.
- Avoid introducing abstractions without a real testing or ownership benefit.
- Keep file operations and terminal execution separate from AI response parsing.
- Treat documentation as a description of observed source behavior; update it after code changes.
- Record failed and skipped checks as clearly as successful checks.

## 8. Current maturity statement

Pocket Dev Studio is an actively developed Android engineering workspace with documented editor, project-inspection, AI-assisted review, and Termux workflows. A CI snapshot confirms that the configured JVM unit-test task and debug build passed for one recorded commit.

The project is **not yet demonstrated to be a complete laptop replacement, production-hardened IDE, autonomous coding agent, or device-verified release**. The next maturity step is not adding more feature labels; it is increasing test depth and proving the most failure-sensitive boundaries on real Android hardware.
