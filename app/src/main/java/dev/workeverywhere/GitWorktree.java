package dev.workeverywhere;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** All paths returned by Git are relative to this repository's top level. */
final class GitWorktree {
    final File dir;
    final String executable;
    final String[] environment;
    private static final int LIST_LIMIT = 8 * 1024 * 1024;
    GitWorktree(File dir,String executable,String[] environment) {
        this.dir = dir; this.executable = executable; this.environment = environment;
    }
    static GitWorktree android(RuntimeFiles runtime, File dir) {
        return new GitWorktree(dir,new File(runtime.prefix,"bin/git").getPath(),runtime.environment());
    }
    GitWorktree root() throws IOException {
        return new GitWorktree(new File(command("rev-parse","--show-toplevel").output.trim()),executable,environment);
    }
    static final class Result {
        final int code;
        final String output, error;
        Result(int code,String output,String error) { this.code=code; this.output=output; this.error=error; }
    }
    private static byte[] read(InputStream input,int limit) throws IOException {
        try (InputStream in=input; ByteArrayOutputStream out=new ByteArrayOutputStream()) {
            byte[] buf=new byte[8192]; int n;
            while ((n=in.read(buf,0,Math.min(buf.length,limit-out.size())))>0) {
                out.write(buf,0,n);
                if (out.size()==limit) break;
            }
            return out.toByteArray();
        }
    }
    Result run(int limit,String... args) throws IOException {
        List<String> command=new ArrayList<>(Arrays.asList(executable,"--no-pager","--no-optional-locks","--literal-pathspecs","-c","color.ui=never"));
        Collections.addAll(command,args);
        ProcessBuilder builder=new ProcessBuilder(command).directory(dir);
        if (environment!=null) {
            builder.environment().clear();
            for (String pair:environment) {
                int sep=pair.indexOf('=');
                builder.environment().put(pair.substring(0,sep),pair.substring(sep+1));
            }
        }
        builder.environment().put("GIT_TERMINAL_PROMPT","0");
        Process process=builder.start();
        ByteArrayOutputStream error=new ByteArrayOutputStream();
        Thread drain=new Thread(() -> {
            try (InputStream in=process.getErrorStream()) {
                byte[] buf=new byte[4096]; int n;
                while ((n=in.read(buf))!=-1) error.write(buf,0,Math.min(n,8192-error.size()));
            } catch (IOException ignored) { }
        },"git-stderr");
        drain.start();
        try {
            process.getOutputStream().close();
            byte[] bytes=read(process.getInputStream(),limit+1);
            if (bytes.length>limit) {
                process.destroyForcibly();
                if (limit==LIST_LIMIT) throw new IOException("Daftar Git terlalu besar untuk ditampilkan.");
                return new Result(0,new String(bytes,0,limit,StandardCharsets.UTF_8)+"\n… Pratinjau dipotong.","");
            }
            int code=process.waitFor();
            drain.join();
            return new Result(code,new String(bytes,StandardCharsets.UTF_8),error.toString("UTF-8").trim());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Operasi Git terputus.",e);
        } finally { process.destroy(); }
    }
    Result command(String... args) throws IOException {
        Result result=run(LIST_LIMIT,args);
        if (result.code!=0) throw new IOException(result.error.isEmpty() ? "Git gagal ("+result.code+")." : result.error);
        return result;
    }
    enum Group {
        STAGED("Staged"), UNSTAGED("Unstaged"), UNTRACKED("Untracked"), CONFLICT("Konflik"), COMMIT("Commit");
        private final String label;
        Group(String label) { this.label=label; }
        public String toString() { return label; }
    }
    static final class Change {
        final Group group;
        final String kind, path, from;
        Change(Group group,String kind,String path,String from) {
            this.group=group; this.kind=kind; this.path=path; this.from=from;
        }
        public String toString() { return kind+"   "+(from==null ? path : from+" → "+path); }
    }
    List<Change> changes() throws IOException {
        String[] entries=command("status","--porcelain=v1","-z","--untracked-files=all").output.split("\0");
        List<Change> changes=new ArrayList<>();
        for (int i=0;i<entries.length;i++) {
            String record=entries[i];
            if (record.isEmpty()) continue;
            char x=record.charAt(0), y=record.charAt(1);
            String path=record.substring(3);
            String from=("RC".indexOf(x)>=0 || "RC".indexOf(y)>=0) ? entries[++i] : null;
            if (x=='?') changes.add(new Change(Group.UNTRACKED,"?",path,null));
            else if (x=='U' || y=='U' || (x==y && (x=='D' || x=='A'))) {
                changes.add(new Change(Group.CONFLICT,record.substring(0,2),path,null));
            }
            else {
                if (x!=' ') changes.add(new Change(Group.STAGED,String.valueOf(x),path,from));
                if (y!=' ') changes.add(new Change(Group.UNSTAGED,String.valueOf(y),path,"RC".indexOf(y)>=0 ? from : null));
            }
        }
        return changes;
    }
    String diff(Change change) throws IOException {
        List<String> args=new ArrayList<>(Arrays.asList("diff","--no-color","--no-ext-diff","--no-textconv"));
        if (change.group==Group.STAGED) args.add("--cached");
        if (change.group==Group.CONFLICT) args.add("--cc");
        boolean untracked=change.group==Group.UNTRACKED;
        if (untracked) Collections.addAll(args,"--no-index","--","/dev/null",change.path);
        else addPaths(args,change);
        return patch(args,untracked);
    }
    private static void addPaths(List<String> args,Change change) {
        args.add("--");
        if (change.from!=null) args.add(change.from);
        args.add(change.path);
    }
    private String patch(List<String> args,boolean allowDifferent) throws IOException {
        Result result=run(256*1024,args.toArray(new String[0]));
        if (result.code!=0 && !(allowDifferent && result.code==1)) throw new IOException(result.error);
        return result.output.isEmpty() ? "Tidak ada perbedaan teks." : result.output;
    }

    static final int PAGE_SIZE=30;
    static final class Commit {
        final String id,title,author,date,status;
        Commit(String id,String title,String author,String date,String status) {
            this.id=id; this.title=title; this.author=author; this.date=date; this.status=status;
        }
        public String toString() { return title+"\n"+id.substring(0,8)+"  ·  "+author+"  ·  "+date+"\n"+status; }
    }
    String branch() throws IOException {
        Result branch=run(4096,"symbolic-ref","--quiet","--short","HEAD");
        return branch.code==0 ? branch.output.trim() : "Detached HEAD";
    }
    String upstream() throws IOException {
        String branch=branch();
        String ref=command("for-each-ref","--format=%(refname:short)%00%(upstream:short)","refs/heads/"+branch).output;
        for(String row:ref.split("\n")) {
            String[] fields=row.split("\0",-1);
            if(fields.length==2 && !fields[1].isEmpty() && fields[0].equals(branch)) {
                return run(4096,"rev-parse","--verify","@{upstream}^{commit}").code==0 ?
                    fields[1] : "Upstream belum tersedia · "+fields[1];
            }
        }
        return "Upstream belum diatur";
    }
    List<Commit> history(int offset) throws IOException {
        List<Commit> result=new ArrayList<>();
        if (run(4096,"rev-parse","--verify","HEAD").code!=0) return result;
        String tip=run(4096,"rev-parse","--verify","@{upstream}^{commit}").output.trim();
        String label=upstream();
        String[] fields=command("log","-z","--format=%H%x00%s%x00%an%x00%as","--skip="+offset,"-n"+PAGE_SIZE,"HEAD","--").output.split("\0",-1);
        for (int i=0; i+3<fields.length; i+=4) {
            String status=label;
            if (!tip.isEmpty()) {
                Result ancestor=run(4096,"merge-base","--is-ancestor",fields[i],tip);
                if (ancestor.code>1) throw new IOException(ancestor.error);
                status=(ancestor.code==0 ? "Ada di " : "Lokal · belum ada di ")+label;
            }
            result.add(new Commit(fields[i],fields[i+1],fields[i+2],fields[i+3],status));
        }
        return result;
    }
    private List<String> commitArgs(String id) {
        return new ArrayList<>(Arrays.asList("show","--format=","--root","--diff-merges=first-parent",
            "--no-ext-diff","--no-textconv","--find-renames",id));
    }
    List<Change> files(String id) throws IOException {
        List<String> args=commitArgs(id);
        args.add("--name-status"); args.add("-z"); args.add("--");
        String[] fields=command(args.toArray(new String[0])).output.split("\0");
        List<Change> result=new ArrayList<>();
        for(int i=0;i+1<fields.length;) {
            String kind=fields[i++], first=fields[i++];
            if(kind.startsWith("R") || kind.startsWith("C")) result.add(new Change(Group.COMMIT,kind,fields[i++],first));
            else result.add(new Change(Group.COMMIT,kind,first,null));
        }
        return result;
    }
    String commitDiff(String id,Change change) throws IOException {
        List<String> args=commitArgs(id);
        addPaths(args,change);
        return patch(args,false);
    }
}
