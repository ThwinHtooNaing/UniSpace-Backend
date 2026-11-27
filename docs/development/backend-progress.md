# UniSpace backend progress tracker

This tracker covers the 150 approved MVP functional requirements and the backend milestones that support them. The requirement IDs and primary owners come from [B0-01 v0.2.1](../architecture/B0/B0-01_Requirements_Traceability_Matrix_v0.2.1_Aligned.xlsx). Use [FR v1.5](../requirements/UniSpace_Functional_Requirements_v1_5.md), the [functional addendum](../requirements/UniSpace_Functional_Requirements_Addendum_v1_0.md), and [User Flows Addendum v1.1](../requirements/UniSpace_User_Flows_and_User_Journeys_Addendum_v1_1_FINAL.md) for scope and acceptance. The 17 post-MVP requirements are outside the denominator.

## Status and calculation

| State | Meaning |
|---|---|
| NOT_STARTED | The applicable delivery or verification work has yet to start. |
| DESIGNED | The relevant approved architecture or a review design exists. Implementation remains open. |
| IMPLEMENTED | The applicable backend behavior exists. Complete evidence for this status tier remains open. |
| TESTED | The applicable backend behavior passed automated tests in the named scope. Controlled infrastructure and the Google-only boundary are recorded where relevant. |
| INTEGRATED | The full applicable requirement has accepted target-environment and client evidence. |
| BLOCKED | An identified dependency prevents completion. Existing partial results are recorded in the evidence column. |
| DEFERRED | An approved milestone scope decision postpones the requirement. It remains in the original MVP denominator. |

Each MVP ID has one primary state. Partial features receive no tested-completion credit. The test-based completion rate is **112/150 (74.7%)**. Implemented or better is **131/150 (87.3%)**. Accepted integration is **0/150 (0.0%)**. The original 150-requirement denominator includes FR-003, which is DEFERRED for the current Android MVP. These rates measure the tracked backend obligations.

| Primary owner | MVP | NOT_STARTED | DESIGNED | IMPLEMENTED | TESTED | INTEGRATED | BLOCKED | DEFERRED |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| Application & API Integration | 1 | 0 | 0 | 0 | 0 | 0 | 1 | 0 |
| Identity, Authentication & Sessions | 35 | 1 | 6 | 6 | 21 | 0 | 0 | 1 |
| Administration & Policy | 13 | 0 | 0 | 0 | 12 | 0 | 1 | 0 |
| Channels & Membership | 30 | 0 | 0 | 0 | 30 | 0 | 0 | 0 |
| Uploads & Storage | 25 | 0 | 1 | 5 | 19 | 0 | 0 | 0 |
| Library & Media Access | 17 | 5 | 0 | 7 | 5 | 0 | 0 | 0 |
| File Management & Trash | 14 | 0 | 0 | 1 | 13 | 0 | 0 | 0 |
| Notifications | 13 | 0 | 2 | 0 | 11 | 0 | 0 | 0 |
| Audit | 2 | 0 | 1 | 0 | 1 | 0 | 0 | 0 |
| **Total** | **150** | 6 | 10 | 19 | 112 | 0 | 2 | 1 |

## Milestones and integration

| Milestone or service | State | Evidence and dependency |
|---|---|---|
| B0–B1 traceability and architecture | DESIGNED | Approved source mapping and architecture decisions are recorded. Consolidated review items remain in the B0 and B1 records. |
| B2 V1 database baseline | TESTED | The V1 suite remains pinned to V1. Outstanding physical-integrity gates are tracked in B2. |
| B3-I01–I09 Google-first identity, registration, device proof, sessions | TESTED | The B3 checkpoint predates the B9 Google linking implementation. [B3 evidence](../architecture/B3/B3-I09_Authentication_Verification.md) |
| B3-LIVE-01 restricted Google onboarding pilot | INTEGRATED | [Pilot evidence](../architecture/B3/B3-LIVE-01_Google_OAuth_Pilot_Verification.md) applies to the restricted Android sign-in pilot. Full session, real SMTP, iOS and release credentials remain separate gates. |
| B4-I02A migration isolation | TESTED | V1 and V2 suites independently retain their targets. |
| B4-I02B Admin guard, audit and durable inbox/outbox | TESTED | SecurityConfigurationTests and AdministrationPersistenceTests exercise authoritative access, rollback, retries and deduplication. |
| B4-I03A current authorization and Admin directory | TESTED | AdminUsersControllerTests and SecurityConfigurationTests. Flutter wiring and final wire approval remain pending. |
| B4-I03B-1 V3 schema | TESTED | AdministrationRoleManagementMigrationTests covers fresh and populated upgrades, checksums and guard contention. Persistent rollout requires approval for its named target. |
| B4-I03B-2A session provenance | TESTED | DeviceAuthenticationTests and AuthenticationJourneyTests verify origin, rollback, concurrent proofs and refresh preservation. Legacy sessions remain supported. Deploy the new session writer only after V3 is applied on the authorized target. |
| B4-I03B-2B policy seed transaction | TESTED | AdministrationPersistenceTests exercises approval denial, typed operator audit, effective policy read, receipt replay, concurrency and rollback with a test-only authority. |
| B4-I03B-2B operational invocation | BLOCKED | Requires a trusted deployment operator identity and approved-change verifier bound to environment, UUID, change reference and policy fingerprint, plus the explicitly approved Student ID pattern. No HTTP bootstrap is exposed. |
| B4-I03B-3 first-Admin grant transaction | TESTED | FirstAdminProvisioningTests exercises approval, enrollment evidence, roster and request exclusions, concurrent grants, rollback and receipt reconciliation. AuthenticationJourneyTests verifies a grant after normal B3 authentication and subsequent Admin access on the same session. |
| B4-I03B-3 operational first-Admin grant | BLOCKED | Requires a trusted deployment adapter, protected designated mailbox, approved change record and separate target authorization. Live Google, university SMTP OTP and trusted-device verification must produce a current provenance-bearing session. |
| B4-I03B-4 role mutations | TESTED | AdminRoleManagementTests covers authoritative Admin changes, competing demotions, stale and no-op requests, membership and ownership prerequisites, and atomic audit and notification rollback. Flutter and deployment acceptance remain pending. |
| B4-I03B-5 security release gate | TESTED | A concurrent sign-out after HTTP authorization blocks the guarded role change. All 211 regression tests passed. |
| B4-I04 role requests | TESTED | Own history and submission, Admin review and decisions, serialized pending retries, promotion eligibility, audit, and inbox delivery are verified in AdminRoleManagementTests. Flutter acceptance remains pending. |
| B4-I05 institutional policy service | TESTED | AdminRoleManagementTests and OnboardingTests verify current Admin authorization, safe domains and patterns, revision concurrency, atomic audit and prospective registration rules. |
| B4-I05 institutional settings HTTP | TESTED | GET and PUT at `/api/v1/admin/institutional-policy` are verified through the security filter and the existing policy service. Flutter and deployment acceptance remain pending. |
| B5 Channels & Membership | TESTED | All 15 approved routes, request lifecycle and V4 owner-switch succession passed focused and full regression verification. Current file and Trash authorization passed the B7 HTTP and MySQL tests. |
| B6 secure uploads | TESTED | B6 BACKEND COMPLETE. All seven routes and the JDBC workflow passed isolated verification on disposable MySQL V5 and the 318-test full regression. Live provider, deployment and Flutter acceptance remain open. |
| B7 Files, Media and Trash | TESTED | B7 BACKEND COMPLETE. All 13 operations passed focused HTTP, MySQL and isolated storage verification. The full opt-in regression passed all 334 tests. Live provider and client acceptance remain open. |
| B8 Notifications, push preferences and retention | TESTED | B8 PARTIAL. All seven notification and preference routes, current-recipient event delivery and ordinary retention passed verification. Push endpoints, durable push intent, destination integration and operator audit receipt disposition remain open. |
| B9 Android Identity and Profile | TESTED | Current profile, role and membership reads, linked-provider status, transactional Google linking, and backend session restoration. FR-003 is DEFERRED and FR-167 remains open for dual-provider acceptance. |
| B10 local backend activation | IMPLEMENTED | B10 PARTIAL. B10 MySQL 8.4.11, host and emulator HTTPS, local ClamAV, isolated live R2 and isolated Gmail registration OTP were verified. The standalone Android acceptance APK is built and its signer is verified. The live run awaits Google Cloud confirmation and approval. Physical Android LAN and first Admin remain open. [B10 deployment and evidence](b10-lan-development.md) |
| Flutter Day 2 offline scope | IMPLEMENTED | User-reported offline checkpoint. Live backend integration is tracked separately. |

## API and test evidence

The OpenAPI 3.1 review blueprint records 68 controller operations, including the 65 B8 baseline operations and three B9 profile and linked-provider operations. The blueprint remains REVIEW. [OpenAPI 3.1 review blueprint](../api/UniSpace_Backend_OpenAPI_3_1_REVIEW.yaml)

The November 26, 2026 B4-I03B-3 regression checkpoint has **198 executed, 198 passed, 0 failed, 0 errors, and 0 skipped**. All 157 baseline tests passed, and the focused run passed 65 tests. Run `.\mvnw.cmd -B -ntp test "-Dunispace.mysql.tests=true"` on disposable MySQL 8.4. Keep the independent V1, V2 and V3 test scopes. Record counts and link the test class or integration evidence beside each promoted requirement. Live acceptance has its own evidence in the milestone table.

The B4-I03B-4 regression on disposable MySQL 8.4.11 has **210 executed, 210 passed, 0 failed, 0 errors, and 0 skipped**. It retains all 198 baseline cases and adds 12 role-management cases. Focused verification passed 106 cases across the affected Administration and security classes. V1, V2 and V3 were validated in the disposable migration suites.

The B4-I04 focused run passed 45 tests. The full regression on disposable MySQL 8.4.11 executed **219 tests, with 219 passed, 0 failed, 0 errors, and 0 skipped**. The suite retains all 211 baseline cases and adds eight role-request cases.

The B4-I05 service checkpoint passed 55 focused cases and 227 full regression cases on disposable MySQL 8.4.11. After HTTP approval, 66 focused cases passed. The complete regression executed **231 tests, with 231 passed, 0 failed, 0 errors, and 0 skipped**. The suite retains all 227 baseline cases and adds four HTTP cases. V1–V3 match their checkpoint hashes.

### B5 service checkpoint

The November 27, 2026 focused run executed **20 tests, with 20 passed, 0 failed, 0 errors, and 0 skipped** on disposable MySQL 8.4.11. The full opt-in Maven regression executed **251 tests, with 251 passed, 0 failed, 0 errors, and 0 skipped**, including all 231 B4 baseline cases. V1–V3 match their starting SHA-256 hashes. The suite used dynamically assigned Testcontainers endpoints. OpenAPI 3.1 validation resolved all 264 local references and matched all 23 implemented operations to controllers. B5 tests invoke application services and exercise the actual database authorization and transaction boundaries. That checkpoint covered application services. HTTP delivery is recorded below.

### B5 finalization

The B5 finalization focused run passed **33/33**, with 0 failures, 0 errors and 0 skips on disposable MySQL 8.4.11. `ChannelMembershipTests` exercised every approved B5 route through Spring Security and MySQL. `MembershipSwitchMigrationTests` verified the populated V3 upgrade to V4, repeat validation and rejection of invalid nominations. OpenAPI 3.1 validation resolved all 448 local references and matched all 38 implemented operations to controllers.

The November 27, 2026 final opt-in Maven regression executed **264 tests, with 264 passed, 0 failed, 0 errors and 0 skipped**. It includes all 251 baseline cases and 13 new HTTP, concurrency and migration cases. The suite used 22 dynamically assigned MySQL Testcontainers endpoints. V1–V3 retain their original SHA-256 hashes. The persistent local database was untouched.

The approved HTTP surface covers channel creation, discovery, details and roster, join and switch requests, own history and cancellation, approver queues and decisions, voluntary departure, owner removal of a regular member, and Admin listing, rename, deletion and exceptional owner removal. At 0/6 the first approval assigns the owner. From that commit onward the new owner decides remaining requests. The 5/6 last-seat race uses the current owner.

Writes use read-committed transactions. Admin mutations and submission fan-out take the Administration guard, followed by affected user IDs in ascending order. Session and device rechecks follow the user locks. Decisions and membership changes lock the affected channels in ascending ID order. Applicant cancellation serializes with decisions through the requester lock and the conditional terminal-state write. The existing owner-membership foreign key, membership primary key and conditional same-target pending unique key remain authoritative. The exclusive channel lock serializes the six-seat check. Reads use a consistent snapshot and keyset pages of up to 100 rows. Name search matches trimmed, case-insensitive literal prefixes. Roster names and owner identity are visible to members of that channel and current Admins.

Approval, rejection, cancellation, removals, departures, creation, rename and deletion write audit records in the business transaction. Required membership notices use the existing deduplicated outbox. The existing worker can create inbox entries with 90-day expiry. Audit writes carry the existing 365-day retention timestamp. Use own request history to reconcile an ambiguous submission or decision before retrying.

Channel deletion uses authoritative V1 file metadata. The Admin listing reports distinct active, Trash and other references, along with members, channel version and pending request count. Supply `expectedVersion` and `expectedPendingRequests` as the DELETE query parameters. The transaction locks and rechecks the channel, refuses current or restore references of any status, cancels pending requests referencing the channel, and detaches live request references while preserving snapshots and terminal history. Upload and File Management own reconciliation and detachment of in-flight uploads and deleted-file references under the same channel lock.

V4 adds nullable `membership_requests.successor_user_id` with a restrictive user foreign key and a check requiring SWITCH, a source snapshot and a different successor. The populated upgrade test retains V3 request rows and leaves their nomination null. A source owner with remaining members nominates a successor at submission. Source membership and ownership remain in place while pending and after rejection or cancellation. On approval the transaction locks the successor with the other users, rechecks eligible source membership and commits succession and admission together. A successor who departed or rejoined after nomination fails the approval. A persistent target requires separate migration authorization.

The requester row lock enforces one pending submission across destinations. A same-target retry returns 200 with the existing request, a new submission returns 201, and a different destination while pending returns 409. Rejected and cancelled requests remain in history and permit a new submission. Applicant cancellation applies to PENDING only. V4 preserves pre-existing request rows, including any across-destination pending requests from V3. They can be reviewed or cancelled through the approved operations. B6 and B7 independently check current role and membership for uploads, file access and Trash, including after departure, removal or switching.

The [review-only API blueprint](../api/UniSpace_Backend_OpenAPI_3_1_REVIEW.yaml) records the implemented B5 operations, DTOs, authorization and pagination. Flutter integration remains **0/150**.

Institutional Settings uses one effective policy row. The service serializes replacements with the Administration guard, rechecks the actor's Admin session, and updates the policy under a revision predicate. A committed change records the previous and new revisions in the audit event. The approved history is the revision audit trail under the existing audit retention policy.

Role-request submission locks the requester before checking the current STUDENT session and inspecting pending requests. Decisions take the Administration guard first, lock the affected users in ID order, then recheck the Admin session and lock the request. Approval consumes only the selected request, so the guarded role transition checks remaining requests and membership normally. Rejection preserves the role and its version. Future Channels writers must lock the affected user and recheck eligibility before changing membership or requests. Future account or provider changes that can remove a functioning Admin must acquire the Administration guard.

### Durable submission retry follow-up

V1–V3 do not store a submission idempotency key. A matching retry reuses the same pending request. After a rejection, an ambiguous retry can create a new request. Clients can check their own history before retrying a submission with an unknown outcome.

A possible forward-only migration adds a nullable client UUID and a requester-scoped unique key. Existing history can retain NULL keys. With a separately approved wire contract, a retry with the same key and requested role would return the saved request after a decision, and a different role using the same key would conflict.

```sql
ALTER TABLE role_requests
    ADD COLUMN submission_idempotency_key BINARY(16) NULL,
    ADD UNIQUE KEY uq_role_requests_requester_submission_key (requester_user_id, submission_idempotency_key);
```

### B6 secure uploads checkpoint

The B6 source implements the upload intent, provider-confirmed parts, exact-length signed authorization, asynchronous verification and publication, owner history, cancellation, and cleanup. Pending file references continue to block B5 channel deletion until storage cleanup is confirmed. The worker allows publication after type and size verification, a clean scanner result, and a fresh channel authorization check. The production adapter uses the AWS S3 SDK with a private, environment-selected R2 bucket. The API omits PUT part confirmation because R2 ListParts supplies authoritative sizes and ETags.

The focused V5 run executed **54 tests, with 54 passed, 0 failures, 0 errors and 0 skips**. This includes the prior 32 B6 tests, two clean and populated migration tests and 20 JDBC and HTTP cases. The isolated context enables all seven upload operations with deterministic storage and scanner fixtures. The tests exercise concurrent creation and completion, cancellation, current membership and promotion, channel deletion, failed provider calls, restart reconstruction, actual JDBC audit and outbox rollback, and system-attributed cleanup. V1–V4 retain their starting SHA-256 hashes.

The November 27, 2026 full opt-in Maven regression executed **318 tests, with 318 passed, 0 failures, 0 errors and 0 skips**. The 26 baseline suites retain all 296 prior cases. The two new suites add 22 cases. Testcontainers used dynamically assigned MySQL endpoints.

OpenAPI 3.1 validation resolved **530 local references** and matched **45 operations** against controllers. The B6 evidence adds 17 tested backend obligations and four implemented obligations. Live R2, deployed scanning and Flutter integration remain pending. See migration, deployment and client prerequisites in the [B6 workflow guide](../architecture/B6/B6_Upload_Workflow.md).

### B7 files, media and Trash

B7 adds an authorized channel library with title search, category filtering and bounded cursor pages. An ACTIVE file requires a completed managed B6 upload receipt and a publication timestamp. Students need current channel membership. Sub-Management can view across channels and manage only its own uploads. Management and Admin can manage across channels. A channel owner follows the same file-ownership rules as other members.

Mutations lock the acting user and session, channels in ascending ID order, and then the file. Filename allocation shares the B6 channel lock and the database's active-name constraint. Rename and move preserve the file ID, original uploader and object. The B6 receipt retains the original upload ID, file ID and channel snapshot. Its filename becomes null after a file change because V5 stores a single mutable name. Clients obtain the current name with authorized B7 metadata.

| Lifecycle point | Backend behavior |
|---|---|
| ACTIVE | Verified files are available through authorized discovery, metadata and grants. |
| TRASHED | Remove from active reads and grants. Preserve the object and the last channel. Restore requires an available original object and current authorization before the database UTC cutoff at 30 days. |
| DELETION_PENDING | Commit irreversible intent from ACTIVE or TRASHED, including automatic expiry. An authorized request returns 202 while pending. Live and restore-channel references continue to block channel deletion. |
| Confirmed provider absence | Use B6's exact-key advisory lock. Check the object ownership marker, size and MIME type before removal. Verify absence and check bucket access. Remote I/O runs between short database transactions. |
| DELETED | Commit audit, the original uploader's notification intent and outbox acknowledgment together. Clear storage and channel references and remove playback progress. Keep a detached tombstone for the upload receipt. Later file requests return 404. |

Existing outbox storage and the B6 scheduler support cleanup. Provider and database failures leave deletion intent retryable with backoff. On restart after remote success, the worker checks absence before issuing another delete. Logical Trash access ends at the 30-day deadline. Physical removal follows worker processing and can be delayed by an outage. Channel deletion remains an explicit Admin operation.

Rename, move, Trash and restore write audit and original-uploader file-activity notification intents. Permanent deletion records the request and enqueues the notification when the object removal is confirmed. Expiry and confirmation use system attribution and the existing 365-day audit retention timestamp policy.

View and download grants use object-scoped signed GET requests with a two-minute lifetime, a signed If-Match header and no-store responses. Video clients can send a Range header. The backend rechecks access after storage inspection. A previously issued link can work until expiration. Exported copies remain device-owned. PDF uses the original document. PPT/PPTX expose original-file fallback for a compatible client or download. Progress belongs to the current user and stable video ID. Completed playback resumes at position zero. Flutter owns playback and viewer behavior, completion signals and native export.

B7 uses V1–V5 and the existing disabled-by-default uploads/storage activation flag. Deployment acceptance still requires a stable private bucket, scoped storage credentials, live grant, Range and cleanup verification, deployed ClamAV and client acceptance. The [OpenAPI review blueprint](../api/UniSpace_Backend_OpenAPI_3_1_REVIEW.yaml) documents the wire contract.

The focused run executed **19 tests, with 19 passed, 0 failed, 0 errors and 0 skipped**. It includes 16 new B7 MySQL and HTTP cases, the existing B6 upload HTTP journey and two R2 adapter cases. The loopback verifies the signed GET path, Range transfer and simulated expiry and rejects anonymous requests. MySQL exercises competing rename and move operations, membership and role changes, Trash and restore races, deletion and channel guards, and audit and outbox rollback after provider work.

The November 27, 2026 full opt-in regression executed **334 tests, with 334 passed, 0 failed, 0 errors and 0 skipped** on disposable MySQL **8.4.11**. All 318 B6 baseline cases remain in the suite. V1–V5 match the starting SHA-256 hashes. OpenAPI 3.1 validation resolved **673 local references** and matched **58 implemented operations** to controllers, including 13 from B7.

### B8 notifications, push preferences and retention

The approved User Flows Addendum v1.1 supersedes the original UF-NOT-07 scope for mark-all-read and manual deletion under FR-152. FR-154 approves the empty-channel Admin alerts that UF-NOT-02 listed as proposed. [User Flows Addendum v1.1](../requirements/UniSpace_User_Flows_and_User_Journeys_Addendum_v1_1_FINAL.md)

The inbox uses descending notification IDs and an exclusive cursor. The database filters manual deletions and the 90-day UTC cutoff on every inbox and badge query. Read timestamps are set once. Soft deletion is idempotent while the tombstone is in retention. Delivery and mark-all-read serialize on the recipient user row. Mark-all-read returns the number updated and the unread count in the same transaction. New delivery after that transaction is unread.

The worker claims the existing inbox outbox with a fenced 60-second lease, retries with backoff, and records terminal failures. Inbox writes and acknowledgment commit together. Each review submission is resolved once per logical event under the Administration guard. Occupied channels route pending requests to the current eligible owner. Pending empty-channel requests route to active Admins. Role-promotion reviews route to functioning Admins. Resolved requests no longer need a reviewer notice. Previous B4/B5 fan-out rows remain valid inputs and retain their inbox keys. Outcome and file notices keep the producer's intended recipient. Inbox responses expose typed resource references without payload details, private file names or storage URLs. The destination API always enforces current access.

The four push preferences are independent. The four values are returned even when unset, with `pushEnabled: null` until a user sets a category. No approved effective default was located. The legacy stored upload category is exposed as `FILE_ACTIVITIES`. The approved sources define an announcement preference where announcements exist and establish no announcement publisher or authorization contract.

The existing schema supports bounded retention without a migration. Notification cleanup walks primary-key windows and purges entries that reach 90 days. The audit job removes ordinary rows only after both the recorded deadline and 365 days since occurrence. Two operator audit actions remain protected because Administration uses their attribution and digest to verify exact retries under the V3 guard. The actions are `INITIAL_POLICY_SEEDED` and `FIRST_ADMIN_PROVISIONED`. FR-155 remains open for disposition of those receipts and any institution-specific hold policy. Before ordinary audit retention can apply to these rows, approve and backfill durable operator receipts with operation kind and UUID, effect or nomination digest, and the original attribution. Keep replay verification under the existing guard and verify matching retries before removing the audit exception.

MySQL and trusted-device enrollment contain no APNs or FCM endpoint credentials. Durable push intent, provider acceptance and actual device delivery each require separate work and evidence.

A minimal forward-only V6 proposal would create one InnoDB table, `device_push_endpoints`. The new table starts empty and leaves existing trusted devices and sessions usable. Its proposed columns and constraints are:

| Field | Proposed definition |
|---|---|
| `id` | Auto-increment primary key, `BIGINT UNSIGNED` |
| `device_id` | `BIGINT UNSIGNED NOT NULL`, foreign key to `trusted_devices(id)` with `ON DELETE RESTRICT` |
| `provider` | Case-sensitive `VARCHAR(8) NOT NULL`, checked to `FCM` or `APNS` |
| `token_ciphertext` | `VARBINARY(2048) NOT NULL`, authenticated encryption envelope |
| `token_digest` | `BINARY(32) NOT NULL`, keyed digest for duplicate detection |
| `created_at`, `updated_at`, `revoked_at` | UTC `DATETIME(6)`, with `revoked_at` nullable |
| Unique keys | `(device_id, provider)` and `(provider, token_digest)` |

Registration would derive the device from an active full session and require approved fresh proof for that device. A cross-account token conflict would deny reassignment. Dispatch would recheck endpoint, account, device and session revocation, plus the current preference and target authorization. A rejected token would be revoked. Provider I/O would run outside database transactions and token material would stay outside logs. The enrollment and removal routes, key lifecycle, null-preference behavior and device enrollment contract require separate approval. The V6 proposal has no executable migration in this change.

The focused rerun on disposable MySQL 8.4.11 executed **13 tests, with 13 passed, 0 failures, 0 errors and 0 skips**. NotificationTests covers current-session and recipient privacy, cursor and badge behavior, manual deletion, preference isolation, producer routing, and exact UTC cutoffs. UploadLifecycleTests verifies completion, failure, rename, move, Trash, restore and confirmed permanent deletion through the real inbox worker and isolated storage/scanning. AdministrationPersistenceTests remains the evidence for rollback after an inbox insertion, lease expiry, retry, terminal status and one claim per event.

The November 27, 2026 full opt-in regression on disposable MySQL 8.4.11 executed **347 tests, with 347 passed, 0 failures, 0 errors and 0 skips**. It includes all 334 B7 baseline cases and 13 B8 cases. V1–V5 match their starting SHA-256 hashes. The runs used dynamically assigned MySQL ports and isolated provider fixtures.

OpenAPI 3.1 validation resolves 739 local references and matches 65 implemented operations to controller mappings. The ledger's 150 MVP IDs and their primary owners match B0-01 v0.2.1.

### B9 Android Identity and Profile

`GET /api/v1/me/profile` returns the caller's registered first and last names, Student ID, verified university email, current system role, optional current channel and ownership flag, and linked-provider flags. Missing required Personal Details produce `PROFILE_UNAVAILABLE`. The existing `GET /api/v1/me/authorization` remains the lightweight role read. Profile target-user parameters and post-activation edits are rejected. The approved Personal Details flow is read-only after activation. Allowed provisional edits continue through `PUT /api/v1/me/onboarding/profile`. [User Flows v1.0, UF-PRO-01](../requirements/UniSpace_User_Flows_and_User_Journeys_v1_0.md)

`GET /api/v1/me/linked-providers` returns the caller's Google and Apple association flags. `POST /api/v1/me/linked-providers` accepts Google ownership proof against a fresh challenge issued by `POST /api/v1/auth/challenges` with `purpose: LINK_PROVIDER`. The challenge is bound to the exact user and session. The service verifies proof before taking locks, rechecks current access, and uses the V1 provider-subject and per-user provider unique keys. A fresh request for the same subject returns existing status. Cross-account ownership and an attempt to replace an existing Google identity return the same `PROVIDER_LINK_CONFLICT`. A verified conflict consumes its challenge. Email equality grants no authority. Only a current account with an existing other-provider association can gain its first Google link through this flow. Apple-only associations in tests are seeded in disposable MySQL as fixtures. [Approved linking flow](../requirements/UniSpace_User_Flows_and_User_Journeys_Addendum_v1_1_FINAL.md)

FR-003 is DEFERRED for the Android MVP. The planned Flutter Apple control is disabled and labeled Coming Soon. Google-to-Apple linking and live dual-provider acceptance remain open under FR-167. The backend session suite exercises reusing an access JWT and rotating a stored refresh token in a newly started Spring Boot context, then verifies sign-out revocation. FR-126 remains a Flutter cold-start acceptance item.

The focused B9 suite executed **95 tests, with 95 passed, 0 failures, 0 errors and 0 skips** on disposable MySQL 8.4.11. GoogleAuthenticationTests verifies same-session challenge binding, nonce and expiry, repeat proof, current revocation, same-provider replacement conflicts, competing accounts, and a link racing first Google sign-in. ChannelMembershipTests verifies private profile data, current role, join and departure, ownership transfer, and denied active profile edits. OnboardingTests covers permitted provisional edits and validation. SessionLifecycleTests verifies restoration, rotation and revocation.

The November 27, 2026 full regression executed **355 tests, with 355 passed, 0 failures, 0 errors and 0 skips**. It retained all 347 baseline cases and added five Google linking, two profile and one session-restoration case. Maven reported BUILD SUCCESS. Surefire reached its fork shutdown deadline after the test results were recorded. V1–V5 SHA-256 hashes match the pre-B9 snapshot. Both runs used disposable, dynamically addressed MySQL databases.

OpenAPI 3.1 validation resolved **753 local references** and matched **68 implemented operations** to controller mappings. The 150 MVP IDs and primary owners still match B0-01 v0.2.1.

### B10 local backend activation

The November 27, 2026 focused run executed **17 tests, with 17 passed, 0 failures, 0 errors and 0 skips**. The final opt-in regression executed **356 tests, with 356 passed, 0 failures, 0 errors and 0 skips**. It retained every case in the 29 B9 suites and added one HTTPS profile case. The final run observed 28 dynamically assigned Testcontainers MySQL ports and completed within Surefire's fork shutdown deadline.

The isolated persistent B10 MySQL 8.4.11 instance applied V1–V5 and retained migration history and verified schema constraints across the API restart. Migration SHA-256 hashes match the pre-B10 snapshot. The API serves loopback HTTPS using a configurable address and port. The Windows smoke check and a read-only Android emulator verified the certificate and the protected profile response. The physical phone test and Windows firewall rule are deferred. ClamAV passed live local clean, EICAR, timeout, unavailability and restart checks.

The follow-up R2 configuration check loaded the ignored local credential file and received HTTP 200 from a signed `HeadBucket` request to `unispace-dev`. A fixture verified the launcher supplies the four R2 settings to the `lan-dev` process with uploads disabled. Both focused R2 adapter tests passed. Live fixture uploads, signed reads, publication and cleanup still require approval and end-to-end evidence.

The approved R2 prefix returned empty object and multipart listings. The separate readiness test passed with disposable loopback MySQL, synthetic Student sessions, scoped in-memory storage and real local ClamAV. The full backend regression passed **356/356** with no failures, errors or skips. [Readiness command and evidence](b10-lan-development.md#isolated-r2-acceptance-readiness)

Run-001 stopped on its first multipart initiation. The live R2 ID was 343 characters and exceeded the application's 255-character limit and database column. Zero parts and zero completed objects resulted. The separately authorized exact-session abort returned HTTP 204, and final prefix listings were empty. The post-attempt full regression passed **356/356** with zero failures, errors or skips. [Run-001 evidence and proposed compatibility fix](b10-lan-development.md#run-001-result-and-compatibility-proposal)

The approved compatibility fix adds forward-only V6, validates and preserves complete IDs up to 1024 characters, and confirms the recorded key and ID through ListParts before aborting. The acceptance journal preserves the complete returned value before validation. Disposable MySQL passed fresh V1–V6 and populated V5-to-V6 verification. **80 focused tests and 374 full-regression tests passed**, with zero failures, errors or skips. All 356 baseline tests were retained. The fork shutdown warning occurred during connection pool shutdown after the tests. V1–V5 SHA-256 hashes match the pre-change snapshot. V6 rollout to persistent MySQL still requires separate approval.

The separately approved Run-002 passed isolated live R2 acceptance. Disposable loopback MySQL applied V1–V6. The run preserved all four 343-character provider IDs and verified multipart resume, private downloads and Range, ClamAV outage and recovery, cancellation and exact-resource cleanup. The journal matched the approved budgets. Independent prefix listings found zero objects and zero incomplete multipart sessions after cleanup. The post-run regression passed **374/374** with zero failures, errors or skips. The fork shutdown dump confirmed that Spring was still waiting for Hikari during teardown after the tests. [Run-002 test and cleanup evidence](b10-lan-development.md#run-002-isolated-live-r2-acceptance)

The isolated Gmail registration OTP pilot verified one approved university inbox delivery and successful code verification through the registration API with disposable MySQL V1–V6. Docker confirmed removal of the disposable container. [Gmail pilot evidence](b10-lan-development.md#isolated-gmail-registration-otp-pilot)

The Google configuration audit verified the product app's `dev.unispace.unispace` debug APK package and signer. The current Flutter source uses offline demo authentication. The standalone acceptance APK deliberately uses the verified B3 package `com.unispace.pilot.unispace_oauth_pilot` and its debug signer. The B3 pilot proved the restricted onboarding path. The proposed B10 run uses disposable V1–V6 MySQL, two Google ID-token requests and one Gmail registration send. Confirm the matching Google Cloud entries, emulator and approved account and inbox before live authentication. [Google setup and approval scope](b10-lan-development.md#google-and-university-email)

The Google audit reran the full backend suite on November 27, 2026. Maven reported **383 executed, 383 passed, 0 failures, 0 errors and 0 skipped**. All suites from the 374-test R2 baseline retained their counts. The nine additional tests are seven SMTP adapter tests and two B10 SMTP scope tests already in the repository. The separate offline OTP harness passed **1/1** with the in-memory mailbox. The regression recorded 30 distinct disposable MySQL endpoints and Docker confirmed removal of all 30 containers. The offline OTP harness used its own disposable loopback schema and its container was also removed. Neither run used port 3308 or 3309. [Regression commands and fixture evidence](b10-lan-development.md#google-audit-regression)

APK preparation passed `assembleDebug` and `lintDebug`. Android Build Tools verified the APK package and signing certificate. The focused backend run passed **36/36** with zero failures, errors and skips. Docker confirmed removal of its three disposable MySQL containers and the initial host smoke container. Their ports excluded 3308 and 3309. The accepted **383-test** full baseline remains in place. [Standalone APK source and instructions](../../tools/b10-android-acceptance/README.md)

The byte-identical acceptance APK passed its own anonymous HTTPS check on a fresh Google Play AVD. The system picker opened Downloads, the APK imported the disposable API certificate, and `GET https://10.0.2.2:18443/api/v1/me/profile` returned **401 `AUTHENTICATION_REQUIRED`**. DocumentsUI cold-launched in 7.29 seconds with no ANR since boot. The first UI query arrived before the picker exposed its root. The earlier System UI stall did not reproduce and its trace was unavailable. Separate Android instrumentation passed three checks using the same app code: anonymous 401, rejection of an unrelated certificate, and rejection of a trusted `127.0.0.1` certificate when connecting to `10.0.2.2`. Both fixtures applied V1–V6 in disposable loopback databases with Google and SMTP disabled. [Android smoke instructions](../../tools/b10-android-acceptance/README.md#use-on-isolated-https)

The approved first B10 live Google attempt stopped before token exchange. The APK passed anonymous HTTPS and the disposable API issued two Google challenges. Neither was consumed, and the APK ended at `STOPPED`. No Gmail send was attempted. The database recorded zero accounts, provider identities, restricted flows, devices and sessions before Docker removed the exact disposable container. The 383-test backend baseline remains the regression checkpoint. [Run-001 evidence](b10-lan-development.md#google-and-trusted-device-run-001-outcome)

Run-003 passed live Google Sign-In through restricted onboarding. The APK parsed one real Google ID token. Two challenge issuances and three token submissions verified nonce mismatch, restricted exchange and consumed-challenge replay rejection. The isolated database recorded one provisional account and no OTP, device or session rows before Docker confirmed removal. [Run-003 evidence](b10-lan-development.md#google-diagnostic-run-003-outcome)

**B10 PARTIAL.** Live Android trusted-device and restart evidence, persistent institutional policy, new-device OTP and first-Admin workflows remain open. Normal uploads remain disabled. The OpenAPI 3.1 review blueprint validates and records the same 68 implemented operations. The B10 edit records deployment and client transport guidance. Requirements remain **131/150 implemented or better**, **112/150 tested** and **0/150 Flutter-integrated**. [B10 deployment, test evidence and remaining prerequisites](b10-lan-development.md)

## Operational policy seed prerequisite

`InitialPolicySeedService` is available exclusively in a non-web Spring context. The future deployment adapter must derive its operator from authenticated deployment context and verify a change approval for the exact operation, reference, environment and requested policy. The policy digest is lower-case hex SHA-256 over UTF-8 bytes of `rsu.ac.th`, a newline, and the exact Student ID pattern. The production authority, actual approved pattern and institution-approved examples are pending.

The initial policy validator accepts concatenated ASCII literals and simple ASCII character classes, optional paired anchors, fixed repetition and at most one finite variable repetition. A match must have a length from 1 to 64, and patterns are capped at 512 characters. Pattern validation preserves B3 full-match semantics. The command core accepts no default pattern. A repeated UUID can return the recorded outcome while the matching audit event is retained. After audit expiry the durable guard receipt still prevents another seed, and a replay requires operator review.

## Operational first-Admin prerequisite

`FirstAdminProvisioningService` is available only in a non-web Spring context. A deployment implementation of `FirstAdminApprovalAuthority` must authenticate the operator, verify the approved environment and change reference, bind approval to the operation UUID and nominated user and session IDs, and load the designated university address from protected configuration. The application supplies no default approval authority or command runner. The grant requires a current B3 access session originated by the exact OTP-authorized enrollment. Provider challenge proof and full session creation must be within 15 and 5 minutes, respectively. Refresh does not extend these windows.

The V3 guard serializes the grant. The role version, operator audit, receipt and inbox outbox event commit together. Replaying the exact approved nomination can reconcile a recorded outcome while its audit evidence remains available. An existing Admin, incompatible membership or pending requests, or a different nomination after completion requires operator resolution.

## MVP requirement ledger

### Application & API Integration

| ID | Approved requirement | State | Evidence or dependency |
|---|---|---|---|
| FR-001 | All end-user functions, including staff and administration, are available through the Flutter mobile app for Android and iOS; no separate web dashboard is required. | BLOCKED | Flutter Day 2 offline checkpoint is user-reported. Live mobile API acceptance and missing modules remain open. |

### Identity, Authentication & Sessions

| ID | Approved requirement | State | Evidence or dependency |
|---|---|---|---|
| FR-002 | Users can sign in with a Google account. | TESTED | Google provider proof and single-use exchange. GoogleAuthenticationTests and AuthenticationJourneyTests. |
| FR-003 | Users can sign in with an Apple account. | DEFERRED | Android MVP scope defers Apple sign-in. Flutter plans a disabled Coming Soon control. |
| FR-004 | Following initial Google or Apple authentication, the system creates a provisional user account with the STUDENT role unless the identity has been explicitly provisioned as staff. The account becomes ACTIVE only after required registration and university email verification succeed. | DESIGNED | Google provisioning and activation tested. Explicit Google/Apple scope remains open. |
| FR-006 | Users with completed registration and valid trusted-device sessions can resume UniSpace without signing in again. Users with incomplete registration resume onboarding according to the registration recovery policy. | TESTED | SessionLifecycleTests verifies persisted access and refresh across a new backend application context. OnboardingTests verifies provisional recovery. |
| FR-007 | Users can explicitly sign out. | TESTED | Current-device sign-out. SessionLifecycleTests. |
| FR-008 | Users can view their own profile and linked sign-in identity. | TESTED | ChannelMembershipTests, GoogleAuthenticationTests and AuthenticationJourneyTests verify caller-scoped Personal Details and linked-provider status. |
| FR-009 | Users can view their current system role and active channel membership. | TESTED | ChannelMembershipTests verifies current role, pending requests, active membership, ownership transfer, and departure. |
| FR-113 | First-time users authenticate using Google or Apple before starting UniSpace registration. | DESIGNED | Google verified before registration. The Apple path remains pending. |
| FR-114 | The system retrieves first and last names from the authentication provider when available. | IMPLEMENTED | Google verifier maps both names. The regression directly asserts the given-name branch. |
| FR-115 | First and last names are displayed in editable fields. Missing names must be entered manually. | IMPLEMENTED | Onboarding returns writable provisional profile fields. Flutter editing and missing-name behavior need client acceptance. |
| FR-116 | Users must provide their Student ID during registration. | IMPLEMENTED | Onboarding requires the Student ID field. The directly tested format and uniqueness evidence is recorded under FR-117. |
| FR-117 | The system validates Student ID format and uniqueness before registration can continue. | TESTED | Pattern and uniqueness. OnboardingTests. |
| FR-118 | Both Google and Apple users must provide a university organizational email address. | DESIGNED | Google path requires the institutional address. Apple branch pending. |
| FR-119 | The system validates the organizational email against permitted university email domains. | TESTED | Exact domain allowlist. OnboardingTests. |
| FR-120 | The system sends a verification code to the provided university email address. | TESTED | Controlled delivery in OnboardingTests and one successful live Gmail registration OTP delivery to the approved university inbox in isolated B10 acceptance. |
| FR-121 | Users must enter a valid verification code to confirm ownership of that email address. | TESTED | Successful mailbox proof consumes the OTP. OnboardingTests. |
| FR-122 | Users can request another code when the previous code expires or is not received, subject to security limits. | TESTED | Resend cooldown and replacement. OnboardingTests. |
| FR-123 | Registration is completed only after the required profile information and university email verification succeed. | TESTED | Profile and email verification before activation. OnboardingTests. |
| FR-124 | Users with incomplete registration cannot access protected UniSpace features. | TESTED | Restricted-flow denial on protected access. SecurityConfigurationTests and AuthenticationJourneyTests. |
| FR-125 | Successfully registered users can remain signed in on their trusted devices while their sessions remain valid. | TESTED | Session creation and current persisted trust. DeviceAuthenticationTests and SessionLifecycleTests. |
| FR-126 | Reopening UniSpace on the same device with a valid trusted session navigates directly to Home. | NOT_STARTED | Backend session restoration passed after a new application context startup. Flutter cold-start routing acceptance remains open. |
| FR-127 | Signing in from a new or untrusted device requires Google or Apple authentication. | DESIGNED | Google new-device flow tested. Apple branch pending. |
| FR-128 | New or untrusted devices require an additional verification code sent to the user's previously verified university email. | TESTED | New-device OTP is bound to the verified address. DeviceAuthenticationTests. |
| FR-129 | After successful device verification, the system can establish a persistent trusted session on that device. | TESTED | Persistent trusted session after cryptographic proof. DeviceAuthenticationTests and AuthenticationJourneyTests. |
| FR-130 | Expired, invalid, or revoked sessions must undergo the appropriate reauthentication process. | TESTED | Credential expiry, refresh and reauthentication. AuthenticationJourneyTests and SessionLifecycleTests. |
| FR-131 | Users can explicitly sign out, ending their current authenticated session. | TESTED | Current authenticated session and device trust revocation. SessionLifecycleTests. |
| FR-132 | The system preserves incomplete registration progress during temporary interruptions, including backgrounding, navigation, and application restarts. | TESTED | Saved provisional profile and recovery endpoints. OnboardingTests. Client lifecycle acceptance remains pending. |
| FR-133 | Users can resume registration from the last appropriate onboarding step following an ordinary application restart or operating-system process termination. | IMPLEMENTED | Saved progress API and fixture recovery exist. Flutter process-death restoration remains to be verified. |
| FR-134 | Invalid or duplicate Student IDs and other validation errors must not erase unrelated valid form inputs. | IMPLEMENTED | Backend validation rejects bad IDs without replacing saved profile. Flutter input preservation remains to be verified. |
| FR-135 | Following an uninstall and reinstall during incomplete registration, users must authenticate again with Google or Apple and restart onboarding from the first registration step. | DESIGNED | Secure-provider recovery exists for Google. Reinstall behavior and Apple remain pending. |
| FR-136 | Restarting onboarding must safely reuse or reconcile an existing provisional account without creating duplicate account records. | IMPLEMENTED | Google subject reuse and collision protection are tested. Full cross-provider restart and Flutter recovery acceptance remain pending. |
| FR-137 | Users who have already completed registration must not be required to repeat student onboarding when signing in again. | TESTED | Known active Google account proceeds to device verification. AuthenticationJourneyTests. Apple is tracked separately under FR-003. |
| FR-156 | Email OTPs expire after 10 minutes, permit resending after 60 seconds, and become invalid after five incorrect attempts. Codes are single-use; replacement codes invalidate earlier codes. | TESTED | OTP expiry, cooldown, attempts and replacement. OnboardingTests and DeviceAuthenticationTests. |
| FR-158 | Trusted-device status persists without a fixed expiration until sign-out, explicit revocation, or a security event. Device trust does not override session or token expiration. | TESTED | Device trust lifecycle and independent session expiry. DeviceAuthenticationTests and SessionLifecycleTests. |
| FR-167 | Authenticated users may securely link both Google and Apple sign-in identities to one UniSpace account. Linking requires proof of provider ownership, preserves account uniqueness, and prohibits automatic merging based only on matching email addresses. | DESIGNED | Google linking and status are implemented and tested with bound proof, conflicts, and concurrent claims. Apple proof and live dual-provider acceptance remain open. |

### Administration & Policy

| ID | Approved requirement | State | Evidence or dependency |
|---|---|---|---|
| FR-005 | The system has an initially provisioned ADMIN account; ordinary registration cannot grant ADMIN privileges. | BLOCKED | Ordinary registration creates STUDENT. The operator-only grant transaction is tested. Production authority, approved deployment inputs, and live verification remain pending. |
| FR-010 | A STUDENT may request promotion to SUB_MANAGEMENT or MANAGEMENT from within the app. | TESTED | Full-session Student submission and own history, validation, serialized pending deduplication, and resubmission after rejection. AdminRoleManagementTests. |
| FR-011 | ADMIN can review, approve or reject role-promotion requests. | TESTED | Admin-only queue and review, conflicting decisions, prerequisite checks, and atomic approval or rejection. AdminRoleManagementTests. |
| FR-012 | ADMIN can assign, change or revoke staff roles, subject to preserving at least one functioning administrator. | TESTED | Versioned Admin assignments, current authorization, and roster eligibility verified in AdminRoleManagementTests. |
| FR-013 | Role and permission changes take effect for subsequent protected actions without requiring creation of a new account. | TESTED | The same access token observes the new role on its next protected request and loses Admin access after demotion. AdminRoleManagementTests. |
| FR-101 | SUB_MANAGEMENT can view and upload content in any channel but can rename, trash or permanently delete only items they uploaded. | TESTED | B6 and B7 verify cross-channel upload and viewing, with file management and restoration scoped to own uploads. |
| FR-102 | MANAGEMENT can view, upload, rename, move, trash and permanently delete items across all channels. | TESTED | B6 and B7 verify cross-channel upload, viewing and management under current role authority. |
| FR-103 | ADMIN has MANAGEMENT-level file permissions and can also rename channels, delete eligible channels under FR-034, handle join requests for empty channels and manage staff role assignments. | TESTED | B4 and B5 verify current Admin guards. B7 verifies cross-channel Admin file authority and preserves channel deletion safeguards. |
| FR-104 | ADMIN can view a read-only directory of registered user accounts and their assigned roles. | TESTED | Admin-only paged directory and detail. AdminUsersControllerTests and SecurityConfigurationTests. |
| FR-109 | User account editing or deletion is not available as a general administrative function; changing roles is the defined exception. | TESTED | Admin directory edits and deletion are denied. The dedicated role operation is verified in AdminRoleManagementTests. |
| FR-112 | An existing ADMIN can promote a registered user to ADMIN or revoke another ADMIN's ADMIN privileges. The system must retain at least one active ADMIN at all times and record every such role change in the audit log. | TESTED | Competing demotions recheck Admin authority, and roster and audit failures block the mutation. AdminRoleManagementTests. |
| FR-144 | A student must resolve existing channel membership, including necessary ownership transfer, before promotion to a staff role. Demotion does not automatically restore membership. | TESTED | Direct Admin assignments and request approvals enforce membership departure through the existing owner foreign key. Tests also verify the user remains outside the channel after demotion. AdminRoleManagementTests and ChannelMembershipTests verify that promotion cannot race channel admission into a staff membership. Wire integration remains pending. |
| FR-157 | Authorized Admins may configure Student ID validation patterns and permitted university email domains. Configuration changes must not automatically invalidate registered accounts. | TESTED | AdminRoleManagementTests and OnboardingTests verify the approved read and replacement routes, current Admin authorization, stale and no-op revisions, audit rollback, and prospective registration without invalidating existing accounts or sessions. Flutter acceptance remains pending. |

### Channels & Membership

| ID | Approved requirement | State | Evidence or dependency |
|---|---|---|---|
| FR-014 | A STUDENT who does not belong to a channel can create one new channel. | TESTED | POST /channels is verified for a current STUDENT, with duplicate membership and staff creation denied. ChannelMembershipTests. |
| FR-015 | Channel names must be unique across active and empty channels, ignoring case and surrounding whitespace; duplicate-name creation is rejected. | TESTED | ChannelMembershipTests verifies case-insensitive uniqueness across empty and occupied channels, simultaneous creation and Admin rename conflicts. |
| FR-016 | The channel creator automatically joins as a member and becomes the channel's initial owner. | TESTED | Creation tests verify the initial owner, membership, 1/6 projection and transactional rollback. ChannelMembershipTests. |
| FR-017 | Channel ownership is a channel-specific permission, not a fifth system role; the system roles remain STUDENT, SUB_MANAGEMENT, MANAGEMENT and ADMIN. | TESTED | ChannelMembershipTests verifies owner assignment and succession through the channel relationship while the creator retains STUDENT. |
| FR-018 | Each student may have only one active channel membership at a time. | TESTED | The V1 membership primary key and ChannelMembershipTests verify single membership under creation, retry and atomic switch. |
| FR-019 | Each channel may have no more than six student members, including its owner when that owner is a member. | TESTED | ChannelMembershipTests verifies the last-seat race with the current owner. One admission succeeds, the other reports CHANNEL_FULL, and the channel stays at 6/6. |
| FR-020 | Students can browse or find existing channels that accept membership requests. | TESTED | Discovery HTTP verifies case-insensitive literal prefix matching, pagination and authenticated access. ChannelMembershipTests. |
| FR-021 | Students can submit a request to join a channel; submission does not grant immediate access. | TESTED | Submission HTTP verifies PENDING without admission, protected history, cancellation and resubmission. ChannelMembershipTests. |
| FR-022 | A channel owner can view pending requests for their channel. | TESTED | The current owner can list their target channel's pending requests. Cross-user and unrelated targets are denied. ChannelMembershipTests. |
| FR-023 | A channel owner can approve or reject membership requests for their channel while the channel has an active owner; empty-channel approvals are handled by ADMIN (FR-110). | TESTED | The owner can approve or reject the target channel's request. Admins cannot decide for an occupied channel. ChannelMembershipTests. |
| FR-024 | After approval, the system adds the student to the channel only if the membership and six-member limits still allow it. | TESTED | Competing HTTP approvals serialize on the target channel. Capacity, eligibility and source state are rechecked under lock. ChannelMembershipTests. |
| FR-025 | The system prevents duplicate active memberships and duplicate pending requests to the same channel. | TESTED | ChannelMembershipTests verifies single active membership, deduplicated simultaneous same-target submission and a single fan-out. |
| FR-026 | Students can leave their current channel voluntarily. | TESTED | The leave route validates the current membership, version and successor before committing departure. ChannelMembershipTests. |
| FR-027 | Students can request to switch to another channel; approval is required from the destination channel owner, or from ADMIN when that channel has no members. | TESTED | Switch requests require the current destination owner or empty-channel Admin. Multi-member source-owner nomination persists in V4. ChannelMembershipTests. |
| FR-028 | While a switch request is pending, the student retains their existing membership; an approved switch changes membership without ever creating two active memberships. | TESTED | HTTP switch tests verify source retention until approval, atomic departure and admission, and outbox rollback. ChannelMembershipTests. |
| FR-029 | Channel owners can remove members from their channel. | TESTED | The removal route rechecks ownership, removes another member and preserves their file attribution. ChannelMembershipTests. |
| FR-030 | Users who leave or are removed lose access to their former channel content unless their system role independently grants broader access. | TESTED | HTTP verifies loss of file access after removal, channel switch and departure, with current staff exceptions. |
| FR-031 | Authorized users can view channel information, membership roster and member count (for example, 4/6). | TESTED | Channel count and authorized roster HTTP responses exclude private attributes. Unrelated students cannot access the roster. ChannelMembershipTests. |
| FR-032 | Staff roles can browse all channels, consistent with their role permissions. | TESTED | Staff sessions can discover and read channel summaries through the same paginated surface. ChannelMembershipTests. |
| FR-033 | A channel remains recorded, discoverable and available for new join requests after its last member leaves; reaching zero members does not itself delete the channel. | TESTED | Sole-member departure retains the channel at 0/6. It remains visible and accepts requests. ChannelMembershipTests. |
| FR-034 | Channels cannot be archived. Only ADMIN can manually delete a channel, and only when it has zero active members AND zero media files. | TESTED | Admin-only deletion checks actual membership, file and restore references and confirms the version and pending count. ChannelMembershipTests. |
| FR-035 | Only ADMIN can rename an existing channel; renaming cannot create a duplicate channel name. | TESTED | Admin HTTP rename enforces current authority and revision. Existing normalized names remain reserved. ChannelMembershipTests. |
| FR-110 | ADMIN can view, approve or reject membership requests for channels with zero active members, allowing a previously empty channel to be joined again. | TESTED | Admin HTTP queue and decision are scoped to empty channels and rechecked at approval. First admission ends Admin decision authority. ChannelMembershipTests. |
| FR-111 | The system never deletes channels automatically; only an explicit ADMIN deletion action can remove an eligible channel. | TESTED | ChannelMembershipTests verifies retained empty channels, Admin-only explicit deletion and deletion serialization with approval. |
| FR-138 | A Channel Owner leaving or switching channels must select an active-member successor when other members remain. Ownership transfer and departure must be atomic. The final member may leave without assigning a successor. | TESTED | HTTP leave and switch tests verify transactional succession, pending and rejected switch retention, and switch versus successor departure. ChannelMembershipTests. |
| FR-139 | The first successfully approved member joining an empty channel automatically becomes its owner. The student must be informed before requesting membership. | TESTED | The channel detail signals the ownership warning, empty submission requires acknowledgement, and competing approvals assign one first owner. ChannelMembershipTests. |
| FR-140 | Admin may delete a channel only when it has zero members, zero active media files, and zero files in Trash. | TESTED | Deletion tests verify zero membership and vetoes for Trash and in-flight upload references. All file and restore references block deletion. ChannelMembershipTests. |
| FR-141 | Deleting an eligible channel must cancel its pending membership requests, notify affected users, and record the operation. | TESTED | Eligible deletion cancels pending references, preserves snapshot history and writes audit and outbox records. Approval and deletion serialize. ChannelMembershipTests. |
| FR-142 | Leaving or being removed from a channel revokes its file-management and restoration privileges unless another authorized system role provides access. | TESTED | B7 denies former members file management and restoration after removal, switch or departure. Restore rechecks membership after storage inspection. |
| FR-166 | Admin may forcibly remove a Channel Owner, assigning an active-member successor when necessary. Ownership transfer and removal must be atomic, preserve existing files, notify the affected user, and create an audit record. | TESTED | Admin HTTP removal and application tests verify owner/version confirmation, successor requirements, concurrency and recorded notification intent. ChannelMembershipTests. |

### Uploads & Storage

| ID | Approved requirement | State | Evidence or dependency |
|---|---|---|---|
| FR-036 | Authorized users can select and upload files from their mobile devices into a channel. | TESTED | UploadLifecycleTests verifies fully authenticated creation and publication by authorized members. Flutter file selection remains an integration dependency. |
| FR-037 | The system accepts supported video recordings commonly produced by iPhone and Android devices, including compatible MP4 and MOV files. | IMPLEMENTED | B6 runs MP4 and MOV container checks. Tests use a synthetic MP4 container for multipart recovery. Representative mobile captures and live acceptance remain pending. |
| FR-038 | The system accepts PDF documents. | TESTED | UploadRulesTests and UploadLifecycleTests verify PDF metadata, signature and publication in the isolated backend. |
| FR-039 | The system accepts PowerPoint presentation files (PPT and PPTX). | IMPLEMENTED | B6 validates PPT/PPTX metadata and checks presentation containers. Representative PowerPoint files and deployed acceptance remain pending. |
| FR-040 | The system rejects prohibited executable files, including EXE files. | TESTED | UploadRulesTests rejects executable extensions and executable content disguised as PDF. UploadLifecycleTests verifies that rejection prevents publication. |
| FR-041 | The system checks uploaded content for malicious or unsafe files and rejects content identified as malware before it becomes available to other users. | IMPLEMENTED | UploadLifecycleTests verifies fail-closed publication with fake rejected, unavailable and incomplete scans. A live scanner, signatures and deployment limits need acceptance evidence. |
| FR-042 | The maximum permitted size for a single uploaded video is 1 GB. | TESTED | UploadRulesTests verifies the 1,000,000,000-byte video boundary. UploadLifecycleTests verifies the authoritative object size gate. |
| FR-043 | The application does not impose a storage quota per channel. | IMPLEMENTED | B6 applies file-category size limits per object without a channel storage quota. Aggregate live-provider behavior remains pending. |
| FR-044 | The app presents each channel as a logical folder containing its uploaded files; those files are held in one centrally managed application storage system. | IMPLEMENTED | B7 provides an authorized channel library over B6's flat central object model. Flutter presentation and live R2 remain open. |
| FR-045 | Each uploaded item is associated with a channel and its original uploader. | TESTED | The isolated JDBC lifecycle verifies a file remains bound to its destination channel and original authenticated uploader through publication. |
| FR-046 | The original uploader remains recorded as the item owner unless an explicit future policy changes this rule. | TESTED | Rename, move, Trash, restore and cleanup preserve the uploader and stable file identity. |
| FR-047 | Uploads do not require moderator or owner content approval; eligible items become visible once upload and safety checks succeed. | TESTED | The isolated JDBC lifecycle publishes an eligible clean upload automatically. Rejected, unavailable and incomplete scans leave it private. |
| FR-048 | The system maintains upload states such as pending, uploading, verifying, ready and failed. | TESTED | UploadLifecycleTests verifies stored session transitions, terminal outcomes, paused authorization and cleanup state. |
| FR-049 | Before starting an upload, the system validates the applicable file category, permitted size and destination-channel access. | TESTED | UploadRulesTests covers declared category and byte limits. UploadLifecycleTests verifies current destination permission before the intent transaction. |
| FR-050 | Users can view upload progress for ongoing transfers. | TESTED | The backend returns authoritative part progress through the isolated HTTP and JDBC lifecycle. Flutter progress display remains pending. |
| FR-051 | Users can cancel an in-progress upload. | TESTED | UploadLifecycleTests exercises owner-only HTTP cancellation, repeated cancellation, competing completion and durable cleanup. |
| FR-052 | Users can retry interrupted or failed uploads when the operation can safely be resumed. | TESTED | The isolated lifecycle retries missing parts, storage errors and an ambiguous completion without duplicating publication. |
| FR-053 | Large video uploads can use a resumable or multipart transfer flow to recover from mobile network interruptions. | TESTED | The isolated JDBC lifecycle resumes an 8 MiB multipart video fixture with a short final part and reuses the confirmed part. |
| FR-054 | The system verifies successful completion before making an uploaded item available. | TESTED | The isolated lifecycle verifies provider metadata, pinned bytes, file size, a scanner verdict and current publication permission. |
| FR-055 | Incomplete, rejected or failed uploads are not shown as successfully published content. | TESTED | The isolated lifecycle keeps incomplete, rejected and failed uploads outside ACTIVE and withholds the file ID from upload receipts. |
| FR-145 | PDF uploads are limited to 100 MB and PPT/PPTX uploads to 200 MB per file. The existing 1 GB video limit remains unchanged. | TESTED | UploadRulesTests verifies exact decimal byte limits for PDF, PPT/PPTX and video. The isolated lifecycle verifies final object size. |
| FR-146 | Files are organized directly under channels. User-created subfolders are not supported in the MVP. | TESTED | B6 verifies filename path rejection and persists files directly under one channel with no subfolder. Library presentation remains pending. |
| FR-147 | Upload, move, and rename operations must resolve filename conflicts by assigning a unique numbered suffix without overwriting existing files. | TESTED | Upload, move, rename and restore allocate unique numeric suffixes. MySQL concurrency tests cover upload publication and competing B7 mutations. |
| FR-148 | Interrupted uploads must retain recoverable transfer state across ordinary app termination when the source file and upload session remain valid. | TESTED | The isolated backend follows persisted upload identity and parts through rebuilt service, store and worker instances. Mobile restart integration remains pending. |
| FR-149 | UniSpace must support a maximum of three active uploads per device, queue additional files, and start queued operations when capacity becomes available while the app is active. | DESIGNED | B6 supports concurrent transfers. The three-active-transfer scheduler remains Flutter-owned. |

### Library & Media Access

| ID | Approved requirement | State | Evidence or dependency |
|---|---|---|---|
| FR-056 | Users can list files and media in channels they are authorized to access. | TESTED | HTTP on MySQL verifies current channel authorization and the completed B6 publication gate. |
| FR-057 | Users can search files by available metadata such as title. | TESTED | HTTP verifies literal case-insensitive title search and category filtering. |
| FR-058 | Users can sort channel items by available fields such as upload date, name or file size. | TESTED | File listing supports name, size and creation date with bounded cursor pages and stable tie breakers. |
| FR-059 | Each file entry displays available metadata, including title, uploader, upload date and size; video duration is shown when available. | TESTED | File metadata supplies title, original uploader ID, timestamps, size and duration when available. |
| FR-060 | Users can open and play supported videos directly within the Flutter app. | IMPLEMENTED | B7 issues private view grants and the loopback verifies ranged GET delivery. Flutter playback and live R2 remain open. |
| FR-061 | The video player supports pause, resume, seeking and full-screen playback. | NOT_STARTED | Media library or viewer delivery and authorization are pending. |
| FR-062 | Playback presents understandable loading, buffering and playback-error states. | NOT_STARTED | Media library or viewer delivery and authorization are pending. |
| FR-063 | When an authorized playback link expires, the app can request renewed access and resume where feasible. | IMPLEMENTED | Renewed view grants require current access. The loopback simulates expiry. Flutter renewal and resume remain open. |
| FR-064 | Users can preview supported PDF files inside the app. | IMPLEMENTED | PDF_ORIGINAL uses a private grant for the original PDF. Flutter viewer acceptance remains open. |
| FR-065 | Users can preview supported PowerPoint files inside the app where a compatible preview mechanism exists; unsupported content shows an explanatory message. | IMPLEMENTED | PRESENTATION_FALLBACK supplies the original PPT/PPTX through a grant. Compatible rendering remains a client dependency. |
| FR-066 | The app displays a clear message for unsupported formats, unavailable objects and access-denied items. | IMPLEMENTED | B7 returns explicit preview capability and safe errors for missing objects and denied access. Client messaging remains open. |
| FR-159 | UniSpace must remember playback position by user and video, resume partially watched videos, and restart effectively completed videos from the beginning. | TESTED | Per-user/file progress, position validation and zero-position restart after completion pass HTTP and MySQL tests. |
| FR-160 | Videos must open paused and require explicit user interaction to begin playback. | NOT_STARTED | Media library or viewer delivery and authorization are pending. |
| FR-161 | Video playback initially opens in portrait. Users may enter landscape fullscreen where supported without restarting playback. | NOT_STARTED | Media library or viewer delivery and authorization are pending. |
| FR-162 | UniSpace must attempt supported in-app presentation previews and provide an external viewer or download alternative when preview is unavailable. | IMPLEMENTED | B7 supplies original presentation availability and fallback. Flutter selects the compatible viewer or handles the download. |
| FR-164 | Authorized users may download supported videos and documents for offline access. | IMPLEMENTED | B7 grants an authorized private download. Live transfer and native offline acceptance remain open. |
| FR-165 | Downloaded files must be exportable to user-accessible Android/iOS storage, remain independent of UniSpace, and require authorization before export. UniSpace cannot guarantee revocation of exported copies. | NOT_STARTED | B7 verifies the authorization path. Native Android and iOS file placement and device-owned offline access remain open. |

### File Management & Trash

| ID | Approved requirement | State | Evidence or dependency |
|---|---|---|---|
| FR-067 | Users with edit rights can rename uploaded items; renaming changes their displayed title. | TESTED | HTTP verifies owner rename, filename validation and collision-safe suffixes under concurrent edits. |
| FR-068 | MANAGEMENT and ADMIN can move an uploaded item between channels without changing its original uploader. | TESTED | Management and Admin moves preserve original uploader, stable file ID and object, and serialize with destination channel deletion. |
| FR-069 | An authorized user can move an uploaded item to Trash instead of immediately destroying it. | TESTED | HTTP verifies authorized Trash, duplicate requests and retention of the object. |
| FR-070 | An authorized user can choose permanent deletion directly, bypassing Trash and recovery. | TESTED | HTTP and isolated storage verify irreversible deletion from ACTIVE, retries, confirmed absence and database reconciliation. |
| FR-071 | Authorized users can access a Trash view containing items they are permitted to manage. | TESTED | HTTP verifies channel- and owner-scoped Trash listing and expiry filtering. |
| FR-072 | An authorized user can restore a trashed item during its retention period, up to 30 days after it entered Trash. | TESTED | Restore requires current authority, a valid last channel, an available object and an open recovery window. |
| FR-073 | The system permanently removes items from Trash no later than 30 days after their trash date. | IMPLEMENTED | Restore eligibility ends at 30 days. The worker queues expiry and retries provider deletion. Physical removal timing depends on worker and live provider availability. |
| FR-074 | An authorized user can permanently delete an item from Trash before the 30-day limit. | TESTED | HTTP verifies an explicit deletion request from unexpired Trash and durable cleanup. |
| FR-075 | Trashed items are hidden from normal channel libraries and playback. | TESTED | Trash is excluded from active metadata and new grants. Existing signed grants may work until their short expiry. |
| FR-076 | Restored items retain their original uploader and are returned to an accessible valid channel location. | TESTED | Restore after a move uses the last channel before Trash and preserves file ID and original uploader. |
| FR-077 | Permanently deleted items cannot be recovered through the normal app recovery flow. | TESTED | Restore racing with committed deletion intent is denied. A detached tombstone retains the upload receipt. |
| FR-078 | The same item-ownership and management permission rules apply to rename, delete, restore and permanent deletion. | TESTED | HTTP verifies own-file restrictions, current membership, staff exceptions and denial for a channel owner managing another uploader's file. |
| FR-079 | The system cleans up empty media-folder records or storage organization artifacts when applicable, but this cleanup must never delete a channel; channel deletion follows FR-034. | TESTED | B7 reconciles the original object and releases channel references. The explicit Admin channel deletion guard remains in effect. |
| FR-143 | Restoring a trashed file must return it to its last channel before deletion, subject to authorization and destination validity. | TESTED | Restore returns to the channel immediately before Trash and verifies current destination authority. |

### Notifications

| ID | Approved requirement | State | Evidence or dependency |
|---|---|---|---|
| FR-080 | Channel owners receive a notification when a student requests to join their channel. | TESTED | NotificationTests verifies delivery to the current owner after a competing transfer and excludes the previous owner. |
| FR-081 | Students receive a notification when their channel join request is approved or rejected. | TESTED | NotificationTests verifies durable delivery of approval and rejection to their respective requesters. |
| FR-082 | Members receive a notification when they are removed from a channel. | TESTED | NotificationTests verifies the removed member receives the notice. ChannelMembershipTests verifies the narrow Admin owner removal producer. |
| FR-083 | Students receive a notification when a channel switch has been approved and completed. | TESTED | NotificationTests verifies the switching student receives the durable completion notice after commit. |
| FR-084 | ADMIN receives notifications about new SUB_MANAGEMENT and MANAGEMENT promotion requests. | TESTED | AdminRoleManagementTests verifies durable delivery to functioning Admins and deduplication. NotificationTests verifies a demotion that commits before recipient resolution. |
| FR-085 | Requesters receive a notification when a role-promotion request is approved or rejected. | TESTED | One durable inbox outcome for each committed decision, with ownership-scoped request history. AdminRoleManagementTests. |
| FR-086 | Users receive notifications about important upload outcomes, including completion and failure. | TESTED | UploadLifecycleTests verifies publication and scanner rejection reach the uploader's inbox through the real worker with isolated providers. |
| FR-087 | Users can view an in-app notification inbox, including read and unread status. | TESTED | NotificationTests verifies owner-scoped cursor pages, unread counts, private response projection and current access. |
| FR-088 | The application can deliver device push notifications when notification permission and device delivery are available. | DESIGNED | Preference storage and inbox delivery work. Device endpoint contract, durable push intent, provider acceptance and Flutter device delivery remain open. |
| FR-089 | Notification links open the relevant in-app destination only if the user still has permission to access it. | DESIGNED | Typed references are available and UploadLifecycleTests proves a file reference cannot restore access after a move. Complete destination routing, including channel review context, and current-access acceptance in Flutter remain open. |
| FR-152 | The in-app inbox must retain notifications for 90 days and support individual read, mark-all-read, and individual deletion. | TESTED | NotificationTests verifies the exact retention cutoff, bounded cleanup, idempotent mutations and races with delivery, deletion and listing. |
| FR-153 | Users may configure optional push notifications by category without disabling their in-app notification inbox. | TESTED | NotificationTests verifies all four categories, independent durable writes and delivery even when the file-activities toggle is disabled. Dispatch remains tracked under FR-088. |
| FR-154 | All active Admins must receive in-app notifications for empty-channel membership requests. Requests must be processed at most once through a shared pending queue. | TESTED | NotificationTests verifies current Admin recipients, demotion, worker concurrency, duplicate delivery and one committed decision through the existing shared queue. |

### Audit

| ID | Approved requirement | State | Evidence or dependency |
|---|---|---|---|
| FR-108 | The system records audit entries for role changes, join decisions, member removals, uploads, file moves, renames, restores, file deletions and channel deletions. | TESTED | B4 through B7 capture the listed event types. B7 verifies transactional file events, including system-attributed confirmed deletion. |
| FR-155 | Audit events must be retained for 365 days unless applicable institutional or legal obligations require otherwise. Audit records must not expose authentication secrets. | DESIGNED | NotificationTests verifies the exact ordinary 365-day cutoff and preservation of business records. Two operator audit receipts need approved disposition and any institutional hold policy needs approval before full closure. |

### Remaining MVP work below IMPLEMENTED

The 19 rows below are the remaining implementation or acceptance gaps below the implemented tier, including one DEFERRED requirement. The primary ledger above records the full approved wording. Future integration evidence applies to all 150 MVP requirements.

| ID and requirement | Primary owner | Current evidence | Remaining dependency and next step |
|---|---|---|---|
| FR-001 Flutter delivery of end-user functions | Application & API Integration | BLOCKED. Offline client checkpoint and isolated API tests. | Cross-module API closure, deployed services and Android/iOS integration. |
| FR-003 Apple sign-in | Identity | DEFERRED for the Android MVP. Existing unavailable response verified. | Future authorized Apple phase and mobile acceptance. |
| FR-004 Provisional account and activation | Identity | DESIGNED. Google creation, email verification and STUDENT activation tested. | Exercise the Apple branch after FR-003 and confirm provisioning boundaries. |
| FR-113 Provider authentication before registration | Identity | DESIGNED. Google onboarding journey tested. | Backend Apple exchange and a provider-owned first-time journey. |
| FR-118 University email for either provider | Identity | DESIGNED. Google onboarding enforces the verified institutional address. | Verify the same check for Apple, then complete live university SMTP acceptance. |
| FR-126 Trusted-session reopen directly to Home | Identity | NOT_STARTED. Backend restoration and refresh passed with a fresh application context. | Flutter-only cold-start behavior with an accepted backend session. |
| FR-127 Provider authentication on new devices | Identity | DESIGNED. Google new-device proof tested. | Extend provider authentication to Apple and verify a new-device journey. |
| FR-135 Reinstall restarts incomplete registration | Identity | DESIGNED. Google recovery exists and reuses the provisional account. | Apple integration and Flutter reinstall acceptance on both platforms. |
| FR-167 Secure Google and Apple account linking | Identity | DESIGNED. Status, Google linking and conflict races verified. | Future Apple proof, Google-to-Apple linking and live dual-provider acceptance. |
| FR-005 Initial Admin provisioning | Administration & Policy | BLOCKED. Operator-only grant and approved-enrollment tests pass with fixtures. | Trusted deployment approval adapter, designated university mailbox, live verification and named-target authorization. |
| FR-149 Three active uploads per device | Uploads & Storage | DESIGNED. Concurrent backend uploads tested. | Flutter-only scheduling and queue recovery for each device. |
| FR-061 Playback controls | Library & Media Access | NOT_STARTED. Private ranged video grant works in the B7 loopback. | Flutter-only pause, resume, seek and fullscreen acceptance. |
| FR-062 Playback states and errors | Library & Media Access | NOT_STARTED. B7 verifies safe media API errors. | Flutter-only loading, buffering and playback-error states. |
| FR-160 Video opens paused | Library & Media Access | NOT_STARTED. B7 playback grant is available. | Flutter-only default playback state and explicit play action. |
| FR-161 Portrait with optional landscape fullscreen | Library & Media Access | NOT_STARTED. B7 provides authorized video metadata and grant. | Flutter-only orientation and playback-continuity acceptance. |
| FR-165 Native file export | Library & Media Access | NOT_STARTED. B7 download grants enforce current access. | Flutter-owned native placement and post-sign-out access acceptance with a deployed private object source. |
| FR-088 Device push delivery | Notifications | DESIGNED. Inbox and preferences are tested. | Approve push endpoint lifecycle and effective defaults, implement durable scheduling, then verify providers and actual devices. |
| FR-089 Guarded inbox destinations | Notifications | DESIGNED. Typed references and denied former-uploader access verified. | Agree on channel-review context and client destination mapping. Verify all paths with current authorization in Flutter. |
| FR-155 Audit retention and secret protection | Audit | DESIGNED. Ordinary retention and typed audit writes verified. | Approve operator receipt disposition and any applicable institutional or legal holds. Verify replay after backfill before changing the exception. |

### Implemented requirements with outstanding verification

| ID and requirement | Primary owner | Evidence and remaining acceptance |
|---|---|---|
| FR-114 Provider names | Identity | Google given-name branch tested. Add explicit surname coverage and Apple name handling in the provider milestone. |
| FR-115 Editable registration name fields | Identity | Writable provisional fields exist. Flutter must verify editing and missing provider names. |
| FR-116 Required Student ID | Identity | Input is required and format and uniqueness are covered under FR-117. Verify missing field explicitly. |
| FR-133 Resume after process termination | Identity | Saved profile and recovery fixtures. Flutter process-death acceptance. |
| FR-134 Preserve unrelated form values on validation errors | Identity | Invalid writes preserve the saved profile. Flutter input preservation acceptance. |
| FR-136 Safe provisional-account reconciliation | Identity | Google subject reuse and collision tests. Apple and cross-provider recovery evidence. |
| FR-037 Compatible Android and iOS video uploads | Uploads & Storage | MP4/MOV checks and synthetic MP4 coverage. Representative device recordings and deployed provider acceptance. |
| FR-039 PPT and PPTX uploads | Uploads & Storage | Container and metadata validators. Representative file fixtures and deployed acceptance. |
| FR-041 Malware rejection | Uploads & Storage | Fake scanner rejection/unavailability tests. Deployed ClamAV signatures, limits and rejection acceptance. |
| FR-043 No per-channel storage quota | Uploads & Storage | Per-file limits and multipart tests. Verify aggregate behavior in the deployed provider environment. |
| FR-044 Logical channel folders over central storage | Uploads & Storage | B7 authorized channel library and flat object layout tests. Flutter presentation and deployment acceptance. |
| FR-060 In-app video playback | Library & Media Access | Signed ranged GET verified via loopback. Live private storage and Flutter playback acceptance. |
| FR-063 Expired playback renewal | Library & Media Access | Grant renewal enforces current access, and loopback simulates expiry. Flutter renewal and resume acceptance. |
| FR-064 In-app PDF preview | Library & Media Access | Original PDF grant exercised. Flutter rendering and live file acceptance. |
| FR-065 PowerPoint preview or explanation | Library & Media Access | Original-file fallback exists. Flutter viewer compatibility and unavailable messaging. |
| FR-066 Safe unsupported and unavailable messaging | Library & Media Access | API capability and safe denial/error tests. Flutter presentation acceptance. |
| FR-162 Presentation preview and external alternative | Library & Media Access | Explicit original-file fallback. Verify the Flutter compatibility attempt and external open or download behavior. |
| FR-164 Authorized offline downloads | Library & Media Access | Private grant and loopback transfer tests. Live transfer and Flutter offline acceptance. |
| FR-073 Trash physical removal deadline | File Management & Trash | Restore cutoff and retryable provider cleanup tested in isolation. Verify deployed worker throughput, recovery and live storage deletion evidence. |

Android Identity release acceptance requires live Google and institutional SMTP checks, deployed signing and refresh keys, and trusted-device and Flutter session verification. Public challenge rate limiting, authentication audit-event capture and refresh HMAC rotation remain separate B3 release items. Push delivery and operator audit receipt disposition require their own decisions. Google Drive Resources (FR-090–100 and FR-150–151) remain post-MVP.
