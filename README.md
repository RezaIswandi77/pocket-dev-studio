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
- Optional Termux RUN_COMMAND bridge: manually entered commands require a review/confirmation dialog; foreground session transcript and exit code are returned to the app after the Termux session finishes. Includes quick-command shortcuts for common shell, Git, and npm tasks; shortcuts only populate the command field and never execute automatically.

Limitations to be aware of:
- File operations depend on the selected Android storage provider; some providers may reject create, rename, or delete operations.
- Draft recovery is stored in app-private SharedPreferences; it is a recovery copy, not a replacement for saving the original file.
- Syntax coloring is lightweight regex-based highlighting, not a full language parser or LSP.
- Termux must be installed separately. The user must grant `com.termux.permission.RUN_COMMAND` to Pocket Dev Studio and enable `allow-external-apps = true` in Termux settings.
- The terminal bridge receives the foreground session transcript and exit code through a Termux result PendingIntent. Foreground mode combines stdout/stderr into one transcript and returns only after the session ends; separate streams are available only in Termux background mode. Termux limits returned output to about 100 KB combined. The working directory is configurable as an absolute Termux path and persisted locally. To access shared phone storage, run `termux-setup-storage` in Termux and use a path such as `/storage/emulated/0/Projects/name`; the Android folder-picker URI is not translated automatically, and Termux must have storage access.
- A read-only Git inspector preset group can run `git status`, current branch, recent log, and diff inspection through the reviewed Termux command bridge. It does not perform commit, checkout, push, or other history-changing operations.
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
4. Benchmark lightweight quantized on-device models.
5. Add project-aware explanations and patch previews with user approval.

## Git workflow controls

The Terminal tab includes reviewed Git workflow controls:
- Stage selected paths by entering one repository-relative path per line.
- Unstage selected paths using the same path list.
- Inspect staged diffs, staged diff statistics, configured remotes, and verbose branch tracking.
- Prepare a commit command from a user-entered commit message.
- Prepare a push command for the current branch's configured remote.

These controls only prepare shell commands. The user must inspect the command and confirm it in the existing Run dialog. Review `git status` and `git diff` before committing. Push uses the remote and credentials configured in Termux; Pocket Dev Studio does not store Git tokens.
