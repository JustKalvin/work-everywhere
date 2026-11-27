package dev.workeverywhere;

import android.content.*;
import android.graphics.*;
import android.util.Base64;
import com.google.zxing.*;
import com.google.zxing.common.HybridBinarizer;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.UUID;

/** Uses disposable preferences and files in the acceptance directory, even on a paired phone. */
final class WifiAcceptance {
    static void run(Context real, File scratch, String png) throws Exception {
        String preferences = "wifi-proof-" + UUID.randomUUID();
        Context context = new ContextWrapper(real) {
            @Override public File getFilesDir() { return scratch; }
            @Override public SharedPreferences getSharedPreferences(String name,int mode) {
                return real.getSharedPreferences(preferences,mode);
            }
        };
        try {
            byte[] bytes = Base64.decode(png,Base64.DEFAULT);
            Bitmap image = BitmapFactory.decodeByteArray(bytes,0,bytes.length);
            int w=image.getWidth(), h=image.getHeight();
            int[] pixels=new int[w*h];
            image.getPixels(pixels,0,w,0,0,w,h);
            String qr=new MultiFormatReader().decode(new BinaryBitmap(new HybridBinarizer(
                    new RGBLuminanceSource(w,h,pixels)))).getText();
            JSONObject wrong=new JSONObject(qr).put("certSha256",new String(new char[64]).replace('\0','0'));
            try {
                WifiPeer.pair(context,wrong.toString());
                throw new AssertionError("Unexpected certificate accepted");
            } catch (javax.net.ssl.SSLException expected) { /* credentials are never sent */ }
            WifiPeer.pair(context,qr);
            WifiPeer peer=WifiPeer.current(context);
            File shared=new File(scratch,"received");
            File session=new File(shared,"wireless-smoke.we-session.zip");
            for (int i=0;i<20 && !session.exists();i++) {
                WifiSync.sync(context,peer,shared);
                if (!session.exists()) Thread.sleep(500);
            }
            if (!session.isFile()) throw new IOException("Session archive was not received.");
            try (java.util.zip.ZipFile zip=new java.util.zip.ZipFile(session)) {
                if (zip.getEntry("manifest.json")==null) throw new IOException("Invalid synthetic departure.");
            }
            File directory=peer.directory(context);
            RuntimeFiles runtime=new RuntimeFiles(real);
            File home=new File(scratch,"home");
            SessionTransfer.Imported imported;
            try (InputStream in=new FileInputStream(session)) {
                imported=new SessionTransfer(home,runtime.prefix+"/bin/git",runtime.environment()).restore(in,AgentSection.CODEX);
            }
            Files.write(new File(imported.folder,"wifi.txt").toPath(),"phone edit\n".getBytes(StandardCharsets.UTF_8));
            File script=new File(scratch,"export-phone.sh");
            try (InputStream in=real.getAssets().open("move-session-to-laptop/scripts/export-phone.sh")) {
                Files.copy(in,script.toPath());
            }
            String exported=runExport(runtime,script,imported,home);
            String request=java.util.Arrays.stream(exported.split("\n")).filter(s->s.startsWith("READY ")).findFirst().get().substring(6).trim();
            File returned=new File(directory,request+".we-return.zip");
            WifiSync.sync(context,peer,shared);
            if (!new File(directory,returned.getName()+".sent").exists()) throw new IOException("Return ZIP not verified.");
            File review=null;
            for (int i=0;i<80 && review==null;i++) {
                WifiSync.sync(context,peer,shared);
                File[] reviews=directory.listFiles((dir,name)->name.startsWith(request+".review."));
                if (reviews!=null && reviews.length>0) review=reviews[0]; else Thread.sleep(500);
            }
            if (review==null) throw new IOException("Missing review for "+request);
            String text=new String(Files.readAllBytes(review.toPath()),StandardCharsets.UTF_8);
            if (!text.contains("Mode: conflict") || !text.contains("wifi.txt")) throw new IOException("Expected test conflict.");
            String plan=java.util.Arrays.stream(text.split("\n")).filter(s->s.startsWith("PLAN ")).findFirst().get().substring(5);
            runExport(runtime,script,imported,home,"--approve",request,plan);
            File receipt=new File(directory,request+".done.txt");
            for (int i=0;i<80 && !receipt.isFile();i++) {
                WifiSync.sync(context,peer,shared);
                if (!receipt.isFile()) Thread.sleep(500);
            }
            if (!receipt.isFile() || !new String(Files.readAllBytes(receipt.toPath()),StandardCharsets.UTF_8)
                    .contains("codex resume")) throw new IOException("Missing final resume receipt.");
        } finally { real.deleteSharedPreferences(preferences); }
    }
    private static String runExport(RuntimeFiles r,File script,SessionTransfer.Imported session,File home,String... args) throws Exception {
        java.util.List<String> cmd=new java.util.ArrayList<>(java.util.Arrays.asList(r.prefix+"/bin/bash",script.toString(),"--current","codex","--wifi"));
        java.util.Collections.addAll(cmd,args);
        ProcessBuilder p=new ProcessBuilder(cmd).directory(session.folder).redirectErrorStream(true);
        p.environment().clear();
        for (String entry:r.environment()) {
            int split=entry.indexOf('=');
            p.environment().put(entry.substring(0,split),entry.substring(split+1));
        }
        p.environment().put("HOME",home.toString());
        p.environment().put("CODEX_HOME",new File(home,".codex").toString());
        p.environment().put("CODEX_THREAD_ID",session.id);
        p.environment().put("TMPDIR",home.toString());
        Process proc=p.start();
        StringBuilder log=new StringBuilder();
        try (BufferedReader lines=new BufferedReader(new InputStreamReader(proc.getInputStream()))) {
            for (String line;(line=lines.readLine())!=null;) log.append(line).append('\n');
        }
        if (proc.waitFor()!=0) throw new IOException("Session helper: "+log);
        return log.toString();
    }
}
