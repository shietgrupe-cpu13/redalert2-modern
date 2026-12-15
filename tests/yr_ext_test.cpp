// SPDX-License-Identifier: GPL-3.0-or-later
// Host regression test for yr/glue/yr_ext.hpp (the M0 extension foundation:
// typed INI fields and the enumerable type registry). CI compiles it with g++.
#include "../yr/glue/yr_ext.hpp"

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

// The engine's CCINIClass adapter in a test: sections of ordered key/value pairs.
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

struct ShieldType {
    std::string name;
    int strength = 100;
    bool respawns = false;
};

// An absent key keeps the field's own default and says it was not given.
void test_absent()
{
    MapIni ini;
    Valueable<int> count(7);
    count.read(ini, "General", "Count");
    CHECK(count == 7);
    CHECK(!count.specified);
    Nullable<int> limit;
    limit.read(ini, "General", "Limit");
    CHECK(!limit.has_value());
    CHECK(limit.get_or(3) == 3);
}

// A given key overrides, in the engine's spellings, decimal or hex.
void test_values()
{
    MapIni ini;
    ini.put("General", "Count", "42");
    ini.put("General", "Hex", "0x20");
    ini.put("General", "On", "yes");
    ini.put("General", "Off", "no");
    ini.put("General", "Limit", "9");
    Valueable<int> count(7);
    count.read(ini, "General", "Count");
    CHECK(count == 42 && count.specified);
    Valueable<int> hex(0);
    hex.read(ini, "General", "Hex");
    CHECK(hex == 32);
    Valueable<bool> on(false);
    on.read(ini, "General", "On");
    CHECK(on == true);
    Valueable<bool> off(true);
    off.read(ini, "General", "Off");
    CHECK(off == false);
    Nullable<int> limit;
    limit.read(ini, "General", "Limit");
    CHECK(limit.has_value() && limit.get_or(3) == 9);
}

// "<none>" resets a field to its default, as in Ares and Phobos.
void test_none_resets()
{
    MapIni ini;
    ini.put("General", "Count", "<none>");
    Valueable<int> count(7);
    count.read(ini, "General", "Count");
    CHECK(count == 7 && !count.specified);
}

// A bad value falls back, never silently zero.
void test_bad_number()
{
    MapIni ini;
    ini.put("General", "Count", "twelve");
    Valueable<int> count(7);
    count.read(ini, "General", "Count");
    CHECK(count == 7);
}

// The named type list: created in file order, looked up by name, none reserved.
void test_enumerable()
{
    MapIni ini;
    ini.put("ShieldTypes", "Alpha", "100");
    ini.put("ShieldTypes", "Beta", "250");
    ini.put("ShieldTypes", "none", "0");
    Enumerable<ShieldType> types;
    types.on_load = [](ShieldType &type, std::string const &value) {
        type.strength = parse_int(value, type.strength);
        type.respawns = type.name == "Beta";
    };
    types.load(ini, "ShieldTypes");
    CHECK(types.size() == 2);            // none is never a type
    CHECK(types.at(0).name == "Alpha");
    CHECK(types.at(1).name == "Beta");
    CHECK(types.at(1).strength == 250);
    CHECK(types.at(1).respawns);
    CHECK(types.find("Alpha") != nullptr);
    CHECK(types.find("none") == nullptr);
    CHECK(types.find("Gamma") == nullptr);
    // Asking again finds the same type; a new name appends.
    CHECK(&types.find_or_create("Alpha") == types.find("Alpha"));
    types.find_or_create("Gamma");
    CHECK(types.size() == 3);
    types.clear();
    CHECK(types.size() == 0);
}

// A list tag: commas and/or spaces, empty when absent.
void test_vector()
{
    MapIni ini;
    ini.put("General", "List", "1,2,3");
    ini.put("General", "Spaced", "4 5");
    ini.put("General", "Reset", "<none>");
    ValueableVector<int> list;
    list.read(ini, "General", "List");
    CHECK(list.specified && list.values.size() == 3 && list.values[2] == 3);
    ValueableVector<int> spaced;
    spaced.read(ini, "General", "Spaced");
    CHECK(spaced.values.size() == 2 && spaced.values[1] == 5);
    ValueableVector<int> absent;
    absent.read(ini, "General", "Missing");
    CHECK(!absent.specified && absent.values.empty());
    ValueableVector<int> reset;
    reset.read(ini, "General", "Reset");
    CHECK(!reset.specified && reset.values.empty());
}

// A promotable number: "50%" is the fraction 0.5 (percent set), "2.5" is itself.
void test_promotable()
{
    MapIni ini;
    ini.put("General", "Rate", "50%");
    ini.put("General", "Plain", "2.5");
    Promotable rate;
    rate.read(ini, "General", "Rate");
    CHECK(rate.specified && rate.percent && rate.value == 0.5);
    Promotable plain;
    plain.read(ini, "General", "Plain");
    CHECK(plain.specified && !plain.percent && plain.value == 2.5);
    Promotable absent;
    absent.read(ini, "General", "Missing");
    CHECK(!absent.specified);
}

// Colours: six hex digits (opaque) or eight with alpha.
void test_color()
{
    CHECK(parse_color("A8DF79", 0) == 0xFFA8DF79u);
    CHECK(parse_color("FFA8DF79", 0) == 0xFFA8DF79u);
    CHECK(parse_color("0x112233", 0) == 0xFF112233u);
    CHECK(parse_color("not a colour", 0x12345678u) == 0x12345678u);
    CHECK(parse_color("", 7) == 7);
}

// A type reference resolves against the registry's list by name.
void test_type_ref()
{
    MapIni ini;
    ini.put("ShieldTypes", "Alpha", "100");
    ini.put("ShieldTypes", "Beta", "250");
    Enumerable<ShieldType> types;
    types.on_load = [](ShieldType &type, std::string const &value) { type.strength = parse_int(value, type.strength); };
    types.load(ini, "ShieldTypes");
    ini.put("Unit", "Shield", "Beta");
    ini.put("Unit", "NoShield", "none");
    ini.put("Unit", "Unknown", "Gamma");
    TypeRef<ShieldType> ref;
    CHECK(ref.read(types, ini, "Unit", "Shield"));
    CHECK(ref.index == 1 && ref.type == types.find("Beta"));
    CHECK(!ref.read(types, ini, "Unit", "NoShield"));
    CHECK(ref.index == -1 && ref.type == nullptr);
    CHECK(!ref.read(types, ini, "Unit", "Unknown"));
    CHECK(ref.index == -1 && ref.type == nullptr);
}

}  // namespace

int main()
{
    test_absent();
    test_values();
    test_none_resets();
    test_bad_number();
    test_enumerable();
    test_vector();
    test_promotable();
    test_color();
    test_type_ref();
    if (failures) {
        std::fprintf(stderr, "yr ext: %d check(s) failed\n", failures);
        return 1;
    }
    std::printf("yr ext: all checks passed\n");
    return 0;
}
