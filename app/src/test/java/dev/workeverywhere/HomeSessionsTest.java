package dev.workeverywhere;

import android.app.Application;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Intent;
import android.database.sqlite.SQLiteDatabase;
import android.os.Looper;
import android.os.PowerManager;
import android.widget.ListView;
import com.termux.terminal.TerminalSession;
import com.termux.terminal.TerminalSessionClient;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.util.ReflectionHelpers;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, manifest = Config.NONE)
public class HomeSessionsTest {
    private static final String FIRST = "01912345-6789-7abc-8def-123456789abc";
    private static final String SECOND = "01912346-7654-7abc-8def-456789abcdef";

    private SessionService prepare(ConsoleActivity activity) {
        SessionService service = Robolectric.buildService(SessionService.class).get();
        service.ready = true;
        service.runtime = new RuntimeFiles(activity);
        service.wake = activity.getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "test:home");
        activity.service = service;
        return service;
    }

    private void terminal(SessionService service, int slot, AgentSection agent) {
        TerminalSessionClient callbacks = ReflectionHelpers.createNullProxy(TerminalSessionClient.class);
        service.sessions.put(slot, new TerminalSession("bash", "/", new String[0], new String[0], 80, callbacks));
        service.owners.put(slot, agent);
        service.modes.put(slot, agent.mode);
        service.folders.put(slot, new File(service.runtime.projects, "shared-workspace"));
    }

    @Test public void parallelApprovalLeavesContinueAloneAndNotificationTargetsTheRequester() {
        Application app = RuntimeEnvironment.getApplication();
        shadowOf(app).declareComponentUnbindable(new ComponentName(app, SessionService.class));
        try (ActivityController<ConsoleActivity> controller = Robolectric.buildActivity(ConsoleActivity.class).setup()) {
            ConsoleActivity activity = controller.get();
            SessionService service = prepare(activity);
            terminal(service, 12, AgentSection.CODEX);
            terminal(service, 13, AgentSection.CLAUDE);
            activity.onNewIntent(new Intent().putExtra(SessionService.SESSION, 12));
            service.identify(12, FIRST);
            service.renameSession(12, "Checkout");
            service.repositoryLabel(12, "shop · feat/pay");
            service.taskEvent(13, "approval");
            service.taskEvent(13, "approval");
            service.identify(13, SECOND);
            assertEquals(12, activity.selected);
            assertEquals(1, service.attention.size());
            assertEquals(FIRST, service.recentSession().thread);
            NotificationManager manager = app.getSystemService(NotificationManager.class);
            Intent notification = shadowOf(shadowOf(manager).getNotification(13).contentIntent).getSavedIntent();
            assertEquals(13, notification.getIntExtra(SessionService.SESSION, 0));

            activity.onNewIntent(new Intent(Intent.ACTION_MAIN));
            String summary = activity.mainMenu.continueSlot.getChildAt(0).getContentDescription().toString();
            assertTrue(summary.contains("Codex · shop · feat/pay"));
            assertTrue(summary.contains("Checkout"));
            assertTrue(activity.mainMenu.attentionSlot.isShown());
            activity.mainMenu.continueSlot.getChildAt(0).performClick();
            assertEquals(12, activity.selected);

            service.taskEvent(12, "question");
            activity.onNewIntent(new Intent(Intent.ACTION_MAIN));
            activity.mainMenu.attentionSlot.getChildAt(0).performClick();
            ListView waiting = ShadowAlertDialog.getLatestAlertDialog().getListView();
            assertEquals(2, waiting.getCount());
            assertTrue(waiting.getItemAtPosition(0).toString().contains("#13"));
            waiting.performItemClick(null, 0, waiting.getItemIdAtPosition(0));
            assertEquals(13, activity.selected);
            assertTrue(service.attention.containsKey(13));
            service.submitted(13);
            service.taskEvent(12, "done");
            activity.onNewIntent(new Intent(Intent.ACTION_MAIN));
            assertFalse(activity.mainMenu.attentionSlot.isShown());
            assertEquals(13, service.recentSession().slot);
            service.removeSession(13);
            activity.onResume();
            assertFalse(activity.mainMenu.continueSlot.isShown());
        }
    }

    @Test public void newConversationInTheSameTerminalSurvivesReloadAndNeverPicksAnAmbiguousPrefix() throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        shadowOf(app).declareComponentUnbindable(new ComponentName(app, SessionService.class));
        try (ActivityController<ConsoleActivity> controller = Robolectric.buildActivity(ConsoleActivity.class).setup()) {
            SessionService service = prepare(controller.get());
            terminal(service, 12, AgentSection.CODEX);
            service.rememberSelection(12);
            service.identify(12, FIRST);
            String prefix = SECOND.substring(0, 29);
            service.identify(12, RecentSession.codexTitle(prefix + "..."));
            RecentSession saved = RecentSession.load(app.getSharedPreferences("recent-session", 0));
            assertEquals(prefix, saved.thread);
            assertEquals("", RecentSession.codexTitle("ordinary terminal title"));
            Path dir = service.runtime.home.toPath().resolve(".codex/sessions/2026/11/27");
            Files.createDirectories(dir);
            Files.createFile(dir.resolve("rollout-first-" + FIRST + ".jsonl"));
            Files.createFile(dir.resolve("rollout-second-" + SECOND + ".jsonl"));
            assertEquals(SECOND, saved.resolve(service.runtime.home).thread);
            Files.createFile(dir.resolve("rollout-collision-" + prefix + "0000000.jsonl"));
            assertNull(saved.resolve(service.runtime.home));
        }
    }

    public static class ResumeService extends SessionService {
        String id;
        File cwd;
        @Override void signIn(File folder, String thread) { cwd = folder; id = thread; }
        @Override int open(String mode, File folder, String thread, AgentSection owner) {
            cwd = folder; id = thread; folders.put(20, folder); owners.put(20, owner); modes.put(20, mode); return 20;
        }
    }

    @Test public void closedTerminalLaunchesTheExactAgentThreadAndOriginalDirectory() throws Exception {
        Application app = RuntimeEnvironment.getApplication();
        shadowOf(app).declareComponentUnbindable(new ComponentName(app, SessionService.class));
        for (AgentSection agent : AgentSection.values()) {
            try (ActivityController<ConsoleActivity> controller = Robolectric.buildActivity(ConsoleActivity.class).setup()) {
                ConsoleActivity activity = controller.get();
                ResumeService service = Robolectric.buildService(ResumeService.class).get();
                service.runtime = new RuntimeFiles(activity);
                service.ready = true;
                File folder = new File(service.runtime.projects, "imported-project");
                Files.createDirectories(folder.toPath());
                String thread = agent == AgentSection.CLAUDE ? FIRST : SECOND;
                if (agent == AgentSection.CLAUDE) {
                    Path group = service.runtime.home.toPath().resolve(".claude/projects/" + folder.getPath().replaceAll("[^a-zA-Z0-9]", "-"));
                    Files.createDirectories(group);
                    Files.createFile(group.resolve(thread + ".jsonl"));
                } else {
                    File codex = new File(service.runtime.home, ".codex");
                    Files.createDirectories(codex.toPath());
                    try (SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(new File(codex, "state_5.sqlite"), null)) {
                        db.execSQL("CREATE TABLE threads(id TEXT PRIMARY KEY, cwd TEXT, archived INTEGER)");
                        db.execSQL("INSERT INTO threads VALUES(?,?,0)", new Object[]{thread, folder.getPath()});
                    }
                }
                File launchFolder = agent == AgentSection.CODEX ? new File(service.runtime.projects, "before-worktree-switch") : folder;
                RecentSession saved = new RecentSession(14, agent, launchFolder, thread, "Laptop work", "repo · main");
                saved.save(app.getSharedPreferences("recent-session", 0));
                ReflectionHelpers.setField(service, "recent", RecentSession.load(app.getSharedPreferences("recent-session", 0)));
                activity.service = service;
                activity.onResume();
                activity.mainMenu.continueSlot.getChildAt(0).performClick();
                for (int i = 0; i < 200 && service.id == null; i++) {
                    Thread.sleep(10);
                    shadowOf(Looper.getMainLooper()).idle();
                }
                assertEquals(thread, service.id);
                assertEquals(folder, service.cwd);
                assertEquals(agent, activity.section);
            }
        }
    }
}
