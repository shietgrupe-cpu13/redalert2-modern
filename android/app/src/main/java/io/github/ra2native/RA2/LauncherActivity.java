package io.github.ra2native.RA2;

import android.app.Activity;
import android.content.Intent;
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
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
        {"twofinger", "Two-finger tap", "rightclick|none", "Right click|Nothing",
         "Two fingers tapped together: a right click (cancel, deselect) or nothing."},
        {"holdms", "Long-press time", "450|350|600", "450 ms|350 ms|600 ms",
         "How long a still finger takes to be a held tap or start a selection box."},
        {"doubletapms", "Double-tap time", "500|300|700", "500 ms|300 ms|700 ms",
         "The longest gap between two taps still taken as a double tap."},
        {"touchslop", "Gesture sensitivity", "10|6|16", "Normal|High|Low",
         "How far a finger moves before it is a swipe or drag; High is more sensitive."},
        {"camspeed", "Camera speed", "100|50|150|200", "100%|50%|150%|200%",
         "How far the map moves with the finger."},
    };
    private static final String[][] SWITCHES = {
        {"tapagain", "Tap again to deploy", "A second tap on a selected unit deploys or undeploys it."},
        {"doubletap", "Double-tap type select", "A double tap selects your units of that type (never in Mobile)."},
        {"zoomgestures", "Pinch zoom", "Two fingers pinching over the map zoom it in play."},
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
        DEFAULTS.put("edgescroll", "on");
        DEFAULTS.put("haptics", "off");
        DEFAULTS.put("perflog", "off");
        DEFAULTS.put("twofinger", "rightclick");
        DEFAULTS.put("holdms", "450");
        DEFAULTS.put("doubletapms", "500");
        DEFAULTS.put("touchslop", "10");
        DEFAULTS.put("camspeed", "100");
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
        try (FileInputStream in = new FileInputStream(settingsFile())) {
            byte[] buffer = new byte[(int) Math.min(settingsFile().length(), 1 << 20)];
            int n = in.read(buffer);
            for (String line : new String(buffer, 0, Math.max(n, 0), "UTF-8").split("\n")) {
                int eq = line.indexOf('=');
                if (eq <= 0) continue;
                String key = line.substring(0, eq).trim();
                if (key.startsWith("enh_")) values.put(key.substring(4), line.substring(eq + 1).trim());
                else if (key.equals("game") || key.startsWith("mod_") || key.startsWith("ext_"))
                    values.put(key, line.substring(eq + 1).trim());
            }
        } catch (Exception e) {
            // no file yet: the defaults
            SessionLog.i(this, "settings: nothing read from " + settingsFile() + " (" + e + "), the defaults");
        }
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
        for (File file : new File[]{new File(getFilesDir(), "RA2Native/in_place"),
                                    new File(Environment.getExternalStorageDirectory(), "Documents/Ra2Native/in_place")}) {
            try (FileInputStream in = new FileInputStream(file)) {
                byte[] buffer = new byte[1024];
                int n = in.read(buffer);
                if (n > 0) return new String(buffer, 0, n, "UTF-8").trim();
            } catch (Exception ignored) {
            }
        }
        return "not chosen yet (the game asks on its first start)";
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
    // unless turned off; Ares is only a switch in a build that has it.
    private boolean layerOn(String key) { return "on".equals(values.get(key)); }
    private boolean phobosOn() { return ModsCatalog.BUILD_PHOBOS && layerOn("ext_phobos"); }
    private boolean aresOn() { return ModsCatalog.BUILD_ARES && layerOn("ext_ares"); }

    // The layer a start turns on: only with a mod chosen (the vanilla game needs none),
    // and only while at least one offered layer is left on.
    private boolean layersForSelection() { return !modChoice().isEmpty() && (phobosOn() || aresOn()); }

    private String layerSummary() {
        String phobos = ModsCatalog.BUILD_PHOBOS ? (phobosOn() ? "Phobos on" : "Phobos off")
                                                 : "Phobos not in this build";
        String ares = ModsCatalog.BUILD_ARES ? (aresOn() ? "Ares on" : "Ares off") : "Ares not in this build";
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
            if (!entry.runsHere) sub.add("for " + gameName(entry.game) + " only");

            String state = "";
            int color = MUTED;
            if (!entry.runsHere) {
                state = "FOR " + upper(gameName(entry.game));
                color = YR_ACCENT;
            } else if (!entry.missing.isEmpty()) {
                state = "NEEDS " + upper(join(entry.missing, ", "));
                color = WARN;
            } else if (selected) {
                state = "IN USE";
                color = ACCENT;
            }
            boolean usable = entry.runsHere && entry.missing.isEmpty();
            modsList.addView(modCard(entry.title(), join(sub, " \u00B7 "), state, color, selected,
                    !usable, () -> chooseMod(entry)), cardParams());
        }

        int zips = ModsCatalog.pendingZips(settingsDir, gameDir);
        modsNote.setText((yuri ? "Yuri's Revenge" : "Red Alert 2") + " \u00B7 " + modEntries.size()
                + " installed \u00B7 each game keeps its own choice");
        if (!found) {
            modStatus.setTextColor(WARN);
            modStatus.setText("The chosen mod '" + chosen + "' is not in the Mods folder: the game starts vanilla.");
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
        return box;
    }

    private LinearLayout.LayoutParams cardParams() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(6);
        return params;
    }

    // A tap on a mod row: the vanilla row, a mod, or the reason the mod cannot be chosen.
    private void chooseMod(ModsCatalog.Entry entry) {
        if (!entry.runsHere) {
            modStatus.setTextColor(MUTED);
            modStatus.setText(entry.title() + " is for " + gameName(entry.game) + " only: switch game above.");
            return;
        }
        if (!entry.missing.isEmpty()) {
            modStatus.setTextColor(WARN);
            modStatus.setText(entry.title() + " needs " + join(entry.missing, ", ")
                    + ", which this build does not provide: it is not started.");
            SessionLog.i(this, "mods: " + entry.folder + " needs " + join(entry.missing, ", ") + " (not offered)");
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

    // A layer switch changed (or the app started) and the selected mod now needs a layer
    // that is off: the selection is cleared and said, so Play never runs something the
    // list marks unavailable.
    private void reconcileSelection() {
        ModsCatalog.Entry mod = selectedMod();
        if (mod == null || mod.missing.isEmpty()) return;
        values.put(modKey(), "");
        save();
        SessionLog.i(this, "mods: " + mod.folder + " needs " + join(mod.missing, ", ") + ": cleared");
        modStatus.setTextColor(WARN);
        modStatus.setText(mod.title() + " needs " + join(mod.missing, ", ")
                + ": the selection is cleared. Turn the layer back on to use it.");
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
            if (layersForSelection()) text += " \u00B7 extension layer on";
        } else if (!modChoice().isEmpty()) {
            text = game + " \u00B7 mod '" + modChoice() + "' missing \u00B7 vanilla";
        } else {
            text = game + " \u00B7 no mod";
        }
        runSummary.setText("Starting: " + text);
        runSummary.setTextColor(mod != null && !mod.missing.isEmpty() ? WARN : MUTED);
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
        TextView emblem = mono("R2", 16, ACCENT);
        emblem.setGravity(Gravity.CENTER);
        emblem.setBackground(shape(0xFF27392B, 3, 0xFF829B7C));
        emblem.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        header.addView(emblem, new LinearLayout.LayoutParams(dp(40), dp(40)));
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
        textBlock(dataRow, "Game folder", gameFolder());
        LinearLayout userRow = row(dataPanel, false);
        textBlock(userRow, "User data", "Documents/Ra2Native (saves, settings, mods)");

        // ---- 04 mods: the selector the game's own page only reaches mid-start, one choice
        // per game, with the requirement check visible before Play (PLAN2.md section 6).
        LinearLayout modsPanel = panel();
        head(modsPanel, "04 / Mods", "Chosen per game");
        modsNote = label("", 11, MUTED, false);
        modsPanel.addView(modsNote);

        // The extension layers: on by default, and the start turns them on when a mod is
        // chosen (RA2_NATIVE_EXTENSIONS). A layer that is off counts as not provided, so
        // a mod requiring it is marked and cannot be selected - no silent mismatch.
        LinearLayout phobosRow = row(modsPanel, true);
        textBlock(phobosRow, "Phobos layer",
                "The native extension layer. On by default; used when a mod is selected.");
        phobosLayer = new Switch(this);
        phobosLayer.setChecked(ModsCatalog.BUILD_PHOBOS && layerOn("ext_phobos"));
        phobosLayer.setEnabled(ModsCatalog.BUILD_PHOBOS);
        phobosLayer.setThumbTintList(ColorStateList.valueOf(ACCENT));
        phobosLayer.setTrackTintList(ColorStateList.valueOf(0xFF465048));
        phobosLayer.setOnCheckedChangeListener((button, checked) -> {
            if (!ModsCatalog.BUILD_PHOBOS) return;
            values.put("ext_phobos", checked ? "on" : "off");
            save();
            SessionLog.i(this, "layers: phobos " + (checked ? "on" : "off"));
            loadMods();
            reconcileSelection();
        });
        phobosRow.addView(phobosLayer);

        LinearLayout aresRow = row(modsPanel, false);
        textBlock(aresRow, "Ares layer",
                ModsCatalog.BUILD_ARES
                        ? "The Ares extension. On by default; used when a mod is selected."
                        : "Not in this build yet: defaulted on, but mods that need Ares stay marked NEEDS ARES.");
        aresLayer = new Switch(this);
        aresLayer.setChecked(ModsCatalog.BUILD_ARES && layerOn("ext_ares"));
        aresLayer.setEnabled(ModsCatalog.BUILD_ARES);
        aresLayer.setThumbTintList(ColorStateList.valueOf(ModsCatalog.BUILD_ARES ? ACCENT : MUTED));
        aresLayer.setTrackTintList(ColorStateList.valueOf(0xFF465048));
        aresLayer.setOnCheckedChangeListener((button, checked) -> {
            if (!ModsCatalog.BUILD_ARES) return;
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
            LinearLayout into = "camspeed".equals(c[0]) ? displayTab : controlsTab;
            choice(c[0], c[1], c[2].split("\\|"), c[3].split("\\|"), c[4], into);
        }
        for (String[] s : SWITCHES) {
            LinearLayout into = "zoomgestures".equals(s[0]) || "edgescroll".equals(s[0]) ? displayTab
                    : "haptics".equals(s[0]) ? systemTab : controlsTab;
            switchRow(s[0], s[1], s[2], into);
        }
        LinearLayout logsRow = row(systemTab, false);
        textBlock(logsRow, "Diagnostics", "Session logs in Documents/Ra2Native/Logs");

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
        content.addView(footer);

        setContentView(scroll);
        showTab(tab);
        loadMods();
        reconcileSelection();
        refresh();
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

    private void choice(String key, String label, String[] values, String[] names, String help, LinearLayout parent) {
        LinearLayout row = row(parent, parent.getChildCount() == 0);
        textBlock(row, label, help);
        Spinner spinner = new Spinner(this);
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
        Intent intent = new Intent(this, RA2Activity.class);
        // The layers are on by default and the start applies them when a mod is chosen
        // (the engine's opt-in: RA2_NATIVE_EXTENSIONS, read at start). Vanilla runs with
        // them off, as an ordinary run; a layer switched off is not provided at all.
        if (layersForSelection()) {
            intent.putExtra("ra2_env", "RA2_NATIVE_EXTENSIONS=on");
            SessionLog.i(this, "mods: " + modChoice() + " with the extension layer on");
        }
        SessionLog.i(this, "Play: starting " + values.get("game") + " with the "
                + values.get("controls") + " controls, mod "
                + (modChoice().isEmpty() ? "none" : modChoice()));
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
    protected void onPause() {
        super.onPause();
        SessionLog.i(this, "launcher: onPause");
        collect();
    }
}
