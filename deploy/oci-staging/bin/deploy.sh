#!/usr/bin/env bash
set -euo pipefail
source "$(dirname -- "${BASH_SOURCE[0]}")/common.sh"

case "${1:-}" in
    ''|--apply-fresh) [[ $# -le 1 ]] ;;
    *) echo 'Usage: deploy.sh [--apply-fresh]' >&2; exit 64 ;;
esac
lock_operations
image=$(configured_image)
digest=$(docker_local image inspect --format '{{.Id}}' "$image")
expected=$(sed -n 's/^STAGING_APP_IMAGE_ID=//p' "$root/staging.env")
[[ $expected =~ ^sha256:[a-f0-9]{64}$ && $digest == "$expected" ]] || {
    echo 'The local staging image differs from the approved release ID.' >&2; exit 1;
}
if [[ ${1:-} == --apply-fresh ]] && [[ -n $(staging ps --status running -q app) ]]; then
    echo 'Stop the staging app before the separately approved fresh migration.' >&2
    exit 1
fi

staging up -d --wait mysql clamav
if [[ ${1:-} == --apply-fresh ]]; then
    staging run --rm --no-deps migrator apply-fresh
fi
staging run --rm --no-deps migrator validate
staging up -d --no-deps app
await_api
printf '%s\n' "$digest" > "$root/state/active-image.tmp"
mv -- "$root/state/active-image.tmp" "$root/state/active-image"
printf 'Staging image active %s\n' "$digest"
