# Pocket Dev Studio

An offline-first native Android coding workspace designed for phones with limited RAM and storage.

## Current status — v0.4.0 development

Implemented in the current source:
- Native Android app using Kotlin and Jetpack Compose.
- Offline plain-text editor with lightweight token coloring.
- Open individual files through Android Storage Access Framework.
- Select a project folder and navigate nested directories with an Up action.
- Multiple editor tabs with local draft recovery after restart.
- Create documents, save to an existing URI, and Save As.
- Find match count and replace-all in the active document.
- Editor, Terminal, and Local AI workspace tabs.
- No network dependency for the editor.

Limitations to be aware of:
- Project browser currently lists files in the selected folder's first level; nested directory navigation is not implemented.
- Draft recovery is stored in app-private SharedPreferences; it is a recovery copy, not a replacement for saving the original file.
- Syntax coloring is lightweight regex-based highlighting, not a full language parser or LSP.
- Terminal bridge, Git operations, and local AI inference are not implemented yet.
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

1. Add file and folder creation, rename and delete operations.
2. Improve editor navigation and editing ergonomics.
3. Add a safe, explicit Termux integration.
4. Add Git status, diff, commit and push workflows.
5. Benchmark lightweight quantized on-device models.
6. Add project-aware explanations and patch previews with user approval.
