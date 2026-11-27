package dev.workeverywhere;

import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import org.json.*;
import java.io.*;
import java.nio.channels.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Conversation indexes are shared by many sessions. Match the full UUID rather than deleting an index file. */
final class CleanerHistory {
    private CleanerHistory() {}
    static Map<String,String> titles(File home) {
        Map<String,String> titles=new HashMap<>();
        File index=new File(home,".codex/session_index.jsonl");
        try {
            if(CleanerSources.plain(index) && index.isFile()) try(BufferedReader lines=Files.newBufferedReader(index.toPath(),StandardCharsets.UTF_8)) {
                for(String line;(line=lines.readLine())!=null;) try {
                    JSONObject entry=new JSONObject(line);
                    String name=entry.optString("thread_name");
                    if(!name.isEmpty()) titles.put(entry.optString("id"),name);
                } catch(JSONException ignored) { }
            }
        } catch(IOException ignored) { /* A title is optional. */ }
        return titles;
    }

    static void prepareRemoval(CleanerSources sources,File home,CleanerInventory.Item item) throws IOException {
        String id=item.thread;
        try {
            if(item.agent==AgentSection.CODEX) {
                File codex=new File(home,".codex");
                File[] databases=codex.listFiles((d,n)->n.matches("(state|thread_history)_[0-9]+\\.sqlite"));
                if(databases!=null) for(File f:databases) {
                    if(!CleanerSources.plain(f)) throw new IOException("Conversation database path changed.");
                    try(SQLiteDatabase db=SQLiteDatabase.openDatabase(f.getPath(),null,SQLiteDatabase.OPEN_READWRITE)) {
                        db.setForeignKeyConstraintsEnabled(true);
                        db.beginTransaction();
                        try {
                            if(f.getName().startsWith("state")) {
                                if(table(db,"threads")) db.delete("threads","id = ?",new String[]{id});
                            } else {
                                try(Cursor c=db.rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND name LIKE 'thread_%'",null)) {
                                    List<String> tables=new ArrayList<>();
                                    while(c.moveToNext()) tables.add(c.getString(0));
                                    for(String t:tables) if(t.matches("thread_[a-z_]+")) {
                                        try(Cursor cols=db.rawQuery("PRAGMA table_info("+t+")",null)) {
                                            while(cols.moveToNext()) if("thread_id".equals(cols.getString(1))) {
                                                db.delete(t,"thread_id = ?",new String[]{id}); break;
                                            }
                                        }
                                    }
                                }
                            }
                            db.setTransactionSuccessful();
                        } finally { db.endTransaction(); }
                    }
                }
            }
            if(!sources.records.edit().putString("index:"+item.agent.mode+":"+id,item.path.getPath()).commit())
                throw new IOException("Could not record pending index cleanup.");
        } catch(RuntimeException e) { throw new IOException("Could not update the session index: "+e.getMessage(),e); }
    }
    static void flush(CleanerSources sources,File home,Set<AgentSection> writers) throws IOException {
        for(Map.Entry<String,?> entry:sources.records.getAll().entrySet()) {
            if(!entry.getKey().startsWith("index:")) continue;
            String[] parts=entry.getKey().split(":");
            if(parts.length!=3 || !CleanerInventory.uuid(parts[2])) continue;
            AgentSection agent=AgentSection.fromMode(parts[1]);
            if(agent==null || writers.contains(agent)) continue;
            File log=new File((String)entry.getValue());
            File base=new File(home.getCanonicalFile(),agent.folder);
            if(!log.toPath().startsWith(base.toPath()) || !CleanerSources.plain(log)) throw new IOException("Session index path changed.");
            // A retry or reimport may already have restored this conversation.
            if(!log.exists()) try {
                if(agent==AgentSection.CODEX) {
                    rewrite(new File(base,"session_index.jsonl"),parts[2],"id");
                    rewrite(new File(base,"history.jsonl"),parts[2],"session_id");
                } else {
                    rewrite(new File(log.getParentFile(),"sessions-index.json"),parts[2],null);
                    rewrite(new File(base,"history.jsonl"),parts[2],"sessionId");
                }
            } catch(JSONException e) { throw new IOException("Invalid session index.",e); }
            sources.records.edit().remove(entry.getKey()).apply();
        }
    }
    private static boolean table(SQLiteDatabase db,String name) {
        try(Cursor c=db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name=?",new String[]{name})) { return c.moveToFirst(); }
    }

    private static void rewrite(File file,String id,String key) throws IOException,JSONException {
        if(!CleanerSources.plain(file)) throw new IOException("Session index path changed: "+file);
        if(!file.isFile()) return;
        Path original=file.toPath();
        Path temp=Files.createTempFile(original.getParent(),".we-cleaner-",".tmp");
        try {
            boolean changed=false;
            long length,modified;
            try(FileChannel channel=FileChannel.open(original,StandardOpenOption.READ,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS);
                FileLock lock=channel.tryLock()) {
                if(lock==null) throw new IOException("Session index is busy. Try again.");
                length=channel.size(); modified=file.lastModified();
                BufferedReader r=new BufferedReader(Channels.newReader(channel,StandardCharsets.UTF_8.newDecoder(),-1));
                if(key==null) {
                    StringBuilder text=new StringBuilder();
                    for(String line;(line=r.readLine())!=null;) text.append(line).append('\n');
                    JSONObject data=new JSONObject(text.toString());
                    JSONArray entries=data.optJSONArray("entries");
                    if(entries!=null) for(int n=entries.length()-1;n>=0;n--) {
                        JSONObject e=entries.optJSONObject(n);
                        if(e!=null && id.equals(e.optString("sessionId"))) { entries.remove(n); changed=true; }
                    }
                    if(changed) Files.write(temp,data.toString().getBytes(StandardCharsets.UTF_8));
                } else {
                    try(BufferedWriter w=Files.newBufferedWriter(temp,StandardCharsets.UTF_8)) {
                        for(String line;(line=r.readLine())!=null;) {
                            boolean match=false;
                            if(line.contains(id)) try { match=id.equals(new JSONObject(line).optString(key)); } catch(JSONException ignored) { }
                            if(match) changed=true;
                            else { w.write(line); w.newLine(); }
                        }
                    }
                }
            }
            if(changed) {
                if(file.length()!=length || file.lastModified()!=modified || !CleanerSources.plain(file)) throw new IOException("Session index changed. Try again.");
                Files.move(temp,original,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            }
        } finally { Files.deleteIfExists(temp); }
    }
}
