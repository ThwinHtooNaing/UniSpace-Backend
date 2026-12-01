#!/usr/bin/env bash
set -euo pipefail
source "$(dirname -- "${BASH_SOURCE[0]}")/common.sh"

if [[ $# != 1 || ! $1 =~ ^sha256:[a-f0-9]{64}$ ]]; then
    echo 'Usage: rollback.sh <previous-approved-local-image-id>' >&2
    exit 64
fi
lock_operations
candidate=$1
digest=$(docker_local image inspect --format '{{.Id}}' "$candidate")
export STAGING_APP_IMAGE="$candidate"
[[ $(configured_image) == "$candidate" ]]

# Refuse the image-only rollback unless Flyway checks the live staging schema against that image.
staging run --rm --no-deps migrator validate
staging up -d --no-deps app
await_api
python3 - "$candidate" <<'PY'
from pathlib import Path
import os
import sys

file = Path('staging.env')
lines = file.read_text().splitlines()
for key in ('STAGING_APP_IMAGE=', 'STAGING_APP_IMAGE_ID='):
    if sum(line.startswith(key) for line in lines) != 1:
        raise SystemExit('Expected one entry for each non-secret staging image field.')
tmp = file.with_name('staging.env.rollback.tmp')
with tmp.open('x') as stream:
    stream.write('\n'.join(line.split('=', 1)[0]+'='+sys.argv[1] if line.startswith(('STAGING_APP_IMAGE=', 'STAGING_APP_IMAGE_ID=')) else line
                           for line in lines)+'\n')
os.chmod(tmp, file.stat().st_mode & 0o777)
os.replace(tmp, file)
PY
printf '%s\n' "$digest" > "$root/state/active-image.tmp"
mv -- "$root/state/active-image.tmp" "$root/state/active-image"
echo 'Same-schema staging image rollback verified.'
