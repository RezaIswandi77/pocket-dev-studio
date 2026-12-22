# Pocket Dev Studio

An offline-first Android coding workspace designed for constrained phones.

## Current status — v0.1.0

Implemented:
- Native Android app using Kotlin and Jetpack Compose.
- Local plain-text editor.
- Open files through Android Storage Access Framework.
- Save files through Android's document picker.
- Editor, Terminal, and Local AI workspace tabs with honest capability placeholders.
- No account, server, or network dependency for the editor.

Not implemented yet:
- Syntax highlighting, project tree, multi-tab editing, search/replace.
- Termux terminal bridge.
- Git operations.
- On-device AI inference and model management.

## Build

Requirements: JDK 17 and Android SDK Platform 35.

```bash
gradle assembleDebug
```

APK output: `app/build/outputs/apk/debug/app-debug.apk`.

## Design constraints

The target device class is Android phones with about 4 GB RAM and limited storage. The language model must not be bundled in the APK. AI inference will be an optional later module, with model files stored separately and selected by the user. Terminal commands must never execute silently.

## Roadmap

1. Improve editor: syntax-aware editing, tabs, project navigation, search.
2. Add safe, explicit Termux integration.
3. Add Git workflow.
4. Benchmark lightweight quantized on-device models before implementing AI runtime.
5. Add project-aware explanations and patch previews with user approval.
