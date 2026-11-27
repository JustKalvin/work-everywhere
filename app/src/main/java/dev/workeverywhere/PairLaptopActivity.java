package dev.workeverywhere;

import android.app.*;
import android.content.Intent;
import android.net.Uri;
import android.os.*;
import android.provider.Settings;
import android.widget.*;
import com.journeyapps.barcodescanner.ScanOptions;

public class PairLaptopActivity extends Activity {
    private final Handler main = new Handler(Looper.getMainLooper());
    private TextView paired, message;
    private Button scan, address, storage;
    private boolean waiting;
    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            String name = WifiPeer.settings(PairLaptopActivity.this).getString("name","");
            boolean connected = !name.isEmpty();
            paired.setText(connected ? name + " · " + WifiPeer.settings(PairLaptopActivity.this).getString("host","")
                    + "\n" + WifiSync.status : "No laptop paired");
            address.setVisibility(connected ? android.view.View.VISIBLE : android.view.View.GONE);
            storage.setVisibility(needsStorage() ? android.view.View.VISIBLE : android.view.View.GONE);
            main.postDelayed(this,2000);
        }
    };
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        setTitle("Pair to Laptop");
        ChatStyle style = new ChatStyle(this);
        ScrollView scroll = new ScrollView(this);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(style.dp(20),style.dp(24),style.dp(20),style.dp(24));
        scroll.addView(page);
        setContentView(scroll);
        TextView title = style.text(26,style.ink);
        title.setText("Pair to Laptop");
        page.addView(title);
        paired = style.text(17,style.ink);
        paired.setPadding(0,style.dp(20),0,style.dp(12));
        page.addView(paired);
        message = style.text(15,style.muted);
        message.setText("Connect both devices to the same Wi-Fi. Open Pair a phone.cmd on Windows, then scan its QR.");
        page.addView(message);
        scan = style.button("Scan laptop QR",true,v -> {
            ScanOptions options = new ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                    .setOrientationLocked(false).setBeepEnabled(false).setPrompt("Scan the QR shown on your laptop");
            startActivityForResult(options.createScanIntent(this),71);
        });
        page.addView(scan);
        address = style.button("Update laptop IP",false,v -> changeAddress());
        page.addView(address);
        storage = style.button("Allow device storage for incoming sessions",false,v -> grantStorage());
        page.addView(storage);
    }
    private boolean needsStorage() {
        return Build.VERSION.SDK_INT>=30 ? !Environment.isExternalStorageManager() :
            checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)!=android.content.pm.PackageManager.PERMISSION_GRANTED;
    }
    private void grantStorage() {
        if (Build.VERSION.SDK_INT>=30)
            startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,Uri.parse("package:"+getPackageName())));
        else requestPermissions(new String[]{android.Manifest.permission.WRITE_EXTERNAL_STORAGE},72);
    }
    @Override protected void onResume() { super.onResume(); refresh.run(); }
    @Override protected void onPause() { main.removeCallbacks(refresh); super.onPause(); }
    @Override protected void onActivityResult(int request,int result,Intent data) {
        super.onActivityResult(request,result,data);
        if (request!=71 || result!=RESULT_OK || data==null || waiting) return;
        String raw = data.getStringExtra("SCAN_RESULT");
        try {
            String name = WifiPeer.invitationName(raw);
            new AlertDialog.Builder(this).setTitle("Pair with " + name + "?")
                .setMessage("Confirm the phone name on your laptop after continuing.")
                .setNegativeButton("Cancel",null).setPositiveButton("Continue",(dialog,which)->connect(raw)).show();
        } catch (Exception e) { message.setText("Invalid laptop QR. " + e.getMessage()); }
    }
    private void connect(String raw) {
        waiting=true;
        scan.setEnabled(false);
        message.setText("Waiting for approval. Click Pair phone on your laptop.");
        new Thread(()-> {
            String result;
            try {
                WifiPeer peer=WifiPeer.pair(getApplicationContext(),raw);
                result="Paired with " + peer.name + ". Keep the Windows receiver open during transfers.";
            } catch (Exception e) { result="Pairing failed. " + e.getMessage(); }
            final String text=result;
            runOnUiThread(()-> {
                if (isDestroyed()) return;
                waiting=false;
                scan.setEnabled(true);
                message.setText(text);
            });
        },"wifi-pair").start();
    }
    private void changeAddress() {
        EditText input=new EditText(this);
        input.setSingleLine(true);
        input.setText(WifiPeer.settings(this).getString("host",""));
        new AlertDialog.Builder(this).setTitle("Laptop Wi-Fi IPv4 address").setView(input)
            .setNegativeButton("Cancel",null).setPositiveButton("Save",(dialog,which)->{
                String value=input.getText().toString().trim();
                if (!WifiPeer.isLan(value)) { message.setText("Enter the private IPv4 address shown on the laptop."); return; }
                WifiPeer.settings(this).edit().putString("host",value).apply();
                message.setText("Address updated. The laptop certificate will be checked on the next connection.");
            }).show();
    }
}
