package dev.workeverywhere;

import org.json.*;
import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.*;
import java.util.*;
import java.util.zip.*;

/** Restores only into a new private worktree. Replaying the same package preserves phone edits. */
final class SessionTransfer {
    static final class Imported {
        final File folder,transcript,root;
        final String id,hash;
        Imported(File folder,File transcript,String id,File root,String hash) {
            this.folder=folder; this.transcript=transcript; this.id=id; this.root=root; this.hash=hash;
        }
    }
    private final File home;
    private final File stagingRoot;
    private final String executable;
    private final String[] environment;
    private static final Set<String> ENTRIES=new HashSet<>(Arrays.asList("manifest.json","history.bundle","staged.patch","working.patch","thread.jsonl"));
    static final Object RESTORE_LOCK=new Object();
    SessionTransfer(File home,String executable,String[] environment) {
        this(home,home,executable,environment);
    }
    SessionTransfer(File home,File stagingRoot,String executable,String[] environment) {
        this.home=home; this.stagingRoot=stagingRoot; this.executable=executable; this.environment=environment;
    }
    private static File child(File base,String name) throws IOException {
        if(name.isEmpty() || name.contains("\\") || name.contains(":") || name.indexOf(0)>=0) throw new IOException("Path in transfer archive is invalid.");
        for(String part:name.split("/",-1))
            if(part.isEmpty() || part.equals(".") || part.equals("..") || part.equalsIgnoreCase(".git"))
                throw new IOException("Path in transfer archive is invalid.");
        File file=new File(base,name);
        if(!file.getCanonicalFile().equals(file.getAbsoluteFile())) throw new IOException("Path in transfer archive crosses a symbolic link.");
        return file;
    }
    private static void mkdir(File dir) throws IOException { Files.createDirectories(dir.toPath()); }
    private static String unpack(InputStream source,File stage) throws IOException {
        MessageDigest digest;
        try { digest=MessageDigest.getInstance("SHA-256"); } catch(NoSuchAlgorithmException e) { throw new AssertionError(e); }
        try(DigestInputStream hashed=new DigestInputStream(new BufferedInputStream(source),digest);
            ZipInputStream zip=new ZipInputStream(hashed)) {
            byte[] buf=new byte[65536];
            long total=0, available=Math.min(8L<<30,Math.max(0,stage.getUsableSpace()-(16L<<20)));
            int count=0;
            for(ZipEntry entry;(entry=zip.getNextEntry())!=null;) {
                String name=entry.getName();
                if(++count>150000 || entry.isDirectory() || !(ENTRIES.contains(name)||name.startsWith("untracked/")))
                    throw new IOException("Unrecognized transfer archive entry.");
                File dest=child(stage,name);
                mkdir(dest.getParentFile());
                try(OutputStream out=Files.newOutputStream(dest.toPath(),StandardOpenOption.CREATE_NEW)) {
                    long size=0;
                    for(int n;(n=zip.read(buf))!=-1;) {
                        total+=n; size+=n;
                        if(total>available || (name.equals("manifest.json") && size>(1<<20))) throw new IOException("The archive exceeds the size limit or available storage.");
                        out.write(buf,0,n);
                    }
                }
            }
            while(hashed.read(buf)!=-1) { /* Include the ZIP directory in the identity. */ }
        }
        StringBuilder hash=new StringBuilder();
        for(byte b:digest.digest()) hash.append(String.format(Locale.ROOT,"%02x",b));
        return hash.toString();
    }
    Imported restore(InputStream source,AgentSection owner) throws Exception {
        File privateHome=home.getCanonicalFile();
        mkdir(privateHome);
        File cache=stagingRoot.getCanonicalFile(); mkdir(cache);
        File transfers=child(cache,"work-everywhere-transfer-v1");
        mkdir(transfers);
        synchronized(RESTORE_LOCK) {
            try(FileChannel channel=FileChannel.open(new File(transfers,"lock").toPath(),StandardOpenOption.CREATE,StandardOpenOption.WRITE);
                FileLock lock=channel.lock()) {
                // Under the process-wide file lock, previous transaction directories belong to interrupted imports.
                File[] interrupted=transfers.listFiles((dir,name) -> name.matches("txn-[0-9]+"));
                if(interrupted==null) throw new IOException("Could not open the transfer cache.");
                for(File abandoned:interrupted) discardStage(abandoned);
                File stage=Files.createTempDirectory(transfers.toPath(),"txn-").toFile();
                try { return restoreInStage(source,owner,privateHome,stage); }
                finally { discardStage(stage); }
            }
        }
    }
    private Imported restoreInStage(InputStream source,AgentSection owner,File privateHome,File stage) throws Exception {
        String hash=unpack(source,stage);
        JSONObject meta=new JSONObject(new String(Files.readAllBytes(new File(stage,"manifest.json").toPath()),StandardCharsets.UTF_8));
        if(meta.getInt("version")!=1 || !meta.getString("agent").equals(owner==AgentSection.CLAUDE ? "claude" : "codex"))
            throw new IOException("Choose a session archive for "+owner.title+".");
        String sourceId=meta.getString("session");
        if(!UUID.fromString(sourceId).toString().equals(sourceId)) throw new IOException("Invalid session ID.");
        String project=meta.getString("project").replaceAll("[^a-zA-Z0-9_-]","-");
        if(project.length()>48) project=project.substring(0,48);
        File projects=child(privateHome,"projects"); mkdir(projects);
        String id=sourceId;
        File dest=child(projects,project+"-"+sourceId.substring(0,8));
        String copyId=UUID.nameUUIDFromBytes(("work-everywhere/import/"+hash).getBytes(StandardCharsets.US_ASCII)).toString();
        File copy=child(projects,project+"-"+copyId);
        // Prefer an existing copy of this ZIP even if the original import has since been cleaned up.
        if(matchesArchive(copy,hash) || (!matchesArchive(dest,hash) && (dest.exists() || existingLog(privateHome,owner,sourceId)))) {
            dest=copy;
            id=copyId;
        }
        if(dest.exists() && !matchesArchive(dest,hash))
            throw new IOException("The folder for this archive is occupied: "+dest.getName());
        if(!dest.exists() && !id.equals(sourceId) && existingLog(privateHome,owner,id))
            throw new IOException("A conversation for this archive exists without its workspace.");
        String relative=meta.optString("cwd",".");
        File cwd=relative.equals(".") ? dest : child(dest,relative);
        File log=new File(stage,"thread.jsonl"), prepared=new File(stage,"prepared.jsonl");
        String date=rewriteLog(log,prepared,cwd,sourceId,id,owner);
        String logPath=owner==AgentSection.CLAUDE ? ".claude/projects/"+cwd.getPath().replaceAll("[^a-zA-Z0-9]","-")+"/"+id+".jsonl" :
            ".codex/sessions/"+date.replace('-','/')+"/rollout-"+date+"T00-00-00-"+id+".jsonl";
        File transcript=child(privateHome,logPath);
        if(!dest.exists()) {
            File repo=new File(stage,"repo"); mkdir(repo);
            restoreRepo(meta,stage,repo);
            if(!relative.equals(".") && !child(repo,relative).isDirectory()) throw new IOException("The original session folder is missing from the restored repository.");
            Files.write(new File(repo,".git/work-everywhere-transfer").toPath(),hash.getBytes(StandardCharsets.UTF_8),StandardOpenOption.CREATE_NEW);
            Files.move(repo.toPath(),dest.toPath());
        }
        if(!transcript.exists()) {
            mkdir(transcript.getParentFile());
            Files.move(prepared.toPath(),transcript.toPath());
        }
        return new Imported(cwd,transcript,id,dest,hash);
    }
    private static boolean matchesArchive(File folder,String hash) throws IOException {
        return hash.equals(CleanerSources.marker(new File(folder,".git/work-everywhere-transfer")));
    }
    private static void discardStage(File stage) throws IOException {
        // A generated transaction directory under the private transfer cache. Never follow links.
        Files.walkFileTree(stage.toPath(),new SimpleFileVisitor<Path>() {
                @Override public FileVisitResult visitFile(Path p,BasicFileAttributes a) throws IOException {
                    Files.delete(p); return FileVisitResult.CONTINUE;
                }
                @Override public FileVisitResult postVisitDirectory(Path p,IOException e) throws IOException {
                    if(e!=null) throw e;
                    Files.delete(p); return FileVisitResult.CONTINUE;
                }
        });
    }
    private static boolean existingLog(File home,AgentSection agent,String id) throws IOException {
        String[] logs=agent==AgentSection.CLAUDE ? new String[]{".claude/projects"} : new String[]{".codex/sessions",".codex/archived_sessions"};
        for(String name:logs) {
            File root=child(home,name);
            if(root.isDirectory()) try(java.util.stream.Stream<Path> paths=Files.walk(root.toPath())) {
                if(paths.anyMatch(p -> p.getFileName().toString().endsWith(id+".jsonl"))) return true;
            }
        }
        return false;
    }
    private static String rewriteLog(File source,File dest,File cwd,String sourceId,String localId,AgentSection owner) throws Exception {
        boolean found=false;
        String date=null;
        try(InputStream in=new BufferedInputStream(new FileInputStream(source));
            BufferedWriter out=Files.newBufferedWriter(dest.toPath(),StandardCharsets.UTF_8)) {
            ByteArrayOutputStream line=new ByteArrayOutputStream();
            for(int b;;) {
                b=in.read();
                if(b!=-1 && b!='\n') {
                    if(line.size()>=16*1024*1024) throw new IOException("A conversation history entry is too large.");
                    line.write(b); continue;
                }
                if(line.size()>0) {
                    JSONObject row=new JSONObject(line.toString("UTF-8"));
                    if(owner==AgentSection.CODEX) {
                        JSONObject payload=row.optJSONObject("payload");
                        if("session_meta".equals(row.optString("type"))) {
                            if(payload==null || !sourceId.equals(payload.optString("id"))) throw new IOException("The Codex conversation ID does not match.");
                            payload.put("id",localId);
                            if(sourceId.equals(payload.optString("session_id"))) payload.put("session_id",localId);
                            String timestamp=payload.optString("timestamp",row.optString("timestamp"));
                            if(timestamp.length()<10 || !timestamp.substring(0,10).matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) throw new IOException("Invalid Codex conversation date.");
                            date=timestamp.substring(0,10); found=true; payload.put("cwd",cwd.getPath());
                            if(payload.has("runtime_workspace_roots")) payload.put("runtime_workspace_roots",new JSONArray().put(cwd.getPath()));
                        } else if("turn_context".equals(row.optString("type")) && payload!=null) {
                            payload.put("cwd",cwd.getPath());
                            if(payload.has("runtime_workspace_roots")) payload.put("runtime_workspace_roots",new JSONArray().put(cwd.getPath()));
                        }
                    } else if(sourceId.equals(row.optString("sessionId"))) {
                        found=true;
                        row.put("sessionId",localId);
                        if(row.has("cwd")) row.put("cwd",cwd.getPath());
                    }
                    out.write(row.toString()); out.newLine(); line.reset();
                }
                if(b==-1) break;
            }
        }
        if(!found) throw new IOException("The conversation history does not contain the selected session.");
        return date;
    }
    private void restoreRepo(JSONObject meta,File stage,File repo) throws Exception {
        GitWorktree git=new GitWorktree(repo,executable,environment);
        String branch=meta.getString("branch"), head=meta.getString("head");
        String format=meta.optString("object_format","sha1");
        if(!format.equals("sha1") && !format.equals("sha256")) throw new IOException("Unsupported Git object format.");
        git.command("init","--quiet","--object-format="+format);
        if(!branch.isEmpty()) {
            git.command("check-ref-format","--branch",branch);
            git.command("symbolic-ref","HEAD","refs/heads/"+branch);
        }
        File bundle=new File(stage,"history.bundle");
        if(!head.isEmpty()) {
            if(!head.matches(format.equals("sha1") ? "[a-f0-9]{40}" : "[a-f0-9]{64}")) throw new IOException("Invalid source commit.");
            git.command("-c","fetch.fsckObjects=true","fetch","--no-tags","--",bundle.getPath(),"HEAD");
            if(!head.equals(git.command("rev-parse","FETCH_HEAD").output.trim())) throw new IOException("HEAD does not match the manifest.");
            if(branch.isEmpty()) git.command("update-ref","--no-deref","HEAD",head);
            git.command("reset","--hard",head);
        }
        File staged=new File(stage,"staged.patch"), working=new File(stage,"working.patch");
        if(!staged.isFile() || !working.isFile()) throw new IOException("The transfer archive is missing a patch.");
        if(staged.length()>0) git.command("apply","--index","--binary","--whitespace=nowarn","--",staged.getPath());
        if(working.length()>0) git.command("apply","--binary","--whitespace=nowarn","--",working.getPath());
        JSONArray intent=meta.optJSONArray("intent");
        if(intent!=null) for(int i=0;i<intent.length();i++) {
            String name=intent.getString(i);
            child(repo,name);
            git.command("add","--intent-to-add","--",name);
        }
        File extras=new File(stage,"untracked");
        if(extras.isDirectory()) Files.walkFileTree(extras.toPath(),new SimpleFileVisitor<Path>() {
            @Override public FileVisitResult visitFile(Path p,BasicFileAttributes attrs) throws IOException {
                File target=child(repo,extras.toPath().relativize(p).toString().replace(File.separatorChar,'/'));
                mkdir(target.getParentFile()); Files.copy(p,target.toPath());
                return FileVisitResult.CONTINUE;
            }
        });
        JSONArray executables=meta.optJSONArray("executables");
        if(executables!=null) for(int i=0;i<executables.length();i++) {
            String name=executables.getString(i);
            if(!child(extras,name).isFile() || !child(repo,name).setExecutable(true,true))
                throw new IOException("Could not restore executable permissions.");
        }
        String origin=meta.optString("origin"), upstream=meta.optString("upstream"), sha=meta.optString("upstream_sha");
        if(!origin.isEmpty()) {
            if(!origin.matches("https://github\\.com/[\\w.-]+/[\\w.-]+\\.git")) throw new IOException("Invalid GitHub remote.");
            git.command("remote","add","origin",origin);
            if(!upstream.isEmpty() && !branch.isEmpty()) {
                if(!upstream.startsWith("refs/remotes/origin/")) throw new IOException("Invalid upstream.");
                git.command("check-ref-format",upstream);
                if(!sha.isEmpty()) {
                    git.command("fetch","--no-tags","--",bundle.getPath(),upstream+":"+upstream);
                    if(!sha.equals(git.command("rev-parse","--verify",upstream).output.trim())) throw new IOException("Upstream commit does not match.");
                }
                git.command("config","branch."+branch+".remote","origin");
                git.command("config","branch."+branch+".merge","refs/heads/"+upstream.substring("refs/remotes/origin/".length()));
            }
        }
    }
}
