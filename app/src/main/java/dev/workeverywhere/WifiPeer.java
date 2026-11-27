package dev.workeverywhere;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.util.Base64;
import org.json.JSONObject;
import javax.net.ssl.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;

/** The QR pins the certificate before credentials or session data leave this device. */
final class WifiPeer {
    final String host, pin, name, token;
    final int port;
    private final SSLSocketFactory sockets;

    private WifiPeer(String host, int port, String pin, String name, String token) throws Exception {
        if (!pin.matches("[0-9a-f]{64}") || port < 1 || port > 65535 || !isLan(host))
            throw new IOException("Invalid laptop address or certificate in pairing code.");
        this.host = host;
        this.port = port;
        this.name = name;
        this.pin = pin;
        this.token = token;
        X509TrustManager trust = new X509TrustManager() {
            public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
            public void checkClientTrusted(X509Certificate[] chain, String type) throws CertificateException {
                throw new CertificateException();
            }
            public void checkServerTrusted(X509Certificate[] chain, String type) throws CertificateException {
                if (chain == null || chain.length == 0 || !pin.equals(hex(sha256().digest(chain[0].getEncoded()))))
                    throw new CertificateException("Laptop certificate differs from the scanned QR.");
                chain[0].checkValidity();
            }
        };
        SSLContext tls = SSLContext.getInstance("TLS");
        tls.init(null, new TrustManager[]{trust}, null);
        sockets = tls.getSocketFactory();
    }

    static boolean isLan(String host) {
        if (host == null || !host.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}")) return false;
        try {
            InetAddress ip = InetAddress.getByName(host);
            return ip.getHostAddress().equals(host) && (ip.isSiteLocalAddress() || ip.isLinkLocalAddress());
        } catch (UnknownHostException e) { return false; }
    }

    static SharedPreferences settings(Context context) {
        return context.getSharedPreferences("wifi-laptop", Context.MODE_PRIVATE);
    }
    static WifiPeer current(Context context) throws Exception {
        SharedPreferences s = settings(context);
        if (!s.contains("token")) return null;
        return new WifiPeer(s.getString("host", ""), s.getInt("port", 0), s.getString("pin",""),
            s.getString("name","Laptop"), s.getString("token",""));
    }

    static String invitationName(String raw) throws Exception {
        JSONObject qr = invitation(raw);
        return qr.getString("laptop");
    }
    private static JSONObject invitation(String raw) throws Exception {
        if (raw == null || raw.length() > 2048) throw new IOException("Scan a Work Everywhere laptop QR.");
        JSONObject qr = new JSONObject(raw);
        if (!qr.getString("type").equals("work-everywhere.pair") || qr.getInt("version") != 1
                || !qr.getString("code").matches("[A-Za-z0-9_-]{43}") || qr.getString("laptop").trim().isEmpty())
            throw new IOException("Scan a Work Everywhere laptop QR.");
        if (qr.getLong("expiresAt") <= System.currentTimeMillis()/1000)
            throw new IOException("This QR has expired. Open Pair a phone.cmd again.");
        return qr;
    }

    static WifiPeer pair(Context context, String raw) throws Exception {
        JSONObject qr = invitation(raw);
        URI uri = new URI(qr.getString("url"));
        if (!"https".equals(uri.getScheme()) || !"/v1/pair".equals(uri.getRawPath()) ||
                uri.getUserInfo()!=null || uri.getRawQuery()!=null || uri.getRawFragment()!=null)
            throw new IOException("Invalid pairing URL.");
        byte[] random = new byte[32];
        new SecureRandom().nextBytes(random);
        String pin = qr.getString("certSha256");
        SharedPreferences s = settings(context);
        String token = Base64.encodeToString(random, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
        if (pin.equals(s.getString("pin",""))) token = s.getString("token",token);
        WifiPeer peer = new WifiPeer(uri.getHost(),uri.getPort(),pin,qr.getString("laptop"),token);
        HttpsURLConnection c = peer.connection("/v1/pair","POST",qr.getString("code"));
        try {
            c.setReadTimeout(305000);
            c.setRequestProperty("Content-Type","application/json");
            JSONObject body = new JSONObject().put("deviceCredential", token).put("phoneName", Build.MODEL);
            byte[] data = body.toString().getBytes(StandardCharsets.UTF_8);
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode(data.length);
            try (OutputStream out = c.getOutputStream()) { out.write(data); }
            if (!"paired".equals(json(c).getString("status"))) throw new IOException("Pairing was not confirmed.");
        } finally { c.disconnect(); }
        File directory = peer.directory(context);
        Files.createDirectories(directory.toPath());
        if (!s.edit().putString("token",token).putString("pin",pin).putString("name",peer.name)
                .putString("host",peer.host).putInt("port",peer.port).commit())
            throw new IOException("Could not save the paired laptop.");
        peer.publishMarker(context);
        return peer;
    }
    File directory(Context context) {
        return new File(context.getFilesDir(),"home/.work-everywhere/wifi/" + pin);
    }
    void publishMarker(Context context) throws IOException {
        Path root = directory(context).toPath().getParent();
        Files.createDirectories(directory(context).toPath());
        Path file = root.resolve("active");
        if (Files.exists(file) && pin.equals(new String(Files.readAllBytes(file), StandardCharsets.US_ASCII).trim())) return;
        Path tmp = Files.createTempFile(root,"active-",".part");
        try {
            Files.write(tmp,(pin+"\n").getBytes(StandardCharsets.US_ASCII));
            Files.move(tmp,file,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);
        } finally { Files.deleteIfExists(tmp); }
    }
    HttpsURLConnection connection(String path, String method, String bearer) throws Exception {
        HttpsURLConnection c = (HttpsURLConnection)new URL("https",host,port,path).openConnection(Proxy.NO_PROXY);
        c.setSSLSocketFactory(sockets);
        // The trust manager pins the exact QR certificate. The self-signed certificate carries no DNS names.
        c.setHostnameVerifier((hostname, session) -> host.equals(hostname));
        c.setInstanceFollowRedirects(false);
        c.setUseCaches(false);
        c.setRequestMethod(method);
        c.setConnectTimeout(5000);
        c.setReadTimeout(30000);
        c.setRequestProperty("Authorization","Bearer " + bearer);
        c.setRequestProperty("Accept-Encoding","identity");
        return c;
    }
    static JSONObject json(HttpsURLConnection c) throws Exception {
        int code = c.getResponseCode();
        if (code != 200) throw new IOException("Laptop replied HTTP " + code +
            (code == 403 ? ". Check pairing or approval." : code == 409 ? ". A different file already uses that name." : "."));
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (InputStream in = c.getInputStream()) {
            byte[] block = new byte[4096];
            for (int n; (n=in.read(block))!=-1;) {
                if (buffer.size()+n > 65536) throw new IOException("Unexpected laptop response.");
                buffer.write(block,0,n);
            }
        }
        return new JSONObject(buffer.toString("UTF-8"));
    }
    static MessageDigest sha256() {
        try { return MessageDigest.getInstance("SHA-256"); }
        catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }
    static String hex(byte[] bytes) {
        StringBuilder s = new StringBuilder(2*bytes.length);
        for (byte b : bytes) s.append(Character.forDigit((b&255)>>4,16)).append(Character.forDigit(b&15,16));
        return s.toString();
    }
}
