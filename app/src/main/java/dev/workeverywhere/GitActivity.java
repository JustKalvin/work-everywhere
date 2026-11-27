package dev.workeverywhere;

import android.app.Activity;
import android.os.Bundle;
import android.graphics.Typeface;
import android.text.*;
import android.text.style.ForegroundColorSpan;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;

public class GitActivity extends Activity {
    static final String FOLDER="work.git.folder";
    private GitWorktree git;
    private ChatStyle style;
    private TextView heading,location,summary,diff;
    private Button changes,history,previous,next;
    private ListView list;
    private ScrollView preview;
    private boolean historical;
    private int page, generation;
    private String commit;
    private GitWorktree.Change file;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        String folder=getIntent().getStringExtra(FOLDER);
        if(folder==null) { finish(); return; }
        git=GitWorktree.android(new RuntimeFiles(this),new File(folder));
        if(state!=null) {
            historical=state.getBoolean("history");
            page=state.getInt("page");
            commit=state.getString("commit");
            if(state.containsKey("path")) file=new GitWorktree.Change(GitWorktree.Group.valueOf(state.getString("group")),state.getString("kind"),state.getString("path"),state.getString("from"));
        }
        style=new ChatStyle(this);
        LinearLayout screen=new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setPadding(style.dp(12),style.dp(8),style.dp(12),0);
        screen.setBackgroundColor(style.bg);
        LinearLayout top=new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(style.button("Kembali",false,v -> onBackPressed()));
        heading=style.text(20,style.ink);
        heading.setPadding(style.dp(12),0,0,0);
        top.addView(heading,new LinearLayout.LayoutParams(0,-2,1));
        top.addView(style.button("Muat ulang",false,v -> load()));
        screen.addView(top);
        location=style.text(14,style.muted);
        location.setPadding(0,style.dp(8),0,style.dp(8));
        screen.addView(location);
        LinearLayout tabs=new LinearLayout(this);
        changes=style.button("Changes",false,v -> tab(false));
        history=style.button("History",false,v -> tab(true));
        for(Button tab:new Button[]{changes,history}) tabs.addView(tab,new LinearLayout.LayoutParams(0,-2,1));
        screen.addView(tabs);
        summary=style.text(14,style.muted);
        summary.setPadding(0,style.dp(8),0,style.dp(8)); screen.addView(summary);
        list=new ListView(this);
        screen.addView(list,new LinearLayout.LayoutParams(-1,0,1));
        preview=new ScrollView(this);
        diff=style.text(13,style.ink); diff.setTypeface(Typeface.MONOSPACE);
        diff.setTextIsSelectable(true); preview.addView(diff);
        screen.addView(preview,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout paging=new LinearLayout(this);
        previous=style.button("Lebih baru",false,v -> { page--; load(); });
        next=style.button("Lebih lama",false,v -> { page++; load(); });
        paging.addView(previous); paging.addView(next); screen.addView(paging);
        setContentView(screen);
        load();
    }
    private void tab(boolean showHistory) {
        historical=showHistory; commit=null; file=null; page=0; load();
    }
    private void load() {
        final int request=++generation, offset=page;
        final boolean timeline=historical;
        final String revision=commit;
        final GitWorktree.Change chosen=file;
        heading.setText(chosen!=null ? "Diff" : timeline && revision!=null ? revision.substring(0,8) : "Git");
        changes.setEnabled(timeline || chosen!=null);
        history.setEnabled(!timeline || chosen!=null || revision!=null);
        previous.setVisibility(View.GONE); next.setVisibility(View.GONE);
        list.setVisibility(View.GONE); preview.setVisibility(View.GONE);
        summary.setText("Memuat…");
        worker.execute(() -> {
            try {
                GitWorktree repo=git.root();
                String branch=repo.dir.getName()+"  ·  "+repo.branch();
                if(chosen!=null) {
                    String patch=revision==null ? repo.diff(chosen) : repo.commitDiff(revision,chosen);
                    SpannableString colored=colorDiff(patch);
                    display(request,branch,() -> {
                        summary.setText(chosen.group+"  ·  "+chosen.path); diff.setText(colored);
                        preview.scrollTo(0,0); preview.setVisibility(View.VISIBLE);
                    });
                } else if(timeline && revision==null) {
                    List<GitWorktree.Commit> commits=repo.history(offset*GitWorktree.PAGE_SIZE);
                    String tracking=repo.upstream();
                    display(request,branch,() -> {
                        summary.setText(commits.isEmpty() ? "Tidak ada commit di halaman ini." : tracking+"  ·  berdasarkan fetch terakhir");
                        rows(commits,index -> { commit=commits.get(index).id; load(); });
                        previous.setVisibility(offset>0 ? View.VISIBLE : View.GONE);
                        next.setVisibility(commits.size()==GitWorktree.PAGE_SIZE ? View.VISIBLE : View.GONE);
                    });
                } else {
                    List<GitWorktree.Change> entries=revision==null ? repo.changes() : repo.files(revision);
                    List<String> labels=new ArrayList<>();
                    for(GitWorktree.Change entry:entries) labels.add((revision==null ? entry.group+"  ·  " : "")+entry);
                    display(request,branch,() -> {
                        summary.setText(entries.isEmpty() ? (revision==null ? "Folder kerja bersih." : "Commit tanpa perubahan file.") : "Pilih file untuk melihat diff.");
                        rows(labels,index -> { file=entries.get(index); load(); });
                    });
                }
            } catch(IOException e) { display(request,"",() -> summary.setText(e.getMessage())); }
        });
    }
    private void rows(List<?> values,java.util.function.IntConsumer click) {
        list.setAdapter(new ArrayAdapter<>(this,android.R.layout.simple_list_item_1,values));
        list.setOnItemClickListener((p,v,i,id) -> click.accept(i));
        list.setVisibility(View.VISIBLE);
    }
    private SpannableString colorDiff(String patch) {
        SpannableString result=new SpannableString(patch);
        for(int start=0;start<patch.length();) {
            int end=patch.indexOf('\n',start);
            if(end<0) end=patch.length();
            char first=patch.charAt(start);
            if(first=='+' || first=='-') {
                int color=first=='+' ? (style.dark ? 0xFF94DCAB : 0xFF186633) : (style.dark ? 0xFFFFA79A : 0xFFA33021);
                result.setSpan(new ForegroundColorSpan(color),start,end,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            start=end+1;
        }
        return result;
    }
    private void display(int request,String branch,Runnable action) {
        runOnUiThread(() -> { if(request==generation) { location.setText(branch); action.run(); } });
    }
    @Override public void onBackPressed() {
        if(file!=null) { file=null; load(); }
        else if(commit!=null) { commit=null; load(); }
        else super.onBackPressed();
    }
    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putBoolean("history",historical); out.putInt("page",page); out.putString("commit",commit);
        if(file!=null) {
            out.putString("path",file.path); out.putString("kind",file.kind);
            out.putString("from",file.from); out.putString("group",file.group.name());
        }
    }
    @Override protected void onDestroy() { generation++; worker.shutdownNow(); super.onDestroy(); }
}
