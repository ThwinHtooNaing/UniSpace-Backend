# UniSpace OCI staging deployment plan

Use a separate staging project in OCI Singapore at `/opt/unispace`. The planned mobile API origin is `https://api.thwinhtoonaing.me/api/v1`. Host Nginx terminates public TLS. A single Java 21 and Spring Boot application container runs the API and its existing workers. MySQL 8.4 and ClamAV use persistent private storage. Flutter transfers file bytes directly to a separate private Cloudflare R2 staging bucket using the existing signed grants.

This is a deployment proposal. Initial acceptance covers infrastructure, TLS, schema and recovery. B12-E notification integration and B12-F product acceptance remain separate. Every database operation in this plan targets a fresh cloud database or an isolated restore target. Protected local MySQL instances on `3308` and `3309` are outside this scope. [Backend architecture](../architecture/B1/B1_Backend_Architecture_v1.0.md) · [Database profile and migration rules](database.md) · [B12 integration handoff](b12-flutter-integration.md)

## Host and network

| Item | Staging configuration |
| --- | --- |
| Compute | OCI `VM.Standard.E5.Flex`, 4 OCPUs or 8 vCPUs, 32 GB RAM, 150 GB reported storage. Use Ubuntu 24.04 LTS x86-64. Confirm actual host versions, image architecture and available space before selecting artifacts. The supplied versions are Docker Engine 29.10.1 and Compose 5.8.1. |
| Public address and DNS | Reserve an OCI public IPv4 address for the VM. Point the DNS-only `api.thwinhtoonaing.me` A record at that address after authorization. Confirm any AAAA record has a working IPv6 path and equivalent restrictions before publishing it. Confirm the hostname is available for this staging window. |
| OCI and host ingress | Allow TCP `443` to Nginx and TCP `80` for ACME HTTP-01 and HTTP-to-HTTPS redirect. Restrict TCP `22` to approved operator CIDRs and use key-based SSH. Review the subnet security lists as well as the VM NSG because their allowed rules combine. Keep `8080`, `3306`, `3310`, MySQL X Protocol and management ports out of public ingress. |
| App and data networks | Publish Spring only on host loopback `127.0.0.1:8080`. MySQL is reachable as `mysql:3306` on an internal Compose database network. ClamAV is reachable as `clamav:3310` on a network shared with the app and has no published port. Allow ClamAV outbound signature updates and app outbound HTTPS to R2. Keep unrelated containers off these networks. |

Verify the final port map in Compose and the host socket table. Test ingress from an approved external client. Docker bridge publishing and forwarding rules are part of the exposure check. [OCI public IPs](https://docs.oracle.com/en-us/iaas/Content/Network/Tasks/managingpublicIPs.htm) · [OCI security rules](https://docs.oracle.com/en-us/iaas/Content/Network/Concepts/securityrules.htm) · [Docker port publishing](https://docs.docker.com/engine/network/port-publishing/)

## Repository baseline and staging files

The existing [Dockerfile](../../Dockerfile) builds the Spring Boot 4.2 application with Temurin 21, copies the executable JAR into a Java 21 runtime and runs it as `10001:10001`. [compose.yaml](../../compose.yaml) uses the `docker` profile, a private MySQL network, a named data volume and a loopback app port. Its development JDBC default is `REQUIRED`. [compose.b10.yaml](../../compose.b10.yaml) is the local scanner and database reference. Its host database and scanner bindings belong to that local workflow. The saved Production run configuration selects `prod` and relies on externally supplied configuration.

At implementation approval, add a separate `compose.oci-staging.yaml` with project name `unispace-oci-staging`. Reuse the service layout and the approved backend image. Define `app`, `mysql` and `clamav`, plus a manually invoked migration utility scoped to the database network. Keep staging-specific container settings, MySQL TLS configuration, the Nginx site and backup jobs under `deploy/oci-staging/` or the corresponding reviewed deployment bundle. Keep staging secrets under a protected directory created by the operator at deployment time. The existing Compose files, profiles, environment files and IDE bindings stay in their established workflows. [Docker Compose deployment guidance](https://docs.docker.com/compose/how-tos/production/)

Freeze the release input before deployment. The working tree contains local changes and untracked V7 and B11 sources. Approve the exact source manifest or immutable image, record its digest and migration checksums, and confirm it includes the expected B11 security and file metadata contracts. Build for `linux/amd64` and pin the backend, Java base, MySQL 8.4 and supported ClamAV 1.4 images used for the acceptance run. Verify the guest versions with `docker version` and `docker compose version` after host access is approved. Reproduce the build without local test artifacts, environment files or credentials in the build context.

## Runtime configuration and secrets

| Area | Required staging values and controls |
| --- | --- |
| Spring and MySQL | Set `SPRING_PROFILES_ACTIVE=prod` alone. Use `DB_HOST=mysql`, `DB_PORT=3306`, and a fresh `DB_NAME`, proposed `unispace_staging`. Supply staging `DB_USERNAME` and `DB_PASSWORD`. The `prod` profile enforces `VERIFY_IDENTITY`, disables database autocreation and defaults `DB_PROD_MIGRATIONS_ENABLED` to `false`. Keep that flag false for serving containers. |
| MySQL TLS and grants | Issue a MySQL server certificate for the actual JDBC service hostname `mysql`, including a matching subject alternative name. Mount the server certificate, CA and private key with appropriate MySQL file permissions. Require secure transport. Supply the matching CA to Connector/J through its scoped truststore settings in a mounted staging Spring configuration. Preserve public roots for R2 and other provider HTTPS. Provision separate runtime, migration and backup users with only the privileges each needs. Set root access to local administrative use and keep root credentials outside the app. |
| JWT, OTP and refresh | Supply staging `UNISPACE_JWT_ISSUER` and `UNISPACE_JWT_KEYS_KID`. Mount its RS256 3072-bit PKCS#8 signing PEM and verification JWKS read-only using `UNISPACE_JWT_KEYS_SIGNING` and `UNISPACE_JWT_KEYS_VERIFICATION`. Verify readability as UID `10001`. Generate independent random 32-byte Base64 values for `UNISPACE_AUTH_OTP_HMAC_KEY` and `UNISPACE_AUTH_REFRESH_HMAC_KEY`. Use the existing active and verification key mechanism when rotating refresh keys so consumed-token replay detection survives. |
| R2 and scanner | Reserve a separate private staging bucket, proposed `unispace-staging` if available. Disable its public development URL and public custom domains. Use a bucket-scoped Object Read & Write credential in `UNISPACE_UPLOADS_R2_ACCOUNT_ID`, `UNISPACE_UPLOADS_R2_BUCKET`, `UNISPACE_UPLOADS_R2_ACCESS_KEY_ID` and `UNISPACE_UPLOADS_R2_SECRET_ACCESS_KEY`. Use `UNISPACE_UPLOADS_CLAMD_HOST=clamav` and port `3310`. Keep `UNISPACE_UPLOADS_ENABLED=false` until the staging bucket, scanner and activation are authorized. |
| External providers and Admin bootstrap | For infrastructure smoke, omit live Google audience and SMTP configuration and set `UNISPACE_PUSH_ENABLED=false`. Supply approved staging Google client and SMTP settings only for their separate live cases. B12-E push additionally needs V7, a stable `UNISPACE_PUSH_TOKEN_KEY` and target ADC with the approved project send permission. Use the existing signed non-web policy seed and first-Admin commands only with separate target approval. |

Use a protected staging environment file for the existing environment variable bindings and read-only mounted files for keys, trust material and database client option files. Restrict file and directory access to the deployment operator and the exact runtime identity that needs each file. Manage root and backup credentials separately from the app. Use `docker compose config --quiet` when checking interpolation. Keep credentials and full Compose environment output out of evidence, command arguments and source control. [MySQL TLS configuration](https://dev.mysql.com/doc/refman/8.4/en/using-encrypted-connections.html) · [Connector/J trust configuration](https://dev.mysql.com/doc/connector-j/en/connector-j-connp-props-security.html) · [Staging provider and operator prerequisites](b12-flutter-integration.md#target-rollout-prerequisites)

Keep existing R2 object keys and signature constraints. Flutter reaches the matched R2 S3 endpoint over HTTPS. Nginx handles the small API requests that authorize transfers. Validate the signed headers and short expiry, range behavior, scanner-gated publication, cancellation and object cleanup when the staging R2 scope is approved. The B10 and B12-D evidence supplies the starting baseline. [Cloudflare R2 presigned URLs](https://developers.cloudflare.com/r2/api/s3/presigned-urls/) · [B12-D live storage evidence](backend-progress.md#b12-d-window-3-live-acceptance)

## HTTPS and trusted ingress

Issue a publicly trusted certificate for `api.thwinhtoonaing.me` using ACME. For HTTP-01, serve the challenge on port `80` and redirect other HTTP requests to HTTPS. Configure Nginx to present the full chain with TLS 1.2 and 1.3, proxy `/api/v1/` unchanged to `http://127.0.0.1:8080`, and validate renewal and reload before relying on the hostname. Verify the certificate hostname and chain with a client outside the VM and the target Flutter build. [Let's Encrypt ACME challenges](https://letsencrypt.org/docs/challenge-types/) · [Nginx proxy directives](https://nginx.org/en/docs/http/ngx_http_proxy_module.html)

Set `SERVER_FORWARD_HEADERS_STRATEGY=none` so Spring observes the actual connection peer. On the public Nginx edge, overwrite `X-UniSpace-Client-IP` with `$remote_addr` and strip client-supplied forwarded address headers. Verify the actual Nginx-to-container peer IP after Docker networking is configured. Add only that confirmed, controlled IP to `UNISPACE_AUTH_CHALLENGE_TRUSTED_INGRESS` before enabling the public challenge route. Docker forwarding may present a bridge peer address. Test that spoofed headers from an external client fail to select another rate-limit bucket. [B11 ingress guidance](b12-flutter-integration.md#target-rollout-prerequisites) · [Current header trust logic](../../src/main/java/com/unispace/identity/api/PublicChallengeSource.java)

## Health checks persistence and operations

| Component | Readiness and operation |
| --- | --- |
| Spring API | Add a staging image probe with an HTTP client available to UID `10001`. A loopback `GET /api/v1/me/profile` must return `401 AUTHENTICATION_REQUIRED` without credentials. Keep the existing Actuator denial. Verify authenticated dependencies separately after approval. |
| MySQL | Persist `/var/lib/mysql` on a named volume backed by the approved OCI disk. Use a credentialed `SELECT 1` with the stage CA and verified hostname as the container health check. Confirm schema and Flyway history before exposing the API. |
| ClamAV | Persist `/var/lib/clamav` on its own volume. Use the official image with FreshClam and a private clamd `PING` health check. Start with B10's `1000M` stream and file limits, `1900M` scan limit, two threads, 90-second scan limit and alerts for exceeded limits and encrypted content. Verify signature currency, clean and rejected controls, timeout recovery and fail-closed behavior at the approved media sizes. Keep scanner validation fixtures out of shared buckets. |
| Nginx and container lifecycle | Enable Docker and host Nginx through systemd. Use `restart: unless-stopped` for the three long-running containers and no automatic restart for migrators or restore jobs. Compose can wait for healthy dependencies at startup. Alert on a running but unhealthy container because restart policy responds to exit. Retain enough shutdown time for in-flight worker reconciliation. |
| Logging and capacity | Set bounded per-service Docker `local` log rotation, proposed `20m` × 5, and verify Nginx logrotate. Capture request path and status without raw query strings, auth headers, signed URLs or bodies. Monitor memory, CPU, disk space and inodes, scanner signature age, outbox backlog, TLS expiry and backup age. Budget the 150 GB across database and binlogs, signatures, images, temporary scan files and short-lived backup staging. Measure free space and scanner throughput before accepting uploads. |

Set dependency health checks before app startup, keep the database and scanner volumes across recreation, and verify deliberate `stop` and host reboot behavior in the staging acceptance window. [Docker startup order](https://docs.docker.com/compose/how-tos/startup-order/) · [Docker restart policies](https://docs.docker.com/engine/containers/start-containers-automatically/) · [Docker log rotation](https://docs.docker.com/engine/logging/drivers/local/) · [ClamAV containers](https://docs.clamav.net/manual/Installing/Docker.html)

## Fresh schema and changes

1. Confirm the authorized OCI instance, Compose project, intended database name and empty cloud data volume. Run `docker compose --project-name unispace-oci-staging --env-file /opt/unispace/staging.env -f /opt/unispace/compose.oci-staging.yaml config --quiet` before startup. Check the effective port bindings and mounts without saving expanded secret values. Start MySQL and ClamAV before the serving application.
2. Rehearse the proposed migrator on disposable MySQL 8.4 and verify matching V1–V7 checksums. Once approved, apply the unchanged `V1`–`V7` migrations once to the empty cloud schema. Use a manually invoked Flyway migrator on the database network with matching Flyway/MySQL support and Connector/J, a migration-only credential and the verified JDBC TLS target. Keep the app stopped during this step. Verify Flyway history, successful checksums and schema constraints. Preserve V1–V7 SQL bytes and keep Flyway clean disabled. [Flyway MySQL driver requirements](https://documentation.red-gate.com/flyway/reference/database-driver-reference/mysql)
3. Start the approved app image with `DB_PROD_MIGRATIONS_ENABLED=false` and its runtime DML account. Hibernate validates the schema. Verify loopback HTTP, public DNS and HTTPS, ingress controls and private MySQL and scanner connectivity before adding approved provider settings or client traffic.
4. For a later migration, freeze writes, drain relevant workers and take a pre-change backup. Rehearse the forward-only update and restore on an isolated copy. Approve the target and new version before applying it. After an interrupted DDL change, inspect Flyway history and the actual schema before choosing recovery. Restore to a fresh volume if rollback requires reverting schema or data.

## Backup and restoration

Use an encrypted logical backup of the staging schema, including Flyway history, with transfer to an approved location that remains accessible after the OCI trial. Proposed starting retention is seven daily and four weekly copies plus a pre-migration copy. Treat 24 hours as the initial recovery-point objective and measure recovery time in a restore rehearsal. Keep the decryption identity and authorized recovery copies of staging configuration and keys separately available.

Use a backup-only MySQL account and a protected client option file containing the credentials and TLS settings. Take the regular logical snapshot with InnoDB `--single-transaction` and `--quick` during a window without DDL. Freeze writes and drain outbox, uploads and deletion work for cutover and restore-point backups so MySQL and R2 state can be reconciled at the same checkpoint. Record the schema version, timestamp, image digest and the staging R2 inventory summary. If an exact live R2 upload is unresolved, reconcile and record its status before the handoff. [MySQL logical backup procedure](https://dev.mysql.com/doc/refman/8.4/en/mysqldump.html)

The command shape below assumes the staging Compose file and mounts have been approved and installed, the operator has selected an encryption recipient, and `archive` points at a new local backup path. The staged client option file selects the MySQL service hostname, `VERIFY_IDENTITY` and the stage CA. The example dumps the application schema into an encrypted file without a plaintext intermediate.

```bash
set -euo pipefail
umask 077
docker compose -p unispace-oci-staging --env-file /opt/unispace/staging.env \
  -f /opt/unispace/compose.oci-staging.yaml exec -T mysql \
  mysqldump --defaults-extra-file=/run/secrets/db-backup.cnf \
    --single-transaction --quick --hex-blob --no-tablespaces \
    --set-gtid-purged=OFF --skip-add-drop-table --skip-add-locks unispace_staging \
  | gzip | age -r "$STAGING_BACKUP_RECIPIENT" > "$archive.partial"
mv -- "$archive.partial" "$archive"
sha256sum -- "$archive" > "$archive.sha256"
```

1. Verify the checksum after writing and after transfer. Retain the last known-good copy if a job fails, alert on backup age, and remove incomplete local archives under the backup job's own directory. Keep the backup repository separate from the application R2 bucket and from the trial VM.
2. Restore into a separately named Compose project and a fresh volume, for example `unispace-oci-restore` with schema `unispace_staging_restore`. Keep API ingress and workers stopped. Provision the restore user, verified MySQL certificate and target schema on that isolated project. Verify the archive checksum and pipe `age -d` and `gzip -dc` into the target's MySQL client with its protected restore option file. The dump has no `USE` statement selecting the original database.
3. Compare Flyway history and key row counts and verify channel/file foreign keys, audit and outbox state, pending uploads and Trash. Restore matching staging keys if retaining sessions and endpoint ciphertext. Validate the approved R2 bucket and object metadata before enabling serving. Prove health and representative authorized reads on the restore target and measure recovery time. Keep the original volume until the restore is accepted.

Use this import shape after verifying the exact restore project, empty schema and new volume. The approved restore bundle supplies its own option file and uses the private MySQL certificate for its service hostname.

```bash
set -euo pipefail
sha256sum -c -- "$archive.sha256"
age -d -i "$APPROVED_RESTORE_IDENTITY" "$archive" | gzip -dc \
  | docker compose -p unispace-oci-restore --env-file /opt/unispace/restore.env \
      -f /opt/unispace/compose.oci-restore.yaml exec -T mysql \
      mysql --defaults-extra-file=/run/secrets/db-restore.cnf \
        --database=unispace_staging_restore
```

For a VM move, keep the existing approved staging R2 bucket available and verify the replacement app's credentials and signed access. If the bucket must change, separately approve copying the referenced objects and preserving their keys, size, MIME and ownership markers. Reconcile multipart sessions and deletion work before switching. Print only sanitized inventory and verification evidence.

## Oracle trial exit

Use the earlier of the OCI console's trial expiry and projected credit exhaustion as the cutover deadline. OCI E5 is a paid resource for this plan. Oracle can reclaim paid resources from an unupgraded trial account, so finish the recovery rehearsal and successor decision during the active promotion. Check the exact tenancy dates, remaining credits, storage and reserved IP charges. [OCI promotion expiry](https://docs.oracle.com/en-us/iaas/Content/GSG/Tasks/signingup_topic-What_Happens_When_the_Promotion_Expires.htm) · [OCI Always Free resources](https://docs.oracle.com/en-us/iaas/Content/FreeTier/freetier_topic-Always_Free_Resources.htm)

| Before the deadline | Required decision or check |
| --- | --- |
| About 14 days | Approve paid OCI continuation or a replacement `linux/amd64` host. Record the actual cutoff and owner. Establish independent encrypted backup storage and verify that the approved image and migration manifest are recoverable. |
| About 7 days | Rehearse restore on the approved replacement or isolated target. Verify TLS, private ports, schema and R2 access. Record recovery time and decide whether to move the reserved IP within OCI or repoint DNS. |
| About 2 days | For a move, lower DNS TTL ahead of cutover. Freeze writes, drain workers, take the final verified backup, restore and compare state. Confirm the new server's trusted HTTPS and authenticated smoke, then switch the address or DNS. Keep the old runtime stopped to avoid competing writers. For paid continuation, verify the tenancy upgrade and budget before depending on the existing VM. |
| After cutover | Observe the new runtime, repeat the backup and verify rollback boundaries. Retain the old data until acceptance. If validation fails before new writes, switch traffic back only when the old runtime and trial remain available. After new writes, reconcile them before any rollback to preserve attribution and outbox state. |

## Decisions before deployment

- Approve the release snapshot and staging Compose, MySQL TLS, Nginx and backup configuration. Verify the actual host, free space, installed versions, DNS authority and ingress rules.
- Approve a fresh `unispace_staging` schema, the V1–V7 migration target, runtime and operator roles, and the verified database certificate and trust material. Approve the staging signing and protection key provisioning process.
- Approve a distinct private R2 staging bucket and its activation scope, signature freshness and fail-closed scan acceptance. Live Google, SMTP and FCM each need separate target authorization.
- Confirm the trial cutoff, ongoing funding or replacement host, off-tenancy backup destination and restore operator. Accept a measured restore before relying on the staging deployment.
