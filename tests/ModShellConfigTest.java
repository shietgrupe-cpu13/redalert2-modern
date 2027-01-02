// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.ra2native.RA2;

import java.io.File;
import java.io.FileOutputStream;
import java.io.ByteArrayOutputStream;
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

    private static void writeBytes(File f, byte[] bytes) throws Exception {
        f.getParentFile().mkdirs();
        try (FileOutputStream out = new FileOutputStream(f)) { out.write(bytes); }
    }

    private static void writePng(File f) throws Exception {
        f.getParentFile().mkdirs();
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(PNG_SIG);
        }
    }

    private static void put16(ByteArrayOutputStream out, int value) {
        out.write(value & 0xff);
        out.write((value >>> 8) & 0xff);
    }

    private static void put32(ByteArrayOutputStream out, long value) {
        for (int i = 0; i < 4; ++i) out.write((int) (value >>> (8 * i)) & 0xff);
    }

    private static void writeMapMix(File file, String mapName) throws Exception {
        check(mapName.equalsIgnoreCase("archive_map.map"), "expected fixture filename");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        put32(out, 0);
        put16(out, 2);
        put32(out, 1);
        put32(out, 0x8218f9f4L); // signed index sorts before the positive map ID
        put32(out, 0);
        put32(out, 0);
        put32(out, 0x61526aaeL); // CRCEngine("ARCHIVE_MAP.MAP")
        put32(out, 0);
        put32(out, 1);
        out.write(1);
        file.getParentFile().mkdirs();
        try (FileOutputStream stream = new FileOutputStream(file)) { stream.write(out.toByteArray()); }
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
                            + "[Settings]\nLongGameName=Test Mod Enhanced\nMPMapsPath=INI/MPMaps.ini\n"
                            + "LongSupportURL=https://example.com/support\nChangelogURL=https://example.com/log\n");
            writeText(new File(tmp, "Resources/GlobalThemeSettings.ini"),
                    "[General]\nAltUIBackgroundColor=10,12,14\nPanelBorderColor=150,150,150\n"
                            + "WindowBorderColor=100,100,100\nUILabelColor=0,200,0\n");
            writeText(new File(tmp, "Resources/MyTheme/DTACnCNetClient.ini"),
                    "[General]\nAltUIBackgroundColor=20,24,28,255\nWindowBorderColor=255,40,40\n"
                            + "UILabelColor=255,255,240\n");
            writeText(new File(tmp, "Resources/MyTheme/MainMenu.ini"),
                    "[btnSkirmish]\nIdleTexture=MainMenu/skirmish.png\nHoverTexture=MainMenu/skirmish_c.png\n"
                            + "[btnLan]\nIdleTexture=MainMenu/lan.png\n"
                            + "[btnExtras]\nIdleTexture=MainMenu/extras.png\n"
                            + "[btnDiscord]\nURL=https://example.com/discord\n"
                            + "[btnOptions]\nText=Options\nIdleTexture=MainMenu/button.png\n");
            writePng(new File(tmp, "Resources/MyTheme/MainMenu/mainmenubg.png"));
            writePng(new File(tmp, "Resources/MyTheme/gamelobbybg.png"));
            writePng(new File(tmp, "Resources/MyTheme/optionsbg.png"));
            writePng(new File(tmp, "Resources/MyTheme/cursor.png"));
            writeText(new File(tmp, "Resources/MyTheme/MainMenuTheme.ogg"), "OGG");
            writeText(new File(tmp, "Resources/MyTheme/button.wav"), "WAV");
            writeText(new File(tmp, "Resources/MyTheme/checkbox.wav"), "WAV");
            writeText(new File(tmp, "Resources/return.wav"), "WAV");
            writePng(new File(tmp, "Resources/MyTheme/MainMenu/skirmish.png"));
            writePng(new File(tmp, "Resources/MyTheme/MainMenu/skirmish_c.png"));
            writePng(new File(tmp, "Resources/MyTheme/MainMenu/lan.png"));
            writePng(new File(tmp, "Resources/MyTheme/MainMenu/extras.png"));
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
                            + "[Maps/Alpha.map]\nDescription=Alpha Arena\nMaxPlayers=4\nAuthor=Tester\nGameModes=Standard,Meatgrinder\n"
                            + "Size=0,0,92,94\nLocalSize=2,4,88,88\nWaypoint0=117052\nWaypoint1=129064\n");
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
            check(cfg.cursorPng != null, "cursor.png resolved");
            check(cfg.menuMusic != null, "menuMusic resolved");
            check(cfg.sfxButton != null && cfg.sfxCheckbox != null && cfg.sfxReturn != null, "UI SFX resolved");
            check(cfg.skirmishIdle != null && cfg.backIdle != null, "self-labeled buttons resolved");
            check(cfg.lanIdle != null && cfg.extrasIdle != null, "LAN & Extras custom buttons resolved");
            check(cfg.modLinks.size() == 3, "mod links parsed from MainMenu.ini and ClientDefinitions.ini: " + cfg.modLinks.size());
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
            check(cfg.maps.get(0).waypointCount == 2
                    && !Float.isNaN(cfg.maps.get(0).waypointU[0])
                    && cfg.maps.get(0).waypointU[0] >= 0f && cfg.maps.get(0).waypointU[0] <= 1f,
                    "waypoints projected onto preview");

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

            // Map lists with nonstandard names and archived maps, as shipped by
            // several CnCNet mods, must use the same entries as the engine.
            File tmpMapsArchive = Files.createTempDirectory("modshellmapsarchive").toFile();
            try {
                writeText(new File(tmpMapsArchive, "INI/MentalOmegaMaps.ini"),
                        "[MultiMaps]\n0=MapsMO/Standard/archive_map\n"
                                + "[MapsMO/Standard/archive_map]\nDescription=Archive Arena\nMaxPlayers=4\n");
                writeMapMix(new File(tmpMapsArchive, "mapsmo03.mix"), "archive_map.map");
                check(ModShellConfig.hasShellData(tmpMapsArchive), "alternate MultiMaps INI enables the shell");
                ModShellConfig archiveCfg = ModShellConfig.load(tmpMapsArchive, "ArchiveMod");
                check(archiveCfg.maps.size() == 1
                                && archiveCfg.maps.get(0).filePath.equals("MapsMO/Standard/archive_map.map")
                                && archiveCfg.maps.get(0).name.equals("Archive Arena")
                                && archiveCfg.maps.get(0).maxPlayers == 4,
                        "maps listed only in a maps MIX are kept in the shell list");
                writeText(new File(tmpMapsArchive, "INI/MentalOmegaMaps.ini"),
                        "[MultiMaps]\n0=MapsMO/Standard/archive_map\n1=MapsMO/Standard/not_in_archive\n"
                                + "[MapsMO/Standard/archive_map]\nDescription=Archive Arena\nMaxPlayers=4\n");
                archiveCfg = ModShellConfig.load(tmpMapsArchive, "ArchiveMod");
                check(archiveCfg.maps.size() == 1,
                        "archive fallback requires the listed map's CRC in a valid MIX, not merely a maps*.mix file");
                writeText(new File(tmpMapsArchive, "mapsmo03.mix"), "not a MIX archive");
                archiveCfg = ModShellConfig.load(tmpMapsArchive, "ArchiveMod");
                check(archiveCfg.maps.isEmpty(), "invalid map archive does not make missing maps appear");
            } finally {
                deleteRec(tmpMapsArchive);
            }

            ModShellConfig.LaunchRequest req = new ModShellConfig.LaunchRequest();
            req.mapPath = "Maps/Alpha.map";
            req.playerSide = 11;
            req.playerColor = 13;
            req.playerColorName = "Azure";
            req.mpColorCount = 15;
            req.credits = 15000;
            req.aiDiff[1] = 2;
            req.aiColor[1] = 7;
            req.aiColorName[1] = "Crimson";
            String ini = ModShellConfig.formatLaunchIni(req);
            check(ini.contains("map=Maps/Alpha.map\n"), "launch ini has map");
            check(ini.contains("player_side=11\n"), "launch ini has player_side");
            check(ini.contains("player_color_name=Azure\n"), "launch ini has player_color_name");
            check(ini.contains("mp_color_count=15\n"), "launch ini has mp_color_count");
            check(ini.contains("credits=15000\n"), "launch ini has credits");
            check(ini.contains("ai1_diff=2\n"), "launch ini has ai1_diff");
            check(ini.contains("ai1_color_name=Crimson\n"), "launch ini has ai1_color_name");

            // Test BattleFSFileName campaign parsing and DTACnCNetClient.ini MainMenuTheme resolution
            File tmp3 = Files.createTempDirectory("modshelltest3").toFile();
            try {
                writeText(new File(tmp3, "Resources/ClientDefinitions.ini"),
                        "[Themes]\n0=CampMod,T/\n[Settings]\nBattleFSFileName=SPMaps.ini\n");
                writeText(new File(tmp3, "Resources/T/DTACnCNetClient.ini"),
                        "[General]\nMainMenuTheme=T/CustomTheme\n");
                writeText(new File(tmp3, "Resources/T/CustomTheme.ogg"), new String(new byte[2048], StandardCharsets.ISO_8859_1));
                writeText(new File(tmp3, "INI/SPMaps.ini"),
                        "[HDR]\nDescription=--- Act One ---\n"
                                + "[SEP]\nDescription=------\n"
                                + "[M1]\nScenario=M1.MAP\nSide=0\nSideName=Allies\nDescription=Mission 1\nLongDescription=Line A@Line B\nBuildOffAlly=no\n"
                                + "[M2]\nScenario=M2.MAP\nEnabled=false\nDescription=Disabled Mission\n"
                                + "[Battles]\n0=HDR\n1=SEP\n2=M1\n3=M2\n");
                ModShellConfig cfg3 = ModShellConfig.load(tmp3, "CampMod");
                check(cfg3.menuMusic != null && cfg3.menuMusic.getName().equals("CustomTheme.ogg"),
                        "MainMenuTheme resolved playable .ogg");
                check(cfg3.campaigns.size() == 2
                        && cfg3.campaigns.get(0).isHeader
                        && !cfg3.campaigns.get(1).isHeader
                        && cfg3.campaigns.get(1).scenario.equals("M1.MAP")
                        && cfg3.campaigns.get(1).description.equals("Line A\nLine B")
                        && !cfg3.campaigns.get(1).buildOffAlly,
                        "Campaign entries parsed cleanly: " + cfg3.campaigns.size());
                ModShellConfig.CampaignLaunchRequest creq = new ModShellConfig.CampaignLaunchRequest();
                creq.scenario = "M1.MAP";
                creq.difficulty = 2;
                creq.gameSpeed = 0;
                creq.buildOffAlly = cfg3.campaigns.get(1).buildOffAlly;
                String cini = ModShellConfig.formatCampaignLaunchIni(creq);
                check(cini.contains("scenario=M1.MAP\n")
                        && cini.contains("difficulty=2\n")
                        && cini.contains("game_speed=0\n")
                        && cini.contains("build_off_ally=0\n"),
                        "formatCampaignLaunchIni mismatch: " + cini);
                ModShellConfig.CampaignLaunchRequest creqClamp = new ModShellConfig.CampaignLaunchRequest();
                creqClamp.scenario = "M2.MAP\nBAD";
                creqClamp.difficulty = 9;
                creqClamp.gameSpeed = -3;
                creqClamp.buildOffAlly = true;
                String ciniClamp = ModShellConfig.formatCampaignLaunchIni(creqClamp);
                check(ciniClamp.contains("scenario=M2.MAP BAD\n")
                        && ciniClamp.contains("difficulty=2\n")
                        && ciniClamp.contains("game_speed=0\n")
                        && ciniClamp.contains("build_off_ally=1\n")
                        && !ciniClamp.contains("\nBAD"),
                        "formatCampaignLaunchIni clamp/sanitize mismatch: " + ciniClamp);
            } finally {
                deleteRec(tmp3);
            }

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

            // Test adapted menu button conventions (no IdleTexture in MainMenu.ini, MO336 style)
            File tmp4 = Files.createTempDirectory("modshelltest4").toFile();
            try {
                writeText(new File(tmp4, "Resources/ClientDefinitions.ini"), "[Themes]\n0=ConvMod,\n");
                writeText(new File(tmp4, "Resources/MainMenu.ini"),
                        "[btnNewCampaign]\nSize=145,42\nLocation=885,283\n"
                                + "[btnSkirmish]\nSize=145,42\nLocation=885,325\n"
                                + "[btnCnCNet]\nSize=145,42\nLocation=885,367\n"
                                + "[btnLan]\nSize=145,42\nLocation=885,409\n"
                                + "[btnLoadGame]\nSize=145,42\nLocation=885,451\n"
                                + "[btnOptions]\nSize=145,42\nLocation=885,493\n"
                                + "[btnExit]\nSize=145,42\nLocation=885,619\n"
                                + "[ExtraControls]\n0=menu_dc:XNALinkButton\n"
                                + "[menu_dc]\nSize=21,21\nIdleTexture=menu_dc.png\nURL=https://example.com/dc\n");
                writePng(new File(tmp4, "Resources/MainMenu/campaign.png"));
                writePng(new File(tmp4, "Resources/MainMenu/skirmish.png"));
                writePng(new File(tmp4, "Resources/MainMenu/cncnet.png"));
                writePng(new File(tmp4, "Resources/MainMenu/lan.png"));
                writePng(new File(tmp4, "Resources/MainMenu/loadmission.png"));
                writePng(new File(tmp4, "Resources/MainMenu/options.png"));
                writePng(new File(tmp4, "Resources/MainMenu/exitgame.png"));
                writePng(new File(tmp4, "Resources/menu_dc.png"));
                ModShellConfig cfg4 = ModShellConfig.load(tmp4, "ConvMod");
                check(cfg4.menuButtons.size() >= 7, "adapted menu buttons resolved: " + cfg4.menuButtons.size());
                check("campaign".equals(cfg4.menuButtons.get(0).actionId)
                        && cfg4.menuButtons.get(0).idlePng != null,
                        "convention campaign button ordered first with PNG");
                check(cfg4.extraMenuButtons.size() == 1
                        && cfg4.extraMenuButtons.get(0).iconIsCompact(),
                        "ExtraControls social icon button parsed");
            } finally {
                deleteRec(tmp4);
            }

            // Test MixWaveDecoder CRC32 MIX ID & synthetic IMA-ADPCM block decode
            check(MixWaveDecoder.mixIdTs("OptionX.wav") == 0xab9d1eba,
                    "mixIdTs OptionX.wav mismatch: 0x" + Integer.toHexString(MixWaveDecoder.mixIdTs("OptionX.wav")));
            check(MixWaveDecoder.mixIdTs("Defend.wav") == 0xabbc4614,
                    "mixIdTs Defend.wav mismatch: 0x" + Integer.toHexString(MixWaveDecoder.mixIdTs("Defend.wav")));
            byte[] adpcm = new byte[16]; // stereo: 8-byte header + 8-byte nibble chunk (8 samples/ch)
            adpcm[0] = 0x10; adpcm[1] = 0x00; adpcm[2] = 5;
            adpcm[4] = (byte) 0xE0; adpcm[5] = (byte) 0xFF; adpcm[6] = 3;
            short[] pcm = new short[32];
            int decoded = MixWaveDecoder.decodeImaAdpcmBlock(adpcm, adpcm.length, 2, pcm);
            check(decoded == 18 && pcm[0] == 0x0010 && pcm[1] == (short) 0xFFE0,
                    "IMA-ADPCM stereo block decode mismatch: " + decoded);

            // Test LanLobbyProtocol round-trip encode/decode with special characters
            LanLobbyProtocol.DiscoveredRoom dr = new LanLobbyProtocol.DiscoveredRoom(
                    "r1", "A|B\\C Room", "Cmdr|1", "192.168.1.4", 26398,
                    "Mod;Test", "Map|1", 2, 6, 3, 1000L);
            LanLobbyProtocol.DiscoveredRoom dr2 = LanLobbyProtocol.decodeBeacon(
                    LanLobbyProtocol.encodeBeacon(dr), "10.0.0.1", 2000L);
            check(dr2 != null && dr2.roomName.equals("A|B\\C Room") && dr2.hostName.equals("Cmdr|1")
                    && dr2.modName.equals("Mod;Test") && dr2.gameSpeed == 3 && dr2.maxPlayers == 6,
                    "BEACON round-trip failed");

            LanLobbyProtocol.RoomSettings rs = new LanLobbyProtocol.RoomSettings();
            rs.roomName = "Test Room";
            rs.mapKey = "Maps/Alpha.map";
            rs.mapName = "Alpha Arena";
            rs.maxPlayers = 4;
            rs.gameSpeed = 2;
            rs.creditsIdx = 4;
            rs.crates = true;
            LanLobbyProtocol.RoomSlot[] slots = new LanLobbyProtocol.RoomSlot[8];
            for (int i = 0; i < 8; ++i) slots[i] = new LanLobbyProtocol.RoomSlot(i, LanLobbyProtocol.SLOT_CLOSED);
            slots[0].type = LanLobbyProtocol.SLOT_HOST;
            slots[0].name = "Host,One|A";
            slots[0].ip = "192.168.1.4";
            slots[0].ready = true;
            slots[1].type = LanLobbyProtocol.SLOT_AI;
            slots[1].aiDiff = 3;
            LanLobbyProtocol.RoomSettings rsOut = new LanLobbyProtocol.RoomSettings();
            LanLobbyProtocol.RoomSlot[] slotsOut = new LanLobbyProtocol.RoomSlot[8];
            check(LanLobbyProtocol.decodeState(LanLobbyProtocol.encodeState(rs, slots), rsOut, slotsOut),
                    "STATE decode failed");
            check(rsOut.gameSpeed == 2 && rsOut.crates && rsOut.creditsIdx == 4
                    && slotsOut[0].name.equals("Host,One|A") && slotsOut[0].ready
                    && slotsOut[1].type == LanLobbyProtocol.SLOT_AI && slotsOut[1].aiDiff == 3,
                    "STATE round-trip values mismatch");

            LanLobbyProtocol.LaunchPayload lp = new LanLobbyProtocol.LaunchPayload(
                    2, LanLobbyProtocol.joinPeerIps(java.util.Arrays.asList("192.168.1.4", "192.168.1.9", "192.168.1.4")),
                    LanLobbyProtocol.formatLanOptionsCsv(15000, 2, true, false, true, false, true, true),
                    "chkMultiEng=true");
            LanLobbyProtocol.LaunchPayload lp2 = LanLobbyProtocol.decodeLaunch(LanLobbyProtocol.encodeLaunch(lp));
            check(lp2 != null && lp2.gameSpeed == 2
                    && lp2.peerIpsCsv.equals("192.168.1.4,192.168.1.9")
                    && lp2.optionsCsv.contains("credits=15000") && lp2.optionsCsv.contains("sw=0")
                    && lp2.modOptionsEnv.equals("chkMultiEng=true"),
                    "LAUNCH round-trip failed");

            // Test desync prevention: contentHash, modOptionsEnv, HASH|, and computeContentChecksum
            String chk1 = ModShellConfig.computeContentChecksum(tmp, cfg.maps.get(0));
            String chk2 = ModShellConfig.computeContentChecksum(tmp, cfg.maps.get(0));
            String chkSaltA = ModShellConfig.computeContentChecksum(tmp, cfg.maps.get(0), "phobos=1,ares=1");
            String chkSaltB = ModShellConfig.computeContentChecksum(tmp, cfg.maps.get(0), "phobos=0,ares=1");
            check(chk1.length() == 64 && chk1.equals(chk2), "computeContentChecksum deterministic SHA-256: " + chk1);
            check(!chkSaltA.equals(chkSaltB), "computeContentChecksum extraSalt changes hash");
            check(ModShellConfig.isSameMapKey("BattlebaseHexis", "battlebasehexis"),
                    "map key check is case-insensitive");
            check(!ModShellConfig.isSameMapKey("old-map", "new-map"), "map key check rejects stale result");
            check(!ModShellConfig.isSameMapKey("old-map", ""), "map key check rejects cleared selection");
            writeText(new File(tmp, "INI/Game Options/MultiEng.ini"), "[General]\nMultiEngineer=yes\n");
            check(!chk1.equals(ModShellConfig.computeContentChecksum(tmp, cfg.maps.get(0))),
                    "checksum must include GameOptions CustomIniPath files");
            byte[] longRules = new byte[70 * 1024];
            byte[] longMap = new byte[600 * 1024];
            java.util.Arrays.fill(longRules, (byte) 'a');
            java.util.Arrays.fill(longMap, (byte) 'b');
            writeBytes(new File(tmp, "rulesmd.ini"), longRules);
            writeBytes(new File(tmp, "Maps/Alpha.map"), longMap);
            String fullFileHash = ModShellConfig.computeContentChecksum(tmp, cfg.maps.get(0));
            longRules[longRules.length - 1] = (byte) 'z';
            writeBytes(new File(tmp, "rulesmd.ini"), longRules);
            check(!fullFileHash.equals(ModShellConfig.computeContentChecksum(tmp, cfg.maps.get(0))),
                    "checksum must include rules bytes after the old 64 KiB prefix");
            longRules[longRules.length - 1] = (byte) 'a';
            writeBytes(new File(tmp, "rulesmd.ini"), longRules);
            longMap[longMap.length - 1] = (byte) 'z';
            writeBytes(new File(tmp, "Maps/Alpha.map"), longMap);
            check(!fullFileHash.equals(ModShellConfig.computeContentChecksum(tmp, cfg.maps.get(0))),
                    "checksum must include map bytes after the old 512 KiB prefix");
            byte[] mixBytes = new byte[32 * 1024];
            java.util.Arrays.fill(mixBytes, (byte) 0x31);
            writeBytes(new File(tmp, "Resources/Optional.MIX"), mixBytes);
            String mixHash = ModShellConfig.computeContentChecksum(tmp, cfg.maps.get(0));
            mixBytes[mixBytes.length - 1] = 0x32;
            writeBytes(new File(tmp, "Resources/Optional.MIX"), mixBytes);
            check(!mixHash.equals(ModShellConfig.computeContentChecksum(tmp, cfg.maps.get(0))),
                    "checksum must include complete MIX archive contents");
            rs.contentHash = chk1;
            rs.modOptionsEnv = "chkMultiEng=true";
            slots[0].contentHash = chk1;
            slots[1].contentHash = "deadbeef";
            LanLobbyProtocol.RoomSettings rsHashOut = new LanLobbyProtocol.RoomSettings();
            LanLobbyProtocol.RoomSlot[] slotsHashOut = new LanLobbyProtocol.RoomSlot[8];
            check(LanLobbyProtocol.decodeState(LanLobbyProtocol.encodeState(rs, slots), rsHashOut, slotsHashOut)
                    && rsHashOut.contentHash.equals(chk1)
                    && rsHashOut.modOptionsEnv.equals("chkMultiEng=true")
                    && slotsHashOut[0].contentHash.equals(chk1)
                    && slotsHashOut[1].contentHash.equals("deadbeef"),
                    "STATE contentHash/modOptionsEnv round-trip failed");
            check(LanLobbyProtocol.encodeHash(2, chk1).equals("HASH|2|" + chk1), "encodeHash mismatch");
            check(LanLobbyProtocol.encodeHello("Alice", "Mod", chk1).equals("HELLO|Alice|Mod|" + chk1),
                    "encodeHello with hash mismatch");

            // Test Windows backslash MPMaps.ini section names (MO336 style) + MaxPlayers waypoint cap
            File tmp5 = Files.createTempDirectory("modshelltest5").toFile();
            try {
                writeText(new File(tmp5, "INI/MPMaps.ini"),
                        "[GameModes]\n0=Standard\n"
                                + "[MultiMaps]\n0=Maps\\Sub\\Arena\n1=Maps\\Sub\\CoopOne\n"
                                + "[Maps\\Sub\\Arena]\nDescription=[2] Sub Arena\nMaxPlayers=2\nGameModes=Standard\n"
                                + "Size=0,0,92,94\nLocalSize=2,4,88,88\nWaypoint0=117052\nWaypoint1=129064\nWaypoint2=63131\n"
                                + "[Maps\\Sub\\CoopOne]\nDescription=Hidden Coop\nMaxPlayers=2\nIsCoopMission=true\n");
                writeText(new File(tmp5, "Maps/Sub/Arena.map"), "[Basic]\nName=Arena\n");
                writePng(new File(tmp5, "Maps/Sub/Arena.png"));
                writeText(new File(tmp5, "Maps/Sub/CoopOne.map"), "[Basic]\nName=CoopOne\n");
                writeText(new File(tmp5, "Maps/Custom/MyCustom.map"),
                        "[Basic]\nName=My Custom Arena\n[Map]\nSize=0,0,92,94\nLocalSize=2,4,88,88\n[Waypoints]\n0=117052\n1=129064\n2=63131\n");
                writePng(new File(tmp5, "Maps/Custom/MyCustom.png"));
                ModShellConfig cfg5 = ModShellConfig.load(tmp5, "BackslashMod");
                check(cfg5.maps.size() == 2, "expected 2 maps (1 skirmish + 1 custom, coop skipped), got " + cfg5.maps.size());
                ModShellConfig.MapEntry bm = cfg5.maps.get(0);
                check(bm.maxPlayers == 2 && bm.name.equals("[2] Sub Arena") && bm.waypointCount == 2
                        && Float.isNaN(bm.waypointU[2]),
                        "backslash section parse mismatch: maxP=" + bm.maxPlayers + " name=" + bm.name + " wp=" + bm.waypointCount);
                ModShellConfig.MapEntry cm = cfg5.maps.get(1);
                check(cm.name.equals("My Custom Arena") && cm.maxPlayers == 3 && cm.previewPng != null
                        && cm.gameModes.contains("Custom Maps") && cfg5.gameModes.contains("Custom Maps"),
                        "custom map auto-discovery mismatch: " + cm.name + " maxP=" + cm.maxPlayers + " modes=" + cm.gameModes);
            } finally {
                deleteRec(tmp5);
            }

            File catalogRoot = Files.createTempDirectory("catalog").toFile();
            try {
                writeText(new File(catalogRoot, "mod.ini"), "[Game Modes]\nMapsIni=INI/list.ini\n");
                writeText(new File(catalogRoot, "INI/list.ini"), "[GameModes]\n0=Standard\n1=Naval\n"
                        + "[MultiMaps]\n0=Maps\\A\\Twin\n1=maps/a/TWIN.YRM\n2=Maps/B/Twin.mpr\n3=Maps/Custom/Coop\n"
                        + "[Maps/A/Twin.yrm]\nDescription=West\nMinPlayers=3\nMaxPlayers=4\nGameModes=Naval\n"
                        + "[Maps\\B\\Twin]\nDescription=East\nMaxPlayers=2\n"
                        + "[Maps/Custom/Coop]\nIsCoopMission=yes\n");
                for (String path : new String[]{"A/Twin.yrm", "B/Twin.mpr", "Custom/Coop.map", "Custom/Extra.map"})
                    writeText(new File(catalogRoot, "Maps/" + path), "[Basic]\nName=Extra\n");
                ModShellConfig config = ModShellConfig.load(catalogRoot, "Fixture");
                check(config.maps.size() == 3, "duplicates, same basenames, custom coop");
                check(ModShellConfig.launchMode(config.maps.get(0), "All Maps").equals("Naval"), "filter leaked");
                check(ModShellConfig.launchMode(config.maps.get(2), "Custom Maps").isEmpty(), "synthetic mode leaked");
                File shell = new File(catalogRoot, ModShellConfig.writeCatalog(catalogRoot, config.maps, catalogRoot));
                File classic = new File(catalogRoot, ModShellConfig.classicCatalog(catalogRoot, catalogRoot));
                check(java.util.Arrays.equals(Files.readAllBytes(shell.toPath()), Files.readAllBytes(classic.toPath())),
                        "classic and shell catalogs differ");
                String rows = new String(Files.readAllBytes(shell.toPath()), StandardCharsets.UTF_8);
                check(rows.contains("3\t4\tMaps/A/Twin.yrm\tWest\n2\t2\tMaps/B/Twin.mpr\tEast\n"), "catalog fields");
            } finally {
                deleteRec(catalogRoot);
            }

            // Wave 45 (B32): LoadingScreen.ini resolution & LoadingPayload encode/decode round-trip
            File tmp6 = Files.createTempDirectory("modshelltest6").toFile();
            try {
                writeText(new File(tmp6, "Resources/ClientDefinitions.ini"),
                        "[Themes]\n0=LoadMod,ThemeA\\\n[Settings]\nLongGameName=Load Test\n");
                writeText(new File(tmp6, "Resources/LoadingScreen.ini"),
                        "[LoadingScreen]\nBackgroundTexture=custom_loading.png\n");
                writePng(new File(tmp6, "Resources/ThemeA/custom_loading.png"));
                ModShellConfig cfg6 = ModShellConfig.load(tmp6, "LoadMod");
                check(cfg6.loadingBg != null && cfg6.loadingBg.getName().equals("custom_loading.png"),
                        "LoadingScreen.ini BackgroundTexture not resolved: " + cfg6.loadingBg);

                ModShellConfig.LoadingPayload loadPayload = new ModShellConfig.LoadingPayload();
                loadPayload.mode = "skirmish";
                loadPayload.modTitle = "Test | Mod";
                loadPayload.bgColor = 0x112233;
                loadPayload.accentColor = 0x44AAFF;
                loadPayload.labelColor = 0xEFEFE0;
                loadPayload.bgImagePath = "/tmp/bg.png";
                loadPayload.logoImagePath = "/tmp/logo.png";
                loadPayload.mapName = "Arena [2]";
                loadPayload.mapAuthor = "Justin";
                loadPayload.gameMode = "Standard";
                loadPayload.maxPlayers = 4;
                loadPayload.mapPreviewPath = "/tmp/arena.png";
                loadPayload.waypointU[0] = 0.25f;
                loadPayload.waypointV[0] = 0.75f;
                loadPayload.missionBrief = "Line 1\nLine 2 | Part B";
                ModShellConfig.RosterSlot rs0 = new ModShellConfig.RosterSlot();
                rs0.name = "Host|1";
                rs0.sideName = "Allies";
                rs0.sideIconPath = "/tmp/allies.png";
                rs0.colorRgb = 0x2266FF;
                rs0.team = 0;
                rs0.startPos = 0;
                rs0.isAi = false;
                loadPayload.roster.add(rs0);
                ModShellConfig.RosterSlot rs1 = new ModShellConfig.RosterSlot();
                rs1.name = "Brutal AI";
                rs1.sideName = "Soviets";
                rs1.colorRgb = 0xFF3333;
                rs1.team = 1;
                rs1.startPos = 1;
                rs1.isAi = true;
                loadPayload.roster.add(rs1);

                ModShellConfig.LoadingPayload dec = ModShellConfig.LoadingPayload.decode(loadPayload.encode());
                check("skirmish".equals(dec.mode) && "Test | Mod".equals(dec.modTitle)
                        && dec.bgColor == 0x112233 && dec.accentColor == 0x44AAFF
                        && dec.maxPlayers == 4 && "Arena [2]".equals(dec.mapName)
                        && "Line 1\nLine 2 | Part B".equals(dec.missionBrief)
                        && !Float.isNaN(dec.waypointU[0]) && Math.abs(dec.waypointU[0] - 0.25f) < 0.002f
                        && dec.roster.size() == 2
                        && "Host|1".equals(dec.roster.get(0).name)
                        && dec.roster.get(0).colorRgb == 0x2266FF
                        && !dec.roster.get(0).isAi
                        && dec.roster.get(1).isAi && dec.roster.get(1).team == 1,
                        "LoadingPayload round-trip mismatch");
            } finally {
                deleteRec(tmp6);
            }

            File moDir = new File("D:/Games/RA2MODS/MO336");
            if (moDir.isDirectory()) {
                ModShellConfig mo = ModShellConfig.load(moDir, "MO");
                check(mo.loadingBg != null && mo.loadingBg.isFile(), "MO336 loadingBg missing");
                System.out.println("  MO336 loadingBg: " + mo.loadingBg.getName());
            }
            File roteDir = new File("D:/Games/RA2MODS/Rise of the East");
            if (roteDir.isDirectory()) {
                ModShellConfig rote = ModShellConfig.load(roteDir, "RotE");
                check(rote.loadingBg != null && rote.loadingBg.isFile(), "RotE loadingBg missing");
                System.out.println("  RotE loadingBg: " + rote.loadingBg.getName());
            }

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
