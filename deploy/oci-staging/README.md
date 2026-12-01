# UniSpace OCI staging operator guide

This bundle implements the [staging plan](../../docs/development/oci-staging-deployment.md) for Ubuntu 24.04 x86-64 at `/opt/unispace`. It uses the `prod` profile and a dedicated `unispace-oci-staging` Compose project. The existing local and development Docker configurations have their own lifecycle. The staging files apply after separate approval to provision and deploy on OCI.

## Configuration files

| File | Purpose |
| --- | --- |
| `compose.oci-staging.yaml` | Single Spring Boot service, private persistent MySQL 8.4 and ClamAV, and a manually invoked Flyway utility. Publishes only the app on host loopback. |
| `compose.oci-restore.yaml` | Fresh MySQL restore project with no host ports or application workers. |
| `Dockerfile`, `OciHealth.java`, `OciFlyway.java` | Java 21 staging image wrapping the frozen backend JAR. The health probe uses the existing protected profile response. The migrator uses the JAR's Flyway, MySQL and JDBC dependencies plus the same V1–V7 SQL. |
| `application-oci-staging.yaml`, `mysql/` | Connector/J scope-specific CA trust, MySQL identity TLS, separate runtime, migration and backup database grants, and scoped database client commands. |
| `nginx/acme.conf`, `nginx/api.conf` | ACME bootstrap and final trusted HTTPS site for `api.thwinhtoonaing.me`. The final site only proxies `/api/v1/`. |
| `staging.env.example`, `restore.env.example`, `backup.env.example` | Non-secret paths, feature switches, an approved image identity and backup target. |
| `freeze-release.py`, `provision-private.py`, `rehearse.py` | Snapshot capture, on-host isolated key generation, and disposable configuration and restore rehearsal. |
| `bin/deploy.sh`, `bin/rollback.sh`, `bin/backup.sh`, `bin/restore.sh` | Operator commands with fixed local Docker context and an operation lock. |

See [release and verification evidence](RELEASE.md) for the exact deployable snapshot. The tested bundle is local until transfer is authorized.

## Manual prerequisites on OCI

1. Confirm the VM, delegated staging hostname, reserved public IP, available storage and the actual installed Docker and Compose versions. Install and enable host Nginx and its log rotation, Certbot, OpenSSL, Java 21 `keytool`, Python 3, curl, gzip, age, `flock` and rsync with SSH. Review OCI NSG and subnet rules together, and restrict SSH to approved source CIDRs. Verify public port exposure independently. The only planned ingress is Nginx on TCP 80 and 443 plus restricted SSH.
2. After approval, place the two Compose files and `deploy/oci-staging/` in `/opt/unispace` and load the verified local image archive. Verify the supplied SHA-256 of the archive and the loaded image ID. Copy `staging.env.example` to `/opt/unispace/staging.env`. Set `STAGING_APP_IMAGE` and `STAGING_APP_IMAGE_ID` from the release record, choose a new staging issuer and key ID, and keep `STAGING_HTTP_PORT=8080`. Keep the file operator-owned with `0600` permissions. It carries no credential values.
3. Read the mysql UID from the exact pinned image with `docker run --rm --network none --entrypoint id mysql@sha256:6ea90827b1100f8f2ae306a539f86d2c264a26ed435a2a9f75551dd5c3aeb242 -u mysql`. On the target host, run `sudo python3 /opt/unispace/deploy/oci-staging/provision-private.py /opt/unispace/private --kid <matching-kid> --mysql-uid <uid>`. The destination must be new. This generates independent runtime, migration, backup and root credentials, JWT and HMAC keys, a MySQL private CA, a leaf certificate with `DNS:mysql`, and a cert-only PKCS12 truststore. Preserve signer and CA permissions. The truststore password is the public certificate store's integrity password. Back up authorized recovery copies of private keys separately from the image and database archive. The disposable rehearsal keys are outside the OCI configuration.
4. Approve the `unispace-oci-staging_mysql-data` volume and fresh `unispace_staging` schema. Attach storage that survives recreation and retain the `unispace-oci-staging_clamav-signatures` volume for FreshClam and clamd. Confirm the disk has capacity for database data, binlogs, signature updates and encrypted backup staging. Approve the exact V1–V7 application before running the migration command.
5. Approve and install the Nginx site. Point the DNS-only A record at the verified public IPv4, create `/var/www/unispace-acme`, and install `nginx/acme.conf` as `/etc/nginx/sites-available/unispace-staging.conf` with a corresponding `sites-enabled` link. Validate with `nginx -t` and reload. Once DNS and HTTP-01 traffic are approved, issue the certificate with `certbot certonly --webroot -w /var/www/unispace-acme -d api.thwinhtoonaing.me`. Install `nginx/api.conf` in place of the ACME-only file, test and reload Nginx, then verify external HTTPS and certificate renewal with `certbot renew --dry-run`. Ensure the renew hook reloads Nginx only after a successful config test. Verify the packaged Nginx logrotate rule includes the two `unispace-staging` logs.
6. Run `bash /opt/unispace/deploy/oci-staging/bin/deploy.sh --apply-fresh` only for the approved empty database. Later `deploy.sh` validates the expected migration history and starts the app with its restricted runtime account and serving migrations off. Test the public `/api/v1/me/profile` response for trusted TLS and the expected anonymous `401 AUTHENTICATION_REQUIRED`. Check that raw app, database and scanner ports are unreachable from the public network. Capture the actual Nginx peer address at Spring before populating `STAGING_TRUSTED_INGRESS`. Preserve the proxy header overwrite and test spoof resistance before any public provider exchange.

## Provider activation controls

The base bundle starts with uploads off, push dispatch off, and no live Google audience or SMTP host. Keep `/opt/unispace/private/providers` empty for infrastructure smoke. After separate R2 approval, supply the following files under `private/providers` with values readable only by UID `10001` and the authorized operator, then enable `STAGING_UPLOADS_ENABLED` and recreate the app.

- `unispace.uploads.r2.account-id`
- `unispace.uploads.r2.bucket`
- `unispace.uploads.r2.access-key-id`
- `unispace.uploads.r2.secret-access-key`

Use a separate approved private staging bucket with public access disabled and a credential scoped to it. Test the bucket, scanner and signed access under their approved fixture scope. Keep ClamAV signatures current with outbound updates. R2, SMTP, live Google activation, operator policy and Admin provisioning, and B12-E FCM each use their separate approvals. B12-F product acceptance remains separate from deployment smoke.

## Backup restore and rollback

Set the approved age recipient and backup-only SSH destination using `backup.env.example`. Install the preverified SSH public host key in `/opt/unispace/state/backup-known-hosts` and provision a backup-specific SSH client identity separately. Run `bash deploy/oci-staging/bin/backup.sh` for a local encrypted dump and checksum, or use `--send` after approval to copy only those encrypted files to the independent host. Schedule the approved backup form daily, monitor age and failure, and retain the latest known-good archive. Freeze writes and drain relevant work for a cutover checkpoint.

For rehearsal, copy `restore.env.example` to `/opt/unispace/restore.env`. Generate fresh material under `/opt/unispace/restore-private` with the provisioner and run `bash deploy/oci-staging/bin/restore.sh <local-encrypted-archive> <approved-age-identity-file>`. The script verifies archive identity and emptiness, imports only into the isolated `unispace_staging_restore` schema, and compares all seven Flyway checksums. Inspect data and references in the isolated restore before admitting any traffic. Keep the decryption identity off the normal staging service host.

For an image-only rollback, use `bash deploy/oci-staging/bin/rollback.sh sha256:<previous-approved-local-image-id>`. The candidate must validate against the existing staging schema. The script switches only the app, checks its loopback response, and records the verified image in the non-secret environment file. Schema or data rollback uses the separately approved restore procedure and preserves the original volume until reconciliation.
