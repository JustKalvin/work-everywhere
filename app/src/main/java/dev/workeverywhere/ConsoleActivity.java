package dev.workeverywhere;

import android.app.*;
import android.content.*;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.*;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import com.termux.terminal.TerminalSession;
import com.termux.terminal.TerminalColors;
import com.termux.terminal.TextStyle;
import com.termux.view.*;
import java.io.*;
import java.util.*;

public class ConsoleActivity extends Activity {
    private static final int PICK_PHONE_FOLDER = 11;
    private static final int PICK_CLAUDE_FOLDER = 12;
    private static final int IMPORT_SESSION = 13;
    private Uri pendingTransfer;
    private String pendingPhoneFolder;
    private String pendingCloneRepo;
    private String pendingAgentMode = "agent";
    AgentSection section;
    TerminalView terminal;
    ScrollView home;
    LinearLayout picker, workspace;
    TextView heading, subtitle, homeStatus, homeTitle;
    HorizontalScrollView keys;
    Button menu, browser, keyboard, openFolder, cloneRepo, dataFolder, importSession;
    ChatStyle style;
    SessionService service;
    int selected;
    boolean bound;
    boolean resumed;
    final Runnable refreshBranch = new Runnable() {
        public void run() {
            if (service != null && isAgent(service.modes.get(selected))) refreshContext(selected);
            main.postDelayed(this, 4000);
        }
    };
    String contextLabel = "";
    final Handler main = new Handler(Looper.getMainLooper());

    final ServiceConnection connection = new ServiceConnection() {
        public void onServiceConnected(ComponentName name, IBinder binder) {
            service = ((SessionService.LocalBinder) binder).service();
            service.listener = ConsoleActivity.this::scheduleRender;
            selectRequested(getIntent());
        }
        public void onServiceDisconnected(ComponentName name) { service = null; render(); }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) {
            pendingPhoneFolder = state.getString("pendingPhoneFolder");
            pendingCloneRepo = state.getString("pendingCloneRepo");
            pendingAgentMode = state.getString("pendingAgentMode", "agent");
            pendingTransfer = state.getParcelable("pendingTransfer");
            section = AgentSection.fromMode(state.getString("section"));
            selected = state.getInt("selected");
        }
        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        style = new ChatStyle(this);
        android.content.res.Configuration config=getResources().getConfiguration();
        boolean compactHeight=config.screenHeightDp<480;
        int formWidth=config.screenWidthDp>=600 ? style.dp(520) : ViewGroup.LayoutParams.MATCH_PARENT;
        screen.setBackgroundColor(style.bg);
        getWindow().setStatusBarColor(style.bg);
        getWindow().setNavigationBarColor(style.bg);
        if (!style.dark) getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(style.dp(12),style.dp(compactHeight ? 0 : 7),style.dp(12),style.dp(compactHeight ? 0 : 7));
        menu = style.button("Sesi", false, v -> showMenu());
        android.graphics.drawable.Drawable panel = getDrawable(com.termux.view.R.drawable.ic_sessions).mutate();
        panel.setTint(style.ink);
        menu.setCompoundDrawablesRelativeWithIntrinsicBounds(panel,null,null,null);
        menu.setCompoundDrawablePadding(style.dp(6));
        menu.setPadding(style.dp(9),0,style.dp(10),0);
        menu.setBackground(style.touch(style.bg,13,0));
        bar.addView(menu,new LinearLayout.LayoutParams(-2,style.dp(48)));
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPadding(style.dp(12),0,style.dp(4),0);
        heading = style.text(18,style.ink);
        heading.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        heading.setSingleLine(true); heading.setEllipsize(android.text.TextUtils.TruncateAt.END);
        subtitle = style.text(12,style.muted);
        subtitle.setSingleLine(true); subtitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
        titles.addView(heading); titles.addView(subtitle);
        bar.addView(titles, new LinearLayout.LayoutParams(0,-2,1));
        browser = style.button("Buka login", false, v -> openBrowser());
        bar.addView(browser);
        keyboard = style.button("Ketik", false, v -> showTerminalKeyboard());
        bar.addView(keyboard);
        screen.addView(bar);
        View rule = new View(this); rule.setBackgroundColor(style.border);
        screen.addView(rule,new LinearLayout.LayoutParams(-1,style.dp(1)));
        home = new ScrollView(this);
        home.setFillViewport(true);
        LinearLayout landing = new LinearLayout(this);
        landing.setOrientation(LinearLayout.VERTICAL);
        landing.setGravity(Gravity.CENTER);
        landing.setPadding(style.dp(22),style.dp(24),style.dp(22),style.dp(24));
        home.addView(landing);
        ImageView robot = new ImageView(this);
        robot.setImageResource(com.termux.view.R.drawable.launcher_robot);
        robot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        landing.addView(robot, new LinearLayout.LayoutParams(style.dp(88),style.dp(88)));
        homeTitle = style.text(32,style.ink);
        homeTitle.setTypeface(Typeface.SERIF);
        homeTitle.setGravity(Gravity.CENTER);
        homeTitle.setPadding(0,style.dp(12),0,style.dp(24));
        landing.addView(homeTitle);
        picker = new LinearLayout(this);
        landing.addView(picker, new LinearLayout.LayoutParams(formWidth,-2));
        for (AgentSection agent : AgentSection.values()) {
            Button card = style.button(agent.title,true,v -> enterSection(agent));
            card.setBackground(style.touch(agent.color(style),22,0));
            card.setTextSize(20);
            card.setMinHeight(style.dp(124));
            LinearLayout.LayoutParams side = new LinearLayout.LayoutParams(0,-1,1);
            if (picker.getChildCount() > 0) side.setMarginStart(style.dp(10));
            picker.addView(card,side);
        }
        workspace = new LinearLayout(this);
        workspace.setOrientation(LinearLayout.VERTICAL);
        landing.addView(workspace,new LinearLayout.LayoutParams(formWidth,-2));
        openFolder = style.button("Buka folder kerja",true,v -> chooseWorkspace(section.mode));
        cloneRepo = style.button("Clone repo",false,v -> pickPhoneFolder(true,section.mode));
        dataFolder = style.button("",false,v -> openDataFolder());
        importSession=style.button("Impor sesi laptop",false,v -> {
            Intent pick=new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE);
            startActivityForResult(pick,IMPORT_SESSION);
        });
        for (Button action : new Button[]{openFolder,cloneRepo,importSession,dataFolder}) {
            LinearLayout.LayoutParams row = new LinearLayout.LayoutParams(-1,-2);
            row.bottomMargin = style.dp(8);
            action.setMinHeight(style.dp(52));
            workspace.addView(action,row);
        }
        homeStatus = style.text(14,style.muted);
        homeStatus.setPadding(0,style.dp(12),0,0);
        homeStatus.setGravity(Gravity.CENTER);
        landing.addView(homeStatus);
        screen.addView(home,new LinearLayout.LayoutParams(-1,0,1));
        terminal = new TerminalView(this, null);
        terminal.setFocusableInTouchMode(true);
        terminal.setTextSize(Math.round(14 * getResources().getDisplayMetrics().scaledDensity));
        terminal.setTerminalViewClient(new ViewInput());
        screen.addView(terminal, new LinearLayout.LayoutParams(-1,0,1));
        keys = new HorizontalScrollView(this);
        keys.setFillViewport(true);
        keys.setHorizontalScrollBarEnabled(false);
        LinearLayout keyRow = new LinearLayout(this);
        keys.addView(keyRow);
        String[] labels = {"Esc", "Tab", "↑", "↓", "↵", "Ctrl-C"};
        String[] seq = {"\u001b", "\t", "\u001b[A", "\u001b[B", "\r", "\u0003"};
        for (int i=0; i<labels.length; i++) {
            String input = seq[i];
            Button key = style.button(labels[i], false, v -> {
                TerminalSession s = current();
                if (s != null && s.isRunning()) {
                    if ("\r".equals(input)) service.submitted(selected);
                    s.write(input);
                }
            });
            key.setPadding(0,0,0,0);
            key.setFocusableInTouchMode(false);
            keyRow.addView(key, new LinearLayout.LayoutParams(style.dp(48),style.dp(48),1));
        }
        screen.addView(keys);
        setContentView(screen);
        displaySection();
        render();
        Intent intent = new Intent(this, SessionService.class);
        startForegroundService(intent);
        bound = bindService(intent, connection, BIND_AUTO_CREATE);
    }

    private TerminalSession current() { return service == null ? null : service.sessions.get(selected); }
    private final Runnable redraw = this::render;
    private boolean redrawPending;
    private void scheduleRender() {
        if (!redrawPending) {
            redrawPending = true;
            main.postDelayed(redraw, 32);
        }
    }

    @Override public void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (Intent.ACTION_MAIN.equals(intent.getAction()) && !intent.hasExtra(SessionService.SESSION)) enterSection(null);
        else if (service != null) selectRequested(intent);
    }
    private void selectRequested(Intent intent) {
        int id = intent.getIntExtra(SessionService.SESSION, selected);
        intent.removeExtra(SessionService.SESSION);
        if (service.folders.containsKey(id)) select(id);
        else enterSection(section);
    }
    private void enterSection(AgentSection next) {
        selected = 0;
        section = next;
        displaySection();
        render();
    }
    private void displaySection() {
        picker.setVisibility(section == null ? View.VISIBLE : View.GONE);
        workspace.setVisibility(section == null ? View.GONE : View.VISIBLE);
        menu.setVisibility(section == null ? View.GONE : View.VISIBLE);
        homeTitle.setText(section == null ? "Pilih agent" : section.title);
        int accent = section == null ? style.ink : section.color(style);
        homeTitle.setTextColor(accent);
        heading.setTextColor(accent);
        if (section != null) {
            openFolder.setBackground(style.touch(accent,16,0));
            dataFolder.setText(section.folderAction);
        }
    }
    private void openDataFolder() {
        startActivity(new Intent(this, AgentFolderActivity.class).putExtra(AgentFolderActivity.AGENT, section.mode));
    }
    @Override public void onBackPressed() {
        if (selected != 0) enterSection(section);
        else if (section != null) enterSection(null);
        else super.onBackPressed();
    }
    private void select(int id) {
        selected = id;
        section = service.owners.get(id);
        displaySection();
        contextLabel = "";
        render();
        if (current() != null) {
            terminal.attachSession(current());
            terminal.requestFocus();
            getSystemService(InputMethodManager.class).restartInput(terminal);
        }
        refreshContext(id);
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
        redrawPending = false;
        boolean ready = service != null && service.ready;
        if(ready && section!=null && pendingTransfer!=null) {
            Uri uri=pendingTransfer;
            pendingTransfer=null;
            service.importSession(section,uri);
        }
        if(ready && section!=null && selected==0) {
            SessionTransfer.Imported imported=service.imports.remove(section);
            if(imported!=null) {
                if(section==AgentSection.CODEX) service.signIn(imported.folder,imported.id);
                else select(service.open(section.mode,imported.folder,imported.id,section));
                return;
            }
        }
        if (ready && pendingPhoneFolder != null) {
            File folder = new File(pendingPhoneFolder);
            String repo = pendingCloneRepo;
            pendingPhoneFolder = null;
            pendingCloneRepo = null;
            if (PhoneFolderActivity.isUsable(folder)) {
                section = AgentSection.fromMode(pendingAgentMode);
                displaySection();
                if (repo == null) start(pendingAgentMode, folder);
                else {
                    select(service.open("clone", folder, repo, section));
                }
                return;
            }
            Toast.makeText(this, "Folder tidak lagi dapat diakses. Pilih kembali folder kerja.", Toast.LENGTH_LONG).show();
        }
        if (service != null && service.sessionAfterLogin != 0) {
            int id = service.sessionAfterLogin;
            service.sessionAfterLogin = 0;
            if (section == AgentSection.CODEX && service.folders.containsKey(id)) {
                select(id);
                return;
            }
        }
        TerminalSession s = current();
        boolean shell = s != null;
        home.setVisibility(shell ? View.GONE : View.VISIBLE);
        openFolder.setEnabled(ready);
        cloneRepo.setEnabled(ready);
        dataFolder.setEnabled(ready);
        importSession.setEnabled(ready && !service.importing.contains(section) && (section!=AgentSection.CLAUDE || service.claudeError==null));
        terminal.setVisibility(shell ? View.VISIBLE : View.GONE);
        keys.setVisibility(shell ? View.VISIBLE : View.GONE);
        if (s == null && terminal.attachSession(null)) {
            terminal.setContentDescription(null);
            terminal.invalidate();
            getSystemService(InputMethodManager.class).hideSoftInputFromWindow(terminal.getWindowToken(), 0);
        }
        keyboard.setVisibility(s != null && s.isRunning() ? View.VISIBLE : View.GONE);
        String mode = s == null ? "" : service.modes.get(selected);
        boolean waiting = section == AgentSection.CODEX && service != null && service.authorizationPage != null;
        boolean claudeBrowser = service != null && service.claudeLoginPages.containsKey(selected);
        browser.setVisibility((waiting || claudeBrowser || "github".equals(mode)) ? View.VISIBLE : View.GONE);
        String note = service == null ? null : service.error;
        if (section == AgentSection.CODEX && service != null && service.loginStatus != null) note = service.loginStatus;
        if (section == AgentSection.CLAUDE && service != null && service.claudeError != null) note = service.claudeError;
        if (!shell && section!=null && ready && service.importStatus.containsKey(section)) note=service.importStatus.get(section);
        if (!shell) {
            String status = note != null ? note : ready || section == null ? "" : "Menyiapkan terminal…";
            homeStatus.setText(status);
            homeStatus.setVisibility(status.isEmpty() ? View.GONE : View.VISIBLE);
            heading.setText("Work Everywhere");
            subtitle.setVisibility(View.GONE);
        } else {
            heading.setText(contextLabel.isEmpty() ? service.folders.get(selected).getName() : contextLabel);
            subtitle.setVisibility(View.VISIBLE);
            String title = section.title;
            subtitle.setText(note != null ? note : title + "  ·  Sesi " + selected);
        }
        if (shell) {
            int[] palette = s.getEmulator() == null ? TerminalColors.COLOR_SCHEME.mDefaultColors : s.getEmulator().mColors.mCurrentColors;
            int background = palette[TextStyle.COLOR_INDEX_BACKGROUND];
            if (!(terminal.getBackground() instanceof ColorDrawable) || ((ColorDrawable)terminal.getBackground()).getColor() != background)
                terminal.setBackgroundColor(background);
            terminal.onScreenUpdated();
            if ("diagnostics".equals(mode) && !s.isRunning() && s.getEmulator() != null)
                terminal.setContentDescription(s.getEmulator().getScreen().getTranscriptText());
        }
        if (resumed && claudeBrowser && service.pendingClaudeBrowser.remove(selected)) {
            openBrowser(service.claudeLoginPages.get(selected).toString());
        } else if (resumed && waiting && service.openAuthorizationPage) {
            service.openAuthorizationPage = false;
            openBrowser(service.authorizationPage.toString());
        }
    }
    private void openBrowser() {
        java.net.URI page = service.claudeLoginPages.get(selected);
        if (page == null && section == AgentSection.CODEX && !"github".equals(service.modes.get(selected))) page = service.authorizationPage;
        openBrowser(page == null ? "https://github.com/login/device" : page.toString());
    }
    private void openBrowser(String url) {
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
        if (section == null) return;
        List<String> names = new ArrayList<>();
        names.add("Back to menu");
        boolean ready = service != null && service.ready;
        if (ready) Collections.addAll(names,"Buka " + section.title,section.folderAction,"Clone repo","Login GitHub","Periksa CLI","Latar terminal");
        String mode = ready ? service.modes.get(selected) : null;
        final File activeFolder = isAgent(mode) ? service.folders.get(selected) : null;
        if (activeFolder != null) {
            names.add(2,"Git · Changes & History");
            names.add(3,"Sesi baru di folder ini");
        }
        List<Integer> ids = ready ? service.sessionIds(section) : Collections.emptyList();
        if (!ids.isEmpty()) names.add("Hapus sesi");
        if (ready && section == AgentSection.CODEX && service.login != null) names.add("Batalkan login");
        int firstSession = names.size();
        for (int id : ids) names.add(service.label(id));
        AlertDialog sheet = new AlertDialog.Builder(this).setTitle("Sesi · " + section.title).setItems(names.toArray(new String[0]), (dialog, which) -> {
            if (which >= firstSession) {
                select(ids.get(which - firstSession));
                return;
            }
            switch (names.get(which)) {
                case "Git · Changes & History":
                    startActivity(new Intent(this,GitActivity.class).putExtra(GitActivity.FOLDER,activeFolder.getPath()));
                    break;
                case "Back to menu": enterSection(null); break;
                case "Open Codex Folder":
                case "Open Claude Folder": openDataFolder(); break;
                case "Buka Codex": chooseWorkspace("agent"); break;
                case "Buka Claude Code": chooseWorkspace("claude"); break;
                case "Sesi baru di folder ini": start(mode, activeFolder); break;
                case "Latar terminal": choosePalette(); break;
                case "Clone repo": pickPhoneFolder(true, section.mode); break;
                case "Login GitHub": start("github", service.runtime.projects); break;
                case "Periksa CLI": start("diagnostics", service.runtime.projects); break;
                case "Hapus sesi": chooseSessionToRemove(ids); break;
                case "Batalkan login": service.cancelLogin("Login dibatalkan."); break;
            }
        }).show();
        ChatStyle s = new ChatStyle(this);
        Window window = sheet.getWindow();
        if (window != null) {
            window.setGravity(Gravity.BOTTOM);
            window.setBackgroundDrawable(new android.graphics.drawable.InsetDrawable(
                s.shape(s.surface,22,s.border),s.dp(8),s.dp(8),s.dp(8),s.dp(8)));
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        sheet.getListView().setDivider(null);
    }
    private void choosePalette() {
        TerminalPalette[] palettes = TerminalPalette.values();
        String[] labels = new String[palettes.length];
        for (int i=0; i<palettes.length; i++) labels[i] = palettes[i].label;
        new AlertDialog.Builder(this).setTitle("Latar terminal")
            .setSingleChoiceItems(labels, TerminalPalette.saved(this).ordinal(), (dialog, index) -> {
                service.setPalette(palettes[index]);
                dialog.dismiss();
                render();
            }).setNegativeButton("Batal",null).show();
    }
    private void chooseSessionToRemove(List<Integer> ids) {
        String[] labels = new String[ids.size()];
        for (int i = 0; i < ids.size(); i++) labels[i] = service.label(ids.get(i));
        new AlertDialog.Builder(this).setTitle("Pilih sesi yang ingin dihapus").setItems(labels, (dialog, index) -> {
            int id = ids.get(index);
            new AlertDialog.Builder(this).setTitle("Hapus sesi " + labels[index] + "?")
                .setMessage("Sesi ini akan ditutup. Pekerjaan yang masih berjalan dapat terputus. File repo tetap tersimpan.")
                .setNegativeButton("Batal", null)
                .setPositiveButton("Hapus sesi", (confirm, button) -> {
                    service.removeSession(id);
                    if (selected == id) {
                        List<Integer> remaining = service.sessionIds(section);
                        if (remaining.isEmpty()) enterSection(section);
                        else select(remaining.get(remaining.size() - 1));
                    }
                }).show();
        }).show();
    }
    private static boolean isAgent(String mode) { return "agent".equals(mode) || "claude".equals(mode); }
    private void pickPhoneFolder(boolean clone, String mode) {
        Intent picker = new Intent(this, PhoneFolderActivity.class).putExtra(PhoneFolderActivity.CLONE, clone);
        startActivityForResult(picker, "claude".equals(mode) ? PICK_CLAUDE_FOLDER : PICK_PHONE_FOLDER);
    }
    private void chooseWorkspace(String mode) {
        new AlertDialog.Builder(this).setTitle("claude".equals(mode) ? "Buka Claude Code di folder" : "Buka Codex di folder")
            .setItems(new String[]{"Folder HP", "Folder aplikasi (~/projects)"}, (dialog, index) -> {
                if (index == 0) pickPhoneFolder(false, mode);
                else chooseDirectory(service.runtime.projects, mode);
            }).show();
    }
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if(request==IMPORT_SESSION && result==RESULT_OK && data!=null) {
            pendingTransfer=data.getData();
            render();
        }
        if ((request == PICK_PHONE_FOLDER || request == PICK_CLAUDE_FOLDER) && result == RESULT_OK && data != null) {
            pendingAgentMode = request == PICK_CLAUDE_FOLDER ? "claude" : "agent";
            pendingPhoneFolder = data.getStringExtra(PhoneFolderActivity.FOLDER);
            pendingCloneRepo = data.getStringExtra(PhoneFolderActivity.REPO);
            render();
        }
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("pendingPhoneFolder", pendingPhoneFolder);
        state.putString("pendingCloneRepo", pendingCloneRepo);
        state.putString("pendingAgentMode", pendingAgentMode);
        state.putParcelable("pendingTransfer",pendingTransfer);
        state.putString("section", section == null ? null : section.mode);
        state.putInt("selected", selected);
    }
    private void chooseDirectory(File base, String mode) {
        File[] folders = base.listFiles(f -> f.isDirectory() && !f.getName().startsWith(".")
            && !java.nio.file.Files.isSymbolicLink(f.toPath()));
        if (folders == null || folders.length == 0) { start(mode, base); return; }
        Arrays.sort(folders, Comparator.comparing(File::getName));
        List<String> choices = new ArrayList<>();
        choices.add("Gunakan folder ini");
        for (File f : folders) choices.add(f.getName());
        new AlertDialog.Builder(this).setTitle(base.getName()).setItems(choices.toArray(new String[0]), (d, n) -> {
            if (n == 0) start(mode, base); else chooseDirectory(folders[n - 1], mode);
        }).show();
    }
    private void start(String mode, File dir) {
        if ("claude".equals(mode) && service.claudeError != null) {
            new AlertDialog.Builder(this).setTitle("Claude Code").setMessage(service.claudeError)
                .setPositiveButton("Tutup",null).show();
            return;
        }
        if ("agent".equals(mode)) {
            service.signIn(dir);
        } else {
            select(service.open(mode, dir, "", section));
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
        main.removeCallbacks(redraw);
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
