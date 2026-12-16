// SPDX-License-Identifier: GPL-3.0-or-later
// The mods the launcher offers (PLAN2.md section 6): what a Mods/<name> folder says
// about itself, which game it runs in, and whether this build provides what its
// Requires= lists.
//
// This is a small mirror of platform/sdl/mod_catalog.hpp, which stays the engine's
// authority: the game re-reads the same mod.ini at start and refuses a mod whose
// requirements the build lacks (main.cpp), so a mistake here can only hide or
// mislabel a row - it can never make an unsupported mod run.
package io.github.ra2native.RA2;

import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

final class ModsCatalog {

    // The extension layers this build can offer. Phobos is the native extension layer
    // compiled into the game; Ares exists only in the ares-phobos CI lane, which builds a
    // library and no APK yet - an APK from that lane sets BUILD_ARES and ships an APK of
    // its own. The launcher's switches decide whether an offered layer is on.
    static final boolean BUILD_PHOBOS = true;
    static final boolean BUILD_ARES = false;

    /** One Mods/<folder>. */
    static final class Entry {
        /** The folder's name: the value the settings store (the engine matches folders). */
        final String folder;
        // The [Mod] fields, empty when the mod.ini is absent or does not give them.
        String id = "";
        String name = "";
        String description = "";
        String version = "";
        String game = "";
        String requires = "";
        /** The requirement names this build does not provide (empty: it can run). */
        final List<String> missing = new ArrayList<>();
        /** Whether the mod's Game= allows the game the list was asked about. */
        boolean runsHere = true;
        /** Whether Requires= names an extension layer, which is then switched on at start. */
        boolean needsLayer;

        Entry(String folder) { this.folder = folder; }

        /** The name shown: the mod.ini's Name=, else its Id=, else the folder's. */
        String title() { return !name.isEmpty() ? name : (!id.isEmpty() ? id : folder); }

        /** Whether the start of this mod needs the extension layer on (phobos/ares). */
        boolean needsExtension() { return needsLayer; }
    }

    private ModsCatalog() {}

    /**
     * Scans the Mods folder of the app's settings folder and of the game folder (the
     * engine's order: the first folder of a name wins), sorted by folder name.
     * `yuri` is the game the list is for; `phobos`/`ares` are the layers the launcher's
     * switches left on - a requirement they name counts as provided only when on.
     */
    static List<Entry> scan(File settingsDir, File gameDir, boolean yuri, boolean phobos, boolean ares) {
        List<Entry> out = new ArrayList<>();
        for (File root : new File[]{settingsDir, gameDir}) {
            if (root == null) continue;
            File mods = childNamed(root, "Mods");
            if (mods == null) continue;
            File[] children = mods.listFiles();
            if (children == null) continue;
            for (File child : children) {
                if (!child.isDirectory() || child.getName().startsWith(".")) continue;
                boolean listed = false;
                for (Entry e : out) listed = listed || e.folder.equalsIgnoreCase(child.getName());
                if (listed) continue;
                Entry entry = read(child, phobos, ares);
                entry.runsHere = runsIn(entry.game, yuri);
                out.add(entry);
            }
        }
        Collections.sort(out, (a, b) -> a.folder.compareToIgnoreCase(b.folder));
        return out;
    }

    /** How many .zip archives wait in the Mods folders: the game unpacks them at start. */
    static int pendingZips(File settingsDir, File gameDir) {
        int count = 0;
        for (File root : new File[]{settingsDir, gameDir}) {
            if (root == null) continue;
            File mods = childNamed(root, "Mods");
            File[] children = mods == null ? null : mods.listFiles();
            if (children == null) continue;
            for (File child : children)
                if (child.isFile() && child.getName().toLowerCase(Locale.ROOT).endsWith(".zip")) ++count;
        }
        return count;
    }

    /** Finds a child folder of `parent` by name in any case (Ares mods and the engine both use "Mods"). */
    static File childNamed(File parent, String name) {
        File[] children = parent == null ? null : parent.listFiles();
        if (children == null) return null;
        for (File child : children) if (child.getName().equalsIgnoreCase(name)) return child;
        return null;
    }

    private static Entry read(File folder, boolean phobos, boolean ares) {
        Entry entry = new Entry(folder.getName());
        File root = realRoot(folder);
        File ini = childNamed(root, "mod.ini");
        boolean manifest = ini != null && ini.isFile() && parse(readText(ini), entry);
        // A mod that ships Ares's DLL (the Ares mods' mod.ini only says Requires=base)
        // really needs Ares: name it, so it is never applied silently without it -
        // mod_import.cpp's mod_info does the same when the engine reads the manifest.
        if (manifest && containsAnyCase(root, "ares.dll") && !names(entry.requires, "ares"))
            entry.requires += (entry.requires.isEmpty() ? "" : ", ") + "ares";
        entry.needsLayer = names(entry.requires, "phobos") || names(entry.requires, "ares");
        for (String name : requirementNames(entry.requires)) if (!offered(name, phobos, ares)) entry.missing.add(name);
        return entry;
    }

    /** Whether the folder holds an entry of this name in any case (a file or a folder). */
    private static boolean containsAnyCase(File folder, String name) {
        File[] children = folder == null ? null : folder.listFiles();
        if (children == null) return false;
        for (File child : children) if (child.getName().equalsIgnoreCase(name)) return true;
        return false;
    }

    /**
     * The real root of an unpacked mod: the folder itself, or the single folder it
     * holds (an archive zipped with its folder inside), up to three levels - the
     * engine's mod_root_of.
     */
    private static File realRoot(File folder) {
        File root = folder;
        for (int depth = 0; depth < 3; ++depth) {
            File[] children = root.listFiles();
            if (children == null || children.length != 1 || !children[0].isDirectory()) break;
            root = children[0];
        }
        return root;
    }

    /**
     * Reads [Mod] of a mod.ini's text into `entry`: Id, Name, Description, Version,
     * Game, Requires. The same rules as mod_catalog.hpp's parse_manifest: UTF-8 BOM
     * skipped, ';' and '#' lines ignored, keys matched in any case, values trimmed.
     * Returns whether any [Mod] key was found (without a manifest the engine leaves
     * the mod's requirements alone).
     */
    static boolean parse(String text, Entry entry) {
        boolean inMod = false, found = false;
        if (!text.isEmpty() && text.charAt(0) == '\uFEFF') text = text.substring(1);
        for (String raw : text.split("\n")) {
            String line = raw.trim();
            if (line.isEmpty() || line.charAt(0) == ';' || line.charAt(0) == '#') continue;
            if (line.charAt(0) == '[') {
                inMod = line.equalsIgnoreCase("[Mod]");
                continue;
            }
            int equals = line.indexOf('=');
            if (!inMod || equals < 0) continue;
            String key = line.substring(0, equals).trim();
            String value = line.substring(equals + 1).trim();
            if (value.isEmpty()) continue;
            if (key.equalsIgnoreCase("Id")) { entry.id = value; found = true; }
            else if (key.equalsIgnoreCase("Name")) { entry.name = value; found = true; }
            else if (key.equalsIgnoreCase("Description")) { entry.description = value; found = true; }
            else if (key.equalsIgnoreCase("Version")) { entry.version = value; found = true; }
            else if (key.equalsIgnoreCase("Game")) { entry.game = value; found = true; }
            else if (key.equalsIgnoreCase("Requires")) { entry.requires = value; found = true; }
        }
        return found;
    }

    /** The game a mod's Game= names, the engine's runs_yuri: an empty or unknown value runs in both. */
    private static boolean runsIn(String game, boolean yuri) {
        String g = game.trim();
        if (g.isEmpty() || g.equalsIgnoreCase("both")) return true;
        if (g.equalsIgnoreCase("yr") || g.equalsIgnoreCase("yuri")) return yuri;
        if (g.equalsIgnoreCase("ra2")) return !yuri;
        return true;   // unknown: the engine does not filter on it, so neither does the list
    }

    /** Whether `list` (comma separated) has the entry `name`, matched in any case. */
    private static boolean names(String list, String name) {
        for (String item : requirementNames(list)) if (item.equalsIgnoreCase(name)) return true;
        return false;
    }

    /** The non-empty, trimmed names of a Requires= list. */
    static List<String> requirementNames(String list) {
        List<String> names = new ArrayList<>();
        if (list == null) return names;
        for (String part : list.split(",")) {
            String name = part.trim();
            if (!name.isEmpty()) names.add(name);
        }
        return names;
    }

    /** Whether the layers left on provide a Requires= name (the game itself always is). */
    static boolean offered(String name, boolean phobos, boolean ares) {
        if (name.equalsIgnoreCase("base")) return true;
        return (name.equalsIgnoreCase("phobos") && phobos) || (name.equalsIgnoreCase("ares") && ares);
    }

    private static String readText(File file) {
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] buffer = new byte[(int) Math.min(file.length(), 1 << 20)];
            int n = in.read(buffer);
            return new String(buffer, 0, Math.max(n, 0), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }
}
