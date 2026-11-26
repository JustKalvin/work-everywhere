package dev.workeverywhere;

import org.json.JSONObject;
import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;

/** The local Codex process owns PKCE, the loopback callback and credential storage. */
final class CodexBrowserLogin {
    private Process process;
    private boolean cancelled;

    synchronized void cancel() {
        cancelled = true;
        if (process != null) process.destroy();
    }

    void run(ProcessBuilder builder, Consumer<URI> browser) throws Exception {
        Process child;
        synchronized (this) {
            if (cancelled) throw new IOException("Login cancelled");
            child = process = builder.start();
        }
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(child.getInputStream(), StandardCharsets.UTF_8));
             Writer writer = new OutputStreamWriter(child.getOutputStream(), StandardCharsets.UTF_8)) {
            exchange(reader, writer, browser);
        } finally {
            child.destroy();
        }
    }

    static void exchange(BufferedReader reader, Writer writer, Consumer<URI> browser) throws Exception {
        JSONObject client = new JSONObject().put("name", "work_everywhere").put("version", "0.1.2");
        send(writer, 1, "initialize", new JSONObject().put("clientInfo", client));
        String loginId = null;
        for (String line; (line = reader.readLine()) != null;) {
            JSONObject message = new JSONObject(line);
            if (message.has("error")) throw new IOException("Codex refused login");
            switch (message.optInt("id", -1)) {
                case 1:
                    send(writer, 0, "initialized", new JSONObject());
                    send(writer, 2, "account/read", new JSONObject().put("refreshToken", false));
                    break;
                case 2:
                    JSONObject account = message.getJSONObject("result").optJSONObject("account");
                    if (account != null && "chatgpt".equalsIgnoreCase(account.optString("type"))) return;
                    send(writer, 3, "account/login/start", new JSONObject().put("type", "chatgpt"));
                    break;
                case 3:
                    JSONObject result = message.getJSONObject("result");
                    URI url = new URI(result.getString("authUrl"));
                    if (!"https".equals(url.getScheme()) || url.getUserInfo() != null ||
                        (url.getPort() != -1 && url.getPort() != 443) ||
                        !("auth.openai.com".equals(url.getHost()) || "chatgpt.com".equals(url.getHost())))
                        throw new IOException("Unexpected authorization URL");
                    loginId = result.getString("loginId");
                    browser.accept(url);
                    break;
                default:
                    if ("account/login/completed".equals(message.optString("method"))) {
                        JSONObject params = message.getJSONObject("params");
                        if (loginId != null && loginId.equals(params.optString("loginId"))) {
                            if (params.getBoolean("success")) return;
                            throw new IOException("Authorization did not complete");
                        }
                    }
            }
        }
        throw new EOFException("Codex closed before authorization");
    }

    private static void send(Writer writer, int id, String method, JSONObject params) throws Exception {
        JSONObject message = new JSONObject().put("method", method).put("params", params);
        if (id != 0) message.put("id", id);
        writer.write(message.toString());
        writer.write('\n');
        writer.flush();
    }
}
