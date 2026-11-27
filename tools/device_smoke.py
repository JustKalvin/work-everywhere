"""Check the agent navigation and Sessions picker on a connected Android device."""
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


def action(node, label):
    description = node.get("content-desc", "").split(". ", 1)[0]
    return node.get("enabled") == "true" and (
        node.get("text") == label or (node.get("clickable") == "true" and description == label)
    )


def tap(label):
    node = wait_for(lambda n: action(n, label))
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", node["bounds"]))
    shell("input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--agent", choices=("Codex", "Claude Code"), default="Codex")
    parser.add_argument("--manual", action="store_true", help="Wait for the user to open Menu > Sessions for the chosen agent")
    args = parser.parse_args()
    if subprocess.run([adb, "shell", "pm", "path", package], capture_output=True).returncode:
        raise SystemExit("Install the signed Work Everywhere APK first")
    if not args.manual:
        shell("am", "start", "-W", "-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER",
              "-n", package + "/dev.workeverywhere.ConsoleActivity")
        wait_for(lambda n: action(n, "GitHub"))
        tap(args.agent)
        wait_for(lambda n: n.get("text") == "Open workspace" and n.get("enabled") == "true")
        tap("Menu")
        tap("Sessions")
    wait_for(lambda n: n.get("text") == "No sessions yet." or re.match(r"^#\d+\s", n.get("text", "")))
    if not args.manual:
        shell("input", "keyevent", "KEYCODE_BACK")
        tap("Menu")
        tap("Main menu")
    print(f"PASS: {args.agent} session picker opened on the device.")
