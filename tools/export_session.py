"""Export one Codex or Claude Code conversation and its Git worktree for Work Everywhere."""
import argparse
import datetime
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import uuid
import zipfile


def git(repo, *args, check=True, input_bytes=None):
    result = subprocess.run(["git", "--no-optional-locks", "-C", str(repo), *args],
                            input=input_bytes, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    if check and result.returncode:
        raise ValueError(result.stderr.decode(errors="replace").strip() or "Git command failed")
    return result.stdout


def paths_for(agent, root, selected=None):
    if agent == "codex":
        folder = Path(os.environ.get("CODEX_HOME", Path.home() / ".codex")) / "sessions"
        pattern = "rollout-*" + (selected or "") + ".jsonl"
        files = folder.rglob(pattern)
    else:
        folder = Path(os.environ.get("CLAUDE_CONFIG_DIR", Path.home() / ".claude")) / "projects"
        files = folder.glob("*/" + (selected or "*") + ".jsonl")
    for file in files:
        try:
            with file.open(encoding="utf-8") as lines:
                for line in lines:
                    record = json.loads(line)
                    if agent == "codex":
                        if record.get("type") != "session_meta":
                            continue
                        meta = record["payload"]
                        identifier, cwd = meta["id"], meta["cwd"]
                    elif record.get("cwd") and record.get("sessionId"):
                        identifier, cwd = record["sessionId"], record["cwd"]
                    else:
                        continue
                    identifier = str(uuid.UUID(identifier))
                    if selected and identifier != selected:
                        break
                    source = Path(cwd).resolve()
                    if source == root or (root in source.parents and repo_root(source) == root):
                        yield identifier, file, source
                    break
        except (ValueError, KeyError, OSError):
            continue


def repo_root(directory):
    return Path(git(directory, "rev-parse", "--show-toplevel").decode().strip()).resolve()


def snapshot(repo):
    head = git(repo, "rev-parse", "--verify", "HEAD", check=False).decode().strip()
    branch = git(repo, "symbolic-ref", "--quiet", "--short", "HEAD", check=False).decode().strip()
    flags = ["--binary", "--full-index", "--no-textconv", "--no-ext-diff", "--no-renames",
             "--src-prefix=a/", "--dst-prefix=b/"]
    staged = git(repo, "diff", "--cached", *flags)
    working = git(repo, "diff", *flags)
    untracked = git(repo, "ls-files", "--others", "--exclude-standard", "-z").split(b"\0")
    names = ["diff", "--cached", "--name-only", "--no-renames", "-z"]
    visible = set(git(repo, *names, "--ita-visible-in-index").split(b"\0"))
    invisible = set(git(repo, *names, "--ita-invisible-in-index").split(b"\0"))
    intent = sorted(os.fsdecode(p) for p in visible - invisible if p)
    return head, branch, staged, working, [os.fsdecode(p) for p in untracked if p], intent


def export(repo, agent, identifier, transcript, cwd, output):
    if git(repo, "ls-files", "-u"):
        raise ValueError("Resolve Git conflicts before transfer.")
    flags = git(repo, "ls-files", "-v", "-z").split(b"\0")
    if any(row.startswith((b"S ", b"s ")) for row in flags):
        raise ValueError("Expand the sparse checkout before transfer.")
    if any(row[:1].islower() for row in flags):
        raise ValueError("Clear assume-unchanged on tracked files before transfer (git update-index --no-assume-unchanged).")
    tracked = git(repo, "ls-files", "--cached", "-z")
    attributes = git(repo, "check-attr", "-z", "--stdin", "filter", input_bytes=tracked).split(b"\0")
    if any(value not in (b"unspecified", b"unset") for value in attributes[2::3]):
        raise ValueError("Git LFS and other checkout filters require separate transfer of their file contents.")
    if any(row.startswith(b"160000 ") for row in git(repo, "ls-files", "--stage", "-z").split(b"\0")):
        raise ValueError("Transfer of Git submodules is not supported.")
    if git(repo, "rev-parse", "--is-shallow-repository").strip() == b"true":
        raise ValueError("Complete the shallow clone before transfer (git fetch --unshallow).")
    if output.resolve().is_relative_to(repo):
        raise ValueError("Save the transfer outside the worktree.")
    initial = snapshot(repo)
    head, branch, staged, working, paths, intent = initial
    origin = git(repo, "remote", "get-url", "origin", check=False).decode().strip()
    match = re.fullmatch(r"(?:https://github\.com/|git@github\.com:)([\w.-]+/[\w.-]+?)(?:\.git)?", origin)
    origin = "https://github.com/" + match[1] + ".git" if match else ""
    upstream = git(repo, "for-each-ref", "--format=%(upstream)", "refs/heads/" + branch).decode().strip() if branch else ""
    if not origin or not upstream.startswith("refs/remotes/origin/"):
        upstream = ""
    upstream_sha = git(repo, "rev-parse", "--verify", upstream, check=False).decode().strip() if upstream else ""
    meta = dict(version=1, agent=agent, session=identifier, project=repo.name, head=head, branch=branch,
                origin=origin, upstream=upstream, upstream_sha=upstream_sha,
                object_format=git(repo, "rev-parse", "--show-object-format").decode().strip(),
                cwd=cwd.relative_to(repo).as_posix(), intent=intent, executables=[
                    name for name in paths if os.name != "nt" and (repo / name).stat().st_mode & 0o111])
    # Keep partial files away from the user-chosen output. Reserve the final name without replacing anything.
    with tempfile.TemporaryDirectory(dir=output.parent) as temp:
        temp = Path(temp)
        bundle = temp / "history.bundle"
        if head:
            git(repo, "bundle", "create", str(bundle), "HEAD", *([upstream] if upstream_sha else []))
        archive = temp / "export.zip"
        with zipfile.ZipFile(archive, "x", compression=zipfile.ZIP_DEFLATED, allowZip64=True) as z:
            z.writestr("manifest.json", json.dumps(meta))
            if head:
                z.write(bundle, "history.bundle", compress_type=zipfile.ZIP_STORED)
            z.writestr("staged.patch", staged)
            z.writestr("working.patch", working)
            before = transcript.stat()
            z.write(transcript, "thread.jsonl")
            if transcript.stat().st_mtime_ns != before.st_mtime_ns:
                raise ValueError("The conversation changed during export. Pause the agent and retry.")
            fingerprints = {}
            for name in paths:
                file = repo / name
                if file.is_symlink() or not file.is_file() or file.resolve() != file:
                    raise ValueError("Unsupported untracked file: " + name)
                fingerprints[name] = (file.stat().st_size, file.stat().st_mtime_ns)
                z.write(file, "untracked/" + name)
        if snapshot(repo) != initial or any((f.stat().st_size, f.stat().st_mtime_ns) != fingerprints[name]
                for name in paths for f in [repo / name]):
            raise ValueError("Worktree changed during export. Pause edits and retry.")
        try:
            os.link(archive, output)
        except FileExistsError:
            raise
        except OSError:
            with output.open("xb") as target, archive.open("rb") as source:
                try:
                    shutil.copyfileobj(source, target)
                except OSError:
                    target.close()
                    output.unlink()
                    raise


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("agent", choices=["codex", "claude"])
    parser.add_argument("--repo", type=Path, default=Path.cwd())
    action = parser.add_mutually_exclusive_group(required=True)
    action.add_argument("--list", action="store_true")
    action.add_argument("--session", help="Conversation UUID from --list")
    parser.add_argument("--out", type=Path, help="New .we-session.zip outside the worktree")
    args = parser.parse_args()
    repo = repo_root(args.repo)
    identifier = str(uuid.UUID(args.session)) if args.session else None
    matches = list(paths_for(args.agent, repo, identifier))
    if args.list:
        for identifier, file, cwd in sorted(matches, key=lambda row: row[1].stat().st_mtime, reverse=True):
            date = datetime.datetime.fromtimestamp(file.stat().st_mtime).strftime("%Y-%m-%d %H:%M")
            print(date, identifier, cwd)
        if not matches:
            print("No sessions found for this worktree.")
        return
    if len(matches) != 1 or not args.out:
        parser.error("Choose one matching session and specify --out.")
    identifier, file, cwd = matches[0]
    export(repo, args.agent, identifier, file, cwd, args.out.resolve())
    print(args.out.resolve())


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError) as error:
        sys.exit(str(error))
