// SPDX-License-Identifier: GPL-3.0-or-later
// The named-type registries of the extension layer (batch B1, PHOBOS-PORT-PLAN.md):
// each [<Something>Types] section of the rules INI extends a list of named types,
// seeded with the engine's own names so an index means what the engine means.
// Pure C++ (no game headers), host-tested by tests/yr_ext_registry_test.cpp.
#pragma once

#include <string>
#include <vector>

#include "yr_attacheffect.hpp"
#include "yr_ext.hpp"
#include "yr_shield.hpp"

namespace yr_ext {

// One armor type. Indices 0.. are the engine's own, in armor.hh's ArmorType
// order (none, flak, plate, ...); a type from [ArmorTypes] comes after them and
// may name the engine armor whose damage multipliers it inherits
// (default_index, -1 when it names none).
struct ArmorType {
    std::string name;
    int default_index = -1;
};

// The registries, filled by each rules load.
struct Registries {
    Enumerable<ArmorType> armor_types;
    Enumerable<AttachEffectType> attach_effects;
    Enumerable<ShieldType> shield_types;
};

inline Registries &registries()
{
    static Registries all;
    return all;
}

// Seeds the armor registry with the engine's names (in its own order, so index
// i is ArmorType i), then reads [ArmorTypes]: `Name=<armor>` adds Name (or
// updates an engine type's inherit index) with default_index = the index of
// <armor>, -1 when it names none or an unknown one. Returns how many types the
// section added. Types are never removed: a reload (a save load reads the rules
// again) updates them in place, so no pointer into the registry goes stale.
inline int load_armor_types(IniSource const &ini, std::vector<std::string> const &engine_names)
{
    Enumerable<ArmorType> &registry = registries().armor_types;
    for (std::string const &name : engine_names) {
        registry.find_or_create(name).default_index = -1;   // index i stays ArmorType i
    }
    int added = 0;
    for (std::string const &name : ini.entries("ArmorTypes")) {
        if (name == "none") continue;
        bool is_new = registry.find(name) == nullptr;
        ArmorType &type = registry.find_or_create(name);
        std::string inherit = ini.read("ArmorTypes", name);
        type.default_index = -1;
        if (!inherit.empty()) {
            ArmorType *base = registry.find(inherit);
            for (size_t i = 0; base && i < registry.size(); ++i)
                if (&registry.at(i) == base) { type.default_index = (int)i; break; }
        }
        if (is_new) ++added;
    }
    return added;
}

// Reads [AttachEffectTypes]: as upstream Phobos's Enumerable::LoadFromINIList,
// each entry's *value* names a type ("0=Haste"), whose fields are in the type's
// own section ([Haste] Duration=...), with or without the AttachEffect. prefix.
inline void load_attach_effects(IniSource const &ini)
{
    Enumerable<AttachEffectType> &registry = registries().attach_effects;
    auto field = [&](std::string const &name, char const *key) {
        std::string value = ini.read(name, std::string("AttachEffect.") + key);
        return value.empty() ? ini.read(name, key) : value;
    };
    for (std::string const &key : ini.entries("AttachEffectTypes")) {
        std::string name = ini.read("AttachEffectTypes", key);
        if (name.empty() || name == "none") continue;
        AttachEffectType &type = registry.find_or_create(name);
        type.duration = parse_int(field(name, "Duration"), type.duration);
        type.max_stack = parse_int(field(name, "MaxStack"), type.max_stack);
        type.group = parse_int(field(name, "Group"), type.group);
        type.firepower = parse_double(field(name, "FirepowerMultiplier"), type.firepower);
        type.armor = parse_double(field(name, "ArmorMultiplier"), type.armor);
        type.speed = parse_double(field(name, "SpeedMultiplier"), type.speed);
    }
}

// Reads [ShieldTypes], the same way: each entry's value names a type, whose
// fields are in its own section ([MyShield] Strength=...). A missing field
// keeps the model's default.
inline void load_shield_types(IniSource const &ini)
{
    Enumerable<ShieldType> &registry = registries().shield_types;
    auto field = [&](std::string const &name, char const *key) {
        std::string value = ini.read(name, std::string("Shield.") + key);
        return value.empty() ? ini.read(name, key) : value;
    };
    for (std::string const &key : ini.entries("ShieldTypes")) {
        std::string name = ini.read("ShieldTypes", key);
        if (name.empty() || name == "none") continue;
        ShieldType &type = registry.find_or_create(name);
        type.strength = parse_int(field(name, "Strength"), type.strength);
        type.armor = parse_double(field(name, "Armor"), type.armor);
        type.respawn = parse_int(field(name, "Respawn"), type.respawn);
        type.self_heal = parse_bool(field(name, "SelfHeal"), type.self_heal);
    }
}

}  // namespace yr_ext
