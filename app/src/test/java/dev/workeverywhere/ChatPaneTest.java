package dev.workeverywhere;

import android.app.*;
import android.content.ComponentName;
import android.view.*;
import android.widget.TextView;
import java.io.File;
import java.util.*;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.robolectric.android.controller.ActivityController;
import static dev.workeverywhere.CodexChat.obj;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(sdk=33,manifest=Config.NONE)
public class ChatPaneTest {
    private static View find(View v,String label) {
        if (label.contentEquals(v.getContentDescription()==null?"":v.getContentDescription())) return v;
        if (v instanceof TextView && label.contentEquals(((TextView)v).getText())) return v;
        if (v instanceof ViewGroup) {
            ViewGroup group=(ViewGroup)v;
            for (int i=0;i<group.getChildCount();i++) {
                View result=find(group.getChildAt(i),label);
                if (result!=null) return result;
            }
        }
        return null;
    }
    @Test public void composerSendsAndKeepsDraftsSeparateWhileNavigating() throws Exception {
        Application app=RuntimeEnvironment.getApplication();
        Shadows.shadowOf(app).declareComponentUnbindable(new ComponentName(app,SessionService.class));
        try (ActivityController<ConsoleActivity> controller=Robolectric.buildActivity(ConsoleActivity.class).setup()) {
            ConsoleActivity activity=controller.get();
            ChatPane pane=activity.chatPane;
            assertNotNull(find(pane,"Buka folder"));
            List<JSONObject> sent = new ArrayList<>();
            CodexChat chat=new CodexChat(new File("/my/repo"),sent::add,() -> {});
            chat.threadId="thread";
            pane.show(chat,true,null);
            pane.input.setText("Cek branch yang aktif");
            find(pane,"Kirim pesan").performClick();
            assertEquals("turn/start",sent.get(0).getString("method"));
            assertEquals("",pane.input.getText().toString());
            chat.accept(obj("method","item/completed","params",obj("threadId","thread","item",
                obj("id","a","type","agentMessage","text","Branch **main**."))));
            pane.show(chat,true,null);
            assertNotNull(find(pane,"Branch main."));
            pane.input.setText("Draf sesi pertama");
            CodexChat second=new CodexChat(new File("/my/repo"),sent::add,() -> {});
            pane.show(second,true,null);
            assertEquals("",pane.input.getText().toString());
            assertNull(find(pane,"Branch main."));
            pane.show(chat,true,null);
            assertEquals("Draf sesi pertama",pane.input.getText().toString());
            assertNotNull(find(pane,"Branch main."));
        }
    }
}
