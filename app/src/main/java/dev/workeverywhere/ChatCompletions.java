package dev.workeverywhere;

import java.util.*;
import java.util.regex.*;

/** A completion replaces just the token at the insertion point, including its untyped suffix. */
final class ChatCompletions {
    enum Kind { COMMAND, SKILL, MODEL }
    static final class Option {
        final String label, detail, value;
        Option(String label, String detail, String value) {
            this.label = label;
            this.detail = detail;
            this.value = value;
        }
        Option(String label, String detail) { this(label, detail, label); }
    }

    static final List<Option> COMMANDS = Collections.unmodifiableList(Arrays.asList(
        new Option("/model", "Pilih model untuk sesi ini"),
        new Option("/status", "Lihat model, folder, dan izin sesi"),
        new Option("/skills", "Pilih skill dari folder kerja ini"),
        new Option("/review", "Tinjau perubahan yang belum di-commit"),
        new Option("/compact", "Ringkas konteks percakapan ini"),
        new Option("/new", "Buka chat baru di folder yang sama"),
        new Option("/help", "Lihat perintah yang tersedia di chat")
    ));
    // A reference starts a word. Leave shell expansions, currency and fragments of URLs alone.
    private static final String NAME = "[\\p{L}\\p{N}_:-]+(?:\\.[\\p{L}\\p{N}_:-]+)*";
    static final Pattern MENTION = Pattern.compile("(?<!\\S)\\$(" + NAME + ")(?=$|[\\s,;.!?)])");
    private static final Pattern TOKEN = Pattern.compile("(?<!\\S)\\$([\\p{L}\\p{N}_.:-]*)");
    private static final Pattern SLASH = Pattern.compile("^/([a-zA-Z-]*)");
    private static final Pattern MODEL = Pattern.compile("^/model[ \\t]+([^\\s]*)", Pattern.CASE_INSENSITIVE);

    final Kind kind;
    final int start, end;
    final String query;

    private ChatCompletions(Kind kind, int start, int end, String query) {
        this.kind = kind; this.start = start; this.end = end;
        this.query = query.toLowerCase(Locale.ROOT);
    }
    static ChatCompletions at(String text, int caret) {
        if (caret < 0 || caret > text.length()) return null;
        Matcher model = MODEL.matcher(text);
        if (model.find() && caret >= model.start(1) && caret <= model.end()
                && text.substring(model.end()).trim().isEmpty())
            return new ChatCompletions(Kind.MODEL, model.start(1), model.end(), text.substring(model.start(1), caret));
        Matcher slash = SLASH.matcher(text);
        if (slash.find() && caret >= 1 && caret <= slash.end() && text.substring(slash.end()).trim().isEmpty())
            return new ChatCompletions(Kind.COMMAND, 0, slash.end(), text.substring(0, caret));
        Matcher skill = TOKEN.matcher(text);
        while (skill.find()) {
            int end = skill.end();
            while (end > skill.start() + 1 && text.charAt(end - 1) == '.') end--;
            if (caret > skill.start() && caret <= end)
                return new ChatCompletions(Kind.SKILL, skill.start(), end, text.substring(skill.start(), caret));
        }
        return null;
    }
    List<Option> filter(List<Option> options) {
        List<Option> found = new ArrayList<>();
        for (Option option : options) {
            if (option.label.toLowerCase(Locale.ROOT).startsWith(query) ||
                    (kind == Kind.MODEL && option.value.toLowerCase(Locale.ROOT).startsWith(query)))
                found.add(option);
        }
        return found;
    }
    static final class Catalog {
        final List<Option> options = new ArrayList<>();
        boolean loaded, loading;
        String error = "";
        void reset() {
            options.clear();
            loaded = false; loading = false; error = "";
        }
        boolean shouldLoad() { return !loaded && !loading && error.isEmpty(); }
    }
}
