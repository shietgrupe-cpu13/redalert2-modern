// SPDX-License-Identifier: GPL-3.0-or-later
// Host regression test for yr/glue/yr_warhead.hpp (the warhead side of the
// armor extensions: Versus tables aligned with the armor registry). CI compiles
// it with g++.
#include "../yr/glue/yr_warhead.hpp"

#include <cstdio>
#include <map>
#include <string>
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

using namespace yr_ext;

struct MapIni : IniSource {
    std::map<std::string, std::map<std::string, std::string>> sections;
    std::map<std::string, std::vector<std::string>> order;
    std::string read(std::string const &section, std::string const &key) const override
    {
        auto s = sections.find(section);
        if (s == sections.end()) return "";
        auto k = s->second.find(key);
        return k == s->second.end() ? "" : k->second;
    }
    std::vector<std::string> entries(std::string const &section) const override
    {
        auto it = order.find(section);
        return it == order.end() ? std::vector<std::string>{} : it->second;
    }
    void put(std::string const &section, std::string const &key, std::string const &value)
    {
        sections[section][key] = value;
        order[section].push_back(key);
    }
};

// The armor registry as the engine seeds it (armor.hh's order).
void seed_armor()
{
    MapIni ini;
    ini.put("ArmorTypes", "alpha", "wood");
    load_armor_types(ini, {"none", "flak", "plate", "light", "medium", "heavy", "wood", "steel", "concrete", "special_1", "special_2"});
}

// Every armor starts neutral; the INI's Versus entries override by name,
// percent as a fraction, and a bad value keeps the neutral one.
void test_versus()
{
    seed_armor();
    MapIni ini;
    ini.put("TestWH", "Versus.wood", "25%");
    ini.put("TestWH", "Versus.alpha", "0.5");
    ini.put("TestWH", "Versus.heavy", "twice");
    ini.put("TestWH", "Versus.missing", "3");
    VersusTable table;
    load_versus(ini, "TestWH", table);
    CHECK(table.values.size() == registries().armor_types.size());
    CHECK(table.at(6) == 0.25);      // wood
    CHECK(table.at(11) == 0.5);      // alpha, the first custom type
    CHECK(table.at(5) == 1.0);       // heavy: a bad value is neutral
    CHECK(table.at(0) == 1.0);       // none: absent is neutral
    CHECK(table.at(-1) == 1.0);      // out of range is neutral too
    // A second load starts from neutral again.
    MapIni empty;
    load_versus(empty, "OtherWH", table);
    CHECK(table.at(6) == 1.0 && table.at(11) == 1.0);
}

}  // namespace

int main()
{
    test_versus();
    if (failures) {
        std::fprintf(stderr, "warhead: %d check(s) failed\n", failures);
        return 1;
    }
    std::printf("warhead: all checks passed\n");
    return 0;
}
