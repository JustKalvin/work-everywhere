"""Run with uv run --with segno --with cryptography python tools/test_wifi_sessions.py."""
from contextlib import closing
import hashlib
import http.client
import json
import os
from pathlib import Path
import secrets
import ssl
import tempfile
import threading
import time
import unittest
from unittest.mock import patch
import uuid
from zipfile import ZipFile

import pair_laptop as pairing
import wifi_sessions as wifi
from make_transfer_fixtures import make, git


class WifiTransferTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.folder = Path(temp.name)
        with patch.object(wifi, "PORT", 0):
            self.server = pairing.PairingServer("127.0.0.1", self.folder, transfers=True)
        worker = threading.Thread(target=self.server.listen)
        worker.start()
        self.addCleanup(worker.join, 3)
        self.addCleanup(self.server.stop)
        self.tls = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
        self.tls.check_hostname = False
        self.tls.load_verify_locations(cafile=str(self.folder/"identity.pem"))
        self.token = secrets.token_urlsafe(32)
        self.server.decision.put(True)
        data = json.dumps(dict(phoneName="Test phone",deviceCredential=self.token)).encode()
        self.assertEqual(200,self.request("POST","/v1/pair",data,token=self.server.code)[0])
        self.key = wifi.devices(self.folder)[0][0]

    def request(self, method, path, body=None, token=None, checksum=None):
        headers = {"Authorization": "Bearer "+(token or self.token)}
        if checksum:
            headers["X-SHA256"] = checksum
        with closing(http.client.HTTPSConnection(*self.server.server_address,context=self.tls,timeout=5)) as conn:
            conn.request(method,path,body,headers)
            res = conn.getresponse()
            return res.status,res.read()

    def test_session_download_remains_queued_until_verified(self):
        archive = self.folder/"sample.we-session.zip"
        archive.write_bytes(b"synthetic outbound bytes")
        checksum = wifi.enqueue(self.folder,self.key,archive)
        status, body = self.request("GET","/v1/files")
        self.assertEqual(200,status)
        self.assertEqual(checksum,json.loads(body)["files"][0]["sha256"])
        path = "/v1/files/"+archive.name
        self.assertEqual((200,archive.read_bytes()),self.request("GET",path))
        self.assertEqual(403,self.request("GET",path,token=secrets.token_urlsafe(32))[0])
        self.assertNotEqual(200,self.request("POST",path+"/received",checksum="0"*64)[0])
        self.assertEqual(200,self.request("POST",path+"/received",checksum=checksum)[0])
        self.assertEqual([],json.loads(self.request("GET","/v1/files")[1])["files"])
        self.assertEqual(checksum,wifi.enqueue(self.folder,self.key,archive))
        archive.write_bytes(b"different")
        with self.assertRaises(FileExistsError): wifi.enqueue(self.folder,self.key,archive)

    def test_return_retry_and_conflict_receipt(self):
        request = str(uuid.uuid4())
        path = "/v1/files/"+request+".we-return.zip"
        data = b"synthetic return"
        checksum = hashlib.sha256(data).hexdigest()
        self.assertEqual(400,self.request("PUT",path,data,checksum="0"*64)[0])
        self.assertEqual(200,self.request("PUT",path,data,checksum=checksum)[0])
        self.assertEqual(200,self.request("PUT",path,data,checksum=checksum)[0])
        self.assertEqual(409,self.request("PUT",path,b"other",checksum=hashlib.sha256(b"other").hexdigest())[0])
        receipt = self.folder/(request+".conflict.0123456789ab.txt")
        receipt.write_text("Synthetic conflict")
        wifi.LocalPhone(self.folder,self.key).send(receipt)
        self.assertEqual(200,self.request("GET","/v1/files/"+receipt.name)[0])

    def test_conflicting_session_returns_to_separate_worktree_after_phone_approval(self):
        with patch.dict(os.environ,{"CODEX_HOME":str(self.folder/"codex-home"),"CLAUDE_CONFIG_DIR":str(self.folder/"claude-home")}):
            for agent in ("codex","claude"):
                with self.subTest(agent=agent):
                    self.roundtrip(agent)

    def roundtrip(self, agent):
        work=self.folder/agent
        repo,phone=work/"laptop",work/"phone"
        repo.mkdir(parents=True)
        git(repo,"init","-q","-b","main")
        for key,val in (("user.name","Fixture"),("user.email","fixture@example.invalid")):
            git(repo,"config",key,val)
        (repo/"same.txt").write_bytes(b"base\n")
        git(repo,"add",".")
        git(repo,"commit","-qm","departure")
        make(work,repo,agent)
        outbound=work/(agent+".we-session.zip")
        (work/(agent+".zip")).rename(outbound)
        base=wifi.enqueue(self.folder,self.key,outbound,repo)
        wifi.receive_phone.restore.remember(repo,outbound)
        with ZipFile(outbound) as z:
            session=json.loads(z.read("manifest.json"))["session"]
            rows=[json.loads(line) for line in z.read("thread.jsonl").splitlines()]
        git(work,"clone","-q",str(repo),str(phone))
        git(phone,"config","user.name","Phone")
        git(phone,"config","user.email","phone@example.invalid")
        git(phone,"commit","--allow-empty","-qm","Index snapshot")
        (phone/"same.txt").write_bytes(b"phone\n")
        git(phone,"commit","-qam","Working snapshot")
        git(phone,"branch","transfer")
        bundle=work/"return.bundle"
        git(phone,"bundle","create",str(bundle),"refs/heads/transfer")
        (repo/"same.txt").write_bytes(b"laptop\n")
        request=str(uuid.uuid4())
        android_root="/data/user/0/fixture/home/projects/demo"
        for row in rows:
            if "cwd" in row: row["cwd"]=android_root
            if "cwd" in row.get("payload",{}): row["payload"]["cwd"]=android_root
        archive=work/(request+".we-return.zip")
        with ZipFile(archive,"w") as z:
            z.writestr("return-info","\n".join([request,agent,session,base,"main","sha1","",android_root])+"\n")
            z.writestr("thread.jsonl","".join(json.dumps(r)+"\n" for r in rows))
            z.write(bundle,"return.bundle")
        self.assertEqual(200,self.request("PUT","/v1/files/"+archive.name,archive.read_bytes(),checksum=wifi.digest(archive))[0])
        stop=threading.Event()
        worker=threading.Thread(target=wifi.handle_returns,args=(self.folder,lambda:None,stop,print))
        worker.start()
        def receipt(part):
            for _ in range(100):
                files=json.loads(self.request("GET","/v1/files")[1])["files"]
                for item in files:
                    if item["name"].startswith(request+"."+part):
                        return self.request("GET","/v1/files/"+item["name"])[1].decode()
                    if item["name"]==request+".blocked.txt":
                        self.fail(self.request("GET","/v1/files/"+item["name"])[1].decode())
                time.sleep(.2)
            self.fail("Missing "+part)
        try:
            self.assertIn("same.txt",receipt("conflict."))
            review=receipt("review.")
            self.assertIn("Mode: conflict",review)
            plan=next(line.split()[1] for line in review.splitlines() if line.startswith("PLAN "))
            body=(plan+"\n").encode()
            self.assertEqual(200,self.request("PUT","/v1/files/"+request+".approve."+plan,body,checksum=hashlib.sha256(body).hexdigest())[0])
            self.assertIn("resume",receipt("done."))
            result=json.loads((self.folder/"restores"/self.key/request/"result.json").read_bytes())
            self.assertEqual("phone\n",(Path(result["cwd"])/"same.txt").read_text())
            self.assertEqual(b"laptop\n",(repo/"same.txt").read_bytes())
        finally:
            stop.set()
            worker.join(8)


if __name__ == "__main__":
    unittest.main()
