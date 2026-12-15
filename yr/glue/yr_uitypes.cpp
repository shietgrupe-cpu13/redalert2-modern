// SPDX-License-Identifier: GPL-3.0-or-later
// YR data the link closure misses: .bss in gamemd.exe (zero), or the original's
// initial value, matching the RA2 tree's twins.
#include "always.h"
#include <windows.h>
#include "objtype.h"

// gamemd.exe 0x00AC1478 / 0x00AC1480: the shape pointers FUN_005F76B0 fills and
// FUN_005F77F0 frees.
void const * ObjectTypeClass::SelectShapes = NULL;
void const * ObjectTypeClass::Pip2Shapes = NULL;

// gamemd.exe 0x00AC48C0 / 0x00AC48C4: the combo-box dropdown's active windows,
// set and cleared by OwnerDraw::ComboDropWindowHandler.
namespace OwnerDraw {
HWND ComboDropActiveDropHwnd = NULL;
HWND ComboDropActiveParentHwnd = NULL;
}

// gamemd.exe 0x00840A6C (initial byte 1): [Video] VideoBackBuffer, read by init.cpp.
namespace Game {
bool bVideoBackBuffer = true;
}

// gamemd.exe 0x00ABCDFC / 0x00ABCE00 (.bss): the record/playback team event pair
// (mainloop.cpp writes and clears them, conquer.cpp clears them at game start).
int TeamEvent = 0;
int TeamNumber = 0;
