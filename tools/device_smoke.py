"""Exercise the on-device login-free terminal diagnostics through the APK UI."""
import argparse
import os
import re
import shutil
import subprocess
import time
import xml.etree.ElementTree as ET
from pathlib import Path

adb = shutil.which("adb") or str(Path(os.environ["LOCALAPPDATA"]) / "Android/Sdk/platform-tools/adb.exe")
package = "com.termux"


def shell(*args):
    return subprocess.check_output([adb, "shell", *args], text=True, encoding="utf-8", errors="replace")


def nodes():
    # MIUI writes the hierarchy to the controlling terminal, separately from stdout.
    result = subprocess.run([adb, "shell", "-tt", "uiautomator", "dump", "/dev/tty"],
                            capture_output=True, text=True, encoding="utf-8", errors="replace")
    if result.returncode == 137:
        # MIUI sometimes reclaims the short-lived accessibility process during a transition.
        return []
    result.check_returncode()
    xml = result.stdout
    start, end = xml.find("<hierarchy"), xml.rfind("</hierarchy>")
    if start == -1 or end == -1:
        return []
    return [n.attrib for n in ET.fromstring(xml[start:end + 12]).iter("node") if n.get("package") == package]


def wait_for(predicate, timeout=120):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        for node in nodes():
            if predicate(node):
                return node
        time.sleep(1)
    raise RuntimeError("Expected Work Everywhere UI did not appear; inspect the device")


def tap(label):
    node = wait_for(lambda n: n.get("text") == label and n.get("enabled") == "true")
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", node["bounds"]))
    shell("input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--agent", choices=("Codex", "Claude Code"), default="Codex")
    parser.add_argument("--manual", action="store_true", help="Wait for the user to open the chosen agent's CLI diagnostics")
    args = parser.parse_args()
    if subprocess.run([adb, "shell", "pm", "path", package], capture_output=True).returncode:
        raise SystemExit("Install the signed Work Everywhere APK first")
    if not args.manual:
        shell("am", "start", "-W", "--activity-reorder-to-front", "-n", package + "/dev.workeverywhere.ConsoleActivity")
        first = wait_for(lambda n: n.get("text") in ("Sesi", args.agent) and n.get("enabled") == "true")
        if first.get("text") == "Sesi":
            tap("Sesi")
            tap("Back to menu")
        tap(args.agent)
        wait_for(lambda n: n.get("text") == "Buka folder kerja" and n.get("enabled") == "true")
        tap("Sesi")
        tap("Periksa CLI")
    expected = ("GNU bash", "git version", "gh version", "codex-cli" if args.agent == "Codex" else "Claude Code", "ripgrep")
    wait_for(lambda n: all(s in n.get("content-desc", "") for s in expected))
    print(f"PASS: The on-device PTY reported Bash, Git, gh, {args.agent}, and ripgrep.")
