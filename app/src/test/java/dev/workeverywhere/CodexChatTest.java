package dev.workeverywhere;

import org.json.*;
import org.junit.Test;
import java.io.File;
import java.util.*;
import static dev.workeverywhere.CodexChat.obj;
import static org.junit.Assert.*;

public class CodexChatTest {
    final List<JSONObject> out = new ArrayList<>();
    final File folder = new File("My Project").getAbsoluteFile();
    final CodexChat chat = new CodexChat(folder,out::add,() -> {});

    private void connect() throws JSONException {
        chat.connected();
        assertEquals("initialize",out.get(0).getString("method"));
        chat.accept(obj("id",1,"result",obj()));
        JSONObject start = out.get(2);
        assertEquals("thread/start",start.getString("method"));
        assertEquals(folder.getPath(),start.getJSONObject("params").getString("cwd"));
        assertEquals("on-request",start.getJSONObject("params").getString("approvalPolicy"));
        chat.accept(obj("id",2,"result",obj("thread",obj("id","thread-A"),"model","local")));
    }
    void begin() throws JSONException {
        connect();
        assertTrue(chat.submit("Cek README"));
        assertFalse(chat.submit("duplikat"));
        assertEquals("Cek README",out.get(3).getJSONObject("params").getJSONArray("input").getJSONObject(0).getString("text"));
        chat.accept(obj("id",3,"result",obj("turn",obj("id","turn-A"))));
    }
    @Test public void streamUsesFinalMarkdownAndNextTurnSharesThread() throws Exception {
        begin();
        JSONObject delta = obj("threadId","thread-A","itemId","answer","delta","Par");
        chat.accept(obj("method","item/agentMessage/delta","params",delta));
        assertEquals("Par",chat.messages.get(1).text);
        chat.accept(obj("method","item/agentMessage/delta","params",delta.put("threadId","other")));
        assertEquals("Par",chat.messages.get(1).text);
        chat.accept(obj("method","item/completed","params",obj("threadId","thread-A","item",
            obj("type","agentMessage","id","answer","text","**Selesai**"))));
        chat.accept(obj("method","turn/completed","params",obj("threadId","thread-A","turn",obj("status","completed"))));
        assertEquals(2,chat.messages.size());
        assertEquals("**Selesai**",chat.messages.get(1).text);
        assertTrue(chat.messages.get(1).complete);
        assertTrue(chat.submit("Lanjut"));
        assertEquals("thread-A",out.get(4).getJSONObject("params").getString("threadId"));
    }
    @Test public void approvalRequiresExplicitDecisionForDisplayedCommand() throws Exception {
        begin();
        int count = out.size();
        chat.accept(obj("id","request-a","method","item/commandExecution/requestApproval","params",
            obj("threadId","thread-A","turnId","turn-A","command","git status","reason","Cek branch")));
        assertEquals(count,out.size());
        CodexChat.Approval approval = chat.approvals.get("request-a");
        assertTrue(approval.detail.contains("git status"));
        chat.decide(approval,false);
        assertEquals("decline",out.get(count).getJSONObject("result").getString("decision"));
        chat.decide(approval,true);
        assertEquals(count+1,out.size());
        chat.accept(obj("id",55,"method","item/fileChange/requestApproval","params",obj("threadId","thread-A")));
        assertFalse(chat.approvals.get("55").canAllow);
        chat.decide(chat.approvals.get("55"),true);
        assertEquals(count+1,out.size());
        chat.accept(obj("method","serverRequest/resolved","params",obj("threadId","thread-A","requestId",55)));
        assertTrue(chat.approvals.isEmpty());
    }
    @Test public void stopInterruptsOnlyCurrentTurnAndFailureIsVisible() throws Exception {
        begin();
        chat.interrupt(); chat.interrupt();
        assertEquals(5,out.size());
        assertEquals("turn/interrupt",out.get(4).getString("method"));
        assertEquals("turn-A",out.get(4).getJSONObject("params").getString("turnId"));
        chat.accept(obj("method","turn/completed","params",obj("threadId","thread-A",
            "turn",obj("status","failed","error",obj("message","Koneksi putus")))));
        assertEquals("Koneksi putus",chat.messages.get(1).text);
        assertFalse(chat.busy);
        chat.disconnected("Koneksi ditutup");
        assertFalse(chat.submit("Tes"));
    }
    @Test public void userQuestionWaitsForAnAnswerAndPreservesServerId() throws Exception {
        begin();
        int count = out.size();
        chat.accept(obj("method","item/tool/requestUserInput","id",16,"params",obj("threadId","thread-A","questions",
            new JSONArray().put(obj("id","branch","header","Branch","question","Pakai branch mana?")))));
        CodexChat.Approval pending = chat.approvals.get("16");
        assertEquals(count,out.size());
        chat.answer(pending,obj("branch",obj("answers",new JSONArray().put("main"))));
        assertEquals(16,out.get(count).getInt("id"));
        assertEquals("main",out.get(count).getJSONObject("result").getJSONObject("answers")
            .getJSONObject("branch").getJSONArray("answers").getString(0));
    }
}
