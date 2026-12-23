# Pocket Dev Studio

An offline-first native Android coding workspace designed for phones with limited RAM and storage.

## Current status — v0.6.0 development

Implemented in the current source:
- Native Android app using Kotlin and Jetpack Compose.
- Offline plain-text editor with lightweight token coloring.
- Open individual files through Android Storage Access Framework.
- Select a project folder and navigate nested directories with an Up action.
- Create files and folders in the selected writable directory.
- Rename project items and delete them only after an explicit confirmation.
- Multiple editor tabs with local draft recovery after restart.
- Create documents, save to an existing URI, and Save As.
- Find match count and replace-all in the active document.
- Editor, Terminal, and Local AI workspace tabs.
- No network dependency for the editor.
- Lightweight local project index in the Local AI tab: scans the selected SAF project tree off the UI thread, skips common generated/dependency directories, counts file extensions, detects common project manifests, and displays indexed paths. The scan is bounded to 600 files and 10 directory levels; it does not upload or modify source files.
- Bounded manifest reader for package.json, Composer, Gradle, Maven, Python, Cargo, and Flutter configuration. It extracts concise project metadata, scripts, and dependency counts/snippets where supported, with a maximum of 12 manifests, 12 KB per file, and 48 KB total read per scan.
- Local project path filter to narrow the indexed file list without rescanning the project.
- Lightweight source context extraction for common programming languages: reads a bounded sample of source files and summarizes imports and top-level class/function/type declarations. Limits are 80 files, 16 KB per file, and 512 KB total per scan.
- Cross-file symbol lookup over the extracted source context: searches detected class, interface, object, enum, function, struct, and type declarations and shows each symbol's source path. Results are derived from the same bounded scan and capped to 80 visible matches; this is a lightweight index, not a compiler or language server.
- Import relationship mapping for resolvable relative imports: displays source-to-target file links for common JavaScript/TypeScript and Python-style relative imports. It intentionally excludes external packages and unresolved aliases; it is a lightweight heuristic, not a compiler-grade dependency graph.
- Dependency-aware context builder: enter a scanned source path and build a local, read-only source bundle containing the target plus directly connected files from the import map. The bundle is capped at 8 files, 8 KB per file, and 32 KB total; it is displayed in a copyable/read-only text field for manual use. It does not call an AI model, modify files, or expand transitive dependencies.
- Human-reviewed file replacement workflow: paste a complete proposed file body, select a project-relative target path, inspect a bounded line-level diff plus current/proposed content previews, then explicitly approve replacement. The app re-reads the file before writing and aborts if it changed after review. The LCS diff is limited to 180 lines per version and 240 displayed changes to keep low-memory phones responsive. This remains a guarded whole-file replacement, not an autonomous AI patch generator.
- AI Request Composer: combines the reviewed local task plan with the bounded source context into an editable, copyable prompt. It remains fully local and does not call an AI provider or transmit project data. The prompt asks the model to verify assumptions and return a JSON array of complete replacements for existing project-relative files; the resulting JSON can be reviewed through the existing multi-file patch proposal workflow. The user is responsible for choosing a trusted AI service and deciding what source code to share.
- Local Agent Task Planner: after scanning a project, enter a development goal to generate a bounded, local heuristic plan with acceptance-criteria, source-inspection, dependency-risk, proposal, review, and verification steps. It ranks up to 6 source paths using goal-term matches against paths, declarations, and imports, then adds directly connected import neighbors up to 8 candidates. Candidate selection is a lightweight heuristic, not an AI model or compiler-grade analysis; it can miss indirect dependencies, dynamic imports, generated code, and framework conventions. The planner is read-only: it does not call a model, edit files, or execute terminal commands. A candidate can be sent to the existing context builder for manual inspection.
- Multi-file patch proposal workflow: paste a JSON array containing 1–10 `{ "path": "src/File.kt", "content": "complete replacement text" }` entries. The app rejects unsafe paths, duplicate targets, missing files, and replacements larger than 64 KB each; it reads and previews every original file and shows bounded per-file line changes before approval. Before writing, all targets are re-read and compared with their reviewed originals. Writes happen sequentially; if a later write fails, the app attempts best-effort rollback of files already written. Android storage providers do not guarantee atomic multi-file transactions, so this is guarded batch replacement rather than a fully transactional patch system.

- Terminal-to-AI debugging handoff: from the Terminal tab, explicitly prepare a diagnostic prompt from the last captured command, exit code, internal error, and bounded stdout/stderr tails (up to 10 KB per stream). The prompt is editable in the Local AI workflow and is not sent until the user presses Send prompt. It asks the model to distinguish evidence from hypotheses and only propose complete replacements for existing files when justified. The returned text remains an untrusted proposal and must pass the existing multi-file review before any write.
- OpenAI-compatible provider connection: configure an HTTPS API base URL and model ID, then explicitly send the editable AI request prompt. The API key is encrypted with Android Keystore (AES-GCM) and ciphertext/IV are stored in app-private preferences; the key is not displayed after saving. Provider calls run off the UI thread with connection/read timeouts. AI output is treated as untrusted text and placed into the existing multi-file proposal editor; it is never applied automatically. The user must inspect the response and run the existing guarded patch review before any file is changed. Sending a prompt transmits its included source context to the configured provider, so review and remove secrets before sending. This initial integration targets OpenAI-compatible /chat/completions APIs over HTTPS; provider-specific authentication or response formats may not be compatible.
- Optional Termux RUN_COMMAND bridge: manually entered commands require a review/confirmation dialog; foreground session transcript and exit code are returned to the app after the Termux session finishes. Includes quick-command shortcuts for common shell, Git, and npm tasks; shortcuts only populate the command field and never execute automatically.

Limitations to be aware of:
- File operations depend on the selected Android storage provider; some providers may reject create, rename, or delete operations.
- Draft recovery is stored in app-private SharedPreferences; it is a recovery copy, not a replacement for saving the original file.
- Syntax coloring is lightweight regex-based highlighting, not a full language parser or LSP.
- Termux must be installed separately. The user must grant `com.termux.permission.RUN_COMMAND` to Pocket Dev Studio and enable `allow-external-apps = true` in Termux settings.
- The terminal bridge receives the foreground session transcript and exit code through a Termux result PendingIntent. Foreground mode combines stdout/stderr into one transcript and returns only after the session ends; separate streams are available only in Termux background mode. Termux limits returned output to about 100 KB combined. The working directory is configurable as an absolute Termux path and persisted locally. To access shared phone storage, run `termux-setup-storage` in Termux and use a path such as `/storage/emulated/0/Projects/name`; the Android folder-picker URI is not translated automatically, and Termux must have storage access.
- Git inspector presets cover short/porcelain status, current and listed branches, recent log, unstaged/staged diffs, remotes, and unresolved conflict paths.
- Reviewed Git workflow controls can prepare stage, unstage, commit, push, fetch, branch switch, and fast-forward-only pull commands. No command runs until the user reviews it and confirms in the Run dialog.
- Build status must be checked in GitHub Actions; do not treat source commits as proof of a working APK.

## Build

Requirements: JDK 17 and Android SDK Platform 35.

```bash
gradle --no-daemon assembleDebug
```

APK output: `app/build/outputs/apk/debug/app-debug.apk`.

GitHub Actions builds a debug APK and uploads it as the `pocket-dev-studio-debug` artifact when the workflow succeeds.

## Device constraints

The target class is Android phones with about 4 GB RAM and limited free storage. The language model will not be bundled in the APK. AI will be an optional runtime with separately selected model files. Model size and quantization must be benchmarked on the target device before enabling inference. Terminal commands must never execute silently.

## Roadmap

1. Improve editor navigation, editing ergonomics, and project search.
2. Add a safe, explicit Termux integration.
3. Add Git status, diff, commit and push workflows.
4. Improve import resolution and add dependency-aware file selection for AI tasks.
5. Connect an explicit OpenAI-compatible provider and route responses through human-reviewed patch proposals.
6. Add stronger response validation, cancellation, and provider compatibility tests.
7. Benchmark lightweight quantized on-device models.

## Git workflow controls

The Terminal tab includes reviewed Git workflow controls:
- Stage selected paths by entering one repository-relative path per line.
- Unstage selected paths using the same path list.
- Inspect staged and unstaged diff details, name-status lists, statistics, whitespace checks, configured remotes, branch tracking, branch lists, porcelain status, and unresolved conflict paths.
- Prepare commit and push commands.
- Prepare fetch for all remotes, switch to a named branch, and fast-forward-only pull.

These controls only prepare shell commands. The user must inspect the command and confirm it in the existing Run dialog. Check `git status` and both `git diff` and `git diff --cached` before committing. Switching branches can be blocked by uncommitted changes. `git pull --ff-only` refuses to create a merge commit but can still update the working tree, so review the current branch, remote, and local changes first. Push uses the remote and credentials configured in Termux; Pocket Dev Studio does not store Git tokens.
