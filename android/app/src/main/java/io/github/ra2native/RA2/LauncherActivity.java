package io.github.ra2native.RA2;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * The launcher shown before the game (portrait, PLAN1 U1): the game choice, the Mobile/PC
 * control profile, the mod for each game, the game-data status and Play. Everything else
 * is under "More settings".
 *
 * Mobile (the fresh-install default) is touch: no pointer, the touch controls and the
 * mobile command rail. PC is the desktop rules: the game's pointer and mouse/keyboard.
 * The two profiles are a view of the existing "controls" setting - the same value the
 * native host reads - not a second settings system: Mobile is mobile/hybrid, PC is
 * classic/modern, and a saved value is never overwritten unless the player taps.
 *
 * The look keeps the RA2Modern concept's palette and follows the AntiSlopUI rules:
 * flat colours, a small type scale, a radius scale, no emoji or gradient, labelled controls.
 */
public class LauncherActivity extends Activity {
    // key, label, values, names, help - the game and the control profile are their own controls.
    private static final String[][] CHOICES = {
        {"perflog", "Performance stats", "off|on", "Off|On",
         "The three-finger overlay and its log line: FPS, game ticks, stage times. Off: no per-frame measurement."},
        {"twofinger", "Two-finger tap", "rightclick|none", "Right click|Nothing (faster taps)",
         "Right click keeps a 100 ms window to recognize a two-finger tap. Nothing sends single-finger commands as soon as you lift."},
        {"holdms", "Long-press time", "450|350|600", "450 ms|350 ms|600 ms",
         "How long a still finger takes to be a held tap or start a selection box."},
        {"doubletapms", "Double-tap time", "500|300|700", "500 ms|300 ms|700 ms",
         "The longest gap between two taps still taken as a double tap."},
        {"touchslop", "Gesture sensitivity", "10|6|16", "Normal|High|Low",
         "How far a finger moves before it is a swipe or drag; High is more sensitive."},
        {"camspeed", "Camera speed", "100|50|150|200", "100%|50%|150%|200%",
         "How far the map moves with the finger."},
        {"modmenu", "Mod menu", "shell|classic", "CnCNet Shell|Classic Menu",
         "Use the CnCNet-style mod shell or launch straight into the classic in-game menu."},
        {"displayview", "Display View", "widescreen|normalscreen", "Widescreen|Normalscreen",
         "Widescreen fills the screen aspect ratio; Normalscreen uses classic 4:3. Applies to vanilla games and all mods."},
        {"scaling", "Picture scaling", "sharp|nearest|smooth", "Sharp|Fast (Nearest)|Smooth",
         "Fast (Nearest) lowers GPU load on Mali/older GPUs. Sharp keeps crisp pixel edges."},
    };
    private static final String[][] SWITCHES = {
        {"tapagain", "Tap again to deploy", "A second tap on a selected unit deploys or undeploys it."},
        {"doubletap", "Double-tap type select", "A double tap selects your units of that type (never in Mobile)."},
        {"zoomgestures", "Pinch zoom", "Two fingers pinching over the map zoom it in play."},
        {"zoomout", "Zoom out below 1x (2x res)", "Allows 0.5x zoom-out at 2x software resolution. Keep Off for 2x-3x higher FPS on most phones."},
        {"edgescroll", "Edge scrolling", "The map scrolls when the pointer stays at the picture's edge."},
        {"haptics", "Haptics", "A short vibration when a held tap fires or two fingers tap."},
    };
    private static final Map<String, String> DEFAULTS = new LinkedHashMap<>();
    static {
        DEFAULTS.put("game", "ra2");
        DEFAULTS.put("controls", "mobile");
        DEFAULTS.put("tapagain", "on");
        DEFAULTS.put("doubletap", "on");
        DEFAULTS.put("zoomgestures", "on");
        DEFAULTS.put("zoomout", "off");
        DEFAULTS.put("edgescroll", "on");
        DEFAULTS.put("haptics", "off");
        DEFAULTS.put("perflog", "off");
        DEFAULTS.put("twofinger", "rightclick");
        DEFAULTS.put("holdms", "450");
        DEFAULTS.put("doubletapms", "500");
        DEFAULTS.put("touchslop", "10");
        DEFAULTS.put("camspeed", "100");
        DEFAULTS.put("modmenu", "shell");
        DEFAULTS.put("displayview", "widescreen");
        DEFAULTS.put("scaling", "sharp");
        // The mod each game runs (mod_catalog.hpp's selection_key: plain keys, the ones
        // the engine reads). Empty is the game itself.
        DEFAULTS.put("mod_ra2", "");
        DEFAULTS.put("mod_yr", "");
        // The extension layers, as the launcher's switches leave them: both on unless
        // turned off. They are handed to the start as RA2_NATIVE_EXTENSIONS when a mod is
        // chosen.
        DEFAULTS.put("ext_phobos", "on");
        DEFAULTS.put("ext_ares", "on");
    }

    // The concept's palette. Pairs checked: text on background and the play button's
    // dark text on the accent are all well above 4.5:1.
    private static final int BG = 0xFF101512;
    private static final int PANEL = 0xFF171F1B;
    private static final int LINE = 0xFF38483F;
    private static final int MUTED = 0xFF92A398;
    private static final int TEXT = 0xFFE4EDE5;
    private static final int ACCENT = 0xFFA8DF79;
    private static final int ACCENT_TEXT = 0xFF182417;
    private static final int YR_ACCENT = 0xFFC9A3E3;
    private static final int WARN = 0xFFE8B47C;

    private final Map<String, String> values = new LinkedHashMap<>();
    private final Map<String, Spinner> spinners = new LinkedHashMap<>();
    private final Map<String, Switch> checks = new LinkedHashMap<>();
    private final Map<String, LinearLayout> gameCards = new LinkedHashMap<>();
    private final Map<String, TextView> gameNames = new LinkedHashMap<>();
    private final Map<String, TextView> gameSelected = new LinkedHashMap<>();
    private LinearLayout content;
    private LinearLayout tabsBar;
    private LinearLayout controlsTab, displayTab, systemTab;
    private LinearLayout advanced;
    private TextView advancedButton, mobileButton, pcButton, profileNote, railAction;
    private TextView status;
    private TextView gameFolderText, gameDataStatusText, fileAccessText, fileAccessButton;
    private LinearLayout modsList;
    private TextView modsNote, modStatus, runSummary;
    private Switch phobosLayer, aresLayer;
    private List<ModsCatalog.Entry> modEntries = new ArrayList<>();
    private String tab = "controls";

    private int dp(float value) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics());
    }

    private GradientDrawable shape(int fill, float radiusDp, int stroke) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(radiusDp));
        if (stroke != 0) shape.setStroke(dp(1), stroke);
        return shape;
    }

    private TextView label(String text, float size, int color, boolean medium) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, size);
        view.setTextColor(color);
        if (medium) view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return view;
    }

    private TextView mono(String text, float size, int color) {
        TextView view = label(text, size, color, false);
        view.setTypeface(Typeface.MONOSPACE);
        return view;
    }

    private LinearLayout panel() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(shape(PANEL, 6, LINE));
        box.setPadding(dp(13), dp(13), dp(13), dp(13));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(13);
        content.addView(box, params);
        return box;
    }

    private void head(LinearLayout panel, String title, String eyebrow) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        TextView h = mono(title.toUpperCase(), 11, 0xFFC3D0C5);
        h.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        h.setLetterSpacing(0.12f);
        row.addView(h, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        if (eyebrow != null) {
            TextView e = mono(eyebrow.toUpperCase(), 10, MUTED);
            e.setLetterSpacing(0.15f);
            row.addView(e);
        }
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        params.bottomMargin = dp(9);
        panel.addView(row, params);
    }

    private LinearLayout row(LinearLayout parent, boolean first) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(10), 0, dp(10));
        if (!first) {
            View line = new View(this);
            line.setBackgroundColor(0xFF344039);
            parent.addView(line, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)));
        }
        parent.addView(row);
        return row;
    }

    private LinearLayout textBlock(LinearLayout row, String title, String help) {
        LinearLayout block = new LinearLayout(this);
        block.setOrientation(LinearLayout.VERTICAL);
        block.addView(label(title, 13, TEXT, true));
        if (help != null) block.addView(label(help, 11, MUTED, false));
        row.addView(block, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        return block;
    }

    // The settings file: the native app's own choice of folder (shared storage with
    // All-files access, else the app's private one).
    private File settingsFile() {
        File internal = new File(getFilesDir(), "RA2Native/settings");
        if (Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()) {
            File dir = new File(Environment.getExternalStorageDirectory(), "Documents/Ra2Native");
            if (dir.isDirectory() || dir.mkdirs()) return new File(dir, "settings");
        }
        File dir = internal.getParentFile();
        if (dir != null) dir.mkdirs();
        return internal;
    }

    private void load() {
        values.putAll(DEFAULTS);
        java.util.Set<String> stored = new java.util.HashSet<>();
        String legacyMod = null;
        try (FileInputStream in = new FileInputStream(settingsFile())) {
            byte[] buffer = new byte[(int) Math.min(settingsFile().length(), 1 << 20)];
            int n = in.read(buffer);
            for (String line : new String(buffer, 0, Math.max(n, 0), "UTF-8").split("\n")) {
                int eq = line.indexOf('=');
                if (eq <= 0) continue;
                String key = line.substring(0, eq).trim();
                stored.add(key);
                if (key.equals("mod")) legacyMod = line.substring(eq + 1).trim();
                if (key.startsWith("enh_")) values.put(key.substring(4), line.substring(eq + 1).trim());
                else if (key.equals("game") || key.startsWith("mod_") || key.startsWith("ext_"))
                    values.put(key, line.substring(eq + 1).trim());
            }
        } catch (Exception e) {
            // no file yet: the defaults
            SessionLog.i(this, "settings: nothing read from " + settingsFile() + " (" + e + "), the defaults");
        }
        // The older single "mod" migrates once into the current game's key: a key
        // present in the file - even empty - is the choice, so an explicit None is
        // never overridden (PLANTOMODS M2, mod_catalog.hpp's selection).
        String key = modKey();
        if (legacyMod != null)
            values.put(key, ModsCatalog.selection(stored.contains(key), values.get(key), legacyMod));
        SessionLog.i(this, "settings read from " + settingsFile() + ": " + values);
    }

    // The settings keys stored without the "enh_" prefix: the game's own choice, the
    // per-game mod (mod_catalog.hpp's selection_key) and the layer switches - the keys
    // the engine or the start reads.
    private static boolean plain(String key) {
        return key.equals("game") || key.startsWith("mod_") || key.startsWith("ext_");
    }

    private void save() {
        File file = settingsFile();
        Map<String, String> lines = new LinkedHashMap<>();
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] buffer = new byte[(int) Math.min(file.length(), 1 << 20)];
            int n = in.read(buffer);
            for (String line : new String(buffer, 0, Math.max(n, 0), "UTF-8").split("\n")) {
                int eq = line.indexOf('=');
                if (eq > 0) lines.put(line.substring(0, eq).trim(), line.substring(eq + 1).trim());
            }
        } catch (Exception ignored) {
        }
        for (Map.Entry<String, String> e : values.entrySet())
            lines.put(plain(e.getKey()) ? e.getKey() : "enh_" + e.getKey(), e.getValue());
        StringBuilder text = new StringBuilder();
        for (Map.Entry<String, String> e : lines.entrySet()) text.append(e.getKey()).append('=').append(e.getValue()).append('\n');
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(text.toString().getBytes("UTF-8"));
        } catch (Exception e) {
            status.setText("The settings could not be saved: " + e.getMessage());
            SessionLog.w(this, "the settings could not be saved to " + file, e);
            return;
        }
        SessionLog.i(this, "settings written to " + file + ": " + values);
    }

    private String gameFolder() {
        File inPlace = readInPlaceDir();
        if (inPlace != null && inPlace.isDirectory()) return inPlace.getAbsolutePath();
        File imported = new File(settingsFile().getParentFile(), "GameData");
        if (imported.isDirectory() && hasRequiredGameData(imported, yrGame()).isEmpty())
            return "Imported in app storage (" + imported.getAbsolutePath() + ")";
        return "not chosen yet (tap Choose folder or press Play)";
    }

    private File readInPlaceDir() {
        for (File file : new File[]{new File(getFilesDir(), "RA2Native/in_place"),
                                    new File(Environment.getExternalStorageDirectory(), "Documents/Ra2Native/in_place")}) {
            try (FileInputStream in = new FileInputStream(file)) {
                byte[] buffer = new byte[1024];
                int n = in.read(buffer);
                if (n > 0) {
                    String p = new String(buffer, 0, n, "UTF-8").trim();
                    if (!p.isEmpty()) return new File(p);
                }
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private void writeInPlaceDir(File dir) {
        File file = new File(settingsFile().getParentFile(), "in_place");
        File parent = file.getParentFile();
        if (parent != null) parent.mkdirs();
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write((dir.getAbsolutePath() + "\n").getBytes("UTF-8"));
        } catch (Exception e) {
            SessionLog.w(this, "could not write in_place to " + file, e);
        }
    }

    private static File findChildIgnoreCase(File dir, String targetName) {
        File[] files = dir == null ? null : dir.listFiles();
        if (files == null) return null;
        for (File f : files) {
            if (f.isFile() && f.getName().equalsIgnoreCase(targetName)) return f;
        }
        return null;
    }

    private static String hasRequiredGameData(File dir, boolean yr) {
        if (dir == null || !dir.isDirectory()) return "folder not found";
        String[] reqMix = yr
                ? new String[]{"ra2.mix", "language.mix", "multi.mix", "theme.mix",
                               "ra2md.mix", "langmd.mix", "multimd.mix", "thememd.mix"}
                : new String[]{"ra2.mix", "language.mix", "multi.mix", "theme.mix"};
        List<String> missing = new ArrayList<>();
        for (String m : reqMix) {
            if (findChildIgnoreCase(dir, m) == null) missing.add(m);
        }
        if (findChildIgnoreCase(dir, "binkw32.dll") == null) missing.add("BINKW32.DLL");
        String exe = yr ? "gamemd.exe" : "game.exe";
        if (findChildIgnoreCase(dir, exe) == null) missing.add(exe);
        return missing.isEmpty() ? "" : "Missing: " + join(missing, ", ");
    }

    private static boolean hasAllFilesAccess() {
        if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
        return true;
    }

    private void openAllFilesAccessSettings() {
        if (Build.VERSION.SDK_INT < 30) return;
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
            } catch (Exception e2) {
                SessionLog.w(this, "could not open All files access settings", e2);
            }
        }
    }

    private void refreshDataStatus() {
        if (gameFolderText != null) gameFolderText.setText(gameFolder());
        if (gameDataStatusText != null) {
            boolean yr = yrGame();
            File inPlace = readInPlaceDir();
            File imported = new File(settingsFile().getParentFile(), "GameData");
            String check = null;
            if (inPlace != null) {
                check = hasRequiredGameData(inPlace, yr);
                if (!check.isEmpty() && imported.isDirectory()) {
                    String impCheck = hasRequiredGameData(imported, yr);
                    if (impCheck.isEmpty()) check = "";
                }
            } else if (imported.isDirectory()) {
                check = hasRequiredGameData(imported, yr);
            }
            if (check == null) {
                gameDataStatusText.setText("No game folder selected yet.");
                gameDataStatusText.setTextColor(MUTED);
            } else if (check.isEmpty()) {
                gameDataStatusText.setText((yr ? "Yuri's Revenge" : "Red Alert 2") + " files ready.");
                gameDataStatusText.setTextColor(ACCENT);
            } else {
                gameDataStatusText.setText(check);
                gameDataStatusText.setTextColor(WARN);
            }
        }
        if (fileAccessText != null && Build.VERSION.SDK_INT >= 30) {
            boolean granted = hasAllFilesAccess();
            fileAccessText.setText(granted
                    ? "Granted (reads game folder & mods directly in place)"
                    : "Off \u2014 tap Grant so Android 13+ can read game files");
            fileAccessText.setTextColor(granted ? ACCENT : WARN);
            if (fileAccessButton != null) {
                fileAccessButton.setText(granted ? "Settings" : "Grant");
                fileAccessButton.setTextColor(granted ? MUTED : ACCENT);
            }
        }
    }

    // The Mobile/PC profile is a view of the existing "controls" setting: Mobile is
    // mobile/hybrid, PC classic/modern (the original desktop rules).
    private String profile() {
        String v = values.get("controls");
        return ("mobile".equals(v) || "hybrid".equals(v)) ? "mobile" : "pc";
    }
    private void setProfile(String p) {
        if (p.equals(profile())) return;
        // PC uses the original desktop rules; Mobile the touch scheme. A saved value is only
        // overwritten by this explicit tap (PLAN1 U1: no silent migration).
        values.put("controls", p.equals("mobile") ? "mobile" : "classic");
        SessionLog.i(this, "control profile: " + p + " (controls=" + values.get("controls") + ")");
        save();
        refresh();
    }

    private void refresh() {
        boolean yr = "yr".equals(values.get("game"));
        for (Map.Entry<String, LinearLayout> card : gameCards.entrySet()) {
            boolean active = card.getKey().equals(values.get("game"));
            int accent = card.getKey().equals("yr") ? YR_ACCENT : ACCENT;
            card.getValue().setBackground(shape(0xFF19241E, 6, active ? accent : 0xFF48524A));
            gameSelected.get(card.getKey()).setVisibility(active ? View.VISIBLE : View.INVISIBLE);
            gameNames.get(card.getKey()).setTextColor(active ? accent : TEXT);
        }
        boolean mobile = "mobile".equals(profile());
        if (mobileButton != null) {
            mobileButton.setBackground(shape(mobile ? ACCENT : PANEL, 4, mobile ? 0 : LINE));
            mobileButton.setTextColor(mobile ? ACCENT_TEXT : MUTED);
            pcButton.setBackground(shape(!mobile ? ACCENT : PANEL, 4, !mobile ? 0 : LINE));
            pcButton.setTextColor(!mobile ? ACCENT_TEXT : MUTED);
            profileNote.setText(mobile
                    ? "Touch: no pointer, the touch controls and the command rail."
                    : "Mouse and keyboard: the game's pointer is shown. No mouse? Connect one, or pick Mobile.");
            if (railAction != null) railAction.setVisibility(mobile ? View.VISIBLE : View.GONE);
        }
        if (phobosLayer != null) {
            phobosLayer.setEnabled(NativeCapabilities.PHOBOS && yrGame());
            aresLayer.setEnabled(NativeCapabilities.ARES && yrGame());
        }
        refreshDataStatus();
        refreshRunSummary();
    }

    // ---- mods (PLAN2.md section 6) --------------------------------------------------------
    // The game the list is for keeps its own choice: mod_yr or mod_ra2, read by the engine
    // (main.cpp reads app_settings; mod_catalog.hpp names the keys).
    private String modKey() { return "yr".equals(values.get("game")) ? "mod_yr" : "mod_ra2"; }

    private String modChoice() {
        String chosen = values.get(modKey());
        return chosen == null ? "" : chosen;
    }

    // The layer switches (plain settings keys, beside the mod choice). Phobos is on
    // unless turned off; Ares is a switch only in a build that links it
    // (NativeCapabilities, from the native capability contract). YR extensions only
    // exist for Yuri's Revenge: Red Alert 2 starts them off and offers no switch.
    private boolean yrGame() { return "yr".equals(values.get("game")); }
    private boolean layerOn(String key) { return "on".equals(values.get(key)); }
    private boolean phobosOn() { return yrGame() && NativeCapabilities.PHOBOS && layerOn("ext_phobos"); }
    private boolean aresOn() { return yrGame() && NativeCapabilities.ARES && layerOn("ext_ares"); }

    // What a start turns on: a mod chosen in YR and at least one offered layer on.
    private boolean layersForSelection() { return !modChoice().isEmpty() && (phobosOn() || aresOn()); }

    private String layerSummary() {
        if (!yrGame()) return "Yuri's Revenge only";
        String phobos = NativeCapabilities.PHOBOS ? (layerOn("ext_phobos") ? "Phobos on" : "Phobos off")
                                                  : "Phobos not in this build";
        String ares = NativeCapabilities.ARES ? (layerOn("ext_ares") ? "Ares on" : "Ares off")
                                              : "Ares not in this build";
        return phobos + " \u00B7 " + ares;
    }

    private ModsCatalog.Entry selectedMod() {
        String chosen = modChoice();
        if (chosen.isEmpty()) return null;
        for (ModsCatalog.Entry entry : modEntries) if (entry.folder.equalsIgnoreCase(chosen)) return entry;
        return null;
    }

    private static String gameName(String game) {
        String g = game == null ? "" : game.trim();
        if (g.equalsIgnoreCase("yr") || g.equalsIgnoreCase("yuri")) return "Yuri's Revenge";
        if (g.equalsIgnoreCase("ra2")) return "Red Alert 2";
        return "both games";
    }

    private static String join(List<String> parts, String separator) {
        StringBuilder text = new StringBuilder();
        for (String part : parts) text.append(text.length() == 0 ? "" : separator).append(part);
        return text.toString();
    }

    private static String upper(String text) { return text.toUpperCase(java.util.Locale.ROOT); }

    // The folder the mods are read from: beside the settings file (what the engine calls
    // its support folder), and the game folder too - the engine looks in both.
    private File gameFolderFile() {
        String folder = gameFolder();
        File dir = folder.startsWith("/") ? new File(folder) : null;
        return dir != null && dir.isDirectory() ? dir : null;
    }

    private void loadMods() {
        if (modsList == null) return;
        modsList.removeAllViews();
        boolean yuri = "yr".equals(values.get("game"));
        File settingsDir = settingsFile().getParentFile();
        File gameDir = gameFolderFile();
        try {
            modEntries = ModsCatalog.scan(settingsDir, gameDir, yuri, phobosOn(), aresOn());
        } catch (Exception e) {
            modEntries = new ArrayList<>();
            SessionLog.w(this, "mods: the Mods folder could not be read", e);
        }
        String chosen = modChoice();
        boolean found = chosen.isEmpty();

        // The vanilla row first: the game itself is always a choice.
        modsList.addView(modCard("No mod (vanilla)", "The game's own rules, art and units.",
                chosen.isEmpty() ? "IN USE" : "", ACCENT, chosen.isEmpty(), false,
                () -> selectMod("")), cardParams());

        for (ModsCatalog.Entry entry : modEntries) {
            boolean selected = entry.folder.equalsIgnoreCase(chosen);
            found = found || selected;
            List<String> sub = new ArrayList<>();
            if (!entry.version.isEmpty()) sub.add("v" + entry.version);
            if (!entry.description.isEmpty()) sub.add(entry.description);
            List<String> needs = new ArrayList<>();
            for (String name : ModsCatalog.requirementNames(entry.requires))
                if (!name.equalsIgnoreCase("base")) needs.add(name);
            if (!needs.isEmpty()) sub.add("needs " + join(needs, ", "));
            if (!entry.issues.isEmpty()) sub.add("check files: " + join(entry.issues, "; "));
            if (!entry.runsHere) sub.add(entry.gameKnown ? "for " + gameName(entry.game) + " only" : "unknown Game=");

            String state = "";
            int color = MUTED;
            if (!entry.runsHere) {
                state = entry.gameKnown ? "FOR " + upper(gameName(entry.game)) : "UNKNOWN GAME";
                color = YR_ACCENT;
            } else if (!entry.issues.isEmpty()) {
                state = "CHECK FILES (" + entry.issues.size() + ")";
                color = WARN;
            } else if (!entry.missing.isEmpty()) {
                state = "TEST: MISSING " + upper(join(entry.missing, ", "));
                color = WARN;
            } else if (selected) {
                state = "IN USE";
                color = ACCENT;
            }
            // Missing extension behavior is advisory: users can launch a mod to
            // test its supported subset while the warning stays visible.
            boolean usable = ModsCatalog.selectable(entry);
            modsList.addView(modCard(entry.title(), join(sub, " \u00B7 "), state, color, selected,
                    !usable, () -> chooseMod(entry), () -> confirmRemove(entry)), cardParams());
        }

        int zips = ModsCatalog.pendingZips(settingsDir, gameDir);
        modsNote.setText((yuri ? "Yuri's Revenge" : "Red Alert 2") + " \u00B7 " + modEntries.size()
                + " installed \u00B7 each game keeps its own choice");
        if (!found) {
            modStatus.setTextColor(WARN);
            modStatus.setText("The chosen mod '" + chosen + "' is not in the Mods folder: choose another mod or No mod.");
        } else if (zips > 0) {
            modStatus.setTextColor(MUTED);
            modStatus.setText(zips + " .zip archive" + (zips == 1 ? "" : "s")
                    + " will be unpacked into the Mods folder at the next start.");
        } else {
            modStatus.setTextColor(MUTED);
            modStatus.setText("Layers: " + layerSummary());
        }
        refreshRunSummary();
    }

    // A row of the Mods list: the name and what it needs, and on the right its state.
    private View modCard(String title, String sub, String state, int stateColor, boolean selected,
                         boolean dim, Runnable onTap) {
        return modCard(title, sub, state, stateColor, selected, dim, onTap, null);
    }

    // The same row with a long-press action (Remove on a mod).
    private View modCard(String title, String sub, String state, int stateColor, boolean selected,
                         boolean dim, Runnable onTap, Runnable onLongPress) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(11), dp(9), dp(11), dp(9));
        box.setBackground(shape(selected ? 0xFF1E2C23 : 0xFF131B16, 4, selected ? ACCENT : 0xFF2E3A33));
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(label(title, 13, selected ? ACCENT : (dim ? MUTED : TEXT), true),
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        if (!state.isEmpty()) top.addView(mono(state, 9, stateColor));
        box.addView(top);
        if (!sub.isEmpty()) {
            TextView help = label(sub, 11, dim ? 0xFF7E8C82 : MUTED, false);
            help.setPadding(0, dp(2), 0, 0);
            box.addView(help);
        }
        box.setOnClickListener(v -> onTap.run());
        if (onLongPress != null) box.setOnLongClickListener(v -> {
            onLongPress.run();
            return true;
        });
        return box;
    }

    private LinearLayout.LayoutParams cardParams() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(6);
        return params;
    }

    // Long-press on a mod: remove it after an explicit confirmation. Only the
    // managed mod folder can be deleted (a direct child of a Mods folder: never
    // the base game or the saves), and a selected mod is cleared first
    // (PLANTOMODS M2).
    private void confirmRemove(ModsCatalog.Entry entry) {
        if (!ModsCatalog.removable(entry.path)) {
            modStatus.setTextColor(WARN);
            modStatus.setText("'" + entry.folder + "' cannot be removed from here: it is not a folder directly in Mods.");
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Remove " + entry.title() + "?")
                .setMessage("Deletes the mod folder " + entry.path + ". The game itself and your saves are not touched.")
                .setNegativeButton("Keep", null)
                .setPositiveButton("Remove", (dialog, which) -> removeMod(entry))
                .show();
    }

    // Deletes one mod folder off the UI thread (a mod can hold thousands of files).
    // The folder leaves the catalog at once through one rename to a hidden
    // .removing- name, so a cancelled removal never leaves a half-listed mod; the
    // hidden rest is deleted at the next clean-up.
    private void removeMod(ModsCatalog.Entry entry) {
        if (busy()) {
            modStatus.setTextColor(MUTED);
            modStatus.setText("Another import or removal is running.");
            return;
        }
        boolean selected = entry.folder.equalsIgnoreCase(modChoice());
        if (selected) {
            values.put(modKey(), "");
            save();
        }
        File parent = entry.path.getParentFile();
        if (parent == null) {
            modStatus.setTextColor(WARN);
            modStatus.setText("Could not remove " + entry.folder + ".");
            return;
        }
        File trash = new File(parent, ".removing-" + entry.folder);
        for (int n = 2; trash.exists(); ++n) trash = new File(parent, ".removing-" + entry.folder + "-" + n);
        if (!entry.path.renameTo(trash)) {
            SessionLog.w(this, "mods: could not move " + entry.folder + " aside", new IOException("rename failed"));
            modStatus.setTextColor(WARN);
            modStatus.setText("Could not remove " + entry.folder + ".");
            loadMods();
            return;
        }
        SessionLog.i(this, "mods: removing " + entry.folder + (selected ? " (was selected)" : ""));
        final File removal = trash;
        startBusy("Remove " + entry.title(), "Deleting " + entry.folder + "\u2026", () -> deleteTree(removal), () -> {
            loadMods();
            modStatus.setTextColor(MUTED);
            modStatus.setText(busyCancel.get()
                    ? "Removal stopped: the rest is cleaned at the next start."
                    : "Removed " + entry.folder + ".");
        });
    }

    // One worker at a time: the busy dialog owns the UI while an import or a
    // removal runs, and Cancel only asks the worker to stop.
    private AlertDialog busyDialog;
    private ProgressBar busyBar;
    private TextView busyText;
    private Thread busyThread;
    private final AtomicBoolean busyCancel = new AtomicBoolean();

    private boolean busy() { return busyThread != null; }

    private void startBusy(String title, String text, Runnable work, Runnable done) {
        busyBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        busyBar.setMax(1000);
        busyBar.setIndeterminate(true);
        busyText = label(text, 12, TEXT, false);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(8), dp(18), 0);
        box.addView(busyText);
        box.addView(busyBar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        busyCancel.set(false);
        busyDialog = new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(box)
                .setNegativeButton("Cancel", (dialog, which) -> busyCancel.set(true))
                .setCancelable(false)
                .show();
        busyThread = new Thread(() -> {
            try {
                work.run();
            } catch (RuntimeException | Error e) {
                SessionLog.w(this, "the background task failed", e);
            } finally {
                runOnUiThread(() -> {
                    finishBusy();
                    done.run();
                });
            }
        }, "ra2-mod-busy");
        busyThread.start();
    }

    private void finishBusy() {
        if (busyDialog != null) busyDialog.dismiss();
        busyDialog = null;
        busyBar = null;
        busyText = null;
        busyThread = null;
    }

    // From the worker: a progress line on the UI thread (0..1 of the work known).
    private void busyProgress(long done, long total, String text) {
        runOnUiThread(() -> {
            if (busyText == null) return;
            busyText.setText(text);
            if (busyBar != null && total > 0) {
                busyBar.setIndeterminate(false);
                busyBar.setProgress((int) Math.min(1000, done * 1000 / total));
            }
        });
    }

    // Deletes a tree without following links; stops when Cancel was tapped.
    private void deleteTree(File root) {
        long[] deleted = {0};
        try {
            Files.walkFileTree(root.toPath(), new SimpleFileVisitor<Path>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    if (busyCancel.get()) return FileVisitResult.TERMINATE;
                    Files.delete(file);
                    busyProgress(++deleted[0], 0, "Deleting\u2026 " + deleted[0] + " files");
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path dir, IOException failure) throws IOException {
                    if (failure != null) throw failure;
                    if (busyCancel.get()) return FileVisitResult.TERMINATE;
                    Files.delete(dir);
                    return FileVisitResult.CONTINUE;
                }
            });
            if (busyCancel.get()) SessionLog.i(this, "mods: removal cancelled, the rest is cleaned at the next start");
        } catch (IOException | SecurityException e) {
            SessionLog.w(this, "mods: could not delete " + root, e);
        }
    }

    // A hidden .removing- folder left by a cancelled removal: deleted in the
    // background at start.
    private void cleanupRemoved() {
        File settingsDir = settingsFile().getParentFile();
        File gameDir = gameFolderFile();
        for (File root : new File[]{settingsDir, gameDir}) {
            File mods = ModsCatalog.childNamed(root, "Mods");
            File[] children = mods == null ? null : mods.listFiles();
            if (children == null) continue;
            for (File child : children) {
                if (!child.isDirectory() || !child.getName().startsWith(".removing-")) continue;
                Thread cleanup = new Thread(() -> deleteTree(child), "ra2-mod-cleanup");
                cleanup.setDaemon(true);
                cleanup.start();
            }
        }
    }

    private static final int PICK_ZIP = 4001;
    private static final int PICK_GAME_FOLDER = 4002;

    private void pickGameFolder() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(intent, PICK_GAME_FOLDER);
        } catch (Exception e) {
            if (status != null) status.setText("No folder picker available: " + e.getMessage());
        }
    }

    private static String resolveTreePath(Uri tree) {
        if (tree == null) return null;
        if ("file".equalsIgnoreCase(tree.getScheme()) && tree.getPath() != null) {
            File dir = new File(tree.getPath());
            return dir.isDirectory() && dir.list() != null ? dir.getAbsolutePath() : null;
        }
        if (!"com.android.externalstorage.documents".equals(tree.getAuthority())) return null;
        try {
            String[] parts = DocumentsContract.getTreeDocumentId(tree).split(":", 2);
            String vol = parts[0];
            String rel = parts.length > 1 ? parts[1] : "";
            String path;
            if ("primary".equalsIgnoreCase(vol)) {
                String root = Environment.getExternalStorageDirectory().getAbsolutePath();
                path = rel.isEmpty() ? root : root + "/" + rel;
            } else if ("home".equalsIgnoreCase(vol)) {
                String root = new File(Environment.getExternalStorageDirectory(), "Documents").getAbsolutePath();
                path = rel.isEmpty() ? root : root + "/" + rel;
            } else if ("raw".equalsIgnoreCase(vol)) {
                path = rel;
            } else {
                String root = "/storage/" + vol;
                path = rel.isEmpty() ? root : root + "/" + rel;
            }
            if (path == null || path.isEmpty()) return null;
            File dir = new File(path);
            if (!dir.isDirectory() || dir.list() == null) return null;
            // Verify at least one file is readable by path (scoped storage can allow list() but block open()).
            if (probeReadable(dir, 0)) return resolveGameSubdir(dir).getAbsolutePath();
        } catch (Exception ignored) {
        }
        return null;
    }

    private static boolean probeReadable(File dir, int depth) {
        File[] files = dir.listFiles();
        if (files == null) return false;
        int tried = 0;
        for (File f : files) {
            try {
                if (f.isDirectory()) {
                    if (depth < 2 && probeReadable(f, depth + 1)) return true;
                } else if (f.isFile() && tried < 5) {
                    tried++;
                    try (InputStream in = new FileInputStream(f)) {
                        if (f.length() == 0 || in.read() >= 0) return true;
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return false;
    }

    private static File resolveGameSubdir(File dir) {
        if (findChildIgnoreCase(dir, "ra2.mix") != null || findChildIgnoreCase(dir, "ra2md.mix") != null)
            return dir;
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                if (f.isDirectory() && (findChildIgnoreCase(f, "ra2.mix") != null || findChildIgnoreCase(f, "ra2md.mix") != null))
                    return f;
            }
        }
        return dir;
    }

    private static boolean isWantedGameFile(String name) {
        if (name == null || name.isEmpty()) return false;
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.startsWith("._")) return false;
        if (lower.equals("game.exe") || lower.equals("gamemd.exe") || lower.equals("binkw32.dll")) return true;
        return lower.endsWith(".mix") || lower.endsWith(".ini") || lower.endsWith(".csf")
                || lower.endsWith(".pkt") || lower.endsWith(".mmx") || lower.endsWith(".map")
                || lower.endsWith(".mpr") || lower.endsWith(".yrm") || lower.endsWith(".yro");
    }

    private void importGameFolderFromTree(Uri tree) {
        if (busy()) return;
        File gameData = new File(settingsFile().getParentFile(), "GameData");
        if (!gameData.isDirectory()) gameData.mkdirs();
        final boolean yr = yrGame();
        final String[] result = new String[]{""};
        startBusy("Import game files", "Scanning folder\u2026", () -> {
            try {
                int[] copied = new int[]{0};
                boolean[] foundMix = new boolean[]{false};
                copyWantedTree(tree, DocumentsContract.getTreeDocumentId(tree), gameData, 0, copied, foundMix);
                String check = hasRequiredGameData(gameData, yr);
                result[0] = check.isEmpty() ? ("Imported " + copied[0] + " game file(s).") : check;
            } catch (Exception e) {
                SessionLog.w(this, "game folder SAF copy failed", e);
                result[0] = "Import failed: " + e.getMessage();
            }
        }, () -> {
            refreshDataStatus();
            loadMods();
            if (status != null) status.setText(result[0]);
        });
    }

    private void copyWantedTree(Uri tree, String documentId, File out, int depth, int[] copied, boolean[] foundMix) throws Exception {
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, documentId);
        List<String[]> subdirs = new ArrayList<>();
        try (Cursor c = getContentResolver().query(children, new String[]{
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE}, null, null, null)) {
            if (c == null) throw new IOException("folder listing unavailable");
            while (c.moveToNext()) {
                if (busyCancel.get()) throw new IOException("cancelled");
                String id = c.getString(0);
                String name = c.getString(1);
                String mime = c.getString(2);
                if (name == null || name.equals(".") || name.equals("..") || name.indexOf('/') >= 0) continue;
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                    if (depth == 0) subdirs.add(new String[]{id, name});
                    continue;
                }
                if (!isWantedGameFile(name)) continue;
                String lower = name.toLowerCase(Locale.ROOT);
                if (lower.equals("ra2.mix") || lower.equals("ra2md.mix")) foundMix[0] = true;
                File target = new File(out, lower);
                Uri doc = DocumentsContract.buildDocumentUriUsingTree(tree, id);
                try (InputStream in = getContentResolver().openInputStream(doc);
                     FileOutputStream os = new FileOutputStream(target)) {
                    if (in == null) continue;
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        if (busyCancel.get()) throw new IOException("cancelled");
                        os.write(buf, 0, n);
                    }
                    copied[0]++;
                    busyProgress(copied[0], 0, "Copying " + name + " (" + copied[0] + " files)");
                } catch (IOException e) {
                    if ("cancelled".equals(e.getMessage())) throw e;
                    target.delete();
                }
            }
        }
        if (depth == 0 && !foundMix[0]) {
            for (String[] sub : subdirs) {
                copyWantedTree(tree, sub[0], out, 1, copied, foundMix);
                if (foundMix[0]) break;
            }
        }
    }

    // Import: the player picks a .zip with the system picker (SAF, no storage
    // permission); it is copied into the Mods folder off the UI thread and the engine
    // unpacks it at the next start - the same path a manually copied zip takes, with
    // the same safety budget (PLANTOMODS M3).
    private void pickZip() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/zip");
        try {
            startActivityForResult(intent, PICK_ZIP);
        } catch (Exception e) {
            modStatus.setTextColor(WARN);
            modStatus.setText("No file picker is available: " + e.getMessage());
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == PICK_GAME_FOLDER && resultCode == RESULT_OK && data != null && data.getData() != null) {
            Uri tree = data.getData();
            String direct = resolveTreePath(tree);
            if (direct != null) {
                File dir = new File(direct);
                writeInPlaceDir(dir);
                String check = hasRequiredGameData(dir, yrGame());
                if (status != null) {
                    status.setText(check.isEmpty()
                            ? "Game folder set: " + direct
                            : "Folder saved, but: " + check);
                }
                SessionLog.i(this, "game folder picked in place: " + direct + (check.isEmpty() ? " (valid)" : " (" + check + ")"));
                refreshDataStatus();
                loadMods();
            } else {
                SessionLog.i(this, "game folder requires SAF copy: " + tree);
                importGameFolderFromTree(tree);
            }
            return;
        }
        if (requestCode != PICK_ZIP || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        String shown = "archive.zip";
        try (Cursor cursor = getContentResolver().query(uri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int at = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (at >= 0) shown = cursor.getString(at);
            }
        } catch (Exception ignored) {
        }
        // The provider's name is untrusted: only a plain, bounded .zip name is
        // used (it also becomes the mod folder's name).
        startImport(uri, ModsCatalog.safeArchiveName(shown));
    }

    // The copy runs off the UI thread (a mod archive can be hundreds of MB), with
    // progress and Cancel; it writes an exclusive hidden .part file and publishes
    // it with one atomic rename, so an interrupted import leaves no half archive.
    private void startImport(Uri uri, String archiveName) {
        if (busy()) {
            modStatus.setTextColor(MUTED);
            modStatus.setText("Another import or removal is running.");
            return;
        }
        File modsDir = new File(settingsFile().getParentFile(), "Mods");
        if (!modsDir.isDirectory() && !modsDir.mkdirs()) {
            modStatus.setTextColor(WARN);
            modStatus.setText("Could not make the Mods folder: " + modsDir);
            return;
        }
        startBusy("Import archive", "Copying " + archiveName + "\u2026", () -> copyArchive(uri, archiveName, modsDir),
                () -> loadMods());
    }

    private void copyArchive(Uri uri, String archiveName, File modsDir) {
        File partial = null;
        String message;
        int color = MUTED;
        try {
            File target = uniqueArchiveTarget(modsDir, archiveName);
            partial = new File(modsDir, "." + target.getName() + ".part");
            for (int n = 2; partial.exists(); ++n)
                partial = new File(modsDir, "." + target.getName() + "-" + n + ".part");
            long total = -1;
            try (Cursor cursor = getContentResolver().query(uri, null, null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    int at = cursor.getColumnIndex(OpenableColumns.SIZE);
                    if (at >= 0 && !cursor.isNull(at)) total = cursor.getLong(at);
                }
            }
            long copied = 0;
            try (InputStream in = getContentResolver().openInputStream(uri);
                 FileOutputStream out = new FileOutputStream(partial)) {
                if (in == null) throw new IOException("the archive could not be read");
                byte[] buffer = new byte[65536];
                int n;
                while ((n = in.read(buffer)) > 0) {
                    if (busyCancel.get()) throw new IOException("cancelled");
                    copied += n;
                    if (copied > (2L << 30)) throw new IOException("the archive is larger than 2 GiB");
                    out.write(buffer, 0, n);
                    final long done = copied, size = total;
                    busyProgress(done, size, (size > 0 ? (done * 100 / size) + "% \u00B7 " : "")
                            + "Copying " + archiveName);
                }
                out.getFD().sync();
            }
            publishArchive(partial, target);
            partial = null;
            SessionLog.i(this, "mods: imported " + target + " (" + copied + " bytes)");
            message = target.getName() + " copied: unpacked into Mods at the next start.";
        } catch (Exception e) {
            if (partial != null && partial.exists() && !partial.delete())
                SessionLog.w(this, "mods: a partial " + partial + " remains", e);
            SessionLog.w(this, "mods: could not import the archive", e);
            message = "Could not import the archive: " + e.getMessage();
            color = WARN;
        }
        final String text = message;
        final int textColor = color;
        runOnUiThread(() -> {
            modStatus.setTextColor(textColor);
            modStatus.setText(text);
        });
    }

    // The engine unpacks a zip into the folder of its name: keep that name free
    // of an existing folder or archive.
    private static File uniqueArchiveTarget(File modsDir, String archiveName) {
        String base = archiveName.substring(0, archiveName.length() - 4);
        File target = new File(modsDir, archiveName);
        for (int n = 2; target.exists() || new File(modsDir, base).exists(); ++n)
            target = new File(modsDir, base + "-" + n + ".zip");
        return target;
    }

    // One atomic rename, never replacing an existing file.
    private static void publishArchive(File from, File to) throws IOException {
        if (to.exists()) throw new IOException(to.getName() + " already exists");
        if (Build.VERSION.SDK_INT >= 26) {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE);
        } else if (!from.renameTo(to)) {
            throw new IOException("could not move the archive into place");
        }
    }

    // A tap on a mod row: game-family errors block selection; missing extension
    // features remain a visible warning but do not block compatibility testing.
    private void chooseMod(ModsCatalog.Entry entry) {
        if (!entry.runsHere) {
            modStatus.setTextColor(MUTED);
            modStatus.setText(entry.gameKnown
                    ? entry.title() + " is for " + gameName(entry.game) + " only: switch game above."
                    : entry.title() + " has an unknown Game= value '" + entry.game + "': not started.");
            return;
        }
        if (!entry.issues.isEmpty()) {
            selectMod(entry.folder);
            modStatus.setTextColor(WARN);
            modStatus.setText(entry.title() + " has file issues: " + join(entry.issues, "; ") + ".");
            SessionLog.i(this, "mods: " + entry.folder + " file issues: " + join(entry.issues, "; "));
            return;
        }
        if (!entry.missing.isEmpty()) {
            selectMod(entry.folder);
            modStatus.setTextColor(WARN);
            modStatus.setText(entry.title() + " needs " + join(entry.missing, ", ")
                    + ", not provided by this build. Starting for compatibility testing; unsupported behavior may fail.");
            SessionLog.i(this, "mods: " + entry.folder + " started for testing with missing layers " + join(entry.missing, ", "));
            return;
        }
        selectMod(entry.folder);
    }

    // Saves the choice where the engine reads it. The game is a fresh process when Play
    // starts it, so the choice applies to the next Play with no restart.
    private void selectMod(String folder) {
        values.put(modKey(), folder);
        save();
        SessionLog.i(this, "mods: " + (folder.isEmpty() ? "none (vanilla)" : folder)
                + " for " + ("yr".equals(values.get("game")) ? "yr" : "ra2"));
        loadMods();
        modStatus.setTextColor(MUTED);
        modStatus.setText(folder.isEmpty() ? "Vanilla: the game's own rules, art and units."
                : "Selected " + folder + ": used at the next Play.");
    }

    // A layer switch changed (or the app started): retain the user's selection and
    // refresh the visible missing-layer warning rather than silently falling back.
    private void reconcileSelection() {
        ModsCatalog.Entry mod = selectedMod();
        if (mod == null) return;
        if (!mod.issues.isEmpty()) {
            modStatus.setTextColor(WARN);
            modStatus.setText(mod.title() + " has file issues: " + join(mod.issues, "; ") + ".");
            refreshRunSummary();
            return;
        }
        if (mod.missing.isEmpty()) return;
        modStatus.setTextColor(WARN);
        modStatus.setText(mod.title() + " needs " + join(mod.missing, ", ")
                + ", not provided by this build. It will still start for compatibility testing.");
        refreshRunSummary();
    }

    // What Play will start, under the Play button: the visible answer to "which mod is on?".
    private void refreshRunSummary() {
        if (runSummary == null) return;
        String game = "yr".equals(values.get("game")) ? "Yuri's Revenge" : "Red Alert 2";
        ModsCatalog.Entry mod = selectedMod();
        String text;
        if (mod != null) {
            text = game + " \u00B7 " + mod.title();
            if (!mod.issues.isEmpty()) text += " \u00B7 " + mod.issues.size() + " file issue" + (mod.issues.size() == 1 ? "" : "s");
            if (!mod.missing.isEmpty()) text += " \u00B7 testing without: " + join(mod.missing, ", ");
            if (layersForSelection()) {
                List<String> on = new ArrayList<>();
                if (phobosOn()) on.add("Phobos");
                if (aresOn()) on.add("Ares");
                text += " \u00B7 layers on: " + join(on, " + ");
            } else if (yrGame()) {
                text += " \u00B7 layers off";
            }
        } else if (!modChoice().isEmpty()) {
            text = game + " \u00B7 mod '" + modChoice() + "' missing \u00B7 vanilla";
        } else {
            text = game + " \u00B7 no mod";
        }
        runSummary.setText("Starting: " + text);
        runSummary.setTextColor(mod != null && (!mod.missing.isEmpty() || !mod.issues.isEmpty()) ? WARN : MUTED);
    }

    // ---- diagnostics ---------------------------------------------------------------------
    // One archive for a bug report: the native and Java logs, the crash records, the mod
    // startup (the game, the layers, the chosen mod, every folder found) and the settings.
    // The ZIP and the share intent are Diagnostics.share, the same code the crash prompt
    // uses; the text is DiagnosticBundle.summary (checked by tests/DiagnosticBundleTest).
    private void shareDiagnostics() {
        collect();   // the visible widgets, not saved: a share writes no settings
        String summary = DiagnosticBundle.summary(diagnosticInfo());
        File shared = Diagnostics.share(this, summary, settingsFile());
        if (status != null) {
            status.setText(shared == null
                    ? "The diagnostics could not be packaged."
                    : "Sharing " + shared.getName() + " \u2026");
        }
        if (shared != null) SessionLog.i(this, "diagnostics shared: " + shared.getName());
    }

    private DiagnosticBundle.Info diagnosticInfo() {
        DiagnosticBundle.Info info = new DiagnosticBundle.Info();
        info.packageName = getPackageName();
        try {
            info.version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception ignored) {
        }
        info.buildMode = NativeCapabilities.MODE;
        info.phobosBuild = NativeCapabilities.PHOBOS;
        info.aresBuild = NativeCapabilities.ARES;
        info.device = Build.MANUFACTURER + " " + Build.MODEL;
        info.android = "Android " + Build.VERSION.RELEASE + " (sdk " + Build.VERSION.SDK_INT + ")";
        info.gameFolder = gameFolder();
        info.settingsPath = settingsFile().getPath();
        info.nowMillis = System.currentTimeMillis();
        File settingsDir = settingsFile().getParentFile();
        // A fresh scan, not the list on screen: the report says what a start would find now.
        List<ModsCatalog.Entry> mods = modEntries;
        try {
            mods = ModsCatalog.scan(settingsDir, gameFolderFile(), yrGame(), phobosOn(), aresOn());
        } catch (Exception ignored) {
        }
        info.modStartup = ModsCatalog.startupSummary(
                yrGame() ? "yr" : "ra2", modChoice(), mods,
                ModsCatalog.pendingZips(settingsDir, gameFolderFile()),
                NativeCapabilities.PHOBOS, NativeCapabilities.ARES, phobosOn(), aresOn());
        info.settings.putAll(values);
        info.pendingCrash = Diagnostics.pendingCrash(this);
        info.logCrashed = Diagnostics.logCrashed(this);
        info.lastExitCrashed = Diagnostics.lastExitCrashed(this);
        return info;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        SessionLog.i(this, "launcher: onCreate");
        load();

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        scroll.setFillViewport(true);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(18);
        content.setPadding(pad, dp(18), pad, dp(16));
        scroll.addView(content);

        // ---- header: emblem, wordmark, build
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        ImageView emblem = new ImageView(this);
        emblem.setImageResource(R.drawable.launcher_logo);
        emblem.setScaleType(ImageView.ScaleType.CENTER_CROP);
        emblem.setBackground(shape(0xFF16211A, 8, 0xFF536A55));
        emblem.setClipToOutline(true);
        emblem.setPadding(dp(2), dp(2), dp(2), dp(2));
        emblem.setContentDescription("RA2 Modern logo");
        emblem.setOnClickListener(v -> showCreditsDialog());
        header.addView(emblem, new LinearLayout.LayoutParams(dp(44), dp(44)));
        LinearLayout brand = new LinearLayout(this);
        brand.setOrientation(LinearLayout.VERTICAL);
        brand.setPadding(dp(12), 0, 0, 0);
        TextView title = label("RA2 Modern", 22, TEXT, true);
        title.setLetterSpacing(-0.03f);
        brand.addView(title);
        brand.addView(mono("NATIVE GAME LAUNCHER", 10, MUTED));
        header.addView(brand, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        TextView buildLine = mono("ARM64 / SDL3", 10, MUTED);
        header.addView(buildLine);
        content.addView(header);

        View headerLine = new View(this);
        headerLine.setBackgroundColor(LINE);
        LinearLayout.LayoutParams lineParams = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1));
        lineParams.topMargin = dp(14);
        content.addView(headerLine, lineParams);

        // ---- 01 game cards
        LinearLayout gamePanel = panel();
        head(gamePanel, "01 / Select game", "Two engines");
        LinearLayout cards = new LinearLayout(this);
        cards.setOrientation(LinearLayout.HORIZONTAL);
        for (String[] g : new String[][]{{"ra2", "RED ALERT 2", "Campaign & skirmish"},
                                        {"yr", "YURI'S REVENGE", "Campaign & skirmish"}}) {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(14), dp(12), dp(14), dp(12));
            card.setMinimumHeight(dp(96));
            TextView selected = mono("\u25CF SELECTED", 9, g[0].equals("yr") ? YR_ACCENT : ACCENT);
            card.addView(selected);
            TextView name = label(g[1], 18, TEXT, true);
            name.setPadding(0, dp(4), 0, 0);
            card.addView(name);
            card.addView(label(g[2], 11, 0xFFBCC7BB, false));
            LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
            if (g[0].equals("yr")) cardParams.leftMargin = dp(9);
            card.setOnClickListener(v -> {
                String game = ((String[]) v.getTag())[0];
                if (game.equals(values.get("game"))) return;
                values.put("game", game);
                refresh();
                loadMods();
            });
            card.setTag(g);
            gameCards.put(g[0], card);
            gameNames.put(g[0], name);
            gameSelected.put(g[0], selected);
            cards.addView(card, cardParams);
        }
        gamePanel.addView(cards);

        // ---- 02 control profile
        LinearLayout controlsPanel = panel();
        head(controlsPanel, "02 / Controls", "Mobile or PC");
        LinearLayout segment = new LinearLayout(this);
        segment.setBackground(shape(0xFF101713, 5, LINE));
        segment.setPadding(dp(4), dp(4), dp(4), dp(4));
        mobileButton = label("Mobile", 13, MUTED, true);
        pcButton = label("PC", 13, MUTED, true);
        for (TextView b : new TextView[]{mobileButton, pcButton}) {
            b.setGravity(Gravity.CENTER);
            b.setPadding(0, dp(10), 0, dp(10));
            segment.addView(b, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        }
        mobileButton.setOnClickListener(v -> setProfile("mobile"));
        pcButton.setOnClickListener(v -> setProfile("pc"));
        controlsPanel.addView(segment);
        profileNote = label("", 11, MUTED, false);
        profileNote.setPadding(0, dp(8), 0, 0);
        controlsPanel.addView(profileNote);
        // One action, Mobile only (PLAN1 U4): the dedicated rail editor.
        railAction = label("Customize command rail", 13, ACCENT, true);
        railAction.setPadding(0, dp(10), 0, 0);
        railAction.setOnClickListener(v -> startActivity(new Intent(this, RailEditorActivity.class)));
        controlsPanel.addView(railAction);

        // ---- 03 game data
        LinearLayout dataPanel = panel();
        head(dataPanel, "03 / Game data", "Read in place");
        LinearLayout dataRow = row(dataPanel, true);
        LinearLayout dataBlock = new LinearLayout(this);
        dataBlock.setOrientation(LinearLayout.VERTICAL);
        dataBlock.addView(label("Game folder", 13, TEXT, true));
        gameFolderText = label(gameFolder(), 11, MUTED, false);
        dataBlock.addView(gameFolderText);
        gameDataStatusText = label("", 11, MUTED, false);
        gameDataStatusText.setPadding(0, dp(2), 0, 0);
        dataBlock.addView(gameDataStatusText);
        dataRow.addView(dataBlock, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        TextView chooseFolder = label("Choose folder", 13, ACCENT, true);
        chooseFolder.setPadding(dp(10), dp(6), 0, dp(6));
        chooseFolder.setOnClickListener(v -> pickGameFolder());
        dataRow.addView(chooseFolder);
        if (Build.VERSION.SDK_INT >= 30) {
            LinearLayout accessRow = row(dataPanel, false);
            LinearLayout accessBlock = new LinearLayout(this);
            accessBlock.setOrientation(LinearLayout.VERTICAL);
            accessBlock.addView(label("All files access", 13, TEXT, true));
            fileAccessText = label("", 11, MUTED, false);
            accessBlock.addView(fileAccessText);
            accessRow.addView(accessBlock, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            fileAccessButton = label("Grant", 13, ACCENT, true);
            fileAccessButton.setPadding(dp(10), dp(6), 0, dp(6));
            fileAccessButton.setOnClickListener(v -> openAllFilesAccessSettings());
            accessRow.addView(fileAccessButton);
        }
        LinearLayout userRow = row(dataPanel, false);
        textBlock(userRow, "User data", "Documents/Ra2Native (saves, settings, mods)");

        // ---- 04 mods: one choice per game. Missing extension features are shown
        // before Play but remain launchable for compatibility testing.
        LinearLayout modsPanel = panel();
        head(modsPanel, "04 / Mods (Experimental)", "Chosen per game");
        modsNote = label("", 11, MUTED, false);
        modsPanel.addView(modsNote);

        // The layer switches: on by default, and the start applies them when a mod is
        // chosen. A layer that is off or absent counts as not provided, so a mod needing
        // it is marked and cannot be selected - no silent mismatch. The native build's
        // capability decides which switches exist (NativeCapabilities).
        LinearLayout phobosRow = row(modsPanel, true);
        textBlock(phobosRow, "Phobos layer",
                "The native extension layer. On by default; used when a YR mod is selected.");
        phobosLayer = new Switch(this);
        phobosLayer.setChecked(layerOn("ext_phobos"));
        phobosLayer.setEnabled(NativeCapabilities.PHOBOS && yrGame());
        phobosLayer.setThumbTintList(ColorStateList.valueOf(ACCENT));
        phobosLayer.setTrackTintList(ColorStateList.valueOf(0xFF465048));
        phobosLayer.setOnCheckedChangeListener((button, checked) -> {
            if (!NativeCapabilities.PHOBOS || !yrGame()) return;
            values.put("ext_phobos", checked ? "on" : "off");
            save();
            SessionLog.i(this, "layers: phobos " + (checked ? "on" : "off"));
            loadMods();
            reconcileSelection();
        });
        phobosRow.addView(phobosLayer);

        LinearLayout aresRow = row(modsPanel, false);
        textBlock(aresRow, "Ares layer",
                NativeCapabilities.ARES
                        ? "The Ares extension. On by default; used when a YR mod is selected."
                        : "Not included in this build. Ares-marked mods can still launch for testing; unsupported behavior may fail.");
        aresLayer = new Switch(this);
        aresLayer.setChecked(layerOn("ext_ares"));
        aresLayer.setEnabled(NativeCapabilities.ARES && yrGame());
        aresLayer.setThumbTintList(ColorStateList.valueOf(NativeCapabilities.ARES ? ACCENT : MUTED));
        aresLayer.setTrackTintList(ColorStateList.valueOf(0xFF465048));
        aresLayer.setOnCheckedChangeListener((button, checked) -> {
            if (!NativeCapabilities.ARES || !yrGame()) return;
            values.put("ext_ares", checked ? "on" : "off");
            save();
            SessionLog.i(this, "layers: ares " + (checked ? "on" : "off"));
            loadMods();
            reconcileSelection();
        });
        aresRow.addView(aresLayer);

        modsList = new LinearLayout(this);
        modsList.setOrientation(LinearLayout.VERTICAL);
        modsPanel.addView(modsList);
        LinearLayout modsFoot = row(modsPanel, false);
        textBlock(modsFoot, "Mods folder", "Documents/Ra2Native/Mods \u2014 one folder per mod");
        TextView rescan = label("Rescan", 13, ACCENT, true);
        rescan.setPadding(dp(10), dp(6), 0, dp(6));
        rescan.setOnClickListener(v -> {
            loadMods();
            SessionLog.i(this, "mods: rescanned (" + modEntries.size() + " folders)");
        });
        modsFoot.addView(rescan);
        TextView importZip = label("Import .zip", 13, ACCENT, true);
        importZip.setPadding(dp(10), dp(6), 0, dp(6));
        importZip.setOnClickListener(v -> pickZip());
        modsFoot.addView(importZip);
        modStatus = label("", 11, MUTED, false);
        modStatus.setPadding(0, dp(6), 0, 0);
        modsPanel.addView(modStatus);

        // ---- Play
        LinearLayout launch = new LinearLayout(this);
        launch.setOrientation(LinearLayout.HORIZONTAL);
        launch.setPadding(0, dp(14), 0, 0);
        Button play = new Button(this);
        play.setText("PLAY");
        play.setAllCaps(false);
        play.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        play.setTextColor(ACCENT_TEXT);
        play.setTypeface(Typeface.create("sans-serif-black", Typeface.NORMAL));
        play.setLetterSpacing(0.08f);
        play.setBackground(shape(ACCENT, 4, 0xFFC8F3A0));
        play.setOnClickListener(v -> startGame());
        launch.addView(play, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(58)));
        content.addView(launch);

        // What Play starts (game and mod), so a stale selection is never a surprise.
        runSummary = label("", 12, MUTED, false);
        runSummary.setPadding(dp(2), dp(8), 0, 0);
        content.addView(runSummary);

        // Diagnostics, always available (not only after a crash): one archive with the
        // native and Java logs, the crash records, the mod startup and the settings,
        // shared through the system sheet (Diagnostics.java does the ZIP).
        LinearLayout diagnosticsRow = new LinearLayout(this);
        diagnosticsRow.setOrientation(LinearLayout.HORIZONTAL);
        diagnosticsRow.setGravity(Gravity.CENTER_VERTICAL);
        diagnosticsRow.setPadding(0, dp(8), 0, 0);
        TextView shareAction = label("Share diagnostics", 12, ACCENT, true);
        shareAction.setPadding(0, dp(6), 0, dp(6));
        shareAction.setOnClickListener(v -> shareDiagnostics());
        diagnosticsRow.addView(shareAction,
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        diagnosticsRow.addView(mono("LOGS \u00B7 CRASH \u00B7 MODS", 9, MUTED));
        content.addView(diagnosticsRow);

        LinearLayout creditsRow = new LinearLayout(this);
        creditsRow.setOrientation(LinearLayout.HORIZONTAL);
        creditsRow.setGravity(Gravity.CENTER_VERTICAL);
        creditsRow.setPadding(0, dp(2), 0, 0);
        TextView creditsAction = label("Credits & Licenses", 12, ACCENT, true);
        creditsAction.setPadding(0, dp(6), 0, dp(6));
        creditsAction.setOnClickListener(v -> showCreditsDialog());
        creditsRow.addView(creditsAction,
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        creditsRow.addView(mono("GITHUB \u00B7 UPSTREAM \u00B7 GPL-3.0", 9, MUTED));
        content.addView(creditsRow);

        // ---- More settings (the tuning rows, the tabs, the reset: not the primary flow)
        advancedButton = label("More settings", 13, MUTED, true);
        advancedButton.setGravity(Gravity.CENTER);
        advancedButton.setPadding(0, dp(16), 0, dp(4));
        advancedButton.setOnClickListener(v -> {
            boolean show = advanced.getVisibility() != View.VISIBLE;
            advanced.setVisibility(show ? View.VISIBLE : View.GONE);
            advancedButton.setText(show ? "Fewer settings" : "More settings");
        });
        content.addView(advancedButton);

        advanced = new LinearLayout(this);
        advanced.setOrientation(LinearLayout.VERTICAL);
        advanced.setVisibility(View.GONE);
        content.addView(advanced);

        LinearLayout config = new LinearLayout(this);
        config.setOrientation(LinearLayout.VERTICAL);
        config.setBackground(shape(PANEL, 6, LINE));
        config.setPadding(dp(13), dp(13), dp(13), dp(13));
        LinearLayout.LayoutParams configParams = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        configParams.topMargin = dp(13);
        advanced.addView(config, configParams);
        head(config, "Configuration", "Launcher");

        tabsBar = new LinearLayout(this);
        tabsBar.setBackground(shape(0xFF101713, 5, LINE));
        tabsBar.setPadding(dp(4), dp(4), dp(4), dp(4));
        for (String[] t : new String[][]{{"controls", "Controls"}, {"display", "Display"}, {"system", "System"}}) {
            TextView button = label(t[1], 11, MUTED, true);
            button.setGravity(Gravity.CENTER);
            button.setPadding(0, dp(8), 0, dp(8));
            button.setOnClickListener(v -> showTab(((String[]) v.getTag())[0]));
            button.setTag(t);
            tabsBar.addView(button, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        }
        config.addView(tabsBar);

        controlsTab = new LinearLayout(this);
        controlsTab.setOrientation(LinearLayout.VERTICAL);
        displayTab = new LinearLayout(this);
        displayTab.setOrientation(LinearLayout.VERTICAL);
        systemTab = new LinearLayout(this);
        systemTab.setOrientation(LinearLayout.VERTICAL);
        config.addView(controlsTab);
        config.addView(displayTab);
        config.addView(systemTab);

        for (String[] c : CHOICES) {
            LinearLayout into = ("camspeed".equals(c[0]) || "modmenu".equals(c[0]) || "displayview".equals(c[0]) || "scaling".equals(c[0])) ? displayTab : controlsTab;
            choice(c[0], c[1], c[2].split("\\|"), c[3].split("\\|"), c[4], into);
        }
        for (String[] s : SWITCHES) {
            LinearLayout into = ("zoomgestures".equals(s[0]) || "zoomout".equals(s[0]) || "edgescroll".equals(s[0])) ? displayTab
                    : "haptics".equals(s[0]) ? systemTab : controlsTab;
            switchRow(s[0], s[1], s[2], into);
        }
        LinearLayout logsRow = row(systemTab, false);
        textBlock(logsRow, "Diagnostics", "Session logs in Documents/Ra2Native/Logs");
        TextView shareLogs = label("Share", 13, ACCENT, true);
        shareLogs.setPadding(dp(10), dp(6), 0, dp(6));
        shareLogs.setOnClickListener(v -> shareDiagnostics());
        logsRow.addView(shareLogs);

        LinearLayout sysCreditsRow = row(systemTab, true);
        textBlock(sysCreditsRow, "Credits & Licenses", "Contributors, repositories, and GPL-3.0 notices");
        TextView openCredits = label("View", 13, ACCENT, true);
        openCredits.setPadding(dp(10), dp(6), 0, dp(6));
        openCredits.setOnClickListener(v -> showCreditsDialog());
        sysCreditsRow.addView(openCredits);

        Button resetButton = new Button(this);
        resetButton.setText("Reset all settings");
        resetButton.setAllCaps(false);
        resetButton.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        resetButton.setTextColor(TEXT);
        resetButton.setBackground(shape(0xFF1B2520, 5, LINE));
        resetButton.setOnClickListener(v -> {
            values.putAll(DEFAULTS);
            save();
            recreate();
        });
        LinearLayout.LayoutParams resetParams = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40));
        resetParams.topMargin = dp(12);
        advanced.addView(resetButton, resetParams);

        status = label("", 11, MUTED, false);
        status.setPadding(0, dp(12), 0, dp(4));
        content.addView(status);

        TextView footer = mono("Unofficial launcher \u00B7 No game assets included", 9, 0xFF819187);
        footer.setPadding(0, dp(14), 0, 0);
        footer.setOnClickListener(v -> showCreditsDialog());
        content.addView(footer);

        setContentView(scroll);
        if (BuildConfig.DEBUG && getIntent() != null && getIntent().getBooleanExtra("ra2_bench_auto", false)) {
            scroll.postDelayed(this::startGame, 500);
        }
        showTab(tab);
        loadMods();
        reconcileSelection();
        refresh();
        cleanupRemoved();
    }

    private void showTab(String which) {
        tab = which;
        controlsTab.setVisibility("controls".equals(which) ? View.VISIBLE : View.GONE);
        displayTab.setVisibility("display".equals(which) ? View.VISIBLE : View.GONE);
        systemTab.setVisibility("system".equals(which) ? View.VISIBLE : View.GONE);
        for (int i = 0; i < tabsBar.getChildCount(); ++i) {
            TextView button = (TextView) tabsBar.getChildAt(i);
            String[] tag = (String[]) button.getTag();
            boolean active = tag[0].equals(which);
            button.setTextColor(active ? ACCENT : MUTED);
            button.setBackground(active ? shape(0xFF2D4031, 4, 0) : null);
        }
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException e) {
            SessionLog.w(this, "credits: no browser to open " + url, e);
        }
    }

    private LinearLayout creditCard(LinearLayout parent, String heading, String meta) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(shape(PANEL, 6, LINE));
        card.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        head(card, heading, meta);
        parent.addView(card, lp);
        return card;
    }

    private void creditLink(LinearLayout card, String title, String subtitle, String url, boolean divider) {
        LinearLayout r = row(card, divider);
        r.setPadding(0, dp(6), 0, dp(6));
        LinearLayout block = new LinearLayout(this);
        block.setOrientation(LinearLayout.VERTICAL);
        block.addView(label(title, 13, ACCENT, true));
        if (subtitle != null && !subtitle.isEmpty()) {
            block.addView(label(subtitle, 11, MUTED, false));
        }
        r.addView(block, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        if (url != null && !url.isEmpty()) {
            r.addView(mono("OPEN \u2197", 9, MUTED));
            r.setOnClickListener(v -> openUrl(url));
        }
    }

    private void showCreditsDialog() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), dp(14));
        scroll.addView(root);

        LinearLayout hero = new LinearLayout(this);
        hero.setOrientation(LinearLayout.HORIZONTAL);
        hero.setGravity(Gravity.CENTER_VERTICAL);
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.launcher_logo);
        logo.setScaleType(ImageView.ScaleType.CENTER_CROP);
        logo.setBackground(shape(0xFF16211A, 10, 0xFF536A55));
        logo.setClipToOutline(true);
        logo.setPadding(dp(3), dp(3), dp(3), dp(3));
        hero.addView(logo, new LinearLayout.LayoutParams(dp(56), dp(56)));

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.setPadding(dp(12), 0, 0, 0);
        titleCol.addView(label("RA2 Modern \u2014 Android", 18, TEXT, true));
        titleCol.addView(mono(BuildConfig.VERSION_NAME + " \u00B7 BUILD " + BuildConfig.VERSION_CODE, 10, ACCENT));
        titleCol.addView(mono("CANDIDATE \u00B7 " + BuildConfig.RA2_BUILD_MODE.toUpperCase(Locale.ROOT) + " \u00B7 GPL-3.0", 9, MUTED));
        hero.addView(titleCol, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        root.addView(hero);

        LinearLayout forkCard = creditCard(root, "01 / Android Fork & Mod Port", "Maintainer");
        creditLink(forkCard,
                "shietgrupe-cpu13 / redalert2-modern",
                "Android launcher, touch & command rail controls, generic Ares/Phobos mod compatibility (custom foundations, multi-bag audio, custom missiles, cloaking & AttachEffect, two-pass ArmorTypes, fast INI loading, mod menu theming), and Android CI builds.",
                "https://github.com/shietgrupe-cpu13/redalert2-modern",
                false);

        LinearLayout upCard = creditCard(root, "02 / Upstream Native Engine", "Core port");
        creditLink(upCard,
                "meastes / redalert2-modern",
                "Native ARM64/x86_64 C++ engine port, SDL3 platform host, Win32/DirectDraw/DirectSound/Winsock seams, and Phobos extension host layer.",
                "https://github.com/meastes/redalert2-modern",
                false);

        LinearLayout decompCard = creditCard(root, "03 / Decompilation & Reconstruction", "Source");
        creditLink(decompCard,
                "gibbo101 / ra2-decomp",
                "Yuri's Revenge matching decompilation.",
                "https://github.com/gibbo101/ra2-decomp",
                false);
        creditLink(decompCard,
                "mischa85 / RedAlert2",
                "Red Alert 2 1.006 matching decompilation.",
                "https://github.com/mischa85/RedAlert2",
                true);
        creditLink(decompCard,
                "OpenTS-Developers / TibSun",
                "Tiberian Sun GPL reconstruction headers.",
                "https://github.com/OpenTS-Developers/TibSun",
                true);

        LinearLayout modCard = creditCard(root, "04 / Modding Extensions & Specs", "Clean-room");
        creditLink(modCard,
                "Phobos-developers / Phobos",
                "Yuri's Revenge engine extension reference.",
                "https://github.com/Phobos-developers/Phobos",
                false);
        creditLink(modCard,
                "Ares-Developers / Ares",
                "Ares extension specification (with VERA20K clean-room documentation).",
                "https://github.com/Ares-Developers/Ares",
                true);

        LinearLayout libCard = creditCard(root, "05 / Libraries, Fonts & Icon", "Open source");
        libCard.addView(label("SDL3 3.4.2 (zlib) \u00B7 libarchive 3.8.11 (BSD-2-Clause) \u00B7 zlib 1.4 (zlib)", 11, TEXT, false));
        libCard.addView(label("Oxanium & IBM Plex Sans/Mono (SIL OFL 1.1) \u00B7 stb_truetype 1.28 (Public Domain / MIT)", 11, MUTED, false));
        libCard.addView(label("Android app icon: original AI-generated artwork (no EA or Westwood assets).", 11, MUTED, false));

        LinearLayout legalCard = creditCard(root, "06 / License & Disclaimer", "GPL-3.0+");
        legalCard.addView(label("Licensed under GNU GPL v3.0 or later. Engine source carrying Electronic Arts copyright lines is additionally subject to EA's GPL Section 7 terms, which grant no rights to EA trademarks.", 11, TEXT, false));
        legalCard.addView(label("Unofficial community project. No original game files, executables, or trademarks are included \u2014 you must supply your own legally owned copy of the game.", 11, MUTED, false));

        new AlertDialog.Builder(this)
                .setView(scroll)
                .setPositiveButton("Close", null)
                .show();
    }

    private void choice(String key, String label, String[] values, String[] names, String help, LinearLayout parent) {
        LinearLayout row = row(parent, parent.getChildCount() == 0);
        textBlock(row, label, help);
        Spinner spinner = new Spinner(this, Spinner.MODE_DROPDOWN);
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_dropdown_item, names) {
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                TextView view = (TextView) super.getView(position, convertView, parent);
                view.setTextColor(TEXT);
                view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                return view;
            }

            @Override
            public View getDropDownView(int position, View convertView, ViewGroup parent) {
                TextView view = (TextView) super.getDropDownView(position, convertView, parent);
                view.setTextColor(TEXT);
                view.setBackgroundColor(PANEL);
                view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                return view;
            }
        };
        spinner.setAdapter(adapter);
        spinner.setPopupBackgroundDrawable(shape(PANEL, 6, LINE));
        String value = this.values.get(key);
        for (int i = 0; i < values.length; ++i) if (values[i].equals(value)) spinner.setSelection(i);
        row.addView(spinner, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        spinners.put(key, spinner);
    }

    private void switchRow(String key, String label, String help, LinearLayout parent) {
        LinearLayout row = row(parent, parent.getChildCount() == 0);
        textBlock(row, label, help);
        Switch toggle = new Switch(this);
        toggle.setChecked("on".equals(values.get(key)));
        toggle.setThumbTintList(ColorStateList.valueOf(ACCENT));
        toggle.setTrackTintList(ColorStateList.valueOf(0xFF465048));
        row.addView(toggle);
        checks.put(key, toggle);
    }

    private void startGame() {
        collect();
        save();
        String selectedGame = values.get("game");
        String selectedMod = modChoice();
        if ("yr".equals(selectedGame) && !selectedMod.isEmpty() && !"classic".equals(values.get("modmenu"))) {
            File modDir = new File(new File(settingsFile().getParentFile(), "Mods"), selectedMod);
            if (ModShellConfig.hasShellData(modDir)) {
                Intent shellIntent = new Intent(this, ModShellActivity.class);
                shellIntent.putExtra(RA2Activity.EXTRA_ANDROID_GAME, selectedGame);
                shellIntent.putExtra(ModShellActivity.EXTRA_MOD_DIR, modDir.getAbsolutePath());
                shellIntent.putExtra(ModShellActivity.EXTRA_MOD_TITLE, selectedMod);
                if (BuildConfig.DEBUG && getIntent() != null) {
                    String benchEnv = getIntent().getStringExtra("ra2_bench_env");
                    String benchMap = getIntent().getStringExtra("ra2_bench_map");
                    if (benchEnv != null && !benchEnv.isEmpty() && benchMap != null && !benchMap.isEmpty()) {
                        shellIntent.putExtra("ra2_bench_env", benchEnv);
                        shellIntent.putExtra("ra2_bench_map", benchMap);
                    }
                }
                SessionLog.i(this, "Play: opening CnCNet-style Mod Shell for " + selectedMod);
                startActivity(shellIntent);
                return;
            }
        }
        Intent intent = new Intent(this, RA2Activity.class);
        intent.putExtra(RA2Activity.EXTRA_ANDROID_GAME, values.get("game"));
        // The engine resolves the effective layers from the same settings at start
        // (mod_catalog.hpp's resolve_selection, PLANTOMODS M0.2): it reads the mod
        // choice and ext_phobos/ext_ares itself and configures each layer explicitly,
        // so there is no inherited environment flag to pass, trust or clear here.
        SessionLog.i(this, "Play: starting " + values.get("game") + " directly from the Android launcher with the "
                + values.get("controls") + " controls, mod "
                + (modChoice().isEmpty() ? "none" : modChoice())
                + ", layers " + layerSummary());
        if ("yr".equals(selectedGame) && !selectedMod.isEmpty()) {
            File modDir = new File(new File(settingsFile().getParentFile(), "Mods"), selectedMod);
            startBusy("Skirmish maps", "Reading map list…", () -> {
                String catalog = ModShellConfig.classicCatalog(modDir, getCacheDir());
                intent.putExtra(RA2Activity.EXTRA_MAP_CATALOG, catalog);
            }, () -> {
                if (!busyCancel.get() && !isFinishing() && !isDestroyed()) startActivity(intent);
            });
            return;
        }
        startActivity(intent);
    }

    // The widgets into the map (Play and Reset save it; onPause keeps it in step).
    private void collect() {
        for (Map.Entry<String, Spinner> e : spinners.entrySet()) {
            for (String[] c : CHOICES) {
                if (c[0].equals(e.getKey())) values.put(e.getKey(), c[2].split("\\|")[e.getValue().getSelectedItemPosition()]);
            }
        }
        for (Map.Entry<String, Switch> e : checks.entrySet()) values.put(e.getKey(), e.getValue().isChecked() ? "on" : "off");
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshDataStatus();
        loadMods();
    }

    @Override
    protected void onPause() {
        super.onPause();
        SessionLog.i(this, "launcher: onPause");
        collect();
    }
}
