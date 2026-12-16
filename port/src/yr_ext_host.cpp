// SPDX-License-Identifier: GPL-3.0-or-later
// The extension layer's host side (batches B1-B7, PHOBOS-PORT-PLAN.md): the
// registries, the per-type data and the per-techno side tables, keyed by opaque
// engine pointers. The units reach it through ra2port/yr_ext_host.h (C); it is
// compiled in the host environment because the YR units define _WIN32 for the
// VC6 headers and libc++ does not compile in that configuration against bionic.
#include <cstdio>
#include <cstdlib>
#include <map>
#include <memory>
#include <string>
#include <utility>
#include <vector>

#include "ra2port/yr_ext_host.h"
#include "yr_ext.hpp"
#include "yr_ext_ini_file.hpp"
#include "yr_ext_map.hpp"
#include "yr_ext_registry.hpp"
#include "yr_warhead.hpp"

namespace {

// The engine's INI through the units' callbacks, with the overlay file (the
// extension-only sections of RA2_NATIVE_EXT_INI) asked first.
class EngineIniSource : public yr_ext::IniSource {
public:
    EngineIniSource(yr_ext_read_fn read, yr_ext_entries_fn entries, void *context, yr_ext::IniSource const *overlay)
        : read_(read), entries_(entries), context_(context), overlay_(overlay) {}
    std::string read(std::string const &section, std::string const &key) const override
    {
        if (overlay_) {
            std::string value = overlay_->read(section, key);
            if (!value.empty()) return value;
        }
        char const *value = read_(context_, section.c_str(), key.c_str());
        return value ? value : std::string();
    }
    std::vector<std::string> entries(std::string const &section) const override
    {
        std::vector<std::string> names;
        entries_(context_, section.c_str(),
                 [](void *list, char const *name) -> char const * {
                     ((std::vector<std::string> *)list)->push_back(name ? name : "");
                     return name;
                 },
                 &names);
        if (overlay_)
            for (std::string const &name : overlay_->entries(section)) {
                bool seen = false;
                for (std::string const &had : names) if (had == name) seen = true;
                if (!seen) names.push_back(name);
            }
        return names;
    }

private:
    yr_ext_read_fn read_;
    yr_ext_entries_fn entries_;
    void *context_;
    yr_ext::IniSource const *overlay_;
};

// The extension layer is opt-in (PLAN2.md P1): nothing is allocated, logged or
// changed unless RA2_NATIVE_EXTENSIONS asks for it (on Android through the
// ra2_env extra; a mod profile sets it later). Off by default.
bool ext_enabled()
{
    static bool enabled = [] {
        char const *env = std::getenv("RA2_NATIVE_EXTENSIONS");
        if (!env || !env[0]) return false;
        char first = (char)std::tolower((unsigned char)env[0]);
        return first == '1' || first == 'y' || first == 't' || first == 'o';
    }();
    return enabled;
}

// The frequent diagnostics (every object created, every hit) are opt-in:
// RA2_NATIVE_EXT_LOG=1, on Android through the ra2_env extra. The summary of a
// rules load always prints (it is one line each, once per scenario).
bool ext_log_enabled()
{
    static bool enabled = std::getenv("RA2_NATIVE_EXT_LOG") != nullptr;
    return enabled;
}

// The overlay file, and the source of the current rules load (kept for the
// per-type caching that follows it).
yr_ext::IniFile &overlay()
{
    static yr_ext::IniFile file;
    return file;
}
std::unique_ptr<EngineIniSource> &rules_source()
{
    static std::unique_ptr<EngineIniSource> source;
    return source;
}

// The effects each techno type attaches on creation ([MTNK] AttachEffect.AttachTypes).
std::map<void const *, std::vector<yr_ext::AttachEffectType *>> &type_effects()
{
    static std::map<void const *, std::vector<yr_ext::AttachEffectType *>> all;
    return all;
}

// The effects on each techno, keyed by the object's pointer and freed with it.
yr_ext::ExtMap<void *, yr_ext::AttachEffectList> &techno_effects()
{
    static yr_ext::ExtMap<void *, yr_ext::AttachEffectList> all;
    return all;
}

// The shield type each techno type names ([MTNK] ShieldType=).
std::map<void const *, yr_ext::ShieldType const *> &type_shields()
{
    static std::map<void const *, yr_ext::ShieldType const *> all;
    return all;
}

// Each warhead type's Versus values beyond the engine's armor types.
std::map<void const *, yr_ext::VersusTable> &warhead_versus()
{
    static std::map<void const *, yr_ext::VersusTable> all;
    return all;
}

// How many armor types the engine has (the extension's start at this index).
int &engine_armor_count()
{
    static int count = 0;
    return count;
}

// Each techno's shield (points left, respawn timer), keyed by its pointer.
yr_ext::ExtMap<void *, yr_ext::Shield> &techno_shields()
{
    static yr_ext::ExtMap<void *, yr_ext::Shield> all;
    return all;
}

}  // namespace

void yr_ext_load_rules(yr_ext_read_fn read, yr_ext_entries_fn entries,
                       yr_ext_armor_name_fn armor_name, int armor_count, void *context)
{
    if (!ext_enabled()) {
        yr_ext_source_release();
        return;
    }
    // The registry's type objects persist across loads (a save load reads the
    // rules again), so the live per-techno tables stay valid; the per-type
    // caches are read again for each type below. Warheads are recreated by the
    // engine, so their cached tables go.
    type_effects().clear();
    type_shields().clear();
    warhead_versus().clear();
    engine_armor_count() = armor_count;
    overlay().clear();
    if (char const *path = std::getenv("RA2_NATIVE_EXT_INI")) {
        if (!overlay().load(path)) std::fprintf(stderr, "ext: cannot read %s\n", path);
    }
    rules_source() = std::make_unique<EngineIniSource>(read, entries, context,
                                                      overlay().empty() ? nullptr : &overlay());
    yr_ext::IniSource const &ini = *rules_source();

    std::vector<std::string> engine_names;
    for (int i = 0; i < armor_count; ++i) {
        char const *name = armor_name(i);
        engine_names.push_back(name ? name : "");
    }
    int added = yr_ext::load_armor_types(ini, engine_names);
    yr_ext::load_attach_effects(ini);
    yr_ext::load_shield_types(ini);

    // The registries as loaded: the counts and what the INI added (the device
    // test reads these lines).
    yr_ext::Enumerable<yr_ext::ArmorType> const &armor = yr_ext::registries().armor_types;
    std::fprintf(stderr, "ext: armor types %d (%d from [ArmorTypes]", (int)armor.size(), added);
    for (size_t i = engine_names.size(); i < armor.size(); ++i) {
        std::fprintf(stderr, ", %s->%d", armor.at(i).name.c_str(), armor.at(i).default_index);
    }
    std::fprintf(stderr, ")\n");
    std::fprintf(stderr, "ext: attach effect types %d", (int)yr_ext::registries().attach_effects.size());
    for (size_t i = 0; i < yr_ext::registries().attach_effects.size(); ++i) {
        yr_ext::AttachEffectType const &type = yr_ext::registries().attach_effects.at(i);
        std::fprintf(stderr, "%s%s(%d frames, armor x%.2f)",
                     i ? ", " : " (", type.name.c_str(), type.duration, type.armor);
    }
    std::fprintf(stderr, ")\n");
    std::fprintf(stderr, "ext: shield types %d\n", (int)yr_ext::registries().shield_types.size());
}

void yr_ext_cache_type(void const *type_key, char const *type_name)
{
    if (!type_key || !type_name || !rules_source()) return;
    std::vector<yr_ext::AttachEffectType *> list;
    for (std::string const &name : yr_ext::split_names(rules_source()->read(type_name, "AttachEffect.AttachTypes"))) {
        if (yr_ext::AttachEffectType *at = yr_ext::registries().attach_effects.find(name)) {
            list.push_back(at);
        } else {
            std::fprintf(stderr, "ext: %s attaches unknown effect %s\n", type_name, name.c_str());
        }
    }
    if (!list.empty()) type_effects()[type_key] = std::move(list);
    std::string shield_name = rules_source()->read(type_name, "ShieldType");
    if (yr_ext::ShieldType const *shield = yr_ext::registries().shield_types.find(shield_name)) {
        type_shields()[type_key] = shield;
    }
}

void yr_ext_cache_warhead(void const *warhead_key, char const *warhead_name)
{
    if (!warhead_key || !warhead_name || !rules_source()) return;
    yr_ext::load_versus(*rules_source(), warhead_name, warhead_versus()[warhead_key]);
}

int yr_ext_armor_index(char const *name)
{
    if (!ext_enabled() || !name) return -1;
    yr_ext::Enumerable<yr_ext::ArmorType> const &armor = yr_ext::registries().armor_types;
    for (size_t i = 0; i < armor.size(); ++i)
        if (yr_ext::same_name(armor.at(i).name, name))
            return (int)i >= engine_armor_count() ? (int)i : -1;
    return -1;
}

double yr_ext_warhead_versus(void const *warhead, int armor)
{
    if (!ext_enabled()) return 1.0;
    auto found = warhead_versus().find(warhead);
    return found == warhead_versus().end() ? 1.0 : found->second.at(armor);
}

void yr_ext_source_release(void)
{
    rules_source().reset();
}

void yr_ext_techno_init(void *techno, void const *type_key, char const *type_name)
{
    if (!ext_enabled() || !techno) return;
    if (auto type = type_effects().find(type_key); type != type_effects().end()) {
        yr_ext::AttachEffectList &list = techno_effects().find_or_make(techno);
        for (yr_ext::AttachEffectType *effect : type->second) list.attach(effect);
        if (ext_log_enabled())
            std::fprintf(stderr, "ext: %s created with %d attach effect(s)\n",
                         type_name ? type_name : "?", list.count());
    }
    if (auto shield = type_shields().find(type_key); shield != type_shields().end()) {
        // Init can run again on an object (a limbo cycle): an existing shield keeps its state.
        yr_ext::Shield *at = techno_shields().find(techno);
        if (!at) {
            at = &techno_shields().find_or_make(techno);
            at->set(shield->second);
            if (ext_log_enabled())
                std::fprintf(stderr, "ext: %s created with shield %s (%d)\n",
                             type_name ? type_name : "?", shield->second->name.c_str(), at->current);
        }
    }
}

void yr_ext_techno_ai(void *techno, char const *type_name)
{
    if (!ext_enabled()) return;
    if (yr_ext::AttachEffectList *list = techno_effects().find(techno)) {
        int before = list->count();
        list->update();
        if (list->count() != before && ext_log_enabled()) {
            std::fprintf(stderr, "ext: %s has %d attach effect(s)\n",
                         type_name ? type_name : "?", list->count());
        }
        if (list->count() == 0) techno_effects().erase(techno);
    }
    if (yr_ext::Shield *shield = techno_shields().find(techno)) {
        int before = shield->current;
        shield->update();
        if (shield->current != before && ext_log_enabled()) {
            std::fprintf(stderr, "ext: %s shield %s %d -> %d\n",
                         type_name ? type_name : "?", shield->type ? shield->type->name.c_str() : "?", before, shield->current);
        }
    }
}

int yr_ext_techno_damage(void *techno, void *source, int damage)
{
    if (!ext_enabled() || damage <= 0) return damage;
    // The attacker's firepower first (an AttachEffect on the firing techno).
    if (source) {
        if (yr_ext::AttachEffectList *attacker = techno_effects().find(source)) {
            double firepower = attacker->firepower();
            if (firepower != 1.0) {
                int scaled = (int)(damage * firepower);
                if (scaled < 0) scaled = 0;
                if (ext_log_enabled()) std::fprintf(stderr, "ext: firepower x%.2f: %d -> %d\n", firepower, damage, scaled);
                damage = scaled;
            }
        }
    }
    // A shield takes the hit next: what it does not absorb carries on.
    if (yr_ext::Shield *shield = techno_shields().find(techno)) {
        if (shield->active()) {
            int left = shield->absorb(damage);
            if (ext_log_enabled())
                std::fprintf(stderr, "ext: shield %s absorbed %d: %d hp left, %d through\n",
                             shield->type->name.c_str(), damage - left, shield->current, left);
            damage = left;
            if (damage <= 0) return 0;
        }
    }
    // Then the AttachEffect armor multipliers.
    yr_ext::AttachEffectList *list = techno_effects().find(techno);
    if (!list) return damage;
    double armor = list->armor();
    if (armor == 1.0) return damage;
    int scaled = (int)(damage * armor);
    if (scaled < 0) scaled = 0;
    if (ext_log_enabled()) std::fprintf(stderr, "ext: armor x%.2f: %d -> %d\n", armor, damage, scaled);
    return scaled;
}

void yr_ext_techno_destroy(void *techno)
{
    if (!techno) return;
    techno_effects().erase(techno);
    techno_shields().erase(techno);
}
