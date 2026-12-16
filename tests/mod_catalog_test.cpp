// SPDX-License-Identifier: GPL-3.0-or-later
// Host regression test for platform/sdl/mod_catalog.hpp (the mods the app
// offers: manifest metadata, nested-folder roots, per-game selection). CI
// compiles it with g++.
#include "mod_catalog.hpp"

#include <cstdio>
#include <vector>

namespace {

int failures = 0;
#define CHECK(condition)                                                                 \
    do {                                                                                 \
        if (!(condition)) {                                                              \
            std::fprintf(stderr, "FAIL %s:%d: %s\n", __FILE__, __LINE__, #condition);     \
            ++failures;                                                                  \
        }                                                                                \
    } while (0)

using namespace mods;

// Every [Mod] field is read, in any case, with comments and blanks skipped.
void test_manifest()
{
    Info info;
    CHECK(parse_manifest("[Mod]\nId=mo\nName=Mental Omega\nDescription=The big one\nVersion=3.3.6\n"
                         "Game=yr\nRequires=phobos, ares\n", info));
    CHECK(info.id == "mo");
    CHECK(info.name == "Mental Omega");
    CHECK(info.description == "The big one");
    CHECK(info.version == "3.3.6");
    CHECK(info.game == "yr");
    CHECK(info.requires_ext == "phobos, ares");
    CHECK(runs_yuri(info.game));
    // Case, a BOM, comments and an empty value.
    Info other;
    CHECK(parse_manifest("\xEF\xBB\xBF; a comment\n  [mod]  \n  name = Lower Case  \nversion=\n", other));
    CHECK(other.name == "Lower Case");
    CHECK(other.version.empty());
    CHECK(!runs_yuri(other.game));   // unknown: both, so Red Alert 2's answer
    // Another section's keys are not the mod's, and no [Mod] is false.
    Info none;
    CHECK(!parse_manifest("[Other]\nName=X\n", none));
    CHECK(!parse_manifest("", none));
    CHECK(none.name.empty());
}

// The single child folder of an archive zipped one level deep.
void test_root()
{
    CHECK(single_child_folder({"Readme.txt", "Mod/"}) == "");
    CHECK(single_child_folder({"Mod/", "Other/"}) == "");
    CHECK(single_child_folder({"Mod/"}) == "Mod");
    CHECK(single_child_folder({"./", "Mod/", "../"}) == "Mod");
    CHECK(single_child_folder({}) == "");
    CHECK(mod_root("Mods/X", {"Mod/"}) == "Mods/X/Mod");
    CHECK(mod_root("Mods/X", {"rules.ini", "Mod/"}) == "Mods/X");
    CHECK(mod_root("Mods/X", {"0/"}) == "Mods/X/0");
}

// Each game keeps its own selection.
void test_selection()
{
    CHECK(selection_key(true) == "mod_yr");
    CHECK(selection_key(false) == "mod_ra2");
    CHECK(selection_key(true) != selection_key(false));
}

// A requirement the build does not offer is named; the ones it has are not.
void test_requirements()
{
    Extensions none;
    CHECK(missing_requirements("", none).empty());
    CHECK(missing_requirements("phobos", none) == std::vector<std::string>{"phobos"});
    Extensions phobos;
    phobos.phobos = true;
    CHECK(missing_requirements("Phobos", phobos).empty());
    CHECK(missing_requirements("phobos, ares", phobos) == std::vector<std::string>{"ares"});
    CHECK(missing_requirements("ares, phobos, unknown-thing", phobos)
          == (std::vector<std::string>{"ares", "unknown-thing"}));
    Extensions both;
    both.phobos = both.ares = true;
    CHECK(missing_requirements("ares,phobos", both).empty());
    // "base" is the game itself (the Ares mods' mod.ini says Requires=base).
    CHECK(missing_requirements("base", none).empty());
    CHECK(missing_requirements("base, ares", none) == std::vector<std::string>{"ares"});
}

}  // namespace

int main()
{
    test_manifest();
    test_root();
    test_selection();
    test_requirements();
    if (failures) {
        std::fprintf(stderr, "mod catalog: %d check(s) failed\n", failures);
        return 1;
    }
    std::printf("mod catalog: all checks passed\n");
    return 0;
}
