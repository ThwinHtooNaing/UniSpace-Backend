#!/usr/bin/env python3
"""Generate one environment's private material. Run on its own host as the operator."""

import argparse
import base64
import json
import os
import re
import secrets
import subprocess
from pathlib import Path


def run(executable, *arguments, capture=False):
    result = subprocess.run([executable, *map(str, arguments)], check=True,
                            stdout=subprocess.PIPE if capture else subprocess.DEVNULL,
                            stderr=subprocess.PIPE, text=True)
    return result.stdout


def url64(value):
    return base64.urlsafe_b64encode(value).decode("ascii").rstrip("=")


def write(file, value):
    with file.open("x", encoding="ascii", newline="\n") as output:
        output.write(value)


parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("directory", type=Path, help="New private directory for this environment")
parser.add_argument("--kid", required=True)
parser.add_argument("--mysql-uid", type=int, help="UID of mysql in the pinned image, required on Linux")
parser.add_argument("--openssl", default="openssl")
parser.add_argument("--keytool", default="keytool")
args = parser.parse_args()
if not re.fullmatch(r"[A-Za-z0-9._-]{1,64}", args.kid):
    parser.error("Invalid key ID")
if os.name == "posix" and (os.geteuid() != 0 or not args.mysql_uid or args.mysql_uid == 10001):
    parser.error("Use the local operator's root access and specify the pinned image's distinct mysql UID")

os.umask(0o077)
root = args.directory.resolve()
root.mkdir(mode=0o700, parents=True, exist_ok=False)
for subdir in ("db/tls", "jwt", "auth", "providers", "mysql-ca-authority"):
    (root / subdir).mkdir(parents=True, mode=0o700)
db, tls = root / "db", root / "db/tls"
ca, jwt = root / "mysql-ca-authority", root / "jwt"

for role in ("root", "runtime", "migrator", "backup"):
    write(db / f"mysql-{role}", secrets.token_hex(32))
for name in ("otp-hmac", "refresh-hmac"):
    write(root / "auth" / name, base64.b64encode(secrets.token_bytes(32)).decode("ascii"))

run(args.openssl, "req", "-x509", "-newkey", "rsa:3072", "-sha256", "-days", "365", "-nodes",
    "-subj", "/CN=UniSpace Staging MySQL CA", "-addext", "basicConstraints=critical,CA:TRUE,pathlen:0",
    "-addext", "keyUsage=critical,keyCertSign,cRLSign", "-keyout", ca / "ca.key", "-out", tls / "ca.pem")
run(args.openssl, "req", "-new", "-newkey", "rsa:3072", "-sha256", "-nodes", "-subj", "/CN=mysql",
    "-keyout", tls / "mysql.key", "-out", ca / "mysql.csr")
extensions = ca / "mysql.ext"
write(extensions, "basicConstraints=critical,CA:FALSE\nkeyUsage=critical,digitalSignature,keyEncipherment\n"
                  "extendedKeyUsage=serverAuth\nsubjectAltName=DNS:mysql\n")
run(args.openssl, "x509", "-req", "-in", ca / "mysql.csr", "-CA", tls / "ca.pem", "-CAkey", ca / "ca.key",
    "-CAcreateserial", "-CAserial", ca / "ca.srl", "-days", "180", "-sha256", "-extfile", extensions,
    "-out", tls / "mysql.pem")
run(args.openssl, "verify", "-verify_hostname", "mysql", "-CAfile", tls / "ca.pem", tls / "mysql.pem")
# The truststore holds only a public CA. This password is for store integrity, not secrecy.
run(args.keytool, "-importcert", "-noprompt", "-alias", "unispace-staging-mysql-ca", "-file", tls / "ca.pem",
    "-keystore", tls / "mysql-ca.p12", "-storetype", "PKCS12", "-storepass", "changeit")

run(args.openssl, "genpkey", "-algorithm", "RSA", "-pkeyopt", "rsa_keygen_bits:3072",
    "-pkeyopt", "rsa_keygen_pubexp:65537", "-out", jwt / "signing.pem")
public_modulus = run(args.openssl, "rsa", "-in", jwt / "signing.pem", "-noout", "-modulus", capture=True).strip()
if not re.fullmatch(r"Modulus=[0-9A-F]{768}", public_modulus):
    sys.exit("Expected a 3072-bit RSA modulus")
write(jwt / "verification.jwks", json.dumps({"keys": [{"kty": "RSA", "use": "sig", "alg": "RS256",
      "kid": args.kid, "n": url64(bytes.fromhex(public_modulus.split("=", 1)[1])), "e": "AQAB"}]}))

if os.name == "posix":
    for path in (jwt, root / "providers", jwt / "signing.pem", jwt / "verification.jwks",
                 root / "auth/otp-hmac", root / "auth/refresh-hmac"):
        os.chown(path, 10001, 10001)
    for role in ("root", "runtime", "migrator", "backup"):
        file = db / f"mysql-{role}"
        shared = role in ("runtime", "migrator")
        os.chown(file, args.mysql_uid, 10001 if shared else 0)
        file.chmod(0o440 if shared else 0o400)
    os.chown(tls, args.mysql_uid, 0)
    os.chown(tls / "mysql.key", args.mysql_uid, 0)
    (tls / "mysql.key").chmod(0o400)
    for file in (tls / "ca.pem", tls / "mysql.pem", tls / "mysql-ca.p12"):
        file.chmod(0o444)
print("Generated isolated DB TLS and staging key files. No private values printed.")
