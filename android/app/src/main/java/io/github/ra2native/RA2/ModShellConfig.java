// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.ra2native.RA2;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Pure-Java parser for generic CnCNet / DTA mod client metadata:
 * ClientDefinitions.ini, GlobalThemeSettings.ini, DTACnCNetClient.ini,
 * MainMenu.ini, GameOptions.ini, and MPMaps.ini.
 *
 * Zero Android framework imports so it runs directly under JVM host tests in CI.
 * Zero mod-name hardcoding: works generically across Rise of the East, Mental Omega,
 * RA20XX, Elaina, D-Day, Red Resurrection, and any CnCNet-structured YR mod.
 */
final class ModShellConfig {

    static final class SideEntry {
        final String name;
        final int internalIndex;
        final File iconPng; // nullable

        SideEntry(String name, int internalIndex, File iconPng) {
            this.name = name;
            this.internalIndex = internalIndex;
            this.iconPng = iconPng;
        }
    }

    static final class ColorEntry {
        final String name;
        final int rgb;       // 0xRRGGBB
        final int gameIndex; // in-game MPColors ID

        ColorEntry(String name, int rgb, int gameIndex) {
            this.name = name;
            this.rgb = rgb;
            this.gameIndex = gameIndex;
        }
    }

    static final class CheckOption {
        final String id;
        final String text;
        final boolean defaultChecked;

        CheckOption(String id, String text, boolean defaultChecked) {
            this.id = id;
            this.text = text;
            this.defaultChecked = defaultChecked;
        }
    }

    static final class DropDownOption {
        final String id;
        final String label;
        final List<String> itemLabels;
        final int defaultIndex;

        DropDownOption(String id, String label, List<String> itemLabels, int defaultIndex) {
            this.id = id;
            this.label = label;
            this.itemLabels = itemLabels;
            this.defaultIndex = defaultIndex;
        }
    }

    static final class MapEntry {
        final String key;
        final String filePath; // normalized relative path with '/', ending in .map
        final String name;
        final int maxPlayers;
        final List<String> gameModes;
        final String author;
        final File previewPng; // nullable

        MapEntry(String key, String filePath, String name, int maxPlayers,
                 List<String> gameModes, String author, File previewPng) {
            this.key = key;
            this.filePath = filePath;
            this.name = name;
            this.maxPlayers = maxPlayers;
            this.gameModes = gameModes;
            this.author = author;
            this.previewPng = previewPng;
        }
    }

    static final class LaunchRequest {
        String mapPath = "";
        String playerName = "Commander";
        int playerSide = -2;
        int playerColor = -2;
        int playerStart = -2;
        int playerTeam = -1;
        int credits = 10000;
        int unitCount = 0;
        int gameSpeed = 1;
        boolean shortGame = true;
        boolean superweapons = true;
        boolean mcvRepacks = true;
        boolean crates = false;
        boolean buildOffAlly = true;
        boolean bases = true;
        final int[] aiDiff = {-1, 1, -1, -1, -1, -1, -1, -1};
        final int[] aiSide = {-2, -2, -2, -2, -2, -2, -2, -2};
        final int[] aiColor = {-2, -2, -2, -2, -2, -2, -2, -2};
        final int[] aiStart = {-2, -2, -2, -2, -2, -2, -2, -2};
        final int[] aiTeam = {-1, -1, -1, -1, -1, -1, -1, -1};
        String gameMode = "";
        final Map<String, String> modOptions = new LinkedHashMap<>();
    }

    // Core options handled by dedicated lobby controls (never duplicated in dynamic list).
    private static final Set<String> CORE_OPTION_IDS = new HashSet<>(Arrays.asList(
            "cmbcredits", "cmbstartingunits", "cmbgamespeedcap", "cmbskirmishgamespeedcap",
            "chkshortgame", "chkcrates", "chkredeplmcv", "chkbuildoffally",
            "chkdestrbridges", "chkfowlevel", "chknospawnpreviews", "cmbcooplevel",
            "chkinsuperweapons", "chksuperweapons"
    ));

    final File modDir;
    final String title;
    final String themeFolder;
    final String mapsIniRel;

    // Theme palette (0xRRGGBB)
    final int bgColor;
    final int panelBorderColor;
    final int windowBorderColor;
    final int labelColor;

    // Art & audio assets (nullable)
    final File mainMenuBg;
    final File lobbyBg;
    final File optionsBg;
    final File logoPng;
    final File menuMusic;
    final File sfxButton;
    final File sfxCheckbox;
    final File sfxReturn;
    final File buttonFrameIdle;
    final File buttonFrameHover;
    final File skirmishIdle;
    final File skirmishHover;
    final File campaignIdle;
    final File campaignHover;
    final File loadGameIdle;
    final File loadGameHover;
    final File optionsIdle;
    final File optionsHover;
    final File exitIdle;
    final File exitHover;
    final File backIdle;
    final File backHover;

    // Skirmish metadata
    final List<SideEntry> sides;
    final File randomSideIcon; // nullable
    final List<ColorEntry> colors;
    final List<CheckOption> checkOptions;
    final List<DropDownOption> dropDownOptions;
    final List<String> gameModes;
    final List<MapEntry> maps;

    private ModShellConfig(
            File modDir, String title, String themeFolder, String mapsIniRel,
            int bgColor, int panelBorderColor, int windowBorderColor, int labelColor,
            File mainMenuBg, File lobbyBg, File optionsBg, File logoPng,
            File menuMusic, File sfxButton, File sfxCheckbox, File sfxReturn,
            File buttonFrameIdle, File buttonFrameHover,
            File skirmishIdle, File skirmishHover,
            File campaignIdle, File campaignHover,
            File loadGameIdle, File loadGameHover,
            File optionsIdle, File optionsHover,
            File exitIdle, File exitHover,
            File backIdle, File backHover,
            List<SideEntry> sides, File randomSideIcon, List<ColorEntry> colors,
            List<CheckOption> checkOptions, List<DropDownOption> dropDownOptions,
            List<String> gameModes, List<MapEntry> maps) {
        this.modDir = modDir;
        this.title = title;
        this.themeFolder = themeFolder;
        this.mapsIniRel = mapsIniRel;
        this.bgColor = bgColor;
        this.panelBorderColor = panelBorderColor;
        this.windowBorderColor = windowBorderColor;
        this.labelColor = labelColor;
        this.mainMenuBg = mainMenuBg;
        this.lobbyBg = lobbyBg;
        this.optionsBg = optionsBg;
        this.logoPng = logoPng;
        this.menuMusic = menuMusic;
        this.sfxButton = sfxButton;
        this.sfxCheckbox = sfxCheckbox;
        this.sfxReturn = sfxReturn;
        this.buttonFrameIdle = buttonFrameIdle;
        this.buttonFrameHover = buttonFrameHover;
        this.skirmishIdle = skirmishIdle;
        this.skirmishHover = skirmishHover;
        this.campaignIdle = campaignIdle;
        this.campaignHover = campaignHover;
        this.loadGameIdle = loadGameIdle;
        this.loadGameHover = loadGameHover;
        this.optionsIdle = optionsIdle;
        this.optionsHover = optionsHover;
        this.exitIdle = exitIdle;
        this.exitHover = exitHover;
        this.backIdle = backIdle;
        this.backHover = backHover;
        this.sides = Collections.unmodifiableList(sides);
        this.randomSideIcon = randomSideIcon;
        this.colors = Collections.unmodifiableList(colors);
        this.checkOptions = Collections.unmodifiableList(checkOptions);
        this.dropDownOptions = Collections.unmodifiableList(dropDownOptions);
        this.gameModes = Collections.unmodifiableList(gameModes);
        this.maps = Collections.unmodifiableList(maps);
    }

    /** Fast check used by LauncherActivity to decide whether to open ModShellActivity. */
    static boolean hasShellData(File modDir) {
        if (modDir == null || !modDir.isDirectory()) return false;
        File clientDefs = findPathICase(modDir, "Resources/ClientDefinitions.ini");
        if (clientDefs != null && clientDefs.isFile()) return true;
        File mpMaps = findPathICase(modDir, "INI/MPMaps.ini");
        if (mpMaps != null && mpMaps.isFile() && mpMaps.length() > 64) return true;
        File bg = findLargestPngPrefix(findPathICase(modDir, "Resources/MainMenu"), "mainmenubg");
        return bg != null;
    }

    static ModShellConfig load(File modDir, String fallbackTitle) {
        String title = (fallbackTitle != null && !fallbackTitle.trim().isEmpty())
                ? fallbackTitle.trim() : modDir.getName();
        String themeFolder = "";
        String mapsIniRel = "INI/MPMaps.ini";

        File clientDefsFile = findPathICase(modDir, "Resources/ClientDefinitions.ini");
        if (clientDefsFile != null) {
            IniDoc defs = readIni(clientDefsFile);
            String longName = defs.get("Settings", "LongGameName", "");
            if (!longName.isEmpty()) title = longName;
            String mp = defs.get("Settings", "MPMapsPath", "");
            if (!mp.isEmpty()) mapsIniRel = normalizeRel(mp);
            themeFolder = parseDefaultThemeFolder(defs);
        }

        int[] palette = {0x0E1216, 0x8C9BA5, 0xDCBE60, 0xF5F5EB}; // bg, panel, window, label
        boolean[] hasWinBorder = {false};
        File globalIni = findPathICase(modDir, "Resources/GlobalThemeSettings.ini");
        if (globalIni != null) applyPalette(readIni(globalIni), palette, hasWinBorder);

        File dtaIni = resolveThemeFile(modDir, themeFolder, "DTACnCNetClient.ini");
        if (dtaIni != null) applyPalette(readIni(dtaIni), palette, hasWinBorder);

        File mmIniFile = resolveThemeFile(modDir, themeFolder, "MainMenu.ini");
        if (mmIniFile == null) mmIniFile = resolveThemeFile(modDir, themeFolder, "MainMenu/MainMenu.ini");
        IniDoc mmIni = mmIniFile != null ? readIni(mmIniFile) : new IniDoc();
        if (!hasWinBorder[0]) {
            int accent = parseRgb(mmIni.get("btnSkirmish", "ForeColor", ""), -1);
            if (accent < 0) accent = parseRgb(mmIni.get("btnNewCampaign", "ForeColor", ""), -1);
            if (accent >= 0) palette[2] = accent;
        }

        File mainMenuBg = resolveBgAsset(modDir, themeFolder, new String[]{
                "MainMenu/mainmenubg.png", "mainmenubg.png"
        }, "mainmenubg");
        File lobbyBg = resolveBgAsset(modDir, themeFolder, new String[]{
                "gamelobbybg.png", "MainMenu/gamelobbybg.png", "skirmishbg.png", "optionsbg.png"
        }, "gamelobbybg");
        if (lobbyBg == null) lobbyBg = mainMenuBg;

        File optionsBg = resolveBgAsset(modDir, themeFolder, new String[]{
                "optionsbg.png", "MainMenu/optionsbg.png", "options.png"
        }, "optionsbg");
        if (optionsBg == null) optionsBg = lobbyBg;

        File menuMusic = resolveFirstThemeFile(modDir, themeFolder, new String[]{
                "MainMenuTheme.ogg", "MainMenuTheme.mp3", "MainMenuTheme.wav", "MainMenuTheme.wma",
                "MainMenu/MainMenuTheme.ogg", "MainMenu/MainMenuTheme.mp3",
                "MainMenu/MainMenuTheme.wav", "MainMenu/MainMenuTheme.wma",
                "theme.ogg", "theme.mp3", "theme.wav", "music.ogg", "music.mp3"
        });
        File sfxButton = resolveFirstThemeFile(modDir, themeFolder, new String[]{
                "MainMenu/button.wav", "button.wav"
        });
        File sfxCheckbox = resolveFirstThemeFile(modDir, themeFolder, new String[]{
                "checkbox.wav"
        });
        File sfxReturn = resolveFirstThemeFile(modDir, themeFolder, new String[]{
                "return.wav"
        });

        File logoPng = findValidPng(modDir, "Resources/splashScreen.png");
        if (logoPng == null && !themeFolder.isEmpty()) {
            logoPng = findValidPng(modDir, "Resources/" + themeFolder + "/splashScreen.png");
        }
        if (logoPng == null) logoPng = findValidPng(modDir, "Resources/logo.png");

        File frameIdle = resolveThemePng(modDir, themeFolder, "MainMenu/button.png");
        File frameHover = resolveThemePng(modDir, themeFolder, "MainMenu/button_c.png");
        if (frameHover == null) frameHover = frameIdle;

        File[] sk = resolveSelfLabeledButton(modDir, themeFolder, mmIni, "btnSkirmish");
        File[] ca = resolveSelfLabeledButton(modDir, themeFolder, mmIni, "btnNewCampaign");
        File[] lg = resolveSelfLabeledButton(modDir, themeFolder, mmIni, "btnLoadGame");
        File[] op = resolveSelfLabeledButton(modDir, themeFolder, mmIni, "btnOptions");
        File[] ex = resolveSelfLabeledButton(modDir, themeFolder, mmIni, "btnExit");
        File[] bk = resolveSelfLabeledButton(modDir, themeFolder, mmIni, "btnBack");
        if (bk[0] == null && (sk[0] != null || ca[0] != null || op[0] != null)) {
            File bIdle = resolveThemePng(modDir, themeFolder, "MainMenu/back.png");
            if (bIdle != null) {
                File bHover = resolveThemePng(modDir, themeFolder, "MainMenu/back_c.png");
                bk = new File[]{bIdle, bHover != null ? bHover : bIdle};
            }
        }

        List<SideEntry> sides = new ArrayList<>();
        File randomSideIcon = resolveThemePng(modDir, themeFolder, "randomicon.png");
        List<ColorEntry> colors = new ArrayList<>();
        List<CheckOption> checks = new ArrayList<>();
        List<DropDownOption> dropdowns = new ArrayList<>();

        File goFile = findPathICase(modDir, "Resources/GameOptions.ini");
        if (goFile != null) {
            IniDoc go = readIni(goFile);
            parseSides(modDir, themeFolder, go, sides);
            parseColors(go, colors);
            parseSkirmishOptions(go, checks, dropdowns);
        }
        if (sides.isEmpty()) sides.addAll(stockSides());
        if (colors.isEmpty()) colors.addAll(stockColors());

        List<String> gameModes = new ArrayList<>();
        List<MapEntry> maps = new ArrayList<>();
        File mapsFile = findPathICase(modDir, mapsIniRel);
        if (mapsFile == null && !"INI/MPMaps.ini".equalsIgnoreCase(mapsIniRel)) {
            mapsFile = findPathICase(modDir, "INI/MPMaps.ini");
        }
        if (mapsFile != null) {
            parseMaps(modDir, readIni(mapsFile), gameModes, maps);
        }
        if (gameModes.isEmpty()) gameModes.add("All Maps");

        return new ModShellConfig(
                modDir, title, themeFolder, mapsIniRel,
                palette[0], palette[1], palette[2], palette[3],
                mainMenuBg, lobbyBg, optionsBg, logoPng,
                menuMusic, sfxButton, sfxCheckbox, sfxReturn,
                frameIdle, frameHover,
                sk[0], sk[1], ca[0], ca[1], lg[0], lg[1], op[0], op[1], ex[0], ex[1], bk[0], bk[1],
                sides, randomSideIcon, colors, checks, dropdowns, gameModes, maps);
    }

    static String formatLaunchIni(LaunchRequest r) {
        StringBuilder sb = new StringBuilder(512);
        sb.append("map=").append(sanitizeLine(r.mapPath)).append('\n');
        sb.append("player_name=").append(sanitizeLine(r.playerName)).append('\n');
        sb.append("player_side=").append(r.playerSide).append('\n');
        sb.append("player_color=").append(r.playerColor).append('\n');
        sb.append("player_start=").append(r.playerStart).append('\n');
        sb.append("player_team=").append(r.playerTeam).append('\n');
        sb.append("credits=").append(r.credits).append('\n');
        sb.append("unit_count=").append(r.unitCount).append('\n');
        sb.append("game_speed=").append(r.gameSpeed).append('\n');
        sb.append("short_game=").append(r.shortGame ? 1 : 0).append('\n');
        sb.append("superweapons=").append(r.superweapons ? 1 : 0).append('\n');
        sb.append("mcv_repacks=").append(r.mcvRepacks ? 1 : 0).append('\n');
        sb.append("crates=").append(r.crates ? 1 : 0).append('\n');
        sb.append("build_off_ally=").append(r.buildOffAlly ? 1 : 0).append('\n');
        sb.append("bases=").append(r.bases ? 1 : 0).append('\n');
        int aiCount = 0;
        for (int i = 1; i <= 7; ++i) {
            if (r.aiDiff[i] >= 0) ++aiCount;
            sb.append("ai").append(i).append("_diff=").append(r.aiDiff[i]).append('\n');
            sb.append("ai").append(i).append("_side=").append(r.aiSide[i]).append('\n');
            sb.append("ai").append(i).append("_color=").append(r.aiColor[i]).append('\n');
            sb.append("ai").append(i).append("_start=").append(r.aiStart[i]).append('\n');
            sb.append("ai").append(i).append("_team=").append(r.aiTeam[i]).append('\n');
        }
        sb.append("ai_count=").append(aiCount).append('\n');
        return sb.toString();
    }

    static String formatGameOptionsEnv(Map<String, String> options) {
        if (options == null || options.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : options.entrySet()) {
            if (sb.length() > 0) sb.append(',');
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        return sb.toString();
    }

    private static String sanitizeLine(String s) {
        if (s == null) return "";
        return s.replace('\r', ' ').replace('\n', ' ').trim();
    }

    static String parseDefaultThemeFolder(IniDoc defs) {
        Map<String, String> themes = defs.section("Themes");
        if (themes == null || themes.isEmpty()) return "";
        String first = themes.values().iterator().next();
        int comma = first.indexOf(',');
        if (comma < 0) return "";
        String folder = normalizeRel(first.substring(comma + 1));
        return folder.contains("..") ? "" : folder;
    }

    static void applyPalette(IniDoc ini, int[] palette, boolean[] hasWinBorder) {
        int bg = parseRgb(ini.get("General", "AltUIBackgroundColor", ""), -1);
        if (bg >= 0) palette[0] = bg;
        int panel = parseRgb(ini.get("General", "PanelBorderColor", ""), -1);
        if (panel >= 0) palette[1] = panel;
        int win = parseRgb(ini.get("General", "WindowBorderColor", ""), -1);
        if (win >= 0) {
            palette[2] = win;
            hasWinBorder[0] = true;
        }
        int lbl = parseRgb(ini.get("General", "UILabelColor", ""), -1);
        if (lbl >= 0) palette[3] = lbl;
    }

    static int parseRgb(String s, int fallback) {
        if (s == null || s.trim().isEmpty()) return fallback;
        String[] parts = s.split(",");
        if (parts.length < 3) return fallback;
        try {
            int r = clampByte(Integer.parseInt(parts[0].trim()));
            int g = clampByte(Integer.parseInt(parts[1].trim()));
            int b = clampByte(Integer.parseInt(parts[2].trim()));
            return (r << 16) | (g << 8) | b;
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static int clampByte(int v) {
        return Math.max(0, Math.min(255, v));
    }

    private static void parseSides(File modDir, String themeFolder, IniDoc go, List<SideEntry> out) {
        String sidesCsv = go.get("General", "Sides", "");
        if (sidesCsv.isEmpty()) return;
        String[] names = sidesCsv.split(",");
        String idxCsv = go.get("General", "InternalSideIndices", "");
        String[] indices = idxCsv.isEmpty() ? new String[0] : idxCsv.split(",");
        for (int i = 0; i < names.length; ++i) {
            String name = names[i].trim();
            if (name.isEmpty()) continue;
            int idx = i;
            if (i < indices.length) {
                try {
                    idx = Integer.parseInt(indices[i].trim());
                } catch (NumberFormatException ignored) {
                    idx = i;
                }
            }
            File icon = resolveThemePng(modDir, themeFolder, name + "icon.png");
            if (icon == null && name.contains(" ")) {
                icon = resolveThemePng(modDir, themeFolder, name.replace(" ", "") + "icon.png");
            }
            out.add(new SideEntry(name, idx, icon));
        }
    }

    private static void parseColors(IniDoc go, List<ColorEntry> out) {
        Map<String, String> sec = go.section("MPColors");
        if (sec == null) return;
        int fallbackId = 0;
        for (Map.Entry<String, String> e : sec.entrySet()) {
            String[] p = e.getValue().split(",");
            if (p.length < 3) continue;
            try {
                int r = clampByte(Integer.parseInt(p[0].trim()));
                int g = clampByte(Integer.parseInt(p[1].trim()));
                int b = clampByte(Integer.parseInt(p[2].trim()));
                int id = (p.length >= 4) ? Integer.parseInt(p[3].trim()) : fallbackId;
                out.add(new ColorEntry(e.getKey(), (r << 16) | (g << 8) | b, id));
                ++fallbackId;
            } catch (NumberFormatException ignored) {
                // Skip malformed entry.
            }
        }
    }

    private static void parseSkirmishOptions(IniDoc go, List<CheckOption> checks, List<DropDownOption> dropdowns) {
        String cbList = go.get("SkirmishLobby", "CheckBoxes", "");
        if (cbList.isEmpty()) cbList = go.get("MultiplayerGameLobby", "CheckBoxes", "");
        for (String rawId : cbList.split(",")) {
            String id = rawId.trim();
            if (id.isEmpty() || CORE_OPTION_IDS.contains(id.toLowerCase(Locale.ROOT))) continue;
            String customPath = go.get(id, "CustomIniPath", "");
            if (customPath.isEmpty()) continue;
            String text = go.get(id, "Text", id);
            boolean checked = isTruthy(go.get(id, "Checked", "no"));
            checks.add(new CheckOption(id, text, checked));
        }

        String ddList = go.get("SkirmishLobby", "DropDowns", "");
        if (ddList.isEmpty()) ddList = go.get("MultiplayerGameLobby", "DropDowns", "");
        for (String rawId : ddList.split(",")) {
            String id = rawId.trim();
            if (id.isEmpty() || CORE_OPTION_IDS.contains(id.toLowerCase(Locale.ROOT))) continue;
            String mode = go.get(id, "DataWriteMode", "");
            if (!mode.equalsIgnoreCase("MapCode")) continue;
            String label = go.get(id, "ToolTip", go.get(id, "Text", id));
            if (label.length() > 36) label = id.replace("cmb", "");
            List<String> items = new ArrayList<>();
            String labelsCsv = go.get(id, "OptionName", "");
            if (labelsCsv.isEmpty()) {
                for (int k = 0; k < 32; ++k) {
                    String item = go.get(id, "Item" + k, "");
                    if (item.isEmpty()) break;
                    items.add(item);
                }
            }
            if (items.isEmpty()) {
                String rawItems = go.get(id, "Items", "");
                if (!rawItems.isEmpty()) {
                    String[] parts = rawItems.split(",");
                    for (String p : parts) {
                        String t = p.trim();
                        if (t.isEmpty()) continue;
                        int slash = Math.max(t.lastIndexOf('/'), t.lastIndexOf('\\'));
                        if (slash >= 0) t = t.substring(slash + 1);
                        if (t.toLowerCase(Locale.ROOT).endsWith(".ini")) t = t.substring(0, t.length() - 4);
                        items.add(t);
                    }
                }
            }
            if (items.size() < 2) continue;
            int defIdx = 0;
            try {
                defIdx = Integer.parseInt(go.get(id, "DefaultIndex", "0"));
            } catch (NumberFormatException ignored) {
                defIdx = 0;
            }
            if (defIdx < 0 || defIdx >= items.size()) defIdx = 0;
            dropdowns.add(new DropDownOption(id, label, items, defIdx));
        }
    }

    private static void parseMaps(File modDir, IniDoc ini, List<String> modesOut, List<MapEntry> mapsOut) {
        Map<File, Map<String, File>> dirCache = new HashMap<>();
        List<String> declaredModes = new ArrayList<>();
        Set<String> declaredLower = new HashSet<>();
        Map<String, String> modesSec = ini.section("GameModes");
        if (modesSec != null) {
            for (String m : modesSec.values()) {
                String name = m.trim();
                if (name.isEmpty()) continue;
                String low = name.toLowerCase(Locale.ROOT);
                if (low.startsWith("co-op") || low.startsWith("coop")) continue;
                if (declaredLower.add(low)) declaredModes.add(name);
            }
        }
        Map<String, String> multi = ini.section("MultiMaps");
        if (multi == null) {
            modesOut.addAll(declaredModes);
            return;
        }
        Map<String, String> observedModes = new LinkedHashMap<>();
        for (String rawRel : multi.values()) {
            String rel = normalizeRel(rawRel);
            if (rel.isEmpty() || rel.contains("..")) continue;
            String mapKey = rel;
            String lowRel = rel.toLowerCase(Locale.ROOT);
            boolean hasMapExt = lowRel.endsWith(".map") || lowRel.endsWith(".yrm") || lowRel.endsWith(".mpr");
            String mapRel = hasMapExt ? rel : (rel + ".map");
            File mapFile = findPathICaseCached(modDir, mapRel, dirCache);
            if ((mapFile == null || !mapFile.isFile()) && !hasMapExt) {
                mapRel = rel + ".yrm";
                mapFile = findPathICaseCached(modDir, mapRel, dirCache);
                if (mapFile == null || !mapFile.isFile()) {
                    mapRel = rel + ".mpr";
                    mapFile = findPathICaseCached(modDir, mapRel, dirCache);
                }
            }
            if (mapFile == null || !mapFile.isFile()) continue;

            IniDoc.SecData sec = ini.sectionIgnoreCase(mapKey);
            if (sec == null) sec = ini.sectionIgnoreCase(mapRel);
            String desc = sec != null ? sec.get("Description", "") : "";
            String lowDesc = desc.toLowerCase(Locale.ROOT);
            if (lowDesc.startsWith("[co-op]") || lowDesc.startsWith("co-op")) continue;
            if (desc.isEmpty()) {
                int slash = rel.lastIndexOf('/');
                desc = slash >= 0 ? rel.substring(slash + 1) : rel;
            }
            int maxP = 8;
            if (sec != null) {
                try {
                    int parsed = Integer.parseInt(sec.get("MaxPlayers", "8"));
                    if (parsed >= 2 && parsed <= 8) maxP = parsed;
                } catch (NumberFormatException ignored) {
                    maxP = 8;
                }
            }
            String author = sec != null ? sec.get("Author", "") : "";
            List<String> modes = new ArrayList<>();
            String gm = sec != null ? sec.get("GameModes", "") : "";
            if (!gm.isEmpty()) {
                for (String part : gm.split(",")) {
                    String t = part.trim();
                    if (t.isEmpty()) continue;
                    String lowT = t.toLowerCase(Locale.ROOT);
                    if (lowT.startsWith("co-op") || lowT.startsWith("coop")) continue;
                    modes.add(t);
                    if (!observedModes.containsKey(lowT)) observedModes.put(lowT, t);
                }
            }
            if (modes.isEmpty() && !declaredModes.isEmpty()) {
                modes.add(declaredModes.get(0));
                String low0 = declaredModes.get(0).toLowerCase(Locale.ROOT);
                if (!observedModes.containsKey(low0)) observedModes.put(low0, declaredModes.get(0));
            }

            String pngBase = hasMapExt ? rel.substring(0, rel.length() - 4) : rel;
            String pngRel = pngBase + ".png";
            File preview = findPathICaseCached(modDir, pngRel, dirCache);
            if (preview != null && !isValidPng(preview)) preview = null;
            mapsOut.add(new MapEntry(mapKey, mapRel, desc, maxP, modes, author, preview));
        }

        if (!mapsOut.isEmpty()) {
            modesOut.add("All Maps");
            Set<String> addedLower = new LinkedHashSet<>();
            addedLower.add("all maps");
            for (String dm : declaredModes) {
                String low = dm.toLowerCase(Locale.ROOT);
                if (observedModes.containsKey(low) && addedLower.add(low)) {
                    modesOut.add(dm);
                }
            }
            for (Map.Entry<String, String> e : observedModes.entrySet()) {
                if (addedLower.add(e.getKey())) {
                    modesOut.add(e.getValue());
                }
            }
        } else {
            modesOut.addAll(declaredModes);
        }
    }

    private static List<SideEntry> stockSides() {
        return Arrays.asList(
                new SideEntry("America", 0, null),
                new SideEntry("Korea", 1, null),
                new SideEntry("France", 2, null),
                new SideEntry("Germany", 3, null),
                new SideEntry("Great Britain", 4, null),
                new SideEntry("Libya", 5, null),
                new SideEntry("Iraq", 6, null),
                new SideEntry("Cuba", 7, null),
                new SideEntry("Russia", 8, null),
                new SideEntry("Yuri", 9, null)
        );
    }

    private static List<ColorEntry> stockColors() {
        return Arrays.asList(
                new ColorEntry("Gold", 0xFFD800, 0),
                new ColorEntry("Red", 0xFF2020, 1),
                new ColorEntry("Blue", 0x3070FF, 2),
                new ColorEntry("Green", 0x20D040, 3),
                new ColorEntry("Orange", 0xFF8800, 4),
                new ColorEntry("Sky Blue", 0x40D8FF, 5),
                new ColorEntry("Purple", 0xB040FF, 6),
                new ColorEntry("Pink", 0xFF80C0, 7)
        );
    }

    private static boolean isGenericBlankButton(String rel) {
        String norm = normalizeRel(rel);
        int slash = norm.lastIndexOf('/');
        String base = (slash >= 0 ? norm.substring(slash + 1) : norm).toLowerCase(Locale.ROOT);
        return base.equals("button.png") || base.equals("button_c.png")
                || base.equals("buttondis.png") || base.equals("buttondis_c.png")
                || base.equals("btn.png") || base.equals("btn_c.png");
    }

    private static File[] resolveSelfLabeledButton(File modDir, String themeFolder, IniDoc mmIni, String section) {
        String idleRel = mmIni.get(section, "IdleTexture", "");
        String hoverRel = mmIni.get(section, "HoverTexture", "");
        String explicitText = mmIni.get(section, "Text", "");
        if (idleRel.isEmpty() || !explicitText.isEmpty() || isGenericBlankButton(idleRel)) {
            return new File[]{null, null};
        }
        File idle = resolveThemePng(modDir, themeFolder, idleRel);
        if (idle == null) return new File[]{null, null};
        File hover = resolveThemePng(modDir, themeFolder, hoverRel);
        return new File[]{idle, hover != null ? hover : idle};
    }

    private static File resolveThemeFile(File modDir, String themeFolder, String rel) {
        String norm = normalizeRel(rel);
        if (norm.isEmpty() || norm.contains("..")) return null;
        if (!themeFolder.isEmpty()) {
            File hit = findPathICase(modDir, "Resources/" + themeFolder + "/" + norm);
            if (hit != null && hit.isFile()) return hit;
        }
        File hit = findPathICase(modDir, "Resources/" + norm);
        return (hit != null && hit.isFile()) ? hit : null;
    }

    private static File resolveFirstThemeFile(File modDir, String themeFolder, String[] rels) {
        for (String rel : rels) {
            File f = resolveThemeFile(modDir, themeFolder, rel);
            if (f != null && f.isFile() && f.length() > 0) return f;
        }
        return null;
    }

    private static File resolveThemePng(File modDir, String themeFolder, String rel) {
        File f = resolveThemeFile(modDir, themeFolder, rel);
        return (f != null && isValidPng(f)) ? f : null;
    }

    private static File resolveBgAsset(File modDir, String themeFolder, String[] rels, String fallbackPrefix) {
        for (String rel : rels) {
            File hit = resolveThemePng(modDir, themeFolder, rel);
            if (hit != null) return hit;
        }
        String[] dirs = themeFolder.isEmpty()
                ? new String[]{"Resources/MainMenu", "Resources"}
                : new String[]{"Resources/" + themeFolder + "/MainMenu", "Resources/" + themeFolder,
                              "Resources/MainMenu", "Resources"};
        for (String d : dirs) {
            File hit = findLargestPngPrefix(findPathICase(modDir, d), fallbackPrefix);
            if (hit != null) return hit;
        }
        File res = findPathICase(modDir, "Resources");
        if (res != null && res.isDirectory()) {
            File[] children = res.listFiles();
            if (children != null) {
                for (File sub : children) {
                    if (!sub.isDirectory()) continue;
                    for (String rel : rels) {
                        File hit = findValidPng(sub, rel);
                        if (hit != null) return hit;
                    }
                    File hit = findLargestPngPrefix(findPathICase(sub, "MainMenu"), fallbackPrefix);
                    if (hit != null) return hit;
                    hit = findLargestPngPrefix(sub, fallbackPrefix);
                    if (hit != null) return hit;
                }
            }
        }
        return null;
    }

    private static File findValidPng(File root, String rel) {
        File f = findPathICase(root, rel);
        return (f != null && isValidPng(f)) ? f : null;
    }

    private static File findLargestPngPrefix(File dir, String prefix) {
        if (dir == null || !dir.isDirectory()) return null;
        String lowPrefix = prefix.toLowerCase(Locale.ROOT);
        File[] files = dir.listFiles();
        if (files == null) return null;
        File best = null;
        long bestSize = -1;
        for (File f : files) {
            if (!f.isFile()) continue;
            String low = f.getName().toLowerCase(Locale.ROOT);
            if (low.startsWith(lowPrefix) && low.endsWith(".png") && f.length() > bestSize && isValidPng(f)) {
                best = f;
                bestSize = f.length();
            }
        }
        return best;
    }

    static boolean isValidPng(File f) {
        if (f == null || !f.isFile() || f.length() < 8) return false;
        byte[] sig = new byte[8];
        try (BufferedInputStream in = new BufferedInputStream(new FileInputStream(f), 16)) {
            if (in.read(sig) != 8) return false;
        } catch (Exception e) {
            return false;
        }
        return (sig[0] & 0xFF) == 0x89 && sig[1] == 0x50 && sig[2] == 0x4E && sig[3] == 0x47
                && sig[4] == 0x0D && sig[5] == 0x0A && sig[6] == 0x1A && sig[7] == 0x0A;
    }

    static File findPathICase(File root, String rel) {
        if (root == null || rel == null || rel.isEmpty()) return null;
        String norm = normalizeRel(rel);
        if (norm.contains("..")) return null;
        File cur = root;
        for (String part : norm.split("/")) {
            if (part.isEmpty()) continue;
            if (!cur.isDirectory()) return null;
            File direct = new File(cur, part);
            if (direct.exists()) {
                cur = direct;
                continue;
            }
            File[] kids = cur.listFiles();
            if (kids == null) return null;
            File match = null;
            for (File k : kids) {
                if (k.getName().equalsIgnoreCase(part)) {
                    match = k;
                    break;
                }
            }
            if (match == null) return null;
            cur = match;
        }
        return cur;
    }

    static File findPathICaseCached(File root, String rel, Map<File, Map<String, File>> cache) {
        if (root == null || rel == null || rel.isEmpty()) return null;
        String norm = normalizeRel(rel);
        if (norm.contains("..")) return null;
        File cur = root;
        for (String part : norm.split("/")) {
            if (part.isEmpty()) continue;
            if (!cur.isDirectory()) return null;
            Map<String, File> listing = cache.get(cur);
            if (listing == null) {
                listing = new HashMap<>();
                File[] kids = cur.listFiles();
                if (kids != null) {
                    for (File k : kids) {
                        listing.put(k.getName().toLowerCase(Locale.ROOT), k);
                    }
                }
                cache.put(cur, listing);
            }
            File match = listing.get(part.toLowerCase(Locale.ROOT));
            if (match == null) return null;
            cur = match;
        }
        return cur;
    }

    static String normalizeRel(String s) {
        if (s == null) return "";
        String out = s.trim().replace('\\', '/');
        while (out.startsWith("/")) out = out.substring(1);
        while (out.endsWith("/")) out = out.substring(0, out.length() - 1);
        return out;
    }

    private static boolean isTruthy(String v) {
        if (v == null) return false;
        String l = v.trim().toLowerCase(Locale.ROOT);
        return l.equals("yes") || l.equals("true") || l.equals("1") || l.equals("on");
    }

    // Minimal order-preserving, case-insensitive INI document.
    static final class IniDoc {
        static final class SecData {
            final Map<String, String> keys = new LinkedHashMap<>();
            final Map<String, String> keysLower = new HashMap<>();

            void put(String k, String v) {
                keys.put(k, v);
                keysLower.put(k.toLowerCase(Locale.ROOT), v);
            }

            String get(String k, String def) {
                String v = keysLower.get(k.toLowerCase(Locale.ROOT));
                return v != null ? v : def;
            }
        }

        private final Map<String, SecData> sections = new LinkedHashMap<>();
        private final Map<String, SecData> sectionsLower = new HashMap<>();

        void put(String sec, String k, String v) {
            String low = sec.toLowerCase(Locale.ROOT);
            SecData d = sectionsLower.get(low);
            if (d == null) {
                d = new SecData();
                sections.put(sec, d);
                sectionsLower.put(low, d);
            }
            d.put(k, v);
        }

        String get(String sec, String k, String def) {
            SecData d = sectionsLower.get(sec.toLowerCase(Locale.ROOT));
            return d != null ? d.get(k, def) : def;
        }

        Map<String, String> section(String sec) {
            SecData d = sectionsLower.get(sec.toLowerCase(Locale.ROOT));
            return d != null ? d.keys : null;
        }

        SecData sectionIgnoreCase(String sec) {
            return sectionsLower.get(sec.toLowerCase(Locale.ROOT));
        }
    }

    static IniDoc readIni(File file) {
        IniDoc doc = new IniDoc();
        String cur = "";
        try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            String raw;
            while ((raw = br.readLine()) != null) {
                int semi = raw.indexOf(';');
                String line = (semi >= 0 ? raw.substring(0, semi) : raw).trim();
                if (line.isEmpty()) continue;
                if (line.startsWith("\uFEFF")) line = line.substring(1).trim();
                if (line.startsWith("[") && line.endsWith("]") && line.length() >= 2) {
                    cur = line.substring(1, line.length() - 1).trim();
                } else if (!cur.isEmpty()) {
                    int eq = line.indexOf('=');
                    if (eq > 0) {
                        doc.put(cur, line.substring(0, eq).trim(), line.substring(eq + 1).trim());
                    }
                }
            }
        } catch (Exception ignored) {
            // Best-effort INI parse.
        }
        return doc;
    }

    /**
     * Patches specific keys inside named INI sections while preserving all other sections,
     * comments, and keys untouched. Missing sections/keys are appended cleanly.
     */
    static boolean patchIniSection(File file, Map<String, Map<String, String>> updates) {
        if (file == null || updates == null || updates.isEmpty()) return false;
        File parent = file.getParentFile();
        if (parent != null && !parent.isDirectory()) parent.mkdirs();

        Map<String, String> secNameByLower = new LinkedHashMap<>();
        Map<String, Map<String, String>> pendingBySecLower = new LinkedHashMap<>();
        Map<String, Map<String, String>> keyNameBySecLower = new LinkedHashMap<>();
        for (Map.Entry<String, Map<String, String>> e : updates.entrySet()) {
            String sl = e.getKey().toLowerCase(Locale.ROOT);
            secNameByLower.put(sl, e.getKey());
            Map<String, String> p = new LinkedHashMap<>();
            Map<String, String> kn = new LinkedHashMap<>();
            for (Map.Entry<String, String> kv : e.getValue().entrySet()) {
                String kl = kv.getKey().toLowerCase(Locale.ROOT);
                p.put(kl, kv.getValue());
                kn.put(kl, kv.getKey());
            }
            pendingBySecLower.put(sl, p);
            keyNameBySecLower.put(sl, kn);
        }

        List<String> outLines = new ArrayList<>();
        String curSecLower = "";
        Set<String> seenSections = new HashSet<>();
        if (file.isFile()) {
            try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    String trimmed = line.trim();
                    if (trimmed.startsWith("[") && trimmed.endsWith("]") && trimmed.length() >= 2) {
                        // Flush remaining keys for the section we are leaving.
                        flushPendingKeys(outLines, curSecLower, pendingBySecLower, keyNameBySecLower);
                        curSecLower = trimmed.substring(1, trimmed.length() - 1).trim().toLowerCase(Locale.ROOT);
                        seenSections.add(curSecLower);
                        outLines.add(line);
                        continue;
                    }
                    Map<String, String> pending = pendingBySecLower.get(curSecLower);
                    if (pending != null && !pending.isEmpty()) {
                        int eq = line.indexOf('=');
                        if (eq > 0) {
                            String rawKey = line.substring(0, eq).trim();
                            String kl = rawKey.toLowerCase(Locale.ROOT);
                            if (pending.containsKey(kl)) {
                                String newVal = pending.remove(kl);
                                outLines.add(rawKey + "=" + newVal);
                                continue;
                            }
                        }
                    }
                    outLines.add(line);
                }
            } catch (Exception ignored) {
                return false;
            }
        }
        flushPendingKeys(outLines, curSecLower, pendingBySecLower, keyNameBySecLower);

        for (Map.Entry<String, Map<String, String>> e : pendingBySecLower.entrySet()) {
            String sl = e.getKey();
            Map<String, String> rem = e.getValue();
            if (rem.isEmpty() || seenSections.contains(sl)) continue;
            if (!outLines.isEmpty() && !outLines.get(outLines.size() - 1).isEmpty()) {
                outLines.add("");
            }
            outLines.add("[" + secNameByLower.get(sl) + "]");
            Map<String, String> kn = keyNameBySecLower.get(sl);
            for (Map.Entry<String, String> kv : rem.entrySet()) {
                outLines.add(kn.get(kv.getKey()) + "=" + kv.getValue());
            }
            rem.clear();
        }

        try (OutputStreamWriter w = new OutputStreamWriter(new FileOutputStream(file), StandardCharsets.UTF_8)) {
            for (String l : outLines) {
                w.write(l);
                w.write('\n');
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static void flushPendingKeys(List<String> outLines, String secLower,
                                         Map<String, Map<String, String>> pendingBySecLower,
                                         Map<String, Map<String, String>> keyNameBySecLower) {
        Map<String, String> pending = pendingBySecLower.get(secLower);
        if (pending == null || pending.isEmpty()) return;
        Map<String, String> kn = keyNameBySecLower.get(secLower);
        for (Map.Entry<String, String> kv : pending.entrySet()) {
            outLines.add(kn.get(kv.getKey()) + "=" + kv.getValue());
        }
        pending.clear();
    }
}
