package io.github.ra2native.RA2;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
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
 * The command rail editor (PLAN1 U4): a portrait page with a live preview of the resizable
 * rail and the controls for its order, visibility, tile zoom, colour, opacity and reset.
 * The result is the same "enh_rail" line of the one settings file the native host reads
 * (platform/sdl/command_rail.cpp is the format's authority; this mirrors its v1 fields).
 */
public class RailEditorActivity extends Activity {
    // id, label: the catalog of platform/sdl/command_rail.cpp.
    private static final String[][] CATALOG = {
        {"fire", "FIRE"}, {"move", "MOVE"}, {"add", "ADD"}, {"amove", "A-MOVE"},
        {"deploy", "DEPLOY"}, {"guard", "GUARD"},
        {"c1", "C1"}, {"c2", "C2"}, {"c3", "C3"}, {"c4", "C4"}, {"c5", "C5"},
        {"c6", "C6"}, {"c7", "C7"}, {"c8", "C8"}, {"c9", "C9"}, {"c10", "C10"},
        {"keys", "KEYS"}, {"esc", "ESC"},
    };
    private static final int BG = 0xFF101512, PANEL = 0xFF171F1B, LINE = 0xFF38483F,
            MUTED = 0xFF92A398, TEXT = 0xFFE4EDE5, ACCENT = 0xFFA8DF79, ACCENT_TEXT = 0xFF182417;
    private static final int[] COLORS = {0xFFA8DF79, 0xFFD8BD78, 0xFFD97863, 0xFF79B8DF, 0xFFC9A3E3, 0xFFE4EDE5};

    private final Map<String, Boolean> visible = new LinkedHashMap<>();
    private final List<String> order = new ArrayList<>();
    private int zoom = 100, scale = 100, opacity = 200, color = 0xFFA8DF79;
    private int x = -1, y = -1;
    private boolean collapsed = false;

    private LinearLayout preview;
    private LinearLayout list;
    private TextView zoomValue, scaleValue, opacityValue;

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

    private static String labelOf(String id) {
        for (String[] entry : CATALOG) if (entry[0].equals(id)) return entry[1];
        return id;
    }

    // ---- the settings file (the launcher's, and the native host's) -------------------------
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

    private Map<String, String> readLines() {
        Map<String, String> lines = new LinkedHashMap<>();
        try (FileInputStream in = new FileInputStream(settingsFile())) {
            byte[] buffer = new byte[(int) Math.min(settingsFile().length(), 1 << 20)];
            int n = in.read(buffer);
            for (String line : new String(buffer, 0, Math.max(n, 0), "UTF-8").split("\n")) {
                int eq = line.indexOf('=');
                if (eq > 0) lines.put(line.substring(0, eq).trim(), line.substring(eq + 1).trim());
            }
        } catch (Exception ignored) {
        }
        return lines;
    }

    private void writeLines(Map<String, String> lines) {
        StringBuilder text = new StringBuilder();
        for (Map.Entry<String, String> e : lines.entrySet()) text.append(e.getKey()).append('=').append(e.getValue()).append('\n');
        try (FileOutputStream out = new FileOutputStream(settingsFile())) {
            out.write(text.toString().getBytes("UTF-8"));
        } catch (Exception e) {
            SessionLog.w(this, "the rail could not be saved", e);
        }
    }

    // ---- the v1 value ----------------------------------------------------------------------
    private void loadRail() {
        order.clear();
        visible.clear();
        for (String[] entry : CATALOG) { order.add(entry[0]); visible.put(entry[0], true); }
        String value = readLines().getOrDefault("enh_rail", "");
        if (value.isEmpty()) return;
        Map<String, String> fields = new LinkedHashMap<>();
        for (String field : value.split(";")) {
            int eq = field.indexOf('=');
            if (eq > 0) fields.put(field.substring(0, eq), field.substring(eq + 1));
        }
        try {
            if (fields.containsKey("zoom")) zoom = Integer.parseInt(fields.get("zoom"));
            if (fields.containsKey("scale")) scale = Integer.parseInt(fields.get("scale"));
            if (fields.containsKey("color")) color = (int) Long.parseLong(fields.get("color"), 16);
            if (fields.containsKey("opacity")) opacity = Integer.parseInt(fields.get("opacity"));
            if (fields.containsKey("x")) x = Integer.parseInt(fields.get("x"));
            if (fields.containsKey("y")) y = Integer.parseInt(fields.get("y"));
            if (fields.containsKey("collapsed")) collapsed = !"0".equals(fields.get("collapsed"));
        } catch (NumberFormatException ignored) {
        }
        String items = fields.get("items");
        if (items != null && !items.isEmpty()) {
            order.clear();
            for (String entry : items.split(",")) {
                int colon = entry.indexOf(':');
                String id = colon < 0 ? entry : entry.substring(0, colon);
                boolean shown = colon < 0 || !"0".equals(entry.substring(colon + 1));
                if (visible.containsKey(id) && !order.contains(id)) { order.add(id); visible.put(id, shown); }
            }
            for (String[] entry : CATALOG) if (!order.contains(entry[0])) { order.add(entry[0]); visible.put(entry[0], true); }
        }
        if (zoom < 50) zoom = 50;
        if (zoom > 200) zoom = 200;
        if (scale < 25) scale = 25;
        if (scale > 100) scale = 100;
        if (opacity < 0) opacity = 0;
        if (opacity > 255) opacity = 255;
    }

    private String railValue() {
        StringBuilder items = new StringBuilder();
        for (String id : order) {
            if (items.length() > 0) items.append(',');
            items.append(id).append(visible.get(id) ? ":1" : ":0");
        }
        return "v1;zoom=" + zoom + ";scale=" + scale + String.format(";color=%08X", color) + ";opacity=" + opacity
                + ";x=" + x + ";y=" + y + ";collapsed=" + (collapsed ? 1 : 0) + ";items=" + items;
    }

    private void saveRail() {
        Map<String, String> lines = readLines();
        lines.put("enh_rail", railValue());
        writeLines(lines);
        SessionLog.i(this, "rail saved: " + railValue());
    }

    // ---- the UI ----------------------------------------------------------------------------
    private LinearLayout content;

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

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        loadRail();

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(BG);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(18), dp(18), dp(18), dp(24));
        scroll.addView(content);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = label("Command rail", 22, TEXT, true);
        header.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        Button done = new Button(this);
        done.setText("Done");
        done.setAllCaps(false);
        done.setTextColor(ACCENT_TEXT);
        done.setBackground(shape(ACCENT, 4, 0));
        done.setOnClickListener(v -> finish());
        header.addView(done, new LinearLayout.LayoutParams(dp(88), dp(42)));
        content.addView(header);
        content.addView(label("Move the rail in-game by dragging its top grip. Drag the bottom-right corner to resize the whole rail; tap the top grip to collapse it. "
                + "Tile zoom changes only the tiles. "
                + "A control group is assigned by a tap and recalled by holding it. Hold it again quickly to center the view.", 11, MUTED, false));

        // The live preview: the rail at its chosen scale.
        LinearLayout previewBox = panel();
        preview = new LinearLayout(this);
        preview.setOrientation(LinearLayout.VERTICAL);
        preview.setBackground(shape(0xFF102018, 4, LINE));
        preview.setPadding(dp(4), dp(4), dp(4), dp(4));
        LinearLayout.LayoutParams previewParams = new LinearLayout.LayoutParams(dp(78), LinearLayout.LayoutParams.WRAP_CONTENT);
        previewParams.gravity = Gravity.CENTER_HORIZONTAL;
        previewBox.addView(preview, previewParams);

        // Order and visibility.
        LinearLayout orderBox = panel();
        orderBox.addView(label("Order and visibility", 15, TEXT, true));
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        orderBox.addView(list);

        // Tile zoom.
        LinearLayout zoomBox = panel();
        LinearLayout zoomHead = new LinearLayout(this);
        zoomHead.setOrientation(LinearLayout.HORIZONTAL);
        zoomHead.addView(label("Tile zoom", 15, TEXT, true), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        zoomValue = label("", 13, ACCENT, true);
        zoomHead.addView(zoomValue);
        zoomBox.addView(zoomHead);
        SeekBar zoomBar = new SeekBar(this);
        zoomBar.setMax(150);
        zoomBar.setProgress(zoom - 50);
        zoomBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                zoom = 50 + progress;
                refresh();
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
        zoomBox.addView(zoomBar);

        // Rail size: the whole footprint (width, grip, tiles), apart from the tile zoom.
        LinearLayout scaleHead = new LinearLayout(this);
        scaleHead.setOrientation(LinearLayout.HORIZONTAL);
        scaleHead.setPadding(0, dp(10), 0, 0);
        scaleHead.addView(label("Rail size (width, grip and tiles)", 15, TEXT, true),
                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        scaleValue = label("", 13, ACCENT, true);
        scaleHead.addView(scaleValue);
        zoomBox.addView(scaleHead);
        SeekBar scaleBar = new SeekBar(this);
        scaleBar.setMax(75);
        scaleBar.setProgress(scale - 25);
        scaleBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                scale = 25 + progress;
                refresh();
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
        zoomBox.addView(scaleBar);

        // Opacity.
        LinearLayout opacityBox = panel();
        LinearLayout opacityHead = new LinearLayout(this);
        opacityHead.setOrientation(LinearLayout.HORIZONTAL);
        opacityHead.addView(label("Opacity", 15, TEXT, true), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        opacityValue = label("", 13, ACCENT, true);
        opacityHead.addView(opacityValue);
        opacityBox.addView(opacityHead);
        SeekBar opacityBar = new SeekBar(this);
        opacityBar.setMax(255);
        opacityBar.setProgress(opacity);
        opacityBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                opacity = progress;
                refresh();
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
        opacityBox.addView(opacityBar);

        // Colour.
        LinearLayout colorBox = panel();
        colorBox.addView(label("Colour", 15, TEXT, true));
        LinearLayout swatches = new LinearLayout(this);
        swatches.setOrientation(LinearLayout.HORIZONTAL);
        for (int c : COLORS) {
            View swatch = new View(this);
            swatch.setBackground(shape(c, 6, LINE));
            swatch.setOnClickListener(v -> {
                color = c;
                refresh();
            });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(32), dp(32));
            params.rightMargin = dp(8);
            swatches.addView(swatch, params);
        }
        colorBox.addView(swatches);

        // Reset.
        LinearLayout resetBox = panel();
        Button reset = new Button(this);
        reset.setText("Reset the rail");
        reset.setAllCaps(false);
        reset.setTextColor(TEXT);
        reset.setBackground(shape(0xFF1B2520, 5, LINE));
        reset.setOnClickListener(v -> {
            order.clear();
            visible.clear();
            for (String[] entry : CATALOG) { order.add(entry[0]); visible.put(entry[0], true); }
            zoom = 100;
            scale = 100;
            opacity = 200;
            color = 0xFFA8DF79;
            x = -1;
            y = -1;
            collapsed = false;
            zoomBar.setProgress(zoom - 50);
            scaleBar.setProgress(scale - 25);
            opacityBar.setProgress(opacity);
            refresh();
        });
        resetBox.addView(reset);

        setContentView(scroll);
        refresh();
    }

    private void refresh() {
        zoomValue.setText(zoom + "%");
        scaleValue.setText(scale + "%");
        opacityValue.setText(opacity + " / 255");
        // The preview: the grip and up to ten shown tiles, at the rail's own size and tile zoom.
        preview.removeAllViews();
        preview.getLayoutParams().width = dp(78 * scale / 100f);
        preview.requestLayout();
        preview.addView(label(collapsed ? "RAIL +" : "RAIL -", 9, MUTED, true));
        int shown = 0;
        for (String id : order) {
            if (!visible.get(id) || shown >= 10) continue;
            ++shown;
            TextView tile = label(labelOf(id), 10, TEXT, true);
            tile.setGravity(Gravity.CENTER);
            int tint = Color.argb(opacity, Color.red(color), Color.green(color), Color.blue(color));
            tile.setBackground(shape(tint, 3, color));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(30 * zoom / 100f * scale / 100f));
            params.topMargin = dp(3);
            preview.addView(tile, params);
        }
        // The order list.
        list.removeAllViews();
        for (int i = 0; i < order.size(); ++i) {
            String id = order.get(i);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(4), 0, dp(4));
            TextView name = label(labelOf(id), 13, TEXT, false);
            row.addView(name, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            for (int dir : new int[]{-1, 1}) {
                final int delta = dir;
                TextView arrow = label(dir < 0 ? "\u25B2" : "\u25BC", 12, MUTED, true);
                arrow.setGravity(Gravity.CENTER);
                arrow.setPadding(dp(10), dp(4), dp(10), dp(4));
                arrow.setOnClickListener(v -> {
                    int at = order.indexOf(id);
                    int to = at + delta;
                    if (to < 0 || to >= order.size()) return;
                    order.remove(at);
                    order.add(to, id);
                    refresh();
                });
                row.addView(arrow);
            }
            Switch toggle = new Switch(this);
            toggle.setChecked(visible.get(id));
            toggle.setThumbTintList(ColorStateList.valueOf(ACCENT));
            toggle.setTrackTintList(ColorStateList.valueOf(0xFF465048));
            toggle.setOnCheckedChangeListener((b, checked) -> {
                visible.put(id, checked);
                refresh();
            });
            row.addView(toggle);
            list.addView(row);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        saveRail();
    }
}
