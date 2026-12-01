# OCI staging release and verification

## Frozen backend

The source snapshot freezes 131 backend build inputs from Git HEAD `920699b6c0fdb301292526e690549abec6594de5` and the current working-tree bytes. It includes the uncommitted and untracked runtime implementation, including B11, V7 and the uploader display-name correction. `release.json` records the affected paths. `backend-source.sha256` and the archive’s `SOURCE.sha256` identify the exact bytes. Tests, IDE state, environment files and credentials are outside the archive.

| Artifact | SHA-256 or identity |
| --- | --- |
| Source manifest | `293a1eed7833bd69de2c1cf4396df3ea327799f7f3c139831e79fdc87219f174` |
| `backend-src.tar.gz` | `5cd08349c44990e218fb2b30382103c08f74c07b4a0670351cdf5a9ff28443ac` |
| `app.jar` | `f8a08ece767c37901d33145444ec87459301b7ec98e4e0eef4b0de1423ed6d70` |
| Linux/amd64 image tag | `unispace-oci-staging:293a1eed7833` |
| Tested local image ID | `sha256:ec1a05e1a7e216ad12d8be9600f18a488233ff162246b183bd3b4e80c396459a` |
| Java 21 JDK base | `eclipse-temurin@sha256:b2711c65970c1227197c29c46e669bfdbb137524e9da0e664703a140ec25a040` |
| Java 21 JRE base | `eclipse-temurin@sha256:a8bff88f760e87e0c8844f8461f807c203fd5e8f78c951c843024647e965eaf5` |

The local delivery directory is `target/oci-staging-release/<source-manifest-sha256>/`. Use `DELIVERY.sha256` to verify the image, source and operator bundle before loading or unpacking. Set `STAGING_APP_IMAGE` to the image tag. Set `STAGING_APP_IMAGE_ID` to the verified `docker image inspect --format '{{.Id}}'` value after loading. Compare the loaded identity to this release record before accepting it. [Operator guide](README.md)

## Local verification

| Check | Recorded result |
| --- | --- |
| Release build | Maven packaged the frozen Java 21 source, and the Linux/amd64 staging image built from that JAR. All seven packaged SQL migrations match the frozen bytes. |
| Compose and Nginx | Both Compose projects resolved with private database and scanner ports and the app bound to loopback. Both Nginx site files passed syntax checks using a disposable certificate with the planned API hostname. Public certificate issuance, renewal and external ingress remain target checks. |
| MySQL and Flyway | Private MySQL 8.4.11 accepted its matching hostname under `VERIFY_IDENTITY` and rejected the incorrect hostname. Flyway applied V1–V7, validated the recorded checksums and refused a repeat fresh migration against the populated schema. The backend started in `prod` and the loopback health probe returned `401 AUTHENTICATION_REQUIRED`. |
| ClamAV | Clamd 1.4.7 answered PING and accepted the clean file and rejected EICAR. The receipt records database 28191 at the probe and a positive FreshClam daily status in the logs. Check signature freshness and the loaded version again on OCI before upload activation. |
| Backup and restore | The backup account produced the logical dump. The rehearsal encrypted and decrypted the gzip stream with a disposable age identity, compared the plaintext bytes, and imported into a separate empty restore project. All seven restored Flyway checksums match `flyway-history.txt`. No off-host transfer occurred. |
| Cleanup | Docker inventory independently confirmed zero remaining containers, volumes and networks for both successful rehearsal projects. Disposable key directories were removed. Protected local MySQL instances were outside the rehearsal. |

The local engine reported Docker Engine 29.8.0 and Compose 5.5.1. The OCI host versions, Linux file permissions, ACME certificate, exact DNS and ingress, live R2 access and off-host backup destination need operator verification. B12-E and B12-F remain separate. The Compose-based rehearsal exercised the migration and encrypted restore commands. The `/opt/unispace` deployment, rollback and transfer scripts were checked locally for syntax and need target execution under separate authorization.
