# B6 secure upload workflow

## Rollout status

**B6 BACKEND COMPLETE.** The workflow exposes seven authenticated operations and stays disabled by default. The dedicated `UploadLifecycleTests` context activates B6 under the test profile with a disposable MySQL endpoint and fake storage and scanner beans. Persistent V5 rollout, private R2, a deployed ClamAV service and client acceptance require separate deployment work. The review blueprint describes the wire contract. [Review OpenAPI](../../api/UniSpace_Backend_OpenAPI_3_1_REVIEW.yaml)

## V5 migration

V1 already provides a case-insensitive active filename constraint, a unique object key, a per-account idempotency constraint, an uploader/device foreign key, and a unique part number within each upload. New sessions retain a single file row from request to publication. B5's channel-deletion guard sees its live channel reference while the file is pending, processing or unresolved after a terminal outcome.

The forward-only V5 runtime migration adds upload workflow data to `upload_sessions`. [V5 migration](../../../src/main/resources/db/migration/V5__upload_workflow.sql)

| Field or constraint | Invariant |
|---|---|
| `channel_id_snapshot` | Original destination survives filename and channel changes and the release of a cleaned file's live foreign key. |
| `request_fingerprint` | Keeps a stable digest of the request's original channel, normalized display name, exact byte count and validated type. The V1 unique user/key remains the deduplication authority. |
| `part_size_bytes` | Retains the original byte-range plan even if a future release changes the default. |
| `completion_session_id` | Binds background verification to the authenticated full session that requested it. An authenticated owner can renew that binding if it has expired or been revoked. |
| `next_attempt_at`, `attempt_count`, `failure_code` | Persist recovery scheduling and client-visible status across application restarts. While UPLOADING, `next_attempt_at` records the failed signer cooldown. The background worker skips that state until the session expires. |
| `managed_file_id`, unique index, intent check | Keep one managed session per file and require meaningful lifecycle inputs. Previously written V1 sessions retain their original fields and are outside the B6 worker's scope. |

V5 uses one MySQL 8.4 InnoDB ALTER, with nullable additions or a default for legacy rows. The disposable migration tests verified a clean V1–V5 install and a populated V4 upgrade, including repeat validation, preservation of legacy uploads and parts, channel identities, files and request references, and rejection of conflicting managed sessions. V1–V4 retain their original bytes and checksums.

V6 widens the nullable multipart ID column to 1024 characters with its existing binary collation. Deploy V6 before enabling code that accepts IDs beyond 255 characters. Flyway migration and feature activation are independent. Persistent migration requires separate approval for the named target. Review deployment locking and available table space before rollout and follow the approved backup and restore plan. Disabling the feature stops new uploads and background processing. Resume processing with a compatible deployment before abandoning unresolved storage references. Handle schema recovery with a separate, forward-only change and preserve Flyway history.

## Isolated verification

`UploadWorkflowMigrationTests` verifies clean and populated V4 upgrades and preserves legacy rows and applicable constraints. `UploadLifecycleTests` calls all seven routes through Spring Security and exercises the real JDBC stores. Its recovery scenarios rebuild service, repository and advisory-lock instances against preserved database and provider state. The tests inject errors after real audit or outbox writes within the transaction, verify rollback, and reconcile the already finalized private object. Cleanup tests verify the system actor, retained channel references while provider work is unresolved, and detachment after confirmed absence.

The focused run passed all 54 B6 tests and the full regression passed all 318 tests, with zero failures, errors or skips in both runs. The private R2 adapter has offline signing and loopback S3 protocol coverage. Actual bucket signing acceptance, lifecycle handling and deployed ClamAV detection are release gates. See the database and API totals in the [backend progress tracker](../../development/backend-progress.md).

## Transfer and recovery

- A student needs current membership in the destination. FR-101 through FR-103 grant current Sub-Management, Management and Admin cross-channel upload permission. Every operation has an authoritative full-session check. Only the original uploader can inspect, authorize, complete, retry or cancel the session.
- A creation transaction assigns a random object key and a PENDING file row, writes audit and persists work. The worker checks the exact key for multipart uploads before creating one. It defers when an unrecorded session occupies the key. It persists the complete, validated ID returned by initiation, including for cleanup if cancellation commits during the provider call.
- File limits use decimal units because the approved specifications do not specify a byte conversion. PDF is 100,000,000 bytes, PPT/PPTX is 200,000,000 bytes and video is 1,000,000,000 bytes. The stored transfer plan uses 8 MiB parts. The final part may be shorter, including the only part of a small upload.
- The backend signs an exact-length, two-minute-or-shorter PUT for one part. A previously issued URL can be used until it expires or the multipart upload is aborted. A failed signing attempt consumes a two-second cooldown for that upload. Status refresh uses provider ListParts and saves a snapshot of valid parts. The two-second status refresh interval also applies after provider errors. Completion reads the provider again and passes its current ordered ETags. A part overwritten between listing and completion leads to another part check. ETags serve as provider identifiers.
- The owner requests asynchronous verification and polls the session. The worker rechecks the bound session and channel permission, persists the confirmed parts, completes multipart storage, checks the object's size and server marker, reads the pinned ETag, verifies format evidence and scans the complete stream. It rechecks metadata, then takes the current user/session/device and channel locks again before publication. Publication, the upload terminal state, audit and uploader notification intent share one transaction.
- For duplicate names, the publication transaction takes the exclusive channel lock and allocates the first available name from the original filename and numeric suffixes. A database uniqueness constraint also fences duplicate ACTIVE names. A part or file URL has no user-controlled object-key component.
- A remote success followed by a failed SQL transaction leaves VERIFYING work. A subsequent attempt inspects and verifies the object before trying the publication transaction again. Transient failures back off. A revoked full session pauses verification until the owner makes an authenticated retry. A student who loses upload permission cannot publish with the previous membership. A current staff role supplies the explicit cross-channel grant.
- Cancellation is durable in INITIATED and UPLOADING. Acquisition of VERIFYING takes precedence over concurrent cancellation. If the worker reports PARTS_INCOMPLETE, the session returns to UPLOADING and can accept parts or cancellation. Sessions have a fixed 24-hour expiry selected within R2's default incomplete multipart lifetime. Expiry is a failed outcome with cleanup due.
- Cleanup holds a per-object MySQL advisory lock across remote work and uses separate, short transactions for database state. It probes the persisted key and complete ID through ListParts and aborts only that verified session. A remaining listing keeps cleanup pending. It deletes only a remote object carrying the server marker for a never-published file. After confirmed absence it audits and detaches the live channel reference. Unresolved cleanup continues on a capped backoff, with slower daily checks after the fast retry series. The private bucket's incomplete multipart lifecycle is the backstop for an unrecorded create request that reaches R2 after the application loses its connection. B7 owns published file moves, Trash and permanent deletion. That workflow must preserve the original upload receipt and the ACTIVE visibility gate.

## Deployment variables

| Environment variable | Purpose |
|---|---|
| `UNISPACE_UPLOADS_ENABLED` | Enables the workflow after the authorized schema and infrastructure rollout. |
| `UNISPACE_UPLOADS_R2_ACCOUNT_ID` | Selects the R2 S3 endpoint for the account. |
| `UNISPACE_UPLOADS_R2_BUCKET` | Selects the server-controlled private bucket. |
| `UNISPACE_UPLOADS_R2_ACCESS_KEY_ID` | Identifies a bucket-scoped R2 object credential. |
| `UNISPACE_UPLOADS_R2_SECRET_ACCESS_KEY` | Supplies the corresponding secret. |
| `UNISPACE_UPLOADS_CLAMD_HOST` | Internal-only, trusted ClamAV service. |
| `UNISPACE_UPLOADS_CLAMD_PORT` | Internal TCP port. Defaults to 3310. |

Configure R2 for private delivery with incomplete multipart expiry. The credential scope needs the multipart, object read and cleanup permissions used here. Keep SDK wire logging and authorization query-string logging disabled. Each instance can hold up to three connection-scoped upload locks while performing provider I/O. The deployment connection pool needs capacity for those connections and the separate business transactions. Keep the scanner reachable exclusively through a trusted private transport. Set `StreamMaxLength`, `MaxFileSize` and `MaxScanSize` for accepted file sizes, enable alerts for exceeded scan limits and encrypted content, and verify deployed limits with rejected and clean fixtures. A timeout, transport error, undefined verdict or incomplete stream cannot publish a file. Format checks cover signatures and limited container structure. They do not establish full media decodability or comprehensive malware safety. PPTX checks require a single standard ZIP directory of at most 1 MiB and up to 8192 entries. Legacy PPT checks confirm a PowerPoint stream directory entry. Video checks cover approved MP4 and QuickTime container brands. Test the eventual viewer and scanner against representative real files before launch.

Cloudflare's [multipart documentation](https://developers.cloudflare.com/r2/objects/upload-objects/) and [S3 API table](https://developers.cloudflare.com/r2/api/s3/api/) define the provider constraints. ClamAV's [protocol](https://docs.clamav.net/manual/Usage/ClamdProtocol.html) and [scanner guidance](https://docs.clamav.net/manual/Usage/Scanning.html) describe streaming and deployment limits.

## Flutter integration

Persist the API upload ID, original idempotency key until session creation is confirmed, and continued local access to the same source file. Following a restart, authenticate and load existing sessions. Fetch each transfer's detail and use the saved part size, count and confirmed part numbers. Retry only missing parts with a fresh authorization and exact length. Do not send the UniSpace Authorization header to R2. Treat the signed URL as a short-lived credential and keep it out of telemetry, crash reports and local persistence. The Flutter scheduler starts at most three concurrent uploads per device and queues additional selections. A completed receipt supplies the stable file ID for B7 access. If the transfer is terminal or the source is no longer accessible, present a safe recovery choice. Accepted Flutter and live deployment evidence remain separate milestones.
