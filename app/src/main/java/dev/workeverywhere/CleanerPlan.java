package dev.workeverywhere;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import static dev.workeverywhere.CleanerInventory.*;

/** Expand explicit selections in one direction only: selecting every conversation never selects its folder. */
final class CleanerPlan {
    final List<Item> targets=new ArrayList<>();
    final List<String> warnings=new ArrayList<>();
    final List<Integer> close=new ArrayList<>();
    final Map<String,String> signature=new TreeMap<>();
    long bytes,possibleExtraBytes;
    CleanerPlan(CleanerInventory inventory,Set<String> selected,RuntimeFiles runtime) throws IOException {
        Set<File> roots=new HashSet<>();
        for(String key:selected) {
            Item item=inventory.items.get(key);
            if(item==null || !item.enabled) throw new IOException("A selected item is unavailable. Refresh and review your selection.");
            if(item.kind==Kind.FOLDER) roots.add(item.path);
        }
        for(Item i:inventory.items.values()) {
            boolean contained=i.path!=null && underneath(i.path,roots);
            if(i.kind==Kind.ARCHIVE && contained && !selected.contains(i.key))
                throw new IOException("This folder contains the import archive "+i.path+". Select its ZIP explicitly to delete both.");
            if(!selected.contains(i.key) && !(i.kind!=Kind.ARCHIVE && (contained || underneath(i.group.root,roots)))) continue;
            if(!i.enabled) throw new IOException("Cannot inspect "+i.label);
            targets.add(i);
            if(i.kind==Kind.TERMINAL) close.add(i.terminal);
            if(i.kind==Kind.FOLDER) {
                if(roots.stream().noneMatch(r->!r.equals(i.path) && i.path.toPath().startsWith(r.toPath()))) bytes+=i.bytes;
                gitWarnings(i,runtime);
            } else if(!contained || i.kind==Kind.ARCHIVE) {
                if(i.kind!=Kind.ARCHIVE || !contained) bytes+=i.bytes;
            }
        }
        for(Item history:new ArrayList<>(targets)) if(history.kind==Kind.SESSION) {
            for(Item live:inventory.items.values()) {
                if(live.kind!=Kind.TERMINAL || live.agent!=history.agent || close.contains(live.terminal)) continue;
                if(!live.thread.isEmpty() && live.thread.equals(history.thread)) {
                    targets.add(live); close.add(live.terminal);
                } else if(live.thread.isEmpty() && live.group==history.group) {
                    throw new IOException("An open terminal may be using this history. Select "+live.label+" as well, or close it before deleting the session.");
                }
            }
        }
        for(Item item:targets) signature.put(item.key,item.proof+"|"+item.stamp+"|"+item.bytes+"|"+item.label);
        // Some local document providers conceal the filesystem path. Match bytes to protect embedded ZIPs too.
        for(Item archive:inventory.items.values()) if(archive.kind==Kind.ARCHIVE && archive.path==null && !roots.isEmpty()) {
            boolean[] covered={false};
            for(File root:roots) Files.walkFileTree(root.toPath(),new SimpleFileVisitor<Path>() {
                @Override public FileVisitResult visitFile(Path p,BasicFileAttributes a) throws IOException {
                    if(a.isRegularFile() && (archive.bytes<=0 || a.size()==archive.bytes)
                            && CleanerSources.fingerprint(Files.newInputStream(p)).equals(archive.proof)) {
                        if(!selected.contains(archive.key)) throw new IOException("A file in this folder matches "+archive.label+". Select the ZIP explicitly or move the matching file outside the folder.");
                        covered[0]=true;
                    }
                    return FileVisitResult.CONTINUE;
                }
            });
            if(covered[0]) { bytes-=archive.bytes; possibleExtraBytes+=archive.bytes; }
        }
        Collections.sort(warnings);
    }
    static boolean underneath(File file,Collection<File> roots) {
        for(File root:roots) if(file.toPath().startsWith(root.toPath())) return true;
        return false;
    }
    private void gitWarnings(Item folder,RuntimeFiles runtime) throws IOException {
        File linked=new File(folder.path,".git/worktrees");
        if(linked.exists()) {
            String[] entries=linked.list();
            if(entries==null || entries.length>0) throw new IOException(folder.path+" has linked Git worktrees. Remove them from Git before deleting this repository.");
        }
        GitWorktree git=runtime==null?new GitWorktree(folder.path,"git",null):GitWorktree.android(runtime,folder.path);
        try {
            if(!git.changes().isEmpty()) warnings.add(folder.path+": contains uncommitted changes.");
            if(git.run(1024,"show-ref","--verify","--quiet","refs/stash").code==0) warnings.add(folder.path+": contains a local Git stash.");
            GitWorktree.Result commits=git.run(1024,"rev-list","--count","--branches","HEAD","--not","--remotes");
            if(commits.code!=0) warnings.add(folder.path+": could not verify pushed commits.");
            else if(!commits.output.trim().equals("0")) warnings.add(folder.path+": "+commits.output.trim()+" commit(s) absent from local remote-tracking refs.");
        } catch(IOException e) { warnings.add(folder.path+": Git status could not be verified."); }
    }
    boolean matches(CleanerPlan other) { return signature.equals(other.signature) && warnings.equals(other.warnings); }
    boolean matchesClosed(CleanerPlan other) {
        Map<String,String> files=new TreeMap<>(signature);
        for(int id:close) files.remove("terminal:"+id);
        return other.close.isEmpty() && files.equals(other.signature) && warnings.equals(other.warnings);
    }

    void deleteFiles(CleanerSources sources,File home) throws IOException {
        for(Item i:targets) if(i.kind==Kind.ARCHIVE) i.archive.delete();
        for(Item i:targets) if(i.kind==Kind.SESSION) {
            if(!CleanerSources.plain(i.path)) throw new IOException("Session path changed: "+i.path);
            CleanerHistory.prepareRemoval(sources,home,i);
            if(i.sidecar!=null) deleteTree(i.sidecar);
            Files.delete(i.path.toPath());
        }
        List<Item> folders=new ArrayList<>();
        for(Item i:targets) if(i.kind==Kind.FOLDER) folders.add(i);
        folders.sort(Comparator.comparingInt((Item i)->i.path.toPath().getNameCount()).reversed());
        for(Item i:folders) {
            File marker=new File(i.path,i.group.imported()?".git/work-everywhere-transfer":".git/work-everywhere-clone");
            if(!CleanerSources.plain(i.path) || !i.proof.equals(CleanerSources.marker(marker))) throw new IOException("Repository identity changed: "+i.path);
            // Retain the marker until all repository contents have gone so a partial deletion remains retryable.
            File git=marker.getParentFile();
            deleteExcept(i.path,git);
            deleteExcept(git,marker);
            Files.delete(marker.toPath());
            try { Files.delete(git.toPath()); Files.delete(i.path.toPath()); }
            catch(IOException failure) {
                if(i.path.isDirectory() && CleanerSources.plain(i.path)) {
                    Files.createDirectories(git.toPath());
                    Files.write(marker.toPath(),i.proof.getBytes(java.nio.charset.StandardCharsets.US_ASCII),StandardOpenOption.CREATE_NEW);
                }
                throw failure;
            }
            if(!i.group.imported()) sources.records.edit().remove(CleanerSources.CLONE+i.path).apply();
        }
    }
    private static void deleteExcept(File directory,File keep) throws IOException {
        if(!CleanerSources.plain(directory)) throw new IOException("Folder path changed: "+directory);
        try(DirectoryStream<Path> children=Files.newDirectoryStream(directory.toPath())) {
            for(Path child:children) if(!child.equals(keep.toPath())) {
                if(Files.isDirectory(child,LinkOption.NOFOLLOW_LINKS)) deleteTree(child.toFile());
                else Files.delete(child);
            }
        }
    }
    private static void deleteTree(File root) throws IOException {
        if(!CleanerSources.plain(root)) throw new IOException("Folder path changed: "+root);
        Files.walkFileTree(root.toPath(),new SimpleFileVisitor<Path>() {
            @Override public FileVisitResult preVisitDirectory(Path p,BasicFileAttributes attrs) throws IOException {
                if(!CleanerSources.plain(p.toFile())) throw new IOException("Folder path changed: "+p);
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFile(Path p,BasicFileAttributes attrs) throws IOException {
                if(!CleanerSources.plain(p.getParent().toFile())) throw new IOException("Folder path changed: "+p.getParent());
                Files.delete(p); return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult postVisitDirectory(Path p,IOException error) throws IOException {
                if(error!=null) throw error;
                Files.delete(p); return FileVisitResult.CONTINUE;
            }
        });
    }
}
