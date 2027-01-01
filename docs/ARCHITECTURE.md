# Pocket Dev Studio — Architecture Notes

> This document describes the current product boundaries and data flow. It intentionally distinguishes local heuristics from compiler-grade tooling and AI provider behavior.

## System overview

```mermaid
flowchart TD
    UI[Jetpack Compose UI]
    EDIT[Editor + SAF file access]
    INDEX[Bounded project index]
    CTX[Read-only context builder]
    PLAN[Local heuristic task planner]
    PROMPT[Editable AI request composer]
    PROVIDER[Optional HTTPS AI provider]
    REVIEW[Diff and patch review]
    WRITE[Explicit file replacement]
    TERMUX[Optional Termux bridge]
    GIT[Reviewed Git command preparation]

    UI --> EDIT
    UI --> INDEX
    INDEX --> CTX
    INDEX --> PLAN
    CTX --> PROMPT
    PLAN --> PROMPT
    PROMPT -->|User explicitly sends| PROVIDER
    PROVIDER -->|Untrusted proposed text| REVIEW
    REVIEW -->|User approves| WRITE
    UI --> TERMUX
    UI --> GIT
```

## Current source organization

The application is currently a single Gradle module (`:app`). The following logic has already been extracted from the main activity:

- `ProjectIndexLogic.kt`: import relationship and symbol lookup helpers.
- `ProjectWorkflowLogic.kt`: heuristic task planning and verification-command suggestions.
- `SourceDiff.kt`: bounded line-diff calculation.
- `TermuxResultService.kt`: Android service receiving Termux results.

The Compose workspace and several application/platform responsibilities still reside in `MainActivity.kt`. The intended incremental package boundaries and migration rules are recorded in [ADR 0002](./decisions/0002-incremental-architecture-boundaries.md). SAF write and replacement limitations are recorded in [ADR 0003](./decisions/0003-saf-write-atomicity.md); local-data backup exclusions are recorded in [ADR 0004](./decisions/0004-private-data-backup-policy.md). Target package names in that decision are a migration plan, not a description of packages already implemented.

## Core boundaries

| Component | Runs where | Responsibility |
| --- | --- | --- |
| Compose UI | Android app | Workspace navigation and explicit user actions |
| Editor | Android app | Text editing, tabs, draft recovery, and SAF operations |
| Project index | Local app process | Bounded file, manifest, symbol, and import inspection |
| Context builder | Local app process | Read-only bundle of a target and direct import neighbors |
| Task planner | Local app process | Heuristic ranking of likely relevant source files |
| AI request composer | Local app process | Builds an editable prompt from task plan and bounded context |
| AI provider | Configured remote HTTPS endpoint | Optional model inference after explicit send |
| Patch review | Android app | Displays proposed changes and verifies originals before writing |
| Termux bridge | Separate Termux app | Runs a command only after explicit review and confirmation |

## AI-assisted change lifecycle

```mermaid
sequenceDiagram
    actor Developer
    participant App as Pocket Dev Studio
    participant FS as Android Storage
    participant AI as Configured AI Provider

    Developer->>App: Select project and goal
    App->>FS: Read bounded project context
    FS-->>App: Selected source and metadata
    App-->>Developer: Show plan and context
    Developer->>App: Review/edit prompt
    Developer->>AI: Explicitly send prompt
    AI-->>App: Proposed response
    App-->>Developer: Show proposal as untrusted text
    Developer->>App: Review target files and diff
    App->>FS: Re-read originals and compare
    FS-->>App: Current file contents
    App-->>Developer: Show final review
    Developer->>App: Explicitly approve
    App->>FS: Write approved replacements
```

The app does not automatically apply model output. A provider response must pass the existing proposal and review workflow.

## Bounded inspection budgets

Current documented limits are deliberately conservative:

| Operation | Bound |
| --- | --- |
| Project scan | 600 files / 10 directory levels |
| Manifest inspection | 12 files / 12 KB each / 48 KB total |
| Source context extraction | 80 files / 16 KB each / 512 KB total |
| Visible symbol matches | 80 |
| Context bundle | 8 files / 8 KB each / 32 KB total |
| Task planner candidates | Up to 8 selected paths after neighbor expansion |
| Multi-file proposal | 1–10 files / 64 KB per replacement |

These limits are implementation safeguards, not performance guarantees across all Android devices or storage providers.

## Trust and safety boundaries

### Local operations
- Editor drafts, terminal state, and AI provider preferences are stored in app-private SharedPreferences and excluded from Android cloud backup and device transfer by explicit rules. Unsaved drafts and provider settings therefore do not migrate through Android backup; see [ADR 0004](./decisions/0004-private-data-backup-policy.md).
- Project indexing and context construction are read-only.
- File changes require explicit review and approval.
- The app re-reads targets before writing to detect changes after review.
- Multi-file writes are sequential, with best-effort rollback; they are not atomic transactions.

### External AI
- The developer chooses the provider, base URL, and model.
- Sending a prompt transmits the included source context to that provider.
- Remove secrets and sensitive data before sending.
- Provider output is untrusted until reviewed.
- API credentials are encrypted with Android Keystore (AES-GCM) in app-private preferences.

### Terminal and Git
- Termux is a separately installed dependency.
- Commands require confirmation; quick actions only prepare command text.
- Git credentials remain managed by Termux.
- A reviewed command can still have destructive effects; inspect working-tree state before execution.

## Known limitations

- Syntax coloring is lightweight regex-based highlighting, not a parser or LSP.
- Import mapping is heuristic and supports selected relative-import patterns.
- The task planner is not an autonomous agent or model.
- The app does not bundle a local language model.
- Storage-provider behavior varies; some operations may be rejected.
- SAF does not provide a portable atomic-replace contract for arbitrary providers. A failed direct write may leave the destination partially modified; see [ADR 0003](./decisions/0003-saf-write-atomicity.md).
- Android storage URIs are not automatically converted into Termux paths.

## Verification priorities

1. Automated tests for SAF read/write behavior across providers.
2. Tests for path validation, stale-file detection, and patch rollback.
3. Tests for AI response parsing and provider compatibility.
4. Tests for Termux permission handling and command-result delivery.
5. Device benchmarks for memory, latency, thermal behavior, and storage use.
6. End-to-end verification on a low-memory Android device.

## Source of truth

Source code and tests define actual behavior. Treat this document as a maintained architecture map, not a guarantee that every planned capability is complete.
