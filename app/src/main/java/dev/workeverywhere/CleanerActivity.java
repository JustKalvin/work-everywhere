package dev.workeverywhere;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.text.format.Formatter;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import static dev.workeverywhere.CleanerInventory.*;

public class CleanerActivity extends Activity {
    private static final int LINK_ZIP=1, EARLIER_CLONE=2;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private final Set<String> selected=new LinkedHashSet<>();
    private CleanerSources sources;
    private RuntimeFiles runtime;
    private CleanerInventory inventory;
    private SessionService service;
    private boolean bound,busy;
    private LinearLayout list;
    private TextView status;
    private Button review,more;
    private ChatStyle style;
    private final ServiceConnection connection=new ServiceConnection() {
        public void onServiceConnected(ComponentName n,IBinder binder) { service=((SessionService.LocalBinder)binder).service(); refresh(""); }
        public void onServiceDisconnected(ComponentName n) { service=null; loading("Terminal service disconnected."); }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        sources=new CleanerSources(this); runtime=new RuntimeFiles(this); style=new ChatStyle(this);
        if(state!=null && state.getStringArrayList("checked")!=null) selected.addAll(state.getStringArrayList("checked"));
        LinearLayout screen=new LinearLayout(this); screen.setOrientation(LinearLayout.VERTICAL);
        screen.setPadding(style.dp(14),style.dp(8),style.dp(14),style.dp(12)); screen.setBackgroundColor(style.bg);
        LinearLayout bar=new LinearLayout(this); bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.addView(style.button("Back",false,v->finish()));
        TextView title=style.text(24,style.ink); title.setText("Cleaner"); title.setPadding(style.dp(12),0,0,0);
        bar.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        more=style.button("More",false,v->options()); bar.addView(more); screen.addView(bar);
        status=style.text(14,style.muted); status.setPadding(0,style.dp(8),0,style.dp(8)); screen.addView(status);
        ScrollView scroll=new ScrollView(this); list=new LinearLayout(this); list.setOrientation(LinearLayout.VERTICAL); scroll.addView(list);
        screen.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        review=style.button("Review deletion",true,v->prepare()); screen.addView(review);
        setContentView(screen); loading("Reading storage…");
        bound=bindService(new Intent(this,SessionService.class),connection,BIND_AUTO_CREATE);
    }
    private void options() {
        new AlertDialog.Builder(this).setTitle("Cleaner").setItems(new String[]{"Refresh","Link an earlier import ZIP","Locate an earlier clone"},(d,i)->{
            if(i==0) refresh("");
            if(i==1) startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION),LINK_ZIP);
            if(i==2) startActivityForResult(new Intent(this,PhoneFolderActivity.class),EARLIER_CLONE);
        }).show();
    }
    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if(result!=RESULT_OK || data==null) return;
        if(request==LINK_ZIP && data.getData()!=null) {
            Uri uri=data.getData(); CleanerSources.retain(this,uri,data.getFlags());
            work("Checking import archive…",()->{
                String hash=CleanerSources.fingerprint(getContentResolver().openInputStream(uri));
                String root=sources.records.getString(CleanerSources.IMPORT+hash,null);
                if(root==null) throw new IOException("This ZIP does not match a known laptop import.");
                sources.recordImport(new File(root),hash,uri);
                runOnUiThread(()->refresh("Import archive linked."));
            });
        } else if(request==EARLIER_CLONE && data.hasExtra(PhoneFolderActivity.FOLDER)) {
            manageClone(new File(data.getStringExtra(PhoneFolderActivity.FOLDER)));
        }
    }
    private void manageClone(File root) {
        new AlertDialog.Builder(this).setTitle("Manage this cloned folder?").setMessage(root.getPath())
            .setNegativeButton("Cancel",null).setPositiveButton("Add to Cleaner",(d,w)->work("Checking repository…",()->{
                sources.registerEarlierClone(root); runOnUiThread(()->refresh("Clone added."));
            })).show();
    }
    private List<Live> live() throws IOException {
        if(service==null) throw new IOException("Terminal service unavailable.");
        List<Live> result=new ArrayList<>();
        for(int id:service.folders.keySet()) {
            AgentSection owner=service.owners.get(id);
            if(owner!=null && service.sessions.get(id)!=null) result.add(new Live(id,service.folders.get(id),owner,service.label(id),service.sessions.get(id).getPid()));
        }
        return result;
    }
    private <T> T onMain(Callable<T> action) throws Exception {
        FutureTask<T> call=new FutureTask<>(action); runOnUiThread(call); return call.get();
    }
    private CleanerInventory scan() throws Exception {
        List<Live> terminals=onMain(this::live);
        CleanerInventory fresh=new CleanerInventory(sources,runtime.home);
        fresh.scan(terminals); return fresh;
    }
    interface Job { void run() throws Exception; }
    private void work(String message,Job job) {
        if(isFinishing() || isDestroyed()) return;
        loading(message);
        worker.execute(()->{
            try { job.run(); }
            catch(Exception e) {
                Throwable cause=e instanceof ExecutionException && e.getCause()!=null ? e.getCause():e;
                runOnUiThread(()->{
                    if(isFinishing() || isDestroyed()) return;
                    busy=false; more.setEnabled(true); review.setEnabled(false);
                    status.setText(cause.getMessage()==null?"Operation failed. Refresh to try again.":cause.getMessage());
                    if(inventory!=null) draw();
                });
            }
        });
    }
    private void loading(String text) {
        busy=true; review.setEnabled(false); more.setEnabled(false); list.removeAllViews(); status.setText(text);
    }
    private void refresh(String message) {
        work("Reading storage…",()->{
            CleanerInventory fresh=scan();
            runOnUiThread(()->{
                if(isFinishing() || isDestroyed()) return;
                inventory=fresh; selected.retainAll(fresh.items.keySet()); busy=false; more.setEnabled(true);
                String note=message;
                if(!fresh.notices.isEmpty()) note+=(note.isEmpty()?"":"\n")+fresh.notices.get(0);
                status.setText(note); draw();
            });
        });
    }
    private void line(String text,int sp,int indent) {
        TextView view=style.text(sp,sp>=18?style.ink:style.muted); view.setText(text);
        view.setPadding(style.dp(indent),style.dp(6),0,style.dp(4)); list.addView(view);
    }
    private void draw() {
        list.removeAllViews();
        for(boolean imported:new boolean[]{false,true}) {
            boolean heading=false;
            for(Group group:inventory.groups) if(group.imported()==imported) {
                if(!heading) { line(imported?"Laptop imports":"Workspaces",22,0); heading=true; }
                line(group.root.getName().isEmpty()?group.root.getPath():group.root.getName(),18,0);
                line(group.root.getPath(),13,0);
                if(imported) {
                    boolean archive=false;
                    for(Item i:group.rows) if(i.kind==Kind.ARCHIVE) { row(i); archive=true; }
                    if(!archive) line(sources.records.getBoolean("removed:"+group.hash,false)?"Archive removed":"Archive not linked",14,8);
                    if(group.folder==null) line("Folder unavailable",14,8);
                }
                if(group.folder!=null) row(group.folder);
                else if(group.earlierClone) list.addView(style.button("Manage this clone",false,v->manageClone(group.root)));
                for(Item i:group.rows) if(i.kind==Kind.SESSION || i.kind==Kind.TERMINAL) row(i);
            }
        }
        if(inventory.groups.isEmpty()) line("No workspaces, sessions, or imports found.",16,0);
        review.setEnabled(!busy && !selected.isEmpty());
    }
    private void row(Item item) {
        boolean child=item.kind==Kind.SESSION || item.kind==Kind.TERMINAL;
        boolean inherited=child && item.group.folder!=null && selected.contains(item.group.folder.key);
        CheckBox box=new CheckBox(this); box.setTextColor(style.ink); box.setTextSize(15);
        String size=item.kind==Kind.TERMINAL?"Open terminal":Formatter.formatShortFileSize(this,item.bytes);
        box.setText(item.label+"\n"+(item.enabled?size:"Unavailable"));
        box.setChecked(inherited || selected.contains(item.key)); box.setEnabled(item.enabled && !inherited);
        box.setOnClickListener(v->{
            if(box.isChecked()) selected.add(item.key); else selected.remove(item.key);
            draw();
        });
        LinearLayout.LayoutParams row=new LinearLayout.LayoutParams(-1,-2); row.setMarginStart(style.dp(child?22:4)); list.addView(box,row);
    }
    private void prepare() {
        Set<String> keys=new LinkedHashSet<>(selected);
        work("Reviewing selected items…",()->{
            CleanerInventory fresh=scan();
            CleanerPlan plan=new CleanerPlan(fresh,keys,runtime);
            StringBuilder text=new StringBuilder("Estimated space: ").append(Formatter.formatFileSize(this,plan.bytes));
            if(plan.possibleExtraBytes>0) text.append(" – ").append(Formatter.formatFileSize(this,plan.bytes+plan.possibleExtraBytes));
            text.append("\n");
            for(Item i:plan.targets) {
                text.append("\n").append(i.label);
                if(i.kind==Kind.FOLDER || i.kind==Kind.SESSION) text.append("\n").append(i.path);
                if(i.kind==Kind.ARCHIVE) text.append("\n").append(i.archive.uri);
                if(i.sidecar!=null) text.append("\n").append(i.sidecar);
            }
            if(plan.targets.stream().anyMatch(i->i.kind==Kind.FOLDER))
                text.append("\n\nFolder deletion includes all files inside it, including ignored files.");
            if(!plan.close.isEmpty()) text.append("\n\nThese terminals will close: ").append(plan.close);
            for(String w:plan.warnings) text.append("\n\n").append(w);
            runOnUiThread(()->{
                if(isFinishing() || isDestroyed()) return;
                inventory=fresh; busy=false; more.setEnabled(true); status.setText(""); draw();
                new AlertDialog.Builder(this).setTitle("Review deletion").setMessage(text)
                    .setNegativeButton("Cancel",null).setPositiveButton("Delete permanently",(d,w)->execute(keys,plan)).show();
            });
        });
    }
    private void execute(Set<String> keys,CleanerPlan approved) {
        work("Deleting selected items…",()->{
            String result;
            synchronized(SessionTransfer.RESTORE_LOCK) {
                try {
                    CleanerPlan now=new CleanerPlan(scan(),keys,runtime);
                    if(!approved.matches(now)) throw new IOException("The selection changed. Review it again.");
                    List<Integer> closing=now.close;
                    if(!now.close.isEmpty()) for(Item i:now.targets) if(i.kind==Kind.ARCHIVE) i.archive.verify();
                    Set<AgentSection> writers=onMain(()->{
                        if(service==null) throw new IOException("Terminal service unavailable.");
                        if(service.cleaningStorage) throw new IOException("Another cleanup is in progress.");
                        if(approved.targets.stream().anyMatch(i->i.kind==Kind.FOLDER || i.kind==Kind.SESSION)) {
                            if(!service.importing.isEmpty() || service.login!=null)
                                throw new IOException("Wait for the pending import or sign-in, then review again.");
                            for(SessionTransfer.Imported pending:service.imports.values())
                                for(Item i:approved.targets)
                                    if((i.kind==Kind.FOLDER && pending.folder.toPath().startsWith(i.path.toPath()))
                                            || (i.kind==Kind.SESSION && pending.id.equals(i.thread)))
                                        throw new IOException("Open the pending imported session before deleting it.");
                        }
                        // Pending sign-in can launch a new writer even while this screen is on top.
                        Set<AgentSection> remaining=EnumSet.noneOf(AgentSection.class);
                        if(service.login!=null) remaining.add(AgentSection.CODEX);
                        remaining.addAll(service.importing);
                        remaining.addAll(service.imports.keySet());
                        for(int id:closing) service.removeSession(id);
                        for(int id:service.sessions.keySet()) {
                            AgentSection owner=service.owners.get(id);
                            if(owner!=null && service.sessions.get(id).isRunning()) remaining.add(owner);
                        }
                        service.cleaningStorage=true;
                        return remaining;
                    });
                    try {
                        if(!now.close.isEmpty()) {
                            Set<String> remaining=new LinkedHashSet<>(keys);
                            for(int id:now.close) remaining.remove("terminal:"+id);
                            CleanerPlan after=new CleanerPlan(scan(),remaining,runtime);
                            if(!now.matchesClosed(after)) throw new IOException("Files or Git status changed while closing terminals. Review again.");
                            now=after;
                        }
                        now.deleteFiles(sources,runtime.home);
                        onMain(() -> {
                            RecentSession last = service == null ? null : service.recentSession();
                            if (last != null && approved.targets.stream().anyMatch(i ->
                                    (i.kind == Kind.FOLDER && last.folder.toPath().startsWith(i.path.toPath()))
                                    || (i.kind == Kind.SESSION && last.agent == i.agent && !last.thread.isEmpty() && i.thread.startsWith(last.thread))))
                                service.forgetRecent();
                            return null;
                        });
                        CleanerHistory.flush(sources,runtime.home,writers);
                        boolean pending=sources.records.getAll().keySet().stream().anyMatch(k->k.startsWith("index:"));
                        result=pending?"Selected items deleted. Shared history indexes will be cleaned after the agent restarts.":"Selected items deleted.";
                    } finally {
                        onMain(()->{ if(service!=null) {service.cleaningStorage=false; if(service.listener!=null) service.listener.run();} return null; });
                    }
                } catch(Exception failure) {
                    Throwable cause=failure instanceof ExecutionException && failure.getCause()!=null?failure.getCause():failure;
                    result="Deletion stopped. "+cause.getMessage();
                }
            }
            String message=result;
            runOnUiThread(()->{selected.clear(); refresh(message);});
        });
    }
    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state); state.putStringArrayList("checked",new ArrayList<>(selected));
    }
    @Override protected void onDestroy() {
        if(bound) unbindService(connection);
        worker.shutdown(); super.onDestroy();
    }
}
