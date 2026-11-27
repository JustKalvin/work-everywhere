package dev.workeverywhere;

import android.app.Application;
import android.content.ComponentName;
import android.graphics.drawable.ColorDrawable;
import android.view.inputmethod.EditorInfo;
import android.view.View;
import com.termux.terminal.TerminalSession;
import com.termux.terminal.TerminalSessionClient;
import com.termux.terminal.TerminalColors;
import com.termux.terminal.TerminalEmulator;
import com.termux.terminal.TextStyle;
import java.io.File;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.util.ReflectionHelpers;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, manifest = Config.NONE)
public class TerminalKeyboardTest {
    @Test @Config(qualifiers="sw800dp-w800dp-h1280dp-port") public void tabletPortraitOpensTheAgentTransferActions() {
        checkTabletWorkspace();
    }
    @Test @Config(qualifiers="sw800dp-w1280dp-h800dp-land") public void tabletLandscapeOpensTheAgentTransferActions() {
        checkTabletWorkspace();
    }
    private void checkTabletWorkspace() {
        Application app=RuntimeEnvironment.getApplication();
        Shadows.shadowOf(app).declareComponentUnbindable(new ComponentName(app,SessionService.class));
        try(ActivityController<ConsoleActivity> controller=Robolectric.buildActivity(ConsoleActivity.class).setup()) {
            ConsoleActivity activity=controller.get();
            assertEquals(android.widget.LinearLayout.HORIZONTAL, activity.mainMenu.agents.getOrientation());
            SessionService service=Robolectric.buildService(SessionService.class).get();
            service.ready=true; activity.service=service;
            for(AgentSection agent:AgentSection.values()) {
                activity.mainMenu.agents.getChildAt(agent.ordinal()).performClick();
                assertTrue(activity.importSession.isShown());
                assertTrue(activity.workspace.getLayoutParams().width>0);
                activity.importSession.performClick();
                assertEquals(android.content.Intent.ACTION_OPEN_DOCUMENT,
                    Shadows.shadowOf(activity).getNextStartedActivityForResult().intent.getAction());
                activity.onBackPressed();
            }
        }
        terminalAcceptsFocusInTouchModeAndProvidesAKeyboardConnection();
    }
    @Test public void terminalAcceptsFocusInTouchModeAndProvidesAKeyboardConnection() {
        Application app = RuntimeEnvironment.getApplication();
        Shadows.shadowOf(app).declareComponentUnbindable(new ComponentName(app, SessionService.class));
        try (ActivityController<ConsoleActivity> controller = Robolectric.buildActivity(ConsoleActivity.class).setup()) {
            ConsoleActivity activity = controller.get();
            assertEquals(View.GONE, activity.terminal.getVisibility());
            SessionService service = Robolectric.buildService(SessionService.class).get();
            int id = 2;
            service.sessions.put(id, new TerminalSession("bash", "/", new String[0], new String[0], 80, null));
            service.folders.put(id, new File("/"));
            service.modes.put(id, "diagnostics");
            activity.service = service;
            activity.mainMenu.agents.getChildAt(AgentSection.CODEX.ordinal()).performClick();
            activity.selected = id;
            activity.onResume();
            assertEquals(View.VISIBLE, activity.terminal.getVisibility());
            assertEquals(View.GONE, activity.home.getVisibility());
            android.view.ViewGroup shortcuts = (android.view.ViewGroup)activity.keys.getChildAt(0);
            for (int i=0; i<shortcuts.getChildCount(); i++) {
                String key = ((android.widget.Button)shortcuts.getChildAt(i)).getText().toString();
                assertNotEquals("/",key);
                assertNotEquals("$",key);
            }
            assertTrue("Terminal must receive focus with the touchscreen", activity.terminal.isFocusableInTouchMode());
            assertTrue(activity.terminal.requestFocus());
            assertSame(activity.terminal, activity.terminal.getRootView().findFocus());
            assertNotNull(activity.terminal.onCreateInputConnection(new EditorInfo()));
        }
    }
    @Test public void changingTheBackgroundUpdatesOpenTerminalsAndPersistsForNewOnes() {
        Application app = RuntimeEnvironment.getApplication();
        Shadows.shadowOf(app).declareComponentUnbindable(new ComponentName(app, SessionService.class));
        try (ActivityController<ConsoleActivity> controller = Robolectric.buildActivity(ConsoleActivity.class).setup()) {
            ConsoleActivity activity = controller.get();
            SessionService service = Robolectric.buildService(SessionService.class).get();
            service.ready = true;
            service.setPalette(TerminalPalette.FOREST);
            TerminalSessionClient callbacks = ReflectionHelpers.createNullProxy(TerminalSessionClient.class);
            for (int id = 2; id <= 3; id++) {
                TerminalSession session = new TerminalSession("bash", "/", new String[0], new String[0], 80, callbacks);
                TerminalEmulator emulator = new TerminalEmulator(session, 40, 16, 8, 16, 80, null);
                ReflectionHelpers.setField(session, "mEmulator", emulator);
                service.sessions.put(id, session);
                service.folders.put(id, new File("/"));
                service.modes.put(id, "diagnostics");
            }
            activity.service = service;
            activity.mainMenu.agents.getChildAt(AgentSection.CODEX.ordinal()).performClick();
            activity.selected = 2;
            activity.onResume();
            int green = ((ColorDrawable)activity.terminal.getBackground()).getColor();
            activity.menu.performClick();
            android.widget.ListView menu = ShadowAlertDialog.getLatestAlertDialog().getListView();
            int index = 0;
            while (index < menu.getCount() && !"Terminal background".equals(menu.getItemAtPosition(index))) index++;
            assertTrue(index < menu.getCount());
            menu.performItemClick(null, index, menu.getItemIdAtPosition(index));
            android.widget.ListView picker = ShadowAlertDialog.getLatestAlertDialog().getListView();
            int blue = TerminalPalette.MIDNIGHT.ordinal();
            picker.performItemClick(null, blue, picker.getItemIdAtPosition(blue));
            int background = ((ColorDrawable)activity.terminal.getBackground()).getColor();
            assertNotEquals(green, background);
            assertEquals(TerminalPalette.MIDNIGHT, TerminalPalette.saved(app));
            for (TerminalSession session : service.sessions.values())
                assertEquals(background, session.getEmulator().mColors.mCurrentColors[TextStyle.COLOR_INDEX_BACKGROUND]);
            assertEquals(background, new TerminalColors().mCurrentColors[TextStyle.COLOR_INDEX_BACKGROUND]);
        }
    }
}
