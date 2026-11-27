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

Configure Google OAuth for the actual Android package and debug signer. Enable the Google audience and presenters after verifying transport. Obtain a new backend challenge, pass its exact nonce to Google Sign-In, then exchange the signed result over HTTPS. The earlier B3 pilot used a separate Android package and reached restricted onboarding. B10 requires verification with its intended client and environment. [B3 pilot evidence](../architecture/B3/B3-LIVE-01_Google_OAuth_Pilot_Verification.md)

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
| Host API | The packaged `lan-dev` API is running on loopback. The trusted HTTPS profile request returned `401 AUTHENTICATION_REQUIRED`. Actuator was denied, the default trust store rejected the development certificate and a cleartext HTTP request returned 400. |
| Android emulator | A temporary read-only Pixel_8 emulator validated the IP SAN at `10.0.2.2:8443` with scoped development certificate trust and received `401 AUTHENTICATION_REQUIRED`. No system certificate was installed. Flutter client trust remains unverified. |
| Physical Android LAN | Deferred. Choose a trusted network and test device, issue the corresponding certificate and approve the scoped firewall rule. |
| Google | The public signing-key endpoint returned HTTPS 200. B10 still needs the Android OAuth registration, client TLS trust and live sign-in. |
| University SMTP | **ISOLATED GMAIL REGISTRATION OTP PASSED.** One approved email reached the university inbox and its code verified through the registration API. New-device OTP and persistent B10 activation remain separate. |
| R2 | Run-002 passed isolated live acceptance on `unispace-dev`, including upload/resume, ClamAV publication, private grants and Range, cancellation, deletion and verified empty-prefix cleanup. V6 rollout and normal upload activation remain separate. |
| ClamAV | ClamAV 1.4.7 accepted a clean fixture and rejected EICAR through local INSTREAM. It was unavailable when stopped and recovered on restart. FreshClam reported signatures current at daily version 28194. The Java adapter timed out after 120 seconds during a controlled scanner pause and accepted the clean fixture after recovery. Live R2 publication remains blocked. |
| First Admin | The B10 database has the Administration guard and no user or policy rows. The trusted operator invocation, approved policy and change records, and verified candidate and session remain open. |

## Regression

```powershell
.\mvnw.cmd -B -ntp test "-Dunispace.mysql.tests=true"
```

The focused run passed all 17 tests. The final run passed all 356 tests with zero failures, errors and skips, including all 355 B9 cases. The suite used disposable MySQL and observed 28 dynamically assigned endpoints. The B10 profile test verifies a supplied API port, fixture-trusted HTTPS, internal health, connection to the disposable schema, Flyway V1–V5, selected constraints and protection against anonymous access. See the [progress tracker](backend-progress.md#b10-local-backend-activation) for the milestone evidence.
