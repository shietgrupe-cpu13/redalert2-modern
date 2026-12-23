// SPDX-License-Identifier: GPL-3.0-or-later
#include "command_rail.hpp"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>

namespace command_rail {
namespace {

Shortcut const kCatalog[] = {
    {"fire", "FIRE", Kind::Modifier, 0x11},
    {"move", "MOVE", Kind::Modifier, 0x12},
    {"add", "ADD", Kind::Modifier, 0x10},
    {"amove", "A-MOVE", Kind::AttackMove, 0},
    {"deploy", "DEPLOY", Kind::Key, 'D'},
    {"guard", "GUARD", Kind::Key, 'G'},
    {"c1", "C1", Kind::Key, '1'},
    {"c2", "C2", Kind::Key, '2'},
    {"c3", "C3", Kind::Key, '3'},
    {"c4", "C4", Kind::Key, '4'},
    {"c5", "C5", Kind::Key, '5'},
    {"c6", "C6", Kind::Key, '6'},
    {"c7", "C7", Kind::Key, '7'},
    {"c8", "C8", Kind::Key, '8'},
    {"c9", "C9", Kind::Key, '9'},
    {"c10", "C10", Kind::Key, '0'},
    {"keys", "KEYS", Kind::Keyboard, 0},
    {"esc", "ESC", Kind::Escape, 0},
};

bool id_known(char const *id)
{
    for (Shortcut const &s : kCatalog)
        if (strcmp(s.id, id) == 0) return true;
    return false;
}

int clamp_int(int v, int lo, int hi) { return v < lo ? lo : v > hi ? hi : v; }

// "key=value" fields of the one settings value; a field is missing -> nullptr.
std::string field(std::vector<std::string> const &fields, char const *name)
{
    std::string prefix = std::string(name) + "=";
    for (std::string const &f : fields)
        if (f.compare(0, prefix.size(), prefix) == 0) return f.substr(prefix.size());
    return std::string();
}

}  // namespace

int group_number(char const *id)
{
    if (!id) return 0;
    for (int n = 1; n <= 10; ++n) {
        char name[4];
        snprintf(name, sizeof name, "c%d", n);
        if (strcmp(id, name) == 0) return n;
    }
    return 0;
}

GroupAction group_action(unsigned long long held_ms)
{
    return held_ms >= 500 ? GroupAction::recall : GroupAction::assign;
}

std::vector<Shortcut> const &catalog()
{
    static std::vector<Shortcut> const list(std::begin(kCatalog), std::end(kCatalog));
    return list;
}

Shortcut const *find(char const *id)
{
    for (Shortcut const &s : kCatalog)
        if (strcmp(s.id, id) == 0) return &s;
    return nullptr;
}

Config defaults()
{
    Config config;
    for (Shortcut const &s : kCatalog) config.items.push_back(Item{s.id, true});
    return config;
}

void clamp(Config &config)
{
    config.zoom = clamp_int(config.zoom, 50, 200);
    config.scale = clamp_int(config.scale, 25, 100);
    if (config.opacity > 255) config.opacity = 255;
}

int resized_scale(int origin, int dx, int dy)
{
    Config config;
    config.scale = origin + (dx + dy) / 2;
    clamp(config);
    return config.scale;
}

Config parse(std::string const &value)
{
    Config config = defaults();
    if (value.empty()) return config;
    std::vector<std::string> fields;
    size_t at = 0;
    while (at <= value.size()) {
        size_t end = value.find(';', at);
        if (end == std::string::npos) end = value.size();
        fields.push_back(value.substr(at, end - at));
        at = end + 1;
    }
    std::string zoom = field(fields, "zoom");
    if (!zoom.empty()) config.zoom = atoi(zoom.c_str());
    std::string scale = field(fields, "scale");
    if (!scale.empty()) config.scale = atoi(scale.c_str());
    std::string color = field(fields, "color");
    if (!color.empty()) config.color = (unsigned)strtoul(color.c_str(), nullptr, 16);
    std::string opacity = field(fields, "opacity");
    if (!opacity.empty()) config.opacity = (unsigned)atoi(opacity.c_str());
    std::string x = field(fields, "x"), y = field(fields, "y");
    if (!x.empty()) config.x = atoi(x.c_str());
    if (!y.empty()) config.y = atoi(y.c_str());
    std::string collapsed = field(fields, "collapsed");
    if (!collapsed.empty()) config.collapsed = atoi(collapsed.c_str()) != 0;
    std::string items = field(fields, "items");
    if (!items.empty()) {
        config.items.clear();
        size_t start = 0;
        while (start <= items.size()) {
            size_t end = items.find(',', start);
            if (end == std::string::npos) end = items.size();
            std::string entry = items.substr(start, end - start);
            size_t colon = entry.find(':');
            std::string id = entry.substr(0, colon);
            bool visible = colon == std::string::npos || entry.substr(colon + 1) != "0";
            if (id_known(id.c_str())) config.items.push_back(Item{find(id.c_str())->id, visible});
            start = end + 1;
        }
        // An id added to the catalog after this value was saved: shown at the end, not lost.
        for (Shortcut const &s : kCatalog) {
            bool present = false;
            for (Item const &item : config.items)
                if (strcmp(item.id, s.id) == 0) present = true;
            if (!present) config.items.push_back(Item{s.id, true});
        }
    }
    clamp(config);
    return config;
}

std::string serialize(Config const &in)
{
    Config config = in;
    clamp(config);
    std::string value = "v1";
    char number[32];
    snprintf(number, sizeof number, ";zoom=%d", config.zoom);
    value += number;
    snprintf(number, sizeof number, ";scale=%d", config.scale);
    value += number;
    snprintf(number, sizeof number, ";color=%08X", config.color);
    value += number;
    snprintf(number, sizeof number, ";opacity=%u", config.opacity);
    value += number;
    snprintf(number, sizeof number, ";x=%d;y=%d;collapsed=%d;items=", config.x, config.y, config.collapsed ? 1 : 0);
    value += number;
    for (size_t i = 0; i < config.items.size(); ++i) {
        if (i) value += ',';
        value += config.items[i].id;
        value += config.items[i].visible ? ":1" : ":0";
    }
    return value;
}

bool same(Config const &a, Config const &b)
{
    if (a.zoom != b.zoom || a.scale != b.scale || a.color != b.color || a.opacity != b.opacity || a.x != b.x || a.y != b.y
        || a.collapsed != b.collapsed || a.items.size() != b.items.size())
        return false;
    for (size_t i = 0; i < a.items.size(); ++i)
        if (strcmp(a.items[i].id, b.items[i].id) != 0 || a.items[i].visible != b.items[i].visible) return false;
    return true;
}

}  // namespace command_rail
