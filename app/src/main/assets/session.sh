set -eu
case "$1" in
    github)
        gh auth login --hostname github.com --git-protocol https --web
        gh auth setup-git --hostname github.com
        account=$(gh api user --jq '[.login, (.id | tostring)] | @tsv')
        read -r login numeric_id <<< "$account"
        if ! git config --global --get user.name >/dev/null; then
            git config --global user.name "$login"
        fi
        if ! git config --global --get user.email >/dev/null; then
            git config --global user.email "$numeric_id+$login@users.noreply.github.com"
        fi
        ;;
    diagnostics)
        bash --version | head -1
        git --version
        gh --version | head -1
        if [[ "${4:-agent}" == claude ]]; then
            bash "$PREFIX/bin/claude" --installed-version
        else
            codex --version
        fi
        rg --version | head -1
        ;;
    clone)
        cd -- "$2"
        target=${3#*/}
        if [[ -e "$target" || -L "$target" ]]; then
            printf 'Destination already exists: %s/%s\n' "$PWD" "$target" >&2
            exit 1
        fi
        git clone -- "https://github.com/$3.git" "$target"
        if [[ -n "${WORK_CLONE_ID:-}" ]]; then
            printf '%s' "$WORK_CLONE_ID" > "$target/.git/work-everywhere-clone"
        fi
        printf '\nRepository cloned to %s/%s\nChoose Open workspace for your agent, then select this repository.\n' "$PWD" "$target"
        ;;
    agent)
        # The PTY can still launch Bash after a failed chdir (for example, if an SD card was removed).
        cd -- "$2"
        resume=()
        if [[ -n "${3:-}" ]]; then resume=(resume "$3"); fi
        exec codex --no-daemon -a on-request \
            -c "notify=[\"$PREFIX/bin/work-notify\"]" \
            -c 'tui.terminal_title=["thread-id"]' \
            -c 'tui.notifications=["approval-requested","async-question"]' \
            -c 'tui.notification_condition="always"' \
            -c 'tui.notification_method="bel"' "${resume[@]}"
        ;;
    claude)
        cd -- "$2"
        resume=()
        if [[ -n "${3:-}" ]]; then resume=(--resume "$3"); fi
        exec bash "$PREFIX/bin/claude" --settings "$WORK_CLAUDE_RUNTIME/claude-settings.json" "${resume[@]}"
        ;;
esac
