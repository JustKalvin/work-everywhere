package dev.workeverywhere;

import android.app.Activity;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.text.Collator;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Displays the selected CLI's actual private directory, including hidden entries. */
public class AgentFolderActivity extends Activity {
    static final String AGENT = "agent";
    private static final int PREVIEW_BYTES = 32 * 1024;
    private final ExecutorService reader = Executors.newSingleThreadExecutor();
    private AgentSection section;
    private File root, current;
    private int generation;
    private TextView path, message;
    private ListView list;
    private ScrollView document;
    private TextView preview;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        section = AgentSection.fromMode(getIntent().getStringExtra(AGENT));
        if (section == null) { finish(); return; }
        root = new File(new RuntimeFiles(this).home,section.folder);
        ChatStyle style = new ChatStyle(this);
        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setBackgroundColor(style.bg);
        screen.setPadding(style.dp(16),style.dp(12),style.dp(16),style.dp(12));
        LinearLayout bar = new LinearLayout(this);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.addView(style.button("Back",false,v -> onBackPressed()));
        TextView title = style.text(20,section.color(style));
        title.setPadding(style.dp(12),0,0,0);
        title.setText(section.title);
        bar.addView(title);
        screen.addView(bar);
        path = style.text(15,style.ink);
        path.setTypeface(Typeface.MONOSPACE);
        path.setPadding(0,style.dp(18),0,style.dp(12));
        screen.addView(path);
        message = style.text(14,style.muted);
        screen.addView(message);
        list = new ListView(this);
        screen.addView(list,new LinearLayout.LayoutParams(-1,0,1));
        document = new ScrollView(this);
        preview = style.text(14,style.ink);
        preview.setTypeface(Typeface.MONOSPACE);
        preview.setTextIsSelectable(true);
        document.addView(preview);
        screen.addView(document,new LinearLayout.LayoutParams(-1,0,1));
        setContentView(screen);
        String relative = state == null ? "" : state.getString("relative","");
        show(relative.isEmpty() ? root : new File(root,relative));
    }

    private void show(File entry) {
        current = entry;
        int request = ++generation;
        String relative = root.toPath().relativize(entry.toPath()).toString();
        path.setText("~/" + section.folder + (relative.isEmpty() ? "" : "/" + relative));
        message.setText("Loading…");
        list.setVisibility(View.GONE);
        document.setVisibility(View.GONE);
        reader.execute(() -> {
            try {
                File safeRoot = new File(root.getParentFile().getCanonicalFile(), section.folder);
                if (Files.isSymbolicLink(entry.toPath())) throw new IOException("Symbolic links cannot be previewed.");
                if (!entry.getCanonicalFile().equals(new File(safeRoot,relative)) ||
                    !entry.toPath().normalize().startsWith(root.toPath()))
                    throw new IOException("This location is outside the agent folder.");
                if (entry.isDirectory()) showDirectory(request,entry);
                else showFile(request,entry);
            } catch (IOException | SecurityException e) {
                display(request,() -> message.setText(e.getMessage()));
            }
        });
    }

    private void showDirectory(int request, File directory) throws IOException {
        File[] children = directory.listFiles();
        if (children == null) throw new IOException("This folder cannot be read.");
        List<String> labels = new ArrayList<>();
        for (File child : children) {
            boolean folder = Files.isDirectory(child.toPath(),LinkOption.NOFOLLOW_LINKS);
            labels.add(child.getName() + (folder ? "/" : ""));
        }
        labels.sort(Comparator.comparing((String name) -> !name.endsWith("/")).thenComparing(Collator.getInstance()));
        display(request,() -> {
            message.setText(labels.isEmpty() ? "This folder is empty." : "");
            list.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_list_item_1,labels));
            list.setOnItemClickListener((parent,v,index,id) -> show(new File(directory,labels.get(index))));
            list.setVisibility(View.VISIBLE);
            list.setSelection(0);
        });
    }

    private void showFile(int request, File file) throws IOException {
        if (!file.isFile()) throw new IOException("This file is unavailable.");
        byte[] bytes = new byte[PREVIEW_BYTES + 1];
        int size = 0;
        try (InputStream input = Files.newInputStream(file.toPath(),LinkOption.NOFOLLOW_LINKS)) {
            int count;
            while (size < bytes.length && (count = input.read(bytes,size,bytes.length-size)) > 0) size += count;
        }
        for (int i=0; i<size; i++) if (bytes[i] == 0) throw new IOException("Text preview is unavailable for binary files.");
        String text = new String(bytes,0,Math.min(size,PREVIEW_BYTES),StandardCharsets.UTF_8);
        String note = size > PREVIEW_BYTES ? "Showing the first 32 KiB." : size == 0 ? "This file is empty." : "";
        display(request,() -> {
            message.setText(note);
            preview.setText(text);
            document.scrollTo(0,0);
            document.setVisibility(View.VISIBLE);
        });
    }

    private void display(int request, Runnable update) {
        runOnUiThread(() -> { if (request == generation) update.run(); });
    }
    @Override public void onBackPressed() {
        if (current == null || current.equals(root)) super.onBackPressed();
        else show(current.getParentFile());
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (current != null) state.putString("relative",root.toPath().relativize(current.toPath()).toString());
    }
    @Override protected void onDestroy() {
        generation++;
        reader.shutdownNow();
        super.onDestroy();
    }
}
