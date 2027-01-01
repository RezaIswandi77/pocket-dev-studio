# ADR 0003: SAF Write Atomicity and Recovery Boundaries

- **Status:** Accepted
- **Date:** 2027-01-01
- **Scope:** SAF document saves and reviewed file replacement
- **Decision owners:** Project maintainer

## Context

Pocket Dev Studio writes documents through Android's Storage Access Framework (SAF). Current save, single-file patch, and multi-file patch paths open provider-backed output streams and write replacement content.

A failure can occur after the provider has opened or truncated the destination but before all bytes are written or the stream is closed. The editor can correctly retain a dirty state after a reported save failure, but that UI state cannot guarantee that the provider's existing file remained unchanged.

## Platform contract and constraints

ContentResolver.openOutputStream() accepts modes including w, wt, wa, rw, and rwt. Android's API documentation explicitly warns that mode behavior can vary by provider; for example, w may or may not truncate. SAF also exposes optional document operations such as create, rename, copy, move, and delete, but their availability depends on provider capabilities.

The SAF contract does not define a portable atomic replace operation that guarantees an old document remains intact until a complete new document is committed. A successful rename may return a different document URI, and the old URI may become invalid. The API does not promise that a provider's rename is an atomic filesystem rename.

## Decision

1. Keep SAF writes on an I/O dispatcher.
2. Treat a write as successful only after the output stream has been closed without an exception.
3. Keep the editor document dirty when a save fails or when the in-memory document has changed since the saved snapshot.
4. Do not introduce a generic temporary-document / rename / delete replacement sequence. It would depend on provider-specific create, rename, overwrite, and URI behavior and could introduce a new failure window in which the original is renamed or deleted but the replacement cannot be promoted.
5. Do not describe direct SAF writes or multi-file patch application as atomic.
6. Report failures honestly. A failed write may have modified the destination; the app cannot infer rollback from an exception.
7. Revisit stronger recovery only behind explicit provider capability checks and integration tests against representative providers. A provider-specific strategy must preserve the original until the replacement is verified and must handle changed URIs, cleanup failure, and process interruption.

## Consequences

### Benefits

- Retains compatibility with providers that support ordinary output-stream writes but do not implement a complete rename/copy capability set.
- Avoids presenting a best-effort sequence as a transactional guarantee.
- Keeps the existing editor dirty-state behavior conservative after a failed save.

### Trade-offs and known limitations

- A failed direct overwrite may leave a partial or truncated destination.
- A successful stream close confirms the provider reported success; it is not a universal durability or crash-atomicity guarantee.
- Save As writes to a newly created destination, so a failure may leave an incomplete new document.
- Single-file and multi-file patch writes have the same provider-dependent partial-write risk. Multi-file rollback remains best-effort and may itself fail.
- Physical-device tests with local and cloud-backed document providers are still required.

## Verification required for future changes

- Use a controllable fake DocumentsProvider to simulate failure after truncation, mid-stream failure, rename returning a new URI, unsupported rename, and cleanup failure.
- Verify that failed saves retain dirty state and surface the uncertainty about destination contents.
- Verify that any future staged replacement never deletes or overwrites the original before the replacement is safely promoted.
- Test representative real providers on Android devices; a fake provider alone cannot establish provider interoperability.

## References

- [ContentResolver.openOutputStream](https://developer.android.com/reference/android/content/ContentResolver#openOutputStream(android.net.Uri,%20java.lang.String))
- [DocumentsContract.renameDocument](https://developer.android.com/reference/android/provider/DocumentsContract#renameDocument(android.content.ContentResolver,%20android.net.Uri,%20java.lang.String))
- [DocumentsProvider](https://developer.android.com/reference/android/provider/DocumentsProvider)