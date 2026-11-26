package dev.workeverywhere;

import android.app.*;
import android.content.ComponentName;
import android.view.*;
import android.widget.TextView;
import android.widget.ListView;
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
    @Test public void typingSlashFiltersCommandsAndPickingASkillReplacesOnlyItsToken() throws Exception {
        Application app=RuntimeEnvironment.getApplication();
        Shadows.shadowOf(app).declareComponentUnbindable(new ComponentName(app,SessionService.class));
        try (ActivityController<ConsoleActivity> controller=Robolectric.buildActivity(ConsoleActivity.class).setup()) {
            ChatPane pane=controller.get().chatPane;
            List<JSONObject> sent=new ArrayList<>();
            CodexChat chat=new CodexChat(new File("/projects/alpha"),sent::add,() -> {});
            chat.threadId="thread";
            pane.show(chat,true,null);
            find(pane,"Tampilkan perintah chat").performClick();
            assertEquals("/",pane.input.getText().toString());
            ListView list=(ListView)find(pane,"Saran untuk pesan");
            assertEquals(ChatCompletions.COMMANDS.size(),list.getCount());
            pane.input.append("st");
            pane.input.setSelection(pane.input.length());
            assertEquals(1,list.getCount());
            list.performItemClick(null,0,0);
            assertEquals("/status ",pane.input.getText().toString());
            assertTrue(sent.isEmpty());
            find(pane,"Kirim pesan").performClick();
            assertTrue(sent.isEmpty());
            assertEquals("/status ",chat.messages.get(0).text);

            pane.input.setText("Pakai $des untuk repo ini");
            pane.input.setSelection("Pakai $des".length());
            assertEquals("skills/list",sent.get(0).getString("method"));
            chat.accept(obj("id",1,"result",obj("data",new org.json.JSONArray().put(
                obj("cwd","/projects/alpha","skills",new org.json.JSONArray().put(
                    obj("name","design","enabled",true,"path","/repo/design/SKILL.md","description","Review desain")))))));
            pane.show(chat,true,null);
            assertEquals(1,list.getCount());
            list.performItemClick(null,0,0);
            assertEquals("Pakai $design untuk repo ini",pane.input.getText().toString());
            assertEquals("Pakai $design ".length(),pane.input.getSelectionStart());
            pane.input.setText("Pakai ini");
            pane.input.setSelection(6);
            find(pane,"Sisipkan skill").performClick();
            list.performItemClick(null,0,0);
            assertEquals("Pakai $design ini",pane.input.getText().toString());
            pane.input.setText("Pakai $des.");
            pane.input.setSelection(10);
            list.performItemClick(null,0,0);
            assertEquals("Pakai $design.",pane.input.getText().toString());
            find(pane,"Kirim pesan").performClick();
            assertEquals("turn/start",sent.get(1).getString("method"));
            assertEquals("design",sent.get(1).getJSONObject("params").getJSONArray("input").getJSONObject(1).getString("name"));
        }
    }
    @Test public void ordinarySlashesAndDollarsDoNotOpenTheCommandMenu() {
        assertNull(ChatCompletions.at("/sdcard/Documents",8));
        assertNull(ChatCompletions.at("lihat https://contoh.test",14));
        assertNull(ChatCompletions.at("harga Rp$50",9));
        assertNull(ChatCompletions.at("contoh ${HOME}",10));
        assertEquals(ChatCompletions.Kind.SKILL, ChatCompletions.at("gunakan\n$grill",14).kind);
    }
}
