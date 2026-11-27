# /// script
# requires-python = ">=3.11"
# dependencies = ["cryptography>=46", "segno>=1.6,<2"]
# ///
"""Display a one-use invitation to pair an Android phone with this laptop."""
import argparse
import base64
import hashlib
import hmac
import io
import ipaddress
import json
import os
from pathlib import Path
import queue
import re
import secrets
import socket
import sqlite3
import ssl
import sys
import threading
import time
import tkinter as tk
from contextlib import closing
from datetime import datetime, timedelta, timezone
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from tkinter import filedialog, ttk

import segno
import wifi_sessions as wifi
from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.x509.oid import NameOID


PAIR_PATH = "/v1/pair"
LIFETIME = 300


def lan_address():
    # A UDP connect asks the OS which interface it would use. No packet is sent.
    try:
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as route:
            route.connect(("192.0.2.1", 9))
            return route.getsockname()[0]
    except OSError:
        for address in socket.gethostbyname_ex(socket.gethostname())[2]:
            if not ipaddress.IPv4Address(address).is_loopback:
                return address
    raise ValueError("Connect to Wi-Fi or a hotspot, or specify --host with the laptop's LAN IPv4 address.")


def server_identity(folder):
    folder.mkdir(mode=0o700, parents=True, exist_ok=True)
    pem = folder / "identity.pem"
    db = sqlite3.connect(folder / "devices.sqlite3")
    try:
        # Only one pairing window may publish the initial TLS identity.
        db.execute("BEGIN IMMEDIATE")
        db.execute("CREATE TABLE IF NOT EXISTS phones (credential_sha256 TEXT PRIMARY KEY, name TEXT, paired_at TEXT)")
        if not pem.exists():
            key = ec.generate_private_key(ec.SECP256R1())
            name = x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, "Work Everywhere")])
            now = datetime.now(timezone.utc)
            cert = (
                x509.CertificateBuilder()
                .subject_name(name)
                .issuer_name(name)
                .public_key(key.public_key())
                .serial_number(x509.random_serial_number())
                .not_valid_before(now - timedelta(minutes=5))
                .not_valid_after(now + timedelta(days=3650))
                .sign(key, hashes.SHA256())
            )
            pending = pem.with_suffix(".pending")
            flags = os.O_WRONLY | os.O_CREAT | os.O_TRUNC | getattr(os, "O_BINARY", 0)
            with os.fdopen(os.open(pending, flags, 0o600), "wb") as out:
                out.write(cert.public_bytes(serialization.Encoding.PEM))
                out.write(key.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.PKCS8,
                                            serialization.NoEncryption()))
                out.flush()
                os.fsync(out.fileno())
            os.replace(pending, pem)
        db.commit()
    finally:
        db.close()
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    context.minimum_version = ssl.TLSVersion.TLSv1_2
    context.load_cert_chain(pem)
    cert = x509.load_pem_x509_certificate(pem.read_bytes())
    return context, cert.fingerprint(hashes.SHA256()).hex()


class PairingServer(ThreadingHTTPServer):
    def __init__(self, host, folder, transfers=False, invite=True):
        self.context, self.fingerprint = server_identity(folder)
        self.database = folder / "devices.sqlite3"
        self.code = secrets.token_urlsafe(32)
        self.deadline = time.monotonic() + LIFETIME
        self.expiry = int(time.time()) + LIFETIME
        self.events = queue.Queue()
        self.decision = queue.Queue()
        self.closed = threading.Event()
        self.claimed = False
        self.lock = threading.Lock()
        self.transfer_folder = folder if transfers else None
        self.invite = invite
        self.repo = None
        if transfers:
            wifi.init(folder)
        super().__init__((host, wifi.PORT if transfers else 0), PairRequest)
        self.timeout = 0.25

    def invitation(self):
        host, port = self.server_address
        return json.dumps({"type": "work-everywhere.pair", "version": 1, "laptop": socket.gethostname(),
                           "url": f"https://{host}:{port}{PAIR_PATH}", "certSha256": self.fingerprint,
                           "code": self.code, "expiresAt": self.expiry}, separators=(",", ":"))

    def get_request(self):
        raw, address = super().get_request()
        raw.settimeout(5)
        try:
            return self.context.wrap_socket(raw, server_side=True), address
        except OSError:
            raw.close()
            raise

    def listen(self):
        try:
            while not self.closed.is_set() and (self.transfer_folder or (self.available() and not self.claimed)):
                self.handle_request()
        finally:
            self.server_close()

    def available(self):
        return not self.closed.is_set() and time.monotonic() < self.deadline

    def stop(self):
        self.closed.set()
        self.decision.put(False)


class PairRequest(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass  # The invitation and the phone credential are never written to request logs.

    def reply(self, status, message):
        self.send_json(status, {"status": message})

    def send_json(self, status, data):
        body = json.dumps(data).encode()
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(body)

    def do_POST(self):
        server = self.server
        if self.path.startswith("/v1/files") and server.transfer_folder:
            return wifi.route(self)
        if self.path != PAIR_PATH:
            return self.reply(404, "unknown_endpoint")
        if not server.invite or server.claimed or not server.available():
            return self.reply(410, "invitation_closed")
        authorization = self.headers.get("Authorization", "").encode("latin1")
        if not hmac.compare_digest(authorization, ("Bearer " + server.code).encode()):
            return self.reply(403, "invalid_invitation")
        try:
            length = int(self.headers.get("Content-Length", "0"))
            if not 0 < length <= 1024:
                return self.reply(400, "invalid_length")
            payload = json.loads(self.rfile.read(length))
            name, credential = payload["phoneName"], payload["deviceCredential"]
            if not isinstance(name, str) or not 1 <= len(name.strip()) <= 64 or not name.isprintable():
                raise ValueError()
            if not isinstance(credential, str) or not re.fullmatch(r"[A-Za-z0-9_-]{43}", credential):
                raise ValueError()
            raw = base64.urlsafe_b64decode(credential + "=")
            if base64.urlsafe_b64encode(raw).decode().rstrip("=") != credential:
                raise ValueError()
        except (ValueError, TypeError, KeyError):
            return self.reply(400, "invalid_phone")

        with server.lock:
            if server.claimed or not server.available():
                return self.reply(410, "invitation_closed")
            server.claimed = True
        server.events.put(("confirm", name.strip()))
        try:
            approved = server.decision.get(timeout=max(0, server.deadline - time.monotonic()))
        except queue.Empty:
            approved = False
        if not approved or not server.available():
            server.events.put(("finished", "Pairing cancelled."))
            return self.reply(403, "not_approved")
        try:
            with closing(sqlite3.connect(server.database)) as db, db:
                db.execute(
                    "INSERT INTO phones (credential_sha256, name, paired_at) VALUES (?, ?, ?) "
                    "ON CONFLICT(credential_sha256) DO UPDATE SET name=excluded.name, paired_at=excluded.paired_at",
                    (hashlib.sha256(raw).hexdigest(), name.strip(), datetime.now(timezone.utc).isoformat()),
                )
        except sqlite3.Error:
            server.events.put(("finished", "Could not save this pairing. Please try again."))
            return self.reply(500, "storage_error")
        server.events.put(("finished", f"Paired with {name.strip()}."))
        self.reply(200, "paired")

    def do_GET(self):
        if self.server.transfer_folder and self.path.startswith("/v1/files"):
            return wifi.route(self)
        self.reply(404, "unknown_endpoint")

    do_PUT = do_GET


def show_qr(window, server):
    window.title("Work Everywhere · Pair a phone")
    frame = ttk.Frame(window, padding=20)
    frame.pack()
    ttk.Label(frame, text="Pair a phone" if server.invite else "Wi-Fi transfers", font=("Segoe UI", 18, "bold")).pack(anchor="w")
    message = tk.StringVar(value=f"Scan this code to pair with {socket.gethostname()}.")
    ttk.Label(frame, textvariable=message, wraplength=360).pack(anchor="w", pady=(6, 12))
    png = io.BytesIO()
    segno.make_qr(server.invitation(), error="m").save(png, kind="png", scale=5, border=4)
    image = tk.PhotoImage(master=window, data=base64.b64encode(png.getvalue()))
    qr = ttk.Label(frame, image=image)
    if server.invite:
        qr.pack()
    status = tk.StringVar()
    ttk.Label(frame, textvariable=status).pack(anchor="w", pady=(8, 0))
    actions = ttk.Frame(frame)

    def choose(value):
        actions.pack_forget()
        server.decision.put(value)

    ttk.Button(actions, text="Decline", command=lambda: choose(False)).pack(side="left")
    ttk.Button(actions, text="Pair phone", command=lambda: choose(True)).pack(side="left", padx=8)

    if server.transfer_folder:
        ttk.Label(frame, text=f"Laptop address: {server.server_address[0]}").pack(anchor="w")
        note = tk.StringVar(value="Wi-Fi transfers are on while this window is open.")
        ttk.Label(frame, textvariable=note, wraplength=360).pack(anchor="w", pady=6)
        def select_worktree():
            path = filedialog.askdirectory(title="Select a worktree for phone-originated sessions")
            if path:
                try:
                    server.repo = Path(wifi.receive_phone.restore.value(Path(path), "rev-parse", "--show-toplevel")).resolve()
                    note.set("Return worktree: " + str(server.repo))
                except (ValueError, OSError) as exc:
                    note.set(str(exc))
        ttk.Button(frame, text="Select return worktree", command=select_worktree).pack(anchor="w")
        notices = queue.Queue(maxsize=1)
        def report(text):
            if notices.empty():
                notices.put_nowait(text)
        def update_note():
            if not notices.empty():
                note.set(notices.get_nowait())
            window.after(1000, update_note)
        window.after(1000, update_note)
        threading.Thread(target=wifi.handle_returns, args=(server.transfer_folder, lambda: server.repo, server.closed, report),
                         daemon=True).start()
        if not server.invite:
            window.title("Work Everywhere · Wi-Fi transfers")
            message.set("Wi-Fi receiver ready. Open Work Everywhere on your paired phone.")

    def refresh():
        remaining = max(0, int(server.deadline - time.monotonic() + 0.99))
        status.set(f"{server.server_address[0]}   ·   Expires in {remaining // 60}:{remaining % 60:02}")
        while not server.events.empty():
            event, text = server.events.get_nowait()
            qr.pack_forget()
            if event == "confirm":
                message.set(f"Allow {text} to pair with this laptop?")
                actions.pack(anchor="w", pady=8)
            else:
                message.set(text)
                actions.pack_forget()
                status.set("")
                return
        if remaining:
            window.after(200, refresh)
        else:
            qr.pack_forget()
            actions.pack_forget()
            message.set("Invitation expired. Close this window and open Pair a phone again for a new code.")
            status.set("")
    if server.invite:
        refresh()
    window.mainloop()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--host", type=ipaddress.IPv4Address, help="Laptop LAN IPv4 address to bind and advertise")
    parser.add_argument("--receive", action="store_true", help="Run transfers using existing pairings")
    parser.add_argument("--repo", type=Path, help="Default return worktree for sessions created on the phone")
    args = parser.parse_args()
    host = args.host or ipaddress.IPv4Address(lan_address())
    if host.is_unspecified or host.is_multicast:
        parser.error("Choose the IPv4 address of one laptop network adapter.")
    folder = Path(os.environ["LOCALAPPDATA"]) / "WorkEverywhere" / "wifi-pairing"
    window = tk.Tk()
    server = PairingServer(str(host), folder, transfers=True, invite=not args.receive)
    if args.repo:
        server.repo = Path(wifi.receive_phone.restore.value(args.repo, "rev-parse", "--show-toplevel")).resolve()
    worker = threading.Thread(target=server.listen, daemon=True)
    worker.start()
    try:
        show_qr(window, server)
    finally:
        server.stop()
        worker.join(timeout=6)


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError, sqlite3.Error, tk.TclError) as exc:
        sys.exit(f"Could not open pairing: {exc}")
