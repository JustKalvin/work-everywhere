package dev.workeverywhere;

import android.app.*;
import android.content.*;
import android.os.*;
import android.os.storage.*;
import android.view.ViewGroup;
import android.widget.*;
import com.termux.terminal.TerminalSession;
import java.io.File;
import java.nio.file.Files;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.shadows.*;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, manifest = Config.NONE)
public class WorkspaceFlowTest {
    @Implements(Environment.class)
    public static class SharedStorage extends ShadowEnvironment {
        @Implementation public static boolean isExternalStorageManager() { return true; }
    }

    @Test @Config(shadows = SharedStorage.class)
    public void cloneUsesSelectedDirectoryAndDoesNotOverlayExistingRepo() throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        File volume = Files.createTempDirectory("phone-volume").toFile();
        File projects = new File(volume, "My Projects");
        assertTrue(new File(projects, "existing").mkdirs());
        StorageVolume mounted = new StorageVolumeBuilder("primary", volume, "Test volume",
            android.os.Process.myUserHandle(), Environment.MEDIA_MOUNTED).setIsPrimary(true).build();
        shadowOf(app.getSystemService(StorageManager.class)).addStorageVolume(mounted);
        Intent clone = new Intent(app, PhoneFolderActivity.class).putExtra(PhoneFolderActivity.CLONE, true);
        try (ActivityController<PhoneFolderActivity> controller = Robolectric.buildActivity(PhoneFolderActivity.class, clone).setup()) {
            PhoneFolderActivity activity = controller.get();
            ViewGroup content = activity.findViewById(android.R.id.content);
            LinearLayout screen = (LinearLayout) content.getChildAt(0);
            EditText repo = (EditText) screen.getChildAt(0);
            ListView list = (ListView) screen.getChildAt(2);
            Button use = (Button) screen.getChildAt(3);
            clickEntry(list, "Internal storage");
            clickEntry(list, "My Projects");
            waitForEntry(list, "existing");
            repo.setText("someone/existing");
            use.performClick();
            assertFalse(activity.isFinishing());
            repo.setText("https://github.com/someone/new-repo.git");
            use.performClick();
            Intent result = shadowOf(activity).getResultIntent();
            assertEquals(Activity.RESULT_OK, shadowOf(activity).getResultCode());
            assertEquals(projects.getPath(), result.getStringExtra(PhoneFolderActivity.FOLDER));
            assertEquals("someone/new-repo", result.getStringExtra(PhoneFolderActivity.REPO));
        }
    }

    private static int waitForEntry(ListView list, String name) throws InterruptedException {
        for (int attempts = 0; attempts < 200; attempts++) {
            shadowOf(Looper.getMainLooper()).idle();
            for (int i = 0; i < list.getCount(); i++)
                if (name.equals(list.getItemAtPosition(i))) return i;
            Thread.sleep(10);
        }
        throw new AssertionError("Folder picker did not display " + name);
    }

    private static void clickEntry(ListView list, String name) throws InterruptedException {
        int index = waitForEntry(list, name);
        list.performItemClick(null, index, list.getItemIdAtPosition(index));
    }

    @Test public void repositoryNamesCannotEscapeTheSelectedFolder() {
        assertEquals("octocat/.github", PhoneFolderActivity.repositoryName("octocat/.github"));
        for (String name : new String[]{"someone/..", "someone/.", "../project", "someone/a/b", "file:///a", "-flag"})
            assertNull(name, PhoneFolderActivity.repositoryName(name));
    }

    public static class RecordingService extends SessionService {
        final java.util.List<File> requested = new java.util.ArrayList<>();
        @Override void signIn(File folder) { requested.add(folder); }
        @Override int open(String mode, File folder, String repo, AgentSection owner) {
            int id = folders.size() + 2;
            folders.put(id, folder);
            modes.put(id, mode);
            owners.put(id, owner);
            return id;
        }
    }

    @Test @Config(qualifiers = "w600dp-h800dp-mdpi")
    public void largeTextUsesFullWidthAgentCardsAndKeepsToolsReachable() {
        Application app = RuntimeEnvironment.getApplication();
        android.content.res.Configuration config = new android.content.res.Configuration(app.getResources().getConfiguration());
        config.fontScale = 1.8f;
        ChatStyle style = new ChatStyle(app.createConfigurationContext(config));
        MainMenu home = new MainMenu(style, agent -> {}, v -> {}, v -> {}, v -> {});
        int width = android.view.View.MeasureSpec.makeMeasureSpec(style.dp(600), android.view.View.MeasureSpec.EXACTLY);
        home.measure(width, android.view.View.MeasureSpec.UNSPECIFIED);
        home.layout(0, 0, home.getMeasuredWidth(), home.getMeasuredHeight());
        assertEquals(LinearLayout.VERTICAL, home.agents.getOrientation());
        for (int i = 0; i < home.agents.getChildCount(); i++) {
            android.view.View card = home.agents.getChildAt(i);
            assertEquals(home.agents.getWidth(), card.getWidth());
            assertTrue(card.getHeight() >= style.dp(48));
            assertTrue(card.isFocusable());
        }
        assertTrue(home.github.getHeight() >= style.dp(48));
        assertTrue(home.cleaner.getHeight() >= style.dp(48));
    }

    @Test public void pickerScopesUtilitiesFoldersAndSessionsAndBackKeepsThemAvailable() throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        shadowOf(app).declareComponentUnbindable(new ComponentName(app, SessionService.class));
        try (ActivityController<ConsoleActivity> controller = Robolectric.buildActivity(ConsoleActivity.class).setup()) {
            ConsoleActivity activity = controller.get();
            assertTrue(activity.mainMenu.agents.isShown());
            assertFalse(activity.menu.isShown());
            assertFalse(activity.mainMenu.cleaner.isEnabled());
            RecordingService service = Robolectric.buildService(RecordingService.class).get();
            service.runtime = new RuntimeFiles(activity);
            service.ready = true;
            activity.service = service;
            int codex = service.open("agent",service.runtime.projects,"",AgentSection.CODEX);
            int claude = service.open("claude",service.runtime.projects,"",AgentSection.CLAUDE);
            activity.onResume();
            assertTrue(activity.mainMenu.cleaner.isEnabled());
            activity.mainMenu.cleaner.performClick();
            assertEquals(CleanerActivity.class.getName(), shadowOf(activity).getNextStartedActivity().getComponent().getClassName());
            assertTrue(activity.mainMenu.github.isShown());
            activity.mainMenu.github.performClick();
            int github = activity.selected;
            assertEquals("github",service.modes.get(github));
            assertNull(activity.section);
            activity.menu.performClick();
            assertTrue(activity.mainMenu.agents.isShown());
            for (AgentSection agent : AgentSection.values()) {
                android.view.View card = activity.mainMenu.agents.getChildAt(agent.ordinal());
                assertEquals(agent.title,card.getContentDescription());
                card.performClick();
                assertFalse(activity.mainMenu.github.isShown());
                assertEquals(agent.folderAction,activity.dataFolder.getText());
                activity.dataFolder.performClick();
                Intent data = shadowOf(activity).getNextStartedActivity();
                assertEquals(AgentFolderActivity.class.getName(),data.getComponent().getClassName());
                assertEquals(agent.mode,data.getStringExtra(AgentFolderActivity.AGENT));
                activity.menu.performClick();
                ListView menu = ShadowAlertDialog.getLatestAlertDialog().getListView();
                int own = agent == AgentSection.CODEX ? codex : claude;
                assertEquals(4,menu.getCount());
                assertEquals("Delete session",menu.getItemAtPosition(2));
                assertEquals("Sessions",menu.getItemAtPosition(3));
                clickEntry(menu,"Sessions");
                ListView sessions = ShadowAlertDialog.getLatestAlertDialog().getListView();
                assertEquals(1,sessions.getCount());
                clickEntry(sessions,service.label(own));
                assertEquals(own,activity.selected);
                activity.menu.performClick();
                menu = ShadowAlertDialog.getLatestAlertDialog().getListView();
                assertEquals(5,menu.getCount());
                assertEquals("Git · Changes & History",menu.getItemAtPosition(1));
                clickEntry(menu, "Main menu");
                assertTrue(activity.mainMenu.agents.isShown());
                assertEquals(3,service.folders.size());
            }
            activity.onNewIntent(new Intent().putExtra(SessionService.SESSION,claude));
            assertEquals(AgentSection.CLAUDE,activity.section);
            assertEquals(claude,activity.selected);
            service.sessionAfterLogin = codex;
            activity.onResume();
            assertEquals(claude,activity.selected);
        }
    }

    @Test public void agentFolderButtonsBrowseTheRealPrivateTreesAndPreviewText() throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        RuntimeFiles runtime = new RuntimeFiles(app);
        for (AgentSection agent : AgentSection.values()) {
            String fileName = agent.title + ".txt";
            File config = new File(runtime.home, agent.folder);
            File sessions = new File(config, "sessions");
            Files.createDirectories(sessions.toPath());
            Files.write(new File(sessions,fileName).toPath(), "Percakapan tersimpan".getBytes("UTF-8"));
            Intent intent = new Intent(app,AgentFolderActivity.class).putExtra(AgentFolderActivity.AGENT,agent.mode);
            try (ActivityController<AgentFolderActivity> controller = Robolectric.buildActivity(AgentFolderActivity.class,intent).setup()) {
                AgentFolderActivity activity = controller.get();
                ViewGroup content = activity.findViewById(android.R.id.content);
                LinearLayout screen = (LinearLayout)content.getChildAt(0);
                ListView files = (ListView)screen.getChildAt(3);
                clickEntry(files,"sessions/");
                clickEntry(files,fileName);
                ScrollView document = (ScrollView)screen.getChildAt(4);
                for (int i=0; i<200 && !document.isShown(); i++) {
                    shadowOf(Looper.getMainLooper()).idle();
                    Thread.sleep(10);
                }
                assertEquals("Percakapan tersimpan",((TextView)document.getChildAt(0)).getText().toString());
                activity.onBackPressed();
                waitForEntry(files,fileName);
                activity.onBackPressed();
                waitForEntry(files,"sessions/");
                assertEquals("~/" + agent.folder,((TextView)screen.getChildAt(1)).getText().toString());
            }
        }
    }

    @Test public void claudeWorkspaceOpensWithoutCodexLogin() throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        shadowOf(app).declareComponentUnbindable(new ComponentName(app, SessionService.class));
        try (ActivityController<ConsoleActivity> controller = Robolectric.buildActivity(ConsoleActivity.class).setup()) {
            ConsoleActivity activity = controller.get();
            RecordingService service = Robolectric.buildService(RecordingService.class).get();
            service.runtime = new RuntimeFiles(activity);
            service.ready = true;
            activity.service = service;
            activity.mainMenu.agents.getChildAt(AgentSection.CLAUDE.ordinal()).performClick();
            activity.openFolder.performClick();
            clickEntry(ShadowAlertDialog.getLatestAlertDialog().getListView(), "Device folder");
            int request = shadowOf(activity).getNextStartedActivityForResult().requestCode;
            File folder = Files.createTempDirectory("claude-project").toFile();
            activity.onActivityResult(request, Activity.RESULT_OK, new Intent().putExtra(PhoneFolderActivity.FOLDER, folder.getPath()));
            assertEquals(1, service.folders.size());
            assertTrue(service.requested.isEmpty());
            for (int id : service.folders.keySet()) {
                assertEquals(folder, service.folders.get(id));
                assertEquals("claude", service.modes.get(id));
            }
        }
    }

    @Test public void claudeBrowserHandoffRequiresAnOfficialHttpsOrigin() {
        assertTrue(SessionService.isClaudeAuthorization(java.net.URI.create("https://claude.com/oauth/authorize")));
        for (String url : new String[]{"http://claude.com/", "https://claude.ai.evil.test/", "https://user@claude.ai/", "https://claude.ai:1234/"})
            assertFalse(SessionService.isClaudeAuthorization(java.net.URI.create(url)));
    }

    @Test public void claudeLoginAndWakeLockFollowTheOriginatingSession() throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        SessionService service = Robolectric.buildService(SessionService.class).get();
        service.wake = app.getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "test:claude");
        File events = Files.createTempDirectory("claude-events").toFile();
        service.sessions.put(2, new TerminalSession("bash", "/", new String[0], new String[0], 80, null));
        service.modes.put(2, "claude");
        File login = new File(events, "2.login");
        Files.write(login.toPath(), "https://claude.com/cai/oauth/authorize?state=test".getBytes("UTF-8"));
        service.handleEvent(events, "2.login");
        assertEquals("claude.com", service.claudeLoginPages.get(2).getHost());
        assertTrue(service.pendingClaudeBrowser.contains(2));
        assertEquals(0L, login.length());
        for (String event : new String[]{"working", "approval", "done"}) {
            Files.write(new File(events, "2").toPath(), event.getBytes("UTF-8"));
            service.handleEvent(events, "2");
            assertEquals(!"done".equals(event), service.wake.isHeld());
        }
        assertTrue(service.claudeLoginPages.isEmpty());
    }

    @Test public void emptySessionsAndWorkspacePickerAreAvailableBeforeCodexLogin() throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        shadowOf(app).declareComponentUnbindable(new ComponentName(app, SessionService.class));
        try (ActivityController<ConsoleActivity> controller = Robolectric.buildActivity(ConsoleActivity.class).setup()) {
            ConsoleActivity activity = controller.get();
            RecordingService service = Robolectric.buildService(RecordingService.class).get();
            service.ready = true;
            activity.service = service;
            activity.mainMenu.agents.getChildAt(AgentSection.CODEX.ordinal()).performClick();
            activity.menu.performClick();
            ListView menu = ShadowAlertDialog.getLatestAlertDialog().getListView();
            assertEquals(3, menu.getCount());
            clickEntry(menu, "Sessions");
            AlertDialog empty = ShadowAlertDialog.getLatestAlertDialog();
            assertEquals("No sessions yet.", shadowOf(empty).getMessage());
            empty.dismiss();
            activity.openFolder.performClick();
            clickEntry(ShadowAlertDialog.getLatestAlertDialog().getListView(), "Device folder");
            ShadowActivity.IntentForResult picker = shadowOf(activity).getNextStartedActivityForResult();
            File folder = Files.createTempDirectory("phone-repo").toFile();
            activity.onActivityResult(picker.requestCode, Activity.RESULT_OK,
                new Intent().putExtra(PhoneFolderActivity.FOLDER, folder.getPath()));
            assertEquals(java.util.Collections.singletonList(folder), service.requested);
        }
    }

    @Test public void renameUpdatesOnlyTheChosenTerminalInAnAgentsSessionList() throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        shadowOf(app).declareComponentUnbindable(new ComponentName(app, SessionService.class));
        try (ActivityController<ConsoleActivity> controller = Robolectric.buildActivity(ConsoleActivity.class).setup()) {
            ConsoleActivity activity = controller.get();
            RecordingService service = Robolectric.buildService(RecordingService.class).get();
            service.runtime = new RuntimeFiles(activity);
            service.ready = true;
            activity.service = service;
            File folder = service.runtime.projects;
            for (AgentSection agent : AgentSection.values()) {
                int first = service.open(agent.mode, folder, "", agent);
                int second = service.open(agent.mode, folder, "", agent);
                TerminalSession terminal = new TerminalSession("bash", folder.getPath(), new String[0], new String[0], 80, null);
                service.sessions.put(first, terminal);
                activity.mainMenu.agents.getChildAt(agent.ordinal()).performClick();
                activity.menu.performClick();
                clickEntry(ShadowAlertDialog.getLatestAlertDialog().getListView(), "Sessions");
                AlertDialog picker = ShadowAlertDialog.getLatestAlertDialog();
                Button rename = picker.getButton(DialogInterface.BUTTON_NEUTRAL);
                assertEquals("Rename Session", rename.getText().toString());
                rename.performClick();
                shadowOf(Looper.getMainLooper()).idle();
                clickEntry(ShadowAlertDialog.getLatestAlertDialog().getListView(), service.label(first));
                AlertDialog editor = ShadowAlertDialog.getLatestAlertDialog();
                EditText name = editor.findViewById(android.R.id.edit);
                assertEquals(folder.getName(), name.getText().toString());
                name.setText("  ");
                Button save = editor.getButton(DialogInterface.BUTTON_POSITIVE);
                save.performClick();
                assertTrue(editor.isShowing());
                assertNotNull(name.getError());
                name.setText("  Fix sign-in  ");
                save.performClick();
                assertEquals("Fix sign-in", service.sessionName(first));
                assertEquals(folder.getName(), service.sessionName(second));
                assertSame(terminal, service.sessions.get(first));
                picker = ShadowAlertDialog.getLatestAlertDialog();
                assertEquals(2, picker.getListView().getCount());
                clickEntry(picker.getListView(), service.label(first));
                assertEquals(first, activity.selected);
                assertTrue(activity.subtitle.getText().toString().contains("Fix sign-in"));
                activity.onBackPressed();
                activity.onBackPressed();
            }
        }
    }

    @Test public void deleteRequiresConfirmationAndOnlyRemovesTheChosenSession() throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        shadowOf(app).declareComponentUnbindable(new ComponentName(app, SessionService.class));
        try (ActivityController<ConsoleActivity> controller = Robolectric.buildActivity(ConsoleActivity.class).setup()) {
            ConsoleActivity activity = controller.get();
            SessionService service = Robolectric.buildService(SessionService.class).get();
            service.ready = true;
            service.wake = app.getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "test:session");
            File folder = Files.createTempDirectory("shared-workspace").toFile();
            File readme = new File(folder, "README.md");
            assertTrue(readme.createNewFile());
            for (int id : new int[]{7, 8}) {
                service.sessions.put(id, new TerminalSession("bash", folder.getPath(), new String[0], new String[0], 80, null));
                service.folders.put(id, folder);
                service.modes.put(id, "agent");
                service.owners.put(id, AgentSection.CODEX);
            }
            activity.service = service;
            activity.mainMenu.agents.getChildAt(AgentSection.CODEX.ordinal()).performClick();
            activity.selected = 8;
            activity.menu.setEnabled(true);
            for (int choice : new int[]{DialogInterface.BUTTON_NEGATIVE, DialogInterface.BUTTON_POSITIVE}) {
                activity.menu.performClick();
                ListView menu = ShadowAlertDialog.getLatestAlertDialog().getListView();
                assertTrue(menu.getAdapter().getCount() > 0);
                clickEntry(menu, "Delete session");
                clickEntry(ShadowAlertDialog.getLatestAlertDialog().getListView(), service.label(7));
                assertEquals(2, service.sessions.size());
                ShadowAlertDialog.getLatestAlertDialog().getButton(choice).performClick();
                shadowOf(Looper.getMainLooper()).idle();
                if (choice == DialogInterface.BUTTON_NEGATIVE) assertEquals(2, service.sessions.size());
            }
            assertFalse(service.sessions.containsKey(7));
            assertTrue(service.sessions.containsKey(8));
            assertEquals(8, activity.selected);
            assertTrue(readme.isFile());
        }
    }
}
