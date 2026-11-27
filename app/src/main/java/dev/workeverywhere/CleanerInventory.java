package dev.workeverywhere;

import android.net.Uri;
import android.os.Environment;
import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.zip.*;

/** A read-only snapshot of selectable objects. History metadata can associate a workspace, never authorize its removal. */
final class CleanerInventory {
    enum Kind { FOLDER, SESSION, ARCHIVE, TERMINAL }
    static final class Group {
        final File root;
        final String hash;
        final List<Item> rows=new ArrayList<>();
        Item folder;
        boolean earlierClone;
        Group(File root,String hash) { this.root=root; this.hash=hash; }
        boolean imported() { return hash!=null; }
    }
    static final class Item {
        final Group group;
        final Kind kind;
        final String key,label;
        final File path;
        long bytes, stamp;
        String proof="", thread="";
        File sidecar;
        AgentSection agent;
        CleanerSources.Archive archive;
        int terminal;
        boolean enabled=true;
        Item(Group g,Kind k,String key,String label,File path) {
            group=g; kind=k; this.key=key; this.label=label; this.path=path;
        }
    }
    static final class Live {
        final int id;
        final File cwd;
        final AgentSection agent;
        final String label;
        final int pid;
        Live(int id,File cwd,AgentSection agent,String label,int pid) {
            this.id=id; this.cwd=cwd; this.agent=agent; this.label=label; this.pid=pid;
        }
    }
    final List<Group> groups=new ArrayList<>();
    final Map<String,Item> items=new LinkedHashMap<>();
    final List<String> notices=new ArrayList<>();
    private final CleanerSources sources;
    private final File home,projects;
    private final Map<File,Group> byFolder=new HashMap<>();
    private final Map<String,Group> byHash=new HashMap<>();
    private final Map<String,String> titles;
    CleanerInventory(CleanerSources sources,File home) throws IOException {
        this.sources=sources; this.home=home.getCanonicalFile(); projects=new File(this.home,"projects");
        titles=CleanerHistory.titles(this.home);
    }
    private Group imported(File root,String hash) {
        Group group=byHash.get(hash);
        if(group==null) { group=new Group(root,hash); byHash.put(hash,group); groups.add(group); }
        return group;
    }
    private Group workspace(File cwd) {
        for(File p=cwd;p!=null;p=p.getParentFile()) {
            Group known=byFolder.get(p);
            if(known!=null && (p.equals(cwd) || known.folder!=null)) return known;
        }
        Group g=new Group(cwd,null);
        byFolder.put(cwd,g); groups.add(g); return g;
    }
    private Item add(Group g,Kind kind,String key,String label,File path) {
        Item item=new Item(g,kind,key,label,path);
        items.put(key,item); g.rows.add(item); return item;
    }

    void scan(List<Live> active) throws IOException {
        Map<String,?> records=sources.records.getAll();
        for(Map.Entry<String,?> r:records.entrySet()) {
            if(r.getKey().startsWith(CleanerSources.IMPORT))
                imported(new File((String)r.getValue()),r.getKey().substring(CleanerSources.IMPORT.length()));
        }
        File[] roots=projects.listFiles();
        if(roots!=null) for(File root:roots) {
            String hash=CleanerSources.marker(new File(root,".git/work-everywhere-transfer"));
            if(!hash.matches("[0-9a-f]{64}") || !root.getName().matches(".+-[0-9a-f]{8}")) continue;
            Group g=imported(root,hash);
            if(!g.root.equals(root)) continue;
            managed(g,hash);
            if(!records.containsKey(CleanerSources.IMPORT+hash)) sources.records.edit().putString(CleanerSources.IMPORT+hash,root.getPath()).apply();
        }
        for(Map.Entry<String,?> r:records.entrySet()) if(r.getKey().startsWith(CleanerSources.CLONE)) {
            File root=new File(r.getKey().substring(CleanerSources.CLONE.length()));
            String token=(String)r.getValue();
            if(token.equals(CleanerSources.marker(new File(root,".git/work-everywhere-clone"))) && !byFolder.containsKey(root)) {
                Group g=new Group(root,null); groups.add(g); managed(g,token);
            }
        }
        for(Map.Entry<String,?> r:records.entrySet()) if(r.getKey().startsWith(CleanerSources.ARCHIVE)) {
            Group g=byHash.get(r.getValue());
            if(g!=null) attach(g,Uri.parse(r.getKey().substring(CleanerSources.ARCHIVE.length())));
        }
        if(!byHash.isEmpty()) {
            File storage=Environment.getExternalStorageDirectory();
            for(String dir:new String[]{"agent_sessions","Download"}) {
                File[] zips=new File(storage,dir).listFiles((d,n)->n.toLowerCase(Locale.ROOT).endsWith(".zip"));
                if(zips!=null) for(File zip:zips) discoverArchive(zip);
            }
        }
        readHistory(".codex/sessions",AgentSection.CODEX);
        readHistory(".codex/archived_sessions",AgentSection.CODEX);
        readHistory(".claude/projects",AgentSection.CLAUDE);
        Set<File> previousLocations=new LinkedHashSet<>();
        previousLocations.add(projects);
        File shared=Environment.getExternalStorageDirectory();
        previousLocations.add(new File(shared,"Documents"));
        String last=sources.context.getSharedPreferences("PhoneFolderActivity",0).getString(PhoneFolderActivity.FOLDER,null);
        if(last!=null) previousLocations.add(new File(last));
        for(File parent:previousLocations) {
            File[] dirs=parent.listFiles(File::isDirectory);
            if(dirs!=null) for(File dir:dirs) {
                if(byFolder.containsKey(dir) && byFolder.get(dir).folder!=null) continue;
                if(CleanerSources.isEarlierClone(dir)) workspace(dir.getCanonicalFile()).earlierClone=true;
            }
        }
        for(Live live:active) {
            Group group=workspace(live.cwd.getCanonicalFile());
            Item t=add(group,Kind.TERMINAL,"terminal:"+live.id,live.label,live.cwd.getCanonicalFile());
            t.terminal=live.id; t.agent=live.agent; t.thread=openThread(live.pid,live.agent);
            t.proof=t.thread;
        }
        groups.removeIf(g->g.rows.isEmpty() && !g.earlierClone);
        groups.sort(Comparator.comparing(g->g.root.getPath()));
    }
    private String openThread(int pid,AgentSection agent) {
        if(pid<=1) return "";
        File[] fds=new File("/proc/"+pid+"/fd").listFiles();
        if(fds==null) return "";
        String found="";
        for(File fd:fds) try {
            String path=Files.readSymbolicLink(fd.toPath()).toString();
            if(!path.endsWith(".jsonl")) continue;
            Item history=items.get("history:"+new File(path).getCanonicalPath());
            if(history!=null && history.agent==agent) {
                if(!found.isEmpty() && !found.equals(history.thread)) return "";
                found=history.thread;
            }
        } catch(IOException | SecurityException ignored) { }
        return found;
    }
    private void managed(Group g,String token) {
        byFolder.put(g.root,g);
        Item item=add(g,Kind.FOLDER,"folder:"+g.root,"Folder · "+g.root.getName(),g.root);
        item.proof=token; g.folder=item;
        try { measure(item,g.root); }
        catch(IOException e) { item.enabled=false; notices.add("Cannot fully read "+g.root); }
    }
    private void attach(Group g,Uri uri) {
        CleanerSources.Archive a=sources.describe(uri,g.hash);
        if(a.missing) { sources.records.edit().putBoolean("removed:"+g.hash,true).apply(); return; }
        Item previous=items.get(a.key());
        if(previous!=null && previous.group==g && (previous.enabled || !a.writable)) return;
        if(previous!=null && previous.group!=g) {
            // The same source URI can be reused for a different package. Never equate their contents.
            if(!g.hash.equals(sources.records.getString(CleanerSources.ARCHIVE+uri,null))) return;
        }
        if(previous!=null) previous.group.rows.remove(previous);
        File location=a.file;
        if(location==null) try { location=sources.localFile(uri); } catch(IOException | RuntimeException ignored) { }
        Item item=add(g,Kind.ARCHIVE,a.key(),"ZIP · "+a.name,location);
        item.archive=a; item.bytes=a.size; item.enabled=a.writable; item.proof=g.hash;
    }
    private void discoverArchive(File file) {
        try {
            if(!CleanerSources.plain(file) || !file.isFile() || items.containsKey("zip:"+file)) return;
            // Read only a small manifest before considering hashing an older import.
            String suffix;
            try(ZipFile zip=new ZipFile(file)) {
                ZipEntry entry=zip.getEntry("manifest.json");
                if(entry==null || entry.getSize()<0 || entry.getSize()>1<<20) return;
                byte[] bytes=new byte[(int)entry.getSize()];
                try(DataInputStream input=new DataInputStream(zip.getInputStream(entry))) { input.readFully(bytes); }
                String id=new JSONObject(new String(bytes,StandardCharsets.UTF_8)).optString("session");
                if(!uuid(id)) return;
                suffix="-"+id.substring(0,8);
            }
            if(byHash.values().stream().noneMatch(g->g.root.getName().endsWith(suffix))) return;
            String hash=CleanerSources.fingerprint(Files.newInputStream(file.toPath()));
            Group group=byHash.get(hash);
            if(group!=null) {
                // A persisted document URI already represents this import. Content equality alone
                // cannot tell a second copy from a filesystem alias for that same document.
                if(group.rows.stream().anyMatch(i->i.kind==Kind.ARCHIVE && i.path==null)) return;
                Uri uri=CleanerSources.fileUri(file);
                sources.recordImport(group.root,hash,uri);
                attach(group,uri);
            }
        } catch(Exception ignored) { /* Ordinary ZIPs and inaccessible files are not import sources. */ }
    }
    static boolean uuid(String value) { return value.matches("[a-fA-F0-9]{8}(?:-[a-fA-F0-9]{4}){3}-[a-fA-F0-9]{12}"); }

    private void readHistory(String location,AgentSection agent) throws IOException {
        File base=new File(home,location);
        if(!CleanerSources.plain(base) || !base.isDirectory()) return;
        Files.walkFileTree(base.toPath(),EnumSet.noneOf(FileVisitOption.class),agent==AgentSection.CLAUDE ? 2 : 6,new SimpleFileVisitor<Path>() {
            @Override public FileVisitResult visitFile(Path path,BasicFileAttributes attrs) {
                String name=path.getFileName().toString();
                if(!attrs.isRegularFile() || !name.endsWith(".jsonl") || name.length()<42) return FileVisitResult.CONTINUE;
                String id=name.substring(name.length()-42,name.length()-6);
                if(!uuid(id) || (agent==AgentSection.CLAUDE ? !name.equals(id+".jsonl") : !name.startsWith("rollout-"))) return FileVisitResult.CONTINUE;
                try {
                    File cwd=historyCwd(path,id,agent);
                    if(cwd==null) { notices.add("Could not identify session "+id); return FileVisitResult.CONTINUE; }
                    Group g=workspace(cwd);
                    String title=agent==AgentSection.CODEX?titles.get(id):null;
                    Item item=add(g,Kind.SESSION,"history:"+path,agent.title+" · "+(title==null?id:title+" · "+id.substring(0,8)),path.toFile());
                    item.agent=agent; item.thread=id; item.proof=g.root.getPath(); item.bytes=attrs.size(); item.stamp=identity(path,attrs);
                    if(agent==AgentSection.CLAUDE) {
                        File side=path.resolveSibling(id).toFile();
                        if(CleanerSources.plain(side) && side.isDirectory()) { item.sidecar=side; measure(item,side); }
                    }
                } catch(Exception e) { notices.add("Cannot read session "+id); Item i=items.get("history:"+path); if(i!=null)i.enabled=false; }
                return FileVisitResult.CONTINUE;
            }
        });
    }
    static File historyCwd(Path path,String id,AgentSection agent) throws IOException {
        // A transcript can contain very large tool results. Never load an unbounded line into memory.
        try(BufferedInputStream in=new BufferedInputStream(Files.newInputStream(path))) {
            ByteArrayOutputStream line=new ByteArrayOutputStream();
            for(int count=0;count<256;count++) {
                line.reset(); boolean large=false; int b;
                while((b=in.read())!=-1 && b!='\n') {
                    if(line.size()<1<<20) line.write(b); else large=true;
                }
                if(!large) try {
                    JSONObject obj=new JSONObject(line.toString("UTF-8"));
                    if(agent==AgentSection.CODEX) {
                        if(!"session_meta".equals(obj.optString("type"))) continue;
                        obj=obj.getJSONObject("payload");
                    }
                    if(id.equals(obj.optString(agent==AgentSection.CODEX?"id":"sessionId"))) {
                        File cwd=new File(obj.optString("cwd"));
                        if(cwd.isAbsolute()) return cwd.getCanonicalFile();
                    }
                } catch(JSONException ignored) { }
                if(b==-1) break;
            }
        }
        return null;
    }
    static long identity(Path path,BasicFileAttributes a) {
        return Objects.hash(path.toString(),a.fileKey(),a.size(),a.lastModifiedTime());
    }
    static void measure(Item item,File root) throws IOException {
        Files.walkFileTree(root.toPath(),new SimpleFileVisitor<Path>() {
            @Override public FileVisitResult visitFile(Path p,BasicFileAttributes a) {
                item.bytes+=a.size(); item.stamp+=identity(p,a); return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult preVisitDirectory(Path p,BasicFileAttributes a) {
                item.stamp+=identity(p,a); return FileVisitResult.CONTINUE;
            }
        });
    }
}
