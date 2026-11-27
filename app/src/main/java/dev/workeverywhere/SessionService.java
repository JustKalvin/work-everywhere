package dev.workeverywhere;

import android.app.*;
import android.content.*;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.os.*;
import com.termux.terminal.*;
import java.io.*;
import java.util.*;

public class SessionService extends Service {
    static final String SESSION = "work.session";
    static final String CHANNEL = "sessions";
    private static final String EVENTS = "events";
    final Map<Integer,TerminalSession> sessions = new LinkedHashMap<>();
    final Map<Integer,File> folders = new LinkedHashMap<>();
    final Map<Integer,String> modes = new HashMap<>();
    final Map<Integer,AgentSection> owners = new HashMap<>();
    final Map<Integer,java.net.URI> claudeLoginPages = new HashMap<>();
    final Set<Integer> pendingClaudeBrowser = new HashSet<>();
    final Set<Integer> working = new HashSet<>();
    final Map<Integer,String> attention = new LinkedHashMap<>();
    private final Map<Integer,String> threads = new HashMap<>();
    private final Map<Integer,String> repositories = new HashMap<>();
    private RecentSession recent;
    final LocalBinder binder = new LocalBinder();
    final Handler main = new Handler(Looper.getMainLooper());
    RuntimeFiles runtime;
    FileObserver observer;
    ConnectivityManager.NetworkCallback dnsCallback;
    PowerManager.WakeLock wake;
    boolean ready;
    private WifiSync wifi;
    boolean cleaningStorage;
    String error;
    String claudeError;
    Runnable listener;
    CodexBrowserLogin login;
    java.net.URI authorizationPage;
    boolean openAuthorizationPage;
    String loginStatus;
    int sessionAfterLogin;
    private final List<Runnable> afterSignIn = new ArrayList<>();
    final Map<AgentSection,SessionTransfer.Imported> imports = new EnumMap<>(AgentSection.class);
    final Map<AgentSection,String> importStatus = new EnumMap<>(AgentSection.class);
    final Set<AgentSection> importing = EnumSet.noneOf(AgentSection.class);
    private final Runnable loginExpired = () -> cancelLogin("Sign-in expired. Open a Codex workspace to try again.");

    public class LocalBinder extends Binder {
        SessionService service() { return SessionService.this; }
    }

    @Override public IBinder onBind(Intent intent) { return binder; }

    @Override public void onCreate() {
        super.onCreate();
        wifi = new WifiSync(this);
        wifi.start();
        recent = RecentSession.load(getSharedPreferences("recent-session", 0));
        TerminalPalette.saved(this).useForNewSessions();
        runtime = new RuntimeFiles(this);
        NotificationManager notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel(CHANNEL, "Active terminals", NotificationManager.IMPORTANCE_LOW));
        notifications.createNotificationChannel(new NotificationChannel(EVENTS, "Task updates", NotificationManager.IMPORTANCE_DEFAULT));
        startForeground(1, notification(CHANNEL, 0, "Work Everywhere", "Preparing the local terminal"));
        wake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "WorkEverywhere:terminal");
        wake.setReferenceCounted(false);
        new Thread(() -> {
            try {
                runtime.install();
                try { CleanerHistory.flush(new CleanerSources(this),runtime.home,Collections.emptySet()); }
                catch(IOException | RuntimeException e) { android.util.Log.w("WorkEverywhere","Session index cleanup will be retried",e); }
                try { runtime.installClaude(); }
                catch (Exception e) { claudeError = "Could not prepare Claude Code: " + e.getMessage(); }
                File events = new File(getFilesDir(), EVENTS);
                RuntimeFiles.directory(events);
                main.post(() -> {
                    observeEvents(events);
                    if (claudeError == null) {
                        dnsCallback = new ConnectivityManager.NetworkCallback() {
                            @Override public void onLinkPropertiesChanged(Network network, LinkProperties link) { refreshClaudeDns(); }
                            @Override public void onLost(Network network) { refreshClaudeDns(); }
                        };
                        getSystemService(ConnectivityManager.class).registerDefaultNetworkCallback(dnsCallback);
                    }
                    ready = true;
                    changed();
                    updateForeground();
                });
            } catch (Exception e) {
                main.post(() -> { error = "Could not prepare the runtime: " + e.getMessage(); changed(); stopForeground(true); });
            }
        }, "runtime-install").start();
    }

    private void observeEvents(File directory) {
        observer = new FileObserver(directory.getPath(), FileObserver.CLOSE_WRITE) {
            public void onEvent(int flags, String name) {
                if (name != null) main.post(() -> handleEvent(directory, name));
            }
        };
        observer.startWatching();
    }

    void handleEvent(File directory, String name) {
        boolean loginLink = name.endsWith(".login");
        boolean identity = name.endsWith(".thread");
        int id;
        try { id = Integer.parseInt(loginLink || identity ? name.substring(0, name.lastIndexOf('.')) : name); }
        catch (NumberFormatException ignored) { return; }
        if (!sessions.containsKey(id)) return;
        File file = new File(directory, name);
        boolean claude = "claude".equals(modes.get(id));
        if (loginLink) {
            if (claude) readClaudeLogin(id, file);
            return;
        }
        if (file.length() > (identity ? 8192 : 64)) return;
        try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
            String event = reader.readLine();
            if (identity) {
                if (claude && event != null && CleanerInventory.uuid(event)) {
                    String path = reader.readLine();
                    if (path != null) updateFolder(id, new File(path));
                    identify(id, event);
                }
            } else if (sessions.get(id).isRunning()) taskEvent(id, event);
        } catch (IOException ignored) { /* A session can finish while its event is queued. */ }
    }

    void taskEvent(int id, String event) {
        AgentSection agent = AgentSection.fromMode(modes.get(id));
        if (agent == null || event == null) return;
        switch (event) {
            case "approval":
            case "question":
                String reason = event.equals("approval") ? "Approval requested" : "Response requested";
                if (reason.equals(attention.put(id, reason))) return;
                if (agent == AgentSection.CODEX) working.remove(id);
                report(id, reason);
                break;
            case "working":
                clearAttention(id);
                claudeLoginPages.remove(id);
                pendingClaudeBrowser.remove(id);
                working.add(id);
                break;
            case "done":
                clearAttention(id);
                working.remove(id);
                if (agent == AgentSection.CODEX) readCodexFolder(id);
                report(id, agent.title + " finished its turn");
                break;
            default: return;
        }
        changed();
        updateForeground();
    }

    void clearAttention(int id) {
        if (attention.remove(id) != null) {
            getSystemService(NotificationManager.class).cancel(id);
            changed();
        }
    }

    RecentSession recentSession() { return recent; }

    void forgetRecent() {
        recent = null;
        getSharedPreferences("recent-session", 0).edit().clear().apply();
    }

    boolean isLive(int id) {
        TerminalSession terminal = sessions.get(id);
        return terminal != null && terminal.isRunning();
    }

    void rememberSelection(int id) {
        AgentSection agent = AgentSection.fromMode(modes.get(id));
        if (agent == null || !isLive(id)) return;
        TerminalSession terminal = sessions.get(id);
        File folder = folders.get(id);
        recent = new RecentSession(id, agent, folder, threads.getOrDefault(id, ""),
            terminal.mSessionName == null ? "" : terminal.mSessionName, repositories.getOrDefault(id, folder.getName()));
        recent.save(getSharedPreferences("recent-session", 0));
    }

    void identify(int id, String ref) {
        String previous = threads.get(id);
        if (ref.isEmpty() || (previous != null && previous.startsWith(ref))) return;
        threads.put(id, ref);
        if (recent != null && recent.slot == id) rememberSelection(id);
        if ("agent".equals(modes.get(id))) readCodexFolder(id);
    }

    private void readCodexFolder(int id) {
        String ref = threads.get(id);
        if (ref == null || runtime == null) return;
        new Thread(() -> {
            Map<String,File> index = RecentSession.codexIndex(runtime.home, ref);
            if (index.size() != 1) return;
            Map.Entry<String,File> match = index.entrySet().iterator().next();
            main.post(() -> {
                if (!ref.equals(threads.get(id))) return;
                // The terminal title can abbreviate an ID. Cold resume checks all stored histories for ambiguity.
                updateFolder(id, match.getValue());
            });
        }, "codex-workspace").start();
    }

    private void updateFolder(int id, File folder) {
        if (!folder.isAbsolute() || !folder.isDirectory() || folder.equals(folders.get(id))) return;
        folders.put(id, folder);
        repositories.remove(id);
        if (recent != null && recent.slot == id) rememberSelection(id);
        changed();
    }

    void repositoryLabel(int id, String label) {
        if (!folders.containsKey(id) || label.equals(repositories.put(id, label))) return;
        if (recent != null && recent.slot == id) rememberSelection(id);
    }

    private void readClaudeLogin(int id, File file) {
        if (file.length() == 0 || file.length() > 16384) return;
        try (RandomAccessFile payload = new RandomAccessFile(file, "rw")) {
            String line = payload.readLine();
            payload.setLength(0);
            if (line == null) return;
            java.net.URI page = java.net.URI.create(line);
            if (isClaudeAuthorization(page)) {
                claudeLoginPages.put(id, page);
                pendingClaudeBrowser.add(id);
                changed();
            }
        } catch (IOException | IllegalArgumentException ignored) { /* Ignore incomplete browser requests. */ }
    }

    static boolean isClaudeAuthorization(java.net.URI page) {
        return "https".equalsIgnoreCase(page.getScheme()) && page.getUserInfo() == null
            && (page.getPort() == -1 || page.getPort() == 443)
            && ("claude.com".equals(page.getHost()) || "claude.ai".equals(page.getHost()) || "platform.claude.com".equals(page.getHost())
                || "console.anthropic.com".equals(page.getHost()));
    }

    List<Integer> sessionIds(AgentSection owner) {
        List<Integer> ids = new ArrayList<>();
        for (int id : folders.keySet()) if (owners.get(id) == owner) ids.add(id);
        return ids;
    }

    int openGitHub() {
        // GitHub authentication is shared across agents. Reattach if it is waiting for the user.
        for (int id : sessionIds(null)) {
            TerminalSession previous = sessions.get(id);
            if (previous != null && previous.isRunning()) return id;
            removeSession(id);
        }
        return open("github", runtime.projects, "", null);
    }

    int open(String mode, File folder, String repository, AgentSection owner) {
        int id = getSharedPreferences("ui", 0).getInt("next", 2);
        getSharedPreferences("ui", 0).edit().putInt("next", id + 1).apply();
        folders.put(id, folder);
        modes.put(id, mode);
        owners.put(id, owner);
        if (claudeError == null && owner == AgentSection.CLAUDE) refreshClaudeDns();
        List<String> environment = new ArrayList<>(Arrays.asList(runtime.environment()));
        environment.add("WORK_EVENT_FILE=" + new File(getFilesDir(), EVENTS + "/" + id));
        if ("clone".equals(mode)) {
            File target = new File(folder, repository.substring(repository.indexOf('/') + 1));
            environment.add("WORK_CLONE_ID=" + new CleanerSources(this).cloneTicket(target));
        }
        String bash = new File(runtime.prefix, "bin/bash").getPath();
        String[] args = {"bash", new File(runtime.prefix, "bin/session.sh").getPath(), mode, folder.getAbsolutePath(), repository, owner == null ? mode : owner.mode};
        TerminalSession session = new TerminalSession(bash, folder.getPath(), args, environment.toArray(new String[0]), 4000, new Callbacks(id));
        sessions.put(id, session);
        if (AgentSection.fromMode(mode) != null && CleanerInventory.uuid(repository)) {
            threads.put(id, repository);
            if (recent != null && recent.agent == owner
                && !recent.thread.isEmpty() && repository.startsWith(recent.thread)) {
                if (!recent.name.isEmpty()) session.mSessionName = recent.name;
                repositories.put(id, recent.repository);
            }
        }
        session.updateSize(80, 24, 8, 16);
        updateForeground();
        return id;
    }

    private void refreshClaudeDns() {
        try { runtime.updateClaudeDns(); }
        catch (IOException e) { android.util.Log.w("WorkEverywhere", "Cannot update Claude DNS configuration"); }
    }

    void removeSession(int id) {
        TerminalSession session = sessions.remove(id);
        if (session == null) return;
        folders.remove(id);
        modes.remove(id);
        owners.remove(id);
        claudeLoginPages.remove(id);
        pendingClaudeBrowser.remove(id);
        working.remove(id);
        attention.remove(id);
        repositories.remove(id);
        threads.remove(id);
        if (recent != null && recent.slot == id) forgetRecent();
        if (sessionAfterLogin == id) sessionAfterLogin = 0;
        int pid = session.getPid();
        if (pid > 1) {
            // Each PTY has its own process group, including Git children started by the shell.
            try { android.system.Os.kill(-pid, android.system.OsConstants.SIGKILL); }
            catch (android.system.ErrnoException e) { session.finishIfRunning(); }
        }
        getSystemService(NotificationManager.class).cancel(id);
        updateForeground();
        changed();
    }

    void setPalette(TerminalPalette palette) {
        palette.save(this);
        palette.useForNewSessions();
        for (TerminalSession session : sessions.values()) {
            TerminalEmulator emulator = session.getEmulator();
            if (emulator != null) emulator.mColors.reset(TextStyle.COLOR_INDEX_BACKGROUND);
        }
        changed();
    }

    String sessionName(int id) {
        TerminalSession session = sessions.get(id);
        if (session != null && session.mSessionName != null) return session.mSessionName;
        File folder = folders.get(id);
        return folder == null ? "" : folder.getName();
    }

    String label(int id) {
        String mode = modes.get(id);
        String name = "agent".equals(mode) ? "Codex terminal" : "claude".equals(mode) ? "Claude Code" : mode;
        return "#" + id + "  " + sessionName(id) + " · " + name;
    }

    void renameSession(int id, String name) {
        TerminalSession session = sessions.get(id);
        if (session != null) {
            session.mSessionName = name;
            if (recent != null && recent.slot == id) rememberSelection(id);
            changed();
        }
    }

    private void changed() { if (listener != null) listener.run(); }

    void importSession(AgentSection owner,android.net.Uri uri) {
        if (!importing.add(owner)) return;
        importStatus.put(owner,"Restoring the conversation and workspace…");
        changed();
        new Thread(() -> {
            try(InputStream source=getContentResolver().openInputStream(uri)) {
                if(source==null) throw new IOException("Could not read the archive.");
                SessionTransfer transfer=new SessionTransfer(runtime.home,getCacheDir(),new File(runtime.prefix,"bin/git").getPath(),runtime.environment());
                SessionTransfer.Imported result;
                synchronized (SessionTransfer.RESTORE_LOCK) {
                    result=transfer.restore(source,owner);
                    new CleanerSources(this).recordImport(result.root,result.hash,uri);
                }
                main.post(() -> {
                    importing.remove(owner); importStatus.remove(owner);
                    imports.put(owner,result); changed();
                });
            } catch(Exception failure) {
                main.post(() -> {
                    importing.remove(owner);
                    importStatus.put(owner,"Import failed. "+failure.getMessage());
                    changed();
                });
            }
        },"session-import").start();
    }

    void signIn(File agentFolder) { signIn(agentFolder,""); }
    void signIn(File agentFolder,String resumeId) {
        afterSignIn.add(() -> sessionAfterLogin=open("agent",agentFolder,resumeId,AgentSection.CODEX));
        if (login != null) {
            openAuthorizationPage = authorizationPage != null;
            changed();
            return;
        }
        loginStatus = "Checking your ChatGPT account…";
        CodexBrowserLogin attempt = login = new CodexBrowserLogin();
        changed();
        main.postDelayed(loginExpired, 10 * 60 * 1000L);
        new Thread(() -> {
            ProcessBuilder server = runtime.appServer(runtime.home);
            try {
                attempt.run(server, url -> main.post(() -> {
                    if (login != attempt) return;
                    authorizationPage = url;
                    openAuthorizationPage = true;
                    loginStatus = "Finish signing in to ChatGPT in your browser.";
                    changed();
                }));
                main.post(() -> {
                    if (login != attempt) return;
                    List<Runnable> requested = new ArrayList<>(afterSignIn);
                    resetLogin();
                    loginStatus = null;
                    for (Runnable launch : requested) launch.run();
                    changed();
                });
            } catch (Exception failure) {
                main.post(() -> {
                    if (login == attempt) cancelLogin("Sign-in failed. Open a Codex workspace to try again.");
                });
            }
        }, "codex-browser-login").start();
    }

    private void resetLogin() {
        main.removeCallbacks(loginExpired);
        login = null;
        authorizationPage = null;
        openAuthorizationPage = false;
        afterSignIn.clear();
    }

    void cancelLogin(String status) {
        if (login != null) login.cancel();
        resetLogin();
        loginStatus = status;
        changed();
    }

    void submitted(int id) {
        clearAttention(id);
        TerminalSession session = sessions.get(id);
        if (session != null && session.isRunning() && "agent".equals(modes.get(id))) {
            working.add(id);
            updateForeground();
        }
    }

    private void updateForeground() {
        long active = sessions.values().stream().filter(TerminalSession::isRunning).count();
        // Releasing the activity leaves PTYs and their reader threads owned by the service.
        if (!working.isEmpty() && !wake.isHeld()) wake.acquire();
        if (working.isEmpty() && wake.isHeld()) wake.release();
        startForeground(1, notification(CHANNEL, 0, "Work Everywhere", active + (active == 1 ? " active session" : " active sessions")));
    }

    private Notification notification(String channel, int id, String title, String message) {
        Intent intent = new Intent(this, ConsoleActivity.class).putExtra(SESSION, id)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent content = PendingIntent.getActivity(this, id, intent, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, channel).setSmallIcon(android.R.drawable.stat_notify_more)
            .setContentTitle(title).setContentText(message).setContentIntent(content)
            .setAutoCancel(id != 0).setOnlyAlertOnce(id == 0).build();
    }

    private void report(int id, String text) {
        getSystemService(NotificationManager.class).notify(id, notification(EVENTS, id, label(id), text));
    }

    private class Callbacks extends TerminalCallbacks implements TerminalSessionClient {
        final int id;
        Callbacks(int id) { this.id = id; }
        public void onTextChanged(TerminalSession s) { changed(); }
        public void onTitleChanged(TerminalSession s) {
            if ("agent".equals(modes.get(id))) identify(id, RecentSession.codexTitle(s.getTitle()));
            changed();
        }
        public void onSessionFinished(TerminalSession s) {
            if (!sessions.containsKey(id)) return;
            working.remove(id);
            attention.remove(id);
            pendingClaudeBrowser.remove(id);
            claudeLoginPages.remove(id);
            report(id, s.getExitStatus() == 0 ? "Session finished" : "Session failed (" + s.getExitStatus() + ")");
            changed();
            updateForeground();
        }
        public void onBell(TerminalSession s) {
            if (s.isRunning() && "agent".equals(modes.get(id))) taskEvent(id, "question");
        }
        public void onColorsChanged(TerminalSession s) { changed(); }
        public void onTerminalCursorStateChange(boolean state) {}
        public Integer getTerminalCursorStyle() { return null; }
        public void onCopyTextToClipboard(TerminalSession s, String text) {}
        public void onPasteTextFromClipboard(TerminalSession s) {}
    }

    @Override public int onStartCommand(Intent intent, int flags, int id) { return START_NOT_STICKY; }
    @Override public void onDestroy() {
        if (wifi != null) wifi.stop();
        cancelLogin(null);
        if (dnsCallback != null) getSystemService(ConnectivityManager.class).unregisterNetworkCallback(dnsCallback);
        if (observer != null) observer.stopWatching();
        for (TerminalSession s : sessions.values()) if (s.isRunning()) s.finishIfRunning();
        if (wake != null && wake.isHeld()) wake.release();
        super.onDestroy();
    }
}
