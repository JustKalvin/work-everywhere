package dev.workeverywhere;

import android.app.*;
import android.content.*;
import android.os.*;
import com.termux.terminal.*;
import java.io.*;
import java.nio.file.Files;
import java.util.*;

public class SessionService extends Service {
    static final String SESSION = "work.session";
    static final String CHANNEL = "sessions";
    private static final String EVENTS = "events";
    final Map<Integer,TerminalSession> sessions = new LinkedHashMap<>();
    final Map<Integer,File> folders = new LinkedHashMap<>();
    final Map<Integer,ChatConnection> chats = new HashMap<>();
    private final Set<Integer> waitingForApproval = new HashSet<>();
    final Map<Integer,String> modes = new HashMap<>();
    final Set<Integer> working = new HashSet<>();
    final LocalBinder binder = new LocalBinder();
    final Handler main = new Handler(Looper.getMainLooper());
    RuntimeFiles runtime;
    FileObserver observer;
    PowerManager.WakeLock wake;
    boolean ready;
    String error;
    Runnable listener;
    CodexBrowserLogin login;
    java.net.URI authorizationPage;
    boolean openAuthorizationPage;
    String loginStatus;
    int sessionAfterLogin;
    private final List<File> pendingAgentFolders = new ArrayList<>();
    private final Runnable loginExpired = () -> cancelLogin("Login kedaluwarsa. Pilih Buka Codex untuk mencoba lagi.");

    public class LocalBinder extends Binder {
        SessionService service() { return SessionService.this; }
    }

    @Override public IBinder onBind(Intent intent) { return binder; }

    @Override public void onCreate() {
        super.onCreate();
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
                for (String name : new String[]{"session.sh", "work-browser", "work-notify"}) {
                    File file = new File(runtime.prefix, "bin/" + name);
                    try (InputStream in = getAssets().open(name)) {
                        Files.copy(in, file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    }
                    if (!file.setExecutable(true, true)) throw new IOException("Cannot enable " + name);
                }
                File events = new File(getFilesDir(), EVENTS);
                RuntimeFiles.directory(events);
                main.post(() -> {
                    observeEvents(events);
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
            public void onEvent(int event, String name) {
                if (name == null) return;
                main.post(() -> {
                    for (int id : sessions.keySet())
                        if (Integer.toString(id).equals(name)) {
                            working.remove(id);
                            updateForeground();
                            report(id, "Giliran Codex selesai");
                        }
                });
            }
        };
        observer.startWatching();
    }

    int open(String mode, File folder) {
        return open(mode, folder, "");
    }

    int open(String mode, File folder, String repository) {
        int id = getSharedPreferences("ui", 0).getInt("next", 2);
        getSharedPreferences("ui", 0).edit().putInt("next", id + 1).apply();
        folders.put(id, folder);
        modes.put(id, mode);
        if ("chat".equals(mode)) {
            ChatConnection connection = new ChatConnection(folder, main, () -> chatChanged(id));
            chats.put(id, connection);
            connection.start(runtime.appServer(folder));
            updateForeground();
            return id;
        }
        List<String> environment = new ArrayList<>(Arrays.asList(runtime.environment()));
        environment.add("WORK_EVENT_FILE=" + new File(getFilesDir(), EVENTS + "/" + id));
        String bash = new File(runtime.prefix, "bin/bash").getPath();
        String[] args = {"bash", new File(runtime.prefix, "bin/session.sh").getPath(), mode, folder.getAbsolutePath(), repository};
        TerminalSession session = new TerminalSession(bash, folder.getPath(), args, environment.toArray(new String[0]), 4000, new Callbacks(id));
        sessions.put(id, session);
        session.updateSize(80, 24, 8, 16);
        updateForeground();
        return id;
    }

    void removeSession(int id) {
        TerminalSession session = sessions.remove(id);
        ChatConnection chat = chats.remove(id);
        if (chat == null && session == null) return;
        if (chat != null) chat.close();
        waitingForApproval.remove(id);
        folders.remove(id);
        modes.remove(id);
        working.remove(id);
        if (sessionAfterLogin == id) sessionAfterLogin = 0;
        int pid = session == null ? 0 : session.getPid();
        if (pid > 1) {
            // Each PTY has its own process group, including Git children started by the shell.
            try { android.system.Os.kill(-pid, android.system.OsConstants.SIGKILL); }
            catch (android.system.ErrnoException e) { session.finishIfRunning(); }
        }
        getSystemService(NotificationManager.class).cancel(id);
        updateForeground();
        changed();
    }

    private void chatChanged(int id) {
        ChatConnection connection = chats.get(id);
        if (connection == null) return;
        CodexChat chat = connection.chat;
        boolean waiting = !chat.approvals.isEmpty();
        if (waiting && waitingForApproval.add(id)) report(id, "Codex meminta persetujuan");
        if (!waiting) waitingForApproval.remove(id);
        boolean active = chat.busy && !waiting;
        boolean wasWorking = working.contains(id);
        if (active) working.add(id); else working.remove(id);
        if (wasWorking && !chat.busy) report(id, "Periksa hasil percakapan");
        if (active != wasWorking || chat.closed) updateForeground();
        changed();
    }

    String label(int id) {
        File folder = folders.get(id);
        String mode = modes.get(id);
        String name = "chat".equals(mode) ? "Chat" : "agent".equals(mode) ? "Terminal Codex" : mode;
        return "#" + id + "  " + (folder == null ? "" : folder.getName()) + " · " + name;
    }

    private void changed() { if (listener != null) listener.run(); }

    void signIn(File agentFolder) {
        pendingAgentFolders.add(agentFolder);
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
                    List<File> requested = new ArrayList<>(pendingAgentFolders);
                    resetLogin();
                    loginStatus = null;
                    for (File folder : requested) sessionAfterLogin = open("chat", folder);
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
        pendingAgentFolders.clear();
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
        long active = sessions.values().stream().filter(TerminalSession::isRunning).count()
            + chats.values().stream().filter(c -> !c.chat.closed).count();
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
            report(id, s.getExitStatus() == 0 ? "Sesi selesai" : "Sesi gagal (" + s.getExitStatus() + ")");
            changed();
            updateForeground();
        }
        public void onBell(TerminalSession s) {
            if (!sessions.containsKey(id)) return;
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
        for (ChatConnection chat : chats.values()) chat.close();
        if (observer != null) observer.stopWatching();
        for (TerminalSession s : sessions.values()) if (s.isRunning()) s.finishIfRunning();
        if (wake != null && wake.isHeld()) wake.release();
        super.onDestroy();
    }
}
