# Device Validation Record

Use this record to capture behavior observed on physical Android hardware. A successful CI build does not replace device validation.

## Test environment

| Field | Value |
|---|---|
| Date | YYYY-MM-DD |
| Device model | |
| Android version | |
| RAM | |
| Free storage before test | |
| App version / commit | |
| Storage provider | |
| Termux version (if tested) | |

## Validation scenarios

Record **Pass**, **Fail**, **Blocked**, or **Not tested**. Include concise evidence and an issue link for failures.

| Area | Scenario | Result | Evidence / notes |
|---|---|---|---|
| Install and launch | Install the debug APK and launch the app | Not tested | |
| Editor | Open, edit, save, close, and reopen a text file | Not tested | |
| Draft recovery | Recreate the activity and verify recoverable unsaved text | Not tested | |
| SAF | Open a folder and navigate nested directories | Not tested | |
| SAF | Create, rename, and delete a disposable file/folder | Not tested | |
| Project index | Scan a representative project and confirm configured bounds | Not tested | |
| Context builder | Build a context bundle and confirm it is read-only | Not tested | |
| Patch review | Reject an unsafe path and confirm no file is changed | Not tested | |
| Stale-file check | Change a target after review and confirm the write is rejected | Not tested | |
| Multi-file failure | Verify partial failure is reported without claiming atomic rollback | Not tested | |
| AI provider | Test timeout, cancellation, and malformed response handling | Not tested | |
| Termux | Test unavailable app, permission denial, cancellation, and successful result delivery | Not tested | |
| Git workflow | Confirm prepared commands are visible and require explicit confirmation | Not tested | |
| Offline use | Edit and save without network connectivity | Not tested | |

## Findings

### Blockers

- None recorded.

### Non-blocking issues

- None recorded.

### Follow-up actions

- [ ] Create an issue for each reproducible defect.
- [ ] Re-run failed scenarios after fixes.
- [ ] Update the README or engineering guide if observed behavior changes.

## Validation summary

- **Overall status:** Not evaluated
- **Passed:** 0
- **Failed:** 0
- **Blocked:** 0
- **Not tested:** 14

Do not change the summary to a passing status unless the corresponding scenarios were actually executed on the stated device.
