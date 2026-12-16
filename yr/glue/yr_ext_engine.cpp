// SPDX-License-Identifier: GPL-3.0-or-later
// The YR unit side of the extension layer (batches B1-B7, PHOBOS-PORT-PLAN.md):
// the C bridge from the engine to ra2_port's host side (ra2port/yr_ext_host.h).
// No C++ standard library here: with _WIN32 defined (the VC6 headers) libc++
// does not compile against bionic, so the logic lives in the host side
// (port/src/yr_ext_host.cpp) and this file only passes engine pointers and
// strings across. The call sites are fixups of the scenario and techno units.
#include "always.h"
#include "globals.h"
#include "ini.h"
#include "techno.h"
#include "warhead.h"
#include "_warhead.h"
#include "infatype.h"
#include "unittype.h"
#include "airctype.h"
#include "builtype.h"
#include "ra2port/yr_ext_host.h"

namespace {

// INIClass -> the host side's reads. The buffer is static: the host side copies
// the string before the next read.
char const *engine_read(void *context, char const *section, char const *key)
{
	static char buffer[1024];
	((INIClass *)context)->Get_String(section, key, "", buffer, sizeof(buffer));
	return buffer;
}

int engine_entries(void *context, char const *section, char const *(*emit)(void *, char const *), void *emit_context)
{
	INIClass *ini = (INIClass *)context;
	int count = 0;
	for (int i = 0, total = ini->Entry_Count(section); i < total; ++i) {
		if (char const *entry = ini->Get_Entry(section, i)) {
			emit(emit_context, entry);
			++count;
		}
	}
	return count;
}

char const *engine_armor_name(int index)
{
	return ArmorName[index] ? ArmorName[index] : "";
}

}  // namespace

void YR_Ext_Load_Rules(CCINIClass &ini)
{
	yr_ext_load_rules(engine_read, engine_entries, engine_armor_name, ARMOR_COUNT, &ini);
	for (int i = 0; i < InfantryTypes.Count(); ++i) if (InfantryTypes[i]) yr_ext_cache_type(InfantryTypes[i], InfantryTypes[i]->Name());
	for (int i = 0; i < UnitTypes.Count(); ++i) if (UnitTypes[i]) yr_ext_cache_type(UnitTypes[i], UnitTypes[i]->Name());
	for (int i = 0; i < AircraftTypes.Count(); ++i) if (AircraftTypes[i]) yr_ext_cache_type(AircraftTypes[i], AircraftTypes[i]->Name());
	for (int i = 0; i < BuildingTypes.Count(); ++i) if (BuildingTypes[i]) yr_ext_cache_type(BuildingTypes[i], BuildingTypes[i]->Name());
	for (int i = 0; i < Warheads.Count(); ++i) if (Warheads[i]) yr_ext_cache_warhead(Warheads[i], Warheads[i]->Name());
	yr_ext_source_release();
}

// The engine's warhead multiplier read through the extension: its own armor
// indices are the engine's array, the extension's are the host's table.
double YR_Ext_Warhead_Versus(WarheadTypeClass const *warhead, int armor)
{
	if (armor >= 0 && armor < ARMOR_COUNT) return warhead->Modifier[armor];
	return yr_ext_warhead_versus(warhead, armor);
}

// The extension armor index of a name, or -1 (the engine's own lookup then).
int YR_Ext_Armor_Index(char const *name)
{
	return yr_ext_armor_index(name);
}

void YR_Ext_Techno_Init(TechnoClass *techno)
{
	if (!techno) return;
	yr_ext_techno_init(techno, techno->Techno_Type_Class(), techno->Techno_Type_Class()->Name());
}

void YR_Ext_Techno_AI(TechnoClass *techno)
{
	if (techno) yr_ext_techno_ai(techno, techno->Techno_Type_Class()->Name());
}

int YR_Ext_Techno_Damage(TechnoClass *techno, TechnoClass *source, int damage)
{
	return techno ? yr_ext_techno_damage(techno, source, damage) : damage;
}

void YR_Ext_Techno_Destroy(TechnoClass *techno)
{
	if (techno) yr_ext_techno_destroy(techno);
}
