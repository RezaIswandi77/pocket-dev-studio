# ADR 0002: Incremental Architecture Boundaries

- **Status:** Accepted
- **Date:** 2026-12-24
- **Scope:** Android application source organization
- **Decision owners:** Project maintainer

## Context

The application currently has a single Android app module. Its main entry point, `MainActivity.kt`, contains the Compose workspace, UI state, document and Storage Access Framework operations, project inspection, terminal integration, AI provider communication, and persistence helpers.

The file is approximately 2,320 lines. This concentration increases the cost of review and makes behavior harder to test in isolation. Splitting the file mechanically or introducing multiple Gradle modules before stable boundaries exist would add churn and build complexity without necessarily improving design.

## Decision

Refactor incrementally inside the existing `:app` module first. Extract code by responsibility and observable contract, not by arbitrary line count.

The intended package boundaries are:

| Package | Responsibility | Allowed dependencies |
| --- | --- | --- |
| `core/model` | Plain domain models and result types | Kotlin standard library |
| `core/project` | Project indexing, import relationships, symbol lookup, bounded context | `core/model` |
| `core/workflow` | Task planning and verification-command suggestions | `core/model`, `core/project` |
| `core/diff` | Pure diff and patch-review calculations | Kotlin standard library |
| `data/editor` | Draft serialization and editor-document persistence | Android storage abstractions at the boundary |
| `platform/storage` | SAF and Android document-provider operations | Android framework / DocumentFile |
| `platform/terminal` | Termux intent and result integration | Android framework |
| `platform/ai` | Provider transport and credential storage | Android framework / JSON |
| `feature/workspace` | Compose workspace screens and UI state | Domain-facing interfaces and UI models |
| `app` | Application entry point and dependency composition | Feature and platform assembly |

These are target boundaries, not a claim that all packages already exist. Keep the current single-module build until there is a demonstrated need for separate Gradle modules.

## Migration rules

1. Extract pure Kotlin logic before Android-dependent operations.
2. Keep each extraction behavior-preserving and small enough to review.
3. Add or update tests before or alongside moving logic.
4. Avoid changing user-facing behavior in a structural refactor.
5. Keep Android framework types out of pure domain functions where practical.
6. Do not introduce a dependency-injection framework solely to support the refactor.
7. Use constructor/function parameters for dependencies at first; revisit composition only after seams are stable.
8. Do not create interfaces for one implementation unless they represent a real boundary or enable meaningful testing.
9. Preserve explicit user approval for file writes and terminal commands.
10. Update architecture documentation only after source code matches the described state.

## Completion criteria for an extraction

- The extracted unit has one clear responsibility.
- Its inputs and outputs are explicit.
- Pure logic can be tested without Android runtime dependencies where practical.
- Call sites remain straightforward; no service-locator or global mutable state is introduced.
- Existing unit tests pass.
- Debug APK builds successfully.
- Relevant manual/device checks are recorded when Android platform behavior is involved.

## Consequences

### Benefits

- Lower-risk refactoring with a continuously buildable application.
- Better isolation of business rules from Compose and Android APIs.
- More focused unit tests and code review.
- No premature multi-module Gradle complexity.

### Trade-offs

- The application remains a single Gradle module during the first stages.
- Some Android-specific logic will remain difficult to test until explicit platform seams are introduced.
- The main activity will shrink gradually rather than through a one-time rewrite.
