#!/usr/bin/env bash
set -euo pipefail
source "$(dirname -- "${BASH_SOURCE[0]}")/common.sh"

if [[ $# -gt 1 || ( $# -eq 1 && $1 != --send ) ]]; then
    echo 'Usage: backup.sh [--send]' >&2
    exit 64
fi
[[ ${STAGING_BACKUP_RECIPIENT:-} =~ ^age1[a-z0-9]+$ ]] || { echo 'Set the approved age recipient.' >&2; exit 1; }
if [[ ${1:-} == --send ]]; then
    [[ ${STAGING_BACKUP_DESTINATION:-} =~ ^[A-Za-z0-9_][A-Za-z0-9_.-]*@[A-Za-z0-9.-]+:/[A-Za-z0-9_./-]+/$ ]] ||
        { echo 'Set the approved SSH backup destination.' >&2; exit 1; }
    [[ -r "$root/state/backup-known-hosts" ]] || { echo 'Install the approved SSH host-key file.' >&2; exit 1; }
fi
lock_operations
configured_image >/dev/null
mkdir -p -- "$root/backups"
cd -- "$root/backups"
stamp=$(date -u +%Y%m%dT%H%M%SZ)
archive="unispace_staging-${stamp}.sql.gz.age"
[[ ! -e $archive && ! -e $archive.partial ]]
trap 'rm -f -- "$archive.partial"' EXIT
staging exec -T mysql sh /opt/staging/mysql-client.sh dump | gzip | age -r "$STAGING_BACKUP_RECIPIENT" > "$archive.partial"
mv -- "$archive.partial" "$archive"
sha256sum -- "$archive" > "$archive.sha256"
sha256sum -c -- "$archive.sha256"
if [[ ${1:-} == --send ]]; then
    rsync --protect-args --checksum -e "ssh -o BatchMode=yes -o StrictHostKeyChecking=yes -o UserKnownHostsFile=$root/state/backup-known-hosts" \
        -- "$archive" "$archive.sha256" "$STAGING_BACKUP_DESTINATION"
    echo 'Encrypted archive and checksum copied to the approved independent destination.'
fi
