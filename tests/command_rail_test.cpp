// SPDX-License-Identifier: GPL-3.0-or-later
// Host regression test for platform/sdl/command_rail.cpp (the SKEYS rail model).
// Compiled with it and run by CI (no SDL needed).
#include "../platform/sdl/command_rail.hpp"

#include <cstdio>
#include <cstring>

namespace {

int failures = 0;
#define CHECK(condition)                                                                 \
    do {                                                                                 \
        if (!(condition)) {                                                              \
            std::fprintf(stderr, "FAIL %s:%d: %s\n", __FILE__, __LINE__, #condition);     \
            ++failures;                                                                  \
        }                                                                                \
    } while (0)

using namespace command_rail;

bool has(Config const &config, char const *id, bool *visible = nullptr)
{
    for (Item const &item : config.items) {
        if (std::strcmp(item.id, id) == 0) {
            if (visible) *visible = item.visible;
            return true;
        }
    }
    return false;
}

// The first-run rail: every catalog shortcut once, shown, in catalog order.
void test_groups()
{
    char id[8];
    for (int n = 1; n <= 10; ++n) {
        std::snprintf(id, sizeof id, "c%d", n);
        CHECK(group_number(id) == n);
        CHECK(find(id) != nullptr);
    }
    CHECK(group_number(nullptr) == 0);
    CHECK(group_number("c0") == 0);
    CHECK(group_number("c11") == 0);
    CHECK(group_number("c1extra") == 0);
    CHECK(group_number("fire") == 0);
    CHECK(group_action(0) == GroupAction::assign);
    CHECK(group_action(499) == GroupAction::assign);
    CHECK(group_action(500) == GroupAction::recall);
    CHECK(group_action(2000) == GroupAction::recall);
}

void test_defaults()
{
    Config config = defaults();
    CHECK(config.items.size() == catalog().size());
    for (size_t i = 0; i < catalog().size(); ++i) {
        CHECK(std::strcmp(config.items[i].id, catalog()[i].id) == 0);
        CHECK(config.items[i].visible);
    }
    CHECK(config.zoom == 100);
    CHECK(!config.collapsed);
}

// A saved value survives a round trip exactly.
void test_roundtrip()
{
    Config config = defaults();
    config.items[0].visible = false;
    config.items[3].visible = false;
    config.zoom = 140;
    config.scale = 85;
    config.color = 0xFFC08040;
    config.opacity = 99;
    config.x = 12;
    config.y = 34;
    config.collapsed = true;
    Config back = parse(serialize(config));
    CHECK(same(back, config));
    CHECK(serialize(back) == serialize(config));
    std::printf("rail value: %s\n", serialize(config).c_str());
}

// No value: the defaults (a fresh install).
void test_empty_is_defaults()
{
    CHECK(same(parse(""), defaults()));
    CHECK(same(parse("garbage"), defaults()));
}

// The player's order and hidden entries are kept.
void test_order_and_visibility()
{
    Config config = parse("items=c1:1,fire:0,esc:1");
    CHECK(config.items.size() == catalog().size());
    CHECK(std::strcmp(config.items[0].id, "c1") == 0);
    CHECK(std::strcmp(config.items[1].id, "fire") == 0);
    bool visible = true;
    CHECK(has(config, "fire", &visible) && !visible);
    CHECK(has(config, "esc", &visible) && visible);
    // The ids missing from the saved value are appended, shown.
    CHECK(has(config, "amove", &visible) && visible);
}

// Unknown ids are dropped; the catalog ones survive.
void test_unknown_dropped()
{
    Config config = parse("items=bogus:1,guard:0");
    CHECK(!has(config, "bogus"));
    bool visible = true;
    CHECK(has(config, "guard", &visible) && !visible);
}

// The numbers are clamped to what the rail can show.
void test_clamped()
{
    CHECK(parse("zoom=1000").zoom == 200);
    CHECK(parse("zoom=10").zoom == 50);
    CHECK(parse("opacity=999").opacity == 255);
    CHECK(parse("zoom=137").zoom == 137);
    // The whole rail can be resized from a quarter to its full footprint.
    CHECK(parse("scale=10").scale == 25);
    CHECK(parse("scale=200").scale == 100);
    CHECK(parse("scale=85").scale == 85);
    CHECK(defaults().scale == 100);
    CHECK(resized_scale(80, 20, 20) == 100);
    CHECK(resized_scale(100, -20, -20) == 80);
    CHECK(resized_scale(95, 20, 20) == 100);
    CHECK(resized_scale(30, -20, -20) == 25);
}

// The place, the collapsed state and the colour are read back.
void test_fields()
{
    Config config = parse("zoom=80;scale=75;color=FF112233;opacity=42;x=100;y=200;collapsed=1");
    CHECK(config.zoom == 80);
    CHECK(config.scale == 75);
    CHECK(config.color == 0xFF112233u);
    CHECK(config.opacity == 42);
    CHECK(config.x == 100);
    CHECK(config.y == 200);
    CHECK(config.collapsed);
}

}  // namespace

int main()
{
    test_groups();
    test_defaults();
    test_roundtrip();
    test_empty_is_defaults();
    test_order_and_visibility();
    test_unknown_dropped();
    test_clamped();
    test_fields();
    if (failures) {
        std::fprintf(stderr, "%d command rail check(s) failed\n", failures);
        return 1;
    }
    std::printf("command rail: all checks passed\n");
    return 0;
}
