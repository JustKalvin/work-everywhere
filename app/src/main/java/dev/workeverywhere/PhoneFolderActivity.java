package dev.workeverywhere;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import android.provider.Settings;
import android.view.View;
import android.widget.*;
import java.io.File;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class PhoneFolderActivity extends Activity {
    static final String FOLDER = "work.phoneFolder";
    static final String CLONE = "work.clone";
    static final String REPO = "work.repo";
    private final Map<File, String> volumes = new LinkedHashMap<>();
    private final ExecutorService reader = Executors.newSingleThreadExecutor();
    private TextView location;
    private ListView list;
    private Button action;
    private EditText repository;
    private File folder;
    private int requestId;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        if (getIntent().getBooleanExtra(CLONE, false)) {
            repository = new EditText(this);
            repository.setSingleLine();
            repository.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
            repository.setHint("Repo GitHub: pemilik/repo atau URL HTTPS");
            if (state != null) repository.setText(state.getString(REPO));
            screen.addView(repository);
        }
        location = new TextView(this);
        int padding = Math.round(16 * getResources().getDisplayMetrics().density);
        location.setPadding(padding, padding, padding, padding);
        screen.addView(location);
        list = new ListView(this);
        screen.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        action = new Button(this);
        action.setAllCaps(false);
        screen.addView(action);
        setContentView(screen);
        String path = state == null ? getPreferences(0).getString(FOLDER, null) : state.getString(FOLDER);
        if (path != null) folder = new File(path);
    }

    @Override protected void onResume() {
        super.onResume();
        refresh();
    }

    private boolean hasStorageAccess() {
        if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
        return checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    private void refresh() {
        ++requestId;
        if (!hasStorageAccess()) {
            location.setText("Agar Git dan agent bisa mengubah file langsung di folder pilihanmu, izinkan Work Everywhere mengakses penyimpanan bersama HP.");
            list.setVisibility(View.GONE);
            action.setVisibility(View.VISIBLE);
            action.setEnabled(true);
            action.setText("Izinkan akses folder HP");
            action.setOnClickListener(v -> requestAccess());
            return;
        }
        list.setVisibility(View.VISIBLE);
        loadVolumes();
        if (folder != null && (volumeFor(folder) == null || !folder.isDirectory())) folder = null;
        if (folder == null) showVolumes(); else browse(folder);
    }

    private void requestAccess() {
        if (Build.VERSION.SDK_INT < 30) {
            if (getPreferences(0).getBoolean("askedStorage", false) &&
                    !shouldShowRequestPermissionRationale(Manifest.permission.WRITE_EXTERNAL_STORAGE)) {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
            } else {
                getPreferences(0).edit().putBoolean("askedStorage", true).apply();
                requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE}, 1);
            }
            return;
        }
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + getPackageName())));
        } catch (ActivityNotFoundException e) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
            } catch (ActivityNotFoundException unavailable) {
                location.setText("Buka Pengaturan HP dan izinkan akses semua file untuk Work Everywhere.");
            }
        }
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        refresh();
    }

    private void loadVolumes() {
        volumes.clear();
        StorageManager storage = getSystemService(StorageManager.class);
        for (StorageVolume volume : storage.getStorageVolumes()) {
            if (!Environment.MEDIA_MOUNTED.equals(volume.getState())) continue;
            File root;
            if (Build.VERSION.SDK_INT >= 30) root = volume.getDirectory();
            else if (volume.isPrimary()) root = Environment.getExternalStorageDirectory();
            else root = legacyVolumeRoot(storage, volume);
            if (root != null) volumes.put(root, volume.isPrimary() ? "Penyimpanan internal" : volume.getDescription(this));
        }
    }

    private File legacyVolumeRoot(StorageManager storage, StorageVolume volume) {
        String suffix = "/Android/data/" + getPackageName() + "/files";
        for (File dir : getExternalFilesDirs(null)) {
            if (dir != null && volume.equals(storage.getStorageVolume(dir)) && dir.getPath().endsWith(suffix))
                return new File(dir.getPath().substring(0, dir.getPath().length() - suffix.length()));
        }
        return null;
    }

    private File volumeFor(File directory) {
        for (File root : volumes.keySet()) if (directory.toPath().startsWith(root.toPath())) return root;
        return null;
    }

    private void showVolumes() {
        ++requestId;
        folder = null;
        List<File> roots = new ArrayList<>(volumes.keySet());
        location.setText(roots.isEmpty() ? "Penyimpanan HP belum tersedia." : "Pilih penyimpanan");
        action.setVisibility(View.GONE);
        list.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, new ArrayList<>(volumes.values())));
        list.setOnItemClickListener((parent, view, index, id) -> browse(roots.get(index)));
    }

    static boolean isUsable(File dir) {
        return dir.isDirectory() && dir.canRead() && dir.canWrite() && dir.canExecute();
    }

    private void browse(File directory) {
        int generation = ++requestId;
        folder = directory;
        File root = volumeFor(directory);
        String relative = root.toPath().relativize(directory.toPath()).toString();
        location.setText(volumes.get(root) + (relative.isEmpty() ? "" : " / " + relative));
        list.setAdapter(null);
        list.setOnItemClickListener(null);
        action.setVisibility(View.VISIBLE);
        action.setEnabled(false);
        action.setText(repository == null ? "Gunakan folder ini" : "Clone repo di folder ini");
        action.setOnClickListener(v -> {
            if (!isUsable(directory)) { refresh(); return; }
            Intent result = new Intent().putExtra(FOLDER, directory.getPath());
            if (repository != null) {
                String repo = repositoryName(repository.getText().toString());
                if (repo == null) {
                    repository.setError("Masukkan pemilik/repo atau URL repo di github.com.");
                    repository.requestFocus();
                    return;
                }
                if (new File(directory, repo.substring(repo.indexOf('/') + 1)).exists()) {
                    Toast.makeText(this, "Tujuan sudah ada. Pilih folder lain atau buka repo melalui Buka Codex.", Toast.LENGTH_LONG).show();
                    return;
                }
                result.putExtra(REPO, repo);
            }
            getPreferences(0).edit().putString(FOLDER, directory.getPath()).apply();
            setResult(RESULT_OK, result);
            finish();
        });
        reader.execute(() -> {
            File[] children = directory.listFiles(f -> f.isDirectory() && !Files.isSymbolicLink(f.toPath()));
            if (children != null) Arrays.sort(children, Comparator.comparing(File::getName, String.CASE_INSENSITIVE_ORDER));
            boolean writable = children != null && isUsable(directory);
            runOnUiThread(() -> {
                if (requestId != generation || isFinishing() || isDestroyed()) return;
                List<String> entries = new ArrayList<>();
                entries.add("↑ Kembali");
                if (children != null) for (File child : children) entries.add(child.getName());
                list.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, entries));
                list.setOnItemClickListener((parent, view, index, id) -> {
                    if (index == 0) up(); else browse(children[index - 1]);
                });
                action.setEnabled(writable);
                if (!writable) action.setText("Folder ini tidak dapat digunakan");
            });
        });
    }

    static String repositoryName(String input) {
        String repo = input.trim().replaceFirst("(?i)^https://github\\.com/", "")
            .replaceFirst("/$", "").replaceFirst("\\.git$", "");
        if (!repo.matches("[A-Za-z0-9][A-Za-z0-9-]*/[A-Za-z0-9._-]+")) return null;
        String name = repo.substring(repo.indexOf('/') + 1);
        return name.equals(".") || name.equals("..") || name.equalsIgnoreCase(".git") ? null : repo;
    }

    private void up() {
        if (volumes.containsKey(folder)) showVolumes(); else browse(folder.getParentFile());
    }

    @Override public void onBackPressed() {
        if (hasStorageAccess() && folder != null) up(); else super.onBackPressed();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (folder != null) state.putString(FOLDER, folder.getPath());
        if (repository != null) state.putString(REPO, repository.getText().toString());
    }

    @Override protected void onDestroy() {
        reader.shutdownNow();
        super.onDestroy();
    }
}
