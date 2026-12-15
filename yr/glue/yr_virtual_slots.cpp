// SPDX-License-Identifier: GPL-3.0-or-later
// YR virtual slots the tree declares but never defines, written from gamemd.exe's vtables.
#include "always.h"
#include "techno.h"
#include "vein.h"
#include "rules.h"
#include "_rules.h"

// TechnoClass::ForceCreate, YR 0x004C9150 (vtable 0x7F4960 slot 292): the original's base slot
// is a shared "return false" stub (xor eax,eax; ret); only FootClass and BuildingClass override
// it (foot.cpp:4173, building.cpp).
bool TechnoClass::ForceCreate(Coord & coord, unsigned unk)
{
	(void)coord;
	(void)unk;
	return(false);
}

// VeinholeMonsterClass::Class_Of, YR 0x0074EF00 (vtable 0x7F66A8 slot 34): gamemd does
// `mov Rule, eax; mov 0xff4(eax), eax; ret` - it returns Rule->VeinholeTypeClass unchanged,
// as the RA2 twin (vendor/ra2-rebuild/src/vein.cpp:1015) writes it. The cast is the one
// adjustment-free conversion the original made (the two class hierarchies mix header sets here).
ObjectTypeClass const * VeinholeMonsterClass::Class_Of(void) const
{
	return((ObjectTypeClass const *)Rule->VeinholeTypeClass);
}
