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
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The launcher shown before the game (portrait, PLAN1 U1): the game choice, the Mobile/PC
 * control profile, the game-data status and Play. Everything else is under "More settings".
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
                else if (key.equals("game")) values.put(key, line.substring(eq + 1).trim());
            }
        } catch (Exception e) {
            // no file yet: the defaults
            SessionLog.i(this, "settings: nothing read from " + settingsFile() + " (" + e + "), the defaults");
        }
        SessionLog.i(this, "settings read from " + settingsFile() + ": " + values);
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
            lines.put(e.getKey().equals("game") ? "game" : "enh_" + e.getKey(), e.getValue());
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
                values.put("game", ((String[]) v.getTag())[0]);
                refresh();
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
        SessionLog.i(this, "Play: starting " + values.get("game") + " with the "
                + values.get("controls") + " controls");
        startActivity(new Intent(this, RA2Activity.class));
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
