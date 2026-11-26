package dev.workeverywhere;

import org.json.*;
import java.io.File;
import java.util.*;
import java.util.function.Consumer;

/** Conversation state belongs to the service. All mutations run on its main looper. */
final class CodexChat {
    static final class Message {
        final boolean user;
        String text;
        boolean complete;
        Message(boolean user, String text, boolean complete) {
            this.user = user; this.text = text; this.complete = complete;
        }
    }
    static final class Approval {
        final Object id;
        final String method, detail;
        final JSONObject permissions;
        final JSONArray questions;
        final boolean canAllow;
        Approval(Object id, String method, String detail, JSONObject permissions, JSONArray questions, boolean canAllow) {
            this.id = id; this.method = method; this.detail = detail;
            this.permissions = permissions; this.questions = questions; this.canAllow = canAllow;
        }
    }

    final List<Message> messages = new ArrayList<>();
    final LinkedHashMap<String,Approval> approvals = new LinkedHashMap<>();
    private final Map<String,Message> replies = new HashMap<>();
    private final Map<String,JSONObject> tools = new HashMap<>();
    private final Map<Integer,String> requests = new HashMap<>();
    private final File folder;
    private final Consumer<JSONObject> send;
    private final Runnable changed;
    private int nextId;
    String threadId, turnId, model = "", activity = "", draft = "";
    boolean busy, closed, interrupting;

    CodexChat(File folder, Consumer<JSONObject> send, Runnable changed) {
        this.folder = folder; this.send = send; this.changed = changed;
    }
    static JSONObject obj(Object... pairs) {
        JSONObject object = new JSONObject();
        try {
            for (int i = 0; i < pairs.length; i += 2) object.put((String) pairs[i], pairs[i+1]);
        } catch (JSONException e) { throw new IllegalArgumentException(e); }
        return object;
    }
    private void request(String method, JSONObject params) {
        int id = ++nextId;
        requests.put(id, method);
        send.accept(obj("id", id, "method", method, "params", params));
    }
    void connected() {
        if (!closed) request("initialize", obj("clientInfo", obj("name", "work_everywhere", "version", "0.2.0")));
    }
    boolean submit(String input) {
        if (closed || busy || threadId == null || input.trim().isEmpty()) return false;
        busy = true;
        draft = "";
        activity = "Codex sedang berpikir…";
        messages.add(new Message(true, input, true));
        JSONArray content = new JSONArray().put(obj("type", "text", "text", input));
        request("turn/start", obj("threadId", threadId, "input", content));
        changed.run();
        return true;
    }
    void interrupt() {
        if (closed || turnId == null || !busy || interrupting) return;
        interrupting = true;
        request("turn/interrupt", obj("threadId", threadId, "turnId", turnId));
        changed.run();
    }
    void accept(JSONObject message) throws JSONException {
        if (closed) return;
        String method = message.optString("method");
        if (method.isEmpty()) {
            response(requests.remove(message.optInt("id", -1)), message);
        } else {
            JSONObject p = message.optJSONObject("params");
            if (p == null) p = new JSONObject();
            if (message.has("id")) {
                serverRequest(method, message.get("id"), p);
            } else if (threadId != null && threadId.equals(p.optString("threadId"))) {
                event(method, p);
            }
        }
    }
    private void response(String method, JSONObject message) throws JSONException {
        if (method == null) return;
        JSONObject error = message.optJSONObject("error");
        if (error != null) {
            String text = error.optString("message", "Permintaan Codex gagal.");
            if (method.equals("initialize") || method.equals("thread/start")) { disconnected(text); return; }
            if (method.equals("turn/start")) finishTurn();
            interrupting = false;
            notice(text);
        } else {
            JSONObject result = message.optJSONObject("result");
            switch (method) {
                case "initialize":
                    send.accept(obj("method", "initialized", "params", obj()));
                    request("thread/start", obj("cwd", folder.getAbsolutePath(), "approvalPolicy", "on-request"));
                    break;
                case "thread/start":
                    threadId = result.getJSONObject("thread").getString("id");
                    model = result.optString("model");
                    break;
                case "turn/start":
                    if (busy) turnId = result.getJSONObject("turn").getString("id");
                    break;
            }
        }
        changed.run();
    }
    private void event(String method, JSONObject p) throws JSONException {
        switch (method) {
            case "turn/started":
                turnId = p.getJSONObject("turn").getString("id");
                busy = true;
                break;
            case "item/agentMessage/delta":
                reply(p.getString("itemId")).text += p.getString("delta");
                activity = "";
                break;
            case "item/started":
            case "item/completed":
                JSONObject item = p.getJSONObject("item");
                String id = item.getString("id");
                boolean done = method.equals("item/completed");
                switch (item.getString("type")) {
                    case "agentMessage":
                        if (done) {
                            Message answer = reply(id);
                            answer.text = item.optString("text", answer.text);
                            answer.complete = true;
                        }
                        activity = "";
                        break;
                    case "commandExecution":
                    case "fileChange":
                        if (done) {
                            tools.remove(id);
                            activity = "Codex sedang bekerja…";
                        } else {
                            tools.put(id, item);
                            activity = item.getString("type").equals("fileChange") ? "Menyunting file…" : "Menjalankan perintah…";
                        }
                        break;
                    default: return;
                }
                break;
            case "turn/completed":
                JSONObject turn = p.getJSONObject("turn");
                JSONObject error = turn.optJSONObject("error");
                if (error != null) notice(error.optString("message", "Tugas gagal."));
                else if ("interrupted".equals(turn.optString("status"))) notice("Respons dihentikan.");
                finishTurn();
                break;
            case "serverRequest/resolved":
                approvals.remove(String.valueOf(p.get("requestId")));
                break;
            default: return;
        }
        changed.run();
    }
    private void serverRequest(String method, Object id, JSONObject p) {
        JSONObject item = tools.get(p.optString("itemId"));
        String action;
        JSONObject permissions = null;
        JSONArray questions = null;
        if (method.equals("item/commandExecution/requestApproval")) {
            action = !p.isNull("command") ? p.optString("command") : item == null ? "" : item.optString("command");
            if (!p.isNull("networkApprovalContext")) action += "\n" + p.optString("networkApprovalContext");
            if (!action.isEmpty() && !p.isNull("cwd")) action += "\n\nFolder: " + p.optString("cwd");
        } else if (method.equals("item/fileChange/requestApproval")) {
            action = describeFiles(item == null ? null : item.optJSONArray("changes"));
            if (!p.isNull("grantRoot")) action += "\nFolder: " + p.optString("grantRoot");
        } else if (method.equals("item/tool/requestUserInput")) {
            questions = p.optJSONArray("questions");
            action = questions == null || questions.length() == 0 ? "" : "Jawab pertanyaan Codex";
        } else if (method.equals("item/permissions/requestApproval")) {
            permissions = p.optJSONObject("permissions");
            action = permissions == null ? "" : permissions.toString();
        } else {
            send.accept(obj("id", id, "error", obj("code", -32601, "message", "Unsupported request in mobile chat")));
            notice("Codex meminta interaksi lanjutan. Terminal Codex tersedia di menu Sesi.");
            changed.run();
            return;
        }
        String reason = p.isNull("reason") ? "" : p.optString("reason");
        String detail = reason.isEmpty() ? action : reason + "\n\n" + action;
        approvals.put(String.valueOf(id), new Approval(id, method, detail.trim(), permissions, questions,
            threadId != null && threadId.equals(p.optString("threadId")) && !action.trim().isEmpty()));
        changed.run();
    }
    private static String describeFiles(JSONArray files) {
        StringBuilder text = new StringBuilder();
        for (int i=0; files != null && i<files.length(); i++) {
            JSONObject file = files.optJSONObject(i);
            if (file == null || file.isNull("path")) continue;
            JSONObject kind = file.optJSONObject("kind");
            String type = kind == null ? "" : kind.optString("type");
            text.append("delete".equals(type) ? "Hapus " : "add".equals(type) ? "Tambah " : "Ubah ").append(file.optString("path"));
            if (kind != null && !kind.isNull("move_path")) text.append(" → ").append(kind.optString("move_path"));
            text.append("\n").append(file.optString("diff")).append("\n\n");
        }
        return text.toString().trim();
    }
    void answer(Approval prompt, JSONObject answers) {
        String key = String.valueOf(prompt.id);
        if (closed || !prompt.canAllow || prompt.questions == null || approvals.get(key) != prompt) return;
        approvals.remove(key);
        send.accept(obj("id",prompt.id,"result",obj("answers",answers)));
        changed.run();
    }
    void decide(Approval approval, boolean allow) {
        String key = String.valueOf(approval.id);
        if (closed || approvals.get(key) != approval || (allow && !approval.canAllow)) return;
        approvals.remove(key);
        JSONObject result;
        if (approval.method.equals("item/permissions/requestApproval"))
            result = obj("permissions", allow ? approval.permissions : obj(), "scope", "turn");
        else if (approval.method.equals("item/tool/requestUserInput"))
            result = obj("answers", obj());
        else result = obj("decision", allow ? "accept" : "decline");
        send.accept(obj("id", approval.id, "result", result));
        changed.run();
    }
    private Message reply(String id) {
        Message answer = replies.get(id);
        if (answer == null) {
            answer = new Message(false, "", false);
            replies.put(id, answer);
            messages.add(answer);
        }
        return answer;
    }
    private void notice(String text) { messages.add(new Message(false, text, true)); }
    private void finishTurn() {
        busy = false; interrupting = false; turnId = null; activity = "";
        for (Message m : replies.values()) m.complete = true;
        replies.clear(); approvals.clear(); tools.clear();
    }
    void disconnected(String reason) {
        if (closed) return;
        closed = true;
        finishTurn();
        requests.clear();
        notice(reason);
        changed.run();
    }
}
