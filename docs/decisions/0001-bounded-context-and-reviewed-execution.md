# ADR 0001: Bounded Local Context and Human-Approved File Changes

- **Status:** Accepted (documented workflow is present; automated verification remains incomplete)
- **Date:** 2026-12-24
- **Scope:** Pocket Dev Studio
- **Decision owners:** Project maintainer

## Context

Pocket Dev Studio targets Android devices with limited memory, storage, and input ergonomics. It also integrates with optional remote AI providers and a separately installed Termux environment.

A conventional desktop-IDE architecture or unrestricted autonomous agent would create avoidable risks on constrained mobile hardware: unbounded project scans, excessive context transmission, silent file mutation, and opaque command execution.

## Decision

### 1. Keep core inspection local and bounded

Project indexing, manifest inspection, symbol extraction, import mapping, task planning, and context construction run locally in the app process.

The documented implementation budgets are:

| Operation | Bound |
| --- | --- |
| Project scan | 600 files / 10 directory levels |
| Manifest inspection | 12 files / 12 KB each / 48 KB total |
| Source context extraction | 80 files / 16 KB each / 512 KB total |
| Visible symbol matches | 80 |
| Context bundle | 8 files / 8 KB each / 32 KB total |
| Task planner candidates | Up to 8 paths after neighbor expansion |
| Multi-file proposal | 1–10 files / 64 KB per replacement |

These are safety/resource bounds, not device-independent performance guarantees.

### 2. Treat local planning as heuristic, not autonomous intelligence

The task planner ranks candidate paths using local signals such as goal terms, declarations, and imports. The context builder prepares a bounded, read-only bundle.

Neither component is a compiler, language server, complete dependency graph, or autonomous agent. Dynamic imports, aliases, generated code, and framework-specific conventions may be missed.

### 3. Make external AI transmission explicit

The developer chooses the provider, base URL, and model. The request composer produces an editable prompt. Source context is transmitted only after the developer explicitly sends the request.

Provider output is treated as untrusted proposed text. The app does not silently apply model output.

The developer remains responsible for removing secrets and sensitive data before sending source context to a remote provider.

### 4. Require review before file replacement

Before writing a proposed change, the app presents the target and proposed content for review. It re-reads the original target and compares it with the reviewed version to detect stale-file changes.

Multi-file replacement is sequential, not atomic. If a later write fails, the app attempts best-effort rollback of earlier writes. Storage-provider behavior can vary, so this must not be represented as a transactional guarantee.

### 5. Keep terminal execution separate and deliberate

Termux is an optional, separately installed execution environment. Pocket Dev Studio prepares command text and requires the developer to inspect and confirm it before execution.

Quick actions populate the command editor; they do not execute commands automatically. Git controls likewise prepare reviewed commands. Git credentials remain managed by Termux rather than being stored by Pocket Dev Studio.

## Consequences

### Benefits

- Resource use is bounded by explicit scan and context limits.
- Project inspection and prompt preparation can occur without a remote AI call.
- The developer can inspect source context before transmission.
- AI output does not directly become file changes.
- Stale-file detection reduces the chance of overwriting edits made after review.
- Terminal commands remain visible and require confirmation.

### Trade-offs and limitations

- Heuristic source analysis is less complete than compiler or language-server analysis.
- Bounded scans may omit relevant files in large projects.
- Remote AI use still depends on provider availability, compatibility, network quality, and provider-side handling of submitted source.
- Android Storage Access Framework providers differ in supported operations.
- Sequential writes and best-effort rollback cannot guarantee atomic multi-file changes.
- Termux must be installed and configured separately; Android storage URIs are not automatically translated to Termux paths.
- No local language model is bundled in the application.

## Verification required

Before treating these controls as robust across devices and storage providers, add automated tests for:

1. Scan limits and exclusion rules.
2. SAF file read/write behavior across representative providers.
3. Unsafe path rejection and duplicate target rejection.
4. Stale-file detection between review and write.
5. Partial multi-file failure and rollback behavior.
6. AI proposal parsing, malformed responses, and provider error handling.
7. Termux permission denial, command cancellation, and result delivery.
8. End-to-end behavior on a low-memory Android device.

## Source references

- `docs/ARCHITECTURE.md`
- `app/src/main/java/dev/pocketstudio/MainActivity.kt`
- `app/src/main/java/dev/pocketstudio/TermuxResultService.kt`
- `app/src/main/AndroidManifest.xml`
