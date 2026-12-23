// SPDX-License-Identifier: GPL-3.0-or-later
// The mobile command rail (SKEYS) model: the shortcut catalog the port really supports, the
// player's order and visibility, the tile zoom, the colours and opacity, and the rail's own
// place and collapsed state. Pure C++ (no SDL) so it is unit-tested on a host, like touch.cpp.
// The launcher edits the same settings value this reads (Documents/Ra2Native/settings,
// "enh_rail"), so there is one store and no launcher-only copy.
#pragma once

#include <string>
#include <vector>

namespace command_rail {

enum class Kind {
    Modifier,    // a modifier held while the tile is on (Ctrl, Alt, Shift)
    AttackMove,  // Ctrl and Shift held together while on
    Key,         // a key press on the tap (Deploy, Guard, a control group)
    Keyboard,    // the on-screen keyboard toggle
    Escape,      // Escape
};

struct Shortcut {
    char const *id;     // the stable id in the settings
    char const *label;  // the tile's text
    Kind kind;
    int vk;             // the key of Key, or the modifier of Modifier
};

struct Item {
    char const *id;     // the shortcut's id
    bool visible;
};

struct Config {
    std::vector<Item> items;    // in the player's order
    int zoom = 100;            // percent: the tile height and text, never the width
    int scale = 100;           // percent: the whole rail's footprint (width, grip, tiles), 25-100
    unsigned color = 0xFFA8DF79; // the tiles' colour (ARGB)
    unsigned opacity = 200;    // 0-255, the tiles' fill
    int x = -1, y = -1;         // the rail's top-left in window points; -1: the default place
    bool collapsed = false;
};

// The catalog: only actions the engine really supports (the port's existing toolbar keys
// plus the standard control-group number keys).
std::vector<Shortcut> const &catalog();
Shortcut const *find(char const *id);
// C1-C10 use the game's group numbers 1-10. Other shortcuts return 0.
int group_number(char const *id);
// A short tap assigns; a hold recalls the group on release.
enum class GroupAction { assign, recall };
GroupAction group_action(unsigned long long held_ms);

// The first-run configuration: the existing toolbar's actions and the ten control groups.
Config defaults();
// Parse the "enh_rail" settings value ("" or garbage gives the defaults; unknown ids are
// dropped, an id missing from an older saved value is appended visible).
Config parse(std::string const &value);
std::string serialize(Config const &config);
// Clamp tile zoom (50-200), rail footprint (25-100), and opacity (0-255).
void clamp(Config &config);
// Dragging the bottom-right grip resizes along its diagonal. Each point of
// average horizontal/vertical motion changes the footprint by one percent.
int resized_scale(int origin, int dx, int dy);
bool same(Config const &a, Config const &b);

}  // namespace command_rail
