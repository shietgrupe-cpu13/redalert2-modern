package io.github.ra2native.RA2;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.Settings;
import android.util.Log;

import org.libsdl.app.SDLActivity;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * SDL's activity plus the folder picker the native game-file setup uses
 * (hostos::pick_import_folder in platform/android).
 *
 * Two ways to use the picked folder, both never modifying it:
 * - read in place when its tree URI maps to a real path the app may read (the system Files
 *   provider; "All files access" on Android 11+, or the app-specific external folder): the
 *   native engine reads the game files where they are, nothing is copied;
 * - otherwise the tree is copied into the app's own staging folder (ImportSource) and the
 *   native import copies the game's data files into GameData.
 *
 * The copy is transactional: it goes into a fresh temporary folder, and only a complete tree
 * replaces the staging folder. A cancelled or failed copy changes nothing, and GameData is only
 * replaced by the native import after the staged files validate.
 */
public class RA2Activity extends SDLActivity {
    static final String EXTRA_ANDROID_GAME = "ra2_android_game";
    static final String EXTRA_SKIRMISH_LAUNCH = "ra2_skirmish_launch";
    static final String EXTRA_GAME_MODE = "ra2_game_mode";
    static final String EXTRA_GAME_OPTIONS = "ra2_game_options";
    static final String EXTRA_MENU_ACTION = "ra2_menu_action";
    static final String EXTRA_MOD_SHELL = "ra2_mod_shell";
    private static final String TAG = "RA2Import";
    private static final int REQUEST_TREE = 0x5241;   // 'RA'
    private static RA2Activity instance;
    private static String pendingDestination;
    private static boolean picking;        // the tree picker is showing
    private static boolean askedForAccess; // the All-files-access page was opened once

    // Implemented in platform/android/host_android.cpp: the folder to use (a real path read in
    // place, or the staging folder of a copy), or "" when the user cancelled or it failed.
    public static native void nativeFolderChosen(String path);

    /** A short vibration for the Enhancements Haptics setting (called from native). */
    public static void vibrate(int milliseconds) {
        RA2Activity activity = instance;
        if (activity == null || milliseconds <= 0) {
            return;
        }
        try {
            android.os.Vibrator vibrator =
                    (android.os.Vibrator) activity.getSystemService(android.content.Context.VIBRATOR_SERVICE);
            if (vibrator == null || !vibrator.hasVibrator()) {
                return;
            }
            if (Build.VERSION.SDK_INT >= 26) {
                vibrator.vibrate(android.os.VibrationEffect.createOneShot(
                        milliseconds, android.os.VibrationEffect.DEFAULT_AMPLITUDE));
            } else {
                vibrator.vibrate(milliseconds);
            }
        } catch (Exception e) {
            Log.w(TAG, "vibrate", e);
        }
    }

    @Override
    protected String[] getLibraries() {
        String[] libraries = super.getLibraries();
        SessionLog.i(this, "native libraries to load: " + java.util.Arrays.toString(libraries));
        return libraries;
    }

    @Override
    protected String[] getArguments() {
        Intent intent = getIntent();
        String game = intent != null ? intent.getStringExtra(EXTRA_ANDROID_GAME) : null;
        if ("ra2".equals(game) || "yr".equals(game)) {
            String[] arguments = new String[] {"--game=" + game};
            SessionLog.i(this, "Android launcher handoff: SDL arguments " + java.util.Arrays.toString(arguments));
            return arguments;
        }
        return super.getArguments();
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        applyModLaunchExtras(getIntent());
        applyTestEnvironment(getIntent());
        super.onCreate(savedInstanceState);
        instance = this;
        SessionLog.i(this, "game activity: onCreate (the native libraries are loaded)");
        // After a crash: offer to export the last session's log and crash records.
        Diagnostics.promptIfCrashed(this);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        applyModLaunchExtras(intent);
        applyTestEnvironment(intent);
    }

    /** Configures direct skirmish launch extras from ModShellActivity (debug and release). */
    private static void applyModLaunchExtras(Intent intent) {
        String skirmishPath = intent != null ? intent.getStringExtra(EXTRA_SKIRMISH_LAUNCH) : null;
        if (skirmishPath != null && !skirmishPath.isEmpty()) {
            if (new File(skirmishPath).isFile()) {
                setOrUnsetEnv("RA2_NATIVE_SKIRMISH_LAUNCH", skirmishPath);
            } else {
                setOrUnsetEnv("RA2_NATIVE_SKIRMISH_LAUNCH", null);
            }
            intent.removeExtra(EXTRA_SKIRMISH_LAUNCH);
        } else {
            setOrUnsetEnv("RA2_NATIVE_SKIRMISH_LAUNCH", null);
        }
        setOrUnsetEnv("RA2_NATIVE_GAME_MODE",
                intent != null ? intent.getStringExtra(EXTRA_GAME_MODE) : null);
        setOrUnsetEnv("RA2_NATIVE_GAME_OPTIONS",
                intent != null ? intent.getStringExtra(EXTRA_GAME_OPTIONS) : null);
        String menuAction = intent != null ? intent.getStringExtra(EXTRA_MENU_ACTION) : null;
        setOrUnsetEnv("RA2_NATIVE_MENU_ACTION", menuAction);
        if (intent != null && menuAction != null) {
            intent.removeExtra(EXTRA_MENU_ACTION);
        }
        boolean modShell = intent != null && intent.getBooleanExtra(EXTRA_MOD_SHELL, false);
        setOrUnsetEnv("RA2_NATIVE_MOD_SHELL", modShell ? "1" : null);
    }

    private static void setOrUnsetEnv(String name, String value) {
        try {
            if (value != null && !value.isEmpty()) {
                android.system.Os.setenv(name, value, true);
            } else {
                android.system.Os.unsetenv(name);
            }
        } catch (Exception e) {
            Log.w(TAG, "env " + name, e);
        }
    }

    /**
     * Test scaffolding, inert in an ordinary launch: adb can pass the native harness's
     * environment (the input script, a step-server replay, a forced scenario end) as one
     * "ra2_env" extra of NAME=VALUE entries, before the native library loads. Only
     * RA2_NATIVE_* names are accepted; entries are separated by '|' (a value may hold ';',
     * as the order harness's own list does). Example:
     * adb shell am start -n io.github.ra2native.RA2/.RA2Activity \
     *     --es ra2_env "RA2_NATIVE_INPUT_SCRIPT=/sdcard/Documents/Ra2Native/test.txt"
     */
    private static void applyTestEnvironment(Intent intent) {
        if (!BuildConfig.DEBUG) return;
        String spec = intent != null ? intent.getStringExtra("ra2_env") : null;
        if (spec == null || spec.isEmpty()) {
            return;
        }
        for (String entry : spec.split("[|\n]")) {
            int eq = entry.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String name = entry.substring(0, eq).trim();
            String value = entry.substring(eq + 1);
            if (!name.startsWith("RA2_NATIVE_")) {
                Log.w(TAG, "the test environment: " + name + " is not a RA2_NATIVE_ variable: not set");
                continue;
            }
            try {
                android.system.Os.setenv(name, value, true);
                Log.i(TAG, "test environment: " + name + "=" + value);
            } catch (Exception e) {
                Log.w(TAG, "cannot set " + name, e);
            }
        }
    }

    @Override
    protected void onDestroy() {
        SessionLog.i(this, "game activity: onDestroy");
        if (instance == this) {
            instance = null;
        }
        super.onDestroy();
    }

    @Override
    protected void onResume() {
        super.onResume();
        SessionLog.i(this, "game activity: onResume (access=" + hasFileAccess(this)
                + ", pending=" + pendingDestination + ", picking=" + picking + ")");
        // Back from the All-files-access page: go on with the pick (the system picker works
        // without the access too; the folder is then copied instead of read in place).
        if (askedForAccess && pendingDestination != null && !picking) {
            askedForAccess = false;
            openTreePicker(this);
        }
    }

    @Override
    protected void onPause() {
        SessionLog.i(this, "game activity: onPause");
        super.onPause();
    }

    /**
     * Opens the system folder picker. Returns false when the activity does not exist yet.
     * destination is where a copy is staged when the folder cannot be read in place.
     */
    public static boolean pickFolder(final String destination) {
        final RA2Activity activity = instance;
        if (activity == null) {
            return false;
        }
        pendingDestination = destination;
        SessionLog.i(activity, "pickFolder: destination=" + destination
                + ", access=" + hasFileAccess(activity) + ", asked=" + askedForAccess);
        activity.runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (!hasFileAccess(activity) && !askedForAccess) {
                    askedForAccess = true;
                    SessionLog.i(activity, "pickFolder: opening the All-files-access page");
                    requestFileAccess(activity);
                } else {
                    openTreePicker(activity);
                }
            }
        });
        return true;
    }

    private static void openTreePicker(Activity activity) {
        SessionLog.i(activity, "pickFolder: opening the folder picker");
        picking = true;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        activity.startActivityForResult(intent, REQUEST_TREE);
    }

    private static boolean hasFileAccess(Activity activity) {
        if (Build.VERSION.SDK_INT >= 30) {
            return Environment.isExternalStorageManager();
        }
        return activity.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
    }

    private static void requestFileAccess(Activity activity) {
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                activity.startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + activity.getPackageName())));
            } else {
                activity.requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, REQUEST_TREE);
            }
        } catch (Exception e) {
            Log.w(TAG, "no file-access page: picking without it", e);
            askedForAccess = false;
            openTreePicker(activity);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        if (requestCode == REQUEST_TREE) {
            openTreePicker(this);
            return;
        }
        super.onRequestPermissionsResult(requestCode, permissions, results);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode != REQUEST_TREE) {
            super.onActivityResult(requestCode, resultCode, data);
            return;
        }
        picking = false;
        final Uri tree = resultCode == RESULT_OK && data != null ? data.getData() : null;
        final String destination = pendingDestination;
        pendingDestination = null;
        final Activity activity = this;
        SessionLog.i(this, "picker result: tree=" + tree + ", destination=" + destination);
        // The work runs off the UI thread; the native side waits for the callback.
        new Thread(new Runnable() {
            @Override
            public void run() {
                String path = "";
                if (tree != null && destination != null) {
                    String inPlace = realPath(tree);
                    if (inPlace != null) {
                        SessionLog.i(activity, "reading in place: " + inPlace);
                        path = inPlace;
                    } else {
                        path = copyTransactional(activity, tree, destination);
                    }
                }
                SessionLog.i(activity, "calling nativeFolderChosen(\"" + path + "\")");
                nativeFolderChosen(path);
            }
        }, "RA2-import").start();
    }

    /**
     * The filesystem path behind a tree URI of the system Files provider, when the app can read
     * it (in-place mode); null otherwise (the tree is then copied).
     */
    private static String realPath(Uri tree) {
        try {
            if (!"com.android.externalstorage.documents".equals(tree.getAuthority())) {
                return null;
            }
            String[] parts = DocumentsContract.getTreeDocumentId(tree).split(":", 2);
            String root = "primary".equalsIgnoreCase(parts[0])
                    ? Environment.getExternalStorageDirectory().getAbsolutePath()
                    : "/storage/" + parts[0];
            String path = parts.length > 1 && !parts[1].isEmpty() ? root + "/" + parts[1] : root;
            File dir = new File(path);
            // Listing is not enough: scoped storage can hide the files' contents from a
            // path read while the directory is visible. One file is opened as a probe.
            return dir.isDirectory() && dir.list() != null && readProbe(dir, 0)
                    ? dir.getAbsolutePath() : null;
        } catch (Exception e) {
            Log.w(TAG, "no path behind " + tree, e);
            return null;
        }
    }

    /** Whether one ordinary file (a few folders deep) can be opened by path. */
    private static boolean readProbe(File dir, int depth) {
        File[] children = dir.listFiles();
        if (children == null) {
            return false;
        }
        for (File child : children) {
            try {
                if (child.isDirectory()) {
                    if (depth < 3 && readProbe(child, depth + 1)) {
                        return true;
                    }
                } else if (child.isFile()) {
                    try (InputStream in = new java.io.FileInputStream(child)) {
                        return in.read() >= 0;
                    }
                }
            } catch (Exception e) {
                Log.w(TAG, "cannot read " + child, e);
            }
        }
        return false;
    }

    /**
     * Copies the picked tree into a fresh temporary folder and swaps it in as the staging folder
     * only when every file was copied and at least one arrived. Returns the staging folder, or
     * "" (the previous staging folder, if any, is untouched).
     */
    private static String copyTransactional(Activity activity, Uri tree, String destination) {
        final File target = new File(destination);
        final File temporary = new File(destination + ".tmp");
        deleteTree(temporary);
        if (!temporary.mkdirs() && !temporary.isDirectory()) {
            SessionLog.w(activity, "cannot create " + temporary, new java.io.IOException("mkdirs failed"));
            return "";
        }
        try {
            copyTree(activity, tree, DocumentsContract.getTreeDocumentId(tree), temporary);
            int files = countFiles(temporary);
            if (files == 0) {
                SessionLog.w(activity, "the picked folder has no files", new java.io.IOException("empty tree"));
                return "";
            }
            if (!replaceDirectory(temporary, target)) {
                SessionLog.w(activity, "cannot put " + temporary + " in place of " + target,
                        new java.io.IOException("rename failed"));
                return "";
            }
            SessionLog.i(activity, "staged " + files + " file(s) in " + target);
            return target.getAbsolutePath();
        } catch (Exception e) {
            SessionLog.w(activity, "the copy failed", e);
            return "";
        } finally {
            deleteTree(temporary);
        }
    }

    /** target becomes source; the old target is kept until the rename succeeded. */
    private static boolean replaceDirectory(File source, File target) {
        File backup = new File(target.getPath() + ".old");
        deleteTree(backup);
        boolean hadOld = target.exists();
        if (hadOld && !target.renameTo(backup)) {
            return false;
        }
        if (source.renameTo(target)) {
            deleteTree(backup);
            return true;
        }
        if (hadOld) {
            backup.renameTo(target);
        }
        return false;
    }

    private static int countFiles(File dir) {
        int count = 0;
        File[] children = dir.listFiles();
        if (children == null) {
            return 0;
        }
        for (File child : children) {
            count += child.isDirectory() ? countFiles(child) : 1;
        }
        return count;
    }

    private static void deleteTree(File file) {
        if (file == null || !file.exists()) {
            return;
        }
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteTree(child);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }

    private static void copyTree(Activity activity, Uri tree, String documentId, File out) throws Exception {
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, documentId);
        try (Cursor c = activity.getContentResolver().query(children, new String[]{
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE}, null, null, null)) {
            if (c == null) {
                throw new IllegalStateException("the folder listing is unavailable");
            }
            while (c.moveToNext()) {
                String id = c.getString(0);
                String name = c.getString(1);
                String mime = c.getString(2);
                if (name == null || name.equals(".") || name.equals("..") || name.indexOf('/') >= 0) {
                    continue;   // never escape the temporary folder
                }
                File target = new File(out, name);
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                    if (target.mkdirs() || target.isDirectory()) {
                        copyTree(activity, tree, id, target);
                    }
                } else {
                    Uri doc = DocumentsContract.buildDocumentUriUsingTree(tree, id);
                    try (InputStream in = activity.getContentResolver().openInputStream(doc);
                         OutputStream os = new FileOutputStream(target)) {
                        if (in == null) {
                            throw new IllegalStateException("cannot open " + name);
                        }
                        byte[] buf = new byte[1 << 16];
                        int n;
                        while ((n = in.read(buf)) > 0) {
                            os.write(buf, 0, n);
                        }
                    }
                }
            }
        }
    }
}
