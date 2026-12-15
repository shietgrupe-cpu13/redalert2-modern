// SPDX-License-Identifier: GPL-3.0-or-later
// MSTextLayout is the original's BinkHandle: msanim.h gives it only char Data[0x34],
// the size of the 32-bit BinkHandle, and the five methods the link misses are
// BinkHandle's (gamemd.exe 0x004326C0 ctor, 0x00432700 dtor, 0x00432AB0 Set_Position,
// 0x00432C50 FUN_00432C50, 0x00433040 Render_Frame; vendor/ra2-decomp/src/bfiofile2.cpp).
// Natively BinkHandle is larger than 0x34 bytes on LP64, so the opaque storage holds
// a pointer to a heap BinkHandle instead of the object itself.
#include "always.h"
#include "msanim.h"
#include "movies.h"
#include "surface.h"

MSTextLayout::MSTextLayout(char const * text, Surface * surface)
{
	*(BinkHandle **)Data = new BinkHandle(text, surface);
}

MSTextLayout::~MSTextLayout(void)
{
	delete *(BinkHandle **)Data;
	*(BinkHandle **)Data = NULL;
}

void MSTextLayout::Set_Position(int x, int y)
{
	(*(BinkHandle **)Data)->Set_Position(x, y);
}

bool MSTextLayout::Is_Complete(void) const
{
	return((*(BinkHandle * const *)(void const *)Data)->FUN_00432C50());
}

bool MSTextLayout::Is_Dirty(void) const
{
	return((*(BinkHandle * const *)(void const *)Data)->Render_Frame());
}
