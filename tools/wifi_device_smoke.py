"""Run the signed Wi-Fi acceptance scenario on a connected POCO. Session bytes travel over the LAN."""
import argparse
import base64
import io
import json
import os
from pathlib import Path
import subprocess
import tempfile
import threading
import time
from unittest.mock import patch

from make_transfer_fixtures import git, make
import pair_laptop as pairing
import wifi_sessions as wifi


def run(scratch, host, adb):
    repo=scratch/"repo"
    repo.mkdir()
    git(repo,"init","-q","-b","main")
    git(repo,"config","user.name","Wi-Fi Fixture")
    git(repo,"config","user.email","fixture@example.invalid")
    (repo/"wifi.txt").write_bytes(b"departure\n")
    git(repo,"add",".")
    git(repo,"commit","-qm","test departure")
    make(scratch,repo,"codex")
    archive=scratch/"wireless-smoke.we-session.zip"
    (scratch/"codex.zip").rename(archive)
    wifi.receive_phone.restore.remember(repo,archive)
    (repo/"wifi.txt").write_bytes(b"laptop edit\n")
    state=scratch/"receiver"
    server=pairing.PairingServer(host,state,transfers=True)
    worker=threading.Thread(target=server.listen)
    def enroll():
        event,name=server.events.get(timeout=120)
        assert event=="confirm" and name
        server.decision.put(True)
        for _ in range(100):
            peers=wifi.devices(state)
            if peers:
                wifi.enqueue(state,peers[0][0],archive,repo)
                return
            time.sleep(.1)
        raise RuntimeError("Phone enrollment failed.")
    enrolling=threading.Thread(target=enroll,daemon=True)
    restoring=threading.Thread(target=wifi.handle_returns,args=(state,lambda:repo,server.closed,print))
    worker.start()
    enrolling.start()
    restoring.start()
    try:
        image=io.BytesIO()
        pairing.segno.make_qr(server.invitation(),error="m").save(image,kind="png",scale=4,border=4)
        png=base64.b64encode(image.getvalue()).decode()
        result=subprocess.run([adb,"shell","am","instrument","-w","-e","scenario","wifi","-e","png",png,
                               "dev.workeverywhere.acceptance/dev.workeverywhere.DeviceAcceptance"],
                              capture_output=True,encoding="utf-8",errors="replace",timeout=180)
        print(result.stdout,result.stderr,flush=True)
        if result.returncode or "INSTRUMENTATION_CODE: -1" not in result.stdout or "Verified QR" not in result.stdout:
            raise RuntimeError("Wi-Fi device scenario failed.")
        records=list((state/"restores").glob("*/*/result.json"))
        assert len(records)==1
        restored=json.loads(records[0].read_bytes())
        assert (Path(restored["cwd"])/"wifi.txt").read_text()=="phone edit\n"
        assert (repo/"wifi.txt").read_text()=="laptop edit\n"
        print("PASS: phone and laptop edits preserved in separate worktrees; phone received conflict, review and final receipt.")
    finally:
        server.stop()
        worker.join(6)
        restoring.join(20)


if __name__=="__main__":
    cli=argparse.ArgumentParser(description=__doc__)
    cli.add_argument("--host",default=pairing.lan_address())
    cli.add_argument("--adb",default="adb")
    args=cli.parse_args()
    with tempfile.TemporaryDirectory(prefix="work-everywhere-wifi-device-") as temp:
        root=Path(temp)
        with patch.dict(os.environ,{"CODEX_HOME":str(root/"codex-home"),"CLAUDE_CONFIG_DIR":str(root/"claude-home")}):
            run(root,args.host,args.adb)
