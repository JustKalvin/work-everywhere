package dev.workeverywhere;

enum AgentSection {
    CLAUDE("Claude Code", "claude", ".claude", "Open Claude Folder", 0xFFB44C13, 0xFFFFB48D),
    CODEX("Codex", "agent", ".codex", "Open Codex Folder", 0xFF226144, 0xFF92D8AF);

    final String title, mode, folder, folderAction;
    private final int light, night;

    AgentSection(String title, String mode, String folder, String folderAction, int light, int night) {
        this.title = title;
        this.mode = mode;
        this.folder = folder;
        this.folderAction = folderAction;
        this.light = light;
        this.night = night;
    }

    int color(ChatStyle style) { return style.dark ? night : light; }

    static AgentSection fromMode(String mode) {
        for (AgentSection section : values()) if (section.mode.equals(mode)) return section;
        return null;
    }
}
