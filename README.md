# ⌬ Pocket Dev Studio

<p align="center">
  <img src="assets/pocket-dev-studio-header.svg" alt="Pocket Dev Studio — Android engineering workspace" width="100%" />
</p>

<p align="center">
  A native Android workspace for editing local projects, inspecting source code, and reviewing AI-proposed changes.
</p>

The project explores how much of a useful development workflow can run directly on Android. Editing and project inspection are local; sending source to an AI provider and applying proposed changes both require deliberate user action.

<p align="center">
  <img src="https://img.shields.io/badge/Status-v0.6.0%20Development-2563eb?style=for-the-badge" alt="Version 0.6.0 development" />
  <img src="https://img.shields.io/badge/Kotlin-Android-7f52ff?style=for-the-badge&logo=kotlin" alt="Kotlin" />
  <img src="https://img.shields.io/badge/Jetpack-Compose-4285f4?style=for-the-badge&logo=jetpackcompose" alt="Jetpack Compose" />
  <img src="https://img.shields.io/badge/Offline--first-Local%20workspace-0f766e?style=for-the-badge" alt="Offline first" />
</p>

<p align="center">
  <a href="#-the-idea">The idea</a> ·
  <a href="#-visual-system-map">System map</a> ·
  <a href="#-ai-change-lifecycle">AI workflow</a> ·
  <a href="#-what-it-can-do">Capabilities</a> ·
  <a href="#-guardrails">Safety model</a> ·
  <a href="#-setup">Setup</a> ·
  <a href="#-build">Build</a> ·
  <a href="#-roadmap">Roadmap</a>
</p>

---

## Engineering decisions

- [ADR 0001 — Bounded Context and Human-Approved File Changes](docs/decisions/0001-bounded-context-and-reviewed-execution.md) — why project inspection is bounded, AI transmission is explicit, file changes require review, and Termux commands require confirmation.
- [Architecture Notes](docs/ARCHITECTURE.md) — system boundaries, data flow, constraints, and verification priorities.
- [ADR 0004 — Private Workspace Backup Policy](docs/decisions/0004-private-data-backup-policy.md) — why editor drafts and provider preferences are excluded from Android backup and device transfer.



## ⌬ Visual system map

These diagrams describe the **currently documented architecture and control boundaries**. They are engineering maps, not screenshots or claims of production readiness.

<p align="center">
  <a href="assets/system-architecture.svg">
    <img src="assets/system-architecture.svg" alt="Pocket Dev Studio system architecture: Android workspace, local inspection and context workflows, optional remote AI provider, reviewed file changes, and Termux command bridge" width="100%" />
  </a>
</p>

The system is organized around a local Android workspace. Project inspection, task planning, and context composition happen locally; an external AI provider is contacted only after an explicit send action. Proposed changes return through a review gate before approved file replacements.

## ⌘ AI change lifecycle

<p align="center">
  <a href="assets/ai-change-lifecycle.svg">
    <img src="assets/ai-change-lifecycle.svg" alt="Eight-stage developer-controlled AI workflow from project selection through bounded context, explicit provider send, proposal review, stale-file check, approval, and file writes" width="100%" />
  </a>
</p>

The key distinction is between **AI assistance** and **authority to modify a project**. The provider can return proposed content; the developer retains the decision to approve file changes. Multi-file writes remain sequential with best-effort rollback, not an atomic transaction.

## ⌬ The idea

A phone should be more than a place to read code or edit a few lines. Pocket Dev Studio explores how far a carefully designed Android workspace can go when the device has limited memory, storage, and no desktop peripherals.

The editor and project-inspection workflows are designed to work locally. Optional AI assistance is connected deliberately: the app prepares context, lets the developer inspect what will be shared, and treats model output as a proposal — never as permission to rewrite a project automatically.

**Design principles**
- **Local by default:** core editing and project inspection do not require a network connection.
- **Small-device aware:** bounded scans, bounded context, and deliberate limits help keep work predictable.
- **Human in control:** commands and file changes require review and explicit confirmation.
- **Transparent AI:** prompts and proposed changes remain visible and editable.

## ✦ What it can do

### 1. Native editing workspace

- Kotlin + Jetpack Compose Android application.
- Offline plain-text editor with lightweight token coloring.
- Open individual files through Android Storage Access Framework (SAF).
- Select project folders and navigate nested directories.
- Create, rename, and delete files or folders, with explicit confirmation for destructive actions.
- Multiple editor tabs with local draft recovery.
- Save to an existing URI or use Save As.
- Find match counts and replace all in the active document.
- Separate Editor, Terminal, and Local AI workspace tabs.

### 2. Project intelligence — without pretending to be an IDE

The local project index scans a selected SAF tree off the UI thread. It skips common generated and dependency directories, detects common project manifests, counts file extensions, and lists indexed paths.

| Inspection | Current bounds / behavior |
| --- | --- |
| Project scan | Up to 600 files and 10 directory levels |
| Manifest reader | Up to 12 files; 12 KB per file; 48 KB total |
| Source context | Up to 80 files; 16 KB per file; 512 KB total |
| Symbol lookup | Up to 80 visible matches |
| Context bundle | Up to 8 files; 8 KB per file; 32 KB total |

Supported manifest families include package.json, Composer, Gradle, Maven, Python, Cargo, and Flutter configuration.

Source inspection extracts common imports and top-level declarations such as classes, interfaces, objects, enums, functions, structs, and types. A lightweight import map resolves selected relative-import patterns for JavaScript/TypeScript and Python-style imports.

These are intentionally bounded heuristics — **not** a compiler, language server, or complete dependency graph. Dynamic imports, aliases, generated code, and framework-specific conventions may be missed.

### 3. Dependency-aware context builder

Choose a scanned source path and build a read-only context bundle containing the target file plus directly connected files from the import map.

- Displays a bounded, copyable source bundle.
- Does not modify project files.
- Does not expand transitive dependencies.
- Does not call an AI model by itself.

### 4. AI-assisted engineering workflow

Pocket Dev Studio can connect to an OpenAI-compatible `/chat/completions` endpoint using a configured HTTPS base URL and model ID.

The workflow is deliberately staged:

1. Inspect the project and choose a development goal.
2. Use the local task planner to rank likely relevant files.
3. Build and review a bounded source context.
4. Compose and edit the prompt.
5. Explicitly send it to the configured provider.
6. Review the response as untrusted proposed content.
7. Inspect the diff and approve the file replacement workflow.

**The Local Agent Task Planner is heuristic, not an AI agent.** It ranks up to six source paths using goal-term matches against paths, declarations, and imports, then adds directly connected import neighbors up to eight candidates. It does not execute commands, call a model, or edit files.

The AI Request Composer also works locally. It combines a task plan with bounded source context into an editable prompt. It does not transmit anything until the developer explicitly sends it.

### 5. Human-reviewed patch proposals

The app supports both single-file and multi-file proposal workflows.

- Multi-file input accepts a JSON array of 1–10 complete file replacements.
- Unsafe paths, duplicate targets, missing files, and replacements above 64 KB each are rejected.
- Original and proposed content are previewed with bounded line-level changes.
- Before writing, targets are re-read and compared with the reviewed originals.
- Writes are sequential. If a later write fails, the app attempts best-effort rollback of files already written.

This is a guarded batch replacement workflow — **not an atomic multi-file transaction**. Android storage providers do not guarantee transactional writes.

The single-file workflow similarly previews the current and proposed content, requires explicit approval, and aborts if the target changed after review.

### 6. Terminal and Termux bridge

The optional Termux integration supports manually reviewed commands and returns the foreground session transcript and exit code.

The Terminal tab also includes a project-aware verification planner. After scanning the project in Local AI, it can suggest commands from detected manifests and declared package scripts (for example, Gradle tests/builds, npm scripts, Maven, Cargo, Python, or Flutter checks). Suggestions are heuristic, limited to detected configuration, and only populate the command editor. The developer must inspect the command, working directory, prerequisites, and confirmation dialog before execution.

- Commands require a review/confirmation dialog.
- Quick-command shortcuts populate the command field; they do not execute automatically.
- The working directory is configurable as an absolute Termux path.
- Terminal diagnostics can be prepared as an editable AI handoff prompt.
- The diagnostic handoff includes the last captured command, exit code, internal error, and bounded stdout/stderr tails (up to 10 KB per stream).

The prompt is not sent until the developer explicitly chooses to send it. The returned model text remains an untrusted proposal and must pass the patch-review workflow before any file is changed.

### 7. Git workflow controls

The Terminal workspace includes controls to prepare reviewed Git operations:

- Inspect status, branches, recent history, remotes, staged and unstaged diffs, and unresolved conflict paths.
- Prepare stage and unstage commands for selected repository-relative paths.
- Prepare commit, push, fetch, branch-switch, and fast-forward-only pull commands.
- Inspect diff details, name-status, statistics, and whitespace checks.

These controls prepare commands; they do not silently execute them. The developer must inspect and confirm the command in the Run dialog. Git credentials remain configured in Termux — Pocket Dev Studio does not store Git tokens.

## 🛡️ Guardrails & limitations

| Area | Current boundary |
| --- | --- |
| Syntax support | Regex-based token coloring; not a full parser or LSP |
| Project analysis | Bounded heuristic scanning; may miss indirect or dynamic relationships |
| AI behavior | Provider output is untrusted text and is never applied automatically |
| Data sharing | Sending a prompt transmits its included source context to the selected provider |
| File writes | Explicit review and approval; storage-provider behavior can vary |
| Batch changes | Sequential writes with best-effort rollback, not atomic transactions |
| Terminal | Termux is separate; commands require explicit confirmation |
| On-device AI | No language model is bundled in the APK |

Before sending source context to an external provider, inspect it and remove credentials, tokens, private keys, personal data, and other secrets.

The API key is encrypted with Android Keystore (AES-GCM); ciphertext and IV are stored in app-private preferences. The key is not displayed after saving. Provider calls run off the UI thread with connection/read timeouts. Provider-specific authentication or response formats may not be compatible with the initial OpenAI-compatible integration.

## 📱 Device & storage notes

The target class is Android phones with approximately 4 GB RAM and limited free storage. The app does not bundle a language model. Any future on-device inference must use separately selected model files and be benchmarked for memory, latency, storage, and thermal behavior before being treated as usable.

File operations depend on the selected Android storage provider. Some providers may reject create, rename, or delete operations. Draft recovery is stored in app-private SharedPreferences and is a recovery copy, not a replacement for saving the original file. Drafts, terminal state, and AI provider preferences are excluded from Android cloud backup and device transfer; unsaved drafts and provider settings will not be restored through Android backup. Save important work to the selected project storage.

### Termux requirements

1. Install Termux separately.
2. Enable `allow-external-apps = true` in Termux settings.
3. Grant Pocket Dev Studio the `com.termux.permission.RUN_COMMAND` permission.
4. Run `termux-setup-storage` in Termux if shared-storage access is needed.

Use an absolute Termux path such as `/storage/emulated/0/Projects/name`. The Android folder-picker URI is not translated automatically into a Termux path.

The bridge returns foreground session output after the session ends. Foreground mode combines stdout and stderr; Termux limits returned output to approximately 100 KB combined. Separate streams are available only in Termux background mode.

## 🧰 Setup

Clone the repository:

```bash
git clone https://github.com/RezaIswandi77/pocket-dev-studio.git
cd pocket-dev-studio
```

## 🔧 Build

**Requirements**
- JDK 17
- Android SDK Platform 35
- Gradle (use the repository's wrapper when available)

Build a debug APK:

```bash
gradle --no-daemon assembleDebug
```

Expected output:

```text
app/build/outputs/apk/debug/app-debug.apk
```

GitHub Actions is configured to build a debug APK and upload an artifact named `pocket-dev-studio-debug` when the workflow succeeds. A source commit alone is not proof that the APK built successfully; check the workflow result and artifact.

## 🧭 Roadmap

The project is evolving toward a practical mobile development environment:

- [x] Offline editor and project file operations
- [x] Bounded project indexing and manifest inspection
- [x] Source symbol lookup and lightweight import mapping
- [x] Dependency-aware, read-only context builder
- [x] Human-reviewed single- and multi-file patch proposals
- [x] Local task planning and AI request composition
- [x] Optional OpenAI-compatible provider connection
- [x] Guarded Termux command bridge
- [x] Reviewed Git workflow controls
- [x] Project-aware verification command suggestions (manual review and execution)
- [ ] Improve editor navigation, ergonomics, and project-wide search
- [ ] Strengthen provider compatibility, response validation, and cancellation
- [ ] Add broader automated tests for storage, patch review, and terminal workflows
- [ ] Benchmark quantized on-device models on representative low-memory devices

## About the project

Pocket Dev Studio is still evolving. I am prioritizing reliable local editing, bounded project inspection, and a reviewable AI workflow before treating it as a complete IDE.

Built by **Reza Iswandi**.


## 📚 Project documentation

- [Engineering guide](docs/ENGINEERING_GUIDE.md) — feature maturity, trust boundaries, testing strategy, and quality gates.
- [Architecture overview](docs/ARCHITECTURE.md) — system boundaries, data flow, and current source organization.
- [Architecture decisions](docs/decisions/) — documented trade-offs and incremental refactoring rules.
- [Contributing guidelines](CONTRIBUTING.md)
- [Security policy](SECURITY.md)
