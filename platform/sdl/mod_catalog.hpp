// SPDX-License-Identifier: GPL-3.0-or-later
// The mods the app offers (PLAN2.md section 6, the mod infrastructure): what a
// Mods/<name> folder says about itself, the real root of a mod an archive put
// one folder too deep, and which mod each game selected. Pure (no SDL, no
// filesystem), host-tested by tests/mod_catalog_test.cpp; mod_import.cpp does
// the I/O and main.cpp the launcher wiring.
#pragma once

#include <cctype>
#include <string>
#include <vector>

namespace mods {

// The metadata a mod's mod.ini may give, in its [Mod] section:
//   Name, Description, Version, Game (ra2, yr, both), Requires (phobos, ares, ...).
struct Info {
    std::string id;            // Id= (the mod's own name; the folder's when absent)
    std::string name;          // else the folder's name
    std::string description;
    std::string version;
    std::string game;          // empty when unknown
    std::string requires_ext;  // empty when none
};

namespace detail {

inline bool same_key(std::string const &a, char const *b)
{
    size_t i = 0;
    for (; i < a.size() && b[i]; ++i)
        if (std::tolower((unsigned char)a[i]) != std::tolower((unsigned char)b[i])) return false;
    return i == a.size() && !b[i];
}

inline std::string trimmed(std::string const &s)
{
    size_t a = 0, b = s.size();
    while (a < b && (s[a] == ' ' || s[a] == '\t' || s[a] == '\r' || s[a] == '\n')) ++a;
    while (b > a && (s[b - 1] == ' ' || s[b - 1] == '\t' || s[b - 1] == '\r' || s[b - 1] == '\n')) --b;
    return s.substr(a, b - a);
}

}  // namespace detail

// Reads [Mod] of a mod.ini's text. Returns false when there is no [Mod]
// section or none of the five keys is present (the info keeps its defaults).
inline bool parse_manifest(std::string const &text, Info &info)
{
    bool in_mod = false, found = false;
    size_t at = 0;
    while (at <= text.size()) {
        size_t end = text.find('\n', at);
        if (end == std::string::npos) end = text.size();
        std::string line = detail::trimmed(text.substr(at, end - at));
        at = end + 1;
        if (line.size() >= 3 && (unsigned char)line[0] == 0xEF && (unsigned char)line[1] == 0xBB
            && (unsigned char)line[2] == 0xBF)
            line = detail::trimmed(line.substr(3));
        if (line.empty() || line[0] == ';' || line[0] == '#') continue;
        if (line[0] == '[') {
            in_mod = detail::same_key(line, "[Mod]");
            continue;
        }
        size_t equals = line.find('=');
        if (!in_mod || equals == std::string::npos) continue;
        std::string key = detail::trimmed(line.substr(0, equals));
        std::string value = detail::trimmed(line.substr(equals + 1));
        if (value.empty()) continue;
        if (detail::same_key(key, "Id")) { info.id = value; found = true; }
        else if (detail::same_key(key, "Name")) { info.name = value; found = true; }
        else if (detail::same_key(key, "Description")) { info.description = value; found = true; }
        else if (detail::same_key(key, "Version")) { info.version = value; found = true; }
        else if (detail::same_key(key, "Game")) { info.game = value; found = true; }
        else if (detail::same_key(key, "Requires")) { info.requires_ext = value; found = true; }
    }
    return found;
}

// The game a mod's Game= names: true for Yuri's Revenge, false for Red Alert 2
// (an empty or unknown value runs in both, so it answers false).
inline bool runs_yuri(std::string const &game)
{
    return detail::same_key(detail::trimmed(game), "yr") || detail::same_key(detail::trimmed(game), "yuri");
}

// The extension layers a build offers, by the names a mod's Requires= lists.
struct Extensions {
    bool phobos = false;   // the native extension layer of this port
    bool ares = false;     // the optional personal Ares experiment
};

// The names in `requires_ext` (comma separated) the build does not offer:
// empty when the mod can run. "ares"/"phobos" are matched case-insensitively;
// "base" (the mod.ini of the Ares mods) is the game itself, always there; any
// other name is unknown and therefore missing.
std::vector<std::string> missing_requirements(std::string const &requires_ext, Extensions const &offered);

// The settings key of a game's mod choice: each game keeps its own.
inline std::string selection_key(bool yuri)
{
    return yuri ? "mod_yr" : "mod_ra2";
}

inline std::vector<std::string> missing_requirements(std::string const &requires_ext, Extensions const &offered)
{
    std::vector<std::string> missing;
    size_t at = 0;
    while (at <= requires_ext.size()) {
        size_t end = requires_ext.find(',', at);
        if (end == std::string::npos) end = requires_ext.size();
        std::string name = detail::trimmed(requires_ext.substr(at, end - at));
        at = end + 1;
        if (name.empty()) continue;
        bool has = (detail::same_key(name, "phobos") && offered.phobos);
        has = has || (detail::same_key(name, "ares") && offered.ares);
        has = has || detail::same_key(name, "base");   // the game itself
        if (!has) missing.push_back(name);
    }
    return missing;
}

// The folder's single child folder (its entry ending with '/'), else empty.
inline std::string single_child_folder(std::vector<std::string> const &children)
{
    std::string only;
    for (std::string const &entry : children) {
        if (entry.empty() || entry == "./" || entry == "../") continue;
        if (entry.back() != '/') return std::string();   // a file: this level is the root
        if (!only.empty()) return std::string();         // two folders
        only = entry.substr(0, entry.size() - 1);
    }
    return only;
}

// The real root of an unpacked mod: `folder` itself, or folder/<child> when it
// holds exactly one folder and nothing else (an archive zipped with its folder
// inside). The I/O side repeats it with the child's listing for deeper nesting.
inline std::string mod_root(std::string const &folder, std::vector<std::string> const &children)
{
    std::string child = single_child_folder(children);
    return child.empty() ? folder : folder + "/" + child;
}

}  // namespace mods
