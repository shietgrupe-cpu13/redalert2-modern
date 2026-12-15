// SPDX-License-Identifier: GPL-3.0-or-later
// Host regression test for yr/glue/yr_ini_inherit.hpp ($Inherits sections).
// CI compiles it with g++.
#include "../yr/glue/yr_ini_inherit.hpp"

#include <cstdio>
#include <map>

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

}  // namespace

int main()
{
    MapIni ini;
    ini.put("Base", "Strength", "100");
    ini.put("Base", "Speed", "5");
    ini.put("Child", "$Inherits", "Base");
    ini.put("Child", "Speed", "8");
    ini.put("Child", "Name", "Child");
    ini.put("GrandChild", "$Inherits", "Child");
    ini.put("GrandChild", "Name", "Grand");
    IniView view(ini);
    // Its own value wins; the parent's fill the rest; the chain reaches the grandparent.
    CHECK(view.read("Child", "Speed") == "8");
    CHECK(view.read("Child", "Strength") == "100");
    CHECK(view.read("GrandChild", "Strength") == "100");
    CHECK(view.read("GrandChild", "Name") == "Grand");
    CHECK(view.read("GrandChild", "Speed") == "8");
    CHECK(view.read("Child", "Missing") == "");
    // The keys merge in chain order, each once, without $Inherits itself.
    std::vector<std::string> keys = view.entries("GrandChild");
    CHECK(keys.size() == 3);   // Name, Speed, Strength; $Inherits is skipped and no key repeats
    CHECK(keys[0] == "Name");
    // A cycle ends: A inherits B, B inherits A.
    MapIni cycle;
    cycle.put("A", "$Inherits", "B");
    cycle.put("B", "$Inherits", "A");
    cycle.put("A", "Value", "from A");
    cycle.put("B", "Other", "from B");
    IniView cyclic(cycle);
    CHECK(cyclic.read("A", "Value") == "from A");
    CHECK(cyclic.read("A", "Other") == "from B");
    CHECK(cyclic.chain("A").size() == 2);

    if (failures) {
        std::fprintf(stderr, "ini inherit: %d check(s) failed\n", failures);
        return 1;
    }
    std::printf("ini inherit: all checks passed\n");
    return 0;
}
