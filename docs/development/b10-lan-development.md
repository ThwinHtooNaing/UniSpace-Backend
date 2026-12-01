# B10 local LAN development

Use Java 21 and Docker Desktop with Linux containers. The API runs on Windows and defaults to HTTPS on loopback. The separate B10 Compose project publishes MySQL and clamd only to loopback.

| Component | B10 target |
|---|---|
| MySQL 8.4 | `127.0.0.1:3309`, schema `unispace_b10`, user `unispace_b10_app`, volume `unispace-b10_mysql-data` |
| ClamAV | `127.0.0.1:3311`, container port `3310`, volume `unispace-b10_clamav-signatures` |
| API on host or emulator | Bind `127.0.0.1`. Use `127.0.0.1` from Windows and `10.0.2.2` from the emulator. The port defaults to `8443`. |
| API on physical Android | Bind the approved Wi-Fi IPv4. Use the same address and configured API port from the device. |

Keep the original Compose stack, IntelliJ local configuration and protected MySQL at `localhost:3308` outside B10. The checked-in `AGENTS.md` lists the older B3 checkpoint. See the [progress tracker](backend-progress.md) for B9 and B10 evidence.

## Environment variables

Keep secrets in a local protected store and supply the API values through the Java process environment. A private, Git-ignored `.env.b10` can supply the two MySQL values to Compose via `--env-file` on a new installation. The provisioned B10 instance uses encrypted Windows DPAPI records outside the repository. Spring Boot does not load dotenv files automatically. Use a fresh shell and check for Spring datasource, Flyway, profile, server and configuration overrides before startup.

| Stage | Variables |
|---|---|
| MySQL | `B10_MYSQL_APP_PASSWORD` and `B10_MYSQL_ROOT_PASSWORD` are distinct local development passwords. Compose uses both. The API uses only the app password. |
| API TLS | `B10_TLS_KEYSTORE` is an absolute `file:/...` URI to a PKCS#12 server key and certificate chain. Supply `B10_TLS_KEYSTORE_PASSWORD` privately. `B10_API_BIND_ADDRESS` and `B10_API_PORT` default to `127.0.0.1` and `8443`. Set the address to the verified Wi-Fi IPv4 only for approved LAN access. |
| Flyway | `B10_FLYWAY_ENABLED` defaults to `false`. Enable it for migration or Flyway validation on the approved B10 target. |
| JWT | `UNISPACE_JWT_ISSUER`, `UNISPACE_JWT_KEYS_KID`, `UNISPACE_JWT_KEYS_SIGNING` and `UNISPACE_JWT_KEYS_VERIFICATION`. Supply a development issuer, key ID, RSA-3072 PKCS#8 private PEM and matching public-only JWKS. Use absolute file paths outside Git. |
| Sessions and OTP | `UNISPACE_AUTH_REFRESH_HMAC_KEY` and `UNISPACE_AUTH_OTP_HMAC_KEY`. Supply independent random values of at least 32 bytes before Base64 encoding. Keep the refresh key stable across restarts to preserve replay detection. |
| Google | `UNISPACE_AUTH_GOOGLE_AUDIENCE` is the Web OAuth client ID. `UNISPACE_AUTH_GOOGLE_PRESENTERS` is the comma-separated list of additional allowed presenters. Use the matching Android OAuth client ID when the signed token identifies it as the presenter. Leave the audience unset until client TLS and OAuth setup are ready. |
| SMTP | `UNISPACE_AUTH_OTP_SMTP_HOST`, `UNISPACE_AUTH_OTP_SMTP_PORT` (default `587`), `UNISPACE_AUTH_OTP_SMTP_USERNAME`, `UNISPACE_AUTH_OTP_SMTP_PASSWORD`, `UNISPACE_AUTH_OTP_SMTP_FROM`. Leave the host unset until the remaining values are ready. |
| R2 | `UNISPACE_UPLOADS_R2_ACCOUNT_ID`, `UNISPACE_UPLOADS_R2_BUCKET`, `UNISPACE_UPLOADS_R2_ACCESS_KEY_ID`, `UNISPACE_UPLOADS_R2_SECRET_ACCESS_KEY`. |
| Upload and file routes | `B10_UPLOADS_ENABLED` defaults to `false`. Enable it after preparing the approved private R2 bucket and checking the local scanner. The profile sets clamd to `127.0.0.1:3311`. |

See the [B3 deployment configuration](../architecture/B3/B3-I09_Authentication_Verification.md) for JWT key format and lifecycle. Keep HTTP bodies, credentials, OTP values, signed URLs and SQL bind values out of diagnostic logs.

## Start and verify

Confirm that ports 3309, 3311 and 8443 are free or owned by the expected B10 processes. Check that Docker points at the local Desktop engine and any existing B10 resources have the volume and port bindings above. Persistent database creation and migrations require approval for the named target. ClamAV deployment also requires approval.

For this Windows deployment, load the local DPAPI records as the Windows user who provisioned B10. The loopback certificate and JWT files are in the same protected directory. The script sets process environment variables without displaying their values.

```powershell
$b10Store = Join-Path $env:LOCALAPPDATA 'UniSpace\B10'
foreach ($b10Name in 'B10_MYSQL_APP_PASSWORD', 'B10_MYSQL_ROOT_PASSWORD',
    'B10_TLS_KEYSTORE_PASSWORD', 'UNISPACE_AUTH_OTP_HMAC_KEY', 'UNISPACE_AUTH_REFRESH_HMAC_KEY') {
    $b10SecureValue = Get-Content -LiteralPath (Join-Path $b10Store "$b10Name.dpapi") | ConvertTo-SecureString
    [Environment]::SetEnvironmentVariable(
        $b10Name, [Net.NetworkCredential]::new('', $b10SecureValue).Password, 'Process')
}
$env:B10_TLS_KEYSTORE = ([uri](Join-Path $b10Store 'api-loopback.p12')).AbsoluteUri
$env:UNISPACE_JWT_ISSUER = 'urn:unispace:b10:local'
$env:UNISPACE_JWT_KEYS_KID = 'b10-local-v1'
$env:UNISPACE_JWT_KEYS_SIGNING = Join-Path $b10Store 'jwt-private.pem'
$env:UNISPACE_JWT_KEYS_VERIFICATION = Join-Path $b10Store 'jwt-jwks.json'
```

With the two Compose passwords in the process environment, start the requested B10 services. Use `--env-file .env.b10` if using a private dotenv file instead.

```powershell
$env:COMPOSE_DISABLE_ENV_FILE = '1'
docker compose -p unispace-b10 -f compose.b10.yaml --profile scanner config --quiet
docker compose -p unispace-b10 -f compose.b10.yaml up -d --wait mysql
docker compose -p unispace-b10 -f compose.b10.yaml --profile scanner up -d --wait clamav
```

Load the backend process environment from the table and start on loopback. During an approved migration startup, set `B10_FLYWAY_ENABLED=true`. Package with Maven and run only the B10 profile.

```powershell
.\mvnw.cmd -B -ntp package "-DskipTests"
$env:B10_MYSQL_ROOT_PASSWORD = $null
java -jar target/unispace-backend-0.0.1-SNAPSHOT.jar --spring.profiles.active=lan-dev --spring.config.location=classpath:/
```

Confirm the startup log identifies `lan-dev`, the B10 JDBC target, Hibernate startup and the HTTPS listener. In a second shell with the app secret loaded, connect to the named B10 container with the password supplied through the process environment.

```powershell
$b10PreviousMysqlPassword = $env:MYSQL_PWD
try {
    $env:MYSQL_PWD = $env:B10_MYSQL_APP_PASSWORD
    docker exec -it -e MYSQL_PWD unispace-b10-mysql-1 mysql --protocol=TCP --host=127.0.0.1 --ssl-mode=REQUIRED --user=unispace_b10_app unispace_b10
} finally {
    $env:MYSQL_PWD = $b10PreviousMysqlPassword
}
```

```sql
SELECT DATABASE(), CURRENT_USER(), VERSION();
SELECT version, checksum, success FROM flyway_schema_history ORDER BY installed_rank;
SELECT table_name, constraint_name, constraint_type FROM information_schema.table_constraints
WHERE constraint_schema = DATABASE() AND constraint_name IN (
  'fk_channels_owner_membership', 'uq_consumed_refresh_digest', 'ck_administration_guard_singleton',
  'fk_membership_requests_successor', 'uq_upload_sessions_managed_file', 'ck_upload_sessions_managed_intent'
);
SELECT DISTINCT index_name, non_unique FROM information_schema.statistics
WHERE table_schema = DATABASE() AND table_name = 'upload_sessions'
AND index_name IN ('uq_upload_sessions_managed_file', 'ix_upload_sessions_due', 'ix_upload_sessions_owner_history');
```

Check the migration history and the expected constraints and indexes for the authorized target. The persistent B10 instance has verified V1–V5. Applying V6 there requires separate approval. Check that a trusted HTTPS request to `/api/v1/me/profile` without a credential returns `401 AUTHENTICATION_REQUIRED`. Health contributes to internal readiness. The security chain denies external access to `/actuator/**`. Restart the API using the same credentials and volume and verify history and application data persist. Leave `B10_FLYWAY_ENABLED` at its default on ordinary restarts. Use Compose `stop` to pause services and keep the volumes.

## HTTPS and Android

Use a short-lived certificate from a development CA or an explicitly trusted development leaf. Keep the private key and PKCS#12 file outside Git. Include the IP SAN for every address clients use. Use `IP:127.0.0.1` for a Windows smoke check, `IP:10.0.2.2` for the emulator and the current Wi-Fi IPv4 SAN for a phone. Keep hostname validation enabled. Obtain approval before installing a certificate.

Use `curl.exe --cacert` with `%LOCALAPPDATA%\UniSpace\B10\api-loopback-cert.pem` to check `https://127.0.0.1:8443/api/v1/me/profile` with the default port. The provisioned 30-day development certificate covers loopback and the emulator alias. The Windows smoke check can use app-scoped trust without installing it.

The Android Emulator alias `10.0.2.2` maps to host loopback. Use `https://10.0.2.2:<api-port>/api/v1` when the backend binds to loopback. For a physical phone on trusted Wi-Fi, restart the backend bound to the laptop's approved Wi-Fi address and use `https://<current-Wi-Fi-IPv4>:<api-port>/api/v1`. Each API process listens on one address. Recheck the address with `ipconfig` after network changes and reissue the certificate if the required SAN changes. [Android Emulator networking](https://developer.android.com/studio/run/emulator-networking-address)

The audited Wi-Fi used the Windows Public profile with default inbound blocking. The phone test and firewall change are deferred until a trusted network and test device are selected. Obtain approval for an inbound rule scoped to the selected profile, Wi-Fi interface, exact local IPv4, configured API TCP port and approved phone address. Keep MySQL and clamd on loopback. Leave router forwarding off.

For later Flutter work, pass a debug build-time value such as `API_BASE_URL` containing the selected HTTPS URL and the `/api/v1` prefix. Confirm that the network stack used by the Android debug app trusts the development certificate. Platform clients can use Android debug-only trust anchors. Dart socket clients can use a debug-only client trust context where needed. Keep real credential exchange disabled until the intended client validates the HTTPS chain and hostname. [Android network security configuration](https://developer.android.com/privacy-and-security/security-config) · [Dart TLS trust configuration](https://api.dart.dev/dart-io/SecurityContext/setTrustedCertificatesBytes.html)

## Live acceptance

### Google and university email

The B3 pilot proved live Google sign-in through restricted onboarding for `com.unispace.pilot.unispace_oauth_pilot`. It created zero trusted devices and zero full sessions. The standalone B10 acceptance APK uses that B3 package and debug signer so it can reuse the pilot's Android OAuth registration. The current Flutter app uses `dev.unispace.unispace` and offline demo authentication. Product-app acceptance, including FR-126 navigation to Home after cold start, requires a later Flutter integration milestone. [B3 pilot evidence](../architecture/B3/B3-LIVE-01_Google_OAuth_Pilot_Verification.md) · [Standalone APK source and build instructions](../../tools/b10-android-acceptance/README.md)

#### Google Cloud Console setup

1. Select the approved B10 development project in Google Auth Platform. Review **Branding**, **Audience** and **Data Access**. Use Sign in with Google with the basic OpenID Connect scopes only (`openid`, `email`, `profile`). An Internal audience requires a member of that Workspace organization. Basic Sign in with Google is exempt from the External Testing test-user list requirement. If the approved account is Workspace-managed and the organization blocks the app, have its administrator check app access for the exact OAuth client IDs under **Security → Access and data control → API controls**. [Google Auth Platform setup](https://support.google.com/cloud/answer/15544987) · [Audience rules](https://support.google.com/cloud/answer/15549945) · [Workspace app access controls](https://knowledge.workspace.google.com/admin/apps/control-which-apps-access-google-workspace-data)
2. Open the B3 project in **Clients** and find an **Android** OAuth client with package `com.unispace.pilot.unispace_oauth_pilot` and SHA-1 `78:D5:CC:E1:BD:7D:00:AA:E5:2C:3D:8D:D6:9B:EF:89:40:FF:4F:F0`. Reuse it if both values match. If the pair has no registration, choose **Create client → Android**, name it `UniSpace B10 Acceptance`, enter the exact package and SHA-1, then copy its client ID. The APK signer SHA-256 is `98:C2:FF:92:4C:C5:75:DC:9D:AA:56:E9:6F:7E:C7:E2:DB:11:7D:97:DF:86:19:2A:F3:CD:C5:A4:EA:C7:97:B2` for artifact verification. Google Auth Platform uses SHA-1 for this registration. If Google reports a duplicate, verify ownership and access to the original project before choosing another package or signer. [Android OAuth client setup](https://developer.android.com/identity/authorization) · [APK signing verification](https://developer.android.com/tools/apksigner)
3. In the same project, reuse the B3 **Web application** client if present. If there is no usable Web client, choose **Create client → Web application**, name it `UniSpace B10 Backend` and copy the client ID. This native ID-token exchange needs no JavaScript origin, redirect URI or Google client secret. Enter the Web ID in the APK as its Credential Manager `serverClientId` and set the same value as `UNISPACE_AUTH_GOOGLE_AUDIENCE`. Set `UNISPACE_AUTH_GOOGLE_PRESENTERS` to the matching Android client ID seen as signed `azp` in B3. The verifier requires a single audience equal to the Web client ID. It accepts an absent `azp`, the Web client ID as `azp`, or an explicitly allowed presenter. Confirm both existing client entries and IDs in Google Cloud. B3 evidence records their roles and matching presenter claim, but the IDs themselves were unavailable locally. [Android Credential Manager](https://developer.android.com/identity/sign-in/credential-manager-siwg-implementation) · [Google backend ID-token setup](https://developers.google.com/identity/sign-in/android/legacy-gsi-start)

The backend issues a five-minute, single-use challenge. Supply the exact challenge nonce to Credential Manager with `setNonce`, then send the returned ID token only to `/api/v1/auth/provider-exchange` over trusted HTTPS with its challenge ID. The verifier uses Google JWKS and RS256, checks the issuer, audience, optional presenter, signed string subject and token times, and binds and consumes the challenge in the exchange transaction. Google email and hosted domain do not establish UniSpace account ownership or university-email eligibility. [Google verifier](../../src/main/java/com/unispace/infrastructure/security/GoogleIdTokenVerifier.java) · [Sign-in service](../../src/main/java/com/unispace/identity/application/GoogleSignInService.java)

#### Proposed first live Google and trusted-device run

Approval covers one named Google test account, one approved university inbox, the existing approved Gmail sender, one clean Google Play Android emulator and its identified acceptance APK. The local SDK has a Google Play image and a `Pixel_8` AVD entry. No Android device was connected during the audit. The run permits two Google ID-token requests, three Google challenge issuances, one Gmail registration send attempt and one OTP verification. Stop on any need to exceed those limits. Confirm the exact client IDs, account, mailbox, sender, APK and certificate before approval. The operator uses the Google account picker and enters the OTP directly on the test device. The isolated API loads the existing Gmail credential privately and uses disposable TLS and UniSpace signing material and separate OTP and refresh HMAC keys. Reuse those keys inside the run for restart. Capture HTTP status, error codes, timestamps, claim-match booleans and aggregate state only.

Start a new MySQL 8.4 container with disposable storage and an isolated schema named `b10_google_acceptance`. Bind it to a dynamically selected loopback port and assert the container ID, mapped port, selected schema and runtime JDBC and Flyway targets before the API starts. Reject ports `3308` and `3309`. Apply and validate V1–V6 there. Use a disposable policy fixture scoped to the approved mailbox domain and synthetic Student ID. Run the HTTPS API on `127.0.0.1:18443` with a certificate containing the IP SAN `10.0.2.2`. Import only its public certificate into the acceptance APK. Verify the SAN and protected route response before enabling Google or SMTP. After successful registration OTP verification, restart with the same TLS, database and signing and HMAC keys and the SMTP host unset. Keep SMTP disabled for both device proof stages to prevent a second send if a device challenge unexpectedly takes the new-device branch.

| Step | Expected evidence |
|---|---|
| First Google sign-in | Use `POST /auth/challenges` (201) and request an ID token with that nonce. A deliberately different fresh challenge rejects that token with `401 AUTH_NONCE_MISMATCH`. Exchange against its own challenge returns 200 with `ONBOARDING_REQUIRED` and a restricted flow. Repeating the consumed exchange returns `401 AUTH_CHALLENGE_INVALID_OR_EXPIRED`. The restricted flow can read `/me/onboarding` (200) and is denied protected profile access (403). |
| Registration and Gmail OTP | Save the synthetic profile (200), issue one email challenge (201), confirm delivery in the approved inbox and verify its code (200). The sole Student becomes `ACTIVE` with a verified university email. Record zero full sessions and zero trusted devices at that point. |
| First P-256 enrollment | Start a device challenge (201), register an Android Keystore P-256 public JWK (200), submit an invalid signature for a different payload (400 `DEVICE_SIGNATURE_INVALID`), then sign the exact server challenge bytes with `SHA256withECDSA` and submit the DER signature (200). The first-device flow needs no additional OTP. A repeated proof is denied (401). Verify the trusted device, a single session and protected profile access (200). [Device proof protocol](../architecture/B3/Device_Possession_Protocol_v1.md) |
| Restart, rotation and replay | Restart the API with the same isolated database and keys, and force-stop and relaunch the acceptance APK. Restore its test session from secure storage, access the protected profile and rotate twice (200 each, same family). Keep the spent credential only in test process memory for the replay check. Replaying the oldest spent token returns `401 REFRESH_TOKEN_REUSED`. The latest access and refresh credentials are denied (401) and device trust remains valid. |
| Trusted return and sign-out | Request the second Google ID token using a fresh challenge. Confirm the same `ACTIVE` account continues to device proof. Present the saved device handle and sign the fresh challenge with the original key. Confirm a new session and no additional OTP. Bearer-only sign-out returns 204. Protected access and refresh are subsequently denied (401). Verify the selected session and device trust are revoked. |
| Database and cleanup | Expect one Student, one Google identity, two consumed Google sign-in challenges, one unused mismatch challenge, two restricted flows, one registration OTP lifecycle, one device, two session families and two consumed refresh digests. Both families are revoked at completion. Save aggregate evidence, then stop the isolated API, remove the disposable container and verify its removal. Clear the acceptance APK's test state and temporary credentials. |

Paths in the table are relative to `/api/v1`. Wrong audience, unapproved presenter, invalid or expired Google assertions, cross-account and wrong-key device proof, account conflicts, concurrent replay, and new-device OTP are covered by controlled fixtures. This approval scope uses one account and one device, so a live second-device OTP or live cross-account case needs separate approval. First Admin, persistent institutional policy, R2, physical-phone LAN and Flutter acceptance remain separate.

#### Google and trusted-device Run-001 outcome

On November 27, 2026, the approved live attempt stopped before provider exchange. The standalone APK verified anonymous HTTPS on its dedicated emulator and the isolated API returned HTTP `201` for two Google challenges. The APK ended at `STOPPED` and displayed the anonymous profile 401. The API received no provider exchange and neither challenge was consumed. Google ID-token issuance and the precise Credential Manager failure were unconfirmed. The run ended without a retry.

There were zero Gmail send attempts, OTP challenges, users, Google identities, restricted flows, trusted devices, full sessions and consumed refresh digests. The disposable loopback MySQL schema successfully applied V1–V6 and contained one synthetic institutional policy fixture with zero first-Admin provisions. The exact container was removed, the emulator stopped and the disposable TLS and JWT private keys were deleted. The approved budget was not carried forward to a new run.

#### Google diagnostic Run-002 outcome

The rebuilt standalone APK passed its anonymous HTTPS check against a fresh disposable MySQL schema with Flyway V1–V6. The launcher stopped at the transition to the Google-enabled phase. PowerShell updated the script-scope phase while the launcher guard read its local phase, so the guard rejected the transition. The Google picker was never opened for this run. No Credential Manager milestones, Google token requests, backend Google challenges or exchanges were recorded. SMTP stayed disabled.

Docker confirmed removal of the exact disposable database container. The isolated HTTPS listener and the dedicated emulator were stopped, and both temporary private key files were removed. Persistent ports 3308 and 3309 were untouched.

The local launcher now shares its phase and API process handle between helper functions and the control loop. Its cleanup waits for Docker auto-removal to finish and removes temporary keys even if the Docker inventory check fails. Nine offline regression cases passed. A separate smoke run with synthetic client IDs applied Flyway V1–V6 and returned the expected anonymous 401 before and after enabling the Google verifier. All authentication and onboarding counts were zero. The container, temporary keys and active-run marker were removed. Run-003 requires separate live approval.

#### Google diagnostic Run-003 outcome

The separately approved diagnostic passed through restricted onboarding on November 27, 2026. The signed standalone APK returned the expected anonymous HTTPS 401 on the dedicated Google Play emulator. The sanitized Android events recorded one Credential Manager dispatch, a successful callback, token parsing, exchange start and `ONBOARDING_PASSED`. The app stopped at `PROFILE`.

The disposable API issued two Google challenges with HTTP 201. In order, the three submissions of the same token returned HTTP 401 for nonce mismatch, HTTP 200 for restricted exchange and HTTP 401 for replay of the consumed challenge. The restricted credential read `/api/v1/me/onboarding` with HTTP 200 and received HTTP 403 on `/api/v1/me/profile`. The database recorded two challenges, one consumed challenge, one Google identity, one provisional user and one restricted flow. Active students, OTP challenges, devices, full sessions and refresh history remained at zero.

SMTP remained disabled. The disposable loopback MySQL database applied Flyway V1–V6, and Docker confirmed removal of the exact container. The isolated API stopped, the temporary key files and run marker were removed, and the standalone app's test data was cleared before stopping the dedicated emulator. Ports 3308 and 3309 were untouched. OTP, device proof and session acceptance require their own live scope.

#### Run-004 approval scope

Use the same signed acceptance APK and one dedicated Google Play emulator. The proposed Google project is `unispace-515722`. The operator selects `sthit312@gmail.com` for both sign-in steps. Reuse the verified Web audience and Android presenter and the existing Gmail sender `sthit312@gmail.com`. The sole OTP recipient is `thwinhtoo.n68@rsu.ac.th`. Use a fresh disposable MySQL 8.4 schema with Flyway V1–V6 and the synthetic `ST1001` policy fixture. Bind MySQL to a dynamically selected loopback port outside 3308 and 3309. The app imports the isolated HTTPS certificate and verifies the `10.0.2.2` hostname and anonymous 401 before enabling Google or SMTP.

| Stage | Maximum authorized operations and expected evidence |
|---|---|
| Google and profile | Two Google ID-token requests total, three Google challenge issuances and four provider exchanges. The first token exercises nonce mismatch, restricted exchange and replay. The second token is reserved for trusted return. Save the synthetic personal details and Student ID once. |
| Gmail registration | One registration OTP issue and send attempt to the named university inbox, then one verification. The operator enters the received code on the device within ten minutes and while the restricted flow remains valid. Confirm one verified active Student and zero devices or full sessions. Restart the API with SMTP disabled and the same keys and database before enrollment. |
| Initial enrollment | One device challenge start, one key registration, and three proof submissions. The Android Keystore signs the issued bytes. Confirm wrong-signature rejection, one successful proof and JWT session issuance, and rejection of the repeated proof. |
| Restart and refresh | Restart the API with the same database and keys and force-stop and reopen the APK. Verify protected access with the restored session. Use two successful refresh rotations, one deliberate spent-token replay and one rejected refresh using the revoked successor. Verify protected access is denied after replay. |
| Trusted return and sign-out | Use the second Google request for the same account. Use one device challenge start and one proof with the original key. Sign out once and verify access denial and one rejected refresh using that session's refresh credential. Expected totals are two device challenge starts, four proof submissions, five refresh submissions and one sign-out. |
| Evidence and cleanup | Record route/status, sanitized app milestones and aggregate state only. Expect one active Student, one Google identity, two restricted flows, one verified OTP, one revoked device, two revoked session families and two consumed refresh digests. Clear test app data and remove the disposable database and temporary secrets. |

The local launcher carries forward the Run-003 phase and cleanup fixes. Its mail guard limits the Gmail delegate to one attempt on the registration endpoint for the named recipient, even if that attempt fails. Operator stops are required at the first unexpected result and at the end of the approved journey. A failed or expired step, second OTP, new-device enrollment, and retries require separate approval.

On November 28, 2026, preparation passed 52 focused backend tests on disposable MySQL, with zero failures, errors or skips. Six mocked launcher checks covered its four readiness phases, missing OTP or proof evidence, duplicate enable, and protected-port rejection. Two mail-guard checks used fake delegates. Two checks on a disposable Android emulator in airplane mode verified P-256 signing against the exported public key and encrypted session readback and clearing. A separate HTTPS smoke run used synthetic configuration and recorded only two anonymous profile 401 responses. Its disposable database, temporary keys and run marker were removed. The signed acceptance APK is byte-identical to Run-003. The full 383-test backend checkpoint was preserved and was not rerun during preparation.

#### Run-004 outcome

The approved live attempt on November 28, 2026 stopped on the single profile submission. Android passed anonymous HTTPS, acquired one Google ID token and completed the expected two challenges and three exchanges (`401`, `200`, `401`). The restricted token accessed onboarding (`200`) and was denied the protected profile (`403`). The subsequent `PUT /api/v1/me/onboarding/profile` returned `400 STUDENT_ID_INVALID`. The status code alone does not distinguish input validation from policy matching, and the submitted field value was not retained as evidence.

Gmail received no send attempt and there was no OTP challenge or verification. Device enrollment, session issuance, restart, rotation, replay and sign-out were not reached. The disposable schema applied V1–V6 and recorded one provisional user, one Google identity, one restricted flow and the disposable policy fixture. Active students, devices, sessions and first-Admin provisions remained at zero. Docker confirmed removal of the exact container. The isolated API stopped, temporary keys and the run marker were removed, and the standalone app's test data was cleared before stopping the emulator. There was no retry. A further live attempt requires separate approval.

#### Run-005 registration preparation

Run-004 retained an HTTP status and problem code, a count of one policy row and a post-error screen check that did not verify `ST1001`. Those records do not establish the submitted field value or the stored policy bytes from that run. The original launcher SQL specified `^ST1001$` and `rsu.ac.th`. A new anonymous preflight passed a byte-exact readback of that pattern and confirmed the single configured domain in disposable MySQL. The launcher aborts before Google or SMTP can be enabled if this check fails.

The controlled onboarding test reproduces `400 STUDENT_ID_INVALID` with mismatched inputs under the intended policy and with `ST1001` under a different disposable policy. After restoring `^ST1001$`, the exact synthetic profile returns 200 and reads back as `EMAIL_REQUIRED`. Rejected submissions keep the account at `PROFILE_REQUIRED` and prevent OTP creation. The valid submission permits one OTP issue to the in-memory mailbox and successful verification through the normal routes. Production validation remains unchanged.

For Run-005, have the operator fill the four visible fields without submitting, then use the local `profile-input-evidence` check. It compares the Android fields with the approved synthetic inputs and records only a match result. Proceed with the single submission after this check passes. Use the existing Run-004 limits and separate live approval.

#### Run-005 outcome

The approved attempt on November 28, 2026 passed host HTTPS and confirmed the exact `^ST1001$` pattern and sole `rsu.ac.th` domain after applying Flyway V1–V6. The signed standalone APK's automated preflight tap did not result in an Android request. The screen remained at `SETUP` with `HTTPS has not been checked`, and the access log contained only the host probe. The run stopped at that result without a retry. The four Android profile fields were never reached.

Google and SMTP remained disabled. All authentication, OTP, device and session counts were zero. Docker confirmed removal of the exact disposable database container. The API stopped, temporary keys and the run marker were removed, and standalone app data was cleared before stopping the emulator. Ports 3308 and 3309 were untouched.

#### Run-006 outcome

The operator manually verified HTTPS and reported the expected anonymous 401. The isolated backend independently recorded the additional Android 401 after its host probe. Flyway V1–V6 and exact disposable policy readback passed. Google and scoped SMTP were enabled only after both sides confirmed preflight. One Google ID-token request, two challenges and three exchanges passed through restricted onboarding, including nonce mismatch and replay rejection.

The pre-submission check found a mismatch at the first visible profile field and recorded no field contents. The run stopped before the profile submission. No OTP was sent or verified, and device and session stages were not reached. The disposable database contained one provisional user, one Google identity and one restricted flow. Docker confirmed removal of the exact container. The API and emulator stopped, temporary keys and the run marker were removed, and standalone app data was cleared. Ports 3308 and 3309 were untouched.

#### Run-007 outcome

The operator confirmed the manual Android HTTPS 401, which the isolated API corroborated. Flyway V1–V6 and exact disposable policy readback passed. After one user-initiated Google request, the APK recorded `TOKEN_PARSED`, `EXCHANGE_STARTED` and `TRANSPORT_FAILED`. The API logged two challenge issuances with HTTP 201 and one provider exchange with HTTP 401. There was no successful exchange, and neither challenge was consumed. The available evidence does not identify the failing transport operation or confirm the 401 problem code.

The run stopped without a retry. No user, identity, flow, profile submission, OTP, device or session was recorded. Docker confirmed removal of the exact disposable container, the isolated API and dedicated emulator stopped, temporary keys and the run marker were removed, and standalone app data was cleared. Ports 3308 and 3309 were untouched.

The first submission targeted the deliberately mismatched challenge. Run-007 retained only the HTTP status and coarse Android outcome, so the exact 401 problem code and failing I/O operation remain unconfirmed. On the same Android image, the previous APK completed a full `401 AUTH_NONCE_MISMATCH` → `200` → `401 AUTH_CHALLENGE_INVALID_OR_EXPIRED` sequence against a controlled HTTPS fixture. It misclassified a truncated 401 response as an HTTP rejection by swallowing the read error. That defect does not establish the cause of Run-007's observed `TRANSPORT_FAILED`.

The rebuilt APK preserves I/O errors from the HTTP error stream and records the exchange step, verified response status and expected code, or exception class. It keeps the same package and signer. Four Android checks passed for the complete exchange, unexpected and malformed 401s, true transport interruptions, and rejection of an unrelated TLS certificate. Thirty focused backend checks passed with zero failures, errors or skips on controlled fixtures. The full 383-test checkpoint was preserved and was not rerun.

#### Run-008 outcome

On November 28, 2026, the operator confirmed the manual Android HTTPS 401 and the isolated backend independently recorded it. One user-initiated Credential Manager request returned one parsed Google ID token. Two challenges returned 201. The APK verified `401 AUTH_NONCE_MISMATCH`, `200` for restricted exchange, and `401 AUTH_CHALLENGE_INVALID_OR_EXPIRED` for consumed-challenge replay. The backend confirmed the same statuses, restricted onboarding returned 200, and the protected profile returned 403. No exception milestone was recorded.

The app stopped at `PROFILE`. The disposable MySQL database applied Flyway V1–V6 and recorded one provisional user, one Google identity, one restricted flow and one consumed challenge. SMTP stayed disabled. No profile submission, OTP, device or session operation occurred. Docker confirmed removal of the exact database container, the API and dedicated emulator stopped, standalone app data was cleared, and temporary keys and the run marker were removed. Ports 3308 and 3309 were untouched.

#### Run-009 proposed full acceptance

Run-008 is the live Google checkpoint. Its disposable user and restricted flow were removed at cleanup. Run-009 starts from a fresh isolated schema and repeats the approved Google exchange to obtain a fresh restricted flow. Use the unchanged signed Run-008 APK, one dedicated emulator and the same Google project, Google account, Gmail sender and university inbox listed under Run-004. The disposable policy must read back as `^ST1001$` and the sole domain `rsu.ac.th` before any live operation.

Every Android button tap is manual. The local device helper's manual mode opens the app without pressing Verify HTTPS and rejects commands that would tap downstream buttons. Capture the operator's anonymous HTTP 401 confirmation and the additional anonymous 401 in the isolated API access log before enabling Google and scoped SMTP. After Google succeeds, enter `B10`, `Acceptance`, `ST1001` and `thwinhtoo.n68@rsu.ac.th`. Leave the form untouched between the field check and the one confirmed Save action. The read-only check requires all four values, verifies that no profile or OTP request has reached the isolated API and reports only mismatched field labels.

The limits are two Google ID-token requests, three Google challenges, four provider submissions, one profile submission, one registration OTP send attempt, one verification, two device challenge starts, one key registration, four proof submissions, five refresh submissions and one sign-out. Confirm OTP delivery and enter the code directly in the app. Restart the API with SMTP disabled before enrollment, then restart the API and APK after initial issuance to verify session restoration. Capture only status, sanitized diagnostics and aggregate state. Stop at the first unexpected result or verified sign-out, and remove the disposable database, app data and temporary keys.

Readiness checks passed on November 28, 2026. Thirty-two focused profile, OTP, device and session backend tests passed with zero failures, errors or skips. All four disposable MySQL containers were removed. Seven launcher checks and five manual profile checks passed, including alternate inbox, similar Student ID and hidden-field rejection. The local OAuth and Gmail records passed offline verification. The Run-008 APK hash and signature matched. The full 383-test checkpoint was preserved and was not rerun.

#### Run-009 outcome

Run-009 passed the approved full Android Google-first authentication journey on November 28, 2026. The operator manually verified anonymous Android HTTPS (`401`), then completed both Google selections. After the first Google callback, the app verified nonce mismatch (`401`), restricted exchange (`200`), replay rejection (`401`), onboarding access (`200`) and restricted profile denial (`403`). The read-only check verified all four profile inputs before the single profile submission (`200`). Gmail accepted one registration OTP (`201`) and the operator verified it in the app (`200`). The backend recorded an active verified Student, with no device or full session at that point.

SMTP was disabled before device enrollment. The APK registered one Android Keystore P-256 key. The backend rejected the invalid signature (`400`), issued the initial JWT session after valid proof (`200`), and denied the repeated proof (`401`). After both the API and APK restarted, the restored credential accessed the protected profile (`200`) before refreshing. Two rotations returned `200`, replay of the spent refresh credential revoked the family (`401 REFRESH_TOKEN_REUSED`), and its successor and protected profile access were denied (`401`).

The second Google exchange and trusted-device proof both returned `200`. Sign-out returned `204`, and the returned session's access and refresh credentials were denied (`401`). The app finished at `COMPLETE` with no stored session. The final disposable state recorded one active Student, one Google identity, two restricted flows, one consumed OTP, one revoked device, two revoked session families and two consumed refresh digests. The run used two Google requests, three challenges, four exchanges, one profile submission, one OTP send and verification, two device challenge starts, one key registration, four proof submissions, five refresh submissions and one sign-out.

Flyway V1–V6 applied to a dynamically bound loopback MySQL 8.4 container. Docker confirmed removal of that exact container. The API and emulator stopped, and standalone app data, temporary keys and the run marker were removed. Ports 3308 and 3309 were untouched. The 383-test backend checkpoint was preserved. This run completes isolated Android Google-first B10 authentication acceptance. Physical-phone LAN, Flutter integration, new-device OTP and first-Admin acceptance remain separate.

Use an authenticated SMTP provider that supports STARTTLS on the selected port. The existing sender requires STARTTLS and validates the server hostname. The recipient comes from the registration flow. Obtain approval for the university test mailbox and actual test sends. Confirm the effective institutional policy first, then check inbox delivery, successful verification, wrong-code rejection, 10-minute expiration, 60-second cooldown, replacement invalidation and fifth-failure invalidation. Verify no secret leakage in logs and no activation after failed delivery or verification.

#### Windows SMTP settings

Brevo is an option for local development with a dedicated SMTP key and an authorized From address on a verified sending domain. Copy the SMTP login shown under **Settings → SMTP & API → SMTP** and generate a key for B10. Confirm in the provider dashboard that the relay can deliver to the selected university mailbox. [Brevo SMTP setup](https://developers.brevo.com/docs/supabase-smtp-integration)

| API process variable | Brevo value |
|---|---|
| `UNISPACE_AUTH_OTP_SMTP_HOST` | `smtp-relay.brevo.com` |
| `UNISPACE_AUTH_OTP_SMTP_PORT` | `587`, also the adapter default |
| `UNISPACE_AUTH_OTP_SMTP_USERNAME` | SMTP login shown in Brevo |
| `UNISPACE_AUTH_OTP_SMTP_PASSWORD` | Dedicated Brevo SMTP key |
| `UNISPACE_AUTH_OTP_SMTP_FROM` | Exact verified sender email address |

Postmark also supports STARTTLS on `smtp.postmarkapp.com:587`. Enable SMTP for the server, generate a transactional message stream SMTP token, and use its access key and secret key as the login and password. Verify the From address or domain. For a dedicated Gmail mailbox, use `smtp.gmail.com:587`, its full address for login and From, and an app password if account policy permits it. [Postmark SMTP setup](https://postmarkapp.com/developer/user-guide/send-email-with-smtp) · [Google SMTP setup](https://knowledge.workspace.google.com/admin/gmail/send-email-from-a-printer-scanner-or-app) · [Google app passwords](https://support.google.com/accounts/answer/185833)

Keep the host variable absent until the live run is approved. The host enables the sender for registration and new-device OTP. The adapter uses `UNISPACE_AUTH_OTP_SMTP_*` process settings, requires authentication and a successful STARTTLS upgrade, verifies the server certificate and hostname, and disables SMTP debug output. Keep the existing OTP HMAC key in its own DPAPI record.

To store the SMTP key, run the following as the Windows user who owns the existing B10 DPAPI directory. `Read-Host` masks the input. Keep the record outside Git.

```powershell
$b10SmtpRecord = Join-Path $env:LOCALAPPDATA 'UniSpace\B10\UNISPACE_AUTH_OTP_SMTP_PASSWORD.dpapi'
$b10SmtpSecret = Read-Host 'Dedicated B10 SMTP key' -AsSecureString
try {
    if ($b10SmtpSecret.Length -eq 0) { throw 'An SMTP key is required.' }
    $b10SmtpSecret | ConvertFrom-SecureString | Set-Content -LiteralPath $b10SmtpRecord -ErrorAction Stop
} finally {
    $b10SmtpSecret.Dispose()
}
```

After approval, use a fresh PowerShell session to load the settings for the isolated test process. The example uses Brevo. Close the session after the run to discard the process settings. Supply the approved recipient through the registration flow.

```powershell
$b10SmtpLogin = Read-Host 'Brevo SMTP login'
$b10SmtpFrom = Read-Host 'Approved verified From address'
if ([string]::IsNullOrWhiteSpace($b10SmtpLogin) -or [string]::IsNullOrWhiteSpace($b10SmtpFrom)) {
    throw 'The SMTP login and From address are required.'
}
$b10SmtpRecord = Join-Path $env:LOCALAPPDATA 'UniSpace\B10\UNISPACE_AUTH_OTP_SMTP_PASSWORD.dpapi'
$b10SmtpSecret = Get-Content -LiteralPath $b10SmtpRecord -ErrorAction Stop | ConvertTo-SecureString -ErrorAction Stop
try {
    if ($b10SmtpSecret.Length -eq 0) { throw 'An SMTP key is required.' }
    $env:UNISPACE_AUTH_OTP_SMTP_USERNAME = $b10SmtpLogin
    $env:UNISPACE_AUTH_OTP_SMTP_FROM = $b10SmtpFrom
    $env:UNISPACE_AUTH_OTP_SMTP_PASSWORD = [Net.NetworkCredential]::new('', $b10SmtpSecret).Password
    $env:UNISPACE_AUTH_OTP_SMTP_PORT = '587'
    $env:UNISPACE_AUTH_OTP_SMTP_HOST = 'smtp-relay.brevo.com'
} finally {
    $b10SmtpSecret.Dispose()
}
```

Run the local adapter tests with `./mvnw.cmd -B -ntp test "-Dtest=SmtpRegistrationEmailSenderTests"`. The fixtures use synthetic environment values and loopback only. They verify activation, required settings and refusal to authenticate or transmit a message when STARTTLS is unavailable. For a live test, record the sender, recipient, disposable target, maximum send count and cases before running. The persistent B10 instance was last observed without an effective institutional policy.

#### Isolated Gmail registration OTP pilot

The first proposed run covers one send attempt from the explicitly approved Gmail sender to one explicitly approved university test mailbox, followed by one verification using the code received in that inbox. The run uses the existing SMTP adapter with `smtp.gmail.com:587` and required STARTTLS. The login and From address must match the approved sender. Use the app password and sender address from their existing B10 DPAPI records.

The harness starts a disposable MySQL 8.4 container with Flyway V1–V6 in the `b10_smtp_acceptance` schema. It checks that the MySQL binding is loopback on a selected port other than 3308 or 3309. It creates a synthetic Student, restricted registration flow and fixture policy for the approved mailbox domain in that schema. It invokes the existing onboarding and OTP routes through the Spring Security filter chain. The acceptance result requires HTTP `201` for issuance, a code confirmed from the approved inbox, HTTP `200` for verification, an `ACTIVE` verified Student and zero full sessions. Testcontainers removes the disposable container at teardown.

Run these checks before live approval. The scope and adapter tests use synthetic values. The onboarding dry run captures the OTP in memory and disables the SMTP adapter even if SMTP settings are present in the environment.

```powershell
.\mvnw.cmd -B -ntp test '-Dtest=B10SmtpScopeTests,SmtpRegistrationEmailSenderTests'
.\mvnw.cmd -B -ntp test '-Dunispace.mysql.tests=true' '-Db10.smtp.mode=offline' '-Dtest=B10SmtpAcceptance'
```

On November 27, 2026, Maven passed all 10 focused checks with zero failures, errors or skips. The onboarding dry run used disposable MySQL 8.4.11 on loopback, applied V1–V6, and completed registration OTP verification with the in-memory mailbox. Docker confirmed the disposable container was removed.

After the sender, recipient and exact scope are approved, use a fresh interactive Windows PowerShell session owned by the B10 user. Load `UNISPACE_AUTH_OTP_SMTP_USERNAME` and `UNISPACE_AUTH_OTP_SMTP_PASSWORD` from their DPAPI records into the process environment. Set `B10_SMTP_APPROVED_SENDER` and `B10_SMTP_APPROVED_RECIPIENT` to the exact approved addresses in that same process. The harness supplies the fixed Gmail host, port and From address for this test context. Run only this class, without Maven debug output or shell tracing.

```powershell
.\mvnw.cmd -B -ntp test '-Dunispace.mysql.tests=true' '-Db10.smtp.mode=gmail-live' '-DforkCount=0' '-Dtest=B10SmtpAcceptance'
```

The test requires an interactive Java console before sending. When prompted, confirm the message arrived at the approved recipient with the approved From address and enter its six-digit code into the masked console prompt within the existing 10-minute window. Record the test outcome and cleanup status. Keep the OTP and app password out of the run notes. Close the session after the run. A timeout, delivery failure or failed verification ends the run. A resend or rerun requires new authorization. New-device OTP, live Google sign-in, the persistent B10 instance and first-Admin provisioning are outside this scope.

On November 27, 2026, the approved pilot made one SMTP send attempt through the registration route. The adapter reported a redacted delivery failure and the route returned HTTP `503 EMAIL_SERVICE_UNAVAILABLE`. Gmail acceptance and inbox delivery remain unconfirmed. The test ended before the OTP prompt and verification. Maven executed one live case with one failure, zero errors and zero skips. The disposable loopback MySQL schema reached V6, and Docker confirmed the container was removed. The run consumed its single approved attempt.

A no-send diagnostic confirmed the original DPAPI preflight completed. Both saved records decrypted under the B10 Windows account, and the sender matched the configured Gmail login and From address. The saved app password failed Google's 16-character check after whitespace removal. A Java probe resolved `smtp.gmail.com`, connected to TCP port `587`, negotiated STARTTLS with TLS 1.3, verified the Gmail certificate and hostname, and received an AUTH advertisement. The diagnostic stopped before authentication. The original failure detail was redacted, so the exact SMTP stage in that run remains unconfirmed. Replace only the SMTP password DPAPI record with a freshly generated app password entered without grouping spaces. [Google app passwords](https://support.google.com/accounts/answer/185833)

The replacement DPAPI credential contained 16 characters without whitespace, and Gmail accepted it in an authentication-only STARTTLS check. On November 27, 2026, the separately authorized Gmail Run-002 passed. Gmail accepted the one registration email and the issued code from the approved university inbox was entered at the masked console prompt. The registration API returned HTTP `200`, marked the synthetic Student `ACTIVE` with a verified email, and created zero full sessions. Disposable loopback MySQL applied Flyway V1–V6, and Docker confirmed removal of the exact container. Maven passed one live case with zero failures, errors and skips.

### R2 and ClamAV

Confirm `unispace-dev` is available in the intended Cloudflare account, or select an approved development bucket. Keep its public development URL and public custom domains disabled. Create Object Read & Write credentials scoped to that bucket. The adapter derives `https://<account-id>.r2.cloudflarestorage.com` and uses region `auto` and path-style S3 requests. Use dedicated harmless fixtures and obtain separate approval for R2 writes and deletes. Check multipart creation, short-lived part authorization, authoritative parts and resume, completion and metadata, scoped GET and Range, cancellation, deletion and orphan cleanup. [Cloudflare R2 S3 setup](https://developers.cloudflare.com/r2/get-started/s3/) · [Cloudflare R2 presigned URLs](https://developers.cloudflare.com/r2/api/s3/presigned-urls/)

The Windows B10 launcher reads the project-root `.env.r2` as data. Git ignores this file. Keep the four settings below in that local file. Use one assignment per line. The launcher accepts blank lines, full-line comments and optional matching quotes around values.

| Local setting | Backend process setting |
|---|---|
| `R2_ENDPOINT` | `UNISPACE_UPLOADS_R2_ACCOUNT_ID`, extracted from the standard HTTPS account endpoint |
| `R2_BUCKET` | `UNISPACE_UPLOADS_R2_BUCKET`, with approved value `unispace-dev` |
| `R2_ACCESS_KEY_ID` | `UNISPACE_UPLOADS_R2_ACCESS_KEY_ID` |
| `R2_SECRET_ACCESS_KEY` | `UNISPACE_UPLOADS_R2_SECRET_ACCESS_KEY` |

Run the read-only check from the project root. It uses a signed S3 `HeadBucket` request and reports the HTTP status. If the bucket entry differs from `unispace-dev`, it checks only the approved bucket and returns an error for the local configuration mismatch.

```powershell
powershell.exe -NoProfile -ExecutionPolicy RemoteSigned -File .\scripts\b10-r2.ps1
```

To supply the credentials to a new B10 API process, load the B10 DPAPI settings, start the approved services and ensure the API port is free as described above. Run this in place of the plain Java startup command. The launcher passes R2 settings only to the Java child process and forces uploads off for this verification stage.

```powershell
$env:B10_MYSQL_ROOT_PASSWORD = $null
powershell.exe -NoProfile -ExecutionPolicy RemoteSigned -File .\scripts\b10-r2.ps1 -Start
```

The official ClamAV 1.4 LTS image runs clamd and FreshClam. B10 bounds stream size, scan time and concurrency. Stream and top-level file limits cover the backend's 1,000,000,000-byte video limit. ClamAV reports supported limit violations and encrypted content as detections. The Java adapter requires an explicit CLEAN verdict. Verify PING, current signature version and date, a clean fixture, the standard EICAR signature through local INSTREAM, timeout, unavailability and restart recovery. Keep EICAR local. Use allowed harmless document and media fixtures in R2. Check publication remains blocked when scanning fails or file size or type is invalid. [ClamAV Docker](https://docs.clamav.net/manual/Installing/Docker.html) · [Clamd protocol](https://docs.clamav.net/manual/Usage/ClamdProtocol.html)

#### Isolated R2 acceptance readiness

Run the explicit readiness test with Docker Desktop and B10 clamd available on loopback.

```powershell
.\mvnw.cmd -B -ntp test "-Dunispace.mysql.tests=true" "-Dtest=B10R2AcceptanceEnvironment#verifiesScopedStorageAndSyntheticAccountsThroughNormalAuthorization"
```

The test starts a fresh MySQL 8.4 container on a selected loopback port other than 3308 or 3309. It checks the binding before Spring connects. It uses two synthetic Student identities, a dedicated channel, test-only RSA signing material, the standard authorization filters and in-memory storage. The test-only runner is scoped to `uploads/b10-r2-acceptance/run-002/`. ClamAV scans locally through the existing Java adapter. The default readiness mode has no live R2 client.

The readiness test passed after adjusting the test-only advisory lock name to fit MySQL's 64-character limit. It verified denial for an anonymous caller and a nonmember, publication after the local scan, a channel member's download grant, and in-memory deletion. The full backend regression passed all 356 tests with no failures, errors or skips. The R2 preflight found zero objects and zero incomplete multipart sessions under the approved prefix. All three synthetic PDFs passed a separate loopback ClamAV scan. The preflight and readiness steps created no R2 resources. [MySQL locking functions](https://dev.mysql.com/doc/refman/8.4/en/locking-functions.html)

The approved live run uses that exact prefix in `unispace-dev`. Recheck both object and incomplete multipart listings for emptiness immediately before the run. Live storage must enforce the prefix and the exact recorded keys and multipart IDs before any write or cleanup. The approval covers three synthetic test keys, four successful part PUTs, at most two completions, and one additional empty multipart session on the cancellation key. A changed scope needs separate approval.

#### Run-001 result and compatibility proposal

The connected, write-disabled probe verified the actual R2 adapter behind the test scope guard and measured a 52-character MySQL advisory lock. The live run repeated the empty-prefix check and then stopped on the first initialization. R2 created one empty multipart session and returned a 343-character opaque ID. The test guard and the application both limit IDs to 255 characters, and `upload_sessions.storage_upload_id` is `VARCHAR(255)`. The run sent zero part PUTs and completed zero objects. Resume, scanner recovery, signed downloads, Range, and the planned cancellation and orphan cases were not reached.

Repeated prefix listings returned different opaque handles for the same key and initiation time. For the separately approved recovery, a direct `ListParts` request returned HTTP 200, echoed the complete recorded ID and exact key, and listed zero parts. Aborting that exact session returned HTTP 204. Independent final listings returned zero objects and zero incomplete sessions in the approved prefix.

All five dry checks and the connected probe passed. The post-attempt full regression passed all 356 tests with zero failures, errors and skips. The probe, live attempt and regression used disposable MySQL. Run-001 is closed and any new live attempt requires separate approval.

The approved compatibility change adds forward-only V6. It widens `upload_sessions.storage_upload_id` to nullable `VARCHAR(1024)` with its existing binary collation. Application validation uses the matching character limit and rejects missing, blank, whitespace-bearing, control-character, malformed Unicode, and oversized values. Accepted identifiers are preserved exactly. The acceptance journal records the complete returned value as Base64-encoded UTF-16BE code units before validation. A rejected value stays available for authorized manual recovery.

The backend verifies a recorded key and complete ID through `ListParts` before aborting it. Listing-only sessions remain pending for lifecycle expiry or separately authorized recovery. The acceptance runner reconciles changing listing handles by comparing counts at each key with independently verified recorded sessions. An extra session stops the run unless the runner created and recorded it within the approved scope. V6 rollout to persistent MySQL and any new live attempt require separate approval.

Disposable MySQL verified clean V1–V6 installation and a populated V5-to-V6 upgrade. The upgrade retained existing data and NULLs. The tests round-tripped 343- and 1024-character IDs, verified exact part authorization, resume and abort, and rejected mismatched, malformed or unconfirmed recovery inputs. All 80 focused cases and all 374 full-regression cases passed with zero failures, errors or skips. The full run retained all 356 baseline tests. Its Surefire fork shutdown deadline was reached after the tests, while Spring was closing a Hikari connection pool. Maven reported BUILD SUCCESS.

#### Run-002 isolated live R2 acceptance

On November 27, 2026, the 11 dry checks and the write-disabled R2 probe passed. The probe verified the exact-prefix guard and a 52-character MySQL advisory lock. Immediately before writes, the live runner required empty object and multipart listings under `uploads/b10-r2-acceptance/run-002/` in `unispace-dev`. All three isolated processes used disposable loopback MySQL with Flyway V1–V6, and their containers were removed.

| Test | Run-002 evidence |
|---|---|
| Multipart and resume | `b10-resume.pdf`, upload 1 and file 1. The same idempotency key returned the original upload. A new test client saw the confirmed 8 MiB part and sent only the final 512 KiB. The 8,912,896-byte object completed with verified size, MIME type, marker and ETag. |
| Authorization, signed downloads and Range | Anonymous upload returned 401 and nonmember upload returned 403. A nonmember download grant was denied. The authorized full download matched the fixture SHA-256. A signed request for bytes 0–1023 returned HTTP 206 with the expected `Content-Range` and bytes. Unsigned and expired signed requests were denied. |
| ClamAV outage and recovery | `b10-scan-retry.pdf`, upload 2 and file 2. The isolated scanner route reported `VERIFICATION_UNAVAILABLE` and the file stayed unpublished. Restoring its route to local ClamAV completed clean verification and publication. |
| Cancellation | `b10-cancel.pdf`, upload 3. After one part PUT, the backend aborted the recorded session and left the extra empty session pending. The runner verified and aborted that separately recorded ID under the same key lock. Cleanup finished, further part authorization was denied, and no completed object existed. |
| Final cleanup | The two completed fixtures went through Trash and permanent deletion using their recorded keys and verified markers and ETags. The journal recorded three keys, four multipart initiations, four successful part PUTs, two completions, two exact-ID aborts and two deletions. All four complete 343-character multipart IDs were recoverable from the journal. Independent signed listings confirmed zero objects and zero incomplete sessions. |

The post-run regression passed **374/374** with zero failures, errors or skips across 30 disposable MySQL ports. Surefire reached its fork shutdown deadline after the tests. The thread dump shows Spring waiting for Hikari pool shutdown while the pool's connection-creation worker was backing off after a closed connection. Maven reported BUILD SUCCESS.

Run-002 is closed. The result verifies isolated backend storage and scanner behavior. Normal B10 uploads remain disabled, and applying V6 to the persistent B10 MySQL instance still requires separate approval.

### Institutional policy and first Admin

A fresh schema has the V3 guard and needs an effective institutional policy for onboarding. The policy seed service requires a trusted deployment operator identity and a change verifier bound to the environment, operation UUID, change reference and policy fingerprint. Confirm the approved university domain and Student ID pattern before provisioning.

First-Admin readiness also requires an ACTIVE verified university account, the approved mailbox, a current trusted-device session with authentication provenance, and a separate approval record. The nominee must have neither channel membership nor pending requests. The operator service has no HTTP binding. Guard, transaction, audit, receipt and notification protections have B4 automated evidence. The repository provides authority interfaces and still requires a trusted operational adapter. [B4 milestones and dependencies](backend-progress.md#milestones-and-integration)

### Backend journeys

Verify Google, OTP, device enrollment, refresh and sign-out on approved accounts. Check current profile, authorization, membership and provider status. Exercise channel discovery, creation with the required role, membership decisions, six-seat capacity and owner succession. After real R2 and ClamAV upload acceptance, check file listing, viewing, download, rename, Trash, restore, deletion and remote cleanup. Check notification listing, unread badge, mark read, deletion and preferences. Leave any journey requiring missing credentials, accounts or privileges open. Apple Sign-In remains **DEFERRED — COMING SOON**. Flutter integration remains **0/150**.

## B10 deployment evidence

| Gate | Observed result |
|---|---|
| Persistent MySQL | MySQL 8.4.11 on the approved B10 volume. Flyway successfully applied V1–V5. The expected B10 user, schema, selected constraints and indexes, migration history and empty account and policy counts matched across the API restart. |
| Host API | The packaged `lan-dev` API was verified on loopback. The trusted HTTPS profile request returned `401 AUTHENTICATION_REQUIRED`. Actuator was denied, the default trust store rejected the development certificate and a cleartext HTTP request returned 400. |
| Android emulator | The standalone acceptance APK imported the disposable API's public certificate through the system picker and `GET https://10.0.2.2:18443/api/v1/me/profile` returned `401 AUTHENTICATION_REQUIRED`. No system certificate was installed. Flutter client trust remains unverified. |
| Physical Android LAN | Deferred until a physical Android test device is available. Then confirm the trusted Wi-Fi network, issue a certificate for the current Wi-Fi IPv4, and obtain approval for the scoped firewall rule and the named device. |
| Google and trusted sessions | Run-008 verified the live exchange. Run-009 passed the same Google checks plus registration, Android Keystore P-256 proof, restart, rotating refresh, replay revocation, trusted return and sign-out. [Run-009](#run-009-outcome) |
| University SMTP | Gmail Run-002 passed isolated registration delivery and verification. Run-009 repeated that boundary once as part of the accepted end-to-end journey. Live OTP on a new or untrusted device and persistent activation remain separate. [Gmail pilot](#isolated-gmail-registration-otp-pilot) |
| R2 | Run-002 passed isolated live acceptance on `unispace-dev`, including upload/resume, ClamAV publication, private grants and Range, cancellation, deletion and verified empty-prefix cleanup. V6 rollout and normal upload activation remain separate. |
| ClamAV | ClamAV 1.4.7 accepted a clean fixture and rejected EICAR through local INSTREAM. It was unavailable when stopped and recovered on restart. FreshClam reported signatures current at daily version 28194. The Java adapter timed out after 120 seconds during a controlled scanner pause and accepted the clean fixture after recovery. Isolated R2 Run-002 verified scanner-backed publication and recovery. |
| First Admin | The B10 database has the Administration guard and no user or policy rows. The trusted operator invocation, approved policy and change records, and verified candidate and session remain open. |

## B10 closure and handoff

**Closed for the isolated backend acceptance scope.** The user accepted Run-009 as the full standalone Android Google-first checkpoint. Freeze the acceptance APK at that checkpoint and retain its evidence for B11. The verified baseline is the November 27, 2026 full opt-in Maven run, **383 executed, 383 passed, 0 failures, 0 errors and 0 skips**. Closure uses recorded results.

| Gate | Accepted evidence | Scope carried forward |
|---|---|---|
| HTTPS | Host 401, denied external Actuator and cleartext, and app-scoped certificate trust on Android with unrelated certificate and mismatched IP SAN rejected. Run-009 verified the manual Android 401 against the isolated API. | Physical Android LAN is deferred until a physical device is available. Flutter TLS and target-environment verification remain future integration work. [HTTPS and Android](#https-and-android) |
| ClamAV | Local clean and EICAR verdicts, timeout, outage and restart recovery. R2 Run-002 withheld publication during the scanner outage and published the clean file after recovery. | Verify target scanner limits, signature operations and fail-closed behavior at rollout. [Deployment evidence](#b10-deployment-evidence) |
| Private R2 | Run-002 verified multipart resume, exact long IDs, authorized downloads and Range, unsigned and expired denial, cancellation, permanent deletion and empty object and multipart listings after cleanup. | Applying V6 to persistent B10 and enabling normal uploads are separate approved rollout actions. [R2 Run-002](#run-002-isolated-live-r2-acceptance) |
| Gmail SMTP | Run-002 and Run-009 each verified the approved registration send and inbox-code verification using disposable MySQL. | New-device SMTP OTP remains a separate acceptance case. Persistent sender and policy rollout require target authorization. [Gmail pilot](#isolated-gmail-registration-otp-pilot) · [Run-009](#run-009-outcome) |
| Android authentication | Run-009 verified Google nonce and replay checks, restricted onboarding, activation, P-256 proof, JWT issuance, session restoration after API and APK restarts, rotation, replay revocation, trusted return and sign-out. | Product Flutter integration, new or untrusted-device OTP on a separate device, and Apple and dual-provider scope remain open. [Run-009](#run-009-outcome) |

There is no unresolved defect blocking closure of the verified B10 scope. The operational capability still missing for an administered pilot is the trusted non-web policy-seed and first-Admin adapter. A disposable policy fixture and a verified Student session establish readiness evidence only. Actual initial policy and Admin provisioning require a named target, approved institutional rules, a trusted operator and change record, and a fresh eligible candidate session on that target. [Operational prerequisites](backend-progress.md#operational-policy-seed-prerequisite)

The accepted evidence maps to NFR-SEC-001 for host and emulator TLS, NFR-SEC-002/004 for protected access and authentication, NFR-SEC-005 for private R2, NFR-SEC-006 for scanner behavior, and NFR-REL-002/003 for upload recovery and incomplete-upload protection. Run-009 supplies revocation evidence for NFR-SEC-007. Authentication audit capture and retention under FR-155 remain backend release gates. The live scope supplies partial evidence for NFR-SEC-003 through Android Keystore and scoped logging. Product Flutter storage, target secret management and complete release verification remain open. [Approved NFR baseline](../requirements/UniSpace_Non_Functional_Requirements_v1_0.md)

Persistent MySQL at 3309 was last verified at V1–V5. V1–V6 passed in disposable MySQL. Keep the protected 3308 and 3309 endpoints outside B11 development and testing. Target migration, key provisioning, provider activation and physical LAN each require their own deployment authorization. [B11 plan](backend-progress.md#b11-proposed-backend-closeout-plan)

## Regression

```powershell
.\mvnw.cmd -B -ntp test "-Dunispace.mysql.tests=true"
```

The focused run passed all 17 tests. The final run passed all 356 tests with zero failures, errors and skips, including all 355 B9 cases. The suite used disposable MySQL and observed 28 dynamically assigned endpoints. The B10 profile test verifies a supplied API port, fixture-trusted HTTPS, internal health, connection to the disposable schema, Flyway V1–V5, selected constraints and protection against anonymous access. See the [progress tracker](backend-progress.md#b10-local-backend-activation) for the milestone evidence.

### Google audit regression

```powershell
.\mvnw.cmd -B -ntp -o test '-Dunispace.mysql.tests=true'
.\mvnw.cmd -B -ntp -o test '-Dunispace.mysql.tests=true' '-Db10.smtp.mode=offline' '-Dtest=B10SmtpAcceptance'
```

On November 27, 2026, the full suite executed **383 tests**, with **383 passed, 0 failures, 0 errors and 0 skips**. The existing SMTP adapter (7 cases) and B10 SMTP scope (2 cases) account for the increase from the 374-test R2 regression. The separate in-memory OTP harness executed **1 test**, with **1 passed, 0 failures, 0 errors and 0 skips**. It verified the registration code and Student activation without live mail or a full session.

The regression covered Google claim validation, nonce and challenge replay, restricted onboarding, account and provider conflicts, P-256 proof and replay, JWT authorization, persisted session restoration in a fresh Spring context, refresh replay and sign-out. Docker confirmed cleanup of the 30 disposable regression containers and the separate offline OTP container. The runs used dynamically assigned JDBC ports outside `3308` and `3309`, and the active LAN profile test and isolated OTP harness applied Flyway V1–V6. Later live evidence is recorded under [Run-009](#run-009-outcome).
