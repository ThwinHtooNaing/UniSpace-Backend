# UniSpace backend progress tracker

This tracker covers the 150 approved MVP functional requirements and the backend milestones that support them. The requirement IDs and primary owners come from [B0-01 v0.2.1](../architecture/B0/B0-01_Requirements_Traceability_Matrix_v0.2.1_Aligned.xlsx). This ledger records implementation evidence against that baseline. Use [FR v1.5](../requirements/UniSpace_Functional_Requirements_v1_5.md), the [functional addendum](../requirements/UniSpace_Functional_Requirements_Addendum_v1_0.md), and [User Flows v1.0](../requirements/UniSpace_User_Flows_and_User_Journeys_v1_0.md) together with its [v1.1 addendum](../requirements/UniSpace_User_Flows_and_User_Journeys_Addendum_v1_1_FINAL.md) for scope and acceptance. The 17 post-MVP requirements are outside the denominator.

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

Each MVP ID has one primary state. **119/150 (79.3%)** are tested or integrated, **136/150 (90.7%)** are implemented or better, and **10/150 (6.7%)** have accepted integration. The accepted authentication scope is the disposable Android Google-first journey. The original 150-requirement denominator includes FR-003, which is DEFERRED for the current Android MVP.

| Primary owner | MVP | NOT_STARTED | DESIGNED | IMPLEMENTED | TESTED | INTEGRATED | BLOCKED | DEFERRED |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| Application & API Integration | 1 | 0 | 0 | 0 | 0 | 0 | 1 | 0 |
| Identity, Authentication & Sessions | 35 | 0 | 6 | 4 | 14 | 10 | 0 | 1 |
| Administration & Policy | 13 | 0 | 0 | 0 | 13 | 0 | 0 | 0 |
| Channels & Membership | 30 | 0 | 0 | 0 | 30 | 0 | 0 | 0 |
| Uploads & Storage | 25 | 0 | 1 | 5 | 19 | 0 | 0 | 0 |
| Library & Media Access | 17 | 5 | 0 | 7 | 5 | 0 | 0 | 0 |
| File Management & Trash | 14 | 0 | 0 | 1 | 13 | 0 | 0 | 0 |
| Notifications | 13 | 0 | 0 | 0 | 13 | 0 | 0 | 0 |
| Audit | 2 | 0 | 0 | 0 | 2 | 0 | 0 | 0 |
| **Total** | **150** | 5 | 7 | 17 | 109 | 10 | 1 | 1 |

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
| B4-I03B-2B operational invocation | TESTED | B11 verifies signed deployment approval and policy seeding in disposable MySQL. The approved target and institution's Student ID pattern remain rollout inputs. |
| B4-I03B-3 first-Admin grant transaction | TESTED | FirstAdminProvisioningTests exercises approval, enrollment evidence, roster and request exclusions, concurrent grants, rollback and receipt reconciliation. AuthenticationJourneyTests verifies a grant after normal B3 authentication and subsequent Admin access on the same session. |
| B4-I03B-3 operational first-Admin grant | TESTED | B11 verifies the signed non-web adapter and replay with fixture enrollment. The designated mailbox, change approval, named target and eligible live session remain rollout inputs. |
| B4-I03B-4 role mutations | TESTED | AdminRoleManagementTests covers authoritative Admin changes, competing demotions, stale and no-op requests, membership and ownership prerequisites, and atomic audit and notification rollback. Flutter and deployment acceptance remain pending. |
| B4-I03B-5 security release gate | TESTED | A concurrent sign-out after HTTP authorization blocks the guarded role change. All 211 regression tests passed. |
| B4-I04 role requests | TESTED | Own history and submission, Admin review and decisions, serialized pending retries, promotion eligibility, audit, and inbox delivery are verified in AdminRoleManagementTests. Flutter acceptance remains pending. |
| B4-I05 institutional policy service | TESTED | AdminRoleManagementTests and OnboardingTests verify current Admin authorization, safe domains and patterns, revision concurrency, atomic audit and prospective registration rules. |
| B4-I05 institutional settings HTTP | TESTED | GET and PUT at `/api/v1/admin/institutional-policy` are verified through the security filter and the existing policy service. Flutter and deployment acceptance remain pending. |
| B5 Channels & Membership | TESTED | All 15 approved routes, request lifecycle and V4 owner-switch succession passed focused and full regression verification. Current file and Trash authorization passed the B7 HTTP and MySQL tests. |
| B6 secure uploads | TESTED | All seven routes and the JDBC workflow passed isolated verification on disposable MySQL V5 and the 318-test full regression. B10 passed isolated live R2 and scanner acceptance. Target deployment and Flutter acceptance remain open. [B12-D contract review](#b12-d-file-and-media-contract-review) |
| B7 Files, Media and Trash | TESTED | All 13 operations passed focused HTTP, MySQL and isolated storage verification. The full opt-in regression passed all 334 tests. B10 verified private reads and explicit remote deletion. Target deployment and Flutter acceptance remain open. [B12-D contract review](#b12-d-file-and-media-contract-review) |
| B8 Notifications, push preferences and retention | TESTED | All seven B8 notification and preference routes, current-recipient inbox delivery and ordinary retention passed verification. B11 adds push, destination resolution and durable operator receipts. |
| B9 Android Identity and Profile | TESTED | Current profile, role and membership reads, linked-provider status, transactional Google linking, and backend session restoration. FR-003 is DEFERRED and FR-167 remains open for dual-provider acceptance. |
| B10 local backend acceptance | TESTED | Closed for isolated scope. Host and emulator HTTPS, local ClamAV, private R2 Run-002, Gmail registration OTP and full standalone Android authentication in Run-009 passed. Physical Android LAN is deferred until a physical device is available. [B10 closure](b10-lan-development.md#b10-closure-and-handoff) |
| B11 backend closeout | TESTED | Shared authentication throttle, secret-free audit and retention, refresh-key continuity, signed operator bootstrap, and FCM endpoint and outbox behavior verified in isolation. Live push and target rollout remain open. [B12 handoff](b12-flutter-integration.md) |
| B12-A Flutter Android HTTPS | INTEGRATED | Flutter reported all four HTTPS acceptance checks passed on the Pixel 8 emulator. The backend verified Flyway V1–V7 and the trusted host-side anonymous profile response. Disposable runtime cleanup was confirmed. [B12-A acceptance](#b12-a-flutter-android-https-acceptance) |
| B12-B Flutter Android authentication | INTEGRATED | The product APK passed the approved live Google-first journey from registration through trusted return and sign-out. The disposable runtime and MySQL storage were removed. [B12-B acceptance](#b12-b-flutter-android-authentication-acceptance) |
| B12-C Flutter Android occupied-channel fixture | INTEGRATED | Six scenarios passed with synthetic Student, owner and Admin sessions. Disposable teardown was verified. Expanded channel and Admin coverage is tracked in B12-F. [B12-C acceptance](#b12-c-flutter-android-live-acceptance) |
| B12-D Flutter files, multipart uploads, media and Trash | TESTED | Window 3 accepted scoped Android transfer, media, export and Trash cases. Cleanup was verified. Flutter reported 162 passing tests after the queued-cancellation correction. Its live retest and remaining cases move to B12-F. [Window 3 results](#b12-d-window-3-live-acceptance) |
| B12-E Flutter notifications and FCM | DESIGNED | The B8/B11 contracts support Flutter inbox, preferences and controlled push integration. Live delivery requires client Firebase setup, a configured target and separate authorization. [B12-E contract handoff](b12-flutter-integration.md#b12-e-contract-readiness) |
| B12-F integrated acceptance | NOT_STARTED | Includes the remaining B12-C and B12-D live Android cases and cross-module release acceptance. [B12-F coverage](#b12-f-integrated-acceptance-backlog) |
| Flutter Day 2 offline scope | IMPLEMENTED | User-reported offline checkpoint. Live backend integration is tracked separately. |

## API and test evidence

The OpenAPI 3.1 review blueprint records 72 controller operations, including four B11 operations for push endpoint proof, registration, revocation and notification destination resolution. The blueprint remains REVIEW. [OpenAPI 3.1 review blueprint](../api/UniSpace_Backend_OpenAPI_3_1_REVIEW.yaml)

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

The [review-only API blueprint](../api/UniSpace_Backend_OpenAPI_3_1_REVIEW.yaml) records the implemented B5 operations, DTOs, authorization and pagination. At the B5 checkpoint, accepted product integration was **0/150**.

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

The four push preferences are independent. The four values are returned even when unset, with `pushEnabled: null` until a user sets a category. B11 approved opt-in delivery, so an unset value suppresses push. The legacy stored upload category is exposed as `FILE_ACTIVITIES`. Announcement publishing remains outside B11.

Notification cleanup walks primary-key windows and purges entries that reach 90 days. The audit job requires both the recorded deadline and 365 days since occurrence. B8 protected `INITIAL_POLICY_SEEDED` and `FIRST_ADMIN_PROVISIONED` because their audit details held the retry receipts. B11 stores those receipts independently and allows the associated audit events to expire after their receipts exist. A legacy row missing its corresponding receipt remains available for operator review.

B8 stopped at inbox and preferences. V7 and B11 added encrypted FCM endpoint storage, P-256 registration proof and durable push intent. Live FCM delivery and Flutter integration remain separate acceptance items.

The historical push proposal sketches one InnoDB table, `device_push_endpoints`. V6 is now the multipart upload ID migration. Any approved push schema changes must use the next available forward-only version. The proposed table starts empty and leaves existing trusted devices and sessions usable. Its proposed columns and constraints are:

| Field | Proposed definition |
|---|---|
| `id` | Auto-increment primary key, `BIGINT UNSIGNED` |
| `device_id` | `BIGINT UNSIGNED NOT NULL`, foreign key to `trusted_devices(id)` with `ON DELETE RESTRICT` |
| `provider` | Case-sensitive `VARCHAR(8) NOT NULL`, checked to `FCM` or `APNS` |
| `token_ciphertext` | `VARBINARY(2048) NOT NULL`, authenticated encryption envelope |
| `token_digest` | `BINARY(32) NOT NULL`, keyed digest for duplicate detection |
| `created_at`, `updated_at`, `revoked_at` | UTC `DATETIME(6)`, with `revoked_at` nullable |
| Unique keys | `(device_id, provider)` and `(provider, token_digest)` |

Registration would derive the device from an active full session and require approved fresh proof for that device. A cross-account token conflict would deny reassignment. Dispatch would recheck endpoint, account, device and session revocation, plus the current preference and target authorization. A rejected token would be revoked. Provider I/O would run outside database transactions and token material would stay outside logs. The enrollment and removal routes, key lifecycle, null-preference behavior and device enrollment contract require separate approval. The push proposal has no executable migration.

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

The initial R2 configuration check returned HTTP 200 from a signed `HeadBucket` request to `unispace-dev`. A fixture verified the launcher supplies the four R2 settings to the `lan-dev` process with uploads disabled. Both focused R2 adapter tests passed. The later Run-002 supplied the live upload, signed-read, publication and cleanup evidence.

The approved R2 prefix returned empty object and multipart listings. The separate readiness test passed with disposable loopback MySQL, synthetic Student sessions, scoped in-memory storage and real local ClamAV. The full backend regression passed **356/356** with no failures, errors or skips. [Readiness command and evidence](b10-lan-development.md#isolated-r2-acceptance-readiness)

Run-001 stopped on its first multipart initiation. The live R2 ID was 343 characters and exceeded the application's 255-character limit and database column. Zero parts and zero completed objects resulted. The separately authorized exact-session abort returned HTTP 204, and final prefix listings were empty. The post-attempt full regression passed **356/356** with zero failures, errors or skips. [Run-001 evidence and proposed compatibility fix](b10-lan-development.md#run-001-result-and-compatibility-proposal)

The approved compatibility fix adds forward-only V6, validates and preserves complete IDs up to 1024 characters, and confirms the recorded key and ID through ListParts before aborting. The acceptance journal preserves the complete returned value before validation. Disposable MySQL passed fresh V1–V6 and populated V5-to-V6 verification. **80 focused tests and 374 full-regression tests passed**, with zero failures, errors or skips. All 356 baseline tests were retained. The fork shutdown warning occurred during connection pool shutdown after the tests. V1–V5 SHA-256 hashes match the pre-change snapshot. V6 rollout to persistent MySQL still requires separate approval.

The separately approved Run-002 passed isolated live R2 acceptance. Disposable loopback MySQL applied V1–V6. The run preserved all four 343-character provider IDs and verified multipart resume, private downloads and Range, ClamAV outage and recovery, cancellation and exact-resource cleanup. The journal matched the approved budgets. Independent prefix listings found zero objects and zero incomplete multipart sessions after cleanup. The post-run regression passed **374/374** with zero failures, errors or skips. The fork shutdown dump confirmed that Spring was still waiting for Hikari during teardown after the tests. [Run-002 test and cleanup evidence](b10-lan-development.md#run-002-isolated-live-r2-acceptance)

The isolated Gmail registration OTP pilot verified one approved university inbox delivery and successful code verification through the registration API with disposable MySQL V1–V6. Docker confirmed removal of the disposable container. [Gmail pilot evidence](b10-lan-development.md#isolated-gmail-registration-otp-pilot)

The Google configuration audit verified the product app's `dev.unispace.unispace` debug APK package and signer. The frozen Flutter checkpoint uses offline demo authentication. The standalone acceptance APK reused the verified B3 package `com.unispace.pilot.unispace_oauth_pilot` and its debug signer. Run-009 used the confirmed client mappings on that APK. [Google setup and approval scope](b10-lan-development.md#google-and-university-email)

The Google audit reran the full backend suite on November 27, 2026. Maven reported **383 executed, 383 passed, 0 failures, 0 errors and 0 skipped**. All suites from the 374-test R2 baseline retained their counts. The nine additional tests are seven SMTP adapter tests and two B10 SMTP scope tests already in the repository. The separate offline OTP harness passed **1/1** with the in-memory mailbox. The regression recorded 30 distinct disposable MySQL endpoints and Docker confirmed removal of all 30 containers. The offline OTP harness used its own disposable loopback schema and its container was also removed. Neither run used port 3308 or 3309. [Regression commands and fixture evidence](b10-lan-development.md#google-audit-regression)

APK preparation passed `assembleDebug` and `lintDebug`. Android Build Tools verified the APK package and signing certificate. The focused backend run passed **36/36** with zero failures, errors and skips. Docker confirmed removal of its three disposable MySQL containers and the initial host smoke container. Their ports excluded 3308 and 3309. The accepted **383-test** full baseline remains in place. [Standalone APK source and instructions](../../tools/b10-android-acceptance/README.md)

The byte-identical acceptance APK passed its own anonymous HTTPS check on a fresh Google Play AVD. The system picker opened Downloads, the APK imported the disposable API certificate, and `GET https://10.0.2.2:18443/api/v1/me/profile` returned **401 `AUTHENTICATION_REQUIRED`**. DocumentsUI cold-launched in 7.29 seconds with no ANR since boot. The first UI query arrived before the picker exposed its root. The earlier System UI stall did not reproduce and its trace was unavailable. Separate Android instrumentation passed three checks using the same app code: anonymous 401, rejection of an unrelated certificate, and rejection of a trusted `127.0.0.1` certificate when connecting to `10.0.2.2`. Both fixtures applied V1–V6 in disposable loopback databases with Google and SMTP disabled. [Android smoke instructions](../../tools/b10-android-acceptance/README.md#use-on-isolated-https)

The approved first B10 live Google attempt stopped before token exchange. The APK passed anonymous HTTPS and the disposable API issued two Google challenges. Neither was consumed, and the APK ended at `STOPPED`. No Gmail send was attempted. The database recorded zero accounts, provider identities, restricted flows, devices and sessions before Docker removed the exact disposable container. The 383-test backend baseline remains the regression checkpoint. [Run-001 evidence](b10-lan-development.md#google-and-trusted-device-run-001-outcome)

Run-003 passed live Google Sign-In through restricted onboarding. The APK parsed one real Google ID token. Two challenge issuances and three token submissions verified nonce mismatch, restricted exchange and consumed-challenge replay rejection. The isolated database recorded one provisional account and no OTP, device or session rows before Docker confirmed removal. [Run-003 evidence](b10-lan-development.md#google-diagnostic-run-003-outcome)

Run-009 passed isolated live Android Google-first authentication on November 28, 2026. It completed Google exchange, verified the synthetic Student through Gmail OTP, enrolled Android Keystore P-256, restored the session after both restarts, verified refresh rotation and replay revocation, proved trusted return and signed out. Docker removed the exact disposable MySQL container. [Run-009 evidence](b10-lan-development.md#run-009-outcome)

**B10 closed for isolated backend acceptance.** The live checkpoint is Run-009. The standalone Android authentication track ends here. The physical-phone LAN test is deferred until a physical device is available. Flutter Day 8.1 remains frozen. Persistent migration and activation, new-device OTP and operating the first-Admin workflow are outside the closed scope. Normal uploads remain disabled. The OpenAPI 3.1 blueprint remains review-only and records 68 implemented operations. The ledger retains **131/150 implemented or better**, **112/150 tested** and **0/150 accepted product integration**. [B10 closure and handoff](b10-lan-development.md#b10-closure-and-handoff)

## B11 proposed backend closeout plan

This was the proposed work sequence at B10 closure, based on the 383-test baseline. B11 implementation was approved separately. The historical starter pack used “B11 Core Admin” for work implemented in B4. B11 reuses the B4 services and B8 inbox and audit infrastructure.

| Order | Remaining work and traceability | Exit evidence |
|---|---|---|
| 1. Consolidate decisions and review the affected contracts | One review for the trusted operator channel and change-approval source, exact scope of the public challenge abuse policy, authentication audit events and retention, operator receipt disposition, and push endpoint lifecycle, preference defaults and typed destinations. Record the refresh HMAC key policy and unresolved auth API details in the same review. Use OpenAPI as a review blueprint. [B3 release gates](../architecture/B3/B3-I09_Authentication_Verification.md#open-security-and-release-requirements) · [B8 notification decisions](#b8-notifications-push-preferences-and-retention) | Approved contracts, named scope and test expectations. Assign deferred provider, client and deployment decisions explicitly. |
| 2. Close authentication and audit release gates | Implement the approved public challenge throttle without changing nonce, OTP or session behavior. Add secret-free authentication event capture. Close FR-155 by approving and verifying the durable operator receipt path before changing the retention exception. Keep FR-108's existing business event scope. For refresh HMAC rotation, use the B3 stable-key and coordinated emergency revocation rule until a replay-preserving rotation design is approved. Bring versioned lookup into implementation only if required by the approved release scope. [FR ledger](#audit) · [B3 replay and retention](../architecture/B3/B3-I09_Authentication_Verification.md#replay-evidence-and-retention) | Show bounded issuance, redacted audit events, cutoff and approved hold behavior, unchanged operator replay and no loss of stale-token recognition. Test any approved rotation across old, current and spent credentials. |
| 3. Close operational Administration capability | Build the trusted non-web adapter for the existing policy seed and first-Admin grant services. FR-005 is blocked on the adapter and target authorization. FR-157 Admin reads, replacement and prospective validation already pass. Reuse the V3 guard, receipts and provenance checks. [Policy seed](#operational-policy-seed-prerequisite) · [First Admin](#operational-first-admin-prerequisite) | Demonstrate a policy seed then first-Admin grant in disposable MySQL with a controlled approval authority. Verify missing or incorrect approval, duplicate invocation and stale session fail closed. Keep real nominee, policy and named target separate. |
| 4. Close notification delivery and routing | FR-088 requires the approved device endpoint lifecycle, durable push intent and scoped dispatch. FR-089 requires the outstanding channel-review destination contract and current authorization for every supported route. Keep FR-087/152 inbox behavior and FR-153 preferences intact. Reuse the MySQL outbox and keep provider I/O outside business transactions. [Notifications ledger](#notifications) | Verify endpoint ownership and revocation, preference and permission rechecks, deduplication, retry and disabled-provider behavior with fixtures. Real provider delivery and Flutter navigation are later acceptance. |
| 5. Verify changed behavior and issue one handoff | Use disposable MySQL 8.4 for fresh V1–V6 and populated upgrades for any approved forward-only changes. Close remaining backend fixture evidence where relevant, including FR-114 name mapping, FR-116 required Student ID, FR-037/039 representative file samples, FR-041 fail-closed scan boundaries and FR-073 expiry cleanup under worker failure. Preserve earlier live B10 evidence. | Focused tests per change and one full opt-in regression after the combined B11 work. Explain any change from 383 and update the affected FR, NFR and endpoint evidence. Preserve the 150 MVP and 17 post-MVP requirements. |

Place the review decisions before schema or client contract edits. Implement independent work in the existing modules once the contracts are clear. Use forward-only migrations after V6 when approved changes need them. Reserve named-target migration, real Admin provisioning, push credentials, normal R2 activation and physical-phone LAN for separately authorized gates. Do not access persistent MySQL at 3308 or 3309 during B11 development.

FR-001, FR-126, FR-149, FR-061/062 and FR-160/161/165 remain product-client or native acceptance tasks. The Google-only portions of FR-004/113/118/127/135/136 keep their evidence, while Apple FR-003 remains deferred and dual-provider FR-167 requires separate scope. Whole-product integration remains open. [Remaining MVP ledger](#remaining-mvp-work-below-implemented)

## B11 backend verification

| Evidence | Traceability |
|---|---|
| GoogleAuthenticationTests verifies both shared challenge limits, `Retry-After`, ignored untrusted forwarding headers and typed provider audit. SessionLifecycleTests verifies legacy digest recognition, rotation under the active key and family-scoped replay revocation. | NFR-SEC-003/004/007, NFR-PRIV-003 |
| FirstAdminProvisioningTests runs the signed policy seed and first-Admin grant on disposable MySQL, denies the wrong target and reconciles an exact retry. B11MigrationTests upgrades populated V6, backfills operator receipts and expires the source audit rows at the approved cutoff. | FR-005/155/157, NFR-SEC-002/007, NFR-PRIV-002, NFR-REL-005 |
| NotificationTests verifies device-bound registration, opt-in, encrypted token storage, replacement, sign-out, invalid-token revocation, provider retry and current destination authorization with a controlled gateway. | FR-088/089/153, NFR-SEC-002/003, NFR-PRIV-003, NFR-REL-005 |

Authentication audit writes follow the credential decision. A failed audit write emits an event-type diagnostic while any committed revocation takes effect. The default retention is 365 days UTC. Deployment and Flutter acceptance are tracked in the [B12 handoff](b12-flutter-integration.md).

The November 28, 2026 consolidated run executed **391 tests** on disposable MySQL 8.4.11, eight more than B10. It passed **389**, with two outdated assertions, zero errors and zero skips. The focused rerun passed **2/2**, with zero failures, errors and skips, after verifying the new sign-out audit row and fresh V1–V7 schema in those tests. All 391 distinct cases have passing evidence across the two runs. V1–V6 retain their original SHA-256 hashes. The OpenAPI 3.1 review blueprint validates with 72 operations.

## B12-A Flutter Android HTTPS acceptance

On November 28, 2026, Flutter reported **four of four checks passed** on the product debug APK (`dev.unispace.unispace`) on Pixel 8 (`emulator-5554`). The accepted scope covers trusted HTTPS and the anonymous profile response, including rejection of the unrelated trust anchor and the mismatched IP SAN. The approved base URL was `https://10.0.2.2:18443/api/v1`. The backend launcher confirmed Flyway V1–V7 and trusted host-side `GET /api/v1/me/profile` returning **HTTP 401 `AUTHENTICATION_REQUIRED`**.

The backend used the frozen B11 working tree at Git HEAD `920699b6c0fdb301292526e690549abec6594de5`, including its uncommitted files. The 237-file source manifest SHA-256 is `389012f8225d1fcad5249781d5d54ae5282dca102be18e049442868cf2d10d14`. The run used MySQL 8.4.11 with a fresh schema on `127.0.0.1:64965`. Teardown confirmed the Java process and HTTPS listener had stopped and Docker had removed the exact MySQL container. Its data directory used tmpfs with zero Docker volumes. Protected ports `3308` and `3309` were untouched. Live Google OAuth, SMTP, R2 and FCM were disabled throughout the run.

### B12-B authentication coordination

Use the frozen OpenAPI 3.1 review blueprint and approved B3 decisions. Coordinate challenge and Google exchange through `/auth/challenges` and `/auth/provider-exchange`. The backend expects the product app's Web client ID as its sole audience and permits only configured additional presenters. Verify the actual APK package and signing fingerprint against the Android OAuth registration, pass the exact challenge nonce, and honor `Retry-After` on the B11 challenge throttle. Live Google and SMTP still require separate approval. Apple sign-in remains **Coming Soon**. [OpenAPI review blueprint](../api/UniSpace_Backend_OpenAPI_3_1_REVIEW.yaml) · [Approved B3 decisions](../architecture/B3/UniSpace_B3_Current_Authentication_Decisions.md) · [OAuth setup](b10-lan-development.md#google-cloud-console-setup)

Continue through `/me/onboarding` and `/me/onboarding/profile` for registration. Use `/me/university-email/challenges` and `/me/university-email/verify` for email verification, followed by `/auth/device-challenges` for enrollment or trusted return. Sign the server-issued bytes with the current P-256 device key, and verify the distinct trusted-return and new-device OTP branches. Serialize `/auth/refresh` and persist the rotated credential before releasing waiting requests. For `/auth/sign-out`, send either the bearer credential or the refresh body. Verify cold-start restoration and authoritative `/me/profile` and `/me/authorization` reads in Flutter. [Device proof protocol and test vector](../architecture/B3/Device_Possession_Protocol_v1.md) · [Authentication journey evidence](../architecture/B3/B3-I09_Authentication_Verification.md)

## B12-B Flutter Android authentication acceptance

On November 28, 2026, the product Flutter app (`dev.unispace.unispace`) passed the approved disposable Google-first journey on Pixel 8 (`emulator-5554`). Flutter reported the 124-test baseline, including the eight OTP recovery cases. The backend used the frozen B12-B source manifest `74516428bfb6713803d2ef5e5eab4c64e76e83bd54b6b856593382b2cec83c10`.

| Check | Accepted result |
|---|---|
| Google authentication | The real Google picker and nonce-bound exchange opened restricted onboarding. Synthetic profile submission advanced to university email verification. |
| Registration OTP | Gmail accepted one approved registration send. The operator entered the code on the emulator. The disposable database recorded one issued challenge, one consumed challenge and one verified active Student. |
| Android Keystore enrollment | The backend accepted the P-256 key enrollment and possession proof. Flutter opened Home and the protected profile showed the expected Student details and role. Gmail was disabled after registration and initial device proof, with the same schema and session keys retained. |
| Cold-start restoration and refresh rotation | A new Android process restored Home and replaced the encrypted refresh record. The backend recorded one refreshed session and one consumed refresh credential. |
| Trusted return | After removal of the local session record and fresh Google authentication, the original Keystore key proved possession and reopened Home. Backend totals showed one trusted device, two accepted proofs and two full sessions. The registration email challenge count stayed at one. |
| Current-device sign-out | Flutter cleared the local session and device records. Backend aggregates confirmed revocation of the current session and device and one sign-out audit event. Android Back and a cold protected deep link did not reopen protected screens. A fresh Google exchange reached restricted device verification with zero new sessions or emails. |

The launcher applied and validated Flyway V1–V7 on disposable MySQL 8.4.11 at `127.0.0.1:20540`. The trusted host-side anonymous profile call returned `401 AUTHENTICATION_REQUIRED`. Teardown removed the exact MySQL container and its tmpfs data directory. The active-run record and HTTPS listener were gone. Ports `3308` and `3309` were untouched. R2 and FCM stayed disabled, and the app was left signed out and stopped. Live resend and new-device OTP belong to separate acceptance scopes.

## B12-C Flutter Android live acceptance

On November 28, 2026, the occupied-channel fixture passed all **six executed scenarios**, with no observed failures. Run `b4f10451a7dd` used the connected product APK (`dev.unispace.unispace`, SHA-256 `f4a5d5643b820d8a37b26c4351141d43c2230dbae79cb2663503dcb799d6f219`) on the Pixel 8 emulator (`emulator-5554`, disposable Android user `10`). The run reused the frozen B12-B backend at `https://10.0.2.2:18443/api/v1`. The launcher verified Flyway V1–V7 on fresh disposable MySQL 8.4.11 and a trusted host-side profile response of `401 AUTHENTICATION_REQUIRED`. Google, SMTP, R2 and FCM were disabled. Evidence comes from the Flutter repository's `PROGRESS.md` under “B12-C live Android acceptance” and the disposable launcher checks.

| Accepted scenario | Observed result |
|---|---|
| Profile and provider status | The verified Student saw the fixture profile, Student role, no active channel, Google Linked and Apple Coming Soon. |
| Discovery and route guards | Fixture Lab showed 1/6 and Fixture Seminar 0/6. A nonmatching query showed the empty search state. The unassigned Student was redirected to Home from Admin users, the owner queue and the roster. The owner and Admin opened their authorized pages. |
| Pending promotion conflict and policy | The Admin opened the user directory and promotion detail. The app showed the conflict on approval while the join was pending and kept the promotion pending. It rejected an invalid policy draft. The corrected policy saved and persisted after the Admin session was restaged. |
| Owner approval and state refresh | The owner approved the seeded occupied-channel join. The review queue emptied and the roster reached 2/6. The restaged Student saw the approved request, Fixture Lab membership on Profile and the same roster. |
| Leave and access recovery | The Student left Fixture Lab. The directory returned to 1/6, Profile showed no current channel, and a direct roster route returned to Home. |
| Promotion and role refresh | After the Student left, the Admin approved the request. The detail showed Approved and the queue emptied. The Student's existing fixture session showed Sub-management after restaging. |

**Verified cleanup.** The API stopped and teardown removed the exact MySQL container and its tmpfs data. The host fixture credential and signing files were absent. The Android runner returned `B12C_CLEARED`. Its scoped session, trusted-device records, actor stashes and import markers were empty or absent, and the product app was stopped. A follow-up local check found no active fixture summary and no TCP listener on port `18443`. The launcher used a dynamic loopback MySQL port outside the protected `3308` and `3309` instances.

Flutter separately reported all 133 tests passing in the fixture baseline, including nine new B12-C tests, and all 224 frozen design hashes matching. The live window exercised the seeded occupied fixture. The Admin and roster redirects establish Flutter route behavior. The direct negative HTTP authorization cases and other untested journeys remain in [B12-F](#b12-f-integrated-acceptance-backlog). The MVP ledger retains its existing status counts.

### B12-C fixture setup reference

Use a fresh disposable MySQL 8.4.11 schema with Flyway V1–V7, a dynamic host loopback binding outside `3308` and `3309`, and the existing emulator HTTPS trust setup. Keep live Google, SMTP, R2 and FCM disabled. Use one synthetic institutional policy, for example `^FIX[0-9]{4}$` and `fixture.example`.

| Synthetic fixture | Starting state |
|---|---|
| Student | Active, verified `STUDENT` with no current membership. Submit a pending `JOIN` for the occupied fixture channel and a pending `SUB_MANAGEMENT` role request. |
| Channel owner | Active, verified `STUDENT` and the sole starting member and owner of the occupied fixture channel. Owner authority comes from the channel relationship. |
| Admin | Active, verified `ADMIN` with no channel membership. Use for the role queue, directory, institutional policy and empty-channel review. |
| Channels | One occupied fixture channel and one ownerless empty channel. In a fresh variant, send the Student's single pending join to the empty channel with `acknowledgedEmpty=true` to exercise Admin approval and first ownership. |

Bootstrap the three accounts through the existing test-only signed provider assertion and in-memory mailbox pattern. Use the normal challenge, registration, P-256 proof and session issuance paths, including the existing synthetic first-Admin grant fixture. Hand Flutter ordinary signed credentials through its authenticated test harness and exercise its connected repository and secure session restoration. Spring Security still checks current account, role, device, session and membership on protected calls. Confirm the test harness setup before any fixture run. [Authentication journey fixtures](../../src/test/java/com/unispace/infrastructure/security/AuthenticationJourneyTests.java) · [Device possession protocol](../architecture/B3/Device_Possession_Protocol_v1.md)

After fixture bootstrap, have the owner create the occupied channel through the existing API. To prepare the empty-channel variant, have the Student create the second channel and leave as its sole member. Submit the pending requests through the existing operations. Use the Student to view their own requests, the owner to review the occupied queue, and the Admin to review role and empty-channel queues. Verify cross-role denial and current role and membership refresh through `/me/authorization`. The Student's simultaneous pending join should block role approval with `PENDING_REQUESTS_REQUIRE_RESOLUTION`. Cancel or reject the join before testing role approval, or use a fresh role-only variant with the Student unassigned. An approved join creates one active membership, which must be left before promotion. [API review blueprint](../api/UniSpace_Backend_OpenAPI_3_1_REVIEW.yaml) · [Role eligibility evidence](../../src/test/java/com/unispace/infrastructure/security/AdminRoleManagementTests.java) · [Channel membership evidence](../../src/test/java/com/unispace/infrastructure/security/ChannelMembershipTests.java)

## B12-D file and media contract review

The B6/B7 controllers expose seven upload and 13 file, media and Trash operations under `/api/v1`. The OpenAPI 3.1 blueprint remains in review. Upload and file services use the existing upload activation flag. Flutter can develop against the existing contracts with controlled fixtures. Target activation and integrated product acceptance remain pending. [OpenAPI review blueprint](../api/UniSpace_Backend_OpenAPI_3_1_REVIEW.yaml) · [B6 upload workflow](../architecture/B6/B6_Upload_Workflow.md)

| Area | Existing contract |
|---|---|
| File library and details | `GET /channels/{channelId}/files` accepts `cursor`, `limit`, `q`, `category` and `sort` (`NEWEST`, `NAME`, `SIZE`). Use the returned `nextCursor` with the same filters and restart paging on `FILE_CURSOR_STALE`. `GET /files/{fileId}` returns active published `FileMetadata`. Students need current membership. Sub-management, Management and Admin have cross-channel read access. Treat `FILE_NOT_FOUND` on detail as unavailable, including concealed access denial. |
| Multipart creation and resume | `POST /channels/{channelId}/uploads` takes an `Idempotency-Key` and `filename`, `category`, `mimeType`, `sizeBytes`. A new intent returns `201` with `Location`, and a matching retry returns `200`. PDF, PPT/PPTX and MP4/MOV limits are 100,000,000, 200,000,000 and 1,000,000,000 bytes respectively. Persist the API upload ID, the idempotency key until creation is confirmed and access to the local source. `GET /me/uploads` returns paged receipts. `GET /uploads/{uploadId}` supplies the stored part size (8 MiB for new sessions), part count, state and provider-confirmed part numbers and sizes. Use those confirmed parts to resume. |
| R2 transfer and upload outcomes | `POST /uploads/{uploadId}/parts/{partNumber}/authorization` returns `url`, required `headers` and `expiresAt` for a direct, exact-length PUT with a lifetime of at most two minutes. Send the specified headers to R2 and keep the UniSpace bearer on API calls. Use fresh authorization for an expired part URL. Empty-body `POST /uploads/{uploadId}/complete` returns `202` while verifying and `200` for an existing completed receipt. The backend obtains R2 part ETags and publishes only after size, type, scanner and current authorization checks. Poll for `COMPLETED` and its `fileId`. The `cancel` and `retry` POSTs are also empty-body operations. Use `failureCode`, `cleanupPending` and `newSessionRequired` to present recovery. Flutter owns the three-active-upload queue per device. |
| Media grants and progress | Empty-body `POST /files/{fileId}/view-grants` and `/download-grants` recheck current access and return two-minute private GET grants with a signed `If-Match` header. Use Range for seeking and request a fresh grant on expiry when access still permits. Treat the signed URLs as credentials. `GET /files/{fileId}/preview` returns `PDF_ORIGINAL`, `PRESENTATION_FALLBACK` or `UNSUPPORTED`. `GET` and `PUT /files/{fileId}/video-progress` use `positionMs` and `completed` for the current user and file. Completed videos resume at zero. Flutter handles rendering, presentation fallback and native export. |
| File changes and Trash | `PATCH /files/{fileId}/name` takes `filename` and preserves the extension. `POST /files/{fileId}/move` takes `destinationChannelId` and requires Management or Admin. `POST /files/{fileId}/trash`, `GET /channels/{channelId}/trash` and `POST /files/{fileId}/restore` use the existing file ID and scoped Trash listing. Students and Sub-management can manage their own uploads with current channel access. Management and Admin can manage across channels. Channel ownership grants no extra file authority. Trash hides files from the library and new grants. Restore requires access to the last channel and an available object before the 30-day cutoff. Existing grants can last until expiry. `DELETE /files/{fileId}` from ACTIVE or TRASHED returns `202 DELETION_PENDING`. Recovery ends when deletion intent commits. The worker confirms remote removal before releasing channel references. |

**Uploader display name verified.** Authorized library, detail, Trash, rename, move and restore responses retain `uploaderId` and add optional `uploaderDisplayName`. The response projection resolves the original uploader's registered first and last names after authorization and batches the lookup once per nonempty page. If either name is missing or blank, the field is omitted. Flutter can bind it to the existing uploader label and use a generic label for older or incomplete payloads. On November 28, 2026, the focused B7 and B12-D suite executed **17 tests**, with **17 passed, 0 failed, 0 errors and 0 skipped** on disposable MySQL 8.4.11 with Flyway V1–V7. It covered uploader identity across file changes, missing names, pagination and existing authorization. [Flutter integration handoff](b12-flutter-integration.md#b12-d-file-metadata) · [File metadata response](../../src/main/java/com/unispace/filemanagement/application/FileService.java)

**Reused live R2 evidence.** B10 Run-002 verified private multipart resume with provider-confirmed parts, scanner-gated publication and recovery, authorized full download and `206` Range bytes, unsigned and expired request denial, exact cancellation and permanent deletion from Trash. Independent final listings found zero objects and zero incomplete multipart sessions. This is backend/provider evidence from PDF fixtures. B12-D still needs Flutter queue and restart recovery, video playback and grant renewal, PDF and PowerPoint behavior, offline download and native export, and file and Trash UI acceptance. Scheduled physical Trash expiry under target load and recovery also remain open. Google Drive Resources remain post-MVP. [B10 R2 Run-002 evidence](b10-lan-development.md#run-002-isolated-live-r2-acceptance)

### B12-D live window teardown

Run `28e921632d24` reached READY on November 28, 2026 at 20:27:55 ICT. The launcher recorded verified R2 cleanup at 21:13:08 ICT and exited successfully. The follow-up verified the following teardown results.

| Check | Verified result |
|---|---|
| Private R2 inventory | Independent signed GET listings for `unispace-dev` under `b12d/28e921632d24/` both returned HTTP 200 and were untruncated. They showed zero remaining objects and zero incomplete multipart uploads. |
| Disposable runtime | The HTTPS API listener on `18443` and disposable MySQL listener on `13479` were gone. Docker inventory showed no containers for the run, including MySQL and ClamAV. The scanner's run-specific signature copy and the host and public active-run markers were absent. |
| Temporary credentials | The launcher verified zero active fixture sessions and trusted devices before database removal and completed Android fixture cleanup. The six host session files and temporary JWT material were absent. On `emulator-5554`, Android user `10`, the scoped session, flow, six device records and six actor stashes were empty or absent. Run markers were absent. |
| Protected MySQL | Ports `3308` and `3309` were untouched. Startup and JDBC evidence identified only the disposable endpoint at `127.0.0.1:13479`. |

This records environment cleanup for the completed window. Flutter product acceptance remains pending.

### B12-D Window 3 live acceptance

Run `1103e47553a1` reached READY on November 29, 2026 at 00:18:34 ICT. On `emulator-5554`, Android user `10`, both diagnostic APK digests and all six fixture hashes matched. The operator staged Owner and Student once each. Both reached Home with Fixture Lab. Fresh device bindings, Flutter `authorized`, Spring HTTP 200 and committed rotations were verified before opening the R2 write gate.

| Accepted Android scenario | Observed result |
|---|---|
| Active cancellation and scanner rejection | `Cancel.pdf` was cancelled after one confirmed part and its exact multipart session was aborted without completion. The scanner control returned `CONTENT_REJECTED`, stayed unpublished and its completed object was removed. `Slides.ppt` and `Sampling.mp4` published. |
| Durable multipart resume and publication | `Resume.pdf` retained its Resume action and one confirmed part across a cold restart. The same upload session verified and published with two confirmed parts, one provider initiation and one completion. |
| PDF preview and offline export | The three-page signed preview rendered, supported text search and pinch zoom, and restored page 3. Android reopened the exported PDF without its default network, and the exported SHA-256 matched the fixture. |
| Video and PowerPoint fallback | Video played, sought to 00:14, entered fullscreen and returned via Back. Reopening after the prior grant window restored 00:14. Completion reset playback to 00:00. The PPT offered download and reported when Android had no compatible external viewer. |
| File changes and Trash | Management renamed and moved the PDF from Lab to Studio with its original file ID and uploader. Restore returned it to Studio. Android requested permanent deletion from Active for the video and from Trash for the PDF. The PPT reached its adjusted Trash cutoff and the worker deleted it. All six reserved fixture file records ended `DELETED` and detached. |

**Queued cancellation failed the zero-intent criterion.** `Slides.pptx` was queued when the confirmation opened and later showed Cancelled. A server intent existed, with zero confirmed parts and zero R2 initiations for that key. The captured receipts leave the precise HTTP timing unresolved. The budget journal recorded six reservations, five initiations, at most one initiation per key, four completions and one abort. The remaining live cases are listed in [B12-F](#b12-f-integrated-acceptance-backlog). Earlier picker, three-slot scheduling, duplicate publication, Outsider denial, corrected Admin, nullable names and matching search evidence carries forward.

**Verified teardown.** On scoped stop, both final signed inventories for `unispace-dev` under `b12d/1103e47553a1/` confirmed zero objects and zero incomplete multipart uploads at 01:02:52 ICT. The launcher exited successfully. Follow-up checks found the API and disposable database ports closed, the exact MySQL and ClamAV containers removed, and the active markers, scanner staging and temporary fixture and signing files absent. Flutter's cleanup evidence confirms Android fixture, upload, viewer and cache state cleared, the six staged sources and offline export removed, and the app stopped. Protected MySQL ports `3308` and `3309` were untouched. The run used disposable MySQL at `127.0.0.1:28823`.

**Flutter queued-cancellation correction.** The client now holds a queued row when its confirmation opens, including while dispatch waits for the journal write. Confirming an undispatched row cancels locally. Dismissal releases it. Once dispatch starts, the client retains a late server ID or reconciles the original idempotency key before requesting cancellation. It waits for the server outcome and follows the authoritative state if verification wins. Flutter reported **10 focused cases passed**, including six new regressions, and **162/162 full-suite tests passed** with all 224 frozen hashes preserved. This correction has mock-transport evidence, and the zero-intent case awaits live verification. Source evidence is in Flutter `PROGRESS.md` under “B12-D third live window” and “B12-D queued cancellation correction,” with sanitized receipts in its `build/b12d/window3/`.

## B12-F integrated acceptance backlog

The following cases need live product verification. Existing backend and Flutter coverage remains supporting evidence.

| Area | Live coverage to complete |
|---|---|
| Discovery and authorization | Matching-prefix search result and direct negative HTTP role and membership responses. Retest protected navigation when a role or session is revoked. |
| Membership and ownership | Student join creation and cancellation, owner rejection, Admin approval of an acknowledged empty-channel join and first ownership, six-seat capacity, switching, successor selection, and member and owner removal. |
| Administration | Student promotion request submission, promotion rejection, direct Admin role assignment, channel creation and Admin rename and eligible deletion, plus stale role, policy and channel revisions, concurrent decisions and last-Admin protection. |
| B12-D queued cancellation | Verify the corrected Android build cancels a queued file while the confirmation is open and a slot frees. Require zero server upload intents and zero multipart initiations for that selection. |
| B12-D PPTX | Publish and open an authorized PPTX with the available presentation fallback, then exercise its planned permanent deletion from Trash. Window 3 supplied working Trash deletion with the PDF. |
| B12-D grant expiry and resume trace | Exercise a signed read grant expiring during an active transfer and verify access recheck and recovery. Capture sanitized per-part evidence that resume sends only the missing part. Window 3 established one confirmed part before restart and two at completion in the same session. |

B12-F also covers the cross-module product regression after files and notifications are connected, including compact and accessible layouts, signed-out Android Back and protected links, and applicable target acceptance. The clean consolidated backend regression and physical-device LAN verification remain release evidence items. [B12 rollout handoff](b12-flutter-integration.md#target-rollout-prerequisites)

## Operational policy seed prerequisite

`InitialPolicySeedService` is available exclusively in a non-web Spring context. B11's one-shot command verifies a signed deployment approval for the exact operation, reference, target and policy digest. The production authority, actual approved pattern and institution-approved examples are target rollout prerequisites. [Operator command contract](b12-flutter-integration.md#operator-command)

The initial policy validator accepts concatenated ASCII literals and simple ASCII character classes, optional paired anchors, fixed repetition and at most one finite variable repetition. A match must have a length from 1 to 64, and patterns are capped at 512 characters. Pattern validation preserves B3 full-match semantics. The command requires the approved pattern. A repeat with the same UUID, attribution and digest reconciles through the durable receipt, including after ordinary audit expiry.

## Operational first-Admin prerequisite

`FirstAdminProvisioningService` is available only in a non-web Spring context. B11 verifies the deployment authority's signed operator approval for the exact target, change reference, operation UUID, nominated user and session. The designated university address comes from protected deployment configuration. The grant requires a current B3 access session originated by the exact OTP-authorized enrollment. Provider challenge proof and full session creation must be within 15 and 5 minutes, respectively. Refresh does not extend these windows.

The V3 guard serializes the grant. The role version, operator audit, receipt and inbox outbox event commit together. The exact approved nomination reconciles through the durable receipt independently of audit expiry. An existing Admin, incompatible membership or pending requests, or a different nomination after completion requires operator resolution.

## MVP requirement ledger

### Application & API Integration

| ID | Approved requirement | State | Evidence or dependency |
|---|---|---|---|
| FR-001 | All end-user functions, including staff and administration, are available through the Flutter mobile app for Android and iOS; no separate web dashboard is required. | BLOCKED | B12-A through B12-C accepted scoped Android HTTPS, Google-first authentication and occupied-channel journeys. Remaining modules and cross-platform acceptance are open. [B12-F coverage](#b12-f-integrated-acceptance-backlog) |

### Identity, Authentication & Sessions

[Run-009](b10-lan-development.md#run-009-outcome) supplies standalone Android evidence for the Google-first path in [UF-AUTH-01, UF-AUTH-02 and UF-AUTH-06](../requirements/UniSpace_User_Flows_and_User_Journeys_v1_0.md). [B12-B](#b12-b-flutter-android-authentication-acceptance) supplies accepted product evidence for the disposable Android Google-first scope. Reinstall recovery, Apple and live new-device OTP remain separate acceptance cases.

| ID | Approved requirement | State | Evidence or dependency |
|---|---|---|---|
| FR-002 | Users can sign in with a Google account. | INTEGRATED | B12-B verified the real Google picker and nonce-bound exchange in product Flutter Android. GoogleAuthenticationTests, AuthenticationJourneyTests and Run-009 cover the backend, including nonce mismatch and replay denial. |
| FR-003 | Users can sign in with an Apple account. | DEFERRED | Android MVP scope defers Apple sign-in. Flutter plans a disabled Coming Soon control. |
| FR-004 | Following initial Google or Apple authentication, the system creates a provisional user account with the STUDENT role unless the identity has been explicitly provisioned as staff. The account becomes ACTIVE only after required registration and university email verification succeed. | DESIGNED | Run-009 verified Google creates a provisional Student and the required profile and verified email precede activation. Apple and the full approved provider scope remain open. |
| FR-006 | Users with completed registration and valid trusted-device sessions can resume UniSpace without signing in again. Users with incomplete registration resume onboarding according to the registration recovery policy. | TESTED | B12-B accepted full-session Flutter restoration. The focused backend and Flutter tests cover provisional OTP recovery. Live interrupted-registration acceptance remains open. |
| FR-007 | Users can explicitly sign out. | INTEGRATED | B12-B accepted product Flutter sign-out and signed-out navigation. SessionLifecycleTests and Run-009 verify revocation and subsequent access and refresh denial. |
| FR-008 | Users can view their own profile and linked sign-in identity. | TESTED | ChannelMembershipTests, GoogleAuthenticationTests and AuthenticationJourneyTests verify caller-scoped Personal Details and linked-provider status. |
| FR-009 | Users can view their current system role and active channel membership. | TESTED | ChannelMembershipTests verifies current role, pending requests, active membership, ownership transfer, and departure. |
| FR-113 | First-time users authenticate using Google or Apple before starting UniSpace registration. | DESIGNED | Run-009 verified live Google authentication before registration. Apple remains pending. |
| FR-114 | The system retrieves first and last names from the authentication provider when available. | TESTED | GoogleIdTokenVerifierTests verifies both provider name claims in the Google-first scope. Apple remains deferred. |
| FR-115 | First and last names are displayed in editable fields. Missing names must be entered manually. | IMPLEMENTED | Onboarding returns writable provisional profile fields. Flutter editing and missing-name behavior need client acceptance. |
| FR-116 | Users must provide their Student ID during registration. | TESTED | OnboardingTests verifies missing Student ID is rejected and leaves the profile pending. Format and uniqueness remain tracked under FR-117. |
| FR-117 | The system validates Student ID format and uniqueness before registration can continue. | TESTED | Pattern and uniqueness in OnboardingTests. Run-009 accepted synthetic `ST1001` under the verified disposable policy. |
| FR-118 | Both Google and Apple users must provide a university organizational email address. | DESIGNED | Run-009 verified institutional email registration for Google. Apple remains pending. |
| FR-119 | The system validates the organizational email against permitted university email domains. | TESTED | Exact-domain allowlist tests and successful Run-009 registration under the verified disposable domain. |
| FR-120 | The system sends a verification code to the provided university email address. | INTEGRATED | B12-B accepted delivery of one registration code to the approved university inbox from the product Flutter flow. |
| FR-121 | Users must enter a valid verification code to confirm ownership of that email address. | INTEGRATED | B12-B accepted code entry in Flutter and backend consumption and university email verification. |
| FR-122 | Users can request another code when the previous code expires or is not received, subject to security limits. | TESTED | Resend cooldown and replacement. OnboardingTests. |
| FR-123 | Registration is completed only after the required profile information and university email verification succeed. | INTEGRATED | B12-B accepted synthetic profile submission and verified email before Student activation. OnboardingTests covers rejected and incomplete cases. |
| FR-124 | Users with incomplete registration cannot access protected UniSpace features. | TESTED | SecurityConfigurationTests and AuthenticationJourneyTests verify restricted-flow denial. Run-009 returned 403 on the protected profile before activation. |
| FR-125 | Successfully registered users can remain signed in on their trusted devices while their sessions remain valid. | INTEGRATED | B12-B accepted device trust, encrypted session restoration and protected profile access in product Flutter Android. |
| FR-126 | Reopening UniSpace on the same device with a valid trusted session navigates directly to Home. | INTEGRATED | B12-B accepted a new Android process opening directly to Home on the same device and rotating the refresh credential. |
| FR-127 | Signing in from a new or untrusted device requires Google or Apple authentication. | DESIGNED | Google new-device flow tested. Apple branch pending. |
| FR-128 | New or untrusted devices require an additional verification code sent to the user's previously verified university email. | TESTED | DeviceAuthenticationTests verifies binding to the previously verified address. Live SMTP delivery for the separate new-device branch remains open. |
| FR-129 | After successful device verification, the system can establish a persistent trusted session on that device. | INTEGRATED | B12-B accepted Android Keystore proof, full session issuance and encrypted persistence across app restart. |
| FR-130 | Expired, invalid, or revoked sessions must undergo the appropriate reauthentication process. | TESTED | AuthenticationJourneyTests and SessionLifecycleTests cover expiry, refresh and reauthentication. Run-009 verified refresh replay revocation, denied successor and trusted Google return. |
| FR-131 | Users can explicitly sign out, ending their current authenticated session. | INTEGRATED | B12-B accepted current-session and device trust revocation, local credential removal and denial of protected navigation after sign-out. |
| FR-132 | The system preserves incomplete registration progress during temporary interruptions, including backgrounding, navigation, and application restarts. | TESTED | Saved provisional profile and recovery endpoints. OnboardingTests. Client lifecycle acceptance remains pending. |
| FR-133 | Users can resume registration from the last appropriate onboarding step following an ordinary application restart or operating-system process termination. | IMPLEMENTED | Saved progress API and fixture recovery exist. Flutter process-death restoration remains to be verified. |
| FR-134 | Invalid or duplicate Student IDs and other validation errors must not erase unrelated valid form inputs. | IMPLEMENTED | Backend validation rejects bad IDs without replacing saved profile. Flutter input preservation remains to be verified. |
| FR-135 | Following an uninstall and reinstall during incomplete registration, users must authenticate again with Google or Apple and restart onboarding from the first registration step. | DESIGNED | Secure-provider recovery exists for Google. Reinstall behavior and Apple remain pending. |
| FR-136 | Restarting onboarding must safely reuse or reconcile an existing provisional account without creating duplicate account records. | IMPLEMENTED | Google subject reuse and collision protection are tested. Full cross-provider restart and Flutter recovery acceptance remain pending. |
| FR-137 | Users who have already completed registration must not be required to repeat student onboarding when signing in again. | INTEGRATED | B12-B accepted fresh Google sign-in with trusted proof and direct return to Home for the active Student. After sign-out the same active account reached device verification. Apple is tracked under FR-003. |
| FR-156 | Email OTPs expire after 10 minutes, permit resending after 60 seconds, and become invalid after five incorrect attempts. Codes are single-use; replacement codes invalidate earlier codes. | TESTED | OTP expiry, cooldown, attempts and replacement. OnboardingTests and DeviceAuthenticationTests. |
| FR-158 | Trusted-device status persists without a fixed expiration until sign-out, explicit revocation, or a security event. Device trust does not override session or token expiration. | TESTED | DeviceAuthenticationTests and SessionLifecycleTests cover lifecycle and independent expiry. Run-009 verified that session-family replay revoked the session while trusted proof could still establish a fresh family, then sign-out revoked the device. |
| FR-167 | Authenticated users may securely link both Google and Apple sign-in identities to one UniSpace account. Linking requires proof of provider ownership, preserves account uniqueness, and prohibits automatic merging based only on matching email addresses. | DESIGNED | Google linking and status are implemented and tested with bound proof, conflicts, and concurrent claims. Apple proof and live dual-provider acceptance remain open. |

### Administration & Policy

| ID | Approved requirement | State | Evidence or dependency |
|---|---|---|---|
| FR-005 | The system has an initially provisioned ADMIN account; ordinary registration cannot grant ADMIN privileges. | TESTED | Run-009 verified ordinary registration creates STUDENT. FirstAdminProvisioningTests verifies signed policy seed, target denial, approved first-Admin grant and exact retry on disposable MySQL. A real grant requires separate target authorization. |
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
| FR-157 | Authorized Admins may configure Student ID validation patterns and permitted university email domains. Configuration changes must not automatically invalidate registered accounts. | TESTED | AdminRoleManagementTests and OnboardingTests verify authorized replacement, revision checks, audit rollback and prospective validation. Run-009 read and applied a disposable policy fixture. Operational seeding and Flutter acceptance remain open. |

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
| FR-041 | The system checks uploaded content for malicious or unsafe files and rejects content identified as malware before it becomes available to other users. | IMPLEMENTED | UploadLifecycleTests verifies fail-closed publication. B10 local ClamAV detected EICAR and Run-002 verified withheld publication during outage and recovery. Target scanner limits and deployed fail-closed acceptance remain open. |
| FR-042 | The maximum permitted size for a single uploaded video is 1 GB. | TESTED | UploadRulesTests verifies the 1,000,000,000-byte video boundary. UploadLifecycleTests verifies the authoritative object size gate. |
| FR-043 | The application does not impose a storage quota per channel. | IMPLEMENTED | B6 applies file-category size limits per object without a channel storage quota. Aggregate live-provider behavior remains pending. |
| FR-044 | The app presents each channel as a logical folder containing its uploaded files; those files are held in one centrally managed application storage system. | IMPLEMENTED | B7 provides the authorized channel library over central storage. Run-002 exercised isolated private R2 publication and delivery. Flutter folder presentation remains open. |
| FR-045 | Each uploaded item is associated with a channel and its original uploader. | TESTED | The isolated JDBC lifecycle verifies a file remains bound to its destination channel and original authenticated uploader through publication. |
| FR-046 | The original uploader remains recorded as the item owner unless an explicit future policy changes this rule. | TESTED | Rename, move, Trash, restore and cleanup preserve the uploader and stable file identity. |
| FR-047 | Uploads do not require moderator or owner content approval; eligible items become visible once upload and safety checks succeed. | TESTED | The isolated JDBC lifecycle publishes an eligible clean upload automatically. Rejected, unavailable and incomplete scans leave it private. |
| FR-048 | The system maintains upload states such as pending, uploading, verifying, ready and failed. | TESTED | UploadLifecycleTests verifies stored session transitions, terminal outcomes, paused authorization and cleanup state. |
| FR-049 | Before starting an upload, the system validates the applicable file category, permitted size and destination-channel access. | TESTED | UploadRulesTests covers declared category and byte limits. UploadLifecycleTests verifies current destination permission before the intent transaction. |
| FR-050 | Users can view upload progress for ongoing transfers. | TESTED | The backend returns authoritative part progress through the isolated HTTP and JDBC lifecycle. Flutter progress display remains pending. |
| FR-051 | Users can cancel an in-progress upload. | TESTED | UploadLifecycleTests covers authorization and races. R2 Run-002 verified exact multipart cancellation and cleanup. |
| FR-052 | Users can retry interrupted or failed uploads when the operation can safely be resumed. | TESTED | Isolated recovery tests cover ambiguous completion. R2 Run-002 verified reusing confirmed parts and resuming scan verification without duplicate publication. |
| FR-053 | Large video uploads can use a resumable or multipart transfer flow to recover from mobile network interruptions. | TESTED | The isolated lifecycle resumes an 8 MiB multipart video fixture. R2 Run-002 corroborates provider resume using a PDF fixture. Mobile video acceptance remains open. |
| FR-054 | The system verifies successful completion before making an uploaded item available. | TESTED | The isolated lifecycle verifies provider metadata, pinned bytes, size, scan verdict and permission. R2 Run-002 verified completion and scanner-gated publication. |
| FR-055 | Incomplete, rejected or failed uploads are not shown as successfully published content. | TESTED | The isolated lifecycle tests unpublished states. R2 Run-002 kept a file unpublished when ClamAV was unavailable. |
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
| FR-060 | Users can open and play supported videos directly within the Flutter app. | IMPLEMENTED | B7 issues private view grants, and R2 Run-002 verified a signed byte-range response using a PDF fixture. Flutter video playback remains open. |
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
| FR-164 | Authorized users may download supported videos and documents for offline access. | IMPLEMENTED | B7 grants authorized private downloads. R2 Run-002 verified a live private fixture download and byte integrity. Native offline retention and access remain open. |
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
| FR-073 | The system permanently removes items from Trash no later than 30 days after their trash date. | IMPLEMENTED | Restore eligibility ends at 30 days. The worker queues expiry and retries deletion. R2 Run-002 verified explicit Trash deletion. Target deadline and worker recovery evidence remain open. |
| FR-074 | An authorized user can permanently delete an item from Trash before the 30-day limit. | TESTED | HTTP and R2 Run-002 verify explicit deletion from Trash and confirmed object cleanup. |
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
| FR-088 | The application can deliver device push notifications when notification permission and device delivery are available. | TESTED | NotificationTests exercises device proof and scope, token replacement and revocation, opt-in, fenced outbox retry and invalid-token handling with a fake gateway. Live FCM and Android delivery remain rollout checks. |
| FR-089 | Notification links open the relevant in-app destination only if the user still has permission to access it. | TESTED | NotificationTests verifies owner-scoped opaque references, current channel-review context and unavailable destinations. UploadLifecycleTests verifies loss of current file access after a move. Flutter navigation remains open. |
| FR-152 | The in-app inbox must retain notifications for 90 days and support individual read, mark-all-read, and individual deletion. | TESTED | NotificationTests verifies the exact retention cutoff, bounded cleanup, idempotent mutations and races with delivery, deletion and listing. |
| FR-153 | Users may configure optional push notifications by category without disabling their in-app notification inbox. | TESTED | NotificationTests verifies all four categories, independent durable writes and delivery even when the file-activities toggle is disabled. Dispatch remains tracked under FR-088. |
| FR-154 | All active Admins must receive in-app notifications for empty-channel membership requests. Requests must be processed at most once through a shared pending queue. | TESTED | NotificationTests verifies current Admin recipients, demotion, worker concurrency, duplicate delivery and one committed decision through the existing shared queue. |

### Audit

| ID | Approved requirement | State | Evidence or dependency |
|---|---|---|---|
| FR-108 | The system records audit entries for role changes, join decisions, member removals, uploads, file moves, renames, restores, file deletions and channel deletions. | TESTED | B4 through B7 capture the listed event types. B7 verifies transactional file events, including system-attributed confirmed deletion. |
| FR-155 | Audit events must be retained for 365 days unless applicable institutional or legal obligations require otherwise. Audit records must not expose authentication secrets. | TESTED | Authentication audit stores typed outcomes and internal IDs. B11MigrationTests verifies receipt backfill and audit expiry on populated V6. NotificationTests verifies the exact ordinary cutoff. Any target-specific hold remains a rollout requirement. |

### Remaining MVP work below IMPLEMENTED

The 14 rows below are the remaining implementation or acceptance gaps below the implemented tier, including one DEFERRED requirement. The primary ledger above records the full approved wording.

| ID and requirement | Primary owner | Current evidence | Remaining dependency and next step |
|---|---|---|---|
| FR-001 Flutter delivery of end-user functions | Application & API Integration | BLOCKED. Scoped Android HTTPS, Google-first and occupied-channel journeys passed in B12-A through B12-C. | Cross-module API closure, deployed services and Android/iOS integration. |
| FR-003 Apple sign-in | Identity | DEFERRED for the Android MVP. Existing unavailable response verified. | Future authorized Apple phase and mobile acceptance. |
| FR-004 Provisional account and activation | Identity | DESIGNED. Run-009 verified Google creation, email verification and Student activation. | Exercise the Apple branch after FR-003 approval and confirm full provisioning scope. |
| FR-113 Provider authentication before registration | Identity | DESIGNED. Run-009 verified live Google before onboarding. | Backend Apple exchange and a provider-owned first-time journey. |
| FR-118 University email for either provider | Identity | DESIGNED. Run-009 passed Google institutional-email registration and live SMTP. | Verify equivalent institutional validation for Apple when approved. |
| FR-127 Provider authentication on new devices | Identity | DESIGNED. Google new-device proof tested. | Extend provider authentication to Apple and verify a new-device journey. |
| FR-135 Reinstall restarts incomplete registration | Identity | DESIGNED. Google recovery exists and reuses the provisional account. | Apple integration and Flutter reinstall acceptance on both platforms. |
| FR-167 Secure Google and Apple account linking | Identity | DESIGNED. Status, Google linking and conflict races verified. | Future Apple proof, Google-to-Apple linking and live dual-provider acceptance. |
| FR-149 Three active uploads per device | Uploads & Storage | DESIGNED. Concurrent backend uploads tested. | Flutter-only scheduling and queue recovery for each device. |
| FR-061 Playback controls | Library & Media Access | NOT_STARTED. Private ranged video grant works in the B7 loopback. | Flutter-only pause, resume, seek and fullscreen acceptance. |
| FR-062 Playback states and errors | Library & Media Access | NOT_STARTED. B7 verifies safe media API errors. | Flutter-only loading, buffering and playback-error states. |
| FR-160 Video opens paused | Library & Media Access | NOT_STARTED. B7 playback grant is available. | Flutter-only default playback state and explicit play action. |
| FR-161 Portrait with optional landscape fullscreen | Library & Media Access | NOT_STARTED. B7 provides authorized video metadata and grant. | Flutter-only orientation and playback-continuity acceptance. |
| FR-165 Native file export | Library & Media Access | NOT_STARTED. B7 download grants enforce current access. | Flutter-owned native placement and post-sign-out access acceptance with a deployed private object source. |

### Implemented requirements with outstanding verification

| ID and requirement | Primary owner | Evidence and remaining acceptance |
|---|---|---|
| FR-115 Editable registration name fields | Identity | Writable provisional fields exist. Flutter must verify editing and missing provider names. |
| FR-133 Resume after process termination | Identity | Saved profile and recovery fixtures. Flutter process-death acceptance. |
| FR-134 Preserve unrelated form values on validation errors | Identity | Invalid writes preserve the saved profile. Flutter input preservation acceptance. |
| FR-136 Safe provisional-account reconciliation | Identity | Google subject reuse and collision tests. Apple and cross-provider recovery evidence. |
| FR-037 Compatible Android and iOS video uploads | Uploads & Storage | MP4/MOV checks and synthetic MP4 coverage. Representative device recordings and deployed provider acceptance. |
| FR-039 PPT and PPTX uploads | Uploads & Storage | Container and metadata validators. Representative file fixtures and deployed acceptance. |
| FR-041 Malware rejection | Uploads & Storage | Fixture fail-closed tests, local ClamAV EICAR rejection and R2 Run-002 scanner outage and recovery. Target limits and fail-closed checks remain open. |
| FR-043 No per-channel storage quota | Uploads & Storage | Per-file limits and multipart tests. Verify aggregate behavior in the deployed provider environment. |
| FR-044 Logical channel folders over central storage | Uploads & Storage | B7 authorized channel library and R2 Run-002 private storage evidence. Flutter folder presentation and deployment acceptance remain open. |
| FR-060 In-app video playback | Library & Media Access | Loopback video access and live R2 byte ranges on a PDF fixture. Flutter playback and target video acceptance remain open. |
| FR-063 Expired playback renewal | Library & Media Access | Grant renewal enforces current access, and loopback simulates expiry. Flutter renewal and resume acceptance. |
| FR-064 In-app PDF preview | Library & Media Access | Original PDF grant exercised. Flutter rendering and live file acceptance. |
| FR-065 PowerPoint preview or explanation | Library & Media Access | Original-file fallback exists. Flutter viewer compatibility and unavailable messaging. |
| FR-066 Safe unsupported and unavailable messaging | Library & Media Access | API capability and safe denial/error tests. Flutter presentation acceptance. |
| FR-162 Presentation preview and external alternative | Library & Media Access | Explicit original-file fallback. Verify the Flutter compatibility attempt and external open or download behavior. |
| FR-164 Authorized offline downloads | Library & Media Access | Private grant and live R2 fixture download passed. Flutter offline retention and access remain open. |
| FR-073 Trash physical removal deadline | File Management & Trash | Restore cutoff, retryable cleanup and explicit live R2 Trash deletion passed. Verify scheduled expiry, throughput and recovery at rollout. |

B12-B supplies accepted Flutter Android Google-first authentication evidence on the disposable target. Release acceptance still requires target signing and refresh keys, separate live new-device OTP evidence, remaining product integration and authorized live push. Google Drive Resources (FR-090–100 and FR-150–151) remain post-MVP. [B12 handoff](b12-flutter-integration.md)
