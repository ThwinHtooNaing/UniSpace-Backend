#!/usr/bin/env bash
set -euo pipefail

root=/opt/unispace
cd -- "$root"
[[ $(pwd -P) == "$root" ]] || { echo 'The staging root must be /opt/unispace.' >&2; exit 1; }
umask 077

# Force the local Linux daemon. The staging scripts never use a remote Docker context.
docker_local() { docker --host unix:///var/run/docker.sock "$@"; }
staging() { docker_local compose -p unispace-oci-staging --env-file "$root/staging.env" -f "$root/compose.oci-staging.yaml" "$@"; }
recovery() { docker_local compose -p unispace-oci-restore --env-file "$root/restore.env" -f "$root/compose.oci-restore.yaml" "$@"; }

unset STAGING_APP_IMAGE STAGING_PRIVATE_DIR STAGING_JWT_KID STAGING_JWT_ISSUER
unset STAGING_HTTP_PORT STAGING_TRUSTED_INGRESS STAGING_UPLOADS_ENABLED RESTORE_PRIVATE_DIR

lock_operations() {
    mkdir -p -- "$root/state"
    exec 9> "$root/state/operations.lock"
    flock -n 9 || { echo 'Another staging operation holds the lock.' >&2; exit 1; }
}

configured_image() {
    staging --profile ops config --format json | python3 -c '
import json, sys
config = json.load(sys.stdin)
a = config["services"]["app"]
env = a.get("environment", {})
ports = a.get("ports", [])
assert len(ports) == 1 and ports[0]["host_ip"] == "127.0.0.1"
assert str(ports[0]["published"]) == str(ports[0]["target"]) == "8080"
assert env["SPRING_PROFILES_ACTIVE"] == "prod" and env["DB_HOST"] == "mysql" and env["DB_PORT"] == "3306"
assert env["DB_NAME"] == "unispace_staging" and env["DB_PROD_MIGRATIONS_ENABLED"] == "false"
assert all(not config["services"][name].get("ports") for name in ("mysql", "clamav", "migrator"))
print(a["image"])
'
}

await_api() {
    local status
    for _ in {1..60}; do
        status=$(curl --noproxy '*' --silent --max-time 3 --output /dev/null --write-out '%{http_code}' \
            http://127.0.0.1:8080/api/v1/me/profile) || status=000
        if [[ $status == 401 ]] && staging exec -T app java -cp /opt/staging/classes OciHealth; then
            echo 'Loopback API returned AUTHENTICATION_REQUIRED.'
            return
        fi
        sleep 2
    done
    echo 'The staged API did not become ready. Inspect sanitized logs before admitting traffic.' >&2
    exit 1
}
