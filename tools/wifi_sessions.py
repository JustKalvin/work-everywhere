"""Verified session files exchanged with individually paired phones."""
import argparse
import base64
from contextlib import closing, contextmanager
import hashlib
import io
import os
from pathlib import Path
import re
import shutil
import sqlite3
import sys
import tempfile
import time

RETURN_TOOLS = Path(__file__).resolve().parents[1] / "skills/move-session-to-laptop/scripts"
sys.path.insert(0, str(RETURN_TOOLS))
import receive_phone

PORT = 47932
MAX_FILE = 2 * 1024**3
HASH = r"[0-9a-f]{64}"
UUID = receive_phone.REQUEST.pattern
UPLOAD = re.compile(rf"({UUID})\.(we-return\.zip|approve\.{HASH})")
OUTBOUND = re.compile(r"[A-Za-z0-9][A-Za-z0-9._-]{0,150}\.we-session\.zip")
RECEIPT = re.compile(rf"{UUID}\.(?:done|blocked|conflict(?:\.[0-9a-f]{{12}})?|review\.[0-9a-f]{{12}})\.txt")


def default_folder():
    return Path(os.environ["LOCALAPPDATA"]) / "WorkEverywhere/wifi-pairing"


@contextmanager
def database(folder):
    with closing(sqlite3.connect(folder / "devices.sqlite3", timeout=15)) as db, db:
        yield db


def init(folder):
    with database(folder) as db:
        db.execute("""CREATE TABLE IF NOT EXISTS outgoing
            (phone TEXT, name TEXT, digest TEXT, size INTEGER, repo TEXT, delivered INTEGER DEFAULT 0,
             PRIMARY KEY(phone,name))""")


def devices(folder):
    with database(folder) as db:
        return db.execute("SELECT credential_sha256,name FROM phones ORDER BY name").fetchall()


def authenticate(folder, header):
    if not re.fullmatch(r"Bearer [A-Za-z0-9_-]{43}", header):
        return None
    token = base64.urlsafe_b64decode(header[7:] + "=")
    peer = hashlib.sha256(token).hexdigest()
    with database(folder) as db:
        return peer if db.execute("SELECT 1 FROM phones WHERE credential_sha256=?", (peer,)).fetchone() else None


def digest(file):
    with file.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def store_file(folder, name, source, size, expected):
    """Publish only a complete file, without replacing a name claimed by another transfer."""
    if not 0 < size <= MAX_FILE or not re.fullmatch(HASH, expected):
        raise ValueError("Invalid transfer size or digest.")
    folder.mkdir(parents=True, exist_ok=True)
    final = folder / name
    if final.exists():
        if final.stat().st_size == size and digest(final) == expected:
            # Consume retries so a streaming client can finish writing before receiving the receipt.
            remaining = size
            checksum = hashlib.sha256()
            while remaining:
                chunk = source.read(min(256 * 1024, remaining))
                if not chunk:
                    raise ValueError("Incomplete retry.")
                checksum.update(chunk)
                remaining -= len(chunk)
            if checksum.hexdigest() != expected:
                raise ValueError("Checksum mismatch.")
            return
        raise FileExistsError("A different file already has this name.")
    if shutil.disk_usage(folder).free < size:
        raise OSError("Insufficient storage space.")
    with tempfile.NamedTemporaryFile(dir=folder, prefix=".receiving-", delete=False) as target:
        partial = Path(target.name)
    try:
        checksum = hashlib.sha256()
        with partial.open("wb") as out:
            remaining = size
            while remaining:
                chunk = source.read(min(256 * 1024, remaining))
                if not chunk:
                    raise ValueError("Incomplete file.")
                out.write(chunk)
                checksum.update(chunk)
                remaining -= len(chunk)
            out.flush()
            os.fsync(out.fileno())
        if checksum.hexdigest() != expected:
            raise ValueError("Checksum mismatch.")
        try:
            os.link(partial, final)
        except FileExistsError:
            if digest(final) != expected:
                raise
    finally:
        partial.unlink(missing_ok=True)


def enqueue(folder, peer, source, repo=None):
    name = source.name
    if not (OUTBOUND.fullmatch(name) or RECEIPT.fullmatch(name)):
        raise ValueError("Use a short ASCII filename ending in .we-session.zip for a session archive.")
    checksum, size = digest(source), source.stat().st_size
    with source.open("rb") as stream:
        store_file(folder / "blobs", checksum, stream, size, checksum)
    with database(folder) as db:
        db.execute("INSERT OR IGNORE INTO outgoing(phone,name,digest,size,repo) VALUES(?,?,?,?,?)",
                   (peer, name, checksum, size, str(repo.resolve()) if repo else None))
        if db.execute("SELECT digest FROM outgoing WHERE phone=? AND name=?", (peer, name)).fetchone()[0] != checksum:
            raise FileExistsError("Another transfer already uses this filename. Choose a new name.")
    return checksum


class LocalPhone:
    def __init__(self, folder, peer):
        self.folder = folder
        self.peer = peer
        self.incoming = folder / "incoming" / peer

    def receive(self, name, inbox):
        if UPLOAD.fullmatch(name):
            return self.incoming / name
        with database(self.folder) as db:
            row = db.execute("SELECT digest FROM outgoing WHERE phone=? AND name=?", (self.peer, name)).fetchone()
        if not row:
            raise ValueError("Departure archive unavailable.")
        return self.folder / "blobs" / row[0]

    def call(self, action, operation, name_flag, name):
        if operation == "Approved":
            return "APPROVED" if (self.incoming / name).is_file() else ""
        if operation == "FindDeparture":
            with database(self.folder) as db:
                row = db.execute("SELECT name FROM outgoing WHERE phone=? AND digest=?", (self.peer, name)).fetchone()
            return row[0] if row else ""
        raise ValueError("Unknown return operation.")

    def send(self, path):
        enqueue(self.folder, self.peer, Path(path))


def handle_returns(folder, fallback_repo, stopping, status):
    processed = set()
    while not stopping.wait(2):
        try:
            for archive in (folder / "incoming").glob("*/*.we-return.zip"):
                peer = archive.parent.name
                request = archive.name.split(".")[0]
                if (peer, request) in processed:
                    continue
                phone = LocalPhone(folder, peer)
                inbox = folder / "restores" / peer
                inbox.mkdir(parents=True, exist_ok=True)
                cache = inbox / request
                if not list(phone.incoming.glob(request + ".approve.*")):
                    with database(folder) as db:
                        if db.execute("SELECT 1 FROM outgoing WHERE phone=? AND name GLOB ?",
                                      (peer, request + ".review.*.txt")).fetchone():
                            continue
                try:
                    info = receive_phone.restore.archive_info(archive)
                    with database(folder) as db:
                        row = db.execute("SELECT repo FROM outgoing WHERE phone=? AND digest=? AND repo IS NOT NULL",
                                         (peer, info["base"])).fetchone()
                    repo = Path(row[0]) if row else fallback_repo()
                    if not repo:
                        status("A phone session is waiting. Select its destination worktree on this laptop.")
                        continue
                    receive_phone.process(phone, request, repo, inbox, wait=False)
                except (ValueError, OSError, KeyError, receive_phone.restore.BadZipFile) as exc:
                    cache.mkdir(exist_ok=True)
                    blocked = cache / (request + ".blocked.txt")
                    receive_phone.restore.write_new_or_same(blocked, str(exc) + "\nEND " + request + "\n")
                    phone.send(blocked)
                if (cache / "result.json").exists() or (cache / (request + ".blocked.txt")).exists():
                    processed.add((peer, request))
        except (OSError, sqlite3.Error) as exc:
            status("Return receiver: " + str(exc))


def route(handler):
    """All /v1/files endpoints require the credential of an approved device."""
    folder = handler.server.transfer_folder
    peer = authenticate(folder, handler.headers.get("Authorization", ""))
    if not peer:
        return handler.reply(403, "unknown_phone")
    method, path = handler.command, handler.path
    try:
        if method == "GET" and path == "/v1/files":
            with database(folder) as db:
                rows = db.execute("SELECT name,digest,size FROM outgoing WHERE phone=? AND delivered=0 ORDER BY rowid LIMIT 32",
                                  (peer,)).fetchall()
            return handler.send_json(200, {"files": [dict(name=n, sha256=d, size=s) for n,d,s in rows]})
        if method == "PUT" and path.startswith("/v1/files/"):
            name = path.removeprefix("/v1/files/")
            match = UPLOAD.fullmatch(name)
            if not match:
                return handler.reply(400, "invalid_filename")
            size = int(handler.headers.get("Content-Length", 0))
            source = handler.rfile
            if ".approve." in name:
                if size not in (64,65):
                    return handler.reply(400, "invalid_approval")
                approval = source.read(size)
                if approval.rstrip(b"\n") != name.split(".approve.")[1].encode("ascii"):
                    return handler.reply(400, "invalid_approval")
                source = io.BytesIO(approval)
            store_file(folder / "incoming" / peer, name, source, size, handler.headers.get("X-SHA256", ""))
            return handler.reply(200, "verified")
        match = re.fullmatch(r"/v1/files/([A-Za-z0-9._-]+)(/received)?", path)
        if match:
            name, ack = match.groups()
            with database(folder) as db:
                row = db.execute("SELECT digest,size FROM outgoing WHERE phone=? AND name=?", (peer,name)).fetchone()
                if not row:
                    return handler.reply(404, "unknown_file")
                checksum, size = row
                if method == "POST" and ack and handler.headers.get("X-SHA256") == checksum:
                    db.execute("UPDATE outgoing SET delivered=1 WHERE phone=? AND name=?", (peer,name))
                    db.commit()
                    return handler.reply(200, "verified")
            if method == "GET" and not ack:
                with (folder / "blobs" / checksum).open("rb") as source:
                    handler.send_response(200)
                    handler.send_header("Content-Length", str(size))
                    handler.send_header("Content-Type", "application/octet-stream")
                    handler.end_headers()
                    shutil.copyfileobj(source, handler.wfile, 256 * 1024)
                return
        return handler.reply(404, "unknown_endpoint")
    except FileExistsError:
        return handler.reply(409, "filename_conflict")
    except (ValueError, OverflowError):
        return handler.reply(400, "invalid_transfer")
    except (sqlite3.Error, OSError):
        return handler.reply(503, "transfer_unavailable")


def main():
    cli = argparse.ArgumentParser(description="Queue a session for an approved Work Everywhere phone.")
    cli.add_argument("--archive", type=Path)
    cli.add_argument("--repo", type=Path, help="Original laptop worktree for the return journey")
    cli.add_argument("--phone", help="Phone ID prefix shown by running without arguments")
    cli.add_argument("--wait", type=int, default=120, help="Seconds to wait for the phone receipt")
    args = cli.parse_args()
    folder = default_folder()
    if not (folder / "devices.sqlite3").exists():
        sys.exit("Run Pair a phone.cmd and scan its QR in Work Everywhere first.")
    init(folder)
    phones = devices(folder)
    if not args.archive:
        for key, name in phones:
            print(key[:12], name)
        return
    chosen = [(key, name) for key,name in phones if not args.phone or key.startswith(args.phone)]
    if len(chosen) != 1:
        sys.exit("Select one paired device with --phone ID. Run without arguments to list devices.")
    if not OUTBOUND.fullmatch(args.archive.name):
        cli.error("Expected a session archive ending in .we-session.zip")
    key, name = chosen[0]
    checksum = enqueue(folder, key, args.archive, args.repo)
    deadline = time.monotonic() + args.wait
    while True:
        with database(folder) as db:
            delivered = db.execute("SELECT delivered FROM outgoing WHERE phone=? AND name=?", (key,args.archive.name)).fetchone()[0]
        if delivered:
            print("VERIFIED", name, "agent_sessions/" + args.archive.name, checksum)
            return
        if time.monotonic() >= deadline:
            sys.exit("QUEUED. Open Wi-Fi transfers.cmd and Work Everywhere on the same LAN. Retry with the same archive.")
        time.sleep(1)


if __name__ == "__main__":
    try:
        main()
    except (ValueError, OSError, sqlite3.Error) as exc:
        sys.exit(str(exc))
