"""Prepare synthetic laptop exports for the signed Android acceptance test."""
import json
from pathlib import Path
import tempfile
import uuid
from export_session import export, git


def make(output, repo, agent):
    session = str(uuid.uuid4())
    timestamp = "2026-11-27T10:00:00.000Z"
    user = "Remember the code word SAPPHIRE-SEVEN for the next turn."
    answer = "I will remember it."
    if agent == "codex":
        records = [
            ("session_meta", dict(id=session, session_id=session, timestamp=timestamp, cwd=str(repo), originator="codex_cli_rs",
                                 cli_version="0.172.0", source="cli", model_provider="fixture")),
            ("response_item", dict(type="message", role="user", content=[dict(type="input_text", text=user)])),
            ("event_msg", dict(type="user_message", message=user, images=[], text_elements=[])),
            ("response_item", dict(type="message", role="assistant", content=[dict(type="output_text", text=answer)])),
            ("event_msg", dict(type="agent_message", message=answer))]
        rows = [dict(timestamp=timestamp, type=kind, payload=payload) for kind, payload in records]
    else:
        user_id = str(uuid.uuid4())
        base = dict(timestamp=timestamp, sessionId=session, cwd=str(repo), version="2.1.326", isSidechain=False, userType="external")
        rows = [dict(base, type="user", uuid=user_id, parentUuid=None, message=dict(role="user", content=user)),
                dict(base, type="assistant", uuid=str(uuid.uuid4()), parentUuid=user_id,
                     message=dict(id="msg_fixture", type="message", role="assistant", model="claude-sonnet-4-6",
                                  content=[dict(type="text", text=answer)], stop_reason="end_turn",
                                  usage=dict(input_tokens=5, output_tokens=4)))]
    transcript = repo.parent / (session + ".jsonl")
    transcript.write_text("".join(json.dumps(row) + "\n" for row in rows), encoding="utf-8")
    export(repo, agent, session, transcript, repo, output / (agent + ".zip"))


if __name__ == "__main__":
    with tempfile.TemporaryDirectory() as scratch:
        repo = Path(scratch) / "acceptance"
        repo.mkdir()
        git(repo, "init", "-b", "device-transfer")
        git(repo, "config", "user.name", "Fixture")
        git(repo, "config", "user.email", "fixture@example.invalid")
        tracked = repo / "partial.txt"
        tracked.write_bytes(b"base\n")
        git(repo, "add", ".")
        git(repo, "commit", "-m", "local laptop commit")
        tracked.write_bytes(b"staged\n")
        git(repo, "add", ".")
        tracked.write_bytes(b"working\n")
        (repo / "untracked.bin").write_bytes(bytes([0, 5, 10, 15]))
        assets = Path(__file__).resolve().parents[1] / ".build/device-acceptance"
        assets.mkdir(parents=True, exist_ok=True)
        # A new generation of fixtures has its own directory. Keep prior generations intact.
        dest = Path(tempfile.mkdtemp(dir=assets, prefix="fixtures-"))
        for selected in ("codex", "claude"):
            make(dest, repo, selected)
        print(dest)
