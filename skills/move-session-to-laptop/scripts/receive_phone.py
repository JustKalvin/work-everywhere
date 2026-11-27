"""Receive phone-initiated Work Everywhere returns on one paired Windows USB device."""
import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import time

import return_session as restore


HERE = Path(__file__).resolve().parent
MTP = HERE.parents[1] / "move-session-to-phone/scripts/phone-transfer.ps1"
REQUEST = re.compile(r"[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}")


class UsbError(Exception):
    pass


class Phone:
    def __init__(self, device=None, storage=None):
        self.device = device
        self.storage = storage

    def call(self, *args):
        cmd = ["powershell.exe", "-NoProfile", "-File", str(MTP), "-Machine"]
        if self.device:
            cmd.extend(["-DeviceId", self.device])
        if self.storage:
            cmd.extend(["-StorageName", self.storage])
        result = subprocess.run([*cmd, *map(str, args)], capture_output=True, encoding="utf-8", errors="replace")
        if result.returncode:
            raise UsbError(result.stderr.strip() or "USB File Transfer unavailable")
        return result.stdout.strip()

    def receive(self, name, inbox):
        self.call("-ReturnAction", "Receive", "-Name", name, "-LocalDirectory", inbox)
        return inbox / name

    def send(self, path):
        self.call("-ReturnAction", "Receipt", "-Archive", path)


def restore_command(*args):
    result = subprocess.run([sys.executable, "-B", str(HERE / "return_session.py"), *map(str, args)],
                            capture_output=True, encoding="utf-8", errors="replace")
    if result.returncode:
        raise ValueError(result.stderr.strip() or "Restore failed.")
    return json.loads(result.stdout)


def review_text(plan, repo, request):
    lines = ["Worktree laptop: " + str(repo), "Tujuan: " + plan["destination"],
             "Branch: " + plan["branch"], "Mode: " + plan["route"]]
    if plan["route"] == "isolated":
        lines.append("Snapshot awal tidak tersedia. Versi HP akan dipulihkan di worktree terpisah.")
    if plan["conflicts"]:
        lines.append("Bentrok. Periksa path berikut:")
        lines.extend("  " + repr(path) for path in plan["conflicts"])
    if plan["removed_from_original"]:
        lines.append("Konfirmasi penghapusan dari worktree asal diperlukan untuk:")
        lines.extend("  " + repr(path) for path in plan["removed_from_original"])
    lines.extend(["PLAN " + plan["plan"], "END " + request])
    return "\n".join(lines) + "\n"


def process(phone, request, repo, inbox, wait=True):
    if not REQUEST.fullmatch(request):
        raise ValueError("Invalid transfer ID.")
    cache = inbox / request
    cache.mkdir(exist_ok=True)
    blocked = cache / (request + ".blocked.txt")
    if blocked.is_file():
        phone.send(blocked)
        return
    try:
        archive = phone.receive(request + ".we-return.zip", inbox)
        info = restore.archive_info(archive)
        if info["request"] != request:
            raise ValueError("Transfer ID differs from the ZIP metadata.")
        opts = [archive, "--repo", repo, "--inbox", inbox]
        if not (cache / "result.json").is_file():
            common = Path(restore.value(repo, "rev-parse", "--path-format=absolute", "--git-common-dir"))
            if not info["base"]:
                opts += ["--isolated"]
            elif not (common / "work-everywhere-departures" / (info["base"] + ".json")).is_file():
                name = phone.call("-ReturnAction", "FindDeparture", "-Name", info["base"])
                if name:
                    opts += ["--departure", phone.receive(name, inbox)]
                else:
                    opts += ["--isolated"]
        plan = restore_command(*opts)
        if "session" in plan:  # Already applied, e.g. the cable was disconnected before the receipt arrived.
            phone.send(plan["receipt"])
            return
        if plan.get("receipt"):
            phone.send(plan["receipt"])
        token = plan["plan"]
        review = cache / (request + ".review." + token[:12] + ".txt")
        if any(p != review for p in cache.glob(request + ".review.*.txt")):
            raise ValueError("Rencana laptop berubah. Periksa repo dan mulai transfer baru dari HP.")
        text = review_text(plan, repo, request)
        restore.write_new_or_same(review, text)
        phone.send(review)
        print(text, flush=True)
        print("Waiting for the matching plan approval from the phone…", flush=True)
        while phone.call("-ReturnAction", "Approved", "-Name", request + ".approve." + token) != "APPROVED":
            if not wait:
                return
            time.sleep(4)
        done = restore_command(*opts, "--apply", token)
        phone.send(done["receipt"])
        print("Restored:", done["cwd"], "|", done["session"], flush=True)
    except (ValueError, OSError, KeyError, restore.BadZipFile) as exc:
        why = str(exc)
        restore.write_new_or_same(blocked, "Pemulihan terhenti. " + why + "\nEND " + request + "\n")
        phone.send(blocked)
        print("Transfer stopped:", why, flush=True)


def serve(phone, repo, inbox):
    print("Work Everywhere USB receiver\nPaired laptop worktree:", repo, flush=True)
    print("Start the skill in the phone conversation. Keep this window open. Ctrl+C stops the receiver.", flush=True)
    message = None
    while True:
        try:
            if not phone.storage:
                binding = json.loads(phone.call())
                phone.device, phone.storage = binding["DeviceId"], binding["Storage"]
                print("Paired with", binding["Phone"], "·", binding["Storage"], flush=True)
            for request in phone.call("-ReturnAction", "Pending").splitlines():
                if REQUEST.fullmatch(request):
                    process(phone, request, repo, inbox)
            if message:
                print("USB File Transfer ready.", flush=True)
            message = None
        except UsbError as exc:
            reason = str(exc).splitlines()[0]
            if reason != message:
                print("Waiting for USB File Transfer:", reason, flush=True)
            message = reason
        time.sleep(5)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo", type=Path, default=Path.cwd(), help="Original laptop worktree paired with the phone")
    parser.add_argument("--device-id", help="Windows MTP device ID (auto-pairs if exactly one phone is available)")
    args = parser.parse_args()
    repo = Path(restore.value(args.repo, "rev-parse", "--show-toplevel")).resolve()
    inbox = Path(os.environ["LOCALAPPDATA"]) / "WorkEverywhere/returns"
    if inbox.resolve().is_relative_to(repo):
        raise ValueError("Keep the USB inbox outside the paired worktree.")
    inbox.mkdir(parents=True, exist_ok=True)
    import msvcrt
    with (inbox / "usb-receiver.lock").open("a+b") as lock:
        lock.seek(0)
        try:
            msvcrt.locking(lock.fileno(), msvcrt.LK_NBLCK, 1)
        except OSError:
            raise ValueError("The USB receiver is already open. Use its window or close it before switching worktrees.") from None
        serve(Phone(args.device_id), repo, inbox)


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        pass
    except (OSError, ValueError) as failure:
        sys.exit(str(failure))
