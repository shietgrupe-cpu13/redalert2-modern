// SPDX-License-Identifier: GPL-3.0-or-later
// Host regression test for the launcher's mod list (ModsCatalog.java): the same
// rules as the engine's tests/mod_catalog_test.cpp, which stays the authority.
// CI compiles it with javac and runs it; no Android APIs are touched.
package io.github.ra2native.RA2;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;

public final class ModsCatalogTest {
    private static int failures = 0;

    private static void check(boolean condition, String what) {
        if (!condition) {
            System.err.println("FAIL: " + what);
            ++failures;
        }
    }

    private static File dir(File parent, String name) throws IOException {
        File dir = new File(parent, name);
        if (!dir.mkdirs()) throw new IOException("mkdirs " + dir);
        return dir;
    }

    private static void write(File dir, String name, String text) throws IOException {
        Files.write(new File(dir, name).toPath(), text.getBytes(StandardCharsets.UTF_8));
    }

    private static ModsCatalog.Entry find(List<ModsCatalog.Entry> entries, String folder) {
        for (ModsCatalog.Entry entry : entries) if (entry.folder.equals(folder)) return entry;
        return null;
    }

    public static void main(String[] args) throws Exception {
        File root = Files.createTempDirectory("ra2-mods-test").toFile();
        File mods = dir(root, "Mods");

        // A full manifest; a lower-case section and key spelling still counts.
        write(dir(mods, "Alpha"), "mod.ini",
                "\uFEFF; a comment\n[mod]\nid=alpha-id\nNAME=Alpha Mod\nDescription=A test mod\n"
                        + "Version=1.2\nGame=yr\nRequires=phobos, base\n");
        // No mod.ini: the folder's name is all there is, and it runs in both games.
        dir(mods, "Bravo");
        // An archive zipped with its folder inside: the manifest is one level down.
        dir(dir(mods, "Charlie"), "Charlie-1.0");
        write(new File(mods, "Charlie/Charlie-1.0"), "mod.ini", "[Mod]\nName=Charlie\nGame=ra2\n");
        // A mod that needs a layer this build lacks.
        write(dir(mods, "Delta"), "mod.ini", "[Mod]\nName=Delta\nRequires=ares\n");
        // The Ares mods' own case: Requires=base only, but the folder ships ares.dll.
        write(dir(mods, "Golf"), "mod.ini", "[Mod]\nName=Golf\nRequires=base\n");
        write(new File(mods, "Golf"), "ares.dll", "");
        // No manifest at all: the engine leaves its requirements alone, so no Ares claim.
        dir(mods, "Hotel");
        write(new File(mods, "Hotel"), "ARES.DLL", "");
        // Two folders of one name (the first root wins) and a stray file.
        write(dir(mods, "Echo"), "mod.ini", "[Mod]\nName=Echo\n");
        write(root, "stray.zip", "");
        write(mods, "loose.zip", "");

        List<ModsCatalog.Entry> yuri = ModsCatalog.scan(root, null, true, true, false);
        check(yuri.size() == 7, "seven mods found, got " + yuri.size());
        check(yuri.get(0).folder.equals("Alpha"), "sorted by folder name");
        ModsCatalog.Entry alpha = find(yuri, "Alpha");
        check(alpha != null, "Alpha listed");
        if (alpha != null) {
            check(alpha.id.equals("alpha-id"), "Id read in lower case");
            check(alpha.title().equals("Alpha Mod"), "the shown name is Name=");
            check(alpha.version.equals("1.2"), "Version read");
            check(alpha.description.equals("A test mod"), "Description read");
            check(alpha.requires.equals("phobos, base"), "Requires read");
            check(alpha.runsHere, "a YR mod runs in YR");
            check(alpha.needsExtension(), "phobos needs the extension layer");
            check(alpha.missing.isEmpty(), "phobos + base are offered, missing: " + alpha.missing);
        }
        ModsCatalog.Entry bravo = find(yuri, "Bravo");
        check(bravo != null && bravo.title().equals("Bravo"), "no mod.ini: the folder's name");
        check(bravo != null && bravo.runsHere, "no Game= runs in both games");
        check(bravo != null && !bravo.needsExtension(), "no Requires= needs no layer");
        ModsCatalog.Entry charlie = find(yuri, "Charlie");
        check(charlie != null && charlie.title().equals("Charlie"), "the nested folder's manifest is read");
        check(charlie != null && !charlie.runsHere, "a Game=ra2 mod does not run in YR");
        ModsCatalog.Entry delta = find(yuri, "Delta");
        check(delta != null && delta.missing.size() == 1 && delta.missing.get(0).equals("ares"),
                "Ares is missing from this build");
        check(delta != null && delta.needsExtension(), "Ares needs the extension layer");
        check(delta != null && !delta.missing.isEmpty(), "an unavailable mod is marked");
        ModsCatalog.Entry golf = find(yuri, "Golf");
        check(golf != null && golf.missing.size() == 1 && golf.missing.get(0).equals("ares"),
                "a mod shipping ares.dll is marked as needing Ares");
        ModsCatalog.Entry hotel = find(yuri, "Hotel");
        check(hotel != null && hotel.missing.isEmpty(), "no manifest: the engine leaves the requirements alone");

        List<ModsCatalog.Entry> ra2 = ModsCatalog.scan(root, null, false, true, false);
        ModsCatalog.Entry charlieRa2 = find(ra2, "Charlie");
        check(charlieRa2 != null && charlieRa2.runsHere, "a Game=ra2 mod runs in RA2");
        ModsCatalog.Entry alphaRa2 = find(ra2, "Alpha");
        check(alphaRa2 != null && !alphaRa2.runsHere, "a Game=yr mod does not run in RA2");

        // The game folder is a second root; the settings folder's folder of a name wins.
        File gameRoot = Files.createTempDirectory("ra2-game").toFile();
        File gameMods = dir(gameRoot, "Mods");
        write(dir(gameMods, "Echo"), "mod.ini", "[Mod]\nName=GameFolderEcho\n");
        write(dir(gameMods, "Foxtrot"), "mod.ini", "[Mod]\nName=Foxtrot\nGame=both\n");
        List<ModsCatalog.Entry> both = ModsCatalog.scan(root, gameRoot, true, true, false);
        check(find(both, "Foxtrot") != null, "the game folder's mods are listed");
        ModsCatalog.Entry echo = find(both, "Echo");
        check(echo != null && echo.title().equals("Echo"), "the settings folder's spelling wins");
        check(both.size() == 8, "eight mods across both roots, got " + both.size());
        ModsCatalog.Entry foxtrot = find(both, "Foxtrot");
        check(foxtrot != null && foxtrot.runsHere, "Game=both runs in either game");

        check(ModsCatalog.pendingZips(root, gameRoot) == 1, "one .zip waits in the settings Mods folder");

        // The requirement names the engine knows; any other name is missing. The
        // launcher's switches decide which of the two layers is provided.
        check(ModsCatalog.offered("base", false, false), "base is the game itself");
        check(ModsCatalog.offered("Phobos", true, false), "phobos is offered when the switch is on, matched in any case");
        check(!ModsCatalog.offered("phobos", false, false), "phobos switched off is not provided");
        check(ModsCatalog.offered("ares", false, true), "ares is offered when its switch is on");
        check(!ModsCatalog.offered("ares", true, false), "ares switched off is not provided");
        check(!ModsCatalog.offered("something", true, true), "an unknown requirement is missing");

        // A layer switched off turns a mod that needs it into an unavailable one; with
        // Ares on, the mods that need Ares (including those shipping ares.dll) can run.
        List<ModsCatalog.Entry> noPhobos = ModsCatalog.scan(root, null, true, false, false);
        ModsCatalog.Entry alphaOff = find(noPhobos, "Alpha");
        check(alphaOff != null && alphaOff.missing.size() == 1 && alphaOff.missing.get(0).equals("phobos"),
                "a Phobos mod is unavailable while the layer is off");
        List<ModsCatalog.Entry> allLayers = ModsCatalog.scan(root, null, true, true, true);
        check(find(allLayers, "Delta").missing.isEmpty(), "an Ares mod runs with the Ares layer on");
        check(find(allLayers, "Golf").missing.isEmpty(), "an ares.dll mod runs with the Ares layer on");

        // A manifest with no [Mod] section changes nothing.
        ModsCatalog.Entry empty = new ModsCatalog.Entry("Empty");
        ModsCatalog.parse("[Rules]\nName=Not this one\n", empty);
        check(empty.name.isEmpty(), "keys outside [Mod] are ignored");

        if (failures == 0) System.out.println("mods catalog (java): all checks passed");
        else {
            System.err.println(failures + " check(s) failed");
            System.exit(1);
        }
    }
}

