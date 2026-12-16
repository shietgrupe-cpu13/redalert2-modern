// SPDX-License-Identifier: GPL-3.0-or-later
// Host regression test for the extension layer's C bridge (ra2port/yr_ext_host.h
// and port/src/yr_ext_host.cpp), the way a YR unit reaches it: an INI of
// ordered key/value pairs and opaque engine pointers. CI compiles it with g++.
#include "ra2port/yr_ext_host.h"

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

// The engine's INI in a test: sections of ordered key/value pairs.
std::map<std::string, std::map<std::string, std::string>> sections;
std::map<std::string, std::vector<std::string>> order;

void put(std::string const &section, std::string const &key, std::string const &value)
{
    sections[section][key] = value;
    order[section].push_back(key);
}

char const *test_read(void *, char const *section, char const *key)
{
    static std::string value;
    value = sections[section][key];
    return value.c_str();
}

int test_entries(void *, char const *section, char const *(*emit)(void *, char const *), void *context)
{
    int count = 0;
    for (std::string const &key : order[section]) {
        emit(context, key.c_str());
        ++count;
    }
    return count;
}

char const *test_armor_name(int index)
{
    static char const *names[] = {"none", "flak", "plate", "light", "medium", "heavy",
                                  "wood", "steel", "concrete", "special_1", "special_2"};
    return index >= 0 && index < 11 ? names[index] : "";
}

// Stands in for a TechnoTypeClass pointer.
int mtnk_key = 0, htnk_key = 1, apoc_key = 2, plain_key = 3;

void one_attach_effect()
{
    void *techno = (void *)1;
    yr_ext_techno_init(techno, &mtnk_key, "MTNK");
    CHECK(yr_ext_techno_damage(techno, nullptr, 100) == 50);
    CHECK(yr_ext_techno_damage(techno, nullptr, 101) == 50);   // (int)(101 * 0.5) = 50
    // Three frames: it expires, and damage is whole again.
    for (int frame = 0; frame < 3; ++frame) yr_ext_techno_ai(techno, "MTNK");
    CHECK(yr_ext_techno_damage(techno, nullptr, 100) == 100);
    // A reused address does not inherit the old effects once destroyed.
    yr_ext_techno_init(techno, &mtnk_key, "MTNK");
    CHECK(yr_ext_techno_damage(techno, nullptr, 100) == 50);
    yr_ext_techno_destroy(techno);
    CHECK(yr_ext_techno_damage(techno, nullptr, 100) == 100);
}

void one_shield()
{
    void *techno = (void *)4;
    yr_ext_techno_init(techno, &htnk_key, "HTNK");
    CHECK(yr_ext_techno_damage(techno, nullptr, 30) == 0);     // absorbed, 70 left
    CHECK(yr_ext_techno_damage(techno, nullptr, 100) == 30);   // breaks: 30 through
    CHECK(yr_ext_techno_damage(techno, nullptr, 10) == 10);    // broken: nothing to absorb
    for (int frame = 0; frame < 2; ++frame) yr_ext_techno_ai(techno, "HTNK");
    CHECK(yr_ext_techno_damage(techno, nullptr, 30) == 0);     // respawned
    yr_ext_techno_destroy(techno);
    CHECK(yr_ext_techno_damage(techno, nullptr, 30) == 30);
}

void shield_then_armor()
{
    void *techno = (void *)5;
    yr_ext_techno_init(techno, &apoc_key, "APOC");
    // The 40-point shield takes what it can, then the effect halves the rest:
    CHECK(yr_ext_techno_damage(techno, nullptr, 100) == 30);   // (100 - 40) * 0.5
    CHECK(yr_ext_techno_damage(techno, nullptr, 10) == 5);     // shield broken, armor only
}

// A warhead's Versus for the extension armor types, and the armor index lookup
// that keeps the engine's own indices meaning what they mean.
void warhead_versus()
{
    int warhead_key = 0;   // stands in for a WarheadTypeClass pointer
    yr_ext_cache_warhead(&warhead_key, "VersusWH");
    CHECK(yr_ext_armor_index("alpha") == 11);        // the first type after the engine's 11
    CHECK(yr_ext_armor_index("ALPHA") == 11);        // case-insensitive, as _strcmpi
    CHECK(yr_ext_armor_index("wood") == -1);         // an engine armor: its own path
    CHECK(yr_ext_armor_index("none") == -1);
    CHECK(yr_ext_armor_index("unobtainium") == -1);
    CHECK(yr_ext_warhead_versus(&warhead_key, 11) == 0.25);
    CHECK(yr_ext_warhead_versus(&warhead_key, 6) == 1.0);    // no Versus.wood: neutral
    CHECK(yr_ext_warhead_versus(&warhead_key, 12) == 1.0);   // beyond the table
    CHECK(yr_ext_warhead_versus((void *)123, 11) == 1.0);    // an unknown warhead
}

// The attacker's firepower multiplier applies before the target's shield and armor.
void firepower_then_target()
{
    void *shooter = (void *)6;
    void *victim = (void *)7;
    yr_ext_techno_init(shooter, &htnk_key, "HTNK");   // Power attached: firepower x2
    yr_ext_techno_init(victim, &mtnk_key, "MTNK");    // Haste attached: armor x0.5
    // 100 -> firepower x2 = 200 -> the target's armor x0.5 = 100.
    CHECK(yr_ext_techno_damage(victim, shooter, 100) == 100);
    // The same hit without the shooter: the target's armor only.
    CHECK(yr_ext_techno_damage(victim, nullptr, 100) == 50);
}

}  // namespace

int main(int argc, char **argv)
{
    // With "off" the extension layer is left at its default (disabled) and must
    // be inert: the CI runs this binary both ways.
    bool off = argc > 1 && std::string(argv[1]) == "off";
    if (off) {
        yr_ext_load_rules(test_read, test_entries, test_armor_name, 11, nullptr);
        CHECK(yr_ext_armor_index("alpha") == -1);
        CHECK(yr_ext_warhead_versus((void *)1, 11) == 1.0);
        CHECK(yr_ext_techno_damage((void *)1, nullptr, 100) == 100);
        if (failures) {
            std::fprintf(stderr, "yr ext host (off): %d check(s) failed\n", failures);
            return 1;
        }
        std::printf("yr ext host (off): inert as expected\n");
        return 0;
    }
    // The extension layer is off by default: the test turns it on as a mod would.
#ifdef _WIN32
    _putenv_s("RA2_NATIVE_EXTENSIONS", "on");
#else
    setenv("RA2_NATIVE_EXTENSIONS", "on", 1);
#endif
    put("ArmorTypes", "alpha", "wood");
    put("AttachEffectTypes", "0", "Haste");
    put("AttachEffectTypes", "1", "Power");
    put("Haste", "Duration", "3");
    put("Haste", "ArmorMultiplier", "0.5");
    put("Power", "FirepowerMultiplier", "2");
    put("MTNK", "AttachEffect.AttachTypes", "Haste");
    put("ShieldTypes", "0", "Test");
    put("Test", "Strength", "100");
    put("Test", "Respawn", "2");
    put("HTNK", "ShieldType", "Test");
    put("HTNK", "AttachEffect.AttachTypes", "Power");
    put("Power", "FirepowerMultiplier", "2");
    put("ShieldTypes", "1", "Weak");
    put("Weak", "Strength", "40");
    put("APOC", "ShieldType", "Weak");
    put("APOC", "AttachEffect.AttachTypes", "Haste");
    put("VersusWH", "Versus.alpha", "25%");

    // The rules load pass, then each techno type the units enumerate.
    yr_ext_load_rules(test_read, test_entries, test_armor_name, 11, nullptr);
    yr_ext_cache_type(&mtnk_key, "MTNK");
    yr_ext_cache_type(&htnk_key, "HTNK");
    yr_ext_cache_type(&apoc_key, "APOC");
    yr_ext_cache_type(&plain_key, "GAPOWR");

    one_attach_effect();
    one_shield();
    shield_then_armor();
    firepower_then_target();
    warhead_versus();

    // A type that attaches nothing, and an unknown type, are no-ops.
    void *plain = (void *)3;
    yr_ext_techno_init(plain, &plain_key, "GAPOWR");
    CHECK(yr_ext_techno_damage(plain, nullptr, 100) == 100);
    yr_ext_techno_init(plain, (void const *)999, "UNKNOWN");
    CHECK(yr_ext_techno_damage(plain, nullptr, 100) == 100);

    if (failures) {
        std::fprintf(stderr, "yr ext host: %d check(s) failed\n", failures);
        return 1;
    }
    std::printf("yr ext host: all checks passed\n");
    return 0;
}
