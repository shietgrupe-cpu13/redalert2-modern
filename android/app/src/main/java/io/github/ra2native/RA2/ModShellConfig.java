// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.ra2native.RA2;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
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
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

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

    static final class ModLinkEntry {
        final String label;
        final String url;
        final File iconPng; // nullable

        ModLinkEntry(String label, String url, File iconPng) {
            this.label = label;
            this.url = url;
            this.iconPng = iconPng;
        }
    }

    static final class MenuButtonEntry {
        final String section;
        final String actionId; // skirmish, campaign, cncnet, lan, load, options, extras, credits, exit, link
        final String label;
        final File idlePng;    // nullable
        final File hoverPng;   // nullable
        final int x;
        final int y;
        final int w;
        final int h;
        final int foreColor;
        final String url;      // non-empty for external links

        MenuButtonEntry(String section, String actionId, String label,
                        File idlePng, File hoverPng,
                        int x, int y, int w, int h, int foreColor, String url) {
            this.section = section;
            this.actionId = actionId;
            this.label = label;
            this.idlePng = idlePng;
            this.hoverPng = hoverPng;
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;
            this.foreColor = foreColor;
            this.url = url != null ? url : "";
        }

        boolean iconIsCompact() {
            return w > 0 && h > 0 && w <= 48 && h <= 48;
        }
    }

    static final class MapEntry {
        final String key;
        final String filePath; // resolved .map, .yrm or .mpr path
        final int minPlayers;
        final String name;
        final int maxPlayers;
        final List<String> gameModes;
        final String author;
        final File previewPng; // nullable
        final float[] waypointU; // length 8, Float.NaN if absent
        final float[] waypointV; // length 8, Float.NaN if absent
        final int waypointCount;

        MapEntry(String key, String filePath, String name, int minPlayers, int maxPlayers,
                 List<String> gameModes, String author, File previewPng,
                 float[] waypointU, float[] waypointV, int waypointCount) {
            this.key = key;
            this.filePath = filePath;
            this.minPlayers = minPlayers;
            this.name = name;
            this.maxPlayers = maxPlayers;
            this.gameModes = gameModes;
            this.author = author;
            this.previewPng = previewPng;
            this.waypointU = waypointU;
            this.waypointV = waypointV;
            this.waypointCount = waypointCount;
        }
    }

    static final class CampaignEntry {
        final boolean isHeader;
        final String title;
        final String scenario;    // empty for headers
        final int side;           // -1 if unspecified
        final String sideName;
        final String description; // '@' converted to '\n'
        final boolean buildOffAlly;

        CampaignEntry(boolean isHeader, String title, String scenario,
                      int side, String sideName, String description) {
            this(isHeader, title, scenario, side, sideName, description, true);
        }

        CampaignEntry(boolean isHeader, String title, String scenario,
                      int side, String sideName, String description, boolean buildOffAlly) {
            this.isHeader = isHeader;
            this.title = title;
            this.scenario = scenario;
            this.side = side;
            this.sideName = sideName;
            this.description = description;
            this.buildOffAlly = buildOffAlly;
        }
    }

    static final class CampaignLaunchRequest {
        String scenario = "";
        int difficulty = 1; // 0=Easy, 1=Normal, 2=Hard
        int gameSpeed = 1;  // 0..6
        boolean buildOffAlly = true;
    }

    static String formatCampaignLaunchIni(CampaignLaunchRequest r) {
        return "scenario=" + sanitizeLine(r.scenario) + "\n"
                + "difficulty=" + Math.max(0, Math.min(2, r.difficulty)) + "\n"
                + "game_speed=" + Math.max(0, Math.min(6, r.gameSpeed)) + "\n"
                + "build_off_ally=" + (r.buildOffAlly ? 1 : 0) + "\n";
    }

    static final class LaunchRequest {
        String mapPath = "";
        String playerName = "Commander";
        int playerSide = -2;
        int playerColor = -2;
        String playerColorName = "";
        int mpColorCount = 0;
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
        final String[] aiColorName = {"", "", "", "", "", "", "", ""};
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
    final File cncnetLobbyBg;
    final File optionsBg;
    final File campaignBg;
    final File loadingBg;
    final File logoPng;
    final File cursorPng;
    final File menuMusic;
    final MixWaveDecoder.MixEntry mixMenuMusic;
    final int menuCanvasW;
    final int menuCanvasH;
    final File sfxButton;
    final File sfxCheckbox;
    final File sfxReturn;
    final File sfxDropdown;
    final File sfxGameCreated;
    final File sfxJoinGame;
    final File buttonFrameIdle;
    final File buttonFrameHover;
    final File skirmishIdle;
    final File skirmishHover;
    final File campaignIdle;
    final File campaignHover;
    final File lanIdle;
    final File lanHover;
    final File multiIdle;
    final File multiHover;
    final File extrasIdle;
    final File extrasHover;
    final File creditsIdle;
    final File creditsHover;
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
    final List<CampaignEntry> campaigns;
    final List<ModLinkEntry> modLinks;
    final List<MenuButtonEntry> menuButtons;
    final List<MenuButtonEntry> extraMenuButtons;

    private ModShellConfig(
            File modDir, String title, String themeFolder, String mapsIniRel,
            int bgColor, int panelBorderColor, int windowBorderColor, int labelColor,
            File mainMenuBg, File lobbyBg, File cncnetLobbyBg, File optionsBg, File campaignBg, File loadingBg, File logoPng,
            File cursorPng,
            File menuMusic, MixWaveDecoder.MixEntry mixMenuMusic, int menuCanvasW, int menuCanvasH,
            File sfxButton, File sfxCheckbox, File sfxReturn,
            File sfxDropdown, File sfxGameCreated, File sfxJoinGame,
            File buttonFrameIdle, File buttonFrameHover,
            File skirmishIdle, File skirmishHover,
            File campaignIdle, File campaignHover,
            File lanIdle, File lanHover,
            File multiIdle, File multiHover,
            File extrasIdle, File extrasHover,
            File creditsIdle, File creditsHover,
            File loadGameIdle, File loadGameHover,
            File optionsIdle, File optionsHover,
            File exitIdle, File exitHover,
            File backIdle, File backHover,
            List<SideEntry> sides, File randomSideIcon, List<ColorEntry> colors,
            List<CheckOption> checkOptions, List<DropDownOption> dropDownOptions,
            List<String> gameModes, List<MapEntry> maps, List<CampaignEntry> campaigns,
            List<ModLinkEntry> modLinks,
            List<MenuButtonEntry> menuButtons, List<MenuButtonEntry> extraMenuButtons) {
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
        this.cncnetLobbyBg = cncnetLobbyBg;
        this.optionsBg = optionsBg;
        this.campaignBg = campaignBg;
        this.loadingBg = loadingBg;
        this.logoPng = logoPng;
        this.cursorPng = cursorPng;
        this.menuMusic = menuMusic;
        this.mixMenuMusic = mixMenuMusic;
        this.menuCanvasW = menuCanvasW;
        this.menuCanvasH = menuCanvasH;
        this.sfxButton = sfxButton;
        this.sfxCheckbox = sfxCheckbox;
        this.sfxReturn = sfxReturn;
        this.sfxDropdown = sfxDropdown;
        this.sfxGameCreated = sfxGameCreated;
        this.sfxJoinGame = sfxJoinGame;
        this.buttonFrameIdle = buttonFrameIdle;
        this.buttonFrameHover = buttonFrameHover;
        this.skirmishIdle = skirmishIdle;
        this.skirmishHover = skirmishHover;
        this.campaignIdle = campaignIdle;
        this.campaignHover = campaignHover;
        this.lanIdle = lanIdle;
        this.lanHover = lanHover;
        this.multiIdle = multiIdle;
        this.multiHover = multiHover;
        this.extrasIdle = extrasIdle;
        this.extrasHover = extrasHover;
        this.creditsIdle = creditsIdle;
        this.creditsHover = creditsHover;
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
        this.campaigns = Collections.unmodifiableList(campaigns);
        this.modLinks = Collections.unmodifiableList(modLinks);
        this.menuButtons = Collections.unmodifiableList(menuButtons);
        this.extraMenuButtons = Collections.unmodifiableList(extraMenuButtons);
    }

    /** Fast check used by LauncherActivity to decide whether to open ModShellActivity. */
    static boolean hasShellData(File modDir) {
        if (modDir == null || !modDir.isDirectory()) return false;
        File clientDefs = findPathICase(modDir, "Resources/ClientDefinitions.ini");
        if (clientDefs != null && clientDefs.isFile()) return true;
        File mpMaps = findPathICase(modDir, "INI/MPMaps.ini");
        if (mpMaps != null && mpMaps.isFile() && mpMaps.length() > 64) return true;
        if (findMultiMapsIni(modDir) != null) return true;
        File bg = findLargestPngPrefix(findPathICase(modDir, "Resources/MainMenu"), "mainmenubg");
        return bg != null;
    }

    static ModShellConfig load(File modDir, String fallbackTitle) {
        String title = (fallbackTitle != null && !fallbackTitle.trim().isEmpty())
                ? fallbackTitle.trim() : modDir.getName();
        String themeFolder = "";

        String battleIniRel = "";

        File clientDefsFile = findPathICase(modDir, "Resources/ClientDefinitions.ini");
        IniDoc defs = null;
        if (clientDefsFile != null) {
            defs = readIni(clientDefsFile);
            String longName = defs.get("Settings", "LongGameName", "");
            if (!longName.isEmpty()) title = longName;
            String bf = defs.get("Settings", "BattleFSFileName", "");
            if (!bf.isEmpty()) battleIniRel = normalizeRel(bf);
            themeFolder = parseDefaultThemeFolder(defs);
        }

        int[] palette = {0x0E1216, 0x8C9BA5, 0xDCBE60, 0xF5F5EB}; // bg, panel, window, label
        boolean[] hasWinBorder = {false};
        File globalIni = findPathICase(modDir, "Resources/GlobalThemeSettings.ini");
        if (globalIni != null) applyPalette(readIni(globalIni), palette, hasWinBorder);

        String dtaMusicKey = "";
        File dtaIni = resolveThemeFile(modDir, themeFolder, "DTACnCNetClient.ini");
        if (dtaIni != null) {
            IniDoc dtaDoc = readIni(dtaIni);
            applyPalette(dtaDoc, palette, hasWinBorder);
            dtaMusicKey = normalizeRel(dtaDoc.get("General", "MainMenuTheme", ""));
        }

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

        File cncnetLobbyBg = resolveBgAsset(modDir, themeFolder, new String[]{
                "cncnetlobbybg.png", "MainMenu/cncnetlobbybg.png", "lanlobbybg.png"
        }, "cncnetlobbybg");
        if (cncnetLobbyBg == null) cncnetLobbyBg = lobbyBg;

        File optionsBg = resolveBgAsset(modDir, themeFolder, new String[]{
                "optionsbg.png", "MainMenu/optionsbg.png", "options.png"
        }, "optionsbg");
        if (optionsBg == null) optionsBg = lobbyBg;

        File campaignBg = resolveBgAsset(modDir, themeFolder, new String[]{
                "MainMenu/campaignwindowbg.png", "campaignwindowbg.png",
                "MainMenu/campaignbg.png", "campaignbg.png"
        }, "campaignwindowbg");
        if (campaignBg == null) campaignBg = lobbyBg;

        File loadingBg = resolveLoadingBg(modDir, themeFolder);
        if (loadingBg == null) loadingBg = lobbyBg;
        if (loadingBg == null) loadingBg = campaignBg;
        if (loadingBg == null) loadingBg = mainMenuBg;

        File menuMusic = resolveMenuMusic(modDir, themeFolder, dtaMusicKey);
        MixWaveDecoder.MixEntry mixMenuMusic = null;
        if (menuMusic == null || menuMusic.getName().toLowerCase(Locale.ROOT).endsWith(".wma")) {
            mixMenuMusic = MixWaveDecoder.resolveModMixMusic(modDir, dtaMusicKey);
        }
        int[] mmCanvas = parseIntList2(mmIni.get("MainMenu", "Size", "1280,768"), 1280, 768);
        File sfxButton = resolveFirstThemeFile(modDir, themeFolder, new String[]{
                "MainMenu/button.wav", "button.wav"
        });
        File sfxCheckbox = resolveFirstThemeFile(modDir, themeFolder, new String[]{
                "checkbox.wav"
        });
        File sfxReturn = resolveFirstThemeFile(modDir, themeFolder, new String[]{
                "return.wav"
        });
        File sfxDropdown = resolveFirstThemeFile(modDir, themeFolder, new String[]{
                "dropdown.wav"
        });
        File sfxGameCreated = resolveFirstThemeFile(modDir, themeFolder, new String[]{
                "gamecreated.wav"
        });
        File sfxJoinGame = resolveFirstThemeFile(modDir, themeFolder, new String[]{
                "joingame.wav"
        });

        File logoPng = findValidPng(modDir, "Resources/splashScreen.png");
        if (logoPng == null && !themeFolder.isEmpty()) {
            logoPng = findValidPng(modDir, "Resources/" + themeFolder + "/splashScreen.png");
        }
        if (logoPng == null) logoPng = findValidPng(modDir, "Resources/logo.png");
        File cursorPng = resolveThemePng(modDir, themeFolder, "cursor.png");

        File frameIdle = resolveThemePng(modDir, themeFolder, "MainMenu/button.png");
        File frameHover = resolveThemePng(modDir, themeFolder, "MainMenu/button_c.png");
        if (frameHover == null) frameHover = frameIdle;

        File[] sk = resolveSelfLabeledButtonWithConventions(modDir, themeFolder, mmIni, "btnSkirmish",
                new String[]{"MainMenu/skirmish.png"});
        File[] ca = resolveSelfLabeledButtonWithConventions(modDir, themeFolder, mmIni, "btnNewCampaign",
                new String[]{"MainMenu/campaign.png", "MainMenu/campaignbutton.png"});
        File[] ln = resolveSelfLabeledButtonWithConventions(modDir, themeFolder, mmIni, "btnLan",
                new String[]{"MainMenu/lan.png", "MainMenu/localnetwork.png"});
        File[] mp = resolveSelfLabeledButtonWithConventions(modDir, themeFolder, mmIni, "btnCnCNet",
                new String[]{"MainMenu/cncnet.png", "MainMenu/playonline.png"});
        File[] xa = resolveSelfLabeledButtonWithConventions(modDir, themeFolder, mmIni, "btnExtras",
                new String[]{"MainMenu/extras.png"});
        File[] cr = resolveSelfLabeledButtonWithConventions(modDir, themeFolder, mmIni, "btnCredits",
                new String[]{"MainMenu/credits.png"});
        File[] lg = resolveSelfLabeledButtonWithConventions(modDir, themeFolder, mmIni, "btnLoadGame",
                new String[]{"MainMenu/loadgame.png", "MainMenu/loadmission.png"});
        File[] op = resolveSelfLabeledButtonWithConventions(modDir, themeFolder, mmIni, "btnOptions",
                new String[]{"MainMenu/options.png"});
        File[] ex = resolveSelfLabeledButtonWithConventions(modDir, themeFolder, mmIni, "btnExit",
                new String[]{"MainMenu/exitgame.png", "MainMenu/exitbutton.png"});
        File[] bk = resolveSelfLabeledButtonWithConventions(modDir, themeFolder, mmIni, "btnBack",
                new String[]{"MainMenu/back.png"});
        List<ModLinkEntry> modLinks = parseModLinks(modDir, themeFolder, defs, mmIni);
        List<MenuButtonEntry> menuButtons = new ArrayList<>();
        List<MenuButtonEntry> extraMenuButtons = new ArrayList<>();
        parseAdaptedMenuButtons(modDir, themeFolder, mmIni, palette[2],
                sk, ca, mp, ln, lg, op, xa, cr, ex, menuButtons, extraMenuButtons);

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
        String mapsIniRel = loadMaps(modDir, defs, gameModes, maps);
        if (gameModes.isEmpty()) gameModes.add("All Maps");

        List<CampaignEntry> campaigns = new ArrayList<>();
        File battleFile = null;
        if (!battleIniRel.isEmpty()) {
            battleFile = findPathICase(modDir, "INI/" + battleIniRel);
            if (battleFile == null) battleFile = findPathICase(modDir, battleIniRel);
        }
        if (battleFile == null) battleFile = findPathICase(modDir, "INI/BattleClient.ini");
        if (battleFile == null) battleFile = findPathICase(modDir, "INI/SPMaps.ini");
        if (battleFile == null) battleFile = findPathICase(modDir, "INI/BattleYR.ini");
        if (battleFile == null) battleFile = findPathICase(modDir, "INI/BattleRA2.ini");
        if (battleFile != null && battleFile.isFile()) {
            parseCampaigns(readIni(battleFile), campaigns);
        }

        return new ModShellConfig(
                modDir, title, themeFolder, mapsIniRel,
                palette[0], palette[1], palette[2], palette[3],
                mainMenuBg, lobbyBg, cncnetLobbyBg, optionsBg, campaignBg, loadingBg, logoPng,
                cursorPng,
                menuMusic, mixMenuMusic, mmCanvas[0], mmCanvas[1],
                sfxButton, sfxCheckbox, sfxReturn,
                sfxDropdown, sfxGameCreated, sfxJoinGame,
                frameIdle, frameHover,
                sk[0], sk[1], ca[0], ca[1], ln[0], ln[1], mp[0], mp[1], xa[0], xa[1], cr[0], cr[1],
                lg[0], lg[1], op[0], op[1], ex[0], ex[1], bk[0], bk[1],
                sides, randomSideIcon, colors, checks, dropdowns, gameModes, maps, campaigns, modLinks,
                menuButtons, extraMenuButtons);
    }

    static String formatLaunchIni(LaunchRequest r) {
        StringBuilder sb = new StringBuilder(640);
        sb.append("map=").append(sanitizeLine(r.mapPath)).append('\n');
        sb.append("player_name=").append(sanitizeLine(r.playerName)).append('\n');
        sb.append("player_side=").append(r.playerSide).append('\n');
        sb.append("player_color=").append(r.playerColor).append('\n');
        if (r.playerColorName != null && !r.playerColorName.isEmpty()) {
            sb.append("player_color_name=").append(sanitizeLine(r.playerColorName)).append('\n');
        }
        if (r.mpColorCount > 0) {
            sb.append("mp_color_count=").append(r.mpColorCount).append('\n');
        }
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
            if (r.aiColorName[i] != null && !r.aiColorName[i].isEmpty()) {
                sb.append("ai").append(i).append("_color_name=").append(sanitizeLine(r.aiColorName[i])).append('\n');
            }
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

    private static String loadMaps(File root, IniDoc defs, List<String> modes, List<MapEntry> maps) {
        File modIni = findPathICase(root, "mod.ini");
        IniDoc mod = modIni == null ? new IniDoc() : readIni(modIni);
        if (!isTruthy(mod.get("Game Modes", "Client", "yes"))) return "";
        String rel = normalizeRel(mod.get("Game Modes", "MapsIni", ""));
        if (rel.isEmpty() && defs != null) rel = normalizeRel(defs.get("Settings", "MPMapsPath", ""));
        File file = rel.isEmpty() || rel.contains("..") ? null : findPathICase(root, rel);
        if (file == null || !file.isFile()) file = findPathICase(root, "INI/MPMaps.ini");
        if (file == null || !file.isFile()) file = findMultiMapsIni(root);
        parseMaps(root, file == null ? new IniDoc() : readIni(file), modes, maps);
        return file == null ? "" : relativePath(root, file);
    }

    static String classicCatalog(File root, File cache) {
        File defs = findPathICase(root, "Resources/ClientDefinitions.ini");
        List<MapEntry> entries = new ArrayList<>();
        loadMaps(root, defs == null ? null : readIni(defs), new ArrayList<>(), entries);
        return writeCatalog(root, entries, cache);
    }

    // One immutable snapshot per launch. The native reader checks root, count and each
    // record before accepting it. Cache eviction falls back to native discovery.
    static String writeCatalog(File root, List<MapEntry> entries, File cache) {
        if (entries.isEmpty()) return null;
        try {
            File[] old = cache.listFiles((dir, name) -> name.matches("maps-[0-9]+\\.tsv"));
            if (old != null) for (File f : old) {
                if (System.currentTimeMillis() - f.lastModified() > 86400000L) f.delete();
            }
            File file = File.createTempFile("maps-", ".tsv", cache);
            try (BufferedWriter out = new BufferedWriter(new OutputStreamWriter(
                    new FileOutputStream(file), StandardCharsets.UTF_8))) {
                out.write("RA2MAP1\t" + entries.size() + "\t" + root.getCanonicalPath() + "\n");
                for (MapEntry map : entries) {
                    out.write(map.minPlayers + "\t" + map.maxPlayers + "\t" + map.filePath + "\t"
                            + map.name.replace('\t', ' ').replace('\r', ' ').replace('\n', ' ') + "\n");
                }
            }
            return file.getName();
        } catch (IOException e) {
            System.err.println("Map catalog unavailable: " + e);
            return null;
        }
    }

    static String launchMode(MapEntry map, String filter) {
        if (map == null || filter == null || "Custom Maps".equalsIgnoreCase(filter)) return "";
        if (!"All Maps".equalsIgnoreCase(filter)) return filter;
        for (String mode : map.gameModes) {
            if (!"Custom Maps".equalsIgnoreCase(mode) && !"All Maps".equalsIgnoreCase(mode)) return mode;
        }
        return "";
    }

    private static boolean usableMapPath(String path) {
        if (path.isEmpty() || path.contains("..") || path.contains(":") || path.contains("//")
                || path.startsWith("/") || path.getBytes(StandardCharsets.UTF_8).length >= 260) return false;
        for (int i = 0; i < path.length(); i++) if (path.charAt(i) < 32) return false;
        return true;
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
        if (multi == null) multi = Collections.emptyMap();
        Set<String> listed = new HashSet<>();
        List<Set<Long>> mapArchiveNames = multi.isEmpty() ? Collections.emptyList() : readMapArchiveNameIndexes(modDir);
        Map<String, String> observedModes = new LinkedHashMap<>();
        for (String rawRel : multi.values()) {
            String rel = normalizeRel(rawRel);
            if (rel.isEmpty() || rel.contains("..")) continue;
            if (!usableMapPath(rel)) continue;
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
            if (mapFile == null || !mapFile.isFile()) {
                boolean foundInArchive = false;
                for (String candidate : hasMapExt
                        ? Collections.singletonList(rel)
                        : Arrays.asList(rel + ".map", rel + ".yrm", rel + ".mpr")) {
                    if (mapNameInArchive(candidate, mapArchiveNames)) {
                        mapRel = candidate;
                        foundInArchive = true;
                        break;
                    }
                }
                if (!foundInArchive) continue;
            }

            if (!usableMapPath(mapRel) || !listed.add(mapRel.toLowerCase(Locale.ROOT))) continue;
            IniDoc.SecData sec = ini.sectionIgnoreCase(rawRel.trim());
            if (sec == null) sec = ini.sectionIgnoreCase(mapKey);
            if (sec == null) sec = ini.sectionIgnoreCase(mapKey.replace('/', '\\'));
            if (sec == null) sec = ini.sectionIgnoreCase(mapRel);
            if (sec == null) sec = ini.sectionIgnoreCase(mapRel.replace('/', '\\'));
            if (sec == null && hasMapExt) {
                String stem = rel.substring(0, rel.length() - 4);
                sec = ini.sectionIgnoreCase(stem);
                if (sec == null) sec = ini.sectionIgnoreCase(stem.replace('/', '\\'));
            }
            if (sec != null && isTruthy(sec.get("IsCoopMission", "false"))) continue;
            String desc = sec != null ? sec.get("Description", "") : "";
            String lowDesc = desc.toLowerCase(Locale.ROOT);
            if (lowDesc.startsWith("[co-op") || lowDesc.startsWith("co-op") || lowDesc.startsWith("coop ") || lowDesc.equals("coop")) continue;
            if (desc.isEmpty()) {
                int slash = rel.lastIndexOf('/');
                desc = slash >= 0 ? rel.substring(slash + 1) : rel;
            }
            int declaredMaxP = 0;
            if (sec != null) {
                try {
                    int parsed = Integer.parseInt(sec.get("MaxPlayers", "0").trim());
                    if (parsed >= 2 && parsed <= 8) declaredMaxP = parsed;
                } catch (NumberFormatException ignored) {
                    declaredMaxP = 0;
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
            File preview = findPathICaseCached(modDir, pngBase + ".png", dirCache);
            if (preview != null && !isValidPng(preview)) preview = null;
            if (preview == null) {
                File jpg = findPathICaseCached(modDir, pngBase + ".jpg", dirCache);
                if (jpg != null && jpg.isFile() && jpg.length() > 16) preview = jpg;
            }
            if (preview == null && mapFile != null && mapFile.getParentFile() != null) {
                String baseName = mapFile.getName();
                int dot = baseName.lastIndexOf('.');
                String stem = (dot > 0 ? baseName.substring(0, dot) : baseName).toLowerCase(Locale.ROOT);
                File altPng = findPathICaseCached(mapFile.getParentFile(), stem + ".png", dirCache);
                if (altPng != null && isValidPng(altPng)) preview = altPng;
                else {
                    File altJpg = findPathICaseCached(mapFile.getParentFile(), stem + ".jpg", dirCache);
                    if (altJpg != null && altJpg.isFile() && altJpg.length() > 16) preview = altJpg;
                }
            }
            float[] wpU = new float[8];
            float[] wpV = new float[8];
            Arrays.fill(wpU, Float.NaN);
            Arrays.fill(wpV, Float.NaN);
            int wpCount = parseProjectedWaypoints(sec, mapFile, wpU, wpV);
            int maxP = declaredMaxP >= 2 ? declaredMaxP
                    : (wpCount >= 2 ? Math.min(8, wpCount) : 8);
            if (wpCount > maxP) {
                int kept = 0;
                for (int wi = 0; wi < 8; ++wi) {
                    if (wi >= maxP) {
                        wpU[wi] = Float.NaN;
                        wpV[wi] = Float.NaN;
                    } else if (!Float.isNaN(wpU[wi]) && !Float.isNaN(wpV[wi])) {
                        ++kept;
                    }
                }
                wpCount = kept;
            }
            int minP = 2;
            if (sec != null) {
                try { minP = Math.max(2, Math.min(maxP, Integer.parseInt(sec.get("MinPlayers", "2")))); }
                catch (NumberFormatException ignored) {}
            }
            mapsOut.add(new MapEntry(mapKey, mapRel, desc, minP, maxP, modes, author, preview, wpU, wpV, wpCount));
        }

        // Auto-discover loose custom maps placed under Maps/Custom/ even when unlisted in MPMaps.ini.
        int customAdded = 0;
        File customDir = findPathICaseCached(modDir, "Maps/Custom", dirCache);
        if (customDir != null && customDir.isDirectory()) {
            File[] kids = customDir.listFiles();
            if (kids != null) {
                Arrays.sort(kids, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
                for (File f : kids) {
                    if (!f.isFile()) continue;
                    String nm = f.getName();
                    String lowNm = nm.toLowerCase(Locale.ROOT);
                    if (!lowNm.endsWith(".map") && !lowNm.endsWith(".yrm") && !lowNm.endsWith(".mpr")) continue;
                    String relCustom = "Maps/Custom/" + nm;
                    if (!usableMapPath(relCustom) || !listed.add(relCustom.toLowerCase(Locale.ROOT))) continue;
                    String stem = nm.substring(0, nm.length() - 4);
                    String title = stem;
                    try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.ISO_8859_1))) {
                        String ln;
                        boolean inBasic = false;
                        int linesRead = 0;
                        while ((ln = br.readLine()) != null && linesRead++ < 250) {
                            String t = ln.trim();
                            if (t.startsWith("[") && t.endsWith("]")) {
                                inBasic = t.substring(1, t.length() - 1).trim().equalsIgnoreCase("Basic");
                                continue;
                            }
                            if (inBasic && t.toLowerCase(Locale.ROOT).startsWith("name=")) {
                                String v = t.substring(5).trim();
                                if (!v.isEmpty()) title = v;
                                break;
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                    File preview = findPathICaseCached(customDir, stem + ".png", dirCache);
                    if (preview != null && !isValidPng(preview)) preview = null;
                    if (preview == null) {
                        File jpg = findPathICaseCached(customDir, stem + ".jpg", dirCache);
                        if (jpg != null && jpg.isFile() && jpg.length() > 16) preview = jpg;
                    }
                    float[] wpU = new float[8];
                    float[] wpV = new float[8];
                    Arrays.fill(wpU, Float.NaN);
                    Arrays.fill(wpV, Float.NaN);
                    int wpCount = parseProjectedWaypoints(null, f, wpU, wpV);
                    int maxP = wpCount >= 2 ? Math.min(8, wpCount) : 8;
                    List<String> cModes = new ArrayList<>();
                    cModes.add("Custom Maps");
                    mapsOut.add(new MapEntry(relCustom, relCustom, title, 2, maxP, cModes, "Custom", preview, wpU, wpV, wpCount));
                    ++customAdded;
                }
            }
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
            if (customAdded > 0 && addedLower.add("custom maps")) {
                modesOut.add("Custom Maps");
            }
        } else {
            modesOut.addAll(declaredModes);
        }
    }

    private static File findMultiMapsIni(File modDir) {
        File iniDir = findPathICase(modDir, "INI");
        if (iniDir == null || !iniDir.isDirectory()) return null;
        File[] files = iniDir.listFiles();
        if (files == null) return null;
        Arrays.sort(files, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        for (File f : files) {
            String name = f.getName().toLowerCase(Locale.ROOT);
            if (!f.isFile() || !name.endsWith(".ini") || !name.contains("map")) continue;
            if (name.equals("mpmaps.ini")) continue; // the explicit standard path was checked first
            if (readIni(f).section("MultiMaps") != null) return f;
        }
        return null;
    }

    private static List<Set<Long>> readMapArchiveNameIndexes(File modDir) {
        List<Set<Long>> out = new ArrayList<>();
        if (modDir == null || !modDir.isDirectory()) return out;
        File[] files = modDir.listFiles();
        if (files == null) return out;
        for (File f : files) {
            String name = f.getName().toLowerCase(Locale.ROOT);
            if (!f.isFile() || !name.startsWith("maps") || !name.endsWith(".mix")) continue;
            Set<Long> ids = readMixNameIndex(f);
            if (ids != null) out.add(ids);
        }
        return out;
    }

    private static Set<Long> readMixNameIndex(File archive) {
        try (BufferedInputStream in = new BufferedInputStream(new FileInputStream(archive))) {
            byte[] header = new byte[10];
            if (!readExact(in, header, 0, 6)) return null;
            boolean v2 = archive.length() >= 10 && header[0] == 0 && header[1] == 0
                    && (header[2] & 255) <= 1 && header[3] == 0;
            int headerSize = v2 ? 10 : 6;
            if (v2 && !readExact(in, header, 6, 4)) return null;
            int countOffset = v2 ? 4 : 0;
            int sizeOffset = v2 ? 6 : 2;
            long count = (header[countOffset] & 0xffL) | ((header[countOffset + 1] & 0xffL) << 8);
            long dataSize = (header[sizeOffset] & 0xffL) | ((header[sizeOffset + 1] & 0xffL) << 8)
                    | ((header[sizeOffset + 2] & 0xffL) << 16) | ((header[sizeOffset + 3] & 0xffL) << 24);
            long tableBytes = count * 12L;
            if (count == 0 || tableBytes > archive.length() - headerSize
                    || dataSize > archive.length() - headerSize - tableBytes) return null;
            Set<Long> ids = new HashSet<>();
            byte[] row = new byte[12];
            long previous = 0;
            boolean signedOrder = true, unsignedOrder = true;
            for (long i = 0; i < count; ++i) {
                if (!readExact(in, row, 0, row.length)) return null;
                long id = (row[0] & 0xffL) | ((row[1] & 0xffL) << 8)
                        | ((row[2] & 0xffL) << 16) | ((row[3] & 0xffL) << 24);
                long offset = (row[4] & 0xffL) | ((row[5] & 0xffL) << 8)
                        | ((row[6] & 0xffL) << 16) | ((row[7] & 0xffL) << 24);
                long size = (row[8] & 0xffL) | ((row[9] & 0xffL) << 8)
                        | ((row[10] & 0xffL) << 16) | ((row[11] & 0xffL) << 24);
                if (i > 0) {
                    signedOrder &= (int) id >= (int) previous;
                    unsignedOrder &= id >= previous;
                }
                if ((!signedOrder && !unsignedOrder)
                        || offset > dataSize || size > dataSize - offset) return null;
                previous = id;
                if (size > 0) ids.add(id);
            }
            return ids;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static boolean readExact(java.io.InputStream in, byte[] bytes, int offset, int length) throws Exception {
        while (length > 0) {
            int got = in.read(bytes, offset, length);
            if (got <= 0) return false;
            offset += got;
            length -= got;
        }
        return true;
    }

    private static boolean mapNameInArchive(String path, List<Set<Long>> archives) {
        int slash = Math.max(path.lastIndexOf('/'), path.lastIndexOf('\\'));
        String base = path.substring(slash + 1).toUpperCase(Locale.ROOT);
        long id = MixWaveDecoder.mixIdTs(base) & 0xffffffffL;
        for (Set<Long> archive : archives) if (archive.contains(id)) return true;
        return false;
    }

    private static String relativePath(File root, File file) {
        try {
            String base = root.getCanonicalPath();
            String path = file.getCanonicalPath();
            if (path.startsWith(base + File.separator))
                return path.substring(base.length() + 1).replace(File.separatorChar, '/');
        } catch (Exception ignored) {
        }
        return "INI/MPMaps.ini";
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

    private static File[] resolveSelfLabeledButtonWithConventions(File modDir, String themeFolder,
                                                                   IniDoc mmIni, String section,
                                                                   String[] conventionRels) {
        File[] direct = resolveSelfLabeledButton(modDir, themeFolder, mmIni, section);
        if (direct[0] != null) return direct;
        String explicitText = mmIni.get(section, "Text", "");
        if (!explicitText.isEmpty()) return new File[]{null, null};
        if (conventionRels != null) {
            for (String rel : conventionRels) {
                File idle = resolveThemePng(modDir, themeFolder, rel);
                if (idle != null) {
                    String hoverRel = rel.toLowerCase(Locale.ROOT).endsWith(".png")
                            ? rel.substring(0, rel.length() - 4) + "_c.png" : rel;
                    File hover = resolveThemePng(modDir, themeFolder, hoverRel);
                    return new File[]{idle, hover != null ? hover : idle};
                }
            }
        }
        return new File[]{null, null};
    }

    private static int[] parseIntList2(String s, int defA, int defB) {
        if (s == null || s.trim().isEmpty()) return new int[]{defA, defB};
        String[] parts = s.split(",");
        if (parts.length < 2) return new int[]{defA, defB};
        try {
            return new int[]{Integer.parseInt(parts[0].trim()), Integer.parseInt(parts[1].trim())};
        } catch (NumberFormatException e) {
            return new int[]{defA, defB};
        }
    }

    private static boolean isSectionVisible(IniDoc mmIni, String section) {
        String vis = mmIni.get(section, "Visible", "1").trim();
        if (vis.equals("0") || vis.equalsIgnoreCase("false") || vis.equalsIgnoreCase("no")) return false;
        String sz = mmIni.get(section, "Size", "").trim();
        if (!sz.isEmpty()) {
            int[] wh = parseIntList2(sz, 1, 1);
            if (wh[0] == 0 && wh[1] == 0) return false;
        }
        return true;
    }

    private static void parseAdaptedMenuButtons(
            File modDir, String themeFolder, IniDoc mmIni, int defaultFore,
            File[] sk, File[] ca, File[] mp, File[] ln, File[] lg, File[] op,
            File[] xa, File[] cr, File[] ex,
            List<MenuButtonEntry> primaryOut, List<MenuButtonEntry> extraOut) {
        String[][] specs = {
                {"btnSkirmish", "skirmish", "SKIRMISH"},
                {"btnNewCampaign", "campaign", "CAMPAIGN"},
                {"btnCnCNet", "cncnet", "MULTIPLAYER"},
                {"btnLan", "lan", "LAN"},
                {"btnLoadGame", "load", "LOAD GAME"},
                {"btnOptions", "options", "OPTIONS"},
                {"btnExtras", "extras", "EXTRAS"},
                {"btnCredits", "credits", "CREDITS"},
                {"btnExit", "exit", "EXIT GAME"}
        };
        File[][] arts = {sk, ca, mp, ln, lg, op, xa, cr, ex};
        List<int[]> orderKeys = new ArrayList<>();
        for (int i = 0; i < specs.length; ++i) {
            String sec = specs[i][0];
            String action = specs[i][1];
            String defLabel = specs[i][2];
            if (!isSectionVisible(mmIni, sec)) {
                // Keep core Skirmish/Campaign/LAN/Options/Exit accessible if a mod hides nothing unexpectedly.
                if (!action.equals("skirmish") && !action.equals("options") && !action.equals("exit")) {
                    continue;
                }
            }
            int[] loc = parseIntList2(mmIni.get(sec, "Location", ""), 0, 1000 + i * 50);
            int[] sz = parseIntList2(mmIni.get(sec, "Size", ""), 0, 0);
            int fore = parseRgb(mmIni.get(sec, "ForeColor", ""), defaultFore);
            String label = mmIni.get(sec, "Text", "").trim();
            if (label.isEmpty()) label = defLabel;
            // Small icon buttons like MO's 24x24 btnExtras or centered btnCredits work cleanly in primary list.
            primaryOut.add(new MenuButtonEntry(sec, action, label,
                    arts[i][0], arts[i][1], loc[0], loc[1], sz[0], sz[1], fore, ""));
            orderKeys.add(new int[]{primaryOut.size() - 1, loc[1], i});
        }
        // Sort primary menu buttons by their declared Y coordinate in MainMenu.ini (matching the mod layout!).
        primaryOut.sort((a, b) -> {
            int cmp = Integer.compare(a.y, b.y);
            if (cmp != 0) return cmp;
            return Integer.compare(a.x, b.x);
        });

        // Parse [ExtraControls] URL/social icon buttons (e.g. menu_fb, menu_yt, menu_tw, menu_dc, btnDiscord, btnModDB).
        Set<String> seenSec = new HashSet<>();
        Map<String, String> extras = mmIni.section("ExtraControls");
        if (extras != null) {
            for (String rawVal : extras.values()) {
                int colon = rawVal.indexOf(':');
                String sec = (colon >= 0 ? rawVal.substring(0, colon) : rawVal).trim();
                if (sec.isEmpty() || !seenSec.add(sec.toLowerCase(Locale.ROOT))) continue;
                if (!isSectionVisible(mmIni, sec)) continue;
                String url = mmIni.get(sec, "URL", "").trim();
                if (url.isEmpty() || !url.toLowerCase(Locale.ROOT).startsWith("http")) continue;
                String idleRel = mmIni.get(sec, "IdleTexture", "");
                String hoverRel = mmIni.get(sec, "HoverTexture", "");
                File idle = resolveThemePng(modDir, themeFolder, idleRel);
                File hover = resolveThemePng(modDir, themeFolder, hoverRel);
                int[] loc = parseIntList2(mmIni.get(sec, "Location", ""), 0, 0);
                int[] sz = parseIntList2(mmIni.get(sec, "Size", ""), 0, 0);
                String label = mmIni.get(sec, "Text", "").trim();
                if (label.isEmpty()) label = sec.replaceFirst("^(btn|menu_)", "").toUpperCase(Locale.ROOT);
                extraOut.add(new MenuButtonEntry(sec, "link", label,
                        idle, hover != null ? hover : idle, loc[0], loc[1], sz[0], sz[1], defaultFore, url));
            }
        }
        // Also pick up any btn* URL section not listed in [ExtraControls] (e.g. RotE btnDiscord).
        for (Map.Entry<String, IniDoc.SecData> e : mmIni.sections.entrySet()) {
            String sec = e.getKey();
            if (sec == null || !sec.toLowerCase(Locale.ROOT).startsWith("btn")) continue;
            if (!seenSec.add(sec.toLowerCase(Locale.ROOT))) continue;
            if (!isSectionVisible(mmIni, sec)) continue;
            String url = e.getValue().get("URL", "").trim();
            if (url.isEmpty() || !url.toLowerCase(Locale.ROOT).startsWith("http")) continue;
            File idle = resolveThemePng(modDir, themeFolder, e.getValue().get("IdleTexture", ""));
            File hover = resolveThemePng(modDir, themeFolder, e.getValue().get("HoverTexture", ""));
            int[] loc = parseIntList2(e.getValue().get("Location", ""), 0, 0);
            int[] sz = parseIntList2(e.getValue().get("Size", ""), 0, 0);
            String label = e.getValue().get("Text", "").trim();
            if (label.isEmpty()) label = sec.substring(3).toUpperCase(Locale.ROOT);
            extraOut.add(new MenuButtonEntry(sec, "link", label,
                    idle, hover != null ? hover : idle, loc[0], loc[1], sz[0], sz[1], defaultFore, url));
        }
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

    private static List<ModLinkEntry> parseModLinks(File modDir, String themeFolder, IniDoc defs, IniDoc mmIni) {
        List<ModLinkEntry> out = new ArrayList<>();
        Set<String> seenUrls = new HashSet<>();
        if (mmIni != null) {
            for (Map.Entry<String, IniDoc.SecData> e : mmIni.sections.entrySet()) {
                String secName = e.getKey();
                if (secName == null || !secName.toLowerCase(Locale.ROOT).startsWith("btn")) continue;
                String url = e.getValue().get("URL", "").trim();
                if (url.isEmpty() || !url.toLowerCase(Locale.ROOT).startsWith("http")) continue;
                if (!seenUrls.add(url.toLowerCase(Locale.ROOT))) continue;
                String label = e.getValue().get("Text", "").trim();
                if (label.isEmpty()) label = secName.substring(3);
                File icon = resolveThemePng(modDir, themeFolder, e.getValue().get("IdleTexture", ""));
                out.add(new ModLinkEntry(label, url, icon));
            }
        }
        if (defs != null) {
            String[][] std = {
                    {"Website / Support", "LongSupportURL"},
                    {"Changelog", "ChangelogURL"},
                    {"Credits", "CreditsURL"}
            };
            for (String[] pair : std) {
                String url = defs.get("Settings", pair[1], "").trim();
                if (url.isEmpty() || !url.toLowerCase(Locale.ROOT).startsWith("http")) continue;
                if (!seenUrls.add(url.toLowerCase(Locale.ROOT))) continue;
                out.add(new ModLinkEntry(pair[0], url, null));
            }
        }
        return out;
    }

    static int parseProjectedWaypoints(IniDoc.SecData sec, File mapFile, float[] wpU, float[] wpV) {
        Arrays.fill(wpU, Float.NaN);
        Arrays.fill(wpV, Float.NaN);
        String sizeStr = sec != null ? sec.get("Size", "") : "";
        String localStr = sec != null ? sec.get("LocalSize", "") : "";
        String[] wpRaw = new String[8];
        boolean hasAnyWp = false;
        if (sec != null) {
            for (int i = 0; i < 8; ++i) {
                wpRaw[i] = sec.get("Waypoint" + i, "").trim();
                if (!wpRaw[i].isEmpty()) hasAnyWp = true;
            }
        }
        if ((!hasAnyWp || sizeStr.isEmpty() || localStr.isEmpty()) && mapFile != null && mapFile.isFile()) {
            // Lightweight header/waypoint fallback read from .map file (stops once past [Waypoints]/[Map]).
            try (BufferedReader br = new BufferedReader(new InputStreamReader(new FileInputStream(mapFile), StandardCharsets.ISO_8859_1))) {
                String cur = "";
                String line;
                int linesRead = 0;
                while ((line = br.readLine()) != null && linesRead++ < 4000) {
                    String t = line.trim();
                    if (t.isEmpty() || t.startsWith(";")) continue;
                    if (t.startsWith("[") && t.endsWith("]")) {
                        cur = t.substring(1, t.length() - 1).trim().toLowerCase(Locale.ROOT);
                        continue;
                    }
                    int eq = t.indexOf('=');
                    if (eq <= 0) continue;
                    String k = t.substring(0, eq).trim().toLowerCase(Locale.ROOT);
                    String v = t.substring(eq + 1).trim();
                    if (cur.equals("map")) {
                        if (k.equals("size") && sizeStr.isEmpty()) sizeStr = v;
                        else if (k.equals("localsize") && localStr.isEmpty()) localStr = v;
                    } else if (cur.equals("waypoints")) {
                        if (k.length() == 1 && k.charAt(0) >= '0' && k.charAt(0) <= '7') {
                            int wi = k.charAt(0) - '0';
                            if (wpRaw[wi] == null || wpRaw[wi].isEmpty()) {
                                wpRaw[wi] = v;
                                hasAnyWp = true;
                            }
                        }
                    }
                }
            } catch (Exception ignored) {
            }
        }
        if (!hasAnyWp) return 0;
        int[] sz = parseIntList4(sizeStr);
        int[] ls = parseIntList4(localStr);
        if (sz == null || ls == null || sz[2] <= 0 || sz[3] <= 0 || ls[2] <= 0 || ls[3] <= 0) return 0;
        float fullW = sz[2];
        float locX = ls[0], locY = ls[1], locW = ls[2], locH = ls[3];
        int count = 0;
        for (int i = 0; i < 8; ++i) {
            if (wpRaw[i] == null || wpRaw[i].isEmpty()) continue;
            try {
                int val = Integer.parseInt(wpRaw[i]);
                int cx = val % 1000;
                int cy = val / 1000;
                float rx = (cx - cy + fullW - 1.0f) * 30.0f;
                float ry = (cx + cy - fullW - 1.0f) * 15.0f;
                float u = (rx - locX * 60.0f) / Math.max(1.0f, locW * 60.0f);
                float v = (ry - locY * 30.0f) / Math.max(1.0f, locH * 30.0f);
                if (u >= -0.25f && u <= 1.25f && v >= -0.25f && v <= 1.25f) {
                    wpU[i] = Math.max(0.05f, Math.min(0.95f, u));
                    wpV[i] = Math.max(0.06f, Math.min(0.94f, v));
                    ++count;
                }
            } catch (NumberFormatException ignored) {
            }
        }
        return count;
    }

    private static int[] parseIntList4(String s) {
        if (s == null || s.isEmpty()) return null;
        String[] parts = s.split(",");
        if (parts.length < 4) return null;
        int[] out = new int[4];
        try {
            for (int i = 0; i < 4; ++i) out[i] = Integer.parseInt(parts[i].trim());
            return out;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static void parseCampaigns(IniDoc doc, List<CampaignEntry> out) {
        Map<String, String> battles = doc.section("Battles");
        if (battles == null || battles.isEmpty()) return;
        for (String secName : battles.values()) {
            String key = secName.trim();
            if (key.isEmpty()) continue;
            IniDoc.SecData sec = doc.sectionIgnoreCase(key);
            if (sec == null) continue;
            String scenario = sec.get("Scenario", "").trim();
            String desc = sec.get("Description", "").trim();
            if (scenario.isEmpty()) {
                // Header/separator entry: keep readable act/faction headers, skip blank/dashed dividers.
                String stripped = desc.replace("-", "").replace("=", "").trim();
                if (!stripped.isEmpty()) {
                    out.add(new CampaignEntry(true, desc, "", -1, "", ""));
                }
                continue;
            }
            String enabled = sec.get("Enabled", "true");
            if (enabled.equalsIgnoreCase("false") || enabled.equalsIgnoreCase("no") || enabled.equals("0")) {
                continue;
            }
            int side = -1;
            try {
                side = Integer.parseInt(sec.get("Side", "-1").trim());
            } catch (NumberFormatException ignored) {
                side = -1;
            }
            String sideName = sec.get("SideName", "").trim();
            String longDesc = sec.get("LongDescription", "").replace('@', '\n').trim();
            boolean buildOffAlly = !sec.get("BuildOffAlly", "yes").trim().equalsIgnoreCase("no")
                    && !sec.get("BuildOffAlly", "yes").trim().equalsIgnoreCase("false")
                    && !sec.get("BuildOffAlly", "yes").trim().equals("0");
            String title = desc.isEmpty() ? key : desc;
            out.add(new CampaignEntry(false, title, scenario, side, sideName, longDesc, buildOffAlly));
        }
    }

    private static File resolveMenuMusic(File modDir, String themeFolder, String dtaMusicKey) {
        String[] playableExts = {".ogg", ".mp3", ".wav"};
        List<String> preferred = new ArrayList<>();
        List<String> fallbackWma = new ArrayList<>();
        if (dtaMusicKey != null && !dtaMusicKey.isEmpty() && !dtaMusicKey.contains("..")) {
            String base = dtaMusicKey;
            int dot = base.lastIndexOf('.');
            if (dot > Math.max(base.lastIndexOf('/'), base.lastIndexOf('\\'))) {
                base = base.substring(0, dot);
            }
            for (String ext : playableExts) preferred.add(base + ext);
            fallbackWma.add(base + ".wma");
        }
        String[] stems = {"MainMenuTheme", "MainMenu/MainMenuTheme", "theme", "music"};
        for (String stem : stems) {
            for (String ext : playableExts) preferred.add(stem + ext);
            fallbackWma.add(stem + ".wma");
        }
        File hit = resolveFirstThemeFile(modDir, themeFolder, preferred.toArray(new String[0]));
        if (hit != null) return hit;

        // Scan Resources/<theme>/MainMenu and Resources/MainMenu for any playable audio file.
        List<File> scanDirs = new ArrayList<>();
        if (!themeFolder.isEmpty()) {
            scanDirs.add(findPathICase(modDir, "Resources/" + themeFolder + "/MainMenu"));
            scanDirs.add(findPathICase(modDir, "Resources/" + themeFolder));
        }
        scanDirs.add(findPathICase(modDir, "Resources/MainMenu"));
        for (File d : scanDirs) {
            if (d == null || !d.isDirectory()) continue;
            File[] files = d.listFiles();
            if (files == null) continue;
            for (File f : files) {
                if (!f.isFile() || f.length() < 1024) continue;
                String low = f.getName().toLowerCase(Locale.ROOT);
                if (low.endsWith(".ogg") || low.endsWith(".mp3")) return f;
            }
        }
        return resolveFirstThemeFile(modDir, themeFolder, fallbackWma.toArray(new String[0]));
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

    /** SHA-256 fingerprint of the active mod's core rule/art files + complete selected map. */
    static String computeContentChecksum(File modDir, MapEntry map) {
        return computeContentChecksum(modDir, map, "");
    }

    /** True only while an asynchronous lobby fingerprint still belongs to the selected map. */
    static boolean isSameMapKey(String first, String second) {
        return first != null && !first.isEmpty() && second != null && !second.isEmpty()
                && first.equalsIgnoreCase(second);
    }

    static String computeContentChecksum(File modDir, MapEntry map, String extraSalt) {
        final MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError("SHA-256 is required by Android", impossible);
        }
        digest.update("RA2NATIVE-LAN-CONTENT-v2\n".getBytes(StandardCharsets.UTF_8));
        if (extraSalt != null) updateDigestField(digest, "extensions", extraSalt.getBytes(StandardCharsets.UTF_8));
        String[] coreFiles = {
            "rulesmd.ini", "artmd.ini", "rulesmo.ini", "artmo.ini", "Resources/GameOptions.ini"
        };
        for (String rel : coreFiles) {
            File f = modDir != null && modDir.isDirectory() ? findPathICase(modDir, rel) : null;
            updateDigestFile(digest, rel.toLowerCase(Locale.ROOT), f);
        }
        updateDigestOptionIniFiles(digest, modDir);
        updateDigestMixArchives(digest, modDir);
        File mapFile = null;
        if (map != null && map.filePath != null && !map.filePath.isEmpty()) {
            updateDigestField(digest, "selected-map-key",
                    (map.key != null ? map.key : "").getBytes(StandardCharsets.UTF_8));
            mapFile = new File(map.filePath);
            if (!mapFile.isFile() && modDir != null) mapFile = findPathICase(modDir, map.filePath);
        } else {
            updateDigestField(digest, "selected-map-key", new byte[0]);
        }
        updateDigestFile(digest, "selected-map", mapFile);
        StringBuilder hex = new StringBuilder(64);
        for (byte b : digest.digest()) hex.append(String.format(Locale.US, "%02x", b & 0xff));
        return hex.toString();
    }

    private static void updateDigestOptionIniFiles(MessageDigest digest, File modDir) {
        File gameOptions = modDir != null && modDir.isDirectory()
                ? findPathICase(modDir, "Resources/GameOptions.ini") : null;
        if (gameOptions == null || !gameOptions.isFile()) return;
        IniDoc options = readIni(gameOptions);
        String checkBoxes = options.get("SkirmishLobby", "CheckBoxes", "");
        if (checkBoxes.isEmpty()) checkBoxes = options.get("MultiplayerGameLobby", "CheckBoxes", "");
        for (String rawId : checkBoxes.split(",")) {
            String id = rawId.trim();
            if (id.isEmpty()) continue;
            String rel = normalizeRel(options.get(id, "CustomIniPath", "").trim());
            if (rel.isEmpty()) continue;
            updateDigestFile(digest, "option-ini:" + rel.toLowerCase(Locale.ROOT), findPathICase(modDir, rel));
        }
    }

    private static void updateDigestMixArchives(MessageDigest digest, File modDir) {
        if (modDir == null || !modDir.isDirectory()) return;
        final String root;
        try {
            root = modDir.getCanonicalPath();
        } catch (IOException e) {
            updateDigestField(digest, "mix-scan-error", new byte[0]);
            return;
        }
        List<File> archives = new ArrayList<>();
        collectMixArchives(modDir, root, new HashSet<>(), archives);
        archives.sort((a, b) -> relativeContentPath(root, a).compareTo(relativeContentPath(root, b)));
        for (File archive : archives) {
            updateDigestFile(digest, "mix:" + relativeContentPath(root, archive), archive);
        }
    }

    private static void collectMixArchives(File directory, String root, Set<String> visited,
                                           List<File> archives) {
        final String canonical;
        try {
            canonical = directory.getCanonicalPath();
        } catch (IOException e) {
            return;
        }
        if (!canonical.equals(root) && !canonical.startsWith(root + File.separator)) return;
        if (!visited.add(canonical)) return;
        File[] children = directory.listFiles();
        if (children == null) return;
        for (File child : children) {
            if (child.isDirectory()) {
                collectMixArchives(child, root, visited, archives);
            } else if (child.isFile() && child.getName().toLowerCase(Locale.ROOT).endsWith(".mix")) {
                try {
                    String path = child.getCanonicalPath();
                    if (path.startsWith(root + File.separator)) archives.add(child);
                } catch (IOException ignored) {
                    // A path that cannot be resolved cannot be a stable shared fingerprint input.
                }
            }
        }
    }

    private static String relativeContentPath(String root, File file) {
        try {
            String canonical = file.getCanonicalPath();
            if (canonical.startsWith(root + File.separator)) {
                return canonical.substring(root.length() + 1).replace(File.separatorChar, '/').toLowerCase(Locale.ROOT);
            }
        } catch (IOException ignored) {
            // Fall back to the path under the supplied mod root.
        }
        return file.getName().toLowerCase(Locale.ROOT);
    }

    private static void updateDigestField(MessageDigest digest, String tag, byte[] bytes) {
        updateDigestBytes(digest, tag.getBytes(StandardCharsets.UTF_8));
        updateDigestBytes(digest, bytes);
    }

    private static void updateDigestBytes(MessageDigest digest, byte[] bytes) {
        long len = bytes.length;
        for (int shift = 56; shift >= 0; shift -= 8) digest.update((byte) (len >>> shift));
        digest.update(bytes);
    }

    private static void updateDigestFile(MessageDigest digest, String tag, File f) {
        updateDigestBytes(digest, tag.getBytes(StandardCharsets.UTF_8));
        digest.update((byte) ((f != null && f.isFile()) ? 1 : 0));
        if (f == null || !f.isFile()) return;
        long len = f.length();
        for (int shift = 56; shift >= 0; shift -= 8) digest.update((byte) (len >>> shift));
        byte[] buf = new byte[32768];
        try (FileInputStream in = new FileInputStream(f)) {
            int r;
            while ((r = in.read(buf)) > 0) {
                digest.update(buf, 0, r);
            }
        } catch (IOException readFailure) {
            // Distinguish an unreadable file from a successfully hashed file on every peer.
            digest.update("READ-ERROR".getBytes(StandardCharsets.UTF_8));
        }
    }

    /**
     * Resolves a mod's loading screen background generically:
     * 1) LoadingScreen.ini [LoadingScreen] BackgroundTexture= (theme folder or Resources/)
     * 2) Common CnCNet PNG names: loading.png, loadingscreen.png, loadmissionbg.png
     */
    private static File resolveLoadingBg(File modDir, String themeFolder) {
        String[] iniCands = themeFolder != null && !themeFolder.isEmpty()
                ? new String[]{"Resources/" + themeFolder + "/LoadingScreen.ini", "Resources/LoadingScreen.ini"}
                : new String[]{"Resources/LoadingScreen.ini"};
        for (String rel : iniCands) {
            File f = findPathICase(modDir, rel);
            if (f != null && f.isFile()) {
                IniDoc ini = readIni(f);
                String tex = ini.get("LoadingScreen", "BackgroundTexture", "").trim();
                if (!tex.isEmpty()) {
                    tex = normalizeRel(tex);
                    File found = resolveThemePng(modDir, themeFolder, tex);
                    if (found != null) return found;
                    found = findValidPng(modDir, "Resources/" + tex);
                    if (found != null) return found;
                    found = findValidPng(modDir, tex);
                    if (found != null) return found;
                }
            }
        }
        return resolveBgAsset(modDir, themeFolder, new String[]{
                "loading.png", "loadingscreen.png", "loadmissionbg.png",
                "MainMenu/loading.png", "MainMenu/loadingscreen.png"
        }, "loading");
    }

    /** One slot displayed on the adaptive native Android loading screen roster. */
    static final class RosterSlot {
        String name = "";
        String sideName = "";
        String sideIconPath = "";
        int colorRgb = 0x808080;
        int team = -1;     // -1=none, 0..3=A..D
        int startPos = -1; // -1=random, 0..7=1..8
        boolean isAi = false;
    }

    /** Structured, pure-Java payload serialized from ModShellActivity to RA2Activity. */
    static final class LoadingPayload {
        String mode = "menu"; // skirmish, lan, campaign, menu
        String modTitle = "";
        int bgColor = 0x0E1216;
        int accentColor = 0xDCBE60;
        int labelColor = 0xF5F5EB;
        String bgImagePath = "";
        String logoImagePath = "";
        String mapName = "";
        String mapAuthor = "";
        String gameMode = "";
        int maxPlayers = 0;
        String mapPreviewPath = "";
        final float[] waypointU = {Float.NaN, Float.NaN, Float.NaN, Float.NaN, Float.NaN, Float.NaN, Float.NaN, Float.NaN};
        final float[] waypointV = {Float.NaN, Float.NaN, Float.NaN, Float.NaN, Float.NaN, Float.NaN, Float.NaN, Float.NaN};
        final List<RosterSlot> roster = new ArrayList<>();
        String missionTitle = "";
        String missionBrief = "";
        String missionSideName = "";
        String missionSideIconPath = "";
        String difficulty = "";
        String gameSpeed = "";

        private static String esc(String s) {
            if (s == null) return "";
            return s.replace("\\", "\\\\").replace("\r", "").replace("\n", "\\n").replace("|", "\\p");
        }

        private static String unesc(String s) {
            if (s == null || s.isEmpty()) return "";
            StringBuilder out = new StringBuilder(s.length());
            for (int i = 0; i < s.length(); ++i) {
                char c = s.charAt(i);
                if (c == '\\' && i + 1 < s.length()) {
                    char n = s.charAt(++i);
                    if (n == 'n') out.append('\n');
                    else if (n == 'p') out.append('|');
                    else out.append(n);
                } else {
                    out.append(c);
                }
            }
            return out.toString();
        }

        private static String[] splitEscapedPipes(String line) {
            List<String> parts = new ArrayList<>();
            StringBuilder cur = new StringBuilder();
            for (int i = 0; i < line.length(); ++i) {
                char c = line.charAt(i);
                if (c == '\\' && i + 1 < line.length()) {
                    cur.append(c).append(line.charAt(++i));
                } else if (c == '|') {
                    parts.add(cur.toString());
                    cur.setLength(0);
                } else {
                    cur.append(c);
                }
            }
            parts.add(cur.toString());
            return parts.toArray(new String[0]);
        }

        String encode() {
            StringBuilder sb = new StringBuilder(1024);
            sb.append("mode=").append(esc(mode)).append('\n');
            sb.append("modTitle=").append(esc(modTitle)).append('\n');
            sb.append("bgColor=").append(String.format(Locale.US, "%06x", bgColor & 0xFFFFFF)).append('\n');
            sb.append("accentColor=").append(String.format(Locale.US, "%06x", accentColor & 0xFFFFFF)).append('\n');
            sb.append("labelColor=").append(String.format(Locale.US, "%06x", labelColor & 0xFFFFFF)).append('\n');
            sb.append("bgImagePath=").append(esc(bgImagePath)).append('\n');
            sb.append("logoImagePath=").append(esc(logoImagePath)).append('\n');
            sb.append("mapName=").append(esc(mapName)).append('\n');
            sb.append("mapAuthor=").append(esc(mapAuthor)).append('\n');
            sb.append("gameMode=").append(esc(gameMode)).append('\n');
            sb.append("maxPlayers=").append(maxPlayers).append('\n');
            sb.append("mapPreviewPath=").append(esc(mapPreviewPath)).append('\n');
            for (int i = 0; i < 8; ++i) {
                if (!Float.isNaN(waypointU[i]) && !Float.isNaN(waypointV[i])) {
                    sb.append("wp").append(i).append('=')
                            .append(String.format(Locale.US, "%.4f,%.4f", waypointU[i], waypointV[i])).append('\n');
                }
            }
            for (RosterSlot s : roster) {
                sb.append("slot=")
                        .append(esc(s.name)).append('|')
                        .append(esc(s.sideName)).append('|')
                        .append(esc(s.sideIconPath)).append('|')
                        .append(String.format(Locale.US, "%06x", s.colorRgb & 0xFFFFFF)).append('|')
                        .append(s.team).append('|')
                        .append(s.startPos).append('|')
                        .append(s.isAi ? 1 : 0).append('\n');
            }
            sb.append("missionTitle=").append(esc(missionTitle)).append('\n');
            sb.append("missionBrief=").append(esc(missionBrief)).append('\n');
            sb.append("missionSideName=").append(esc(missionSideName)).append('\n');
            sb.append("missionSideIconPath=").append(esc(missionSideIconPath)).append('\n');
            sb.append("difficulty=").append(esc(difficulty)).append('\n');
            sb.append("gameSpeed=").append(esc(gameSpeed)).append('\n');
            return sb.toString();
        }

        static LoadingPayload decode(String encoded) {
            LoadingPayload p = new LoadingPayload();
            if (encoded == null || encoded.isEmpty()) return p;
            String[] lines = encoded.split("\n");
            for (String line : lines) {
                int eq = line.indexOf('=');
                if (eq <= 0) continue;
                String k = line.substring(0, eq);
                String v = line.substring(eq + 1);
                if ("mode".equals(k)) p.mode = unesc(v);
                else if ("modTitle".equals(k)) p.modTitle = unesc(v);
                else if ("bgColor".equals(k)) p.bgColor = parseHexSafe(v, p.bgColor);
                else if ("accentColor".equals(k)) p.accentColor = parseHexSafe(v, p.accentColor);
                else if ("labelColor".equals(k)) p.labelColor = parseHexSafe(v, p.labelColor);
                else if ("bgImagePath".equals(k)) p.bgImagePath = unesc(v);
                else if ("logoImagePath".equals(k)) p.logoImagePath = unesc(v);
                else if ("mapName".equals(k)) p.mapName = unesc(v);
                else if ("mapAuthor".equals(k)) p.mapAuthor = unesc(v);
                else if ("gameMode".equals(k)) p.gameMode = unesc(v);
                else if ("maxPlayers".equals(k)) p.maxPlayers = parseIntSafe(v, 0);
                else if ("mapPreviewPath".equals(k)) p.mapPreviewPath = unesc(v);
                else if ("missionTitle".equals(k)) p.missionTitle = unesc(v);
                else if ("missionBrief".equals(k)) p.missionBrief = unesc(v);
                else if ("missionSideName".equals(k)) p.missionSideName = unesc(v);
                else if ("missionSideIconPath".equals(k)) p.missionSideIconPath = unesc(v);
                else if ("difficulty".equals(k)) p.difficulty = unesc(v);
                else if ("gameSpeed".equals(k)) p.gameSpeed = unesc(v);
                else if (k.length() == 3 && k.startsWith("wp")) {
                    int idx = k.charAt(2) - '0';
                    int comma = v.indexOf(',');
                    if (idx >= 0 && idx < 8 && comma > 0) {
                        try {
                            p.waypointU[idx] = Float.parseFloat(v.substring(0, comma));
                            p.waypointV[idx] = Float.parseFloat(v.substring(comma + 1));
                        } catch (NumberFormatException ignored) {
                        }
                    }
                } else if ("slot".equals(k)) {
                    String[] parts = splitEscapedPipes(v);
                    if (parts.length >= 7) {
                        RosterSlot s = new RosterSlot();
                        s.name = unesc(parts[0]);
                        s.sideName = unesc(parts[1]);
                        s.sideIconPath = unesc(parts[2]);
                        s.colorRgb = parseHexSafe(parts[3], 0x808080);
                        s.team = parseIntSafe(parts[4], -1);
                        s.startPos = parseIntSafe(parts[5], -1);
                        s.isAi = "1".equals(parts[6]);
                        p.roster.add(s);
                    }
                }
            }
            return p;
        }

        private static int parseHexSafe(String s, int fallback) {
            try {
                return Integer.parseInt(s.trim(), 16) & 0xFFFFFF;
            } catch (Exception e) {
                return fallback;
            }
        }

        private static int parseIntSafe(String s, int fallback) {
            try {
                return Integer.parseInt(s.trim());
            } catch (Exception e) {
                return fallback;
            }
        }
    }
}
