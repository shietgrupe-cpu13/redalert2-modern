// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.ra2native.RA2;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.Map;

/** Pure JVM host test for ModShellConfig (run in Android CI alongside ModsCatalogTest). */
public final class ModShellConfigTest {
    private static final byte[] PNG_SIG = new byte[]{
            (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0
    };

    private static void writeText(File f, String s) throws Exception {
        f.getParentFile().mkdirs();
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(s.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static void writePng(File f) throws Exception {
        f.getParentFile().mkdirs();
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(PNG_SIG);
        }
    }

    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    public static void main(String[] args) throws Exception {
        File tmp = Files.createTempDirectory("modshelltest").toFile();
        try {
            check(!ModShellConfig.hasShellData(tmp), "empty dir has no shell data");

            writeText(new File(tmp, "Resources/ClientDefinitions.ini"),
                    "[Themes]\n0=TestMod,MyTheme\\\n"
                            + "[Settings]\nLongGameName=Test Mod Enhanced\nMPMapsPath=INI/MPMaps.ini\n");
            writeText(new File(tmp, "Resources/GlobalThemeSettings.ini"),
                    "[General]\nAltUIBackgroundColor=10,12,14\nPanelBorderColor=150,150,150\n"
                            + "WindowBorderColor=100,100,100\nUILabelColor=0,200,0\n");
            writeText(new File(tmp, "Resources/MyTheme/DTACnCNetClient.ini"),
                    "[General]\nAltUIBackgroundColor=20,24,28,255\nWindowBorderColor=255,40,40\n"
                            + "UILabelColor=255,255,240\n");
            writeText(new File(tmp, "Resources/MyTheme/MainMenu.ini"),
                    "[btnSkirmish]\nIdleTexture=MainMenu/skirmish.png\nHoverTexture=MainMenu/skirmish_c.png\n"
                            + "[btnOptions]\nText=Options\nIdleTexture=MainMenu/button.png\n");
            writePng(new File(tmp, "Resources/MyTheme/MainMenu/mainmenubg.png"));
            writePng(new File(tmp, "Resources/MyTheme/gamelobbybg.png"));
            writePng(new File(tmp, "Resources/MyTheme/optionsbg.png"));
            writeText(new File(tmp, "Resources/MyTheme/MainMenuTheme.ogg"), "OGG");
            writeText(new File(tmp, "Resources/MyTheme/button.wav"), "WAV");
            writeText(new File(tmp, "Resources/MyTheme/checkbox.wav"), "WAV");
            writeText(new File(tmp, "Resources/return.wav"), "WAV");
            writePng(new File(tmp, "Resources/MyTheme/MainMenu/skirmish.png"));
            writePng(new File(tmp, "Resources/MyTheme/MainMenu/skirmish_c.png"));
            writePng(new File(tmp, "Resources/MyTheme/MainMenu/button.png"));
            writePng(new File(tmp, "Resources/MyTheme/MainMenu/back.png"));
            writePng(new File(tmp, "Resources/MyTheme/alphaicon.png"));
            writePng(new File(tmp, "Resources/gammaicon.png"));
            writePng(new File(tmp, "Resources/MyTheme/randomicon.png"));

            writeText(new File(tmp, "Resources/GameOptions.ini"),
                    "[General]\nSides=Alpha,Beta,Gamma\nInternalSideIndices=0,3,11\n"
                            + "[MPColors]\nCrimson=255,0,0,7\nAzure=0,128,255,13\n"
                            + "[SkirmishLobby]\nCheckBoxes=chkShortGame,chkMultiEng\n"
                            + "DropDowns=cmbCredits,cmbTechMode\n"
                            + "[chkMultiEng]\nText=Multi Engineer\nChecked=yes\nCustomIniPath=INI/Game Options/MultiEng.ini\n"
                            + "[cmbTechMode]\nDataWriteMode=MapCode\nToolTip=Tech Mode\nItems=Default.ini,High.ini\nDefaultIndex=1\n");

            writeText(new File(tmp, "INI/MPMaps.ini"),
                    "[GameModes]\n0=Standard\n1=Meatgrinder\n2=Co-Op Campaign\n"
                            + "[MultiMaps]\n0=Maps/Alpha.map\n1=Maps/Missing.map\n"
                            + "[Maps/Alpha.map]\nDescription=Alpha Arena\nMaxPlayers=4\nAuthor=Tester\nGameModes=Standard,Meatgrinder\n");
            writeText(new File(tmp, "Maps/Alpha.map"), "[Basic]\nName=Alpha\n");
            writePng(new File(tmp, "Maps/Alpha.png"));

            check(ModShellConfig.hasShellData(tmp), "mod with ClientDefinitions has shell data");
            ModShellConfig cfg = ModShellConfig.load(tmp, "Fallback");
            check(cfg.title.equals("Test Mod Enhanced"), "LongGameName parsed");
            check(cfg.bgColor == 0x14181C, "RGBA AltUIBackgroundColor parsed");
            check(cfg.panelBorderColor == 0x969696, "Global PanelBorderColor inherited");
            check(cfg.windowBorderColor == 0xFF2828, "Theme WindowBorderColor overridden");
            check(cfg.labelColor == 0xFFFFF0, "Theme UILabelColor overridden");
            check(cfg.mainMenuBg != null && cfg.lobbyBg != null, "backgrounds resolved");
            check(cfg.optionsBg != null, "optionsbg resolved");
            check(cfg.menuMusic != null, "menuMusic resolved");
            check(cfg.sfxButton != null && cfg.sfxCheckbox != null && cfg.sfxReturn != null, "UI SFX resolved");
            check(cfg.skirmishIdle != null && cfg.backIdle != null, "self-labeled buttons resolved");
            check(cfg.optionsIdle == null, "blank frame with Text= rejected as self-labeled");
            check(cfg.buttonFrameIdle != null, "blank frame resolved separately");
            check(cfg.sides.size() == 3 && cfg.sides.get(2).internalIndex == 11, "sides + internal indices parsed");
            check(cfg.randomSideIcon != null, "randomicon.png resolved");
            check(cfg.sides.get(0).iconPng != null, "theme side icon resolved");
            check(cfg.sides.get(1).iconPng == null, "missing side icon is null");
            check(cfg.sides.get(2).iconPng != null, "shared Resources side icon resolved");
            check(cfg.colors.size() == 2 && cfg.colors.get(1).gameIndex == 13, "colors parsed");
            check(cfg.checkOptions.size() == 1 && cfg.checkOptions.get(0).id.equals("chkMultiEng"), "dynamic check filtered");
            check(cfg.dropDownOptions.size() == 1 && cfg.dropDownOptions.get(0).defaultIndex == 1, "dynamic dropdown parsed");
            check(cfg.gameModes.size() == 3 && cfg.gameModes.get(0).equals("All Maps")
                    && cfg.gameModes.contains("Standard") && cfg.gameModes.contains("Meatgrinder"),
                    "All Maps + non-coop modes collected");
            check(cfg.maps.size() == 1 && cfg.maps.get(0).maxPlayers == 4 && cfg.maps.get(0).previewPng != null, "maps + preview parsed");

            // Test mod with NO [GameModes] section (e.g. Rise of the East style)
            File tmp2 = Files.createTempDirectory("modshelltest2").toFile();
            try {
                writeText(new File(tmp2, "INI/MPMaps.ini"),
                        "[MultiMaps]\n0=Maps/Test/battle_arena\n"
                                + "[Maps/Test/battle_arena]\nDescription=Battle Arena\nMaxPlayers=2\nGameModes=Battle,Competitive\n");
                writeText(new File(tmp2, "maps/test/battle_arena.map"), "[Basic]\nName=Battle Arena\n");
                ModShellConfig cfg2 = ModShellConfig.load(tmp2, "NoModesMod");
                check(cfg2.maps.size() == 1, "extensionless case-insensitive map resolved");
                check(cfg2.gameModes.size() == 3
                        && cfg2.gameModes.get(0).equals("All Maps")
                        && cfg2.gameModes.contains("Battle")
                        && cfg2.gameModes.contains("Competitive"),
                        "modes synthesized from maps when [GameModes] missing: " + cfg2.gameModes);
            } finally {
                deleteRec(tmp2);
            }

            ModShellConfig.LaunchRequest req = new ModShellConfig.LaunchRequest();
            req.mapPath = "Maps/Alpha.map";
            req.playerSide = 11;
            req.credits = 15000;
            req.aiDiff[1] = 2;
            String ini = ModShellConfig.formatLaunchIni(req);
            check(ini.contains("map=Maps/Alpha.map\n"), "launch ini has map");
            check(ini.contains("player_side=11\n"), "launch ini has player_side");
            check(ini.contains("credits=15000\n"), "launch ini has credits");
            check(ini.contains("ai1_diff=2\n"), "launch ini has ai1_diff");

            Map<String, String> opts = new LinkedHashMap<>();
            opts.put("chkMultiEng", "true");
            opts.put("cmbTechMode", "1");
            check(ModShellConfig.formatGameOptionsEnv(opts).equals("chkMultiEng=true,cmbTechMode=1"), "env formatted");

            // Test patchIniSection updates existing keys, adds missing keys/sections, preserves others
            File iniFile = new File(tmp, "RA2MD.ini");
            writeText(iniFile, "[Video]\nScreenWidth=1280\n[Sound]\nScoreVolume=0.50\n");
            Map<String, Map<String, String>> patch = new LinkedHashMap<>();
            Map<String, String> snd = new LinkedHashMap<>();
            snd.put("ScoreVolume", "0.80");
            snd.put("SoundVolume", "0.70");
            patch.put("Sound", snd);
            Map<String, String> opt = new LinkedHashMap<>();
            opt.put("ScrollRate", "4");
            patch.put("Options", opt);
            check(ModShellConfig.patchIniSection(iniFile, patch), "patchIniSection succeeded");
            ModShellConfig.IniDoc patched = ModShellConfig.readIni(iniFile);
            check(patched.get("Video", "ScreenWidth", "").equals("1280"), "unrelated section preserved");
            check(patched.get("Sound", "ScoreVolume", "").equals("0.80"), "existing key updated");
            check(patched.get("Sound", "SoundVolume", "").equals("0.70"), "missing key added");
            check(patched.get("Options", "ScrollRate", "").equals("4"), "missing section added");

            System.out.println("ModShellConfigTest: all checks passed");
        } finally {
            deleteRec(tmp);
        }
    }

    private static void deleteRec(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) {
            for (File k : kids) deleteRec(k);
        }
        f.delete();
    }
}
