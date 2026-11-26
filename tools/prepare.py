"""Build the offline ARM64 payload. All downloaded binaries are content-pinned."""
import concurrent.futures
import hashlib
import io
import json
import os
from pathlib import Path, PurePosixPath
import posixpath
import shutil
import subprocess
import tarfile
import zipfile

ROOT = Path(__file__).resolve().parents[1]
BUILD = ROOT / ".build"
CACHE = BUILD / "downloads"
TERMUX_COMMIT = "5b657c6adf4304e5198951ce815fe0205dcac29c"
UPSTREAM_APK = "https://github.com/termux/termux-app/releases/download/v0.118.3/termux-app_v0.118.3%2Bgithub-debug_arm64-v8a.apk"
PREFIX = "data/data/com.termux/files/usr/"
MIRRORS = ("https://packages.termux.dev/apt/termux-main/", "https://mirror.mwt.me/termux/main/")


def digest(path):
    with path.open("rb") as source:
        return hashlib.file_digest(source, "sha256").hexdigest()


def fetch(urls, checksum):
    target = CACHE / checksum
    if target.exists() and digest(target) == checksum:
        return target
    for url in urls:
        pending = target.with_suffix(".part")
        result = subprocess.run(["curl", "-fsSL", "--retry", "3", "--connect-timeout", "20",
                                 "-o", str(pending), url])
        if result.returncode == 0 and digest(pending) == checksum:
            pending.replace(target)
            return target
    raise ValueError(f"Missing or corrupt pinned download: {urls[0]}")


def dependency_files():
    records = json.loads((ROOT / "runtime.lock.json").read_text())
    def download(record):
        return fetch([mirror + record["file"] for mirror in MIRRORS], record["sha256"])
    with concurrent.futures.ThreadPoolExecutor(max_workers=6) as pool:
        return list(pool.map(download, records.values()))


def data_archive(path):
    # Debian packages use ar containers with a single compressed data member.
    with path.open("rb") as package:
        if package.read(8) != b"!<arch>\n":
            raise ValueError(f"Invalid deb {path}")
        while header := package.read(60):
            size = int(header[48:58])
            name = header[:16].rstrip(b" /")
            if name.startswith(b"data.tar"):
                data = io.BytesIO(package.read(size))
                if name.endswith(b".zst"):
                    import zstandard
                    data = zstandard.ZstdDecompressor().stream_reader(data)
                return tarfile.open(fileobj=data, mode="r|*")
            package.seek(size + size % 2, os.SEEK_CUR)
    raise ValueError(f"Missing data member in {path}")


def relative_path(name):
    name = name.removeprefix("./").removeprefix("/")
    if not name.startswith(PREFIX):
        return None
    relative = name.removeprefix(PREFIX)
    if not relative or ".." in PurePosixPath(relative).parts:
        raise ValueError(f"Unexpected package entry {name}")
    return relative


def write_runtime(packages, destination):
    links, executable, files = {}, [], set()
    with zipfile.ZipFile(destination, "w", zipfile.ZIP_DEFLATED, compresslevel=4) as out:
        for package in packages:
            with data_archive(package) as archive:
                for entry in archive:
                    name = relative_path(entry.name)
                    if not name or entry.isdir():
                        continue
                    if entry.issym():
                        links[name] = entry.linkname
                    elif entry.islnk():
                        target = relative_path(entry.linkname)
                        if target is None:
                            raise ValueError(f"Unknown hard link {entry.linkname}")
                        links[name] = posixpath.relpath(target, posixpath.dirname(name))
                    elif entry.isfile() and name not in files:
                        with out.open(name, "w", force_zip64=True) as dest:
                            shutil.copyfileobj(archive.extractfile(entry), dest, 1024 * 1024)
                        files.add(name)
                        if entry.mode & 0o111:
                            executable.append(name)
        links.setdefault("bin/sh", "dash")
        required = {"bin/bash", "bin/codex", "bin/gh", "bin/git", "bin/rg"}
        if missing := required - files - links.keys():
            raise ValueError(f"Missing executables: {missing}")
        out.writestr("runtime-layout.json", json.dumps({"links": links, "executable": executable}))


def main():
    CACHE.mkdir(parents=True, exist_ok=True)
    terminal = BUILD / "terminal"
    if not terminal.exists():
        subprocess.run(["git", "clone", "-q", "--depth", "1", "--branch", "v0.118.3",
                        "https://github.com/termux/termux-app.git", str(terminal)], check=True)
    revision = subprocess.check_output(["git", "-C", str(terminal), "rev-parse", "HEAD"], text=True)
    if revision.strip() != TERMUX_COMMIT:
        raise ValueError("Unexpected terminal source revision")
    jni = BUILD / "jniLibs/arm64-v8a"
    jni.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(fetch([UPSTREAM_APK], "72fdb596045116bf5ba1b5bdf5b26fddb9acc0bd074ad9f2da9eb0ae85e83a4e")) as apk:
        (jni / "libtermux.so").write_bytes(apk.read("lib/arm64-v8a/libtermux.so"))
    assets = BUILD / "assets"
    assets.mkdir(exist_ok=True)
    # Stage outside the assets directory so an interrupted build cannot ship a partial runtime.
    pending = BUILD / "runtime.pending.zip"
    write_runtime(dependency_files(), pending)
    pending.replace(assets / "runtime.zip")
    print("Prepared ARM64 terminal and offline CLI runtime.")


if __name__ == "__main__":
    main()
