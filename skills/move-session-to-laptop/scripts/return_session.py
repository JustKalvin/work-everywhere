"""Plan and apply a Work Everywhere return using three Git states per path."""
import argparse
import hashlib
import json
import os
from pathlib import Path, PurePosixPath, PureWindowsPath
import re
import shutil
import subprocess
import sys
import tempfile
import uuid
from zipfile import BadZipFile, ZipFile


def require(condition, message):
    if not condition:
        raise ValueError(message)


def git(repo, *args, env=None, data=None, optional=False):
    settings = {k: v for k, v in os.environ.items() if k not in
                ("GIT_DIR", "GIT_WORK_TREE", "GIT_INDEX_FILE", "GIT_OBJECT_DIRECTORY", "GIT_ALTERNATE_OBJECT_DIRECTORIES")}
    settings.update(GIT_TERMINAL_PROMPT="0", GIT_NO_REPLACE_OBJECTS="1", GIT_LITERAL_PATHSPECS="1",
                    GIT_AUTHOR_NAME="Work Everywhere", GIT_COMMITTER_NAME="Work Everywhere",
                    GIT_AUTHOR_EMAIL="transfer@localhost", GIT_COMMITTER_EMAIL="transfer@localhost")
    proc = subprocess.run(["git", "--no-optional-locks", "-c", "core.hooksPath=" + os.devnull,
                           "-c", "core.fsmonitor=false", "-C", str(repo), *map(str, args)],
                          input=data, env=settings | (env or {}), capture_output=True)
    if proc.returncode:
        if optional and proc.returncode == 1:
            return b""
        raise ValueError(proc.stderr.decode(errors="replace").strip() or "Git operation failed: " + str(args[0]))
    return proc.stdout


def value(repo, *args, **kw):
    return git(repo, *args, **kw).decode().rstrip("\r\n")


def digest(path):
    with path.open("rb") as f:
        return hashlib.file_digest(f, "sha256").hexdigest()


def safe_path(name):
    parts = name.split("/")
    require(all(p and not p.endswith((".", " ")) and p.casefold() != ".git" and
                not PureWindowsPath(p).is_reserved() and not re.search(r'[\x00-\x1f<>:"\\|?*]', p)
                and not re.fullmatch(r"[^. ]{1,6}~[0-9]+(?:\..*)?", p)
                for p in parts), "Unsupported Windows checkout path: " + repr(name))
    return name


def read_entries(repo, tree, env):
    if not tree:
        return {}
    entries = {}
    for row in git(repo, "ls-tree", "-rz", tree, env=env).split(b"\0"):
        if row:
            header, name = row.split(b"\t", 1)
            mode, kind, oid = header.decode().split()
            require(kind == "blob", "Submodules require a separate transfer.")
            entries[safe_path(name.decode())] = (mode, oid)
    return entries


def tree_of(repo, entries, env):
    git(repo, "read-tree", "--empty", env=env)
    payload = b"".join(f"{mode} {oid}\t{name}\0".encode() for name, (mode, oid) in entries.items())
    git(repo, "update-index", "-z", "--index-info", data=payload, env=env)
    return value(repo, "write-tree", env=env)


def laptop(repo, env):
    flags = git(repo, "ls-files", "-v", "-z").split(b"\0")
    require(not git(repo, "ls-files", "-u") and not any(f[:1].islower() or f.startswith(b"S ") for f in flags),
            "Resolve unmerged, sparse or assume-unchanged entries before returning.")
    names = ["diff", "--cached", "--name-only", "--no-renames", "-z"]
    require(git(repo, *names, "--ita-visible-in-index") == git(repo, *names, "--ita-invisible-in-index"),
            "Resolve intent-to-add before returning.")
    paths = git(repo, "ls-files", "--cached", "--others", "--exclude-standard", "-z")
    filters = git(repo, "check-attr", "-z", "--stdin", "filter", data=paths).split(b"\0")[2::3]
    require(all(v in (b"unspecified", b"unset") for v in filters), "Checkout filters require a separate transfer.")
    head = value(repo, "rev-parse", "--verify", "--quiet", "HEAD", optional=True)
    branch = value(repo, "symbolic-ref", "--short", "--quiet", "HEAD", optional=True)
    # Read stage entries from the real index, write trees only through our private index.
    git(repo, "read-tree", "--empty", env=env)
    git(repo, "update-index", "-z", "--index-info", data=git(repo, "ls-files", "--stage", "-z"), env=env)
    index = value(repo, "write-tree", env=env)
    git(repo, "add", "-A", "--", ".", env=env)
    working = value(repo, "write-tree", env=env)
    return branch, (head, index, working)


def baseline(repo, archive, env, info):
    require(digest(archive) == info["base"], "Departure ZIP fingerprint does not match the phone import.")
    with ZipFile(archive) as z:
        require(len(set(z.namelist())) == len(z.namelist()), "Duplicate departure entries.")
        meta = json.loads(z.read("manifest.json"))
        require(meta["version"] == 1 and meta["object_format"] == info["format"] and not meta.get("intent"),
                "Unsupported baseline version, object format or intent-to-add state.")
        head = meta["head"]
        require(not head or re.fullmatch(r"[0-9a-f]{40}|[0-9a-f]{64}", head), "Invalid departure HEAD.")
        git(repo, "read-tree", head or "--empty", env=env)
        trees = []
        for patch in ("staged.patch", "working.patch"):
            content = z.read(patch)
            if content:
                git(repo, "-c", "apply.ignoreWhitespace=no", "apply", "--cached", "--binary",
                    "--whitespace=nowarn", "-", data=content, env=env)
            trees.append(value(repo, "write-tree", env=env))
        for item in z.infolist():
            if item.filename.startswith("untracked/"):
                name = safe_path(item.filename[len("untracked/"):])
                mode = "100755" if name in meta.get("executables", []) else "100644"
                blob = value(repo, "hash-object", "-w", "--stdin", "--path", name, data=z.read(item), env=env)
                git(repo, "update-index", "--add", "--cacheinfo", mode, blob, name, env=env)
        trees[-1] = value(repo, "write-tree", env=env)
        # The departure transcript records the original laptop path even for legacy ZIPs.
        with z.open("thread.jsonl") as stream:
            original = conversation_cwd(stream, meta["agent"], meta["session"])
        relative = meta["cwd"]
        expected = repo if relative == "." else repo / safe_path(relative)
        require(Path(original).resolve() == expected.resolve(), "Select the original laptop worktree recorded at departure.")
    return meta["branch"], (head, *trees)


def remember(repo, archive):
    """Pin just the departure Git states so deleting a transfer ZIP does not erase the baseline."""
    with ZipFile(archive) as z:
        meta = json.loads(z.read("manifest.json"))
    fingerprint = digest(archive)
    folder = Path(value(repo, "rev-parse", "--path-format=absolute", "--git-common-dir"))/"work-everywhere-departures"
    folder.mkdir(exist_ok=True)
    record = folder/(fingerprint+".json")
    if record.exists():
        load_departure(repo, fingerprint, {})
        return record
    with tempfile.TemporaryDirectory(prefix="we-departure-index-") as staging:
        env = {"GIT_INDEX_FILE": str(Path(staging)/"index")}
        branch, (head, index, work) = baseline(repo, archive, env, dict(base=fingerprint, format=meta["object_format"]))
    previous = commit(repo, index, [head], "Departure index", {})
    tip = commit(repo, work, [previous], "Departure files", {})
    ref = "refs/work-everywhere/departures/"+fingerprint
    existing = value(repo, "rev-parse", "--verify", "--quiet", ref, optional=True)
    if existing:
        require(value(repo, "rev-parse", existing+"^{tree}") == work and
                value(repo, "rev-parse", existing+"^^{tree}") == index and
                value(repo, "show", "-s", "--format=%P", existing+"^") == head, "Departure reference differs.")
        tip = existing
    else:
        git(repo, "update-ref", ref, tip, "0"*len(tip))
    write_new_or_same(record, json.dumps(dict(repo=str(repo), branch=branch, tip=tip, archive=fingerprint)))
    return record


def load_departure(repo, fingerprint, env):
    folder = Path(value(repo, "rev-parse", "--path-format=absolute", "--git-common-dir"))/"work-everywhere-departures"
    record = folder/(fingerprint+".json")
    require(record.is_file(), "No recorded departure in this repo. Supply the matching --departure ZIP or use --isolated.")
    data = json.loads(record.read_bytes())
    require(Path(data["repo"]).resolve() == repo and data["archive"] == fingerprint, "Departure record belongs to another worktree.")
    tip = value(repo, "rev-parse", "--verify", "refs/work-everywhere/departures/"+fingerprint, env=env)
    require(tip == data["tip"], "The departure snapshot reference has changed.")
    parent = value(repo, "show", "-s", "--format=%P", tip, env=env)
    return data["branch"], (value(repo, "show", "-s", "--format=%P", parent, env=env),
                            value(repo, "rev-parse", parent+"^{tree}", env=env), value(repo, "rev-parse", tip+"^{tree}", env=env))


def conversation_cwd(lines, agent, identifier):
    for line in lines:
        row = json.loads(line)
        if agent == "codex" and row.get("type") == "session_meta":
            p = row["payload"]
            require(p["id"] == identifier, "Wrong Codex transcript.")
            return p["cwd"]
        if agent == "claude" and row.get("sessionId") == identifier and row.get("cwd"):
            return row["cwd"]
    raise ValueError("Matching conversation metadata is missing.")


def layout_conflicts(entries):
    spellings = {}
    conflicts = set()
    for name in entries:
        parts = name.split("/")
        for i in range(1, len(parts)+1):
            path = "/".join(parts[:i])
            key = path.casefold()
            old = spellings.setdefault(key, path)
            if old != path:
                conflicts.update((old, path))
            if i < len(parts) and path in entries:
                conflicts.update((path, name))
    return conflicts


def reconcile(base, local, phone, ahead=None):
    result = [{}, {}, {}]
    collisions = set()
    for name in set().union(*base, *local, *phone):
        b, l, p = (tuple(layer.get(name) for layer in side) for side in (base, local, phone))
        winner = l if p == b else p
        if ahead == "phone" and l[0] != b[0] and l[0] == l[1] == l[2]:
            winner = p
        elif ahead == "laptop" and p[0] != b[0] and p[0] == p[1] == p[2]:
            winner = l
        elif l != b and p != b and l != p:
            collisions.add(name)
        for layer, entry in zip(result, winner):
            if entry:
                layer[name] = entry
    for layer in result:
        collisions.update(layout_conflicts(layer))
    return result, sorted(collisions)


def ancestor(repo, older, newer, env):
    if not older:
        return True
    if not newer:
        return False
    return older == value(repo, "merge-base", older, newer, env=env, optional=True)


def renamed(repo, before, after, env):
    rows = iter(git(repo, "diff-tree", "-r", "--no-commit-id", "--name-status", "-z", "-M", before, after, env=env).split(b"\0"))
    result = {}
    for status in rows:
        if status:
            source = next(rows).decode()
            if status.startswith((b"R", b"C")):
                dest = next(rows).decode()
                if status.startswith(b"R"):
                    result[source] = dest
    return result


def rename_collisions(moves, other_moves, other, base, layer, older):
    conflicts = set()
    for old, new in moves.items():
        paths = {old, new, other_moves.get(old, old)}
        if older and any(older[0].get(p) != base[0].get(p) for p in paths):
            if all(older[0].get(p) == older[1].get(p) == older[2].get(p) for p in paths):
                continue
        if other[layer].get(old) != base[layer].get(old) and other_moves.get(old) != new:
            conflicts.update((old, new))
            if old in other_moves:
                conflicts.add(other_moves[old])
    return conflicts


def archive_info(archive):
    with ZipFile(archive) as z:
        require(sorted(z.namelist()) == ["return-info", "return.bundle", "thread.jsonl"], "Choose a phone return ZIP.")
        require(z.getinfo("return-info").file_size <= 8192, "Invalid phone metadata.")
        request, agent, session, base, branch, fmt, relative, root = z.read("return-info").decode().splitlines()
        require(str(uuid.UUID(request)) == request and str(uuid.UUID(session)) == session, "Invalid transfer or session ID.")
        require(agent in ("codex", "claude") and fmt in ("sha1", "sha256") and (not base or re.fullmatch("[a-f0-9]{64}", base)),
                "Invalid phone metadata.")
        if relative:
            safe_path(relative)
        require(root.startswith("/"), "Invalid phone workspace.")
        with z.open("thread.jsonl") as f:
            cwd = conversation_cwd(f, agent, session)
        # /data/data and /data/user/0 alias the same app storage on the primary Android profile.
        def android_path(path):
            return PurePosixPath(path.replace("/data/data/", "/data/user/0/", 1))
        phone_cwd = android_path(cwd)
        require(phone_cwd.is_relative_to(android_path(root)), "The selected transcript belongs to another phone repo.")
        relative = phone_cwd.relative_to(android_path(root)).as_posix()
        if relative != ".":
            safe_path(relative)
    return dict(request=request, agent=agent, session=session, base=base, branch=branch, format=fmt, cwd=relative)


def commit(repo, tree, parents, label, env):
    args = [arg for parent in parents if parent for arg in ("-p", parent)]
    return value(repo, "-c", "commit.gpgSign=false", "commit-tree", tree, *args, "-m", label, env=env)


def prepare(repo, archive, base_path, cache, info, isolated):
    store = cache / "git"
    env = {"GIT_OBJECT_DIRECTORY": str(store / "objects"), "GIT_INDEX_FILE": str(cache / "scratch.index")}
    require(value(repo, "rev-parse", "--show-object-format") == info["format"], "Incompatible Git object format.")
    git(cache, "init", "--quiet", "--bare", "--template=", "--object-format=" + info["format"], store)
    objects = value(repo, "rev-parse", "--path-format=absolute", "--git-path", "objects")
    (store / "objects/info/alternates").write_bytes((Path(objects).as_posix() + "\n").encode())
    bundle = cache / "return.bundle"
    with ZipFile(archive) as z, z.open("return.bundle") as source, bundle.open("wb") as target:
        shutil.copyfileobj(source, target)
    git(store, "-c", "fetch.fsckObjects=true", "fetch", "--no-tags", "--no-write-fetch-head", bundle,
        "refs/heads/transfer:refs/heads/phone")
    tip = value(store, "rev-parse", "refs/heads/phone")
    index_commit = value(store, "show", "-s", "--format=%P", tip)
    head = value(store, "show", "-s", "--format=%P", index_commit)
    hex_id = r"[a-f0-9]{40}|[a-f0-9]{64}"
    require(re.fullmatch(hex_id, index_commit) and (not head or re.fullmatch(hex_id, head)), "Invalid phone snapshot chain.")
    phone = (head, value(store, "rev-parse", index_commit+"^{tree}"), value(store, "rev-parse", tip+"^{tree}"))
    branch, local = laptop(repo, env)
    local_maps = [read_entries(repo, t, env) for t in local]
    phone_maps = [read_entries(repo, t, env) for t in phone]
    require(not any(layout_conflicts(layer) for layer in phone_maps), "Phone paths cannot be represented on Windows.")
    conflicts = []
    route = "isolated"
    desired = phone_maps
    if not isolated:
        require(info["base"], "No departure fingerprint. Use --isolated for phone-only recovery.")
        start_branch, base = baseline(repo, base_path, env, info) if base_path else load_departure(repo, info["base"], env)
        require(ancestor(repo, base[0], head, env), "Phone history was rewritten. Recover with --isolated.")
        base_maps = [read_entries(repo, t, env) for t in base]
        ahead = None
        if local[0] != head:
            if ancestor(repo, local[0], head, env):
                ahead = "phone"
            elif ancestor(repo, head, local[0], env):
                ahead = "laptop"
        desired, conflicts = reconcile(base_maps, local_maps, phone_maps, ahead)
        # Two different renames both delete the old path, so plain tree equality can mask their collision.
        if local != base and phone != base:
            for layer in (1, 2):
                left_moves = renamed(repo, base[layer], local[layer], env)
                right_moves = renamed(repo, base[layer], phone[layer], env)
                older = local_maps if ahead == "phone" else phone_maps if ahead == "laptop" else None
                conflicts.extend(rename_collisions(left_moves, right_moves, phone_maps, base_maps, layer, older))
                conflicts.extend(rename_collisions(right_moves, left_moves, local_maps, base_maps, layer, older))
            conflicts = sorted(set(conflicts))
        route = "original" if branch == start_branch == info["branch"] and branch and local == base else "combined"
        if route == "original":
            for marker in ("MERGE_HEAD", "CHERRY_PICK_HEAD", "REVERT_HEAD", "rebase-merge", "rebase-apply", "sequencer", "BISECT_START"):
                if Path(value(repo, "rev-parse", "--path-format=absolute", "--git-path", marker)).exists():
                    route = "combined"
                    break
        if conflicts:
            route, desired = "conflict", phone_maps
        elif not ancestor(repo, base[0], local[0], env):
            raise ValueError("Original laptop HEAD is no longer descended from departure. Select the original checkout or use --isolated.")
    trees = [tree_of(repo, layer, env) for layer in desired]
    removed = sorted(local_maps[2].keys() - desired[2].keys()) if route == "original" else []
    signature = hashlib.sha256(json.dumps([str(repo), digest(archive), branch, local, trees, route, conflicts]).encode()).hexdigest()
    return dict(store=store, env=env, route=route, local=local, branch=branch, phone=phone, trees=trees,
                conflicts=conflicts, removed=removed, signature=signature, tip=tip)


def normalized(row, agent, old, new, cwd):
    if agent == "codex":
        payload = row.get("payload")
        if isinstance(payload, dict) and row.get("type") in ("session_meta", "turn_context"):
            if row["type"] == "session_meta":
                require(payload.get("id") == old, "Multiple Codex threads in one transcript.")
                payload["id"] = new
                if payload.get("session_id") == old:
                    payload["session_id"] = new
            payload["cwd"] = str(cwd)
            if "runtime_workspace_roots" in payload:
                payload["runtime_workspace_roots"] = [str(cwd)]
    elif row.get("sessionId") == old:
        row["sessionId"] = new
        if "cwd" in row:
            row["cwd"] = str(cwd)
    return row


def records(stream, agent, old, new, cwd):
    for line in stream:
        if line.strip():
            yield normalized(json.loads(line), agent, old, new, cwd)


def prepare_history(archive, cache, info, cwd, fork):
    agent, old = info["agent"], info["session"]
    if agent == "codex":
        home = Path(os.environ.get("CODEX_HOME", Path.home()/".codex"))
        originals = [p for folder in ("sessions", "archived_sessions") for p in (home/folder).rglob("*-"+old+".jsonl")]
    else:
        home = Path(os.environ.get("CLAUDE_CONFIG_DIR", Path.home()/".claude"))
        originals = list((home/"projects").glob("*/"+old+".jsonl"))
    require(len(originals) <= 1, "Multiple laptop transcripts match the source UUID. Select the intended history first.")
    original = originals[0] if originals else None
    append = False
    common = 0
    original_digest = None
    with ZipFile(archive) as z:
        if original and not fork:
            original_digest = digest(original)
            with original.open("rb") as local, z.open("thread.jsonl") as remote:
                phone_rows = records(remote, agent, old, old, cwd)
                for row in records(local, agent, old, old, cwd):
                    incoming = next(phone_rows, None)
                    if incoming is None:
                        return dict(id=old, target=original, mode="keep")
                    if row != incoming:
                        fork = True
                        break
                    common += 1
                if not fork and next(phone_rows, None) is None:
                    return dict(id=old, target=original, mode="keep")
                append = not fork
            require(digest(original) == original_digest, "Laptop history changed during comparison.")
        identifier = str(uuid.uuid5(uuid.UUID(info["request"]), str(cwd))) if fork else old
        source = cache / "resume.jsonl"
        date = None
        with z.open("thread.jsonl") as remote, source.open("wb") as dest:
            for n, row in enumerate(records(remote, agent, old, identifier, cwd)):
                if row.get("type") == "session_meta":
                    date = (row["payload"].get("timestamp") or row.get("timestamp", ""))[:10]
                if not append or n >= common:
                    dest.write((json.dumps(row, ensure_ascii=False, separators=(",", ":"))+"\n").encode())
        if append:
            target = original
        elif agent == "codex":
            require(date and re.fullmatch(r"\d{4}-\d\d-\d\d", date), "Invalid Codex session date.")
            target = home/"sessions"/date.replace("-", "/")/f"rollout-{date}T00-00-00-{identifier}.jsonl"
        else:
            project_key = re.sub(r"[^A-Za-z0-9]", "-", str(cwd))
            require(len(project_key) <= 200, "Use a shorter destination path for the Claude project.")
            target = home/"projects"/project_key/(identifier+".jsonl")
    return dict(id=identifier, target=target, mode="append" if append else "create", source=source, before=original_digest)


def install_history(history):
    target, mode = history["target"], history["mode"]
    if mode == "keep":
        return
    target.parent.mkdir(parents=True, exist_ok=True)
    if mode == "create" and target.exists():
        require(digest(target) == digest(history["source"]), "A different history already occupies the destination.")
        return
    if mode == "append":
        require(digest(target) == history["before"], "Laptop conversation changed. Keep both copies and recheck.")
    with target.open("ab" if mode == "append" else "xb") as dest, history["source"].open("rb") as src:
        if mode == "append" and target.stat().st_size:
            with target.open("rb") as old:
                old.seek(-1, 2)
                if old.read(1) != b"\n":
                    dest.write(b"\n")
        shutil.copyfileobj(src, dest)


def write_new_or_same(path, content):
    data = content.encode()
    if path.exists():
        require(path.read_bytes() == data, "Existing receipt differs. Keep both transfer records: "+str(path))
    else:
        with path.open("xb") as f:
            f.write(data)


def receipt(cache, request, state, message):
    revision = "."+hashlib.sha256(message.encode()).hexdigest()[:12] if state == "conflict" else ""
    path = cache / (request+"."+state+revision+".txt")
    write_new_or_same(path, message+"\nEND "+request+"\n")
    return str(path)


def checkout_files(destination, old_tree, new_tree, cache):
    if old_tree != new_tree:
        env = {"GIT_INDEX_FILE": str(cache/"checkout.index")}
        git(destination, "read-tree", old_tree, env=env)
        git(destination, "update-index", "--refresh", env=env)
        git(destination, "read-tree", "-m", "-u", old_tree, new_tree, env=env)


def advance_original(repo, plan, head, cache):
    _, index_tree, work_tree = plan["trees"]
    previous_head, _, previous_work = plan["local"]
    index_path = Path(value(repo, "rev-parse", "--path-format=absolute", "--git-path", "index"))
    lock_path = index_path.with_name(index_path.name+".lock")
    # Honor the same exclusive index lock used by checkout, staging and commit on the laptop.
    lock = lock_path.open("xb")
    try:
        with lock:
            require(laptop(repo, plan["env"]) == (plan["branch"], plan["local"]),
                    "Laptop changed before checkout. Inspect the recovery record.")
            prepared = cache/"prepared.index"
            git(repo, "read-tree", index_tree, env={"GIT_INDEX_FILE": str(prepared)})
            with prepared.open("rb") as new_index:
                shutil.copyfileobj(new_index, lock)
            lock.flush()
            os.fsync(lock.fileno())
            checkout_files(repo, previous_work, work_tree, cache)
            if head != previous_head:
                git(repo, "update-ref", "refs/heads/"+plan["branch"], head, previous_head or ("0"*len(head)))
        os.replace(lock_path, index_path)
    except BaseException:
        # We created this exact lock exclusively. Other Git writers cannot have acquired it.
        lock_path.unlink(missing_ok=True)
        raise


def apply(repo, archive, cache, info, plan, destination, branch_name):
    env = plan["env"]
    left, right = plan["local"][0], plan["phone"][0]
    head_tree, index_tree, work_tree = plan["trees"]
    route = plan["route"]
    if route == "combined" and not ancestor(repo, right, left, env) and not ancestor(repo, left, right, env):
        head = commit(repo, head_tree, [left, right], "Combine laptop and phone histories", env)
    else:
        head = left if route == "combined" and ancestor(repo, right, left, env) else right
        if head and value(repo, "rev-parse", head+"^{tree}", env=env) != head_tree:
            head = commit(repo, head_tree, [head], "Combine laptop and phone changes", env)
    if destination != repo:
        require(not destination.exists(), "Return worktree destination already exists: "+str(destination))
        require(not value(repo, "branch", "--list", branch_name), "Return branch already exists.")
    else:
        # read-tree must not trample files intentionally excluded from the transfer.
        index_lock = Path(value(repo, "rev-parse", "--path-format=absolute", "--git-path", "index.lock"))
        require(not index_lock.exists(), "Git is busy in the original laptop worktree. Retry when it is idle.")
        ignored = git(repo, "ls-files", "-z", "--others", "--ignored", "--exclude-standard").split(b"\0")
        target_paths = {p.casefold() for p in read_entries(repo, work_tree, env)}
        directories = {parent.as_posix() for p in target_paths for parent in PurePosixPath(p).parents}
        protected = target_paths | directories
        for raw in filter(None, ignored):
            item = PurePosixPath(raw.decode().casefold())
            require(str(item) not in protected and not any(str(p) in target_paths for p in item.parents),
                    "Ignored laptop path collides with incoming data: "+str(item))
    start_state = plan["local"]
    previous_index = commit(repo, start_state[1], [left], "Laptop index before return", env)
    previous = commit(repo, start_state[2], [previous_index], "Laptop files before return", env)
    staged = commit(repo, index_tree, [head, previous], "Prepared return index", env)
    anchor = commit(repo, work_tree, [staged, plan["tip"]], "Prepared return files", env)
    ref = "refs/work-everywhere/returns/" + info["request"]
    cwd = destination / info["cwd"]
    history = prepare_history(archive, cache, info, cwd, destination != repo)
    require(laptop(repo, env) == (plan["branch"], start_state), "Laptop state changed. Generate a fresh plan.")
    journal = cache / "applying.json"
    journal_data = dict(destination=str(destination), branch=branch_name, previous=previous,
                        expected_head=head, index=index_tree, working=work_tree, ref=ref,
                        history=str(history["target"]), session=history["id"], history_mode=history["mode"])
    with journal.open("x", encoding="utf-8") as f:
        json.dump(journal_data, f, indent=2)
    # Pin both states before touching the checkout. The journal records their identities for recovery.
    git(plan["store"], "update-ref", ref, anchor)
    git(repo, "fetch", "--no-tags", "--no-write-fetch-head", str(plan["store"]), ref+":"+ref)
    if destination == repo:
        advance_original(repo, plan, head, cache)
    else:
        if head:
            git(repo, "worktree", "add", "-b", branch_name, "--", destination, head)
            old_tree = value(destination, "rev-parse", "HEAD^{tree}")
        else:
            git(repo, "worktree", "add", "--orphan", "-b", branch_name, "--", destination)
            old_tree = value(repo, "mktree", data=b"")
        checkout_files(destination, old_tree, work_tree, cache)
        git(destination, "read-tree", index_tree)
    require(laptop(destination, env)[1] == (head, index_tree, work_tree), "Restored Git state needs inspection. See applying.json.")
    require(cwd.is_dir() and cwd.resolve().is_relative_to(destination.resolve()), "The session working directory is unavailable.")
    install_history(history)
    return dict(destination=str(destination), branch=branch_name, session=history["id"], cwd=str(cwd), history=str(history["target"]))


def main():
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument("archive", type=Path)
    cli.add_argument("--info", action="store_true")
    cli.add_argument("--remember-departure", action="store_true", help="Record an outbound ZIP's exact baseline in its original Git repository")
    cli.add_argument("--repo", type=Path)
    cli.add_argument("--departure", type=Path)
    cli.add_argument("--isolated", action="store_true", help="Restore only the phone version in a new worktree, without a departure baseline")
    cli.add_argument("--inbox", type=Path, help="Private receiving directory on the laptop, outside the worktree")
    cli.add_argument("--apply", metavar="PLAN_SHA256")
    args = cli.parse_args()
    archive = args.archive.resolve()
    if args.remember_departure:
        require(args.repo, "Specify the original laptop worktree with --repo.")
        print(remember(Path(value(args.repo, "rev-parse", "--show-toplevel")).resolve(), archive))
        return
    info = archive_info(archive)
    if args.info:
        print(json.dumps(info, indent=2))
        return
    require(args.repo and args.inbox, "Specify --repo and --inbox.")
    repo = Path(value(args.repo, "rev-parse", "--show-toplevel")).resolve()
    cache = args.inbox.resolve() / info["request"]
    require(not cache.is_relative_to(repo), "Keep the receiving directory outside the worktree.")
    cache.mkdir(parents=True, exist_ok=True)
    # Windows releases this kernel lock if the receiver process exits.
    with (cache/"receiver.lock").open("a+b") as lock:
        if os.name == "nt":
            import msvcrt
            lock.seek(0)
            msvcrt.locking(lock.fileno(), msvcrt.LK_NBLCK, 1)
        else:
            import fcntl
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        identity = json.dumps([digest(archive), str(repo)])
        write_new_or_same(cache/"identity.json", identity)
        finished = cache/"result.json"
        if finished.exists():
            print(finished.read_text(encoding="utf-8"))
            return
        require(not (cache/"applying.json").exists(), f"Interrupted return. Inspect {cache/'applying.json'} and the pinned Git snapshots before retrying.")
        plan = prepare(repo, archive, args.departure, cache, info, args.isolated)
        token = info["request"][:12]
        destination = repo if plan["route"] == "original" else repo.with_name(repo.name+"-phone-"+token)
        branch_name = plan["branch"] if destination == repo else "phone-return/"+token
        result = dict(route=plan["route"], plan=plan["signature"], destination=str(destination), branch=branch_name,
                      conflicts=plan["conflicts"], removed_from_original=plan["removed"])
        if plan["conflicts"]:
            result["receipt"] = receipt(cache, info["request"], "conflict",
                "Bentrok. HP dan laptop mengubah path yang sama atau bertabrakan di Windows.\n"+
                "\n".join("  "+repr(p) for p in plan["conflicts"])+"\nFolder laptop asal dipertahankan. Rencana lokasi versi HP: "+str(destination))
        if args.apply:
            require(args.apply == plan["signature"], "The approved plan is stale. Read the new plan before applying.")
            result.update(apply(repo, archive, cache, info, plan, destination, branch_name))
            warning = ("Bentrok. Versi HP sudah dipulihkan terpisah. Path:\n"+
                       "\n".join("  "+repr(p) for p in plan["conflicts"])+"\n") if plan["conflicts"] else ""
            result["receipt"] = receipt(cache, info["request"], "done", warning+"Sesi siap di laptop.\nFolder: "+str(destination)+
                "\nBranch: "+branch_name+"\nFolder sesi: "+result["cwd"]+"\nLanjutkan: "+
                ("codex resume " if info["agent"] == "codex" else "claude --resume ")+result["session"])
            write_new_or_same(finished, json.dumps(result, ensure_ascii=True, indent=2))
        print(json.dumps(result, ensure_ascii=True, indent=2))


if __name__ == "__main__":
    try:
        main()
    except (ValueError, OSError, KeyError, BadZipFile) as exc:
        sys.exit(str(exc))
