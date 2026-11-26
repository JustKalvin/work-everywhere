package dev.workeverywhere;

import android.os.Handler;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;

/** One stdio connection per chat, so sessions in the same folder remain independent. */
final class ChatConnection {
    final CodexChat chat;
    private final Handler main;
    private final ExecutorService writes = Executors.newSingleThreadExecutor();
    private volatile boolean closed;
    private Process child;
    private BufferedWriter writer;

    ChatConnection(File folder, Handler main, Runnable changed) {
        this.main = main;
        chat = new CodexChat(folder, this::send, changed);
    }
    void start(ProcessBuilder server) {
        new Thread(() -> {
            try {
                Process process = server.start();
                synchronized (this) {
                    if (closed) { process.destroy(); return; }
                    child = process;
                    writer = new BufferedWriter(new OutputStreamWriter(child.getOutputStream(), StandardCharsets.UTF_8));
                }
                main.post(() -> { if (!closed) chat.connected(); });
                try (BufferedReader input = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                    for (String line; !closed && (line = input.readLine()) != null;) {
                        JSONObject message = new JSONObject(line);
                        main.post(() -> {
                            if (closed) return;
                            try { chat.accept(message); }
                            catch (JSONException e) { failed("Respons Codex tidak dapat dibaca."); }
                        });
                    }
                }
                main.post(() -> failed("Koneksi Codex ditutup. Buka sesi baru untuk melanjutkan."));
            } catch (Exception e) {
                main.post(() -> failed("Koneksi ke Codex gagal: " + e.getMessage()));
            }
        }, "chat-reader").start();
    }
    private void send(JSONObject message) {
        if (closed) return;
        writes.execute(() -> {
            try {
                writer.write(message.toString());
                writer.newLine();
                writer.flush();
            } catch (IOException e) { main.post(() -> failed("Pesan gagal dikirim ke Codex.")); }
        });
    }
    private void failed(String reason) {
        if (closed) return;
        close();
        chat.disconnected(reason);
    }
    synchronized void close() {
        if (closed) return;
        closed = true;
        if (child != null) child.destroy();
        writes.shutdownNow();
    }
}
