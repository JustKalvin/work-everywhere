#!/usr/bin/env bash
# Run inside the Work Everywhere terminal. Git supplies both the snapshot format and ZIP writer.
set -euo pipefail
umask 077
die() { printf '%s\n' "$*" >&2; exit 1; }
if [[ ${1:-} == --current ]]; then
    case ${2:-} in
        codex) id=${CODEX_THREAD_ID:-} ;;
        claude) id=${CLAUDE_CODE_SESSION_ID:-} ;;
        *) die 'Select --current codex or --current claude from the open phone conversation.' ;;
    esac
    [[ -n $id ]] || die 'The current conversation ID is unavailable. Match the open session before passing its explicit UUID.'
    set -- "$2" "$id" "${@:3}"
fi
agent=${1:?Expected codex or claude}; id=${2:?Expected conversation UUID}
[[ $agent == codex || $agent == claude ]] || die 'Unknown agent.'
[[ $id =~ ^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$ ]] || die 'Invalid conversation UUID.'
shared=${3:-/storage/emulated/0/agent_sessions}
if [[ $shared == --wifi ]]; then
    wifi_root="$HOME/.work-everywhere/wifi"
    [[ -r $wifi_root/active ]] || die 'Open Pair to Laptop in Work Everywhere and scan the laptop QR first.'
    read -r paired < "$wifi_root/active"
    [[ $paired =~ ^[0-9a-f]{64}$ ]] || die 'Invalid pairing. Scan a new QR in Work Everywhere.'
    shared="$wifi_root/$paired"
fi
if [[ ${4:-} == --approve ]]; then
    request=${5:-}; plan=${6:-}
    [[ $request =~ ^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$ && $plan =~ ^[0-9a-f]{64}$ ]] || die 'Invalid transfer or plan ID.'
    review="$shared/$request.review.${plan:0:12}.txt"
    [[ -f $review ]] && grep -Fxq "PLAN $plan" "$review" && grep -Fxq "END $request" "$review" || die 'No matching laptop review.'
    approval="$shared/$request.approve.$plan"
    [[ -f $approval ]] || (set -o noclobber; printf '%s\n' "$plan" > "$approval")
    exit 0
fi
if [[ ${4:-} == --wait ]]; then
    request=${5:?Expected transfer ID}
    [[ $request =~ ^[0-9a-f-]{36}$ ]] || die 'Invalid transfer ID.'
    for ((n=0; n<180; n++)); do
        for state in done blocked review conflict; do
            if [[ ${6:-} == --final && ( $state == conflict || $state == review ) ]]; then continue; fi
            if [[ ${6:-} == --plan && $state == conflict ]]; then continue; fi
            receipt=''
            for item in "$shared/$request.$state.txt" "$shared/$request.$state."*.txt; do
                if [[ -f $item && ( -z $receipt || $item -nt $receipt ) ]] && tail -n 1 "$item" | tr -d '\r' | grep -Fxq "END $request"; then
                    receipt=$item
                fi
            done
            if [[ -n $receipt ]]; then
                if [[ -n ${WORK_EVENT_FILE:-} && -x ${PREFIX:-}/bin/work-notify ]] && { [[ $state != done ]] || grep -q '^Bentrok' "$receipt"; }; then
                    "$PREFIX/bin/work-notify" approval
                fi
                cat -- "$receipt"
                exit 0
            fi
        done
        sleep 2
    done
    die "Belum ada laporan laptop. Jalankan --wait lagi dengan transfer ID $request."
fi
root=$(git rev-parse --show-toplevel)
relative=$(git rev-parse --show-prefix)
cd -- "$root"
[[ $(git rev-parse --is-shallow-repository) == false ]] || die 'Complete the shallow repository first.'
[[ -z $(git ls-files -u) ]] || die 'Resolve unmerged index entries first.'
if [[ $agent == codex ]]; then
    search="${CODEX_HOME:-$HOME/.codex}/sessions"; pattern="rollout-*-$id.jsonl"
else
    search="${CLAUDE_CONFIG_DIR:-$HOME/.claude}/projects"; pattern="$id.jsonl"
fi
mapfile -d '' logs < <(find "$search" -type f -name "$pattern" -print0)
[[ ${#logs[@]} == 1 ]] || die 'Expected one matching transcript. Check the selected agent and UUID.'
mkdir -p -- "$shared"
random=$(od -An -N16 -tx1 /dev/urandom | tr -d ' \n')
[[ $random =~ ^[a-f0-9]{32}$ ]] || die 'Unable to generate a transfer ID.'
request="${random:0:8}-${random:8:4}-4${random:13:3}-8${random:17:3}-${random:20:12}"
scratch=$(mktemp -d "${TMPDIR:-/tmp}/we-return.XXXXXXXX")
printf 'Private staging directory: %s\n' "$scratch"
scratch=$(cd -- "$scratch" && pwd -P)
export GIT_AUTHOR_NAME='Work Everywhere' GIT_AUTHOR_EMAIL='transfer@localhost'
export GIT_COMMITTER_NAME="$GIT_AUTHOR_NAME" GIT_COMMITTER_EMAIL="$GIT_AUTHOR_EMAIL"
format=$(git rev-parse --show-object-format)
git init -q --bare --template= --object-format="$format" "$scratch/store"
original_objects=$(git rev-parse --path-format=absolute --git-path objects)
export GIT_ALTERNATE_OBJECT_DIRECTORIES="$original_objects" GIT_OBJECT_DIRECTORY="$scratch/store/objects"
source_index=$(git rev-parse --path-format=absolute --git-path index)
snapshot() {
    # Keep the real index untouched, including existing staged/unstaged splits.
    export GIT_INDEX_FILE="$scratch/index-$1"
    if [[ -f $source_index ]]; then cp -- "$source_index" "$GIT_INDEX_FILE"; fi
    git update-index --no-split-index
    git ls-files -v -z > "$scratch/flags"
    while IFS= read -r -d '' flag; do
        [[ ${flag:0:1} != S && ! ${flag:0:1} =~ [a-z] ]] || die 'Sparse or assume-unchanged entries require a full checkout.'
    done < "$scratch/flags"
    git diff --cached --name-only --no-renames --ita-visible-in-index -z > "$scratch/visible"
    git diff --cached --name-only --no-renames --ita-invisible-in-index -z > "$scratch/invisible"
    cmp -s "$scratch/visible" "$scratch/invisible" || die 'Resolve intent-to-add entries before exporting.'
    git ls-files --cached --others --exclude-standard -z | git check-attr -z --stdin filter > "$scratch/filters"
    while IFS= read -r -d '' path && IFS= read -r -d '' attr && IFS= read -r -d '' value; do
        [[ $value == unspecified || $value == unset ]] || die "Unsupported checkout filter: $path"
    done < "$scratch/filters"
    index_tree=$(git write-tree)
    git -c core.fsmonitor=false add -A -- .
    work_tree=$(git write-tree)
    for tree in "$index_tree" "$work_tree"; do
        git ls-tree -r "$tree" > "$scratch/modes"
        if grep -q '^160000 ' "$scratch/modes"; then die 'Submodules or embedded repositories require separate transfer.'; fi
    done
    unset GIT_INDEX_FILE
}
head=$(git rev-parse --verify HEAD 2>/dev/null || :)
branch=$(git symbolic-ref --quiet --short HEAD || :)
snapshot first
first_index=$index_tree; first_work=$work_tree
parents=(); if [[ -n $head ]]; then parents=(-p "$head"); fi
index_commit=$(git commit-tree "$index_tree" "${parents[@]}" -m 'Transfer index')
work_commit=$(git commit-tree "$work_tree" -p "$index_commit" -m 'Transfer worktree')
git --git-dir="$scratch/store" update-ref refs/heads/transfer "$work_commit"
git --git-dir="$scratch/store" bundle create "$scratch/return.bundle" refs/heads/transfer
cp -- "${logs[0]}" "$scratch/thread.jsonl"
[[ $(tail -c 1 "$scratch/thread.jsonl" | wc -l) -eq 1 ]] || die 'Transcript is being written. Retry after the current turn.'
marker="$(git rev-parse --git-common-dir)/work-everywhere-transfer"
base=''
if [[ -f $marker ]]; then base=$(cat -- "$marker"); [[ $base =~ ^[0-9a-f]{64}$ ]] || die 'Invalid departure fingerprint.'; fi
printf '%s\n' "$request" "$agent" "$id" "$base" "$branch" "$format" "${relative%/}" "$root" > "$scratch/return-info"
snapshot second
[[ $head == "$(git rev-parse --verify HEAD 2>/dev/null || :)" && $branch == "$(git symbolic-ref --quiet --short HEAD || :)" &&
   $first_index == "$index_tree" && $first_work == "$work_tree" ]] || die 'The phone worktree changed during export. Retry.'
cmp -n "$(wc -c < "$scratch/thread.jsonl")" "$scratch/thread.jsonl" "${logs[0]}" || die 'The conversation changed during export.'
empty=$(git mktree < /dev/null)
out="$shared/$request.we-return.zip"
git -c core.attributesFile=/dev/null archive --format=zip --add-file="$scratch/return-info" --add-file="$scratch/thread.jsonl" \
    --add-file="$scratch/return.bundle" --output="$scratch/return.zip" "$empty"
(set -o noclobber; cat -- "$scratch/return.zip" > "$out")
cmp -s "$scratch/return.zip" "$out" || die 'USB handoff file is incomplete.'
# Publish only after the complete ZIP has been verified. MTP can see a ZIP while it is being written.
(set -o noclobber; printf '%s\n' "$request" > "$shared/$request.we-ready")
printf 'READY %s\nZIP %s\nBASE %s\n' "$request" "$out" "$base"
