set -eu
case "$1" in
    github)
        gh auth login --hostname github.com --git-protocol https --web
        gh auth setup-git --hostname github.com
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
        exec codex --no-daemon -a on-request \
            -c "notify=[\"$PREFIX/bin/work-notify\"]" \
            -c 'tui.notifications=["approval-requested"]' \
            -c 'tui.notification_method="bel"'
        ;;
esac
