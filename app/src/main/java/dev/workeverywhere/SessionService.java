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
    final LocalBinder binder = new LocalBinder();
    final Handler main = new Handler(Looper.getMainLooper());
    RuntimeFiles runtime;
    FileObserver observer;
    ConnectivityManager.NetworkCallback dnsCallback;
    PowerManager.WakeLock wake;
    boolean ready;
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
    private final Runnable loginExpired = () -> cancelLogin("Login kedaluwarsa. Pilih Buka Codex untuk mencoba lagi.");

    public class LocalBinder extends Binder {
        SessionService service() { return SessionService.this; }
    }

    @Override public IBinder onBind(Intent intent) { return binder; }

    @Override public void onCreate() {
        super.onCreate();
        TerminalPalette.saved(this).useForNewSessions();
        runtime = new RuntimeFiles(this);
        NotificationManager notifications = getSystemService(NotificationManager.class);
        notifications.createNotificationChannel(new NotificationChannel(CHANNEL, "Terminal aktif", NotificationManager.IMPORTANCE_LOW));
        notifications.createNotificationChannel(new NotificationChannel(EVENTS, "Hasil tugas", NotificationManager.IMPORTANCE_DEFAULT));
        startForeground(1, notification(CHANNEL, 0, "Work Everywhere", "Menyiapkan terminal lokal"));
        wake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "WorkEverywhere:terminal");
        wake.setReferenceCounted(false);
        new Thread(() -> {
            try {
                runtime.install();
                try { runtime.installClaude(); }
                catch (Exception e) { claudeError = "Claude Code gagal disiapkan: " + e.getMessage(); }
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
                main.post(() -> { error = "Runtime gagal disiapkan: " + e.getMessage(); changed(); stopForeground(true); });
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
        int id;
        try { id = Integer.parseInt(loginLink ? name.substring(0, name.length()-6) : name); }
        catch (NumberFormatException ignored) { return; }
        if (!sessions.containsKey(id)) return;
        File file = new File(directory, name);
        boolean claude = "claude".equals(modes.get(id));
        if (loginLink) {
            if (claude) readClaudeLogin(id, file);
            return;
        }
        if (file.length() > 32) return;
        try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
            String event = reader.readLine();
            if ("working".equals(event)) {
                claudeLoginPages.remove(id);
                pendingClaudeBrowser.remove(id);
                working.add(id);
                changed();
            } else if ("approval".equals(event) || "done".equals(event)) {
                if ("done".equals(event)) working.remove(id);
                String agent = claude ? "Claude Code" : "Codex";
                report(id, "approval".equals(event) ? agent + " meminta izin" : "Giliran " + agent + " selesai");
            } else return;
            updateForeground();
        } catch (IOException ignored) { /* A session can finish while its event is queued. */ }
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

    int open(String mode, File folder, String repository, AgentSection owner) {
        int id = getSharedPreferences("ui", 0).getInt("next", 2);
        getSharedPreferences("ui", 0).edit().putInt("next", id + 1).apply();
        folders.put(id, folder);
        modes.put(id, mode);
        owners.put(id, owner);
        if (claudeError == null && owner == AgentSection.CLAUDE) refreshClaudeDns();
        List<String> environment = new ArrayList<>(Arrays.asList(runtime.environment()));
        environment.add("WORK_EVENT_FILE=" + new File(getFilesDir(), EVENTS + "/" + id));
        String bash = new File(runtime.prefix, "bin/bash").getPath();
        String[] args = {"bash", new File(runtime.prefix, "bin/session.sh").getPath(), mode, folder.getAbsolutePath(), repository, owner.mode};
        TerminalSession session = new TerminalSession(bash, folder.getPath(), args, environment.toArray(new String[0]), 4000, new Callbacks(id));
        sessions.put(id, session);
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

    String label(int id) {
        File folder = folders.get(id);
        String mode = modes.get(id);
        String name = "agent".equals(mode) ? "Terminal Codex" : "claude".equals(mode) ? "Claude Code" : mode;
        return "#" + id + "  " + (folder == null ? "" : folder.getName()) + " · " + name;
    }

    private void changed() { if (listener != null) listener.run(); }

    void importSession(AgentSection owner,android.net.Uri uri) {
        if (!importing.add(owner)) return;
        importStatus.put(owner,"Memulihkan percakapan dan folder kerja…");
        changed();
        new Thread(() -> {
            try(InputStream source=getContentResolver().openInputStream(uri)) {
                if(source==null) throw new IOException("Paket tidak dapat dibaca.");
                SessionTransfer transfer=new SessionTransfer(runtime.home,getCacheDir(),new File(runtime.prefix,"bin/git").getPath(),runtime.environment());
                SessionTransfer.Imported result=transfer.restore(source,owner);
                main.post(() -> {
                    importing.remove(owner); importStatus.remove(owner);
                    imports.put(owner,result); changed();
                });
            } catch(Exception failure) {
                main.post(() -> {
                    importing.remove(owner);
                    importStatus.put(owner,"Impor gagal. "+failure.getMessage());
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
        loginStatus = "Memeriksa akun ChatGPT…";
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
                    loginStatus = "Selesaikan login ChatGPT di browser.";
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
                    if (login == attempt) cancelLogin("Login belum berhasil. Pilih Buka Codex untuk mencoba lagi.");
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
        startForeground(1, notification(CHANNEL, 0, "Work Everywhere", active + " sesi aktif"));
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
        public void onTitleChanged(TerminalSession s) { changed(); }
        public void onSessionFinished(TerminalSession s) {
            if (!sessions.containsKey(id)) return;
            working.remove(id);
            pendingClaudeBrowser.remove(id);
            claudeLoginPages.remove(id);
            report(id, s.getExitStatus() == 0 ? "Sesi selesai" : "Sesi gagal (" + s.getExitStatus() + ")");
            changed();
            updateForeground();
        }
        public void onBell(TerminalSession s) {
            if (!sessions.containsKey(id) || "claude".equals(modes.get(id))) return;
            working.remove(id);
            updateForeground();
            report(id, "Periksa sesi Codex");
        }
        public void onColorsChanged(TerminalSession s) { changed(); }
        public void onTerminalCursorStateChange(boolean state) {}
        public Integer getTerminalCursorStyle() { return null; }
        public void onCopyTextToClipboard(TerminalSession s, String text) {}
        public void onPasteTextFromClipboard(TerminalSession s) {}
    }

    @Override public int onStartCommand(Intent intent, int flags, int id) { return START_NOT_STICKY; }
    @Override public void onDestroy() {
        cancelLogin(null);
        if (dnsCallback != null) getSystemService(ConnectivityManager.class).unregisterNetworkCallback(dnsCallback);
        if (observer != null) observer.stopWatching();
        for (TerminalSession s : sessions.values()) if (s.isRunning()) s.finishIfRunning();
        if (wake != null && wake.isHeld()) wake.release();
        super.onDestroy();
    }
}
