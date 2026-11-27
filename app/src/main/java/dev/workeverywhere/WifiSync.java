package dev.workeverywhere;

import android.content.Context;
import android.os.Environment;
import org.json.*;
import javax.net.ssl.HttpsURLConnection;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.concurrent.*;
import java.util.regex.Pattern;

/** Poll while the app's session service is running. Files are published only after verification. */
final class WifiSync {
    static final String UUID = "[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}";
    static final Pattern SESSION = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,150}\\.we-session\\.zip");
    static final Pattern RECEIPT = Pattern.compile(UUID + "\\.(done|blocked|conflict(?:\\.[0-9a-f]{12})?|review\\.[0-9a-f]{12})\\.txt");
    private static final Pattern APPROVAL = Pattern.compile(UUID + "\\.approve\\.[0-9a-f]{64}");
    private static final Pattern READY = Pattern.compile(UUID + "\\.we-ready");
    private static final long MAX = 2L*1024*1024*1024;
    private final Context context;
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor();
    static volatile String status = "";

    WifiSync(Context context) { this.context = context.getApplicationContext(); }
    void start() { worker.scheduleWithFixedDelay(this::tick, 1, 7, TimeUnit.SECONDS); }
    void stop() { worker.shutdownNow(); }

    private void tick() {
        try {
            WifiPeer peer = WifiPeer.current(context);
            if (peer == null) return;
            sync(context,peer,new File(Environment.getExternalStorageDirectory(),"agent_sessions"));
            status = "Connected to " + peer.name + ".";
        } catch (Exception e) {
            status = "Wi-Fi transfer paused. " + e.getMessage();
        }
    }
    static void sync(Context context, WifiPeer peer, File shared) throws Exception {
        peer.publishMarker(context);
        File privateDir = peer.directory(context);
        File[] files = privateDir.listFiles();
        String error = null;
        // A failed download (e.g. shared storage is full) must not block a return or its approval.
        HttpsURLConnection list = peer.connection("/v1/files","GET",peer.token);
        JSONArray pending;
        try { pending = WifiPeer.json(list).getJSONArray("files"); } finally { list.disconnect(); }
        for (int i=0; i<pending.length(); i++) {
            JSONObject f = pending.getJSONObject(i);
            String name = f.getString("name");
            boolean session = SESSION.matcher(name).matches();
            if (!session && !RECEIPT.matcher(name).matches()) throw new IOException("Invalid incoming filename.");
            try { download(peer,session ? shared : privateDir,name,f.getLong("size"),f.getString("sha256")); }
            catch (IOException e) { error = name + ": " + e.getMessage(); }
        }
        if (files != null) for (File marker : files) {
            String name = marker.getName();
            File file;
            if (READY.matcher(name).matches()) file = new File(privateDir,name.replace(".we-ready",".we-return.zip"));
            else if (APPROVAL.matcher(name).matches()) file = marker;
            else continue;
            File sent = new File(privateDir,file.getName()+".sent");
            if (sent.exists()) continue;
            try {
                upload(peer,file);
                sent.createNewFile();
            } catch (IOException e) { error = file.getName() + ": " + e.getMessage(); }
        }
        if (error != null) throw new IOException(error);
    }
    private static String checksum(File file) throws IOException {
        MessageDigest hash = WifiPeer.sha256();
        try (InputStream in = new FileInputStream(file)) {
            byte[] block = new byte[65536];
            for (int n;(n=in.read(block))!=-1;) hash.update(block,0,n);
        }
        return WifiPeer.hex(hash.digest());
    }
    private static void upload(WifiPeer peer, File file) throws Exception {
        long size = file.length();
        if (size < 1 || size > MAX) throw new IOException("Missing or oversized transfer file.");
        HttpsURLConnection c = peer.connection("/v1/files/"+file.getName(),"PUT",peer.token);
        try {
            c.setRequestProperty("X-SHA256",checksum(file));
            c.setRequestProperty("Content-Type","application/octet-stream");
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode(size);
            try (InputStream in = new FileInputStream(file); OutputStream out = c.getOutputStream()) {
                byte[] buffer = new byte[65536];
                for (int n;(n=in.read(buffer))!=-1;) out.write(buffer,0,n);
            }
            if (!"verified".equals(WifiPeer.json(c).optString("status"))) throw new IOException("Upload not verified.");
        } finally { c.disconnect(); }
    }
    private static void download(WifiPeer peer, File folder, String name, long size, String digest) throws Exception {
        if (size < 1 || size > MAX || !digest.matches("[0-9a-f]{64}"))
            throw new IOException("Invalid transfer metadata.");
        Files.createDirectories(folder.toPath());
        File target = new File(folder,name);
        if (!target.exists()) {
            if (folder.getUsableSpace() < size) throw new IOException("Insufficient storage space.");
            Path partial = Files.createTempFile(folder.toPath(),".wifi-",".part");
            HttpsURLConnection c = peer.connection("/v1/files/"+name,"GET",peer.token);
            try {
                if (c.getResponseCode()!=200 || c.getContentLengthLong()!=size) throw new IOException("Incomplete download.");
                MessageDigest hash = WifiPeer.sha256();
                try (InputStream in=c.getInputStream(); FileOutputStream out=new FileOutputStream(partial.toFile())) {
                    byte[] block = new byte[65536];
                    long count=0;
                    for (int n;(n=in.read(block))!=-1;) {
                        count+=n;
                        if (count>size) throw new IOException("Unexpected file size.");
                        hash.update(block,0,n);
                        out.write(block,0,n);
                    }
                    if (count!=size || !digest.equals(WifiPeer.hex(hash.digest()))) throw new IOException("Checksum mismatch.");
                    out.getFD().sync();
                }
                Files.move(partial,target.toPath());
            } finally { c.disconnect(); Files.deleteIfExists(partial); }
        }
        if (target.length()!=size || !digest.equals(checksum(target)))
            throw new IOException("A different file already uses this name.");
        HttpsURLConnection ack = peer.connection("/v1/files/"+name+"/received","POST",peer.token);
        try {
            ack.setRequestProperty("X-SHA256",digest);
            if (!"verified".equals(WifiPeer.json(ack).optString("status"))) throw new IOException("Receipt not confirmed.");
        } finally { ack.disconnect(); }
    }
}
