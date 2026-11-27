package dev.workeverywhere;

import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;

/** The user's last terminal selection. The shell slot is only meaningful while its PTY is alive. */
final class RecentSession {
    final int slot;
    final AgentSection agent;
    final File folder;
    final String thread, name, repository;

    RecentSession(int slot, AgentSection agent, File folder, String thread, String name, String repository) {
        this.slot = slot;
        this.agent = agent;
        this.folder = folder;
        this.thread = thread;
        this.name = name;
        this.repository = repository;
    }

    String description() {
        return agent.title + " · " + repository + "\n" + (name.isEmpty() ? "Session " + slot : name);
    }

    void save(SharedPreferences prefs) {
        prefs.edit().putInt("slot", slot).putString("agent", agent.mode).putString("folder", folder.getPath())
            .putString("thread", thread).putString("name", name).putString("repository", repository).apply();
    }

    static RecentSession load(SharedPreferences prefs) {
        AgentSection agent = AgentSection.fromMode(prefs.getString("agent", ""));
        String path = prefs.getString("folder", "");
        if (agent == null || path.isEmpty()) return null;
        File folder = new File(path);
        return new RecentSession(prefs.getInt("slot", 0), agent, folder, prefs.getString("thread", ""),
            prefs.getString("name", ""), prefs.getString("repository", folder.getName()));
    }

    // Codex 0.172 may abbreviate the UUID in its OSC terminal title with an ellipsis.
    static String codexTitle(String title) {
        if (title == null) return "";
        String value = title.trim().toLowerCase(Locale.ROOT);
        if (CleanerInventory.uuid(value)) return value;
        String prefix = value.replaceFirst("(?:\\.\\.\\.|…)$", "");
        return !prefix.equals(value) && prefix.matches("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{1,11}") ? prefix : "";
    }

    // The CLI can switch worktrees with /new without opening another Android terminal.
    static Map<String,File> codexIndex(File home, String ref) {
        Map<String,File> found = new HashMap<>();
        if (ref.isEmpty()) return found;
        File[] stores = new File(home, ".codex").listFiles((d, n) -> n.matches("state_[0-9]+\\.sqlite"));
        if (stores != null) for (File store : stores) {
            try (SQLiteDatabase db = SQLiteDatabase.openDatabase(store.getPath(), null, SQLiteDatabase.OPEN_READONLY);
                 Cursor rows = db.rawQuery("SELECT id, cwd FROM threads WHERE archived = 0 AND id LIKE ? LIMIT 2",
                     new String[]{ref + "%"})) {
                while (rows.moveToNext()) {
                    String id = rows.getString(0);
                    if (id != null && id.startsWith(ref) && CleanerInventory.uuid(id) && !rows.isNull(1)) found.put(id, new File(rows.getString(1)));
                }
            } catch (android.database.sqlite.SQLiteException ignored) { /* Older installs may only have rollouts. */ }
        }
        return found;
    }

    /** Resolve only a unique native identity. Two sessions can share both a branch and a directory. */
    RecentSession resolve(File home) throws IOException {
        if (thread.isEmpty()) return null;
        if (agent == AgentSection.CLAUDE) {
            if (!CleanerInventory.uuid(thread)) return null;
            File projects = new File(home, ".claude/projects");
            // Claude encodes the project path in the directory name. Android also exposes aliases for private storage.
            for (String path : new String[]{folder.getAbsolutePath(), folder.getCanonicalPath()}) {
                File group = new File(projects, path.replaceAll("[^a-zA-Z0-9]", "-"));
                if (new File(group, thread + ".jsonl").isFile()) return this;
            }
            File[] groups = projects.listFiles(File::isDirectory);
            if (groups != null) for (File group : groups) {
                File transcript = new File(group, thread + ".jsonl");
                if (transcript.isFile() && folder.getCanonicalFile().equals(CleanerInventory.historyCwd(transcript.toPath(), thread, agent))) return this;
            }
            return null;
        }
        Map<String,File> index = codexIndex(home, thread);
        Set<String> matches = new HashSet<>(index.keySet());
        File root = new File(home, ".codex/sessions");
        if (!matches.contains(thread) && root.isDirectory()) try (Stream<Path> paths = Files.walk(root.toPath(), 5)) {
            paths.filter(p -> p.getFileName().toString().endsWith(".jsonl")).forEach(path -> {
                String file = path.getFileName().toString();
                if (!file.startsWith("rollout-") || file.length() < 50) return;
                String id = file.substring(file.length() - 42, file.length() - 6);
                if (id.startsWith(thread) && CleanerInventory.uuid(id) && Files.isRegularFile(path)) matches.add(id);
            });
        }
        if (matches.size() != 1) return null;
        String id = matches.iterator().next();
        File cwd = index.get(id);
        return new RecentSession(slot, agent, cwd != null && cwd.isAbsolute() ? cwd : folder, id, name, repository);
    }
}
