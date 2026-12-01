#!/usr/bin/env python3
"""Exercise staging and restore with disposable Docker projects and test secrets."""

import gzip
import hashlib
import json
import os
import re
import secrets
import shutil
import socket
import subprocess
import time
from pathlib import Path


def call(args, data=None, timeout=220, checked=True):
    result = subprocess.run(args, cwd=root, input=data, capture_output=True, timeout=timeout, env=env)
    if checked and result.returncode:
        raise RuntimeError(f"{Path(args[0]).name} {args[1]} failed with exit {result.returncode}")
    return result


def bound_volume_check(command, project, service_names):
    config = json.loads(call(command + ["config", "--format", "json"]).stdout)
    assert set(config["services"]) == service_names
    assert all(not config["services"][name].get("ports") for name in service_names - {"app"})
    assert all(v["name"].startswith(project + "_") and not v.get("external") for v in config["volumes"].values())
    if "app" in service_names:
        app = config["services"]["app"]
        assert app["environment"]["DB_PORT"] == "3306" and app["environment"]["DB_HOST"] == "mysql"
        assert app["environment"]["DB_PROD_MIGRATIONS_ENABLED"] == "false"
        assert app["environment"]["UNISPACE_UPLOADS_ENABLED"] == app["environment"]["UNISPACE_PUSH_ENABLED"] == "false"
        assert len(app["ports"]) == 1 and app["ports"][0]["host_ip"] == "127.0.0.1"
        assert int(app["ports"][0]["published"]) == app_port


def await_result(args, wanted=None, seconds=150):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        result = call(args, checked=False, timeout=25)
        if result.returncode == 0 and (wanted is None or result.stdout.strip() == wanted):
            return result
        time.sleep(3)
    raise RuntimeError(f"Timed out waiting for {args[-1]}")


root = Path(__file__).resolve().parents[2]
test = root / "target/oci-staging-rehearsal"
assert (test / "stage-private/db/tls/mysql-ca.p12").is_file()
assert (test / "restore-private/db/tls/mysql-ca.p12").is_file()
id = (root / "target/oci-staging-release/CURRENT").read_text().strip()
assert re.fullmatch(r"[a-f0-9]{64}", id)
image = "unispace-oci-staging:" + id[:12]
suffix = secrets.token_hex(5)
project, restore_project = "unispace-oci-test-" + suffix, "unispace-oci-restore-test-" + suffix
with socket.socket() as listen:
    listen.bind(("127.0.0.1", 0))
    app_port = listen.getsockname()[1]
assert app_port not in {3308, 3309}
stage_env, restore_env = test / "staging-test.env", test / "restore-test.env"
stage_env.write_text(f"STAGING_APP_IMAGE={image}\nSTAGING_PRIVATE_DIR={(test/'stage-private').as_posix()}\n"
                     f"STAGING_JWT_ISSUER=urn:unispace:oci:disposable\nSTAGING_JWT_KID=oci-disposable-test\n"
                     f"STAGING_HTTP_PORT={app_port}\nSTAGING_UPLOADS_ENABLED=false\n", encoding="ascii")
restore_env.write_text(f"RESTORE_PRIVATE_DIR={(test/'restore-private').as_posix()}\n", encoding="ascii")
stage = ["docker", "compose", "--project-name", project, "--env-file", str(stage_env), "-f", "compose.oci-staging.yaml", "--profile", "ops"]
restore = ["docker", "compose", "--project-name", restore_project, "--env-file", str(restore_env), "-f", "compose.oci-restore.yaml"]
env = {k: v for k, v in os.environ.items() if not k.startswith(("STAGING_", "RESTORE_", "DOCKER_HOST", "DOCKER_CONTEXT", "COMPOSE_"))}
receipt = {"sourceManifestSha256": id, "stagingProject": project, "restoreProject": restore_project, "appLoopbackPort": app_port}
mysql = stage + ["exec", "-T", "mysql", "sh", "/opt/staging/mysql-client.sh"]
restore_mysql = restore + ["exec", "-T", "--user", "0", "mysql", "sh", "/opt/staging/mysql-client.sh"]
checksums = []
started = []

try:
    bound_volume_check(stage, project, {"app", "mysql", "clamav", "migrator"})
    bound_volume_check(restore, restore_project, {"mysql"})
    receipt["composePrivacyAndProdProfile"] = True
    certs = test / "nginx-certs"
    certs.mkdir(exist_ok=False)
    openssl = shutil.which("openssl") or "C:/Program Files/Git/usr/bin/openssl.exe"
    call([openssl, "req", "-new", "-newkey", "rsa:2048", "-nodes", "-subj", "/CN=api.thwinhtoonaing.me",
          "-keyout", str(certs / "privkey.pem"), "-out", str(certs / "api.csr")])
    extensions = certs / "api.ext"
    extensions.write_text("subjectAltName=DNS:api.thwinhtoonaing.me\nextendedKeyUsage=serverAuth\n", encoding="ascii")
    ca = test / "stage-private/db/tls/ca.pem"
    call([openssl, "x509", "-req", "-in", str(certs / "api.csr"), "-CA", str(ca),
          "-CAkey", str(test / "stage-private/mysql-ca-authority/ca.key"), "-set_serial", "19", "-days", "1",
          "-extfile", str(extensions), "-out", str(certs / "fullchain.pem")])
    call([openssl, "verify", "-verify_hostname", "api.thwinhtoonaing.me", "-CAfile", str(ca), str(certs / "fullchain.pem")])
    for config in ("acme.conf", "api.conf"):
        path = (root / "deploy/oci-staging/nginx" / config).as_posix()
        call(["docker", "run", "--rm", "--network", "none", "-v", path+":/etc/nginx/conf.d/default.conf:ro",
              "-v", certs.as_posix()+":/etc/letsencrypt/live/api.thwinhtoonaing.me:ro", "nginx:latest", "nginx", "-t"])
    receipt["nginxSyntaxAndTestCertificateHostname"] = True
    print("Nginx ACME and API configs passed syntax checks with a disposable certificate.", flush=True)
    started.append((stage, project))
    call(stage + ["up", "-d", "mysql", "clamav"])
    await_result(mysql + ["health"], b"1")
    version = call(stage + ["exec", "-T", "mysql", "mysql", "--version"]).stdout.decode().strip()
    receipt["mysqlVersion"] = version
    denial = call(stage + ["exec", "-T", "mysql", "sh", "-c",
        'MYSQL_PWD="$(cat /run/secrets/mysql-runtime)" exec mysql --protocol=TCP --host=127.0.0.1 --port=3306 '
        "--ssl-mode=VERIFY_IDENTITY --ssl-ca=/run/db-tls/ca.pem --user=unispace_runtime --execute='SELECT 1'"], checked=False)
    assert denial.returncode != 0 and re.search(rb"identity|does not match|host name|certificate verify failed", denial.stderr, re.I), denial.returncode
    receipt["wrongMysqlHostnameRejected"] = True
    print("MySQL verified on its private network, wrong hostname denied.", flush=True)

    applied = call(stage + ["run", "--rm", "--no-deps", "migrator", "apply-fresh"]).stdout.decode()
    checksums = re.findall(r"^V([1-7]) checksum (-?\d+)\s*$", applied, re.M)
    assert [v for v, _ in checksums] == list("1234567"), checksums
    expected = "".join(f"{v}:{checksum}\n" for v, checksum in checksums)
    assert call(stage + ["run", "--rm", "--no-deps", "migrator", "apply-fresh"], checked=False).returncode != 0
    call(stage + ["run", "--rm", "--no-deps", "migrator", "validate"])
    receipt["flywayChecksums"] = expected.splitlines()
    receipt["nonemptyMigrationRefused"] = True
    print("Flyway applied V1–V7 and rejected a second fresh migration.", flush=True)

    await_result(stage + ["exec", "-T", "clamav", "clamdscan", "--ping=1"], seconds=250)
    signatures = call(stage + ["exec", "-T", "clamav", "clamdscan", "--version"]).stdout.decode().strip()
    assert re.match(r"ClamAV 1\.4\.[0-9]+/[0-9]+/", signatures), signatures
    receipt["clamdPingAndLoadedSignatures"] = signatures
    scan = stage + ["exec", "-T", "clamav", "clamdscan", "--stream", "--no-summary", "-"]
    call(scan, b"Harmless UniSpace staging file\n")
    eicar = b"X5O!P%@AP[4\\PZX54(P^)7CC)7}$EICAR-STANDARD-ANTIVIRUS-TEST-FILE!$H+H*"
    rejected = call(scan, eicar, checked=False)
    assert rejected.returncode == 1 and b" FOUND" in rejected.stdout
    receipt["clamdCleanAndEicarControls"] = True
    logs = call(stage + ["logs", "--no-color", "--tail", "100", "clamav"]).stdout.decode(errors="replace")
    receipt["freshclamDailyStatus"] = bool(re.search(r"daily\.cld database is up-to-date|daily\.cvd database is up-to-date|daily\.(cvd|cld) updated", logs, re.I))
    call(stage + ["up", "-d", "--no-deps", "app"])
    await_result(stage + ["exec", "-T", "app", "java", "-cp", "/opt/staging/classes", "OciHealth"], seconds=150)
    receipt["prodAppProbe"] = "401 AUTHENTICATION_REQUIRED"
    for service in ("mysql", "clamav"):
        container = call(stage + ["ps", "-q", service]).stdout.decode().strip()
        ports = json.loads(call(["docker", "inspect", "--format", "{{json .NetworkSettings.Ports}}", container]).stdout) or {}
        assert not any(ports.values())
    receipt["dbAndScannerNoPublishedPorts"] = True
    print("ClamAV and the unchanged prod application passed their readiness checks.", flush=True)

    age_dir = test / "ephemeral-age"
    age_dir.mkdir(exist_ok=False)
    age = ["docker", "run", "--rm", "--network", "none", "-i", "-v", f"{age_dir.as_posix()}:/keys",
           "--entrypoint"]
    tool = "unispace-oci-local-age:rehearsal"
    call(age + ["age-keygen", tool, "-o", "/keys/identity.txt"])
    recipient = call(age + ["age-keygen", tool, "-y", "/keys/identity.txt"]).stdout.decode().strip()
    dump = call(mysql + ["dump"]).stdout
    ciphertext = call(age + ["age", tool, "-r", recipient], gzip.compress(dump)).stdout
    assert ciphertext.startswith(b"age-encryption.org/v1")
    restored = gzip.decompress(call(age + ["age", tool, "-d", "-i", "/keys/identity.txt"], ciphertext).stdout)
    assert restored == dump and dump
    receipt["encryptedArchiveSha256"] = hashlib.sha256(ciphertext).hexdigest()
    call(stage + ["stop", "app", "clamav", "mysql"])
    started.append((restore, restore_project))
    call(restore + ["up", "-d", "mysql"])
    await_result(restore_mysql + ["restore-schema-count"], b"0")
    call(restore_mysql + ["import"], restored)
    assert call(restore_mysql + ["restore-history"]).stdout.decode().replace("\r\n", "\n") == expected
    receipt["encryptedRestoreMatchesAllSevenChecksums"] = True
    print("The encrypted logical dump restored to a fresh project with all seven checksums intact.", flush=True)
finally:
    removed = True
    for command, name in reversed(started):
        result = call(command + ["down", "--volumes", "--remove-orphans"], checked=False)
        remaining = call(["docker", "volume", "ls", "-q", "--filter", f"label=com.docker.compose.project={name}"]).stdout.strip()
        containers = call(["docker", "container", "ls", "-aq", "--filter", f"label=com.docker.compose.project={name}"]).stdout.strip()
        removed = removed and result.returncode == 0 and not remaining and not containers
    receipt["disposableResourcesRemoved"] = removed
    for name in ("stage-private", "restore-private", "ephemeral-age", "nginx-certs"):
        path = test / name
        if path.exists() and path.resolve().parent == test.resolve() and not path.is_symlink():
            shutil.rmtree(path)
    (test / "evidence.json").write_text(json.dumps(receipt, indent=2)+"\n", encoding="utf-8")
    assert removed, "Disposable resource cleanup is incomplete"
if checksums:
    (root / "deploy/oci-staging/flyway-history.txt").write_text(expected, encoding="ascii", newline="\n")
