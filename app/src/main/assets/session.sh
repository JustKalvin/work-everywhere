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
    chatgpt) exec codex login --device-auth ;;
    diagnostics)
        bash --version | head -1
        git --version
        gh --version | head -1
        codex --version
        rg --version | head -1
        ;;
    agent)
        if ! codex login status >/dev/null 2>&1; then
            # Standalone Android processes have no Activity for the TUI browser opener.
            printf '\033]2;Work Everywhere device login\007'
            printf '%s\n' 'Masuk ke ChatGPT. Setelah kode muncul, ketuk Buka login.'
            codex login --device-auth
            printf '\033]2;Codex\007'
        fi
        exec codex --no-daemon -a on-request \
            -c "notify=[\"$PREFIX/bin/work-notify\"]" \
            -c 'tui.notifications=["approval-requested"]' \
            -c 'tui.notification_method="bel"'
        ;;
esac
