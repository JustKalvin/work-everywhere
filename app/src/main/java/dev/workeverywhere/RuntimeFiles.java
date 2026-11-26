package dev.workeverywhere;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.util.AtomicFile;
import java.nio.charset.StandardCharsets;
import android.system.Os;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.nio.file.Files;
import java.util.*;
import java.util.zip.*;

final class RuntimeFiles {
    final File prefix, home, projects, claudeSupport;
    private final Context context;

    RuntimeFiles(Context context) {
        this.context = context;
        prefix = new File(context.getFilesDir(), "usr");
        home = new File(context.getFilesDir(), "home");
        projects = new File(home, "projects");
        claudeSupport = new File(context.getFilesDir(), "claude-support-v1");
    }

    static void directory(File dir) throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("Cannot create " + dir);
    }

    private static File child(File dir, String path) throws IOException {
        File entry = new File(dir, path);
        if (!entry.getCanonicalPath().startsWith(dir.getCanonicalPath() + "/"))
            throw new IOException("Invalid runtime entry " + path);
        return entry;
    }

    void install() throws Exception {
        installArchive(prefix, "runtime.zip");
        directory(projects);
        directory(new File(prefix, "tmp"));
        File codex = new File(home, ".codex");
        directory(codex);
        File execRules = new File(codex, "rules");
        directory(execRules);
        try (InputStream source = context.getAssets().open("deletion.rules")) {
            Files.copy(source, new File(execRules, "work-everywhere.rules").toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        installInstructions(new File(codex, "AGENTS.md"));
        for (String name : new String[]{"session.sh", "work-browser", "work-notify"})
            installAsset(name, new File(prefix, "bin/" + name), true);
    }

    void installClaude() throws Exception {
        installArchive(claudeSupport, "claude-support.zip");
        File claude = new File(home, ".claude");
        directory(claude);
        installInstructions(new File(claude, "CLAUDE.md"));
        installAsset("work-browser", new File(claudeSupport, "bin/xdg-open"), true);
        installAsset("claude-settings.json", new File(claudeSupport, "claude-settings.json"), false);
        installAsset("work-claude", new File(prefix, "bin/claude"), true);
    }

    private void installAsset(String asset, File file, boolean executable) throws IOException {
        try (InputStream source = context.getAssets().open(asset)) {
            Files.copy(source, file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        if (executable && !file.setExecutable(true, true)) throw new IOException("Cannot enable " + asset);
    }

    private void installInstructions(File rules) throws IOException {
        if (!rules.exists()) {
            try (InputStream source = context.getAssets().open("agent-rules.md")) {
                Files.copy(source, rules.toPath());
            }
        }
    }

    private void installArchive(File target, String asset) throws Exception {
        if (target.isDirectory()) return;
        File stage = Files.createTempDirectory(context.getFilesDir().toPath(), "runtime-").toFile();
        unpack(stage, asset);
        if (!stage.renameTo(target)) throw new IOException("Cannot activate " + asset);
    }

    private void unpack(File stage, String asset) throws Exception {
        JSONObject layout = null;
        byte[] buffer = new byte[131072];
        try (ZipInputStream in = new ZipInputStream(new BufferedInputStream(context.getAssets().open(asset)))) {
            for (ZipEntry entry; (entry = in.getNextEntry()) != null;) {
                if (entry.getName().equals("runtime-layout.json")) {
                    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                    for (int n; (n = in.read(buffer)) != -1;) bytes.write(buffer, 0, n);
                    layout = new JSONObject(bytes.toString("UTF-8"));
                    continue;
                }
                File file = child(stage, entry.getName());
                directory(file.getParentFile());
                try (OutputStream out = new FileOutputStream(file)) {
                    for (int n; (n = in.read(buffer)) != -1;) out.write(buffer, 0, n);
                }
            }
        }
        if (layout == null) throw new IOException("Missing runtime layout");
        JSONArray executable = layout.getJSONArray("executable");
        for (int i = 0; i < executable.length(); i++)
            Os.chmod(child(stage, executable.getString(i)).getPath(), 0700);
        JSONObject links = layout.getJSONObject("links");
        for (Iterator<String> it = links.keys(); it.hasNext();) {
            String name = it.next();
            File file = child(stage, name);
            directory(file.getParentFile());
            Os.symlink(links.getString(name), file.getPath());
        }
    }

    synchronized void updateClaudeDns() throws IOException {
        ConnectivityManager connectivity = context.getSystemService(ConnectivityManager.class);
        LinkProperties link = connectivity.getLinkProperties(connectivity.getActiveNetwork());
        StringBuilder servers = new StringBuilder();
        if (link != null) for (java.net.InetAddress address : link.getDnsServers())
            servers.append("nameserver ").append(address.getHostAddress()).append('\n');
        AtomicFile file = new AtomicFile(new File(claudeSupport, "resolv.conf"));
        FileOutputStream out = file.startWrite();
        try {
            out.write(servers.toString().getBytes(StandardCharsets.US_ASCII));
            file.finishWrite(out);
        } catch (IOException e) {
            file.failWrite(out);
            throw e;
        }
    }

    ProcessBuilder appServer(File folder) {
        ProcessBuilder server = new ProcessBuilder(new File(prefix, "bin/codex").getPath(), "app-server", "--stdio");
        server.directory(folder);
        server.redirectError(new File("/dev/null"));
        server.environment().clear();
        for (String entry : environment()) {
            int sep = entry.indexOf('=');
            server.environment().put(entry.substring(0, sep), entry.substring(sep + 1));
        }
        return server;
    }

    String[] environment() {
        // Convert the framework's /data/user/0 alias to the ABI prefix used by Termux packages.
        String usr = "/data/data/com.termux/files/usr";
        Map<String,String> env = new HashMap<>(System.getenv());
        env.put("PREFIX", usr);
        env.put("HOME", home.getAbsolutePath());
        env.put("PATH", usr + "/bin:/system/bin");
        env.put("SHELL", usr + "/bin/bash");
        env.put("TMPDIR", usr + "/tmp");
        env.put("TERM", "xterm-256color");
        env.put("LANG", "C.UTF-8");
        env.put("COLORTERM", "truecolor");
        env.put("SSL_CERT_FILE", usr + "/etc/tls/cert.pem");
        env.put("GIT_SSL_CAINFO", usr + "/etc/tls/cert.pem");
        env.put("CURL_CA_BUNDLE", usr + "/etc/tls/cert.pem");
        env.put("TERMINFO", usr + "/share/terminfo");
        env.put("LD_LIBRARY_PATH", usr + "/lib");
        env.put("BROWSER", usr + "/bin/work-browser");
        env.put("WORK_CLAUDE_RUNTIME", claudeSupport.getAbsolutePath());
        return env.entrySet().stream().map(e -> e.getKey() + "=" + e.getValue()).toArray(String[]::new);
    }
}
