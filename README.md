# Work Everywhere

Work Everywhere is a personal Android app for working on Git repositories from an ARM64 phone. Open an interactive terminal for Codex CLI or Claude Code. Both agents and Git run on the phone. You need an internet connection to sign in, use the AI models, or access GitHub.

For device profiles and test results, see the [Android phone and tablet compatibility matrix](docs/kompatibilitas-android.md).

## Resume a laptop session on Android

**Over Wi-Fi**, open `Pair a phone.cmd` on Windows. On the phone, tap **Pair to Laptop → Scan laptop QR**. You only need to pair once. For later transfers, open `Wi-Fi transfers.cmd` on the laptop and run the transfer skill from the session you want to move. See the [guide to two-way Wi-Fi transfers](docs/pair-to-laptop.md).

**Over USB**, wait for the agent to finish its turn on the laptop, then pause it. From the Work Everywhere folder, list the conversations for the worktree you want to transfer. Use the session ID from the list in the export command. This PowerShell example uses Codex. For Claude Code, replace `codex` with `claude`.

```powershell
python tools/export_session.py codex --repo C:\Projects\my-app --list
python tools/export_session.py codex --repo C:\Projects\my-app --session UUID-FROM-LIST --out "$env:USERPROFILE\Downloads\my-app.we-session.zip"
```

Copy the ZIP over USB to the **Download** folder on the phone or tablet. In Work Everywhere, open the same agent, tap **Import laptop session**, and select the ZIP. The app restores the conversation and opens a terminal in a private copy of the repository under `~/projects`. You can turn off the laptop after the transfer. The agent uses the account you signed in with on Android.

The ZIP contains the active branch's commit history, staged and unstaged changes, untracked files that Git does not ignore, and the selected conversation. Store the ZIP somewhere you trust because it can contain private code and messages. If the repository has a GitHub remote named `origin`, the app also restores its sanitized HTTPS URL and any available upstream reference.

Use a new filename each time you export. Importing the same ZIP again reopens the local work you already restored. Before transferring, resolve any conflicts and use a full worktree without submodules. The exporter supports SHA-1 and SHA-256 repositories and `git add -N` entries. If the worktree uses Git LFS or other checkout filters, sparse checkout, or files marked `assume-unchanged`, the exporter explains the limitation.

## Return a phone session to the laptop

Open the conversation you want to move in Work Everywhere. In **Codex**, type `$move-session-to-laptop`. In **Claude Code**, type `/move-session-to-laptop`.

- **Over Wi-Fi**, open `Wi-Fi transfers.cmd` on the paired Windows laptop.
- **Over USB**, connect a data cable, unlock the phone, and select **File Transfer**. On Windows, open `Receive phone sessions.cmd` and leave it running.

The Windows receiver pairs one phone with one laptop worktree. If you start it from a Work Everywhere checkout, it uses that checkout as the destination. To select another repository, run `& ".\Receive phone sessions.cmd" --repo "C:\Projects\my-app"` in PowerShell from the Work Everywhere folder. The USB receiver requires Python 3.11+ and Git on Windows. Close its window to stop it.

The conversation on the phone shows the restore plan, any conflicts, any requests to confirm deletions, and the final result. If the laptop repository is still as you left it, the receiver restores your work to the original folder. If both copies have changed, you can review the result in a new worktree. The phone saves the ZIP and reports in `Internal storage/agent_sessions`. To resume on the laptop, use the directory and command in the final report.

## Manage local sessions and repositories with Cleaner

Tap **Cleaner** on the home screen. **Workspaces** lists Codex and Claude Code sessions by folder, along with repositories cloned through the app. **Laptop imports** groups each source ZIP with the imported repository and its sessions.

| Select | What Cleaner removes |
| --- | --- |
| A ZIP file | The archive |
| A conversation | That conversation's history |
| A repository folder | The entire local repository and its associated sessions |

To keep a folder while clearing its history, select the conversations individually. For folders you opened only as workspaces, you can select individual sessions.

Tap **Review deletion** to see the selected items, their estimated size, the terminals that will close, and any Git warnings based on the last references available on the phone. Tap **Delete permanently** to confirm. If Cleaner cannot identify which conversation an active terminal belongs to, it asks you to select that terminal explicitly or close it first.

Cleaner recognizes older imports using repository markers and ZIP fingerprints in `agent_sessions` or `Download`. If the ZIP is elsewhere, choose **More → Link an earlier import ZIP**. Versions before 0.7.0 recorded only some clone locations. Choose **Manage this clone** for a repository Cleaner finds, or **More → Locate an earlier clone** to select one yourself. Cleaner lists cloud sources for reference only.

## Inspect Git changes and history

From the agent terminal, open **Menu → Git · Changes & History**. **Changes** shows separate staged and unstaged diffs, including both diffs for a partially staged file. Tap an untracked file to view its contents as a diff. **History** lists commits on the active branch. Tap a commit, then a file, to see what changed. For a merge commit, the diff compares the commit with its first parent.

The **On** and **Local** labels use the upstream reference stored on the phone at the last fetch. After the agent runs `git fetch`, tap **Refresh** to update the view. The screen explains when no upstream is configured or the reference cannot be read.

## Get started on a POCO phone

1. Install the signed APK and open Work Everywhere. Choose **Claude Code** (orange) or **Codex** (green). Each agent has its own session list.
2. To sign in to GitHub, tap **GitHub** on the home screen and authorize the app in your phone's browser. Both agents use this GitHub login.
3. From the agent screen, tap **Clone repository**. Enter `owner/repo` or the repository's GitHub HTTPS URL. Choose a destination such as **Internal storage → Documents**, then tap **Clone repository here**. The clone appears in the file manager under `Documents/repo-name`. The first time you use shared storage, allow file access in Android settings and return to the app.
4. Tap **Open workspace → Device folder**, select the repository, then tap **Use this folder**. To open a private project under `~/projects`, choose **App folder (~/projects)**. The first time you open Claude Code, the app downloads the CLI from Anthropic and verifies its SHA-256 checksum. Allow about 360 MB for the executable. Sign in to your Claude account in the browser, then return to the terminal. Codex uses a separate ChatGPT login.
5. Tap the terminal or **Keyboard** to start typing. Enter a prompt and press **↵** to send it. To dictate in either agent, tap **Voice**, use the keyboard microphone, then tap **Insert**. Review the prompt and press **↵** to send it. In Codex, type `/` at the start of a message to list commands such as `/permissions` and `/model`. Type `$` to choose a skill. Use **↑** and **↓** to navigate and **↵** to select.
6. Open **Menu → Terminal background** to choose Forest green, Graphite, or Midnight blue. The setting applies to all sessions and persists when you reopen the app.
7. Tap **Continue working** on the home screen to return to your most recent session. If the terminal has stopped, the app reopens the saved conversation in its original workspace. Use **Menu → Sessions** to switch terminals. You can also choose **Rename Session**. To close a terminal, select **Menu → Delete session** and confirm.
8. **Needs attention** appears when an agent asks for approval or an answer. Tap it to open the waiting session. If several sessions are waiting, choose one from the list. You can also tap an Android notification to open the session that sent it. Agents can run while the screen is locked. If Android stops the app process, the session history remains in `~/.codex` or `~/.claude`.
9. To inspect configuration files and history on the phone, tap **Open Codex Folder** or **Open Claude Folder** on the agent screen. Tap a folder to browse it or a text file to preview it. **Menu → Main menu** returns to the home screen.

The folder picker shows mounted local storage you can write to. Android protects other apps' private folders. For projects that need symlinks or executable files, use the app folder because Android shared storage restricts those features.

The native packages use the default Termux directory prefix and the Android application ID `com.termux`. Work Everywhere signs its APK with its own private key. Before installing, check for conflicts with any existing Termux installation.

## Build on Windows

Use JDK 17 or a later JDK supported by Gradle 9.8. Install Android SDK Platform 36, Android SDK Build Tools 36.0.0, Python 3.11+, Git, and curl. Set `JAVA_HOME` and `ANDROID_HOME`, then run these commands from the project root.

```powershell
python tools/prepare.py
.\gradlew.bat :app:assembleRelease lintRelease
.\tools\sign-apk.ps1 -Sdk $env:ANDROID_HOME
```

The build pins the ARM64 packages and PTY library by SHA-256. The first preparation run downloads the Termux dependencies into the build directory. The terminal source uses the same revision as the PTY library. The APK includes the runtime and package license notices. If a mirror drops a pinned version, update the lockfile to use a version the mirror still hosts.

The signed APK is at `.build/Work-Everywhere-arm64.apk`. On Windows, the signing script stores the key in `%LOCALAPPDATA%\WorkEverywhere\signing` and protects its password with DPAPI. Keep the key to sign future APK updates. The application ID and target API level 28 allow the app to run binaries from its private storage.

## Test on a device

After installing the app and authorizing ADB, unlock the phone. Run `python tools/device_smoke.py` to test **Codex → Menu → Sessions**. Add `--agent "Claude Code"` to test Claude Code. The [project specification](.scratch/work-everywhere-v1/spec.md) covers login, Git push, two worktrees, a lost connection, and Android Doze.

The terminal uses [Termux terminal-view and terminal-emulator v0.118.3](https://github.com/termux/termux-app/tree/v0.118.3) and ARM64 packages from [termux-packages](https://github.com/termux/termux-packages).

Work Everywhere uses Anthropic's official Claude Code distribution for Linux ARM64 musl. It runs Claude Code through [Termux PRoot](https://github.com/termux/proot) with the musl loader and BusyBox from [Alpine Linux 3.23](https://dl-cdn.alpinelinux.org/alpine/v3.23/releases/aarch64/). For sign-in details, see the [Claude Code authentication guide](https://code.claude.com/docs/en/authentication).
