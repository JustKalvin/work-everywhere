package dev.workeverywhere;

import android.content.Context;
import com.termux.terminal.TerminalColors;
import java.util.Properties;

enum TerminalPalette {
    FOREST("Forest green", "#15251F"),
    GRAPHITE("Graphite", "#202124"),
    MIDNIGHT("Midnight blue", "#152236");

    final String label;
    private final String background;
    TerminalPalette(String label, String background) {
        this.label = label;
        this.background = background;
    }
    static TerminalPalette saved(Context context) {
        String name = context.getSharedPreferences("ui", 0).getString("terminalPalette", "");
        for (TerminalPalette palette : values()) if (palette.name().equals(name)) return palette;
        return FOREST;
    }
    void save(Context context) {
        context.getSharedPreferences("ui", 0).edit().putString("terminalPalette", name()).apply();
    }
    void useForNewSessions() {
        Properties colors = new Properties();
        colors.setProperty("background", background);
        colors.setProperty("foreground", "#EDF2EA");
        colors.setProperty("cursor", "#B2D9BF");
        TerminalColors.COLOR_SCHEME.updateWith(colors);
    }
}
