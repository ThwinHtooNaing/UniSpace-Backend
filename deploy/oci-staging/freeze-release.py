#!/usr/bin/env python3
"""Freeze the actual backend build inputs, including uncommitted runtime sources."""

import gzip
import hashlib
import io
import json
import shutil
import subprocess
import sys
import tarfile
from pathlib import Path


def git(root, *args):
    return subprocess.check_output(
        ["git", "-c", f"safe.directory={root.as_posix()}", "-C", str(root), *args],
        text=True, encoding="utf-8",
    ).strip()


def sha256(data):
    return hashlib.sha256(data).hexdigest()


root = Path(__file__).resolve().parents[2]
target = root / "target" / "oci-staging-release"
fixed = [".dockerignore", "Dockerfile", "pom.xml", "mvnw", "mvnw.cmd", ".mvn/wrapper/maven-wrapper.properties"]
runtime = sorted((root / "src/main").rglob("*"))
if any(path.is_symlink() for path in runtime):
    sys.exit("Runtime sources cannot contain links in a deployment snapshot.")
source = [root / name for name in fixed] + [path for path in runtime if path.is_file()]
for path in source:
    if not path.is_file() or path.is_symlink() or path.suffix.lower() in {".pem", ".key", ".p12", ".jks"}:
        sys.exit(f"Unexpected runtime build input {path.relative_to(root)}")
    if path.name == ".env" or path.name.startswith(".env."):
        sys.exit("Environment files do not belong in a release snapshot.")
inputs = {path.relative_to(root).as_posix(): path.read_bytes() for path in source}
manifest = "".join(f"{sha256(data)}  {name}\n" for name, data in sorted(inputs.items()))
release = sha256(manifest.encode())
head = git(root, "rev-parse", "HEAD")
changes = git(root, "status", "--short", "--untracked-files=all", "--", *fixed, "src/main")
metadata = {"gitHead": head, "sourceManifestSha256": release, "buildInputCount": len(inputs),
            "workingTreeBuildInputChanges": changes.splitlines()}

# Deterministic ownership, ordering and timestamps make the archive reproducible.
target.mkdir(parents=True, exist_ok=True)
directory = target / release
directory.mkdir(exist_ok=True)
archive = directory / "backend-src.tar.gz"
with archive.open("wb") as output, gzip.GzipFile(filename="", mode="wb", fileobj=output, mtime=0) as compressed:
    with tarfile.open(fileobj=compressed, mode="w", format=tarfile.PAX_FORMAT) as bundle:
        for name, data in sorted(inputs.items()):
            entry = tarfile.TarInfo(name)
            entry.size = len(data)
            entry.mode = 0o755 if name == "mvnw" else 0o644
            bundle.addfile(entry, io.BytesIO(data))
            member = directory / "source" / name
            member.parent.mkdir(parents=True, exist_ok=True)
            member.write_bytes(data)
metadata["archiveSha256"] = sha256(archive.read_bytes())
(directory / "SOURCE.sha256").write_text(manifest, encoding="ascii", newline="\n")
(directory / "release.json").write_text(json.dumps(metadata, indent=2) + "\n", encoding="utf-8", newline="\n")
shutil.copyfile(directory / "SOURCE.sha256", Path(__file__).with_name("backend-source.sha256"))
(target / "CURRENT").write_text(release + "\n", encoding="ascii")
print(f"Frozen {len(inputs)} backend build inputs at {release}")
