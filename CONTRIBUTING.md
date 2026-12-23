# Contributing to Pocket Dev Studio

Thanks for taking the time to improve this project.

This repository is maintained as an actively evolving engineering project. Contributions should be focused, explain their reasoning, and preserve the project's documented safety boundaries.

## Before opening a change

1. Read the project README and [architecture notes](./docs/ARCHITECTURE.md).
2. Check existing issues and open pull requests to avoid duplicate work.
3. For substantial changes, open an issue or discussion first to align on scope.
4. Never include credentials, private user data, production database exports, or unrelated generated files.

## Development expectations

- Keep changes focused and reasonably small.
- Prefer clear names and straightforward control flow.
- Preserve existing behavior unless the change explicitly intends to alter it.
- Handle failure states and edge cases; do not silently swallow important errors.
- Update documentation when behavior, setup, limitations, or security assumptions change.
- Do not claim a feature is complete until it has been verified.

## Validation

- Use JDK 17 and the Android SDK platform configured by the project.
- Run `gradle --no-daemon testDebugUnitTest` for JVM unit tests.
- Run `gradle --no-daemon assembleDebug` to validate the debug build.
- Review Android Lint findings before merging Android-facing changes.
- Verify storage-provider and Termux behavior on a device when the change touches those integrations.

Include the exact commands you ran and their results in your pull request. If a check cannot be run, state why rather than implying it passed.

### Physical-device evidence

When a change affects Android platform behavior, record the test environment and observed results in the [Device Validation Record](./docs/DEVICE_VALIDATION.md). Mark scenarios as **Not tested** when they were not executed; do not infer device compatibility from CI results or emulator-only checks. Include the device model, Android version, relevant storage provider, and app commit so another developer can understand the scope of the evidence.

## Pull request checklist

- [ ] The change has a clear purpose and bounded scope.
- [ ] Relevant tests or manual verification were performed.
- [ ] Documentation was updated where necessary.
- [ ] No secrets, personal data, or generated build artifacts were added.
- [ ] Security and compatibility implications were considered.
- [ ] Known limitations and follow-up work are disclosed.
- [ ] Physical-device results are recorded when Android platform behavior is affected, or the untested status is stated explicitly.

## Reporting a problem

For security-sensitive issues, do not open a public issue. Follow [SECURITY.md](../SECURITY.md). For ordinary bugs, include reproduction steps, expected behavior, actual behavior, environment details, and relevant redacted logs.

By contributing, you agree that your contribution is provided under the repository's existing license.
