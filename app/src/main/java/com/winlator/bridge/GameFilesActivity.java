package com.winlator.bridge;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.text.format.DateUtils;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.PopupMenu;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.RecyclerView;

import com.winlator.R;
import com.winlator.XServerDisplayActivity;
import com.winlator.container.Container;
import com.winlator.container.ContainerManager;
import com.winlator.contentdialog.ContentDialog;
import com.winlator.core.AppUtils;
import com.winlator.core.FileUtils;
import com.winlator.core.PreloaderDialog;
import com.winlator.core.StringUtils;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Browses one game's folder ({@code C:\DGPlayer\<gameId>}, the game's {@code D:} drive) and moves
 * files between it and the device: add (optionally extracting a zip), download (a folder as a zip),
 * rename, delete, new folder. Opened from the in-game drawer, the game storage screen and, through
 * {@link #ACTION_MANAGE_GAME_FILES}, from DGPlayer / Retrople — only this app can see the folder.
 *
 * <p>What must hold:
 * <ul>
 *   <li>Everything stays inside the game folder: every target is resolved canonically and checked
 *       against the folder, symlinks are neither listed nor followed, and zip entries that would
 *       land outside are skipped.</li>
 *   <li>Added files are game files, not saves ({@link SaveSync#markAsGameFiles}). They are not
 *       uploaded with the save archive and are gone when the package is reinstalled.</li>
 *   <li>Bridge-owned files (install marker, manifest override, tool staging marker) are hidden — editing
 *       them would break the install check or the launch settings.</li>
 *   <li>Writes go to a hidden temporary file first and are renamed into place, so an interrupted copy
 *       never leaves a half file under the real name.</li>
 * </ul>
 *
 * <p>Extras: {@link #EXTRA_GAME_ID} (raw or sanitized), {@link #EXTRA_TITLE}. Result: {@code RESULT_OK}
 * with {@link #EXTRA_CHANGED_COUNT}. Callers must use {@code startActivityForResult} ({@link BridgeSecurity}).
 */
public class GameFilesActivity extends AppCompatActivity {
    private static final String TAG = "DGPlayerBridge";

    // Must stay a literal mirroring AndroidManifest.xml.
    public static final String ACTION_MANAGE_GAME_FILES = "com.retrople.action.MANAGE_GAME_FILES";
    public static final String EXTRA_GAME_ID = GameLaunchActivity.EXTRA_GAME_ID;
    public static final String EXTRA_TITLE = "title";
    public static final String EXTRA_CHANGED_COUNT = "changed_count";

    private static final int REQUEST_IMPORT = 1;
    private static final int REQUEST_EXPORT = 2;

    private static final Set<String> HIDDEN_NAMES = new HashSet<>(Arrays.asList(
            PayloadInstaller.INSTALLED_MARKER, GameManifest.OVERRIDE_FILENAME, GameTools.STAGED_MARKER));
    private static final String TEMP_PREFIX = ".dgp_files_";
    private static final int BUFFER_SIZE = 64 * 1024;

    private static class Entry {
        final File file;
        final boolean directory;
        final long size;
        final long modified;
        final boolean save;

        Entry(File file, boolean directory, long size, long modified, boolean save) {
            this.file = file;
            this.directory = directory;
            this.size = size;
            this.modified = modified;
            this.save = save;
        }
    }

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final List<Entry> entries = new ArrayList<>();
    private final EntriesAdapter adapter = new EntriesAdapter();
    private PreloaderDialog preloaderDialog;
    private TextView tvPath;
    private TextView tvEmptyText;
    private View btUp;

    private String gameId;
    private Container container;
    private File gameDir;
    private String gameDirCanonical;
    private File currentDir;
    private File pendingExport;
    private int changedCount;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        AppUtils.setActivityTheme(this);
        super.onCreate(savedInstanceState);
        setContentView(R.layout.dgp_game_files_activity);
        preloaderDialog = new PreloaderDialog(this);

        gameId = GameLaunchActivity.sanitizeGameId(getIntent().getStringExtra(EXTRA_GAME_ID));
        String title = getIntent().getStringExtra(EXTRA_TITLE);
        setTitle(title != null && !title.trim().isEmpty()
                ? getString(R.string.dgp_files_title_with_game, title.trim())
                : getString(R.string.dgp_files_title));

        tvPath = findViewById(R.id.TVPath);
        tvEmptyText = findViewById(R.id.TVEmptyText);
        btUp = findViewById(R.id.BTUp);
        RecyclerView recyclerView = findViewById(R.id.RecyclerView);
        recyclerView.setAdapter(adapter);

        btUp.setOnClickListener(v -> goUp());
        findViewById(R.id.BTNewFolder).setOnClickListener(v -> promptNewFolder());
        findViewById(R.id.BTImport).setOnClickListener(v -> pickImport());
        findViewById(R.id.BTClose).setOnClickListener(v -> finishWithResult());

        BridgeSecurity.authorize(this, allowed -> {
            if (allowed) open();
            else {
                Log.e(TAG, "game files screen: caller not authorized");
                setResult(Activity.RESULT_CANCELED);
                finish();
            }
        });
    }

    @Override
    protected void onDestroy() {
        executor.shutdown();
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (currentDir != null && !isRoot(currentDir)) goUp();
        else finishWithResult();
    }

    // ── opening ─────────────────────────────────────────────────────────────────

    private void open() {
        if (gameId == null) {
            Log.e(TAG, "game files screen: missing game id");
            finishWithResult();
            return;
        }
        preloaderDialog.show(R.string.dgp_files_loading);
        executor.execute(() -> {
            Container found = GameLaunchActivity.findSharedContainer(this, new ContainerManager(this));
            File dir = found != null ? new File(GameLaunchActivity.gamesRoot(found), gameId) : null;
            boolean installed = dir != null && new File(dir, PayloadInstaller.INSTALLED_MARKER).isFile();
            String canonical = null;
            try {
                if (installed) canonical = dir.getCanonicalPath();
            }
            catch (IOException e) {
                installed = false;
            }
            final boolean ok = installed;
            final String canonicalPath = canonical;
            runOnUiThread(() -> {
                preloaderDialog.close();
                if (!ok) {
                    ContentDialog.alert(this, R.string.dgp_files_not_installed, this::finishWithResult);
                    return;
                }
                container = found;
                gameDir = dir;
                gameDirCanonical = canonicalPath;
                currentDir = dir;
                boolean running = gameId.equals(XServerDisplayActivity.activeBridgeGameId);
                findViewById(R.id.TVRunning).setVisibility(running ? View.VISIBLE : View.GONE);
                refresh();
            });
        });
    }

    // ── listing ─────────────────────────────────────────────────────────────────

    private void refresh() {
        final File dir = currentDir;
        executor.execute(() -> {
            List<Entry> found = new ArrayList<>();
            List<String> saves = trackedSaves();
            File[] children = dir.listFiles();
            if (children != null) {
                for (File child : children) {
                    if (FileUtils.isSymlink(child) || HIDDEN_NAMES.contains(child.getName())
                            || child.getName().startsWith(TEMP_PREFIX)) continue;
                    boolean directory = child.isDirectory();
                    long size = directory ? countItems(child) : child.length();
                    boolean save = containsSave(saves, child);
                    found.add(new Entry(child, directory, size, child.lastModified(), save));
                }
            }
            Collections.sort(found, (a, b) -> {
                if (a.directory != b.directory) return a.directory ? -1 : 1;
                return a.file.getName().compareToIgnoreCase(b.file.getName());
            });
            runOnUiThread(() -> {
                if (dir != currentDir) return;
                entries.clear();
                entries.addAll(found);
                adapter.notifyDataSetChanged();
                tvEmptyText.setVisibility(entries.isEmpty() ? View.VISIBLE : View.GONE);
                tvPath.setText(dosPath(dir));
                btUp.setEnabled(!isRoot(dir));
                btUp.setAlpha(isRoot(dir) ? 0.5f : 1f);
            });
        });
    }

    /** drive_c-relative paths of the files this game tracks as saves (and that still exist). */
    private List<String> trackedSaves() {
        List<String> result = new ArrayList<>();
        try {
            SaveState state = SaveState.load(this, gameId);
            for (java.util.Map.Entry<String, long[]> entry : state.tracked.entrySet()) {
                long[] stat = entry.getValue();
                if (stat != null && stat.length >= 2) result.add(entry.getKey());
            }
        }
        catch (Throwable ignored) {}
        return result;
    }

    private boolean containsSave(List<String> saves, File file) {
        if (saves.isEmpty()) return false;
        String rel = SaveSnapshot.rel(SaveSnapshot.roots(container, gameId).driveC, file);
        if (rel == null) return false;
        String folderPrefix = rel + "/";
        for (String save : saves) if (save.equals(rel) || save.startsWith(folderPrefix)) return true;
        return false;
    }

    private static long countItems(File dir) {
        String[] names = dir.list();
        return names != null ? names.length : 0;
    }

    private boolean isRoot(File dir) {
        try {
            return dir.getCanonicalPath().equals(gameDirCanonical);
        }
        catch (IOException e) {
            return true;
        }
    }

    private String dosPath(File dir) {
        try {
            String path = dir.getCanonicalPath();
            String rel = path.length() > gameDirCanonical.length() ? path.substring(gameDirCanonical.length() + 1) : "";
            return "D:\\" + rel.replace('/', '\\');
        }
        catch (IOException e) {
            return "D:\\";
        }
    }

    /** True when {@code file} resolves inside the game folder (the folder itself excluded). */
    private boolean isInsideGame(File file) {
        try {
            return file.getCanonicalPath().startsWith(gameDirCanonical + File.separator);
        }
        catch (IOException e) {
            return false;
        }
    }

    private void enter(File dir) {
        if (!isInsideGame(dir) || FileUtils.isSymlink(dir)) return;
        currentDir = dir;
        refresh();
    }

    private void goUp() {
        if (currentDir == null || isRoot(currentDir)) return;
        File parent = currentDir.getParentFile();
        currentDir = parent != null && (isRoot(parent) || isInsideGame(parent)) ? parent : gameDir;
        refresh();
    }

    // ── names ───────────────────────────────────────────────────────────────────

    /** Null when the name cannot be used as a single file name in the game folder. */
    private static String validName(String name) {
        if (name == null) return null;
        name = name.trim();
        if (name.isEmpty() || name.equals(".") || name.equals("..")) return null;
        for (char c : name.toCharArray()) {
            if (c < 0x20 || "\\/:*?\"<>|".indexOf(c) >= 0) return null;
        }
        if (HIDDEN_NAMES.contains(name) || name.startsWith(TEMP_PREFIX)) return null;
        return name;
    }

    private static boolean exists(File dir, String name) {
        File[] children = dir.listFiles();
        if (children == null) return false;
        for (File child : children) if (child.getName().equalsIgnoreCase(name)) return true;
        return false;
    }

    // ── new folder / rename / delete ────────────────────────────────────────────

    private void promptNewFolder() {
        if (currentDir == null) return;
        ContentDialog.prompt(this, R.string.dgp_files_new_folder, null, input -> {
            String name = validName(input);
            if (name == null) {
                Toast.makeText(this, R.string.dgp_files_invalid_name, Toast.LENGTH_SHORT).show();
                return;
            }
            if (exists(currentDir, name)) {
                Toast.makeText(this, R.string.dgp_files_name_exists, Toast.LENGTH_SHORT).show();
                return;
            }
            File folder = new File(currentDir, name);
            if (!isInsideGame(folder) || !folder.mkdir()) {
                Toast.makeText(this, R.string.dgp_files_failed, Toast.LENGTH_SHORT).show();
                return;
            }
            changedCount++;
            refresh();
        });
    }

    private void promptRename(Entry entry) {
        Runnable ask = () -> ContentDialog.prompt(this, R.string.dgp_files_rename, entry.file.getName(), input -> {
            String name = validName(input);
            if (name == null) {
                Toast.makeText(this, R.string.dgp_files_invalid_name, Toast.LENGTH_SHORT).show();
                return;
            }
            if (name.equals(entry.file.getName())) return;
            File target = new File(entry.file.getParentFile(), name);
            // A case-only rename is allowed; anything else must not collide.
            if (!name.equalsIgnoreCase(entry.file.getName()) && exists(entry.file.getParentFile(), name)) {
                Toast.makeText(this, R.string.dgp_files_name_exists, Toast.LENGTH_SHORT).show();
                return;
            }
            if (!isInsideGame(target) || !entry.file.renameTo(target)) {
                Toast.makeText(this, R.string.dgp_files_failed, Toast.LENGTH_SHORT).show();
                return;
            }
            changedCount++;
            executor.execute(() -> SaveSync.markAsGameFiles(this, container, gameId, Collections.singletonList(target)));
            refresh();
        });
        if (entry.save) confirm(getString(R.string.dgp_files_save_warning), ask);
        else ask.run();
    }

    private void confirmDelete(Entry entry) {
        String message = getString(R.string.dgp_files_delete_confirm, entry.file.getName());
        if (entry.save) message += "\n\n" + getString(R.string.dgp_files_save_warning);
        confirm(message, () -> {
            preloaderDialog.show(R.string.dgp_files_working);
            executor.execute(() -> {
                boolean ok = isInsideGame(entry.file) && (FileUtils.delete(entry.file) || !entry.file.exists());
                Log.i(TAG, "game files: " + (ok ? "deleted " : "could not delete ") + entry.file);
                runOnUiThread(() -> {
                    preloaderDialog.close();
                    if (ok) changedCount++;
                    else Toast.makeText(this, R.string.dgp_files_failed, Toast.LENGTH_SHORT).show();
                    refresh();
                });
            });
        });
    }

    private void confirm(String message, Runnable onConfirm) {
        ContentDialog dialog = new ContentDialog(this);
        dialog.setMessage(message, R.drawable.content_dialog_type_confirm);
        dialog.setOnConfirmCallback(onConfirm);
        dialog.show();
    }

    // ── import ──────────────────────────────────────────────────────────────────

    private void pickImport() {
        if (currentDir == null) return;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try {
            startActivityForResult(intent, REQUEST_IMPORT);
        }
        catch (Exception e) {
            Toast.makeText(this, R.string.dgp_files_failed, Toast.LENGTH_SHORT).show();
        }
    }

    private void onImportPicked(List<Uri> uris) {
        if (uris.isEmpty() || currentDir == null) return;
        final File target = currentDir;
        if (uris.size() == 1 && displayName(uris.get(0)).toLowerCase(Locale.ENGLISH).endsWith(".zip")) {
            String[] items = {getString(R.string.dgp_files_zip_extract), getString(R.string.dgp_files_zip_as_is)};
            ContentDialog.showSelectionList(this, R.string.dgp_files_zip_title, items, false, selected -> {
                if (selected.isEmpty()) return;
                if (selected.get(0) == 0) extractZip(uris.get(0), target);
                else importFiles(uris, target);
            });
        }
        else importFiles(uris, target);
    }

    private void importFiles(List<Uri> uris, File target) {
        List<String> names = new ArrayList<>();
        int collisions = 0;
        for (Uri uri : uris) {
            String name = validName(displayName(uri));
            if (name == null) name = "file_" + System.currentTimeMillis() + "_" + names.size();
            names.add(name);
            if (new File(target, name).exists()) collisions++;
        }
        Runnable run = () -> {
            preloaderDialog.show(R.string.dgp_files_copying);
            executor.execute(() -> {
                List<File> written = new ArrayList<>();
                int failed = 0;
                for (int i = 0; i < uris.size(); i++) {
                    File dest = new File(target, names.get(i));
                    if (!isInsideGame(dest) || (dest.isDirectory())) {
                        failed++;
                        continue;
                    }
                    try (InputStream in = getContentResolver().openInputStream(uris.get(i))) {
                        if (in == null) throw new IOException("no stream");
                        writeAtomically(in, dest);
                        written.add(dest);
                    }
                    catch (Exception e) {
                        Log.e(TAG, "game files: import failed for " + dest, e);
                        failed++;
                    }
                }
                finishImport(written, failed, 0);
            });
        };
        if (collisions > 0) confirm(getString(R.string.dgp_files_overwrite_confirm, collisions), run);
        else run.run();
    }

    private void extractZip(Uri uri, File target) {
        preloaderDialog.show(R.string.dgp_files_copying);
        executor.execute(() -> {
            List<File> written = new ArrayList<>();
            int[] skipped = new int[1];
            // The charset is settled by a names-only pass first: finding out halfway through the real
            // extraction would leave files already replaced, and undoing that would lose the originals.
            Charset charset = namesReadable(uri, StandardCharsets.UTF_8) ? StandardCharsets.UTF_8
                    // Korean Windows zips (CP949) are by far the most common non-UTF-8 ones.
                    : Charset.isSupported("x-windows-949") ? Charset.forName("x-windows-949") : StandardCharsets.ISO_8859_1;
            boolean ok = extractWith(uri, target, charset, written, skipped);
            finishImport(written, ok ? 0 : 1, skipped[0]);
        });
    }

    /** True when every entry name of the zip decodes in {@code charset}. Reads names only. */
    private boolean namesReadable(Uri uri, Charset charset) {
        try (InputStream raw = getContentResolver().openInputStream(uri);
             ZipInputStream zip = new ZipInputStream(raw, charset)) {
            while (zip.getNextEntry() != null) {
                // getNextEntry skips the previous entry's data; nothing is written.
            }
            return true;
        }
        catch (IllegalArgumentException e) {
            return false;
        }
        catch (Exception e) {
            // Corrupt or unreadable: let the real pass report it.
            return true;
        }
    }

    /** False when the zip could not be read (corrupt, or a name undecodable in {@code charset}). */
    private boolean extractWith(Uri uri, File target, Charset charset, List<File> written, int[] skipped) {
        try (InputStream raw = getContentResolver().openInputStream(uri);
             ZipInputStream zip = new ZipInputStream(raw, charset)) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                String name = entry.getName().replace('\\', '/');
                boolean safe = !name.startsWith("/") && !name.isEmpty();
                for (String segment : name.split("/")) {
                    if (segment.equals("..") || (!segment.isEmpty() && validName(segment) == null && !segment.equals("."))) safe = false;
                }
                File dest = new File(target, name);
                if (!safe || !isInsideGame(dest)) {
                    skipped[0]++;
                    continue;
                }
                if (entry.isDirectory()) {
                    if (!dest.isDirectory() && !dest.mkdirs()) skipped[0]++;
                    continue;
                }
                File parent = dest.getParentFile();
                if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                    skipped[0]++;
                    continue;
                }
                writeAtomically(zip, dest);
                written.add(dest);
            }
            return true;
        }
        catch (IllegalArgumentException e) {
            // ZipInputStream's way of saying a name is not valid in this charset.
            Log.w(TAG, "game files: zip names are not " + charset.name());
            return false;
        }
        catch (Exception e) {
            Log.e(TAG, "game files: zip extract failed", e);
            return false;
        }
    }

    private void finishImport(List<File> written, int failed, int skipped) {
        if (!written.isEmpty()) SaveSync.markAsGameFiles(this, container, gameId, written);
        runOnUiThread(() -> {
            preloaderDialog.close();
            changedCount += written.size();
            String message = getString(R.string.dgp_files_added, written.size());
            if (skipped > 0) message += "\n" + getString(R.string.dgp_files_skipped, skipped);
            if (failed > 0) message += "\n" + getString(R.string.dgp_files_failed);
            Toast.makeText(this, message, failed > 0 ? Toast.LENGTH_LONG : Toast.LENGTH_SHORT).show();
            refresh();
        });
    }

    /** Copies {@code in} to {@code dest} through a hidden temporary file, then renames it into place. */
    private static void writeAtomically(InputStream in, File dest) throws IOException {
        File tmp = new File(dest.getParentFile(), TEMP_PREFIX + System.nanoTime() + ".tmp");
        try (OutputStream out = new FileOutputStream(tmp)) {
            byte[] buffer = new byte[BUFFER_SIZE];
            int read;
            while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
        }
        catch (IOException e) {
            tmp.delete();
            throw e;
        }
        if (dest.isFile() && !dest.delete()) {
            tmp.delete();
            throw new IOException("could not replace " + dest);
        }
        if (!tmp.renameTo(dest)) {
            tmp.delete();
            throw new IOException("could not move into " + dest);
        }
    }

    private String displayName(Uri uri) {
        try (Cursor cursor = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                String name = cursor.getString(0);
                if (name != null) return name;
            }
        }
        catch (Exception ignored) {}
        String last = uri.getLastPathSegment();
        return last != null ? last.substring(last.lastIndexOf('/') + 1) : "file";
    }

    // ── export ──────────────────────────────────────────────────────────────────

    private void pickExport(Entry entry) {
        pendingExport = entry.file;
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(entry.directory ? "application/zip" : "application/octet-stream");
        intent.putExtra(Intent.EXTRA_TITLE, entry.directory ? entry.file.getName() + ".zip" : entry.file.getName());
        try {
            startActivityForResult(intent, REQUEST_EXPORT);
        }
        catch (Exception e) {
            pendingExport = null;
            Toast.makeText(this, R.string.dgp_files_failed, Toast.LENGTH_SHORT).show();
        }
    }

    private void export(File source, Uri uri) {
        preloaderDialog.show(R.string.dgp_files_saving);
        executor.execute(() -> {
            boolean ok;
            try (OutputStream out = getContentResolver().openOutputStream(uri, "wt")) {
                if (out == null) throw new IOException("no stream");
                if (source.isDirectory()) {
                    try (ZipOutputStream zip = new ZipOutputStream(out, StandardCharsets.UTF_8)) {
                        zipFolder(zip, source, source.getName() + "/");
                    }
                }
                else {
                    try (InputStream in = new FileInputStream(source)) {
                        byte[] buffer = new byte[BUFFER_SIZE];
                        int read;
                        while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
                    }
                }
                ok = true;
            }
            catch (Exception e) {
                Log.e(TAG, "game files: export failed for " + source, e);
                ok = false;
            }
            final boolean success = ok;
            runOnUiThread(() -> {
                preloaderDialog.close();
                Toast.makeText(this, success ? R.string.dgp_files_saved : R.string.dgp_files_failed, Toast.LENGTH_SHORT).show();
            });
        });
    }

    private static void zipFolder(ZipOutputStream zip, File dir, String prefix) throws IOException {
        zip.putNextEntry(new ZipEntry(prefix));
        zip.closeEntry();
        File[] children = dir.listFiles();
        if (children == null) return;
        for (File child : children) {
            if (FileUtils.isSymlink(child) || HIDDEN_NAMES.contains(child.getName())
                    || child.getName().startsWith(TEMP_PREFIX)) continue;
            if (child.isDirectory()) zipFolder(zip, child, prefix + child.getName() + "/");
            else if (child.isFile()) {
                zip.putNextEntry(new ZipEntry(prefix + child.getName()));
                try (InputStream in = new FileInputStream(child)) {
                    byte[] buffer = new byte[BUFFER_SIZE];
                    int read;
                    while ((read = in.read(buffer)) != -1) zip.write(buffer, 0, read);
                }
                zip.closeEntry();
            }
        }
    }

    // ── results ─────────────────────────────────────────────────────────────────

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != Activity.RESULT_OK || data == null) {
            if (requestCode == REQUEST_EXPORT) pendingExport = null;
            return;
        }
        if (requestCode == REQUEST_IMPORT) {
            List<Uri> uris = new ArrayList<>();
            ClipData clip = data.getClipData();
            if (clip != null) {
                for (int i = 0; i < clip.getItemCount(); i++) uris.add(clip.getItemAt(i).getUri());
            }
            else if (data.getData() != null) uris.add(data.getData());
            onImportPicked(uris);
        }
        else if (requestCode == REQUEST_EXPORT) {
            File source = pendingExport;
            pendingExport = null;
            if (source != null && data.getData() != null && isInsideGame(source)) export(source, data.getData());
        }
    }

    private void finishWithResult() {
        Intent result = new Intent();
        result.putExtra(EXTRA_CHANGED_COUNT, changedCount);
        setResult(Activity.RESULT_OK, result);
        finish();
    }

    // ── list ────────────────────────────────────────────────────────────────────

    private void showActions(View anchor, Entry entry) {
        PopupMenu popup = new PopupMenu(this, anchor);
        Menu menu = popup.getMenu();
        menu.add(0, 1, 0, R.string.dgp_files_download);
        menu.add(0, 2, 1, R.string.dgp_files_rename);
        menu.add(0, 3, 2, R.string.dgp_files_delete);
        popup.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1: pickExport(entry); return true;
                case 2: promptRename(entry); return true;
                case 3: confirmDelete(entry); return true;
                default: return false;
            }
        });
        popup.show();
    }

    private class EntriesAdapter extends RecyclerView.Adapter<EntriesAdapter.ViewHolder> {
        private class ViewHolder extends RecyclerView.ViewHolder {
            final ImageView ivIcon;
            final TextView tvTitle;
            final TextView tvDetail;
            final View btMenu;

            ViewHolder(View view) {
                super(view);
                ivIcon = view.findViewById(R.id.IVIcon);
                tvTitle = view.findViewById(R.id.TVTitle);
                tvDetail = view.findViewById(R.id.TVDetail);
                btMenu = view.findViewById(R.id.BTMenu);
            }
        }

        @NonNull
        @Override
        public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new ViewHolder(LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.dgp_game_files_item, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
            Entry entry = entries.get(position);
            holder.ivIcon.setImageResource(entry.directory ? R.drawable.container_folder : R.drawable.container_file);
            holder.tvTitle.setText(entry.file.getName());

            String detail = entry.directory
                    ? getString(R.string.dgp_files_items, (int) entry.size)
                    : StringUtils.formatBytes(entry.size);
            detail += " · " + DateUtils.getRelativeTimeSpanString(entry.modified, System.currentTimeMillis(),
                    DateUtils.MINUTE_IN_MILLIS);
            if (entry.save) detail = getString(R.string.dgp_files_save_badge) + " · " + detail;
            holder.tvDetail.setText(detail);

            holder.itemView.setOnClickListener(v -> {
                if (entry.directory) enter(entry.file);
                else showActions(holder.btMenu, entry);
            });
            holder.btMenu.setOnClickListener(v -> showActions(v, entry));
        }

        @Override
        public int getItemCount() {
            return entries.size();
        }
    }
}
