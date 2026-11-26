package dev.workeverywhere;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import com.termux.terminal.TerminalSession;
import com.termux.view.*;
import java.io.*;
import java.util.*;

public class ConsoleActivity extends Activity {
    TerminalView terminal;
    TextView heading;
    Button menu, browser, keyboard;
    SessionService service;
    int selected;
    boolean bound;
    boolean resumed;
    final Runnable refreshBranch = new Runnable() {
        public void run() {
            if (current() != null && "agent".equals(service.modes.get(selected))) refreshContext(selected);
            main.postDelayed(this, 4000);
        }
    };
    String contextLabel = "";
    final Handler main = new Handler(Looper.getMainLooper());

    final ServiceConnection connection = new ServiceConnection() {
        public void onServiceConnected(ComponentName name, IBinder binder) {
            service = ((SessionService.LocalBinder) binder).service();
            service.listener = ConsoleActivity.this::render;
            selectRequested(getIntent());
        }
        public void onServiceDisconnected(ComponentName name) { service = null; render(); }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        LinearLayout bar = new LinearLayout(this);
        menu = button("Sesi", v -> showMenu());
        bar.addView(menu);
        heading = new TextView(this);
        heading.setPadding(12, 0, 4, 0);
        bar.addView(heading, new LinearLayout.LayoutParams(0,-2,1));
        browser = button("Buka login", v -> openBrowser());
        bar.addView(browser);
        keyboard = button("Ketik", v -> showTerminalKeyboard());
        bar.addView(keyboard);
        screen.addView(bar);
        terminal = new TerminalView(this, null);
        terminal.setFocusableInTouchMode(true);
        terminal.setTextSize(Math.round(14 * getResources().getDisplayMetrics().scaledDensity));
        terminal.setTerminalViewClient(new ViewInput());
        screen.addView(terminal, new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout keys = new LinearLayout(this);
        String[] labels = {"Esc", "Tab", "↑", "↓", "↵", "Ctrl-C"};
        String[] seq = {"\u001b", "\t", "\u001b[A", "\u001b[B", "\r", "\u0003"};
        for (int i=0; i<labels.length; i++) {
            String input = seq[i];
            Button key = button(labels[i], v -> {
                TerminalSession s = current();
                if (s != null && s.isRunning()) {
                    if ("\r".equals(input)) service.submitted(selected);
                    s.write(input);
                }
            });
            key.setMinWidth(0); key.setMinimumWidth(0); key.setPadding(0,0,0,0);
            keys.addView(key, new LinearLayout.LayoutParams(0,-2,1));
        }
        screen.addView(keys);
        setContentView(screen);
        render();
        Intent intent = new Intent(this, SessionService.class);
        startForegroundService(intent);
        bound = bindService(intent, connection, BIND_AUTO_CREATE);
    }

    private Button button(String title, View.OnClickListener action) {
        Button b = new Button(this); b.setText(title); b.setAllCaps(false); b.setOnClickListener(action); return b;
    }
    private TerminalSession current() { return service == null ? null : service.sessions.get(selected); }

    @Override public void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (service != null) selectRequested(intent);
    }
    private void selectRequested(Intent intent) {
        int id = intent.getIntExtra(SessionService.SESSION, 0);
        if (id == 0) id = getPreferences(0).getInt("selected", 0);
        if (service.sessions.containsKey(id)) select(id);
        else render();
    }
    private void select(int id) {
        selected = id;
        getPreferences(0).edit().putInt("selected", id).apply();
        contextLabel = "";
        terminal.attachSession(current());
        terminal.requestFocus();
        getSystemService(InputMethodManager.class).restartInput(terminal);
        refreshContext(id);
        render();
    }
    private void refreshContext(int id) {
        File dir = service.folders.get(id);
        RuntimeFiles runtime = service.runtime;
        new Thread(() -> {
            String label = dir.getName();
            try {
                String branch = git(runtime, dir, "rev-parse", "--abbrev-ref", "HEAD");
                String origin = git(runtime, dir, "remote", "get-url", "origin");
                if (origin != null && origin.matches("(https://github\\.com/|git@github\\.com:)[\\w./-]+")) {
                    label = origin.replaceFirst("^(https://github\\.com/|git@github\\.com:)", "").replaceFirst("\\.git$", "");
                }
                if (branch != null) label += " · " + branch;
            } catch (IOException ignored) { /* A new workspace may not be a Git repo yet. */ }
            String result = label;
            main.post(() -> { if (selected == id) { contextLabel = result; render(); } });
        }, "repo-context").start();
    }
    private String git(RuntimeFiles runtime, File dir, String... args) throws IOException {
        List<String> command = new ArrayList<>();
        command.add(new File(runtime.prefix, "bin/git").getPath());
        Collections.addAll(command, args);
        java.lang.Process p = Runtime.getRuntime().exec(command.toArray(new String[0]), runtime.environment(), dir);
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
            return reader.readLine();
        } finally { p.destroy(); }
    }
    private void render() {
        boolean ready = service != null && service.ready;
        menu.setEnabled(ready);
        if (service != null && service.sessionAfterLogin != 0) {
            int id = service.sessionAfterLogin;
            service.sessionAfterLogin = 0;
            select(id);
            return;
        }
        TerminalSession s = current();
        keyboard.setVisibility(s != null && s.isRunning() ? View.VISIBLE : View.GONE);
        String mode = s == null ? "" : service.modes.get(selected);
        boolean waiting = service != null && service.authorizationPage != null;
        browser.setVisibility((waiting || "github".equals(mode)) ? View.VISIBLE : View.GONE);
        if (s == null) heading.setText(ready ? "Pilih Sesi untuk memulai" :
            service != null && service.error != null ? service.error : "Menyiapkan terminal ARM64…");
        else {
            heading.setText("#" + selected + "  " + (contextLabel.isEmpty() ? service.folders.get(selected).getName() : contextLabel));
            terminal.onScreenUpdated();
            if ("diagnostics".equals(mode) && !s.isRunning() && s.getEmulator() != null)
                terminal.setContentDescription(s.getEmulator().getScreen().getTranscriptText());
        }
        if (service != null && service.loginStatus != null) heading.setText(service.loginStatus);
        if (resumed && waiting && service.openAuthorizationPage) {
            service.openAuthorizationPage = false;
            openBrowser();
        }
    }
    private void openBrowser() {
        String url = service.authorizationPage == null ? "https://github.com/login/device" : service.authorizationPage.toString();
        try {
            Intent page = new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE);
            android.content.pm.ResolveInfo browserApp = getPackageManager().resolveActivity(
                new Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")).addCategory(Intent.CATEGORY_BROWSABLE),
                android.content.pm.PackageManager.MATCH_DEFAULT_ONLY);
            if (browserApp != null && !"android".equals(browserApp.activityInfo.packageName)) {
                Intent preferred = new Intent(page).setPackage(browserApp.activityInfo.packageName);
                if (preferred.resolveActivity(getPackageManager()) != null) page = preferred;
            }
            startActivity(page);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "Aktifkan browser di HP, lalu ketuk Buka login.", Toast.LENGTH_LONG).show();
        }
    }
    private void showMenu() {
        List<String> names = new ArrayList<>(Arrays.asList("Buka Codex", "Login ChatGPT", "Login GitHub", "Periksa CLI"));
        List<Integer> ids = new ArrayList<>(service.sessions.keySet());
        for (int id : ids) names.add(service.label(id));
        if (service.login != null) names.add("Batalkan login ChatGPT");
        new AlertDialog.Builder(this).setTitle("Sesi terminal").setItems(names.toArray(new String[0]), (dialog, which) -> {
            if (which == 0) chooseDirectory(service.runtime.projects);
            else if (which <= 3) start(new String[]{"", "chatgpt", "github", "diagnostics"}[which], service.runtime.projects);
            else if (which < 4 + ids.size()) {
                if (service.login == null) service.loginStatus = null;
                select(ids.get(which - 4));
            } else service.cancelLogin("Login dibatalkan.");
        }).show();
    }
    private void chooseDirectory(File base) {
        File[] folders = base.listFiles(f -> f.isDirectory() && !f.getName().startsWith(".")
            && !java.nio.file.Files.isSymbolicLink(f.toPath()));
        if (folders == null || folders.length == 0) { start("agent", base); return; }
        Arrays.sort(folders, Comparator.comparing(File::getName));
        List<String> choices = new ArrayList<>();
        choices.add("Gunakan folder ini");
        for (File f : folders) choices.add(f.getName());
        new AlertDialog.Builder(this).setTitle(base.getName()).setItems(choices.toArray(new String[0]), (d, n) -> {
            if (n == 0) start("agent", base); else chooseDirectory(folders[n - 1]);
        }).show();
    }
    private void start(String mode, File dir) {
        if ("agent".equals(mode) || "chatgpt".equals(mode)) {
            service.signIn("agent".equals(mode) ? dir : null);
        } else {
            if (service.login == null) service.loginStatus = null;
            select(service.open(mode, dir));
        }
    }

    @Override public void onResume() {
        super.onResume();
        resumed = true;
        render();
        main.post(refreshBranch);
    }
    @Override public void onPause() {
        resumed = false;
        main.removeCallbacks(refreshBranch);
        super.onPause();
    }
    @Override public void onDestroy() {
        if (service != null) service.listener = null;
        if (bound) unbindService(connection);
        super.onDestroy();
    }

    private void showTerminalKeyboard() {
        TerminalSession session = current();
        if (session == null || !session.isRunning() || !terminal.requestFocus()) return;
        terminal.post(() -> {
            if (terminal.hasWindowFocus() && terminal.hasFocus() && current() == session)
                getSystemService(InputMethodManager.class).showSoftInput(terminal, 0);
        });
    }

    private class ViewInput extends TerminalCallbacks implements TerminalViewClient {
        public float onScale(float scale) { return 1; }
        public void onSingleTapUp(MotionEvent e) { showTerminalKeyboard(); }
        public boolean shouldBackButtonBeMappedToEscape() { return false; }
        public boolean shouldEnforceCharBasedInput() { return true; }
        public boolean shouldUseCtrlSpaceWorkaround() { return false; }
        public boolean isTerminalViewSelected() { return true; }
        public void copyModeChanged(boolean copy) {}
        public boolean onKeyDown(int code, KeyEvent e, TerminalSession s) {
            if (code == KeyEvent.KEYCODE_ENTER && service != null) service.submitted(selected);
            return false;
        }
        public boolean onKeyUp(int code, KeyEvent e) { return false; }
        public boolean onLongPress(MotionEvent event) { return false; }
        public boolean readControlKey() { return false; }
        public boolean readAltKey() { return false; }
        public boolean readShiftKey() { return false; }
        public boolean readFnKey() { return false; }
        public boolean onCodePoint(int point, boolean ctrl, TerminalSession s) {
            if ((point == 10 || point == 13) && service != null) service.submitted(selected);
            return false;
        }
        public void onEmulatorSet() {}
    }
}
