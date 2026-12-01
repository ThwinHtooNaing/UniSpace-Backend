#!/usr/bin/env bash
set -euo pipefail
source "$(dirname -- "${BASH_SOURCE[0]}")/common.sh"

if [[ $# != 2 ]]; then echo 'Usage: restore.sh <encrypted-archive> <approved-age-identity-file>' >&2; exit 64; fi
archive=$(realpath -e -- "$1")
identity=$(realpath -e -- "$2")
[[ -f $archive && -f $archive.sha256 && -f $identity ]]
lock_operations
# Match the checksum to this exact archive basename instead of following a filename supplied by the checksum file.
read -r checksum archived_name < "$archive.sha256"
[[ $checksum =~ ^[a-f0-9]{64}$ && $archived_name == "$(basename -- "$archive")" ]]
printf '%s  %s\n' "$checksum" "$archive" | sha256sum -c - >/dev/null
age -d -i "$identity" "$archive" | gzip -t

recovery config --format json | python3 -c '
import json, sys
c = json.load(sys.stdin)
s = c["services"]["mysql"]
assert set(c["services"]) == {"mysql"} and not s.get("ports")
assert s["environment"]["MYSQL_DATABASE"] == "unispace_staging_restore"
assert c["volumes"]["restore-data"]["name"] == "unispace-oci-restore_restore-data"
'
recovery up -d mysql
count=''
for _ in {1..60}; do
    if count=$(recovery exec -T --user 0 mysql sh /opt/staging/mysql-client.sh restore-schema-count 2>/dev/null); then break; fi
    sleep 2
done
[[ $count == 0 ]] || { echo 'Restore requires the exact fresh, empty restore schema.' >&2; exit 1; }
age -d -i "$identity" "$archive" | gzip -dc | recovery exec -T --user 0 mysql sh /opt/staging/mysql-client.sh import
recovery exec -T --user 0 mysql sh /opt/staging/mysql-client.sh restore-history > "$root/state/restore-history.txt"
cmp -- "$root/deploy/oci-staging/flyway-history.txt" "$root/state/restore-history.txt"
echo 'Isolated restore completed and Flyway V1–V7 checksums match. API and workers are absent from the restore project.'
