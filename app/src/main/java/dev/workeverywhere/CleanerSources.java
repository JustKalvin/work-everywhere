package dev.workeverywhere;

import android.content.*;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.provider.DocumentsContract;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;

/** Provenance lives outside the worktree so that a remaining ZIP can still be identified after a deletion. */
final class CleanerSources {
    static final String CLONE = "clone:", IMPORT = "import:", ARCHIVE = "archive:";
    final Context context;
    final SharedPreferences records;
    CleanerSources(Context context) {
        this.context = context.getApplicationContext();
        records = context.getSharedPreferences("cleaner-sources", 0);
    }

    String cloneTicket(File target) {
        String key = CLONE + target.getAbsolutePath();
        String ticket = records.getString(key, null);
        if (ticket == null) {
            ticket = UUID.randomUUID().toString();
            records.edit().putString(key,ticket).apply();
        }
        return ticket;
    }

    void registerEarlierClone(File root) throws IOException {
        root = root.getCanonicalFile();
        if(!isEarlierClone(root)) throw new IOException("Choose a Git repository with a clone record in its reflog.");
        File git = new File(root,".git");
        File marker = new File(git,"work-everywhere-clone");
        String ticket = cloneTicket(root);
        if (!ticket.equals(marker(marker))) Files.write(marker.toPath(),ticket.getBytes(StandardCharsets.US_ASCII),StandardOpenOption.CREATE_NEW);
    }
    static boolean isEarlierClone(File root) {
        File log=new File(root,".git/logs/HEAD");
        try {
            if(!log.isFile() || !plain(log)) return false;
            try(BufferedReader reader=Files.newBufferedReader(log.toPath(),StandardCharsets.UTF_8)) {
                String first=reader.readLine();
                return first!=null && first.contains("\tclone: from ");
            }
        } catch(IOException ignored) { return false; }
    }

    void recordImport(File root, String hash, Uri source) {
        records.edit().putString(IMPORT + hash,root.getAbsolutePath())
            .putString(ARCHIVE + source,hash).apply();
    }
    static void retain(Context context,Uri uri,int flags) {
        int access=flags & (Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        if(uri!=null && access!=0) try { context.getContentResolver().takePersistableUriPermission(uri,access); }
        catch(SecurityException ignored) { /* Some providers only grant temporary access. */ }
    }
    static boolean plain(File file) throws IOException {
        return file.getAbsoluteFile().equals(file.getCanonicalFile()) && !Files.isSymbolicLink(file.toPath());
    }
    static String marker(File file) throws IOException {
        if (!plain(file) || !file.isFile() || file.length()>100) return "";
        return new String(Files.readAllBytes(file.toPath()),StandardCharsets.US_ASCII).trim();
    }
    static String fingerprint(InputStream source) throws IOException {
        if(source==null) throw new IOException("Could not read the archive.");
        try(InputStream in=source) {
            MessageDigest digest=MessageDigest.getInstance("SHA-256");
            byte[] buffer=new byte[65536];
            for(int n;(n=in.read(buffer))!=-1;) digest.update(buffer,0,n);
            StringBuilder out=new StringBuilder();
            for(byte b:digest.digest()) out.append(String.format(Locale.ROOT,"%02x",b));
            return out.toString();
        } catch(NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
    File localFile(Uri uri) throws IOException {
        if("file".equals(uri.getScheme())) return new File(java.net.URI.create(uri.toString()));
        String provider=uri.getAuthority();
        if(!localProvider(uri) || !DocumentsContract.isDocumentUri(context,uri)) return null;
        String id=DocumentsContract.getDocumentId(uri);
        File primary=Environment.getExternalStorageDirectory().getCanonicalFile();
        List<File> volumes=new ArrayList<>(); volumes.add(primary);
        for(File dir:context.getExternalFilesDirs(null)) {
            if(dir==null) continue;
            String path=dir.getCanonicalPath(),end="/Android/data/"+context.getPackageName()+"/files";
            if(path.endsWith(end)) volumes.add(new File(path.substring(0,path.length()-end.length())));
        }
        File path=null;
        if("com.android.externalstorage.documents".equals(provider)) {
            String[] parts=id.split(":",2);
            if(parts.length==2) for(File vol:volumes) {
                if((parts[0].equals("primary") && vol.equals(primary)) || parts[0].equalsIgnoreCase(vol.getName()))
                    path=new File(vol,parts[1]);
            }
        } else if(id.startsWith("raw:")) path=new File(id.substring(4));
        else try(Cursor c=context.getContentResolver().query(uri,new String[]{"_data"},null,null,null)) {
            if(c!=null && c.moveToFirst() && !c.isNull(0)) path=new File(c.getString(0));
        } catch(RuntimeException ignored) { }
        if(path!=null && plain(path)) for(File vol:volumes)
            if(path.toPath().startsWith(vol.toPath()) && !path.equals(vol)) return path;
        return null;
    }
    static Uri fileUri(File file) { return Uri.parse(file.toURI().toASCIIString()); }
    static boolean localProvider(Uri uri) {
        return Arrays.asList("com.android.externalstorage.documents","com.android.providers.downloads.documents",
            "com.android.providers.media.documents").contains(uri.getAuthority());
    }

    Archive describe(Uri uri,String hash) {
        String name=uri.getLastPathSegment();
        long size=0;
        try {
            File local=localFile(uri);
            if(local!=null) name=local.getName();
            if(local!=null && plain(local) && local.isFile() && local.canRead() && local.getParentFile().canWrite())
                return new Archive(uri,hash,local.getName(),local.length(),true,local);
            if("content".equals(uri.getScheme())) {
                String[] columns={DocumentsContract.Document.COLUMN_DISPLAY_NAME,DocumentsContract.Document.COLUMN_SIZE,DocumentsContract.Document.COLUMN_FLAGS};
                try(Cursor cursor=context.getContentResolver().query(uri,columns,null,null,null)) {
                    if(cursor!=null && cursor.moveToFirst()) {
                        name=cursor.getString(0); size=cursor.getLong(1);
                        boolean write=context.checkCallingOrSelfUriPermission(uri,Intent.FLAG_GRANT_WRITE_URI_PERMISSION)==PackageManager.PERMISSION_GRANTED;
                        boolean delete=(cursor.getInt(2) & DocumentsContract.Document.FLAG_SUPPORTS_DELETE)!=0;
                        return new Archive(uri,hash,name,size,localProvider(uri) && write && delete,null);
                    }
                }
            }
        } catch(IOException | RuntimeException ignored) { /* A provider or volume may be offline. */ }
        Archive a=new Archive(uri,hash,name,size,false,null);
        try {
            File f=localFile(uri);
            a.missing=f!=null && f.getParentFile().canRead() && Files.notExists(f.toPath(),LinkOption.NOFOLLOW_LINKS);
        } catch(IOException | RuntimeException ignored) { }
        return a;
    }

    final class Archive {
        final Uri uri;
        final String hash,name;
        final long size;
        final boolean writable;
        boolean missing;
        final File file;
        Archive(Uri uri,String hash,String name,long size,boolean writable,File file) {
            this.uri=uri; this.hash=hash; this.name=name; this.size=size; this.writable=writable; this.file=file;
        }
        String key() {
            try {
                File local=localFile(uri);
                if(local!=null) return "zip:"+local;
            } catch(IOException ignored) { }
            return "zip:"+uri;
        }
        void verify() throws IOException {
            if(!writable || (file!=null && !plain(file))) throw new IOException("Archive access changed: "+name);
            String actual=fingerprint(file==null ? context.getContentResolver().openInputStream(uri) : Files.newInputStream(file.toPath(),LinkOption.NOFOLLOW_LINKS));
            if(!hash.equals(actual)) throw new IOException("Archive contents changed: "+name);
        }
        void delete() throws IOException {
            verify();
            if(file!=null) Files.delete(file.toPath());
            else if(!DocumentsContract.deleteDocument(context.getContentResolver(),uri)) throw new IOException("The provider could not delete "+name);
            SharedPreferences.Editor edit=records.edit().putBoolean("removed:"+hash,true);
            for(Map.Entry<String,?> r:records.getAll().entrySet()) {
                if(!r.getKey().startsWith(ARCHIVE) || !hash.equals(r.getValue())) continue;
                Uri other=Uri.parse(r.getKey().substring(ARCHIVE.length()));
                if(other.equals(uri) || describe(other,hash).key().equals(key())) {
                    edit.remove(r.getKey());
                    if("content".equals(other.getScheme())) {
                        try { context.getContentResolver().releasePersistableUriPermission(other,
                                Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION); }
                        catch(SecurityException ignored) { /* The provider may already have revoked access. */ }
                    }
                }
            }
            edit.apply();
        }
    }
}
