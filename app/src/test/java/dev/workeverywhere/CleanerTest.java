package dev.workeverywhere;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.Environment;
import android.os.Looper;
import android.view.*;
import android.widget.*;
import org.json.JSONObject;
import org.junit.*;
import org.junit.runner.RunWith;
import org.robolectric.*;
import org.robolectric.annotation.Config;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.shadows.ShadowAlertDialog;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import static org.junit.Assert.*;
import static dev.workeverywhere.CleanerInventory.*;

@RunWith(RobolectricTestRunner.class) @Config(sdk=33,manifest=Config.NONE)
public class CleanerTest {
    File home,root,zip,thread,second;
    CleanerSources sources;
    String digest, id=UUID.randomUUID().toString(), other=UUID.randomUUID().toString();
    static void write(File f,String s) throws IOException {
        Files.createDirectories(f.toPath().getParent());
        Files.write(f.toPath(),s.getBytes(StandardCharsets.UTF_8));
    }
    File history(String uuid,File cwd,AgentSection agent) throws Exception {
        File file;
        JSONObject entry=new JSONObject();
        if(agent==AgentSection.CODEX) {
            file=new File(home,".codex/sessions/2026/11/27/rollout-date-"+uuid+".jsonl");
            entry.put("type","session_meta").put("payload",new JSONObject().put("id",uuid).put("cwd",cwd.getPath()));
        } else {
            file=new File(home,".claude/projects/test/"+uuid+".jsonl");
            entry.put("sessionId",uuid).put("cwd",cwd.getPath());
        }
        write(file,entry.toString()+"\n"); return file;
    }
    @Before public void setup() throws Exception {
        Application app=RuntimeEnvironment.getApplication();
        home=Files.createTempDirectory(app.getCacheDir().toPath(),"cleaner-test-").toFile().getCanonicalFile();
        root=new File(home,"projects/repo-"+id.substring(0,8)); assertTrue(root.mkdirs());
        zip=new File(home,"fixture.we-session.zip");
        try(ZipOutputStream out=new ZipOutputStream(new FileOutputStream(zip))) {
            out.putNextEntry(new ZipEntry("manifest.json")); out.write(new JSONObject().put("session",id).toString().getBytes(StandardCharsets.UTF_8)); out.closeEntry();
        }
        digest=CleanerSources.fingerprint(Files.newInputStream(zip.toPath()));
        write(new File(root,".git/work-everywhere-transfer"),digest); write(new File(root,"work.txt"),"work");
        thread=history(id,root,AgentSection.CODEX); second=history(other,root,AgentSection.CLAUDE);
        sources=new CleanerSources(app); sources.recordImport(root,digest,CleanerSources.fileUri(zip));
    }
    CleanerInventory scan(Live... live) throws IOException {
        CleanerInventory i=new CleanerInventory(sources,home); i.scan(Arrays.asList(live)); return i;
    }
    CleanerPlan plan(CleanerInventory i,String... keys) throws IOException {
        return new CleanerPlan(i,new HashSet<>(Arrays.asList(keys)),null);
    }
    @Test public void importedSourceAndBothAgentsShareOneGroupAndRemainIndependent() throws Exception {
        CleanerInventory i=scan();
        assertEquals(1,i.groups.size());
        assertEquals(4,i.groups.get(0).rows.size());
        CleanerPlan p=plan(i,"zip:"+zip);
        assertEquals(zip.length(),p.bytes);
        p.deleteFiles(sources,home);
        assertFalse(zip.exists()); assertTrue(root.isDirectory()); assertTrue(thread.isFile()); assertTrue(second.isFile());
        assertTrue(sources.records.getBoolean("removed:"+digest,false));
        assertEquals(3,scan().groups.get(0).rows.size());
    }
    @Test public void selectingEverySessionPreservesRepositoryAndArchive() throws Exception {
        File index=new File(home,".codex/session_index.jsonl");
        String survivor=UUID.randomUUID().toString();
        File state=new File(home,".codex/state_5.sqlite");
        try(android.database.sqlite.SQLiteDatabase db=android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(state,null)) {
            db.execSQL("CREATE TABLE threads(id TEXT PRIMARY KEY)");
            db.execSQL("INSERT INTO threads(id) VALUES (?),(?)",new Object[]{id,survivor});
        }
        write(index,"{\"id\":\""+id+"\",\"thread_name\":\"Testing cleanup\"}\n{\"id\":\""+survivor+"\"}\n");
        File side=new File(second.getParentFile(),other+"/subagents/agent.jsonl"); write(side,"child");
        CleanerInventory i=scan();
        assertTrue(i.items.get("history:"+thread).label.contains("Testing cleanup"));
        CleanerPlan p=plan(i,"history:"+thread,"history:"+second);
        assertEquals(thread.length()+second.length()+side.length(),p.bytes);
        p.deleteFiles(sources,home);
        assertTrue(zip.isFile()); assertTrue(new File(root,"work.txt").isFile());
        assertFalse(thread.exists()); assertFalse(second.exists()); assertFalse(side.exists());
        CleanerHistory.flush(sources,home,Collections.singleton(AgentSection.CODEX));
        assertTrue(new String(Files.readAllBytes(index.toPath()),StandardCharsets.UTF_8).contains(id));
        CleanerHistory.flush(sources,home,Collections.emptySet());
        assertEquals("{\"id\":\""+survivor+"\"}",new String(Files.readAllBytes(index.toPath()),StandardCharsets.UTF_8).trim());
        try(android.database.sqlite.SQLiteDatabase db=android.database.sqlite.SQLiteDatabase.openDatabase(state.getPath(),null,android.database.sqlite.SQLiteDatabase.OPEN_READONLY);
            android.database.Cursor rows=db.rawQuery("SELECT id FROM threads",null)) {
            assertEquals(1,rows.getCount()); assertTrue(rows.moveToFirst()); assertEquals(survivor,rows.getString(0));
        }
    }
    @Test public void folderSelectionCascadesAndDoesNotDoubleCountOrTouchManualRepo() throws Exception {
        File manual=new File(home,"manual"); write(new File(manual,"do-not-delete.txt"),"safe");
        File separate=history(UUID.randomUUID().toString(),manual,AgentSection.CODEX);
        CleanerInventory i=scan();
        assertFalse(i.items.containsKey("folder:"+manual));
        CleanerPlan p=plan(i,"folder:"+root,"history:"+thread);
        assertEquals(i.items.get("folder:"+root).bytes+thread.length()+second.length(),p.bytes);
        p.deleteFiles(sources,home);
        assertFalse(root.exists()); assertFalse(thread.exists()); assertFalse(second.exists());
        assertTrue(zip.exists()); assertTrue(separate.exists());
        CleanerInventory after=scan();
        assertTrue(after.items.containsKey("zip:"+zip)); assertFalse(after.items.containsKey("folder:"+root));
    }
    @Test public void protectedArchivesAndUnknownLiveTerminalsRequireExplicitSelection() throws Exception {
        File nested=new File(root,"saved.zip"); Files.copy(zip.toPath(),nested.toPath());
        sources.recordImport(root,digest,CleanerSources.fileUri(nested));
        Live active=new Live(9,root,AgentSection.CODEX,"#9 working",0);
        CleanerInventory i=scan(active);
        assertThrows(IOException.class,()->plan(i,"folder:"+root));
        assertThrows(IOException.class,()->plan(i,"history:"+thread));
        CleanerPlan p=plan(i,"folder:"+root,"zip:"+nested);
        assertEquals(Collections.singletonList(9),p.close);
        assertEquals(i.items.get("folder:"+root).bytes+thread.length()+second.length(),p.bytes);
        assertEquals(Collections.singletonList(9),plan(i,"history:"+thread,"terminal:9").close);
        write(new File(root,"new-work.txt"),"changes after review");
        assertFalse(p.matches(plan(scan(active),"folder:"+root,"zip:"+nested)));
    }
    @Test public void cloneWithoutSessionsNeedsItsOwnMarkerAndChangedZipIsPreserved() throws Exception {
        File clone=new File(home,"device-clone");
        String token=sources.cloneTicket(clone); write(new File(clone,".git/work-everywhere-clone"),token);
        CleanerInventory snapshot=scan(); assertTrue(snapshot.items.containsKey("folder:"+clone));
        write(new File(clone,".git/work-everywhere-clone"),"another checkout");
        assertFalse(scan().items.containsKey("folder:"+clone));
        CleanerPlan onlyZip=plan(snapshot,"zip:"+zip); write(zip,"new user data");
        assertThrows(IOException.class,()->onlyZip.deleteFiles(sources,home));
        assertTrue(zip.isFile()); assertTrue(root.isDirectory());
        assertFalse(CleanerSources.localProvider(Uri.parse("content://example.cloud/document/id")));
    }
    @Test public void reviewIncludesUncommittedUnpushedAndStashedWork() throws Exception {
        GitWorktree git=new GitWorktree(root,"git",null);
        git.command("init","-q"); git.command("config","user.name","Cleaner test");
        git.command("config","user.email","cleaner@example.invalid");
        git.command("add","work.txt"); git.command("commit","-qm","local work");
        write(new File(root,"work.txt"),"unstaged"); git.command("stash","push","-q");
        write(new File(root,"other.txt"),"untracked");
        CleanerPlan p=plan(scan(),"folder:"+root);
        assertTrue(p.warnings.stream().anyMatch(w->w.contains("uncommitted")));
        assertTrue(p.warnings.stream().anyMatch(w->w.contains("commit(s) absent")));
        assertTrue(p.warnings.stream().anyMatch(w->w.contains("stash")));
    }
    @Test public void legacyImportRecoversSourceByContentAndHandlesExternalRemoval() throws Exception {
        File dir=new File(Environment.getExternalStorageDirectory(),"agent_sessions"); Files.createDirectories(dir.toPath());
        File older=new File(dir,UUID.randomUUID()+".we-session.zip");
        Files.copy(zip.toPath(),older.toPath());
        sources.records.edit().remove(CleanerSources.ARCHIVE+CleanerSources.fileUri(zip)).remove(CleanerSources.IMPORT+digest).commit();
        CleanerInventory old=scan();
        assertTrue(old.items.containsKey("zip:"+older)); assertEquals(1,old.groups.size());
        Files.delete(older.toPath()); assertFalse(scan().items.containsKey("zip:"+older));
    }

    private static TextView text(View node,String label) {
        if(node instanceof TextView && ((TextView)node).getText().toString().startsWith(label)) return (TextView)node;
        if(node instanceof ViewGroup) {
            ViewGroup group=(ViewGroup)node;
            for(int n=0;n<group.getChildCount();n++) { TextView v=text(group.getChildAt(n),label); if(v!=null) return v; }
        }
        return null;
    }
    private static void waitFor(java.util.function.BooleanSupplier check) throws InterruptedException {
        for(int n=0;n<400;n++) {
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            if(check.getAsBoolean()) return;
            Thread.sleep(10);
        }
        fail("Cleaner did not reach expected UI state");
    }
    @Test public void reviewNamesTargetsAndCancelPreservesTheArchive() throws Exception {
        Application app=RuntimeEnvironment.getApplication();
        SessionService svc=Robolectric.buildService(SessionService.class).get();
        svc.runtime=new RuntimeFiles(app);
        Shadows.shadowOf(app).setComponentNameAndServiceForBindService(new ComponentName(app,SessionService.class),svc.binder);
        try(ActivityController<CleanerActivity> ctrl=Robolectric.buildActivity(CleanerActivity.class).setup()) {
            CleanerActivity cleaner=ctrl.get(); View screen=cleaner.findViewById(android.R.id.content);
            waitFor(()->text(screen,"ZIP · ")!=null);
            assertNotNull(text(screen,"Laptop imports"));
            text(screen,"ZIP · ").performClick();
            text(screen,"Review deletion").performClick();
            waitFor(()->ShadowAlertDialog.getLatestAlertDialog()!=null && ShadowAlertDialog.getLatestAlertDialog().isShowing());
            AlertDialog dialog=ShadowAlertDialog.getLatestAlertDialog();
            assertTrue(Shadows.shadowOf(dialog).getMessage().toString().contains(zip.getName()));
            assertTrue(zip.isFile());
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).performClick();
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            assertTrue(zip.isFile());
            text(screen,"Review deletion").performClick();
            waitFor(()->ShadowAlertDialog.getLatestAlertDialog()!=dialog && ShadowAlertDialog.getLatestAlertDialog().isShowing());
            ShadowAlertDialog.getLatestAlertDialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick();
            waitFor(()->!zip.exists()); assertTrue(root.isDirectory());
            waitFor(()->text(screen,"Selected items deleted.")!=null);
        }
    }
}
