# ADR 0004: Exclude Private Workspace Data from Android Backup

- **Status:** Accepted
- **Date:** 2027-01-01
- **Scope:** App-private SharedPreferences and Android backup/transfer
- **Decision owners:** Project maintainer

## Context

The app stores editor draft contents, selected-document state, terminal output and working-directory preferences in the `pocket_studio` SharedPreferences file. The `ai_provider` preferences contain the configured endpoint/model and the encrypted API-key ciphertext plus its IV. The manifest currently enables Android backup.

Android Auto Backup includes SharedPreferences by default unless explicit backup rules exclude them. The editor draft value can contain private or proprietary source code. The encrypted API-key blob is not the plaintext credential, but restoring it without the original Android Keystore key can also leave an unusable credential entry.

## Decision

Keep Android backup enabled for any future non-sensitive app data, but explicitly exclude the entire shared-preferences domain from both legacy full backup and modern cloud backup/device transfer rules.

- Android 11 and lower: `fullBackupContent` excludes `sharedpref` path `.`.
- Android 12 and higher: `dataExtractionRules` excludes `sharedpref` path `.` from both `cloud-backup` and `device-transfer`.
- CI validates that the manifest references both rule files and that every required exclusion remains present.

## Consequences

### Benefits

- Editor drafts and terminal output are not silently copied into Android Auto Backup by default.
- API provider settings and encrypted credential material are excluded from backup and device transfer.
- The policy is explicit and regression-checked rather than relying on an implicit manifest default.

### Trade-offs

- Unsaved editor drafts are local to the current app installation and are not restored through Android backup or device transfer.
- Users must save important work to their selected project storage through SAF or another deliberate export mechanism.
- Provider credentials must be entered again after reinstall or device migration.
- The rules exclude all SharedPreferences, so any future preference that should be portable requires an explicit, reviewed change to the backup policy.

## Verification

- CI parses the manifest and both XML rule files and asserts the required references/exclusions.
- Build and Android Lint validate Android resource integration.
- Device-level backup/restore behavior remains to be checked on representative Android versions and OEM implementations.

## References

- [Android Auto Backup](https://developer.android.com/identity/data/autobackup)
