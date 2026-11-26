package dev.workeverywhere;

import android.app.Application;
import android.content.ComponentName;
import android.view.inputmethod.EditorInfo;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.annotation.Config;
import org.robolectric.android.controller.ActivityController;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 33, manifest = Config.NONE)
public class TerminalKeyboardTest {
    @Test public void terminalAcceptsFocusInTouchModeAndProvidesAKeyboardConnection() {
        Application app = RuntimeEnvironment.getApplication();
        Shadows.shadowOf(app).declareComponentUnbindable(new ComponentName(app, SessionService.class));
        try (ActivityController<ConsoleActivity> controller = Robolectric.buildActivity(ConsoleActivity.class).setup()) {
            ConsoleActivity activity = controller.get();
            assertTrue("Terminal must receive focus with the touchscreen", activity.terminal.isFocusableInTouchMode());
            assertTrue(activity.terminal.requestFocus());
            assertSame(activity.terminal, activity.terminal.getRootView().findFocus());
            assertNotNull(activity.terminal.onCreateInputConnection(new EditorInfo()));
        }
    }
}
