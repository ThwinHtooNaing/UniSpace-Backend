# UniSpace Backend Presentation

University Computer Science project | Java, Spring Boot and MySQL

Use sections 1–16 as the main deck. Use the source cards and full route index as speaker notes or backup slides. Line numbers refer to the inspected working tree, including local changes and untracked implementation files.

## 1. Backend overview and objectives

- UniSpace is a university mobile application for verified students and staff. The backend handles identity, channel membership, protected file sharing and notifications through a REST API.
- University-email verification and device proof control who can start a full session. Current roles and memberships control what that session can do.
- MySQL stores accounts, permissions and workflow state. Private object storage carries file bytes. Background workers handle scanning, cleanup and delivery.
- The approved scope contains 167 functional requirements, with 150 MVP and 17 post-MVP. [Functional requirements](docs/requirements/UniSpace_Functional_Requirements_v1_5.md) · [Requirements addendum](docs/requirements/UniSpace_Functional_Requirements_Addendum_v1_0.md) · [User flows v1.0](docs/requirements/UniSpace_User_Flows_and_User_Journeys_v1_0.md) · [User flows addendum v1.1](docs/requirements/UniSpace_User_Flows_and_User_Journeys_Addendum_v1_1_FINAL.md)

## 2. Technology stack and responsibilities

| Technology | Responsibility |
| --- | --- |
| Java 21, Spring Boot 4.2.0, Maven Wrapper | Application, dependency management and packaging |
| Spring MVC, Jakarta validation, Spring Security resource server | HTTP routing, request checks and bearer-token security |
| MySQL 8.4, Spring JDBC, Flyway | Relational state, explicit SQL, transaction locks and versioned schema |
| Spring Data JPA starter | Build dependency. Feature persistence in this snapshot uses JDBC |
| Google OpenID Connect, Spring Mail/SMTP | Provider identity proof and university-email OTP delivery |
| AWS SDK for Java S3 client and presigner, Cloudflare R2, ClamAV | Private object transfer, temporary grants and malware scanning |
| Firebase Admin SDK | Optional Android push through Firebase Cloud Messaging |
| Docker Compose and Nginx | Container topology and staging HTTPS ingress |
| JUnit Jupiter, MockMvc and Testcontainers | Unit, HTTP and disposable-MySQL integration verification |

## 3. System architecture and request lifecycle

```mermaid
flowchart LR
  M[Flutter Android client] -->|HTTPS in staging design| N[Nginx]
  N --> S[Spring Security]
  S --> C[REST controllers]
  C --> A[Feature services]
  A --> D[(MySQL)]
  A -->|Presign transfers| R[(Private Cloudflare R2)]
  M <-->|Signed part uploads and reads| R
  A -->|Verify ID token| G[Google public keys]
  A -->|Send OTP| E[SMTP]
  D -->|Durable jobs| W[Background workers]
  W --> R
  W --> V[ClamAV]
  W --> F[Firebase Cloud Messaging]
```

1. Spring Security checks the bearer token and current session state for protected routes.
2. A controller reads and validates the request. A feature service checks policy and calls JDBC repositories inside the required transaction boundaries.
3. The controller returns JSON, an empty success response, a signed transfer grant or a structured error.
4. For asynchronous side effects, the business transaction records an outbox event. Workers can retry delivery after the request returns.

One application keeps cross-feature changes in a single transactional database while packages define the feature boundaries. [B1 architecture](docs/architecture/B1/B1_Backend_Architecture_v1.0.md)

## 4. Project directory and package structure

| Path | Contents |
| --- | --- |
| `src/main/java/com/unispace/` | Application entry point and eight feature/shared packages |
| `identity/`, `administration/`, `channel/` | Authentication and profile, institutional and role management, channel membership |
| `uploads/`, `filemanagement/`, `notification/` | Transfer workflow, library/media/Trash, inbox and push |
| `audit/`, `infrastructure/` | Audit persistence, security, SMTP and outbox infrastructure |
| `src/main/resources/` | Runtime profiles and Flyway SQL in `db/migration/` |
| `src/test/` | Test sources and Testcontainers profile |
| `docs/` | Approved requirements, architecture, review API and milestone evidence |
| `deploy/oci-staging/`, `scripts/`, `tools/` | Staging and restore bundle, acceptance scripts and standalone Android harness |
| `.run/`, `.idea/` | Shared and local IntelliJ run definitions |

Packages use `api` for controllers, `application` for use cases, `persistence` for JDBC and `infrastructure` for suitable external adapters.

## 5. Implemented feature inventory

| Module | REST operations | Implemented scope and recorded evidence |
| --- | ---: | --- |
| Identity and current user | 16 | Google exchange/linking, profile and onboarding, university OTP, device proof, refresh and sign-out. B3/B9/B11 automated evidence and scoped B12-B live Android integration |
| Administration | 10 | User directory, role changes and requests, institutional policy. B4 automated coverage and B11 signed operator bootstrap on disposable infrastructure |
| Channels and membership | 15 | Channel creation/discovery, roster and request workflows, switching, succession, removal and Admin management. B5 verified all 15 operations. B12-C exercised six occupied-channel Android scenarios |
| Uploads | 7 | Seven operations for resumable multipart transfer and publication. B6 verified all seven. B10 exercised private R2 and ClamAV in isolated acceptance |
| Files, media and Trash | 13 | Thirteen operations for protected reads, media progress, metadata changes and deletion. B7 verified all 13. B12-D added scoped Android transfer and Trash evidence |
| Notifications | 11 | Seven original inbox/preference operations, one destination lookup and three push-endpoint operations. B8/B11 automated evidence with a controlled push gateway |

The B3-I09 checkpoint in `AGENTS.md` predates the additional modules in this working tree. The current MVP tracker records **136 implemented or better**, **119 tested or integrated**, and **10 integrated**, each out of 150. These are requirement statuses. The API count measures controller operations. [Milestone evidence and requirement ledger](docs/development/backend-progress.md)

## 6. REST API endpoints by module

All paths in the full route index use the `/api/v1` prefix. Each method and path combination is one operation. The full index gives the source controller and mapping line for every operation.

- **Identity** covers challenge and exchange, enrollment steps, session lifecycle, profile, authorization and provider linking.
- **Administration and channels** cover institutional rules, managing users and roles, and channel and membership workflows.
- **Uploads, files and notifications** cover multipart transfer, library and Trash management, inbox and device push registration.
- The **72 application operations** come from controller annotations. The OpenAPI blueprint is review-only. Spring's framework-generated methods and Actuator are outside the application count. [OpenAPI review blueprint](docs/api/UniSpace_Backend_OpenAPI_3_1_REVIEW.yaml)

## 7. MySQL database structure

**29 application tables** across **7 Flyway migrations**. Flyway's own schema history is outside this count.

| Version and source | New application tables | Changes or tables |
| --- | ---: | --- |
| [V1](src/main/resources/db/migration/V1__initial_schema.sql) | 18 | [users:L4](src/main/resources/db/migration/V1__initial_schema.sql#L4), [provider_identities:L23](src/main/resources/db/migration/V1__initial_schema.sql#L23), [trusted_devices:L35](src/main/resources/db/migration/V1__initial_schema.sql#L35), [auth_sessions:L48](src/main/resources/db/migration/V1__initial_schema.sql#L48), [email_challenges:L64](src/main/resources/db/migration/V1__initial_schema.sql#L64), [institutional_policies:L82](src/main/resources/db/migration/V1__initial_schema.sql#L82), [role_requests:L93](src/main/resources/db/migration/V1__initial_schema.sql#L93), [channels:L109](src/main/resources/db/migration/V1__initial_schema.sql#L109), [channel_memberships:L124](src/main/resources/db/migration/V1__initial_schema.sql#L124), [membership_requests:L139](src/main/resources/db/migration/V1__initial_schema.sql#L139), [files:L170](src/main/resources/db/migration/V1__initial_schema.sql#L170), [upload_sessions:L202](src/main/resources/db/migration/V1__initial_schema.sql#L202), [upload_parts:L224](src/main/resources/db/migration/V1__initial_schema.sql#L224), [video_progress:L236](src/main/resources/db/migration/V1__initial_schema.sql#L236), [notifications:L247](src/main/resources/db/migration/V1__initial_schema.sql#L247), [notification_preferences:L265](src/main/resources/db/migration/V1__initial_schema.sql#L265), [audit_events:L274](src/main/resources/db/migration/V1__initial_schema.sql#L274), [outbox_events:L291](src/main/resources/db/migration/V1__initial_schema.sql#L291) |
| [V2](src/main/resources/db/migration/V2__authentication_security.sql) | 5 | [provider_auth_challenges:L23](src/main/resources/db/migration/V2__authentication_security.sql#L23), [auth_flows:L55](src/main/resources/db/migration/V2__authentication_security.sql#L55), [device_enrollments:L79](src/main/resources/db/migration/V2__authentication_security.sql#L79), [device_signature_challenges:L105](src/main/resources/db/migration/V2__authentication_security.sql#L105), [consumed_refresh_tokens:L138](src/main/resources/db/migration/V2__authentication_security.sql#L138) |
| [V3](src/main/resources/db/migration/V3__administration_role_management.sql) | 1 | [administration_guard:L15](src/main/resources/db/migration/V3__administration_role_management.sql#L15) |
| [V4](src/main/resources/db/migration/V4__membership_switch_successor.sql) | 0 | Adds the membership-switch successor reference. |
| [V5](src/main/resources/db/migration/V5__upload_workflow.sql) | 0 | Extends the managed upload workflow. |
| [V6](src/main/resources/db/migration/V6__extend_multipart_upload_id.sql) | 0 | Extends multipart ID storage. |
| [V7](src/main/resources/db/migration/V7__security_and_push.sql) | 5 | [public_challenge_buckets:L1](src/main/resources/db/migration/V7__security_and_push.sql#L1), [operator_receipts:L8](src/main/resources/db/migration/V7__security_and_push.sql#L8), [device_push_endpoints:L37](src/main/resources/db/migration/V7__security_and_push.sql#L37), [push_token_owners:L48](src/main/resources/db/migration/V7__security_and_push.sql#L48), [push_endpoint_challenges:L55](src/main/resources/db/migration/V7__security_and_push.sql#L55) |

```mermaid
erDiagram
  USERS ||--o{ PROVIDER_IDENTITIES : owns
  USERS ||--o{ TRUSTED_DEVICES : enrolls
  TRUSTED_DEVICES ||--o{ AUTH_SESSIONS : binds
  AUTH_SESSIONS ||--o{ CONSUMED_REFRESH_TOKENS : tracks
  USERS ||--o{ CHANNEL_MEMBERSHIPS : joins
  CHANNELS ||--o{ CHANNEL_MEMBERSHIPS : contains
  USERS ||--o{ MEMBERSHIP_REQUESTS : submits
  CHANNELS o|--o{ FILES : current_location
  FILES ||--o{ UPLOAD_SESSIONS : records
  UPLOAD_SESSIONS ||--o{ UPLOAD_PARTS : contains
  USERS ||--o{ NOTIFICATIONS : receives
  TRUSTED_DEVICES ||--o| DEVICE_PUSH_ENDPOINTS : registers
```

Composite foreign keys tie sessions to devices belonging to the same user and tie an owner to membership in that same channel. Unique constraints prevent duplicate provider subjects and inbox event delivery. Channel capacity and cross-row transitions are also checked under transactional locks. [B2 database architecture](docs/architecture/B2/B2_Database_Architecture_v1.0.md)

## 8. Google sign-in, email OTP and JWT authentication

- **Google identity.** The client requests a nonce challenge and obtains a Google ID token. The backend verifies its signature and claims, then binds the signed nonce and provider subject to a one-time exchange. A new Google identity enters provisional onboarding. Explicit Google linking uses a challenge bound to a current session.
- **University OTP.** A restricted flow token permits profile and university-email steps. The backend checks institutional rules, emails an OTP, stores a keyed digest and verifies it under a lock. The code lasts 10 minutes, resend waits 60 seconds and five failed attempts invalidate the code.
- **Trusted device.** Registration enrolls a P-256 public key and challenge proof. An unfamiliar device can require a separate OTP. A valid single-use signature challenge starts a device-bound session. The private key stays with the client. A recognized trusted device can prove possession on return without repeating registration.
- **Session tokens.** UniSpace signs JWTs with RS256 and a configured 3072-bit key. Access JWTs last 20 minutes and restricted flow JWTs last 15 minutes, with separate audiences and purposes. Opaque refresh credentials rotate with a 30-day sliding inactivity window. Recognized consumed-token reuse revokes its session family. Current-device sign-out revokes the family, device trust and its push endpoint. The current controller accepts one sign-out credential and rejects a request that supplies both.

```mermaid
sequenceDiagram
  participant M as Mobile app
  participant A as UniSpace API
  participant G as Google
  participant E as University mailbox
  M->>A: Request sign-in challenge
  A-->>M: Challenge ID and nonce
  M->>G: Sign in with nonce
  G-->>M: Signed ID token
  M->>A: Exchange challenge and ID token
  A-->>M: Restricted flow and next action
  M->>A: Save profile and request university OTP
  A->>E: Deliver code through SMTP
  M->>A: Verify OTP, enroll key and sign challenge
  A-->>M: Access JWT and opaque refresh credential
  M->>A: Refresh session
  A-->>M: Rotated token pair
```

[Device proof byte format and test vector](docs/architecture/B3/Device_Possession_Protocol_v1.md)

## 9. Role-based authorization and administration

- The backend supports `STUDENT`, `SUB_MANAGEMENT`, `MANAGEMENT` and `ADMIN`. The authenticated request uses the current role from the database. Services also check ownership, membership and operation-specific authority.
- Admins can browse users, assign roles, decide Student role requests and revise Student ID and email-domain rules. Expected versions detect stale changes. Guarded writes protect last-Admin continuity and enforce eligibility.
- An operator command handles initial policy and first-Admin provisioning using a signed, target-bound approval and durable receipt. Initial bootstrap has disposable verification. Target operation requires an approved identity and environment.

## 10. Channel and membership management

- Students can create channels, discover available channels, request a join or switch, cancel pending requests and leave. Member rosters are visible to members and current Admins.
- An owner reviews an occupied channel. An Admin reviews an empty-channel request. Admission and any ownership transfer share one transaction. The maximum is six members and one current membership per student.
- Admin operations cover listing, rename, eligible deletion and exceptional owner removal. Channel deletion checks file and restore references and preserves request history.

## 11. File uploads, private Cloudflare R2 and ClamAV

1. A permitted uploader creates an intent. The server validates metadata and creates resumable multipart state. The client requests signed part URLs and uploads bytes directly to private R2.
2. The client requests completion. A worker reconciles confirmed parts, checks expected size, format and object identity, then streams the object through ClamAV. Publication requires current authorization and a successful content check. Failed and cancelled transfers have recovery or cleanup paths.
3. The file library supports metadata/detail, preview capability, private view and download grants, video progress, rename, move, Trash, restore and permanent deletion. Read grants last two minutes. Remote deletion is reconciled before finalizing the local state.
4. Direct transfers reduce traffic through the application. Separating upload from publication keeps unverified files out of the library. Live R2/ClamAV evidence is scoped to isolated acceptance.

The transfer plan uses 8 MiB parts. The source caps PDF at 100 MB, PPT/PPTX at 200 MB and MP4/MOV at 1 GB in decimal units. [File rules](src/main/java/com/unispace/uploads/application/UploadRules.java#L16-L37)

```mermaid
sequenceDiagram
  participant M as Mobile app
  participant A as API and worker
  participant R as Private R2
  participant C as ClamAV
  M->>A: Create upload and authorize part
  A-->>M: Signed URL and headers
  M->>R: PUT part
  M->>A: Request completion
  A-->>M: Workflow state
  A->>R: Reconcile parts and read completed object
  A->>C: Stream bytes for scanning
  C-->>A: Verdict
  A->>A: Recheck permission and publish if verified
  M->>A: Poll upload or list files
  A-->>M: Current status or published metadata
```

## 12. Notifications and Firebase Cloud Messaging

- Role, channel and file changes queue durable events. The worker resolves current recipients, writes an idempotent inbox item and can enqueue a push job. Clients can list items, check the unread badge, mark read, delete, update category preferences and resolve destinations.
- A trusted device proves possession to register a push token. The backend encrypts the token and checks endpoint revision, account/session eligibility, category preference and target access before sending.
- Firebase sends a generic Android message with an opaque inbox reference. The app resolves that reference through the API, which checks current access. Provider retries and invalid-token cleanup are covered with a fake gateway. Live device delivery remains open.

## 13. Security, validation and error handling

- Distinct token kinds, authoritative session/device checks and per-operation rules keep credentials within their intended scope. Privileged writes recheck authority under locks.
- Services validate student identity fields, request IDs, versions, file names, sizes and formats. Shared MySQL challenge buckets limit Google challenge issuance by source and globally.
- Controller handlers and the security error handler use structured error codes and HTTP status. Common cases include 400 for invalid input, 401 for missing or invalid authentication, 403 for denied access, 409 for conflict, 429 for throttling and 503 for unavailable dependencies.
- Audit rows capture typed actions and outcomes. Authentication audit has a 365-day UTC retention window. The inbox uses 90 days. Retention polling handles background cleanup.

## 14. Docker, Nginx and Oracle Cloud staging

| Environment | Existing configuration and evidence |
| --- | --- |
| Local | IntelliJ `local` loads `.env.local`. The local database endpoint is `localhost:3308` |
| Docker | IntelliJ Compose uses `.env.docker`. The application reaches MySQL at `mysql:3306` on the Compose network |
| Test | IntelliJ enables the `test` profile and opt-in MySQL tests. Testcontainers supplies dynamic ports |
| Production | IntelliJ uses `prod` with external configuration. The deployment supplies the database endpoint |
| B10 isolated development | Separate Compose configuration for disposable MySQL and optional ClamAV, plus the `lan-dev` HTTPS profile |
| Oracle Cloud Infrastructure staging | The bundle uses host Nginx with TLS and loopback proxying, a non-root app container, private database/scanner networks, MySQL TLS hostname checks, a separate Flyway migrator and an isolated restore project |

The staging release record documents a local build and topology rehearsal, seven validated migrations, ClamAV checks and encrypted backup/restore. OCI host deployment, public DNS/TLS, provider activation and off-host backup transfer require target evidence. [Local database guide](docs/development/database.md) · [OCI plan](docs/development/oci-staging-deployment.md) · [Local staging rehearsal](deploy/oci-staging/RELEASE.md)

## 15. Automated testing and verified results

| Recorded checkpoint | Executed | Passed | Failed | Errors | Skipped |
| --- | ---: | ---: | ---: | ---: | ---: |
| B3-I09 authentication and database regression | 118 | 118 | 0 | 0 | 0 |
| B5 channels final regression | 264 | 264 | 0 | 0 | 0 |
| B6 upload regression | 318 | 318 | 0 | 0 | 0 |
| B7 files and Trash regression | 334 | 334 | 0 | 0 | 0 |
| B8 inbox and retention regression | 347 | 347 | 0 | 0 | 0 |
| B9 profile and Google linking regression | 355 | 355 | 0 | 0 | 0 |
| B10 Google audit regression | 383 | 383 | 0 | 0 | 0 |
| B11 consolidated run, November 28 | 391 | 389 | 2 | 0 | 0 |
| B11 focused rerun of the two corrected assertions | 2 | 2 | 0 | 0 | 0 |
| B12-D focused file/upload evidence | 17 | 17 | 0 | 0 | 0 |
| November 29 focused Surefire reports (8 suites) | 84 | 84 | 0 | 0 | 0 |

B11 has passing evidence for 391 distinct cases across two runs. A clean consolidated run on the current working tree remains a release item. The cached Surefire directory contains reports from multiple runs and includes overwritten suite reports. This documentation inspection ran zero tests.

Unit tests check token and file rules. MockMvc and disposable MySQL test security filters, foreign keys, rollback, state transitions and concurrency. Live acceptance uses separate provider/device fixtures and scopes. [B3 evidence](docs/architecture/B3/B3-I09_Authentication_Verification.md) · [Backend progress and test evidence](docs/development/backend-progress.md) · [B10 isolated acceptance](docs/development/b10-lan-development.md)

## 16. Current limitations and future improvements

- Complete iOS and physical Android acceptance. Finish Apple sign-in and full Google/Apple linking under FR-003 and FR-167. Both linking HTTP methods exist, with Google as the implemented linking provider.
- Finish integrated Android channel, Admin, upload cancellation, PPTX, grant expiry/resume and notification journeys. Verify live new-device OTP and live FCM on designated targets.
- Approve final API contracts and complete authorized OCI deployment, persistent migration, signing and provider provisioning, external HTTPS and off-host backup acceptance.
- Complete the outstanding native/offline media and product integration requirements. Google Drive Resources remain post-MVP. [B12-F backlog](docs/development/backend-progress.md#b12-f-integrated-acceptance-backlog) · [Flutter integration handoff](docs/development/b12-flutter-integration.md)

## Full REST route index

Paths below are relative to `/api/v1`. Mapping links point to the local Java source.

### Identity and current user (16)

| Method | Path | Source mapping |
| --- | --- | --- |
| GET | `/me/authorization` | [CurrentAuthorizationController.java:L18](src/main/java/com/unispace/identity/api/CurrentAuthorizationController.java#L18) |
| GET | `/me/profile` | [CurrentProfileController.java:L34](src/main/java/com/unispace/identity/api/CurrentProfileController.java#L34) |
| GET | `/me/linked-providers` | [CurrentProfileController.java:L40](src/main/java/com/unispace/identity/api/CurrentProfileController.java#L40) |
| POST | `/auth/device-challenges` | [DeviceAuthenticationController.java:L50](src/main/java/com/unispace/identity/api/DeviceAuthenticationController.java#L50) |
| POST | `/auth/device-challenges/{id}/verify-otp` | [DeviceAuthenticationController.java:L57](src/main/java/com/unispace/identity/api/DeviceAuthenticationController.java#L57) |
| POST | `/auth/device-challenges/{id}/register-key` | [DeviceAuthenticationController.java:L65](src/main/java/com/unispace/identity/api/DeviceAuthenticationController.java#L65) |
| POST | `/auth/device-challenges/{id}/verify-proof` | [DeviceAuthenticationController.java:L82](src/main/java/com/unispace/identity/api/DeviceAuthenticationController.java#L82) |
| POST | `/auth/challenges` | [GoogleAuthenticationController.java:L51](src/main/java/com/unispace/identity/api/GoogleAuthenticationController.java#L51) |
| POST | `/auth/provider-exchange` | [GoogleAuthenticationController.java:L73](src/main/java/com/unispace/identity/api/GoogleAuthenticationController.java#L73) |
| POST | `/me/linked-providers` | [GoogleAuthenticationController.java:L82](src/main/java/com/unispace/identity/api/GoogleAuthenticationController.java#L82) |
| GET | `/me/onboarding` | [OnboardingController.java:L64](src/main/java/com/unispace/identity/api/OnboardingController.java#L64) |
| PUT | `/me/onboarding/profile` | [OnboardingController.java:L69](src/main/java/com/unispace/identity/api/OnboardingController.java#L69) |
| POST | `/me/university-email/challenges` | [OnboardingController.java:L77](src/main/java/com/unispace/identity/api/OnboardingController.java#L77) |
| POST | `/me/university-email/verify` | [OnboardingController.java:L83](src/main/java/com/unispace/identity/api/OnboardingController.java#L83) |
| POST | `/auth/refresh` | [SessionLifecycleController.java:L44](src/main/java/com/unispace/identity/api/SessionLifecycleController.java#L44) |
| POST | `/auth/sign-out` | [SessionLifecycleController.java:L53](src/main/java/com/unispace/identity/api/SessionLifecycleController.java#L53) |

### Administration (10)

| Method | Path | Source mapping |
| --- | --- | --- |
| GET | `/admin/users` | [AdminUsersController.java:L51](src/main/java/com/unispace/administration/api/AdminUsersController.java#L51) |
| GET | `/admin/users/{userId}` | [AdminUsersController.java:L57](src/main/java/com/unispace/administration/api/AdminUsersController.java#L57) |
| PUT | `/admin/users/{userId}/role` | [AdminUsersController.java:L64](src/main/java/com/unispace/administration/api/AdminUsersController.java#L64) |
| GET | `/admin/institutional-policy` | [InstitutionalPolicyController.java:L49](src/main/java/com/unispace/administration/api/InstitutionalPolicyController.java#L49) |
| PUT | `/admin/institutional-policy` | [InstitutionalPolicyController.java:L54](src/main/java/com/unispace/administration/api/InstitutionalPolicyController.java#L54) |
| POST | `/me/role-requests` | [RoleRequestsController.java:L66](src/main/java/com/unispace/administration/api/RoleRequestsController.java#L66) |
| GET | `/me/role-requests` | [RoleRequestsController.java:L79](src/main/java/com/unispace/administration/api/RoleRequestsController.java#L79) |
| GET | `/admin/role-requests` | [RoleRequestsController.java:L87](src/main/java/com/unispace/administration/api/RoleRequestsController.java#L87) |
| GET | `/admin/role-requests/{requestId}` | [RoleRequestsController.java:L95](src/main/java/com/unispace/administration/api/RoleRequestsController.java#L95) |
| POST | `/admin/role-requests/{requestId}/decision` | [RoleRequestsController.java:L102](src/main/java/com/unispace/administration/api/RoleRequestsController.java#L102) |

### Channels and membership (15)

| Method | Path | Source mapping |
| --- | --- | --- |
| POST | `/channels` | [ChannelsController.java:L76](src/main/java/com/unispace/channel/api/ChannelsController.java#L76) |
| GET | `/channels` | [ChannelsController.java:L82](src/main/java/com/unispace/channel/api/ChannelsController.java#L82) |
| GET | `/channels/{channelId}` | [ChannelsController.java:L90](src/main/java/com/unispace/channel/api/ChannelsController.java#L90) |
| GET | `/channels/{channelId}/members` | [ChannelsController.java:L95](src/main/java/com/unispace/channel/api/ChannelsController.java#L95) |
| POST | `/channels/{channelId}/membership-requests` | [ChannelsController.java:L102](src/main/java/com/unispace/channel/api/ChannelsController.java#L102) |
| GET | `/me/membership-requests` | [ChannelsController.java:L118](src/main/java/com/unispace/channel/api/ChannelsController.java#L118) |
| DELETE | `/me/membership-requests/{requestId}` | [ChannelsController.java:L126](src/main/java/com/unispace/channel/api/ChannelsController.java#L126) |
| GET | `/channels/{channelId}/membership-requests` | [ChannelsController.java:L132](src/main/java/com/unispace/channel/api/ChannelsController.java#L132) |
| POST | `/channels/{channelId}/membership-requests/{requestId}/decision` | [ChannelsController.java:L141](src/main/java/com/unispace/channel/api/ChannelsController.java#L141) |
| POST | `/me/channel-membership/leave` | [ChannelsController.java:L154](src/main/java/com/unispace/channel/api/ChannelsController.java#L154) |
| POST | `/channels/{channelId}/members/{userId}/removal` | [ChannelsController.java:L161](src/main/java/com/unispace/channel/api/ChannelsController.java#L161) |
| GET | `/admin/channels` | [ChannelsController.java:L169](src/main/java/com/unispace/channel/api/ChannelsController.java#L169) |
| PATCH | `/admin/channels/{channelId}` | [ChannelsController.java:L177](src/main/java/com/unispace/channel/api/ChannelsController.java#L177) |
| DELETE | `/admin/channels/{channelId}` | [ChannelsController.java:L186](src/main/java/com/unispace/channel/api/ChannelsController.java#L186) |
| POST | `/admin/channels/{channelId}/owner-removal` | [ChannelsController.java:L196](src/main/java/com/unispace/channel/api/ChannelsController.java#L196) |

### Uploads (7)

| Method | Path | Source mapping |
| --- | --- | --- |
| POST | `/channels/{channelId}/uploads` | [UploadsController.java:L39](src/main/java/com/unispace/uploads/api/UploadsController.java#L39) |
| GET | `/uploads/{uploadId}` | [UploadsController.java:L60](src/main/java/com/unispace/uploads/api/UploadsController.java#L60) |
| POST | `/uploads/{uploadId}/parts/{partNumber}/authorization` | [UploadsController.java:L67](src/main/java/com/unispace/uploads/api/UploadsController.java#L67) |
| POST | `/uploads/{uploadId}/complete` | [UploadsController.java:L75](src/main/java/com/unispace/uploads/api/UploadsController.java#L75) |
| POST | `/uploads/{uploadId}/cancel` | [UploadsController.java:L86](src/main/java/com/unispace/uploads/api/UploadsController.java#L86) |
| POST | `/uploads/{uploadId}/retry` | [UploadsController.java:L93](src/main/java/com/unispace/uploads/api/UploadsController.java#L93) |
| GET | `/me/uploads` | [UploadsController.java:L100](src/main/java/com/unispace/uploads/api/UploadsController.java#L100) |

### Files, media and Trash (13)

| Method | Path | Source mapping |
| --- | --- | --- |
| GET | `/channels/{channelId}/files` | [FilesController.java:L35](src/main/java/com/unispace/filemanagement/api/FilesController.java#L35) |
| GET | `/files/{fileId}` | [FilesController.java:L56](src/main/java/com/unispace/filemanagement/api/FilesController.java#L56) |
| POST | `/files/{fileId}/view-grants` | [FilesController.java:L61](src/main/java/com/unispace/filemanagement/api/FilesController.java#L61) |
| POST | `/files/{fileId}/download-grants` | [FilesController.java:L68](src/main/java/com/unispace/filemanagement/api/FilesController.java#L68) |
| GET | `/files/{fileId}/preview` | [FilesController.java:L75](src/main/java/com/unispace/filemanagement/api/FilesController.java#L75) |
| GET | `/files/{fileId}/video-progress` | [FilesController.java:L80](src/main/java/com/unispace/filemanagement/api/FilesController.java#L80) |
| PUT | `/files/{fileId}/video-progress` | [FilesController.java:L85](src/main/java/com/unispace/filemanagement/api/FilesController.java#L85) |
| PATCH | `/files/{fileId}/name` | [FilesController.java:L97](src/main/java/com/unispace/filemanagement/api/FilesController.java#L97) |
| POST | `/files/{fileId}/move` | [FilesController.java:L104](src/main/java/com/unispace/filemanagement/api/FilesController.java#L104) |
| POST | `/files/{fileId}/trash` | [FilesController.java:L111](src/main/java/com/unispace/filemanagement/api/FilesController.java#L111) |
| GET | `/channels/{channelId}/trash` | [FilesController.java:L118](src/main/java/com/unispace/filemanagement/api/FilesController.java#L118) |
| POST | `/files/{fileId}/restore` | [FilesController.java:L125](src/main/java/com/unispace/filemanagement/api/FilesController.java#L125) |
| DELETE | `/files/{fileId}` | [FilesController.java:L132](src/main/java/com/unispace/filemanagement/api/FilesController.java#L132) |

### Notifications and device push (11)

| Method | Path | Source mapping |
| --- | --- | --- |
| GET | `/me/notifications` | [NotificationsController.java:L64](src/main/java/com/unispace/notification/api/NotificationsController.java#L64) |
| GET | `/me/notifications/unread-count` | [NotificationsController.java:L73](src/main/java/com/unispace/notification/api/NotificationsController.java#L73) |
| GET | `/me/notifications/{notificationId}/destination` | [NotificationsController.java:L80](src/main/java/com/unispace/notification/api/NotificationsController.java#L80) |
| PATCH | `/me/notifications/{notificationId}` | [NotificationsController.java:L87](src/main/java/com/unispace/notification/api/NotificationsController.java#L87) |
| POST | `/me/notifications/mark-all-read` | [NotificationsController.java:L95](src/main/java/com/unispace/notification/api/NotificationsController.java#L95) |
| DELETE | `/me/notifications/{notificationId}` | [NotificationsController.java:L102](src/main/java/com/unispace/notification/api/NotificationsController.java#L102) |
| GET | `/me/notification-preferences` | [NotificationsController.java:L110](src/main/java/com/unispace/notification/api/NotificationsController.java#L110) |
| PUT | `/me/notification-preferences/{category}` | [NotificationsController.java:L117](src/main/java/com/unispace/notification/api/NotificationsController.java#L117) |
| POST | `/me/push-endpoint/challenge` | [PushEndpointsController.java:L37](src/main/java/com/unispace/notification/api/PushEndpointsController.java#L37) |
| PUT | `/me/push-endpoint` | [PushEndpointsController.java:L46](src/main/java/com/unispace/notification/api/PushEndpointsController.java#L46) |
| DELETE | `/me/push-endpoint` | [PushEndpointsController.java:L57](src/main/java/com/unispace/notification/api/PushEndpointsController.java#L57) |

## Source cards for the technical slides

Each card gives a verbatim source excerpt. The line guide maps each statement and its continuation or closing lines to its purpose.

### Google sign-in

GoogleAuthenticationController sends the challenge ID and ID token to exchange. The response contains the allowed next authentication step. Nonce-bound exchange and a provider-subject unique key give safe first sign-in and retry behavior.

Source [src/main/java/com/unispace/identity/application/GoogleSignInService.java:L100-L108](src/main/java/com/unispace/identity/application/GoogleSignInService.java#L100-L108)

```java
    public FlowResponse exchange(String challengeId, String idToken) {
        var challenge = store.findSignInChallenge(digest(challengeId)).orElseThrow(GoogleSignInService::invalidChallenge);
        return audit.captureProvider(null, challenge.id(), () -> {
            var proof = verify(challenge, idToken);
            byte[] nonceDigest = digest(proof.nonce());
            // A competing first sign-in may win the provider-subject unique key. Retry only after rollback.
            return retryTransaction(() -> transaction.execute(status -> finishExchange(challenge, proof, nonceDigest)));
        });
    }
```

| Source line | Explanation |
| --- | --- |
| 100 | Accept the exchange inputs. |
| 101 | Find the existing challenge using a digest. |
| 102 | Wrap the provider decision in typed audit capture. |
| 103 | Verify the provider proof. |
| 104 | Digest the signed nonce. |
| 105 | Explain the concurrent first-sign-in case. |
| 106 | Finish exchange in a retryable transaction. |
| 107?108 | Close the audit callback and method. |

### Google provider linking

POST linked-providers requires an existing access session and Google proof, then returns linked-provider status. Binding the challenge to the same session forces explicit consent and avoids email-based account merging.

Source [src/main/java/com/unispace/identity/application/GoogleSignInService.java:L110-L121](src/main/java/com/unispace/identity/application/GoogleSignInService.java#L110-L121)

```java
    public LinkedProviders link(AccessSession session, String challengeId, String idToken) {
        if (session == null) throw new Rejected(Failure.ACCESS_DENIED);
        byte[] challengeDigest = digest(challengeId);
        var challenge = store.findLinkChallenge(challengeDigest, session.userId(), session.sessionId())
                .orElseThrow(GoogleSignInService::invalidChallenge);
        return audit.captureProvider(session.userId(), challenge.id(), () -> {
            // Provider verification may consult JWKs. Run it before taking any database locks.
            var proof = verify(challenge, idToken);
            var result = retryTransaction(() -> linkTransaction.execute(status -> finishLink(session, challengeDigest, proof)));
            return result.orElseThrow(() -> new Rejected(Failure.PROVIDER_LINK_CONFLICT));
        });
    }
```

| Source line | Explanation |
| --- | --- |
| 110?111 | Accept the link inputs and require a session. |
| 112 | Digest the challenge ID. |
| 113?114 | Find the challenge bound to this user and session. |
| 115 | Begin audit capture. |
| 116?117 | Verify the provider proof before database locks. |
| 118 | Run the linking transaction with retry support. |
| 119 | Return the link result or report conflict. |
| 120?121 | Close the callback and method. |

### Current profile

CurrentProfileController returns the caller's own registered details, role, membership and provider statuses. A current server-side projection makes membership and role changes visible on the next read.

Source [src/main/java/com/unispace/identity/application/CurrentProfileService.java:L40-L52](src/main/java/com/unispace/identity/application/CurrentProfileService.java#L40-L52)

```java
    public Profile get(AccessSession session) {
        var role = currentRole(session);
        var user = session.userId();
        var details = profiles.details(user).orElseThrow(ProfileUnavailable::new);
        if (missing(details.firstName()) || missing(details.lastName()) || missing(details.studentId())
                || missing(details.universityEmail())) throw new ProfileUnavailable();
        var current = channels.currentMembership(user).map(channel ->
                new Membership(channel.channelId().toString(), channel.channelName(), channel.owner())).orElse(null);
        var providers = linkedProviders(user);
        if (providers.providers().stream().noneMatch(ProviderStatus::linked)) throw new ProfileUnavailable();
        return new Profile(user.toString(), details.firstName(), details.lastName(), details.studentId(),
                details.universityEmail(), role, current, providers.providers());
    }
```

| Source line | Explanation |
| --- | --- |
| 40?42 | Take the authenticated session and resolve current role and user. |
| 43 | Read that user's details. |
| 44?45 | Reject incomplete profile data. |
| 46?47 | Project current membership and ownership if present. |
| 48?49 | Read linked providers and require one linked provider. |
| 50?52 | Build and return the client profile. |

### University email OTP

OnboardingController submits a code to verify. The service checks the stored challenge and current institutional rules, activates the account and returns the next step. A digest protects the code at rest and a fresh rules check handles policy changes.

Source [src/main/java/com/unispace/identity/application/OnboardingService.java:L130-L147](src/main/java/com/unispace/identity/application/OnboardingService.java#L130-L147)

```java
            var now = store.now();
            if (challenge.createdAt().isAfter(now) || !challenge.expiresAt().isAfter(now)) return Failure.OTP_EXPIRED;
            if (!MessageDigest.isEqual(challenge.digest(), codes.digest(key, flow, id, challenge.email(), code))) {
                int attempts = challenge.attempts() + 1;
                store.recordFailure(id, attempts, now);
                return attempts == MAX_ATTEMPTS ? Failure.OTP_ATTEMPTS_EXCEEDED : Failure.OTP_INVALID;
            }

            var rules = rules();
            var profile = store.profile(flow.userId());
            clean(profile.firstName(), 100, Failure.VALIDATION_FAILED);
            clean(profile.lastName(), 100, Failure.VALIDATION_FAILED);
            checkStudentId(profile.studentId(), rules);
            checkEmailDomain(challenge.email(), rules);
            var verifiedAt = store.now();
            if (!challenge.expiresAt().isAfter(verifiedAt)) return Failure.OTP_EXPIRED;
            try {
                store.activate(flow, id, challenge.email(), challenge.email().toLowerCase(Locale.ROOT), verifiedAt);
```

| Source line | Explanation |
| --- | --- |
| 130?131 | Read database time and reject expired or invalid timing. |
| 132 | Compare keyed digests in constant time. |
| 133?135 | Record a failed attempt and select its error. |
| 136 | End the wrong-code branch. |
| 137 | Separate failure handling from successful verification. |
| 138?139 | Read current rules and profile. |
| 140?141 | Validate first and last name. |
| 142?143 | Recheck Student ID and email domain. |
| 144?145 | Check expiration again at activation time. |
| 146?147 | Start activation and save the verified address. |

### Device proof and first session

DeviceAuthenticationController calls verifyProof. After signature verification, the transaction consumes the challenge, creates or updates trust and issues a bound session. Single-use proof limits reuse of a captured signature.

Source [src/main/java/com/unispace/identity/application/DeviceAuthenticationService.java:L213-L227](src/main/java/com/unispace/identity/application/DeviceAuthenticationService.java#L213-L227)

```java
            if (!devices.consumeProof(id)) throw new Rejected(Failure.DEVICE_CHALLENGE_INVALID_OR_EXPIRED);
            var now = email.now();
            String hash = HEX.formatHex(key.thumbprint());
            BigInteger device;
            if (enrolling) {
                try {
                    device = devices.createTrust(flow, target, hash, key.json(), now);
                } catch (DuplicateKeyException e) {
                    throw new Rejected(Failure.DEVICE_KEY_CONFLICT);
                }
            } else {
                device = target;
                devices.recordSeen(device, now);
            }
            var expires = now.plusDays(30);
```

| Source line | Explanation |
| --- | --- |
| 213 | Consume the challenge or reject it. |
| 214?215 | Read current time and encode the key thumbprint. |
| 216?217 | Choose the enrollment or returning-device branch. |
| 218?221 | Create device trust and handle a key conflict. |
| 222?223 | Close the conflict branch and begin returning-device handling. |
| 224?225 | Reuse the trusted device and update last seen. |
| 226?227 | Close the branch and compute session expiry. |

### JWT signing

Device proof and refresh call the access issuer. Google exchange issues a restricted flow token. Kind supplies the purpose, audience and binding. RS256 supports validation with a public key while the server retains signing authority.

Source [src/main/java/com/unispace/infrastructure/security/UniSpaceJwtService.java:L118-L129](src/main/java/com/unispace/infrastructure/security/UniSpaceJwtService.java#L118-L129)

```java
    private String issue(Kind kind, BigInteger userId, BigInteger bindingId, String jti) {
        requireId(userId);
        requireId(bindingId);
        long now = clock.instant().getEpochSecond();
        var header = new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(kid).type(new JOSEObjectType(kind.type)).build();
        var claims = Map.of("iss", issuer, "sub", userId.toString(), "aud", List.of(kind.audience),
                "iat", now, "nbf", now, "exp", now + kind.seconds, "jti", jti, "purpose", kind.purpose,
                kind.binding, bindingId.toString());
        var token = new JWSObject(header, new Payload(claims));
        try {
            token.sign(new RSASSASigner(signingKey));
            return token.serialize();
```

| Source line | Explanation |
| --- | --- |
| 118?120 | Accept a token kind and validate both IDs. |
| 121 | Get the issue time. |
| 122 | Set RS256, key ID and token type. |
| 123?125 | Build issuer, audience, timing, purpose and binding claims. |
| 126 | Create the signed-token object. |
| 127?128 | Enter signing and sign with the server key. |
| 129 | Serialize the compact JWT. |

### Refresh credential rotation

SessionLifecycleController calls refresh, which checks active and verification-key digests, locks the family, then issues a new token pair or rejects recognized reuse after revocation. The lock makes competing rotations observe committed state.

Source [src/main/java/com/unispace/identity/application/SessionLifecycleService.java:L105-L118](src/main/java/com/unispace/identity/application/SessionLifecycleService.java#L105-L118)

```java
        var session = store.lock(ref).orElseThrow(() -> new Rejected(Failure.REFRESH_INVALID));
        // A waiter sees any committed rotation, including one that occurred after locate().
        if (store.consumed(ref.sessionId(), digest)) {
            if (!session.revoked() && !store.revokeFamily(ref)) {
                throw new IllegalStateException("Replay revocation was not confirmed");
            }
            return new CredentialDecision(ref, null);
        }
        if (!MessageDigest.isEqual(digest, HexFormat.of().parseHex(session.currentDigest()))) {
            throw new Rejected(Failure.REFRESH_INVALID);
        }
        requireCurrent(ref, session);
        return new CredentialDecision(ref, new Authorized(ref, session, digest));
    }
```

| Source line | Explanation |
| --- | --- |
| 105 | Lock the referenced session. |
| 106 | Explain visibility after a competing rotation. |
| 107 | Look for a consumed digest. |
| 108?110 | Revoke only this family and require confirmation. |
| 111?112 | Return the replay decision and close its branch. |
| 113?115 | Reject a digest that differs from the current credential. |
| 116 | Check that session state still permits refresh. |
| 117?118 | Return the authorized rotation context. |

### Authoritative access

Spring Security runs authenticationManager before controller dispatch. Access requests load the current role. Flow requests load the current step. A signed token can identify a binding while permissions follow server state.

Source [src/main/java/com/unispace/infrastructure/security/SecurityConfiguration.java:L49-L63](src/main/java/com/unispace/infrastructure/security/SecurityConfiguration.java#L49-L63)

```java
            var verified = tokens.verify(bearer.getToken());
            List<SimpleGrantedAuthority> authorities;
            Principal principal;
            try {
                if (verified.kind() == UniSpaceJwtService.Kind.ACCESS) {
                    var role = state.accessRole(verified.userId(), verified.bindingId())
                            .orElseThrow(SecurityConfiguration::invalidBinding);
                    authorities = List.of(new SimpleGrantedAuthority("ACCESS"), new SimpleGrantedAuthority("ROLE_" + role));
                    principal = new AuthenticationStateService.AccessSession(verified.userId(), verified.bindingId());
                } else {
                    byte[] digest = UniSpaceJwtService.digest(verified.jti());
                    var step = state.flowStep(verified.userId(), verified.bindingId(), digest)
                            .orElseThrow(SecurityConfiguration::invalidBinding);
                    authorities = List.of(new SimpleGrantedAuthority("FLOW_" + step));
                    principal = new AuthenticationStateService.RegistrationFlow(verified.userId(), verified.bindingId(), digest);
```

| Source line | Explanation |
| --- | --- |
| 49 | Verify signature and token claims. |
| 50?51 | Declare authorization and principal variables. |
| 52?53 | Start the access-versus-flow branch. |
| 54?55 | Read role for the bound user and session or reject. |
| 56 | Map role to Spring authorities. |
| 57 | Build a session principal. |
| 58?59 | For a flow token, digest its token ID. |
| 60?61 | Load the bound workflow step or reject. |
| 62?63 | Build flow authority and principal. |

### Admin role assignment

AdminUsersController validates the role change and expected version, then calls change. The shared guard, current Admin checks and audit/outbox writes preserve last-Admin and notification integrity.

Source [src/main/java/com/unispace/administration/application/RoleManagementService.java:L65-L73](src/main/java/com/unispace/administration/application/RoleManagementService.java#L65-L73)

```java
    public Result change(AccessSession session, BigInteger targetId, Role role, BigInteger expectedVersion) {
        return withGuard(session, () -> {
            var target = lockAuthorizedTarget(session, targetId);
            UUID changeId = UUID.randomUUID();
            var result = assign(target, role, expectedVersion, changeId);
            if (result.changed()) notices.enqueue(changeId, new Notice(Kind.ROLE_CHANGED, targetId, targetId));
            return result;
        });
    }
```

| Source line | Explanation |
| --- | --- |
| 65?66 | Accept target, role and revision and enter the guarded transaction. |
| 67 | Lock and authorize the affected user. |
| 68 | Create one change reference. |
| 69 | Apply the validated, versioned role change. |
| 70 | Queue a notice only for a change. |
| 71?73 | Return the result and close the transaction. |

### Role-request decision

RoleRequestsController calls decide for Admin approval or rejection. The transaction locks the requester and selected request before sharing the role transition logic. This serializes competing decisions.

Source [src/main/java/com/unispace/administration/application/RoleRequestService.java:L128-L140](src/main/java/com/unispace/administration/application/RoleRequestService.java#L128-L140)

```java
    private Review decideInTransaction(AccessSession session, BigInteger requestId, Decision decision) {
        // Read only the owner before locking users. Request writers serialize on that user before touching request rows.
        BigInteger requester = requests.requesterId(requestId).orElseGet(() -> {
            roles.requireAdmin(session);
            throw new Rejected(Failure.ROLE_REQUEST_NOT_FOUND);
        });
        var target = roles.lockAuthorizedTarget(session, requester);
        var pending = requests.lockPending(requestId, requester)
                .orElseThrow(() -> new Rejected(Failure.ROLE_REQUEST_ALREADY_DECIDED));
        Role promotion = decision == Decision.APPROVE ? promotionRole(target, pending) : null;

        // Resolve this request first. Other unresolved requests still block the shared role transition.
        if (!requests.resolve(requestId, requester, target.actorId(), decision.status)) {
```

| Source line | Explanation |
| --- | --- |
| 128 | Enter the guarded decision. |
| 129 | Explain the locking order. |
| 130?133 | Find the requester or authorize and return a safe missing result. |
| 134 | Lock the requester and recheck Admin authority. |
| 135?136 | Require a still-pending request. |
| 137 | Compute promotion only on approval. |
| 138 | Separate validation from the write. |
| 139?140 | Explain and begin the conditional resolution. |

### Institutional policy

The PUT policy operation calls replace. A current Admin submits a revision, Student ID pattern and email domains. A guarded revision prevents overwriting newer rules and leaves identical updates unchanged.

Source [src/main/java/com/unispace/administration/application/InstitutionalPolicyService.java:L73-L87](src/main/java/com/unispace/administration/application/InstitutionalPolicyService.java#L73-L87)

```java
        return transaction.execute(status -> {
            // Bootstrap also takes the guard before touching the policy. B3 obtains its user lock before policy reads.
            administration.lockGuard();
            BigInteger actor = requireAdmin(principal);
            var current = policy.lockEffectivePolicy().orElseThrow(InstitutionalPolicyService::unavailable);
            if (expectedRevision == null || expectedRevision.signum() < 0 || expectedRevision.bitLength() > Long.SIZE) {
                throw new Rejected(Failure.VALIDATION_FAILED);
            }
            if (!current.revision().equals(expectedRevision)) throw new Rejected(Failure.STALE_POLICY_REVISION);

            var proposed = validate(studentIdPattern, allowedEmailDomains);
            if (current.rules().studentIdPattern().pattern().equals(proposed.studentIdPattern().pattern())
                    && current.rules().emailDomains().equals(proposed.emailDomains())) {
                return view(current);
            }
```

| Source line | Explanation |
| --- | --- |
| 73 | Begin the transaction. |
| 74?75 | Explain and take the shared guard. |
| 76 | Require a current Admin. |
| 77 | Lock the effective policy. |
| 78?80 | Require a valid unsigned revision. |
| 81 | Reject a stale revision. |
| 82 | Separate revision checks from rule comparison. |
| 83 | Validate new rules. |
| 84?87 | Return the existing policy for identical values. |

### Signed operator bootstrap

The non-web operator invokes the command with signed approval. The command delegates to the initial-policy or first-Admin service and records a typed result. Target-bound approval and receipts make retries auditable.

Source [src/main/java/com/unispace/administration/infrastructure/OperatorCommand.java:L50-L64](src/main/java/com/unispace/administration/infrastructure/OperatorCommand.java#L50-L64)

```java
    public void run(ApplicationArguments args) {
        var claims = verifiedClaims();
        try {
            UUID operation = UUID.fromString(claims.getStringClaim("operationId"));
            String reference = claims.getStringClaim("changeReference");
            Enum<?> result = switch (claims.getStringClaim("operation")) {
                case "INITIAL_POLICY_SEEDED" -> policies.getObject().seed(operation, reference, setting("student-id-pattern"));
                case "FIRST_ADMIN_PROVISIONED" -> admins.getObject().provision(new Nomination(operation, reference,
                        new BigInteger(claims.getStringClaim("userId")), new BigInteger(claims.getStringClaim("sessionId"))));
                default -> throw denied();
            };
            LoggerFactory.getLogger(OperatorCommand.class).info("Operator command result {}", result.name());
        } catch (ParseException | RuntimeException invalid) {
            throw denied();
        }
```

| Source line | Explanation |
| --- | --- |
| 50?51 | Start the command and verify approval claims. |
| 52?54 | Read operation ID and change reference. |
| 55 | Select the approved action. |
| 56 | Invoke policy seeding. |
| 57?58 | Bind first-Admin nomination to user and session. |
| 59?60 | Deny unknown actions and close the switch. |
| 61 | Log the result type. |
| 62?64 | Return a generic denial on invalid input or failure. |

### Channel review and switching

ChannelsController submits a decision to decide. The service locks affected rows, checks the current owner or Admin, then resolves the request. Admission rechecks capacity and can transfer source ownership in the same transaction.

Source [src/main/java/com/unispace/channel/application/ChannelService.java:L286-L298](src/main/java/com/unispace/channel/application/ChannelService.java#L286-L298)

```java
        lockChannels(true, pending.targetId(), approve && "PENDING".equals(pending.status()) ? pending.sourceId() : null);
        var target = channel(pending.targetId());
        requireApprover(scope, role, actor, target);
        var change = UUID.randomUUID();
        if (!store.resolve(requestId, actor, approve ? "APPROVED" : "REJECTED")) {
            throw new Rejected(Failure.REQUEST_ALREADY_DECIDED);
        }
        if (approve) admit(actor, pending, target, change);
        audit.recordMembershipRequestDecision(actor, requestId, approve, change);
        var kind = approve && pending.sourceId() != null ? Kind.CHANNEL_SWITCH_APPROVED : Kind.MEMBERSHIP_REQUEST_DECIDED;
        notices.enqueue(change, new Notice(kind, requester, requestId));
        return request(requestId);
    }
```

| Source line | Explanation |
| --- | --- |
| 286 | Lock target and relevant source channels. |
| 287?288 | Load the target and check the reviewer. |
| 289 | Create a shared change reference. |
| 290?292 | Conditionally resolve a pending request or reject a repeated decision. |
| 293 | Admit on approval. |
| 294 | Record the decision audit. |
| 295 | Select switch or ordinary decision notice. |
| 296 | Queue the notice for the requester. |
| 297?298 | Return updated request state. |

### Resumable multipart transfer

UploadsController asks UploadService.authorize for a specific part. The R2 adapter presigns the PUT and returns URL, headers and expiry. A size-bound grant permits direct transfer of just the intended part.

Source [src/main/java/com/unispace/uploads/infrastructure/R2UploadStorage.java:L53-L68](src/main/java/com/unispace/uploads/infrastructure/R2UploadStorage.java#L53-L68)

```java
    public Authorization authorize(String key, String multipartId, int part, long size, Duration lifetime) {
        var signed = request(() -> presigner.presignUploadPart(r -> r.signatureDuration(lifetime)
                .uploadPartRequest(p -> p.bucket(bucket).key(key).uploadId(multipartId).partNumber(part)
                        .contentLength(size)
                        .overrideConfiguration(c -> c.putHeader("Content-Length", Long.toString(size))))));
        var headers = new TreeMap<String, List<String>>(String.CASE_INSENSITIVE_ORDER);
        headers.putAll(signed.signedHeaders());
        var length = headers.remove("Content-Length");
        if (!List.of(Long.toString(size)).equals(length)) {
            throw new Rejected(Failure.CONFIGURATION);
        }
        headers.put("Content-Length", length);
        headers.remove("Host"); // The HTTP client derives the signed Host from the URL.
        return new Authorization(java.net.URI.create(signed.url().toExternalForm()), Map.copyOf(headers),
                signed.expiration());
    }
```

| Source line | Explanation |
| --- | --- |
| 53 | Accept the object, multipart ID, part, size and lifetime. |
| 54?57 | Presign the exact part and include its length. |
| 58?59 | Copy signed headers using case-insensitive names. |
| 60?63 | Check that the signed length matches the planned length. |
| 64 | Reinsert the required Content-Length. |
| 65 | Let the client derive Host from the URL. |
| 66?68 | Return the URL, headers and expiration. |

### Upload completion request

The client requests completion, then polls for workflow status. The service authorizes the session, ownership and channel before scheduling completion. Returning a completed result makes retries safe.

Source [src/main/java/com/unispace/uploads/application/UploadService.java:L182-L192](src/main/java/com/unispace/uploads/application/UploadService.java#L182-L192)

```java
    public UploadView complete(AccessSession session, BigInteger id) {
        return inTransaction(() -> {
            var role = requireSession(session);
            var upload = owned(id, session);
            if (upload.state() == State.COMPLETED) return view(upload);
            if (upload.state().terminal()) throw reject(Failure.INVALID_UPLOAD_STATE);
            channelLock(upload.channelId(), false);
            requirePermission(session.userId(), role, upload.channelId());
            return requestCompletion(session, locked(id));
        });
    }
```

| Source line | Explanation |
| --- | --- |
| 182?183 | Accept the upload ID and start a transaction. |
| 184?185 | Require a current session and owned upload. |
| 186 | Return the existing result on a completed retry. |
| 187 | Reject other terminal states. |
| 188?189 | Lock the channel and recheck permission. |
| 190 | Lock the upload and request completion. |
| 191?192 | Return the workflow view. |

### Upload verification and publication

UploadPolling drives reconciliation after completion. The worker reads a specific object version, passes it through format and scanner checks, rechecks metadata and publishes only on success. This keeps unverified content outside the library.

Source [src/main/java/com/unispace/uploads/application/UploadService.java:L381-L395](src/main/java/com/unispace/uploads/application/UploadService.java#L381-L395)

```java
        var scanner = scannerProvider.getIfAvailable();
        if (scanner == null) throw new IOException("Scanner unavailable");
        var extension = upload.filename().substring(upload.filename().lastIndexOf('.') + 1);
        var format = UploadRules.Format.valueOf(extension.toUpperCase(java.util.Locale.ROOT));
        try (var bytes = storage.read(upload.objectKey(), object.etag())) {
            if (!UploadContent.verify(format, bytes, upload.plan().sizeBytes(), scanner)) {
                transitionFailed(upload, Reason.CONTENT_REJECTED);
                return;
            }
        }
        if (!metadata.equals(storage.inspect(upload.objectKey()))) {
            transitionFailed(upload, Reason.OBJECT_MISMATCH);
            return;
        }
        publish(upload);
```

| Source line | Explanation |
| --- | --- |
| 381?382 | Find an available scanner or interrupt verification. |
| 383?384 | Choose the expected format from the validated extension. |
| 385 | Read the object with its ETag. |
| 386?389 | Verify content and stop on rejection. |
| 390 | Close the object stream. |
| 391?394 | Inspect again and stop if the object changed. |
| 395 | Enter the guarded publication step. |

### ClamAV stream adapter

UploadContent uses scan to stream bytes to clamd and read its verdict. Chunking lets it scan large objects without loading the entire file into memory.

Source [src/main/java/com/unispace/uploads/infrastructure/ClamdUploadScanner.java:L33-L45](src/main/java/com/unispace/uploads/infrastructure/ClamdUploadScanner.java#L33-L45)

```java
                output.write("zINSTREAM\0".getBytes(StandardCharsets.US_ASCII));
                byte[] buffer = new byte[64 * 1024];
                long remaining = sizeBytes;
                while (remaining > 0) {
                    int count = bytes.read(buffer, 0, (int) Math.min(remaining, buffer.length));
                    if (count < 0) throw new IOException("Truncated object");
                    output.writeInt(count);
                    output.write(buffer, 0, count);
                    remaining -= count;
                }
                output.writeInt(0);
                output.flush();
                return verdict(socket.getInputStream());
```

| Source line | Explanation |
| --- | --- |
| 33 | Start the clamd stream command. |
| 34?35 | Allocate a buffer and track remaining bytes. |
| 36?37 | Read the next bounded chunk. |
| 38 | Reject truncated input. |
| 39?40 | Write chunk length and bytes. |
| 41?42 | Subtract the chunk and repeat. |
| 43?44 | End and flush the stream. |
| 45 | Read the scanner verdict. |

### File view and download grants

FilesController requests a view or download grant. The service checks access, inspects R2, rechecks current state and returns a short grant. The second check narrows the window for membership or file state changes.

Source [src/main/java/com/unispace/filemanagement/application/FileService.java:L131-L145](src/main/java/com/unispace/filemanagement/application/FileService.java#L131-L145)

```java
    public UploadStorage.Authorization grant(AccessSession access, BigInteger id, boolean download) {
        var snapshot = tx(() -> active(access, id));
        var storage = storage();
        var object = inspect(storage, snapshot);
        // Remote inspection runs outside the transaction. Reauthorize immediately before issuing the grant.
        return tx(() -> {
            var current = active(access, id);
            requireSameFile(snapshot, current);
            try {
                return storage.authorizeRead(current.key(), object.etag(), current.filename(), download, GRANT_LIFETIME);
            } catch (UploadStorage.Rejected unavailable) {
                throw new Rejected(FILE_SERVICE_UNAVAILABLE);
            }
        });
    }
```

| Source line | Explanation |
| --- | --- |
| 131?132 | Read an authorized active file snapshot. |
| 133?134 | Inspect the object with the storage adapter. |
| 135 | Explain why to recheck after remote inspection. |
| 136?138 | Reauthorize and verify the same file state. |
| 139?140 | Presign a read with ETag and disposition. |
| 141?143 | Translate storage failure to a service error. |
| 144?145 | Return the grant. |

### Trash transition

FilesController asks FileService.trash to change file state while retaining restore metadata. The method returns current metadata and queues event effects. Restore and permanent deletion have separate guarded paths.

Source [src/main/java/com/unispace/filemanagement/application/FileService.java:L201-L213](src/main/java/com/unispace/filemanagement/application/FileService.java#L201-L213)

```java
    public Metadata trash(AccessSession access, BigInteger id) {
        return tx(() -> {
            var file = manageable(access, id, null);
            if (file.state().equals("TRASHED")) {
                requireRestorable(file);
                return metadata(file);
            }
            requireState(file, "ACTIVE");
            files.trash(file);
            changed(access, file, FILE_TRASHED, null, Kind.FILE_TRASHED);
            return metadata(find(id));
        });
    }
```

| Source line | Explanation |
| --- | --- |
| 201?203 | Start a transaction and load a manageable file. |
| 204?207 | Return an already-trashed file if it can be restored. |
| 208 | Require active state for a new transition. |
| 209 | Mark the file as trashed. |
| 210 | Record and queue the change. |
| 211?213 | Return updated metadata. |

### Permanent deletion intent

DELETE requests removal. The response indicates pending deletion, then FileDeletion reconciles the object and metadata. Recording intent first supports recovery after storage or process failure.

Source [src/main/java/com/unispace/filemanagement/application/FileService.java:L232-L243](src/main/java/com/unispace/filemanagement/application/FileService.java#L232-L243)

```java
    public Deletion delete(AccessSession access, BigInteger id) {
        return tx(() -> {
            var file = manageable(access, id, null);
            if (!file.state().equals("DELETION_PENDING")) {
                if (!file.state().equals("ACTIVE")) requireState(file, "TRASHED");
                var change = UUID.randomUUID();
                files.requestDeletion(file, change);
                audit.recordFileChange(access.userId(), FILE_DELETION_REQUESTED, id, file.channel(), null, change);
            }
            return Deletion.DELETION_PENDING;
        });
    }
```

| Source line | Explanation |
| --- | --- |
| 232?234 | Start the write and check management authority. |
| 235?236 | Accept an existing pending request or require a deletable state. |
| 237?239 | Record deletion intent and audit with the same change ID. |
| 240 | End the first-request branch. |
| 241?243 | Return the pending outcome. |

### Inbox delivery

OutboxWorker calls deliver for a resolved recipient. The transaction inserts an inbox item and can enqueue push. A unique event key lets inbox retries converge on the same entry.

Source [src/main/java/com/unispace/notification/persistence/JdbcInboxDelivery.java:L29-L42](src/main/java/com/unispace/notification/persistence/JdbcInboxDelivery.java#L29-L42)

```java
    public void deliver(BigInteger outboxEventId, Notice notice) {
        if (!notifications.lockRecipient(notice.recipientId())) {
            throw new IllegalStateException("Inbox recipient no longer exists");
        }
        jdbc.update("""
                INSERT INTO notifications (user_id,event_key,category,notification_type,payload,created_at,expires_at,push_reference)
                SELECT ?,?,?,?,JSON_OBJECT('targetType',?,'targetId',?),UTC_TIMESTAMP(6),
                        DATE_ADD(UTC_TIMESTAMP(6), INTERVAL 90 DAY),UUID_TO_BIN(?)
                FROM outbox_events WHERE id=? AND created_at>UTC_TIMESTAMP(6)-INTERVAL 90 DAY
                ON DUPLICATE KEY UPDATE event_key=notifications.event_key
                """, new BigDecimal(notice.recipientId()), "outbox:" + outboxEventId, notice.kind().category(),
                notice.kind().name(), notice.kind().targetType(), notice.targetId().toString(),
                UUID.randomUUID().toString(), new BigDecimal(outboxEventId));
        if (gateway.getIfAvailable() == null) return;
```

| Source line | Explanation |
| --- | --- |
| 29?32 | Require and lock the existing recipient. |
| 33?34 | Start the inbox insert. |
| 35?36 | Store the target and 90-day lifetime. |
| 37 | Only insert from a recent outbox row. |
| 38 | Keep the existing row for a duplicate. |
| 39?41 | Bind IDs, event metadata and a random push reference. |
| 42 | Stop push work when the gateway is unavailable. |

### Notification destination

NotificationsController asks resolve for an inbox item or push reference. The service checks session and recipient, then resolves a currently accessible destination. Old banners can therefore become unavailable after permission changes.

Source [src/main/java/com/unispace/notification/application/NotificationDestinations.java:L52-L62](src/main/java/com/unispace/notification/application/NotificationDestinations.java#L52-L62)

```java
    public Optional<Destination> resolve(AccessSession session, String reference) {
        try {
            if (session == null || auth.accessRole(session.userId(), session.sessionId()).isEmpty()) return Optional.empty();
            var item = transaction.execute(status -> reference.length() == 36
                    ? inbox.find(session.userId(), UUID.fromString(reference)) : inbox.find(session.userId(), unsignedId(reference)));
            return item.map(value -> destination(session, value));
        } catch (IllegalArgumentException | AccessDeniedException | DisabledAccountException | ChannelService.Rejected
                 | RoleRequestService.Rejected | FileService.Rejected inaccessible) {
            return Optional.empty();
        }
    }
```

| Source line | Explanation |
| --- | --- |
| 52?54 | Accept the reference and require a current session. |
| 55?56 | Look up the caller's item by UUID or numeric ID. |
| 57 | Resolve the current destination. |
| 58?60 | Return empty for invalid or inaccessible targets. |
| 61?62 | Close the failure handling and method. |

### Device push registration

PushEndpointsController accepts token, challenge and signature. A device-bound challenge and encrypted token ensure registration belongs to the current trusted device. The route returns success or a typed denial/conflict.

Source [src/main/java/com/unispace/notification/application/PushEndpointService.java:L43-L57](src/main/java/com/unispace/notification/application/PushEndpointService.java#L43-L57)

```java
    public void register(AccessSession session, String token, UUID challengeId, String signature) {
        requireToken(token);
        var device = requireDevice(session);
        byte[] digest = protection.digest(token);
        if (!DeviceCryptography.verifyStoredKey(device.key(), payload(challengeId, token), signature)
                || !store.consumeChallenge(session.sessionId(), challengeId, digest)) {
            throw new AccessDeniedException("Device proof was not confirmed");
        }
        try {
            if (!store.replace(session.userId(), device.id(), digest, protection.encrypt(token, device.id()))) {
                throw new Conflict();
            }
        } catch (DuplicateKeyException conflict) {
            throw new Conflict();
        }
```

| Source line | Explanation |
| --- | --- |
| 43?45 | Accept and validate the token and get the trusted device. |
| 46 | Compute a digest of the token. |
| 47?50 | Verify device signature and consume the matching challenge. |
| 51?53 | Encrypt and replace the endpoint, or report conflict. |
| 54 | Close the replace check. |
| 55?57 | Translate a duplicate registration conflict. |

### Firebase dispatch

PushOutboxWorker checks the recipient, destination and lease before calling send. Firebase gets a generic banner and an opaque inbox reference. Outcome categories drive retry or token revocation.

Source [src/main/java/com/unispace/notification/infrastructure/FirebasePushGateway.java:L38-L52](src/main/java/com/unispace/notification/infrastructure/FirebasePushGateway.java#L38-L52)

```java
    public Result send(String token, String inboxReference) {
        var message = Message.builder().setToken(token).putData("notificationId", inboxReference)
                .setNotification(Notification.builder().setTitle("UniSpace").setBody("You have a new notification.").build())
                .setAndroidConfig(AndroidConfig.builder().setTtl(Duration.ofHours(1).toMillis()).setRestrictedPackageName("dev.unispace.unispace")
                        .setNotification(AndroidNotification.builder().setTag(inboxReference).build()).build()).build();
        try {
            FirebaseMessaging.getInstance(app).send(message);
            return new Result(Outcome.ACCEPTED);
        } catch (FirebaseMessagingException failure) {
            var messaging = failure.getMessagingErrorCode();
            if (messaging != null) {
                return switch (messaging) {
                    case UNREGISTERED, SENDER_ID_MISMATCH -> new Result(Outcome.INVALID_TOKEN);
                    case INTERNAL, UNAVAILABLE, QUOTA_EXCEEDED -> new Result(Outcome.RETRY, retryAfter(failure));
                    default -> new Result(Outcome.FAILED);
```

| Source line | Explanation |
| --- | --- |
| 38?40 | Build a generic message with token and inbox reference. |
| 41?42 | Set Android package, delivery lifetime and tag. |
| 43?45 | Send using Firebase Admin and return acceptance. |
| 46?48 | Read the provider's error category. |
| 49?50 | Treat unregistered or mismatched endpoints as invalid. |
| 51 | Return a retry outcome for temporary provider errors. |
| 52 | Mark remaining categorized errors as failed. |

### Public challenge throttling

GoogleAuthenticationController calls acquire for public challenge issuance. Shared fixed-minute counters apply across application instances. A rejection returns 429 with Retry-After.

Source [src/main/java/com/unispace/identity/persistence/PublicChallengeThrottle.java:L26-L34](src/main/java/com/unispace/identity/persistence/PublicChallengeThrottle.java#L26-L34)

```java
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void acquire(String address) {
        long now = jdbc.queryForObject("SELECT UNIX_TIMESTAMP()", Long.class);
        long minute = now / 60;
        // Take locks in the same order on every node. A rejection rolls back both counters.
        int retry = 60 - (int) (now % 60);
        increment(minute, GLOBAL, 300, retry);
        increment(minute, digest(address), 20, retry);
    }
```

| Source line | Explanation |
| --- | --- |
| 26?27 | Declare the transaction and accept the source address. |
| 28?29 | Use the database clock to derive the minute bucket. |
| 30 | Explain common lock order and rollback. |
| 31 | Compute seconds until the next bucket. |
| 32 | Apply the global limit of 300 per minute. |
| 33 | Apply the hashed-source limit of 20 per minute. |
| 34 | Finish the transaction. |

### Security problem response

Spring Security calls handle on denied access. The handler builds a predictable problem response. Stable codes help clients respond without exposing internal exception details.

Source [src/main/java/com/unispace/infrastructure/security/SecurityProblemHandler.java:L44-L55](src/main/java/com/unispace/infrastructure/security/SecurityProblemHandler.java#L44-L55)

```java
    public void handle(HttpServletRequest request, HttpServletResponse response, AccessDeniedException exception)
            throws IOException {
        write(response, HttpStatus.FORBIDDEN, "ACCESS_DENIED");
    }

    private void write(HttpServletResponse response, HttpStatus status, String code) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        mapper.writeValue(response.getOutputStream(), Map.of("type", "about:blank", "title", status.getReasonPhrase(),
                "status", status.value(), "code", code, "traceId", UUID.randomUUID().toString()));
    }
```

| Source line | Explanation |
| --- | --- |
| 44?46 | Map access denial to 403 and a stable code. |
| 47?48 | Close the handler and separate it from the writer. |
| 49?50 | Accept the response status and apply it. |
| 51 | Set the problem JSON media type. |
| 52 | Prevent caching the error. |
| 53?54 | Write generic details and a trace ID. |
| 55 | Close the writer. |

### Authentication audit

The authentication service records a typed decision through AuthenticationAudit. An audit failure is diagnosed after the credential decision. Minimal structured data supports investigation and retention without logging credentials.

Source [src/main/java/com/unispace/audit/persistence/AuthenticationAudit.java:L63-L75](src/main/java/com/unispace/audit/persistence/AuthenticationAudit.java#L63-L75)

```java
        try {
            transaction.executeWithoutResult(status -> jdbc.update("""
                    INSERT INTO audit_events (actor_user_id,action,target_type,target_id,details,correlation_id,
                                              occurred_at,retention_until,auth_dedup_key)
                    VALUES (?,?,?,?,JSON_OBJECT('outcome',?),?,UTC_TIMESTAMP(6),UTC_TIMESTAMP(6)+INTERVAL 365 DAY,?)
                    ON DUPLICATE KEY UPDATE id=audit_events.id
                    """, userId == null ? null : new BigDecimal(userId), "AUTH_" + event.name(),
                    targetType, targetId == null ? null : targetId.toString(), outcome.name(), UUID.randomUUID().toString(),
                    deduplicationKey));
        } catch (RuntimeException failure) {
            // The credential decision and any revocation have already committed.
            LoggerFactory.getLogger(AuthenticationAudit.class).error("Authentication audit write failed for {}", event);
        }
```

| Source line | Explanation |
| --- | --- |
| 63?64 | Start the audit transaction. |
| 65?67 | Insert target, outcome and a 365-day UTC retention deadline. |
| 68 | Reuse the original row for duplicate audit events. |
| 69?71 | Bind typed actor, action, target, outcome and correlation data. |
| 72?74 | Catch audit failure and log only the event type. |
| 75 | Close the failure handler. |

### Current-device sign-out

SessionLifecycleController supports the access-bearer or refresh-body sign-out form. The service locks the selected family and revokes its current trust and endpoint through the shared revoke method. The controller returns an empty success response.

Source [src/main/java/com/unispace/identity/application/SessionLifecycleService.java:L70-L79](src/main/java/com/unispace/identity/application/SessionLifecycleService.java#L70-L79)

```java
    public void signOut(AccessSession principal) {
        transaction.executeWithoutResult(status -> {
            var ref = new Reference(principal.userId(), principal.sessionId());
            var session = store.lock(ref).orElseThrow(() -> new Rejected(Failure.AUTHENTICATION_REQUIRED));
            requireCurrent(ref, session);
            revoke(new Authorized(ref, session, null));
        });
        audit.record(AuthenticationAudit.Event.SIGN_OUT, AuthenticationAudit.Outcome.REVOKED,
                principal.userId(), principal.sessionId());
    }
```

| Source line | Explanation |
| --- | --- |
| 70?72 | Accept the session and build its reference inside a transaction. |
| 73?74 | Lock and recheck current session state. |
| 75?76 | Revoke the current scope and commit. |
| 77?79 | Record the typed audit outcome. |

### Channel creation

ChannelsController passes the requested name to create. A current Student without a membership becomes the new channel's first member and owner. The transaction keeps channel identity, membership and ownership consistent.

Source [src/main/java/com/unispace/channel/application/ChannelService.java:L104-L119](src/main/java/com/unispace/channel/application/ChannelService.java#L104-L119)

```java
    public Detail create(AccessSession session, String name) {
        var actor = actor(session);
        lockUsers(actor);
        requireRole(session, Role.STUDENT);
        if (store.membership(actor).isPresent()) throw new Rejected(Failure.ALREADY_A_MEMBER);
        var value = ChannelName.parse(name);
        BigInteger id;
        try {
            id = store.create(value.display(), value.normalized(), actor);
        } catch (DuplicateKeyException duplicate) {
            throw new Rejected(Failure.DUPLICATE_CHANNEL_NAME);
        }
        store.join(id, actor);
        store.updateOwnerAndVersion(id, actor);
        audit.record(actor, Action.CHANNEL_CREATED, id, UUID.randomUUID());
        return detail(channel(id), actor, Role.STUDENT);
```

| Source line | Explanation |
| --- | --- |
| 104?106 | Accept the request and lock the caller. |
| 107?108 | Require Student role and no existing membership. |
| 109?110 | Normalize the name and reserve the ID variable. |
| 111?115 | Insert the channel or translate a duplicate name. |
| 116?117 | Insert membership and assign ownership. |
| 118?119 | Audit creation and return channel detail. |

### Upload intent and retry safety

UploadsController validates the file plan before create. A matching retry returns the existing workflow; a new request must pass current channel and provider checks. A fingerprint detects changed inputs under the same idempotency key.

Source [src/main/java/com/unispace/uploads/application/UploadService.java:L90-L105](src/main/java/com/unispace/uploads/application/UploadService.java#L90-L105)

```java
    public Created create(AccessSession session, BigInteger channelId, UploadRules.Request request) {
        return inTransaction(() -> {
            var actor = actor(session);
            store.lockUser(actor);
            var role = requireSession(session);
            byte[] fingerprint = request.fingerprint(channelId);
            var existing = store.byKey(actor, request.idempotencyKey());
            if (existing.isPresent()) {
                var previous = existing.get();
                if (!MessageDigest.isEqual(fingerprint, previous.fingerprint())) throw reject(Failure.IDEMPOTENCY_CONFLICT);
                return new Created(view(previous), false);
            }
            channelLock(channelId, false);
            requirePermission(actor, role, channelId);
            storage();
            if (scannerProvider.getIfAvailable() == null) throw reject(Failure.UPLOAD_SERVICE_UNAVAILABLE);
```

| Source line | Explanation |
| --- | --- |
| 90?92 | Accept the channel and validated request and start a transaction. |
| 93?94 | Lock the caller and load current role. |
| 95?96 | Fingerprint the plan and look for its key. |
| 97?101 | Return the matching workflow or report a conflict. |
| 102?103 | Lock the channel and enforce current upload permission. |
| 104?105 | Require working storage configuration and a scanner. |

### File media progress

FilesController sends the playback position and completion flag. The service checks current file access and format, then writes progress scoped to user and file so playback can resume.

Source [src/main/java/com/unispace/filemanagement/application/FileService.java:L163-L174](src/main/java/com/unispace/filemanagement/application/FileService.java#L163-L174)

```java
    public Progress saveProgress(AccessSession access, BigInteger id, long position, boolean completed) {
        return tx(() -> {
            var file = active(access, id);
            requireVideo(file);
            if (position < 0 || file.durationMs() != null && BigInteger.valueOf(position).compareTo(file.durationMs()) > 0) {
                throw new Rejected(INVALID_VIDEO_POSITION);
            }
            long resume = completed ? 0 : position;
            files.saveProgress(access.userId(), id, resume, completed);
            return new Progress(resume, completed);
        });
    }
```

| Source line | Explanation |
| --- | --- |
| 163?165 | Accept playback state and load an authorized active file. |
| 166 | Require a video. |
| 167?169 | Reject negative or known out-of-range positions. |
| 170 | Reset the resume point for a completed video. |
| 171 | Save progress for this user and file. |
| 172?174 | Return the resulting playback state. |

### File rename and move

FilesController routes rename and move to the file service. Both validate authority and update the database metadata with audit/outbox effects. Keeping the existing object key avoids copying file bytes.

Source [src/main/java/com/unispace/filemanagement/application/FileService.java:L176-L188](src/main/java/com/unispace/filemanagement/application/FileService.java#L176-L188)

```java
    public Metadata rename(AccessSession access, BigInteger id, String filename) {
        return tx(() -> {
            var file = manageable(access, id, null);
            requireState(file, "ACTIVE");
            String name = UploadRules.validateFilename(filename);
            if (!extension(file.filename()).equalsIgnoreCase(extension(name))) throw new Rejected(INVALID_FILENAME);
            String selected = availableName(file, file.channel(), name);
            if (selected.equals(file.filename())) return metadata(file);
            files.activate(file, file.channel(), selected);
            changed(access, file, FILE_RENAMED, null, Kind.FILE_RENAMED);
            return metadata(find(id));
        });
    }
```

| Source line | Explanation |
| --- | --- |
| 176?178 | Accept the new name and check management access. |
| 179 | Require an active file. |
| 180?181 | Validate the filename and preserve its extension. |
| 182?183 | Select an available name and handle an identical result. |
| 184?185 | Update metadata and record the change. |
| 186?188 | Return the current file projection. |

### Inbox actions

NotificationsController scopes unread, read and delete actions to the caller's inbox. Mutations check current state and pass recipient ID into the JDBC query. This keeps users from changing each other's notifications.

Source [src/main/java/com/unispace/notification/application/NotificationService.java:L45-L60](src/main/java/com/unispace/notification/application/NotificationService.java#L45-L60)

```java
    public long unread(AccessSession session) {
        return store.unread(authorize(session, false));
    }

    public LocalDateTime markRead(AccessSession session, BigInteger id) {
        return store.markRead(authorize(session, true), id).orElseThrow(NotFound::new);
    }

    public MarkAll markAllRead(AccessSession session) {
        var user = authorize(session, true);
        return new MarkAll(store.markAllRead(user), store.unread(user));
    }

    public void delete(AccessSession session, BigInteger id) {
        if (!store.delete(authorize(session, true), id)) throw new NotFound();
    }
```

| Source line | Explanation |
| --- | --- |
| 45?47 | Authorize the current reader and count unread items. |
| 48 | Separate read and write operations. |
| 49?51 | Mark an owned item read or return missing. |
| 52 | Separate single and bulk operations. |
| 53?56 | Update unread owned items and return both counts. |
| 57 | Separate read-state changes from deletion. |
| 58?60 | Delete only an owned item or return missing. |

### Per-category push preference

NotificationsController reads or updates category preferences through NotificationService. The result covers the defined categories and writes the preference to the current authenticated user. Dispatch uses the stored opt-in.

Source [src/main/java/com/unispace/notification/application/NotificationService.java:L62-L72](src/main/java/com/unispace/notification/application/NotificationService.java#L62-L72)

```java
    public List<Preference> preferences(AccessSession session) {
        var configured = store.preferences(authorize(session, false)).stream()
                .collect(Collectors.toMap(Preference::category, Preference::pushEnabled));
        return Arrays.stream(Category.values())
                .map(category -> new Preference(category.name(), configured.get(category.name()))).toList();
    }

    public Preference setPreference(AccessSession session, Category category, boolean enabled) {
        store.setPreference(authorize(session, true), category.name(), enabled);
        return new Preference(category.name(), enabled);
    }
```

| Source line | Explanation |
| --- | --- |
| 62?64 | Load the caller's stored preferences into a category lookup. |
| 65?67 | Return a preference entry for each category. |
| 68 | Separate reading from writing. |
| 69?70 | Authorize the writer and save one preference. |
| 71?72 | Return the category's new value. |

### Device-bound session issuance

After consuming a valid proof, `DeviceAuthenticationService.verifyProof` calls `DeviceAuthenticationRepository.createSession` inside the proof transaction. The response binds the signed access JWT and opaque refresh credential to the same session. Keeping trust and session creation together prevents a successful response with incomplete device state.

Source [src/main/java/com/unispace/identity/application/DeviceAuthenticationService.java:L227-L232](src/main/java/com/unispace/identity/application/DeviceAuthenticationService.java#L227-L232)

```java
            var expires = now.plusDays(30);
            var session = devices.createSession(flow, device, digest, now, expires);
            return AuthenticatedSession.ready(DeviceCryptography.handle(key.thumbprint()), access.issueAccess(flow.userId(), session),
                    refresh, expires.toInstant(ZoneOffset.UTC));
        });
    }
```

| Source line | Explanation |
| --- | --- |
| 227 | Compute the initial session expiration. |
| 228 | Store the device-bound session and refresh digest. |
| 229–230 | Return device handle, access JWT, refresh credential and expiry. |
| 231–232 | Finish the transaction and method. |

### OCI app network binding

Nginx terminates HTTPS and proxies API traffic to the app's loopback port. The container reaches MySQL and ClamAV through the database and scanner networks. This layout limits direct ingress to the application port.

Source [compose.oci-staging.yaml:L47-L56](compose.oci-staging.yaml#L47-L56)

```yaml
    ports:
      - target: 8080
        published: "${STAGING_HTTP_PORT:-8080}"
        host_ip: 127.0.0.1
        protocol: tcp
    networks:
      database: {}
      scanner: {}
      app-egress:
        gw_priority: 1
```

| Source line | Explanation |
| --- | --- |
| 47–48 | Publish the app container's port 8080. |
| 49–51 | Set a configurable host port and bind it to loopback over TCP. |
| 52–54 | Connect the app to the database and scanner networks. |
| 55–56 | Choose the egress network as the preferred gateway. |

### Isolated migration regression

The V2 migration suite starts a disposable database and stages the V1 schema before testing the upgrade. Seeding accounts after V1 exercises changes against existing data, which matters for a forward-only migration.

Source [src/test/java/com/unispace/identity/persistence/AuthenticationSchemaMigrationTests.java:L70-L80](src/test/java/com/unispace/identity/persistence/AuthenticationSchemaMigrationTests.java#L70-L80)

```java
    @Test
    void upgradesPopulatedV1WithoutConvertingLegacyCredentials() {
        Flyway v1 = Flyway.configure().configuration(flyway.getConfiguration()).target("1").load();
        assertThat(v1.migrate().migrationsExecuted).isOne();
        assertThat(v1.info().current().getVersion().getVersion()).isEqualTo("1");
        seedLegacyAccounts();
        String devices = """
                SELECT id, user_id, device_key_hash, verified_at, last_seen_at, revoked_at
                FROM trusted_devices ORDER BY id
                """;
        String sessions = "SELECT * FROM auth_sessions ORDER BY id";
```

| Source line | Explanation |
| --- | --- |
| 70–71 | Declare the populated migration test. |
| 72 | Configure Flyway to apply V1 only. |
| 73–74 | Check that one migration ran and V1 is current. |
| 75 | Insert legacy test records. |
| 76–80 | Define stable queries for comparing device and session records across the upgrade. |

## Implementation statistics

| Metric | Count and basis |
| --- | --- |
| REST operations and controller classes | **72** method mappings in **14** REST controllers |
| Main and test Java source files | **113** main and **42** test files under `src`. Test files include fixtures and selective acceptance harnesses |
| Schema | **7** runtime Flyway migrations and **29** application tables |
| Approved requirement scope | **167** total, with **150** MVP and **17** post-MVP |
| MVP ledger | **136/150** implemented or better, **119/150** tested or integrated, **10/150** integrated |
| Historical backend regression coverage | **391** distinct B11 cases with passing evidence across two runs |
| B3 authentication verification | **12** controlled backend journeys |
| Documentation changes | **1** root Markdown file |

## Complete feature checklist

Here, [x] means the working tree contains the feature. [ ] means a named product or target outcome remains open. Verification scope comes from the milestone records.

- [x] Google nonce challenge, provider exchange, provisional account and Google provider linking.
- [x] Onboarding progress and profile submission, institutional rules, registration OTP issue/resend/verification and current user profile and authorization.
- [x] Initial and return-device proof, new-device OTP backend, access and restricted JWTs, session restoration, refresh rotation, key continuity, replay revocation and sign-out.
- [x] Admin directory, current-role authorization, assignment and revisions, role-request submission/history/review/decision, and institutional policy read/update.
- [x] Signed initial-policy and first-Admin operator workflows, durable approval receipts, audit capture and retention.
- [x] Channel creation, discovery, detail, roster, join/switch submission, applicant history and cancellation, owner/Admin review and decision, leave, member removal, succession and Admin channel management.
- [x] Upload creation, listing/status, part authorization, completion, cancellation and retry. Private storage, content checks, ClamAV, publication and background cleanup.
- [x] File listing/detail, view/download grants, preview capability, video progress, rename/move, Trash list and transition, restore and permanent deletion.
- [x] Durable inbox, unread count, item and bulk read, deletion, preferences, destination resolution, device push registration/revocation and conditional Firebase dispatch.
- [x] Local and Compose profiles, disposable MySQL, Flyway, Nginx staging configuration, OCI release bundle and isolated backup/restore rehearsal.
- [ ] Apple sign-in, dual-provider acceptance and full iOS/physical Android coverage.
- [ ] Live new-device OTP, live FCM, remaining product integration and target rollout acceptance.
- [ ] Full native/offline media acceptance, post-MVP Google Drive Resources and remaining approved scope in the ledger.

### Requirement-by-requirement status index

IDs below use the `FR-` prefix. The progress ledger gives each requirement's description and verification evidence. [Complete MVP requirement ledger](docs/development/backend-progress.md#mvp-requirement-ledger)

| Status | Count | Requirement IDs |
| --- | ---: | --- |
| Integrated | 10 | 002, 007, 120, 121, 123, 125, 126, 129, 131, 137 |
| Tested | 109 | 005, 006, 008, 009, 010, 011, 012, 013, 014, 015, 016, 017, 018, 019, 020, 021, 022, 023, 024, 025, 026, 027, 028, 029, 030, 031, 032, 033, 034, 035, 036, 038, 040, 042, 045, 046, 047, 048, 049, 050, 051, 052, 053, 054, 055, 056, 057, 058, 059, 067, 068, 069, 070, 071, 072, 074, 075, 076, 077, 078, 079, 080, 081, 082, 083, 084, 085, 086, 087, 088, 089, 101, 102, 103, 104, 108, 109, 110, 111, 112, 114, 116, 117, 119, 122, 124, 128, 130, 132, 138, 139, 140, 141, 142, 143, 144, 145, 146, 147, 148, 152, 153, 154, 155, 156, 157, 158, 159, 166 |
| Implemented | 17 | 037, 039, 041, 043, 044, 060, 063, 064, 065, 066, 073, 115, 133, 134, 136, 162, 164 |
| Designed | 7 | 004, 113, 118, 127, 135, 149, 167 |
| Not Started | 5 | 061, 062, 160, 161, 165 |
| Blocked | 1 | 001 |
| Deferred | 1 | 003 |

## Source code navigation reference

| Topic | Source and lines |
| --- | --- |
| Google sign-in | [src/main/java/com/unispace/identity/application/GoogleSignInService.java:L100-L108](src/main/java/com/unispace/identity/application/GoogleSignInService.java#L100-L108) |
| Google provider linking | [src/main/java/com/unispace/identity/application/GoogleSignInService.java:L110-L121](src/main/java/com/unispace/identity/application/GoogleSignInService.java#L110-L121) |
| Current profile | [src/main/java/com/unispace/identity/application/CurrentProfileService.java:L40-L52](src/main/java/com/unispace/identity/application/CurrentProfileService.java#L40-L52) |
| University email OTP | [src/main/java/com/unispace/identity/application/OnboardingService.java:L130-L147](src/main/java/com/unispace/identity/application/OnboardingService.java#L130-L147) |
| Device proof and first session | [src/main/java/com/unispace/identity/application/DeviceAuthenticationService.java:L213-L227](src/main/java/com/unispace/identity/application/DeviceAuthenticationService.java#L213-L227) |
| JWT signing | [src/main/java/com/unispace/infrastructure/security/UniSpaceJwtService.java:L118-L129](src/main/java/com/unispace/infrastructure/security/UniSpaceJwtService.java#L118-L129) |
| Refresh credential rotation | [src/main/java/com/unispace/identity/application/SessionLifecycleService.java:L105-L118](src/main/java/com/unispace/identity/application/SessionLifecycleService.java#L105-L118) |
| Authoritative access | [src/main/java/com/unispace/infrastructure/security/SecurityConfiguration.java:L49-L63](src/main/java/com/unispace/infrastructure/security/SecurityConfiguration.java#L49-L63) |
| Admin role assignment | [src/main/java/com/unispace/administration/application/RoleManagementService.java:L65-L73](src/main/java/com/unispace/administration/application/RoleManagementService.java#L65-L73) |
| Role-request decision | [src/main/java/com/unispace/administration/application/RoleRequestService.java:L128-L140](src/main/java/com/unispace/administration/application/RoleRequestService.java#L128-L140) |
| Institutional policy | [src/main/java/com/unispace/administration/application/InstitutionalPolicyService.java:L73-L87](src/main/java/com/unispace/administration/application/InstitutionalPolicyService.java#L73-L87) |
| Signed operator bootstrap | [src/main/java/com/unispace/administration/infrastructure/OperatorCommand.java:L50-L64](src/main/java/com/unispace/administration/infrastructure/OperatorCommand.java#L50-L64) |
| Channel review and switching | [src/main/java/com/unispace/channel/application/ChannelService.java:L286-L298](src/main/java/com/unispace/channel/application/ChannelService.java#L286-L298) |
| Resumable multipart transfer | [src/main/java/com/unispace/uploads/infrastructure/R2UploadStorage.java:L53-L68](src/main/java/com/unispace/uploads/infrastructure/R2UploadStorage.java#L53-L68) |
| Upload completion request | [src/main/java/com/unispace/uploads/application/UploadService.java:L182-L192](src/main/java/com/unispace/uploads/application/UploadService.java#L182-L192) |
| Upload verification and publication | [src/main/java/com/unispace/uploads/application/UploadService.java:L381-L395](src/main/java/com/unispace/uploads/application/UploadService.java#L381-L395) |
| ClamAV stream adapter | [src/main/java/com/unispace/uploads/infrastructure/ClamdUploadScanner.java:L33-L45](src/main/java/com/unispace/uploads/infrastructure/ClamdUploadScanner.java#L33-L45) |
| File view and download grants | [src/main/java/com/unispace/filemanagement/application/FileService.java:L131-L145](src/main/java/com/unispace/filemanagement/application/FileService.java#L131-L145) |
| Trash transition | [src/main/java/com/unispace/filemanagement/application/FileService.java:L201-L213](src/main/java/com/unispace/filemanagement/application/FileService.java#L201-L213) |
| Permanent deletion intent | [src/main/java/com/unispace/filemanagement/application/FileService.java:L232-L243](src/main/java/com/unispace/filemanagement/application/FileService.java#L232-L243) |
| Inbox delivery | [src/main/java/com/unispace/notification/persistence/JdbcInboxDelivery.java:L29-L42](src/main/java/com/unispace/notification/persistence/JdbcInboxDelivery.java#L29-L42) |
| Notification destination | [src/main/java/com/unispace/notification/application/NotificationDestinations.java:L52-L62](src/main/java/com/unispace/notification/application/NotificationDestinations.java#L52-L62) |
| Device push registration | [src/main/java/com/unispace/notification/application/PushEndpointService.java:L43-L57](src/main/java/com/unispace/notification/application/PushEndpointService.java#L43-L57) |
| Firebase dispatch | [src/main/java/com/unispace/notification/infrastructure/FirebasePushGateway.java:L38-L52](src/main/java/com/unispace/notification/infrastructure/FirebasePushGateway.java#L38-L52) |
| Public challenge throttling | [src/main/java/com/unispace/identity/persistence/PublicChallengeThrottle.java:L26-L34](src/main/java/com/unispace/identity/persistence/PublicChallengeThrottle.java#L26-L34) |
| Security problem response | [src/main/java/com/unispace/infrastructure/security/SecurityProblemHandler.java:L44-L55](src/main/java/com/unispace/infrastructure/security/SecurityProblemHandler.java#L44-L55) |
| Authentication audit | [src/main/java/com/unispace/audit/persistence/AuthenticationAudit.java:L63-L75](src/main/java/com/unispace/audit/persistence/AuthenticationAudit.java#L63-L75) |
| Device-bound session issuance | [src/main/java/com/unispace/identity/application/DeviceAuthenticationService.java:L227-L232](src/main/java/com/unispace/identity/application/DeviceAuthenticationService.java#L227-L232) |
| Isolated migration regression | [src/test/java/com/unispace/identity/persistence/AuthenticationSchemaMigrationTests.java:L70-L80](src/test/java/com/unispace/identity/persistence/AuthenticationSchemaMigrationTests.java#L70-L80) |
| Current-device sign-out | [src/main/java/com/unispace/identity/application/SessionLifecycleService.java:L70-L79](src/main/java/com/unispace/identity/application/SessionLifecycleService.java#L70-L79) |
| Channel creation | [src/main/java/com/unispace/channel/application/ChannelService.java:L104-L119](src/main/java/com/unispace/channel/application/ChannelService.java#L104-L119) |
| Upload intent and retry safety | [src/main/java/com/unispace/uploads/application/UploadService.java:L90-L105](src/main/java/com/unispace/uploads/application/UploadService.java#L90-L105) |
| File media progress | [src/main/java/com/unispace/filemanagement/application/FileService.java:L163-L174](src/main/java/com/unispace/filemanagement/application/FileService.java#L163-L174) |
| File rename and move | [src/main/java/com/unispace/filemanagement/application/FileService.java:L176-L188](src/main/java/com/unispace/filemanagement/application/FileService.java#L176-L188) |
| Inbox actions | [src/main/java/com/unispace/notification/application/NotificationService.java:L45-L60](src/main/java/com/unispace/notification/application/NotificationService.java#L45-L60) |
| Per-category push preference | [src/main/java/com/unispace/notification/application/NotificationService.java:L62-L72](src/main/java/com/unispace/notification/application/NotificationService.java#L62-L72) |
| Google ID token verification | [src/main/java/com/unispace/infrastructure/security/GoogleIdTokenVerifier.java:L49](src/main/java/com/unispace/infrastructure/security/GoogleIdTokenVerifier.java#L49) |
| Device P-256 helpers | [src/main/java/com/unispace/identity/application/DeviceCryptography.java:L19](src/main/java/com/unispace/identity/application/DeviceCryptography.java#L19) |
| JWT key size | [src/main/java/com/unispace/infrastructure/security/JwtKeyConfiguration.java:L42](src/main/java/com/unispace/infrastructure/security/JwtKeyConfiguration.java#L42) |
| Session authority query | [src/main/java/com/unispace/identity/persistence/AuthenticationStateRepository.java:L44](src/main/java/com/unispace/identity/persistence/AuthenticationStateRepository.java#L44) |
| Upload size and format rules | [src/main/java/com/unispace/uploads/application/UploadRules.java:L15](src/main/java/com/unispace/uploads/application/UploadRules.java#L15) |
| Permanent deletion worker | [src/main/java/com/unispace/filemanagement/application/FileDeletion.java:L55](src/main/java/com/unispace/filemanagement/application/FileDeletion.java#L55) |
| Push outbox worker | [src/main/java/com/unispace/infrastructure/outbox/PushOutboxWorker.java:L53](src/main/java/com/unispace/infrastructure/outbox/PushOutboxWorker.java#L53) |
| Retention scheduler | [src/main/java/com/unispace/infrastructure/outbox/RetentionPolling.java:L14](src/main/java/com/unispace/infrastructure/outbox/RetentionPolling.java#L14) |
| Staging Nginx | [deploy/oci-staging/nginx/api.conf:L24](deploy/oci-staging/nginx/api.conf#L24) |
| OCI app network binding | [compose.oci-staging.yaml:L47-L56](compose.oci-staging.yaml#L47-L56) |
| Staging container topology | [compose.oci-staging.yaml:L9](compose.oci-staging.yaml#L9) |
| Docker runtime | [Dockerfile:L9](Dockerfile#L9) |
| Channel and membership coverage | [src/test/java/com/unispace/infrastructure/security/ChannelMembershipTests.java:L57](src/test/java/com/unispace/infrastructure/security/ChannelMembershipTests.java#L57) |
| Upload and file coverage | [src/test/java/com/unispace/infrastructure/security/UploadLifecycleTests.java:L90](src/test/java/com/unispace/infrastructure/security/UploadLifecycleTests.java#L90) |
| Inbox and push coverage | [src/test/java/com/unispace/infrastructure/security/NotificationTests.java:L77](src/test/java/com/unispace/infrastructure/security/NotificationTests.java#L77) |

## 15 likely teacher questions

1. **Why a modular monolith?** One deployable application supports simple operations and local transactions. Feature packages keep business responsibilities visible.
2. **Why does the backend verify Google's ID token?** The server needs cryptographic proof of issuer, intended audience, subject and timing. The nonce connects that proof to one login attempt.
3. **Why request university email after Google sign-in?** Google establishes provider identity. University OTP proves control of the institutional mailbox under university policy.
4. **What makes a device trusted?** The app signs a single-use challenge with its P-256 private key and the backend verifies it with the enrolled public key.
5. **Why use two JWT kinds?** They carry different purposes, audiences and lifetimes, so registration can proceed with restricted access before a full session exists.
6. **How does refresh replay affect the user?** The server recognizes a consumed digest, revokes that session family, and rejects the reused credential. Other families are independent.
7. **Can a stale JWT keep Admin permissions?** Each protected request loads current state. Sensitive mutations recheck Admin status under transaction locks.
8. **How do you prevent overbooking the sixth channel seat?** Approval locks the target channel, reads the current count and commits admission under that lock.
9. **What happens when an owner switches channels?** When a successor is needed, the approval rechecks the nominee and commits succession together with admission.
10. **Why store files outside MySQL?** R2 handles large byte transfers. MySQL manages access rules, workflow state and searchable metadata.
11. **Can a file be viewed before it passes scanning?** Publication follows successful checks. The grant service requires an active accessible file.
12. **What if someone taps an old notification?** The destination API rechecks current permissions and can return an unavailable destination.
13. **Why use an outbox?** The database commits the business change and delivery record together. A worker can retry the external side effect after a crash.
14. **How do the database tests avoid touching development data?** Testcontainers creates disposable MySQL instances on dynamic ports. Version-specific tests verify independent Flyway targets.
15. **Is UniSpace already deployed on OCI?** The repo records a local OCI bundle rehearsal. Public ingress and live target operation still need verification.

## Presentation conclusion

UniSpace turns university identity and current permissions into enforceable backend rules. The inspected code exposes **72 REST operations** over **29 application tables**, with verified Google-first authentication and tested administration, channel, file and notification workflows. The remaining work is to complete Apple and wider mobile acceptance, prove live push delivery and validate the staging bundle on its authorized OCI target.
