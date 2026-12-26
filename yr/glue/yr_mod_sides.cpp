// SPDX-License-Identifier: GPL-3.0-or-later
// Generic Ares extra-side defaults (4th+ sides: Crew, Technician,
// DefaultDisguise, SurvivorDivisor, AI.BaseDefenses, Sidebar.*) and country
// AI.PowerPlants= selection with ParentCountry inheritance.
// Pure C storage (no C++ STL headers) because yr_units_objs defines WIN32
// under NDK libc++.
#include "always.h"
#include "globals.h"
#include "ini.h"
#include "ccini.h"
#include "side.h"
#include "_rules.h"
#include "rules.h"
#include "builtype.h"
#include "infatype.h"
#include "unittype.h"
#include "airctype.h"
#include "animtype.h"
#include "object.h"
#include "house.h"
#include "houstype.h"
#include "scenario.h"
#include "vox.h"
#include "yr_mod_sides_helpers.hpp"

#include <stdio.h>
#include <string.h>

extern "C" int ra2port_mod_active();

namespace {

static const int kMaxSides = 16;
static const int kMaxCountries = 64;
static const int kMaxDefenses = 32;
static const int kMaxPowerPlants = 16;
static const int kMaxParaDrop = 16;
static const int kMaxEvaTags = 16;
static const int kMaxEvaEntries = 256;

struct ParaDropData {
    int inf_ids[kMaxParaDrop];
    int num[kMaxParaDrop];
    int count;
    bool has_list;
    int aircraft_id;       // -1 unset/cleared
    bool has_aircraft;
    AnimTypeClass const *parachute;
    bool has_parachute;
};

struct SideExtData {
    bool initialized;
    InfantryTypeClass const *crew;
    bool has_crew;
    InfantryTypeClass const *technician;
    bool has_technician;
    InfantryTypeClass const *disguise;
    bool has_disguise;
    int survivor_divisor;
    bool has_survivor_divisor;
    TypeList<BuildingTypeClass const *> base_defenses;
    bool has_base_defenses;
    int base_defense_counts[3];
    int base_defense_count_len;
    bool has_base_defense_counts;
    int sidebar_mix_index;
    bool has_sidebar_mix_index;
    bool sidebar_yuri_names;
    bool has_sidebar_yuri_names;
    int eva_tag_index;     // -1 unset, 0..2 builtin, 3+ custom (3 + idx)
    bool has_eva_tag;
    ParaDropData paradrop;
};

struct CountryPowerPlants {
    BuildingTypeClass const *plants[kMaxPowerPlants];
    int count;
    bool has_override;
    ParaDropData paradrop;
};

struct CustomEvaEntry {
    char name[48];
    char files[kMaxEvaTags][9];
};

SideExtData g_sides[kMaxSides];
CountryPowerPlants g_power_plants[kMaxCountries];

char g_eva_tags[kMaxEvaTags][32];
int g_eva_tag_count = 0;
CustomEvaEntry g_eva_entries[kMaxEvaEntries];
int g_eva_entry_count = 0;

int find_eva_tag_index(char const *tag)
{
    if (!tag || !*tag) return -1;
    for (int i = 0; i < g_eva_tag_count; ++i) {
        if (yr_mod_sides::equals_icase(g_eva_tags[i], tag)) {
            return 3 + i;
        }
    }
    int builtin = yr_mod_sides::builtin_eva_tag_index(tag);
    return builtin;
}

void read_paradrop_keys(CCINIClass const &ini, char const *section, ParaDropData &pd)
{
    char buf[1024];
    if (ini.Is_Present(section, "ParaDrop.Aircraft")) {
        buf[0] = '\0';
        ini.Get_String(section, "ParaDrop.Aircraft", "", buf, sizeof(buf));
        if (buf[0]) {
            if (yr_mod_sides::is_clear_token(buf)) {
                pd.aircraft_id = -1;
                pd.has_aircraft = true;
            } else {
                AircraftType at = AircraftTypeClass::From_Name(buf);
                if (at != AIRCRAFT_NONE) {
                    pd.aircraft_id = (int)at;
                    pd.has_aircraft = true;
                }
            }
        }
    }
    if (ini.Is_Present(section, "Parachute.Anim")) {
        buf[0] = '\0';
        ini.Get_String(section, "Parachute.Anim", "", buf, sizeof(buf));
        if (buf[0]) {
            if (yr_mod_sides::is_clear_token(buf)) {
                pd.parachute = NULL;
                pd.has_parachute = true;
            } else {
                int aidx = AnimTypeClass::From_Name(buf);
                if (aidx >= 0 && aidx < AnimTypes.Count() && AnimTypes[aidx]) {
                    pd.parachute = AnimTypes[aidx];
                    pd.has_parachute = true;
                }
            }
        }
    }
    if (ini.Is_Present(section, "ParaDrop.Types")) {
        buf[0] = '\0';
        ini.Get_String(section, "ParaDrop.Types", "", buf, sizeof(buf));
        if (buf[0]) {
            pd.count = 0;
            pd.has_list = true;
            if (!yr_mod_sides::is_clear_token(buf)) {
                char tokens[kMaxParaDrop][48];
                int n = yr_mod_sides::split_csv(buf, tokens, kMaxParaDrop);
                for (int t = 0; t < n; ++t) {
                    int id = -1;
                    for (int k = 0; k < InfantryTypes.Count(); ++k) {
                        if (InfantryTypes[k] && stricmp(InfantryTypes[k]->Name(), tokens[t]) == 0) {
                            id = InfantryTypes[k]->HeapID;
                            break;
                        }
                    }
                    if (id >= 0 && pd.count < kMaxParaDrop) {
                        pd.inf_ids[pd.count] = id;
                        pd.num[pd.count] = 0;
                        pd.count++;
                    }
                }
            }
        }
    }
    if (ini.Is_Present(section, "ParaDrop.Num")) {
        buf[0] = '\0';
        ini.Get_String(section, "ParaDrop.Num", "", buf, sizeof(buf));
        if (buf[0]) {
            int parsed[kMaxParaDrop];
            int n = yr_mod_sides::parse_int_csv(buf, parsed, kMaxParaDrop);
            if (n != pd.count) {
                pd.count = 0;
            } else {
                for (int k = 0; k < n; ++k) pd.num[k] = parsed[k];
            }
        }
    }
}

InfantryTypeClass const *find_infantry(char const *name)
{
    if (!name || !*name) return NULL;
    for (int i = 0; i < InfantryTypes.Count(); ++i) {
        if (InfantryTypes[i] && stricmp(InfantryTypes[i]->Name(), name) == 0) {
            return InfantryTypes[i];
        }
    }
    return NULL;
}

BuildingTypeClass const *find_building(char const *name)
{
    if (!name || !*name) return NULL;
    for (int i = 0; i < BuildingTypes.Count(); ++i) {
        if (BuildingTypes[i] && stricmp(BuildingTypes[i]->Name(), name) == 0) {
            return BuildingTypes[i];
        }
    }
    return NULL;
}

void read_inf_key(CCINIClass const &ini, char const *section, char const *key,
                  InfantryTypeClass const **slot, bool *has_flag)
{
    if (!ini.Is_Present(section, key)) return;
    char buf[128];
    buf[0] = '\0';
    ini.Get_String(section, key, "", buf, sizeof(buf));
    if (!buf[0]) return;
    if (yr_mod_sides::is_clear_token(buf)) {
        *slot = NULL;
        *has_flag = true;
        return;
    }
    InfantryTypeClass const *inf = find_infantry(buf);
    if (inf) {
        *slot = inf;
        *has_flag = true;
    }
}

}  // namespace

void Yr_Mod_Sides_Read_INI(CCINIClass const &ini)
{
    if (!ra2port_mod_active()) return;
    char buf[2048];
    int count = Sides.Count();
    if (count > kMaxSides) count = kMaxSides;
    for (int i = 0; i < count; ++i) {
        SideClass *side = Sides[i];
        if (!side) continue;
        char const *section = side->Name();
        if (!section || !*section) continue;
        SideExtData &sd = g_sides[i];
        sd.initialized = true;

        read_inf_key(ini, section, "Crew", &sd.crew, &sd.has_crew);
        read_inf_key(ini, section, "Technician", &sd.technician, &sd.has_technician);
        read_inf_key(ini, section, "DefaultDisguise", &sd.disguise, &sd.has_disguise);

        if (ini.Is_Present(section, "SurvivorDivisor")) {
            sd.survivor_divisor = ini.Get_Int(section, "SurvivorDivisor", sd.survivor_divisor);
            sd.has_survivor_divisor = true;
        }
        if (ini.Is_Present(section, "Sidebar.MixFileIndex")) {
            sd.sidebar_mix_index = ini.Get_Int(section, "Sidebar.MixFileIndex", sd.sidebar_mix_index);
            sd.has_sidebar_mix_index = true;
        }
        if (ini.Is_Present(section, "Sidebar.YuriFileNames")) {
            sd.sidebar_yuri_names = ini.Get_Bool(section, "Sidebar.YuriFileNames", sd.sidebar_yuri_names);
            sd.has_sidebar_yuri_names = true;
        }
        if (ini.Is_Present(section, "EVA.Tag")) {
            buf[0] = '\0';
            ini.Get_String(section, "EVA.Tag", "", buf, sizeof(buf));
            if (buf[0]) {
                if (yr_mod_sides::is_clear_token(buf)) {
                    int idx = find_eva_tag_index(buf);
                    sd.eva_tag_index = idx >= 0 ? idx : -1;
                    sd.has_eva_tag = true;
                } else {
                    int idx = find_eva_tag_index(buf);
                    if (idx >= 0) {
                        sd.eva_tag_index = idx;
                        sd.has_eva_tag = true;
                    }
                }
            }
        }
        read_paradrop_keys(ini, section, sd.paradrop);
        if (ini.Is_Present(section, "AI.BaseDefenseCounts")) {
            buf[0] = '\0';
            ini.Get_String(section, "AI.BaseDefenseCounts", "", buf, sizeof(buf));
            if (buf[0]) {
                if (yr_mod_sides::is_default_token(buf)) {
                    sd.base_defense_count_len = 0;
                    sd.has_base_defense_counts = false;
                } else {
                    int parsed[3] = {0, 0, 0};
                    int n = yr_mod_sides::parse_defense_counts(buf, parsed);
                    if (n > 0) {
                        for (int k = 0; k < 3; ++k) {
                            sd.base_defense_counts[k] = (k < n) ? parsed[k] : parsed[n - 1];
                        }
                        sd.base_defense_count_len = n;
                        sd.has_base_defense_counts = true;
                    }
                }
            }
        }
        if (ini.Is_Present(section, "AI.BaseDefenses")) {
            buf[0] = '\0';
            ini.Get_String(section, "AI.BaseDefenses", "", buf, sizeof(buf));
            if (buf[0]) {
                if (yr_mod_sides::is_default_token(buf)) {
                    sd.base_defenses.Clear();
                    sd.has_base_defenses = false;
                } else {
                    sd.base_defenses.Clear();
                    if (!yr_mod_sides::is_clear_token(buf)) {
                        char tokens[kMaxDefenses][48];
                        int n = yr_mod_sides::split_csv(buf, tokens, kMaxDefenses);
                        for (int t = 0; t < n; ++t) {
                            BuildingTypeClass const *b = find_building(tokens[t]);
                            if (b) sd.base_defenses.Add(b);
                        }
                    }
                    sd.has_base_defenses = true;
                }
            }
        }
    }
}

void Yr_Mod_Country_Read_PowerPlants(HouseTypeClass *ht, CCINIClass const &ini)
{
    if (!ra2port_mod_active() || !ht) return;
    int idx = static_cast<int>(ht->House);
    if (idx < 0 || idx >= kMaxCountries) return;
    CountryPowerPlants &cp = g_power_plants[idx];

    // Inherit from ParentCountry before applying the country's own override.
    if (ht->ParentCountry && *ht->ParentCountry && !cp.has_override) {
        int pidx = static_cast<int>(HouseTypeClass::From_Name(ht->ParentCountry));
        if (pidx >= 0 && pidx < kMaxCountries && pidx != idx) {
            if (g_power_plants[pidx].count > 0) {
                cp.count = g_power_plants[pidx].count;
                memcpy(cp.plants, g_power_plants[pidx].plants, sizeof(cp.plants));
            }
            if (!cp.paradrop.has_list && g_power_plants[pidx].paradrop.has_list) {
                cp.paradrop.count = g_power_plants[pidx].paradrop.count;
                memcpy(cp.paradrop.inf_ids, g_power_plants[pidx].paradrop.inf_ids, sizeof(cp.paradrop.inf_ids));
                memcpy(cp.paradrop.num, g_power_plants[pidx].paradrop.num, sizeof(cp.paradrop.num));
                cp.paradrop.has_list = true;
            }
            if (!cp.paradrop.has_aircraft && g_power_plants[pidx].paradrop.has_aircraft) {
                cp.paradrop.aircraft_id = g_power_plants[pidx].paradrop.aircraft_id;
                cp.paradrop.has_aircraft = true;
            }
            if (!cp.paradrop.has_parachute && g_power_plants[pidx].paradrop.has_parachute) {
                cp.paradrop.parachute = g_power_plants[pidx].paradrop.parachute;
                cp.paradrop.has_parachute = true;
            }
        }
    }

    char const *section = ht->Name();
    if (!section || !*section) return;
    read_paradrop_keys(ini, section, cp.paradrop);
    if (!ini.Is_Present(section, "AI.PowerPlants")) return;
    char buf[1024];
    buf[0] = '\0';
    ini.Get_String(section, "AI.PowerPlants", "", buf, sizeof(buf));
    if (!buf[0]) return;

    cp.count = 0;
    cp.has_override = true;
    if (yr_mod_sides::is_clear_token(buf)) return;
    char tokens[kMaxPowerPlants][48];
    int n = yr_mod_sides::split_csv(buf, tokens, kMaxPowerPlants);
    for (int t = 0; t < n && cp.count < kMaxPowerPlants; ++t) {
        BuildingTypeClass const *b = find_building(tokens[t]);
        if (b) cp.plants[cp.count++] = b;
    }
}

BuildingTypeClass const *Yr_Mod_Country_Pick_PowerPlant(HouseClass *house)
{
    if (!house || !Rule) return NULL;
    BuildingTypeClass const *candidates[kMaxPowerPlants];
    int count = 0;

    int cidx = house->Class ? static_cast<int>(house->Class->House) : -1;
    if (cidx >= 0 && cidx < kMaxCountries && g_power_plants[cidx].count > 0) {
        for (int i = 0; i < g_power_plants[cidx].count && count < kMaxPowerPlants; ++i) {
            if (g_power_plants[cidx].plants[i]) candidates[count++] = g_power_plants[cidx].plants[i];
        }
    }
    if (count == 0) {
        int act = house->ActLike;
        if (act == 0) {
            if (Rule->GDIPowerPlant) candidates[count++] = Rule->GDIPowerPlant;
        } else if (act == 1) {
            if (Rule->NodRegularPower) candidates[count++] = Rule->NodRegularPower;
            if (Rule->NodAdvancedPower) candidates[count++] = Rule->NodAdvancedPower;
        } else if (act == 2) {
            if (Rule->ThirdPowerPlant) candidates[count++] = Rule->ThirdPowerPlant;
        } else {
            // Safe fallback for 4th+ sides without explicit AI.PowerPlants=
            if (Rule->GDIPowerPlant) candidates[count++] = Rule->GDIPowerPlant;
            else if (Rule->NodRegularPower) candidates[count++] = Rule->NodRegularPower;
            else if (Rule->ThirdPowerPlant) candidates[count++] = Rule->ThirdPowerPlant;
        }
    }
    if (count == 0) return NULL;

    BuildingTypeClass const *buildable[kMaxPowerPlants];
    int bcount = 0;
    for (int i = 0; i < count; ++i) {
        if (house->Can_Build(candidates[i], false, false) != 0) {
            buildable[bcount++] = candidates[i];
        }
    }
    if (bcount == 1) return buildable[0];
    if (bcount > 1) {
        int pick = Scen ? Scen->RandomNumber(0, bcount - 1) : 0;
        if (pick < 0 || pick >= bcount) pick = 0;
        return buildable[pick];
    }
    return candidates[0];
}

TypeList<BuildingTypeClass const *> *Yr_Mod_Side_Base_Defenses(int side)
{
    if (!ra2port_mod_active() || !Rule) return NULL;
    if (side >= 0 && side < kMaxSides && g_sides[side].has_base_defenses) {
        return &g_sides[side].base_defenses;
    }
    if (side == 0) return &Rule->AlliedBaseDefenses;
    if (side == 1) return &Rule->SovietBaseDefenses;
    if (side == 2) return &Rule->ThirdBaseDefenses;
    return &Rule->AlliedBaseDefenses;
}

InfantryTypeClass const *Yr_Mod_Side_Crew(int side)
{
    if (!Rule) return NULL;
    if (side >= 0 && side < kMaxSides && g_sides[side].has_crew) {
        return g_sides[side].crew;
    }
    if (side == 0) return Rule->AlliedCrew;
    if (side == 1) return Rule->SovietCrew;
    if (side == 2) return Rule->ThirdCrew;
    return Rule->AlliedCrew;
}

InfantryTypeClass const *Yr_Mod_Side_Technician(int side)
{
    if (!Rule) return NULL;
    if (side >= 0 && side < kMaxSides && g_sides[side].has_technician) {
        return g_sides[side].technician;
    }
    return Rule->Technician;
}

int Yr_Mod_Side_Base_Defense_Count(int side, int difficulty)
{
    if (!Rule) return 0;
    int d = (difficulty < 0) ? 0 : (difficulty > 2 ? 2 : difficulty);
    if (side >= 0 && side < kMaxSides && g_sides[side].has_base_defense_counts) {
        return g_sides[side].base_defense_counts[d];
    }
    TypeList<int> const *list = &Rule->AlliedBaseDefenseCounts;
    if (side == 1) list = &Rule->SovietBaseDefenseCounts;
    else if (side == 2) list = &Rule->ThirdBaseDefenseCounts;
    if (d < list->Count()) return (*list)[d];
    return list->Count() > 0 ? (*list)[list->Count() - 1] : 0;
}

void Yr_Mod_EVA_Read_Types(INIClass const &ini)
{
    if (!ra2port_mod_active()) return;
    g_eva_tag_count = 0;
    g_eva_entry_count = 0;
    char const *const SEC = "EVATypes";
    if (!ini.Is_Present(SEC)) return;
    int n = ini.Entry_Count(SEC);
    for (int i = 0; i < n && g_eva_tag_count < kMaxEvaTags; ++i) {
        char const *key = ini.Get_Entry(SEC, i);
        if (!key) continue;
        char buf[32];
        buf[0] = '\0';
        ini.Get_String(SEC, key, "", buf, sizeof(buf));
        if (!buf[0]) continue;
        bool dup = (yr_mod_sides::builtin_eva_tag_index(buf) >= 0);
        for (int k = 0; k < g_eva_tag_count && !dup; ++k) {
            if (yr_mod_sides::equals_icase(g_eva_tags[k], buf)) dup = true;
        }
        if (!dup) {
            strncpy(g_eva_tags[g_eva_tag_count], buf, sizeof(g_eva_tags[0]) - 1);
            g_eva_tags[g_eva_tag_count][sizeof(g_eva_tags[0]) - 1] = '\0';
            g_eva_tag_count++;
        }
    }
}

void Yr_Mod_EVA_Read_Entry(char const *name, INIClass const &ini)
{
    if (!ra2port_mod_active() || !name || !*name || g_eva_tag_count <= 0) return;
    if (!ini.Is_Present(name)) return;
    int slot = -1;
    for (int i = 0; i < g_eva_entry_count; ++i) {
        if (yr_mod_sides::equals_icase(g_eva_entries[i].name, name)) {
            slot = i;
            break;
        }
    }
    if (slot < 0) {
        if (g_eva_entry_count >= kMaxEvaEntries) return;
        slot = g_eva_entry_count++;
        memset(&g_eva_entries[slot], 0, sizeof(g_eva_entries[slot]));
        strncpy(g_eva_entries[slot].name, name, sizeof(g_eva_entries[slot].name) - 1);
    }
    char buf[64];
    for (int t = 0; t < g_eva_tag_count; ++t) {
        buf[0] = '\0';
        ini.Get_String(name, g_eva_tags[t], "", buf, sizeof(buf));
        if (buf[0]) {
            yr_mod_sides::copy_eva_filename(buf, g_eva_entries[slot].files[t]);
        }
    }
}

char const *Yr_Mod_EVA_Get_Filename(VoxClass const *vox, int side_index)
{
    if (!vox) return "";
    if (side_index == 0) return vox->Files[2];
    if (side_index == 1) return vox->Files[1];
    if (side_index == 2) return vox->Files[0];
    if (ra2port_mod_active() && side_index >= 0 && side_index < kMaxSides && g_sides[side_index].has_eva_tag) {
        int tag = g_sides[side_index].eva_tag_index;
        if (tag == 0) return vox->Files[2];
        if (tag == 1) return vox->Files[1];
        if (tag == 2) return vox->Files[0];
        if (tag >= 3 && (tag - 3) < g_eva_tag_count) {
            int t = tag - 3;
            for (int i = 0; i < g_eva_entry_count; ++i) {
                if (yr_mod_sides::equals_icase(g_eva_entries[i].name, vox->Name)) {
                    return g_eva_entries[i].files[t];
                }
            }
            return "";
        }
    }
    return vox->Files[2];
}

int Yr_Mod_ParaDrop_Aircraft(HouseClass const *house, int fallback_plane)
{
    if (!ra2port_mod_active() || !house || !house->Class) return fallback_plane;
    int cidx = (int)house->Class->House;
    if (cidx >= 0 && cidx < kMaxCountries && g_power_plants[cidx].paradrop.has_aircraft) {
        return g_power_plants[cidx].paradrop.aircraft_id;
    }
    int sidx = house->Class->Side;
    if (sidx >= 0 && sidx < kMaxSides && g_sides[sidx].paradrop.has_aircraft) {
        return g_sides[sidx].paradrop.aircraft_id;
    }
    return fallback_plane;
}

int Yr_Mod_ParaDrop_Has_Override(HouseClass const *house)
{
    if (!ra2port_mod_active() || !house || !house->Class) return 0;
    int cidx = (int)house->Class->House;
    if (cidx >= 0 && cidx < kMaxCountries && g_power_plants[cidx].paradrop.has_list) return 1;
    int sidx = house->Class->Side;
    if (sidx >= 0 && sidx < kMaxSides && g_sides[sidx].paradrop.has_list) return 1;
    return 0;
}

int Yr_Mod_ParaDrop_Count(HouseClass const *house)
{
    if (!ra2port_mod_active() || !house || !house->Class) return 0;
    int cidx = (int)house->Class->House;
    if (cidx >= 0 && cidx < kMaxCountries && g_power_plants[cidx].paradrop.has_list) {
        return g_power_plants[cidx].paradrop.count;
    }
    int sidx = house->Class->Side;
    if (sidx >= 0 && sidx < kMaxSides && g_sides[sidx].paradrop.has_list) {
        return g_sides[sidx].paradrop.count;
    }
    return 0;
}

int Yr_Mod_ParaDrop_Item(HouseClass const *house, int index, int *out_inf, int *out_num)
{
    if (!ra2port_mod_active() || !house || !house->Class || index < 0 || !out_inf || !out_num) return 0;
    ParaDropData const *pd = NULL;
    int cidx = (int)house->Class->House;
    if (cidx >= 0 && cidx < kMaxCountries && g_power_plants[cidx].paradrop.has_list) {
        pd = &g_power_plants[cidx].paradrop;
    } else {
        int sidx = house->Class->Side;
        if (sidx >= 0 && sidx < kMaxSides && g_sides[sidx].paradrop.has_list) {
            pd = &g_sides[sidx].paradrop;
        }
    }
    if (!pd || index >= pd->count) return 0;
    *out_inf = pd->inf_ids[index];
    *out_num = pd->num[index];
    return 1;
}

AnimTypeClass const *Yr_Mod_Parachute_Anim(ObjectClass const *obj, AnimTypeClass const *fallback)
{
    if (!ra2port_mod_active() || !obj) return fallback;
    HouseClass *house = obj->Owner_HouseClass();
    if (!house || !house->Class) return fallback;
    int cidx = (int)house->Class->House;
    if (cidx >= 0 && cidx < kMaxCountries && g_power_plants[cidx].paradrop.has_parachute &&
        g_power_plants[cidx].paradrop.parachute) {
        return g_power_plants[cidx].paradrop.parachute;
    }
    int sidx = house->Class->Side;
    if (sidx >= 0 && sidx < kMaxSides && g_sides[sidx].paradrop.has_parachute &&
        g_sides[sidx].paradrop.parachute) {
        return g_sides[sidx].paradrop.parachute;
    }
    return fallback;
}

int Yr_Mod_Side_Sidebar_Mix_Index(int side_index)
{
    if (ra2port_mod_active() && side_index >= 0 && side_index < kMaxSides) {
        if (g_sides[side_index].has_sidebar_mix_index && g_sides[side_index].sidebar_mix_index > 0) {
            return g_sides[side_index].sidebar_mix_index;
        }
        if (side_index >= 3) {
            return 1;
        }
    }
    if (side_index == 2) return 2;
    return (side_index >= 0 && side_index < 2) ? (side_index + 1) : 1;
}

int Yr_Mod_Side_Yuri_File_Names(int side_index)
{
    if (ra2port_mod_active() && side_index >= 0 && side_index < kMaxSides) {
        if (g_sides[side_index].has_sidebar_yuri_names) {
            return g_sides[side_index].sidebar_yuri_names ? 1 : 0;
        }
    }
    return side_index == 2 ? 1 : 0;
}
