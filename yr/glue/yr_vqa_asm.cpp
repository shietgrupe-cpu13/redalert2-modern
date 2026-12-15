// SPDX-License-Identifier: GPL-3.0-or-later
// The VQA player's handwritten-assembly helpers for the native YR build, as portable C++.
// NOT EXACT and not original code: behaviour rewrites of gamemd.exe's assembly, transliterated
// from the YR tree's asm sources (vendor/ra2-decomp/src/unvq_asm.asm, vqa_uncomp.asm,
// vqa_sos.asm), carried from the RA2 app's own native versions (ra2/glue/rb_vqa.cpp, which
// plays). The VQA path only runs for a .VQA file; Yuri's Revenge ships .BIK movies.
//
// Every function keeps the original's visible behaviour: the same pointer-table split, the
// same block sizes and strides, the same clamping and the same return values. The original's
// x86 alignment prologues and loop unrolling only changed how the same data was fetched.
//
// yr_vqa_asm.cpp - compiled with the YR headers (always.h first, as the units do).

#include "always.h"

#include "vqalib/unvq.h"     // ASM_UnVQ* (TibSun's vqalib header)
#include "vqalib/cmp.h"      // VQA_LCW_Uncompress, AudioUnzap, VQA_sosCODEC*
#include "_vqa.h"            // HicolorTable (the game's global, filled by Hicolor_Init_Table)

#include <stdint.h>
#include <stddef.h>
#include <string.h>

// ---------------------------------------------------------------------------------------------
// The C0 (8-bit palette) full-frame drawers.
// ASM_UnVQ_4x2      gamemd 0x007C6D40 (unvq_asm.asm:460-579)
// ASM_UnVQ_4x4      gamemd 0x007C6DD6 (unvq_asm.asm:613-797)
// ASM_UnVQ_4x4_HALF gamemd 0x007C6E94 (unvq_asm.asm:831-979)
//
// The pointer table is split: blocksperrow*numrows low bytes first, then the high bytes.
// Pointer p = hi<<8 | lo. A high byte of 0xFF draws a one-colour block of colour lo;
// otherwise the codeword is p (4x2: 8 bytes, 4x4: 16 bytes, rows of 4 pixels). The HALF
// form writes 2x2 per block: codeword bytes 0,2 (row 0) and 8,10 (row 1).
// bufwidth is the destination pitch in pixels (bytes here); block rows advance by
// bufwidth * block height (half: * 2).
// ---------------------------------------------------------------------------------------------
namespace {

template <int H, bool Half>
void yr_unvq_c0(unsigned char *codebook, unsigned char *pointers, unsigned char *buffer,
                uint32_t bpr, uint32_t rows, uint32_t pitch)
{
    // The asm draws a whole row with a do-while (dec ecx / jnz) and would never leave with
    // bpr == 0; no caller passes zero, so return instead.
    if (bpr == 0 || rows == 0) return;
    uint32_t entries = bpr * rows;
    unsigned char *lo = pointers;
    unsigned char *row = buffer;
    uint32_t rowoffset = pitch * (Half ? 2 : H);
    for (uint32_t r = 0; r < rows; ++r, row += rowoffset) {
        unsigned char *d = row;
        for (uint32_t b = 0; b < bpr; ++b, ++lo) {
            uint8_t l = lo[0];
            uint8_t h = lo[entries];
            if (h == 0xFF) {
                for (int y = 0; y < (Half ? 2 : H); ++y) memset(d + y * pitch, l, Half ? 2 : 4);
            } else {
                unsigned char const *cw = codebook + ((uint32_t)((h << 8) | l) * (uint32_t)(4 * H));
                if (Half) {
                    d[0] = cw[0]; d[1] = cw[2];
                    d[pitch] = cw[8]; d[pitch + 1] = cw[10];
                } else {
                    for (int y = 0; y < H; ++y) memcpy(d + y * pitch, cw + 4 * y, 4);
                }
            }
            d += Half ? 2 : 4;
        }
    }
}

} // namespace

// gamemd 0x007C6D40; RA2 0x0077FF50.
extern "C" void ASM_UnVQ_4x2(unsigned char *codebook, unsigned char *pointers, unsigned char *buffer,
                             RA2_ULONG blocksperrow, RA2_ULONG numrows, RA2_ULONG bufwidth)
{
    yr_unvq_c0<2, false>(codebook, pointers, buffer, (uint32_t)blocksperrow, (uint32_t)numrows, (uint32_t)bufwidth);
}

// gamemd 0x007C6DD6; RA2 0x0077FFE6.
extern "C" void ASM_UnVQ_4x4(unsigned char *codebook, unsigned char *pointers, unsigned char *buffer,
                             RA2_ULONG blocksperrow, RA2_ULONG numrows, RA2_ULONG bufwidth)
{
    yr_unvq_c0<4, false>(codebook, pointers, buffer, (uint32_t)blocksperrow, (uint32_t)numrows, (uint32_t)bufwidth);
}

// gamemd 0x007C6E94; RA2 0x007800A4.
extern "C" void ASM_UnVQ_4x4_HALF(unsigned char *codebook, unsigned char *pointers, unsigned char *buffer,
                                  RA2_ULONG blocksperrow, RA2_ULONG numrows, RA2_ULONG bufwidth)
{
    yr_unvq_c0<4, true>(codebook, pointers, buffer, (uint32_t)blocksperrow, (uint32_t)numrows, (uint32_t)bufwidth);
}

// ---------------------------------------------------------------------------------------------
// The C1 (16-bit hicolor) table drawers.
// ASM_UnVQ1_C1_TABLE     gamemd 0x007C6B70 (unvq_asm.asm:101-261)
// ASM_UnVQ1_C1_TABLE_ALT gamemd 0x007C6C79 (unvq_asm.asm:293-427)
//
// Pointers as above; a pointer with bit 15 set is one colour, HicolorTable[p & 0x7FFF]
// (the screen-format pixel), else codeword p (32 bytes: four rows of four 16-bit pixels).
// bufwidth is in pixels; the asm shifts it to bytes (shl [bufwidth],1) and block rows are
// four pixel rows apart. The ALT (4x2) form draws the codeword's rows 0 and 2 into the
// block's rows 0 and 2 only (rows 1 and 3 untouched), as its interlaced variant does.
// ---------------------------------------------------------------------------------------------
namespace {

template <bool Alt>
void yr_unvq_c1_table(unsigned char *codebook, unsigned char *pointers, unsigned char *buffer,
                      uint32_t bpr, uint32_t rows, uint32_t bufwidth)
{
    if (bpr == 0 || rows == 0) return;   // as the C0 drawers: the asm's do-while needs bpr != 0
    uint32_t entries = bpr * rows;
    uint32_t pitch = bufwidth * 2;                        // bytes: the asm's shl [bufwidth],1
    unsigned char *lo = pointers;
    unsigned char *row = buffer;
    for (uint32_t r = 0; r < rows; ++r, row += pitch * 4) {
        unsigned char *d = row;
        for (uint32_t b = 0; b < bpr; ++b, ++lo, d += 8) {
            uint32_t p = ((uint32_t)lo[entries] << 8) | lo[0];
            if (p & 0x8000) {
                uint16_t c = HicolorTable[p & 0x7FFF];
                for (int y = 0; y < 4; y += Alt ? 2 : 1)
                    for (int x = 0; x < 4; ++x) memcpy(d + y * pitch + 2 * x, &c, 2);
            } else {
                unsigned char const *cw = codebook + p * 32;
                for (int y = 0; y < 4; y += Alt ? 2 : 1) memcpy(d + y * pitch, cw + 8 * y, 8);
            }
        }
    }
}

} // namespace

// gamemd 0x007C6B70; RA2 0x0077FD80.
extern "C" void ASM_UnVQ1_C1_TABLE(unsigned char *codebook, unsigned char *pointers, unsigned char *buffer,
                                   RA2_ULONG blocksperrow, RA2_ULONG numrows, RA2_ULONG bufwidth)
{
    yr_unvq_c1_table<false>(codebook, pointers, buffer, (uint32_t)blocksperrow, (uint32_t)numrows, (uint32_t)bufwidth);
}

// gamemd 0x007C6C79; RA2 0x0077FE89.
extern "C" void ASM_UnVQ1_C1_TABLE_ALT(unsigned char *codebook, unsigned char *pointers, unsigned char *buffer,
                                       RA2_ULONG blocksperrow, RA2_ULONG numrows, RA2_ULONG bufwidth)
{
    yr_unvq_c1_table<true>(codebook, pointers, buffer, (uint32_t)blocksperrow, (uint32_t)numrows, (uint32_t)bufwidth);
}

// ---------------------------------------------------------------------------------------------
// ASM_UnVQ1_C1_4x4: gamemd 0x007C6FC8 (unvq_asm.asm:1190-1356); RA2 0x007801D8.
// The C1 full-frame drawer without the table: a one-colour pointer (bit 15 set) is the
// 16-bit value p & 0x7FFF itself, duplicated over the block; otherwise codeword p (32 bytes).
// bufwidth is in pixels and the asm shifts it to bytes; block rows are four pixel rows apart.
// ---------------------------------------------------------------------------------------------
extern "C" void ASM_UnVQ1_C1_4x4(unsigned char *codebook, unsigned char *pointers, unsigned char *buffer,
                                 RA2_ULONG blocksperrow, RA2_ULONG numrows, RA2_ULONG bufwidth)
{
    uint32_t bpr = (uint32_t)blocksperrow, rows = (uint32_t)numrows;
    uint32_t pitch = (uint32_t)bufwidth * 2;              // bytes: the asm's shl [bufwidth],1
    if (bpr == 0 || rows == 0) return;
    uint32_t entries = bpr * rows;
    unsigned char *lo = pointers;
    unsigned char *row = buffer;
    for (uint32_t r = 0; r < rows; ++r, row += pitch * 4) {
        unsigned char *d = row;
        for (uint32_t b = 0; b < bpr; ++b, ++lo, d += 8) {
            uint32_t p = ((uint32_t)lo[entries] << 8) | lo[0];
            if (p & 0x8000) {
                uint16_t c = (uint16_t)(p & 0x7FFF);
                for (int y = 0; y < 4; ++y)
                    for (int x = 0; x < 4; ++x) memcpy(d + y * pitch + 2 * x, &c, 2);
            } else {
                unsigned char const *cw = codebook + p * 32;
                for (int y = 0; y < 4; ++y) memcpy(d + y * pitch, cw + 8 * y, 8);
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// VQA_LCW_Uncompress: gamemd 0x007C81DB (vqa_uncomp.asm:519-797); RA2 0x007813EB.
// LCW (format 80) with the output clamped to length. A leading 0 byte selects relative
// mode (skipped): long and medium copies then count their offset back from the output
// position instead of from the start of the output.
//   0cccoooo oooooooo  copy c+3 bytes from (dest - o)
//   10cccccc ...       copy c literal bytes (0x80 alone ends the data)
//   11cccccc w         copy c+3 bytes from start+w (relative: dest-w)
//   11111110 w b       fill w bytes with b
//   11111111 w1 w2     copy w1 bytes from start+w2 (relative: dest-w2)
// Every count is clamped to the remaining output; copies run forward byte by byte
// (overlapping copies repeat the pattern). Returns bytes written.
// ---------------------------------------------------------------------------------------------
extern "C" RA2_ULONG VQA_LCW_Uncompress(char const *source, char *dest, RA2_ULONG length)
{
    uint8_t const *src = (uint8_t const *)source;
    uint8_t *dst = (uint8_t *)dest;
    uint8_t *const first = dst;
    bool relative = (*src == 0);
    if (relative) src++;
    uint8_t *const last = dst + (uint32_t)length;         // the asm's 32-bit edx
    for (;;) {
        uint32_t maxlen = (uint32_t)(last - dst);
        if (maxlen == 0) break;                           // jz; a negative count cannot happen
        uint8_t code = *src++;
        uint32_t count;
        uint8_t const *from;
        if (!(code & 0x80)) {
            count = (uint32_t)(code >> 4) + 3;
            uint32_t off = ((uint32_t)(code & 0x0F) << 8) | *src++;
            from = dst - off;
        } else if (!(code & 0x40)) {
            if (code == 0x80) break;
            count = code & 0x3F;
            if (count > maxlen) count = maxlen;
            memcpy(dst, src, count);
            src += count;
            dst += count;
            continue;
        } else if (code == 0xFE) {
            count = (uint32_t)src[0] | ((uint32_t)src[1] << 8);
            uint8_t value = src[2];
            src += 3;
            if (count > maxlen) count = maxlen;
            memset(dst, value, count);
            dst += count;
            continue;
        } else {
            count = (uint32_t)(code & 0x3F) + 3;
            if (code == 0xFF) {
                count = (uint32_t)src[0] | ((uint32_t)src[1] << 8);
                src += 2;
            }
            uint32_t off = (uint32_t)src[0] | ((uint32_t)src[1] << 8);
            src += 2;
            from = relative ? dst - off : first + off;
        }
        if (count > maxlen) count = maxlen;
        while (count--) *dst++ = *from++;
    }
    return (RA2_ULONG)(dst - first);
}

// ---------------------------------------------------------------------------------------------
// The SOS audio codec (HMI SOS 4:1 ADPCM).
// VQA_sosCODECInitStream:     gamemd 0x007C7350 (vqa_sos.asm:110-125); RA2 0x00780560.
// VQA_sosCODECDecompressData: gamemd 0x007C7371 (vqa_sos.asm:165-1404); RA2 0x00780581.
//
// Only 16-bit mono and 16-bit stereo are implemented by the original (any other
// bits/channels returns). The tables (difftb.inc, indextb.inc) are the IMA ADPCM step
// tables laid out as [89 step indices][16 tokens]: diff = step/8 (+step if bit 2, +step/2
// if bit 1, +step/4 if bit 0, negated if bit 3), next index = clamp(index +
// {-1,-1,-1,-1,2,4,6,8}[token & 7], 0, 88). They are generated here and were checked
// entry by entry against gamemd.exe's 9056-byte codec data at 0x00879B30 (all four tables
// match byte for byte). The state keeps the index as the asm's byte offset into the word
// table (index * 32).
// Mono: size/2 samples from consecutive nybbles (low nybble first) into consecutive
// 16-bit samples, each clamped to -32768..32767 after adding.
// Stereo: size/4 samples per channel; left reads the first size/8 source bytes and writes
// even samples with Predicted/Index, right reads the next size/8 bytes and writes odd
// samples with Predicted2/Index2.
// ---------------------------------------------------------------------------------------------
namespace {

struct Yr_SosTables {
    int32_t Diff[89 * 16];
    uint16_t Next[89 * 16];               // next index base (index * 32)
    Yr_SosTables()
    {
        static short const steps[89] = {
            7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, 45, 50, 55, 60, 66,
            73, 80, 88, 97, 107, 118, 130, 143, 157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408,
            449, 494, 544, 598, 658, 724, 796, 876, 963, 1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066,
            2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871, 5358, 5894, 6484, 7132, 7845, 8630,
            9493, 10442, 11487, 12635, 13899, 15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794,
            32767};
        static signed char const adjust[8] = {-1, -1, -1, -1, 2, 4, 6, 8};
        for (int i = 0; i < 89; ++i) {
            for (int t = 0; t < 16; ++t) {
                int step = steps[i];
                int d = step >> 3;
                if (t & 4) d += step;
                if (t & 2) d += step >> 1;
                if (t & 1) d += step >> 2;
                Diff[i * 16 + t] = (t & 8) ? -d : d;
                int n = i + adjust[t & 7];
                n = n < 0 ? 0 : (n > 88 ? 88 : n);
                Next[i * 16 + t] = (uint16_t)(n * 32);
            }
        }
    }
};

Yr_SosTables const &yr_sos_tables()
{
    static Yr_SosTables const tables;     // built on first use, after the port's data load
    return tables;
}

void yr_sos_decode_channel(uint8_t const *src, uint8_t *dst, int stride, uint32_t samples,
                           long &predicted, short &index)
{
    Yr_SosTables const &t = yr_sos_tables();
    uint32_t pred = (uint32_t)predicted;
    uint32_t idx = (uint16_t)index;       // the asm's dx: index * 32
    for (uint32_t i = 0; i < samples; ++i) {
        unsigned token = (src[i >> 1] >> ((i & 1) * 4)) & 0x0F;   // low nybble first
        uint32_t e = (idx | (token * 2)) >> 1;                // table element idx/2 + token
        pred += (uint32_t)t.Diff[e];
        idx = t.Next[e];
        int32_t s = (int32_t)pred;
        if (s > 0x7FFF) pred = 0x7FFF;
        else if (s < -0x8000) pred = (uint32_t)-0x8000;
        uint16_t out = (uint16_t)pred;
        memcpy(dst, &out, 2);
        dst += stride;
    }
    predicted = (long)(int32_t)pred;
    index = (short)idx;
}

} // namespace

// gamemd 0x007C7350; RA2 0x00780560.
extern "C" void VQA_sosCODECInitStream(_VQA_SOS_COMPRESS_INFO *info)
{
    info->wIndex = 0;
    info->dwPredicted = 0;
    info->wIndex2 = 0;
    info->dwPredicted2 = 0;
}

// gamemd 0x007C7371; RA2 0x00780581.
extern "C" void VQA_sosCODECDecompressData(void *source, void *dest, unsigned short bits,
                                           unsigned short channels, RA2_ULONG size,
                                           _VQA_SOS_COMPRESS_INFO *info)
{
    if (bits != 16) return;
    uint8_t const *src = (uint8_t const *)source;
    uint8_t *dst = (uint8_t *)dest;
    uint32_t n = (uint32_t)size;
    long pred;
    short idx;
    if (channels == 1) {
        pred = info->dwPredicted; idx = info->wIndex;
        yr_sos_decode_channel(src, dst, 2, n >> 1, pred, idx);
        info->dwPredicted = pred; info->wIndex = idx;
    } else if (channels == 2) {
        uint32_t per_channel = (n >> 1) >> 1;
        pred = info->dwPredicted; idx = info->wIndex;
        yr_sos_decode_channel(src, dst, 4, per_channel, pred, idx);
        info->dwPredicted = pred; info->wIndex = idx;
        pred = info->dwPredicted2; idx = info->wIndex2;
        yr_sos_decode_channel(src + (n >> 3), dst + 2, 4, per_channel, pred, idx);
        info->dwPredicted2 = pred; info->wIndex2 = idx;
    }
}

// ---------------------------------------------------------------------------------------------
// AudioUnzap: gamemd 0x007C7F20 (vqa_uncomp.asm:57-349); RA2 0x00781130.
// Westwood "zap" 8-bit delta audio. Each code byte: top two bits select the code, low six
// bits are its data.
//   0 (2-bit): data+1 bytes follow, four 2-bit deltas each (bits 0-1 first),
//              table {-2,-1,0,1}, every sample clamped to 0..255.
//   1 (4-bit): data+1 bytes follow, two 4-bit deltas each (low nibble first),
//              table {-9,-8,-6,-5,-4,-3,-2,-1,0,1,2,3,4,5,6,8}, clamped.
//   2 (raw):   bit 5 set: the low five bits are a signed delta added without clamping
//              (8-bit wrap), one sample; bit 5 clear: data+1 raw samples follow and the
//              last one becomes the previous sample.
//   3 (zero):  data+1 copies of the previous sample.
// The previous sample starts at 0x80. The loop runs while the remaining count (signed,
// decremented by each code's output) is positive; a code may write past the count, as the
// original does. Returns the number of SOURCE bytes read (the asm returns incount).
// ---------------------------------------------------------------------------------------------
namespace {
signed char const Yr_Zap2Bit[4] = {-2, -1, 0, 1};
signed char const Yr_Zap4Bit[16] = {-9, -8, -6, -5, -4, -3, -2, -1, 0, 1, 2, 3, 4, 5, 6, 8};

inline uint8_t yr_zap_clamp(uint8_t prev, signed char delta)
{
    int v = (int)prev + delta;
    return (uint8_t)(v < 0 ? 0 : (v > 255 ? 255 : v));
}
} // namespace

// gamemd 0x007C7F20; RA2 0x00781130.
extern "C" RA2_LONG AudioUnzap(void *source, void *dest, RA2_LONG size)
{
    if (source == 0 || dest == 0 || size == 0) return 0;
    uint8_t const *src = (uint8_t const *)source;
    uint8_t *dst = (uint8_t *)dest;
    int32_t count = (int32_t)size;
    int32_t incount = 0;
    uint8_t prev = 0x80;
    while (count > 0) {
        uint8_t code = *src++;
        incount++;
        unsigned kind = code >> 6;
        unsigned data = code & 0x3F;
        if (kind == 2) {                              // raw
            if (data & 0x20) {                        // 5-bit signed delta, wrapping
                prev = (uint8_t)(prev + (int)((data & 0x1F) ^ 0x10) - 0x10);
                *dst++ = prev;
                count--;
            } else {                                 // data+1 raw samples
                unsigned n = data + 1;
                memcpy(dst, src, n);
                src += n;
                dst += n;
                incount += (int32_t)n;
                count -= (int32_t)n;
                prev = dst[-1];
            }
        } else if (kind == 1) {                       // 4-bit deltas
            for (unsigned n = data + 1; n != 0; --n) {
                uint8_t b = *src++;
                incount++;
                uint8_t s1 = yr_zap_clamp(prev, Yr_Zap4Bit[b & 0x0F]);
                uint8_t s2 = yr_zap_clamp(s1, Yr_Zap4Bit[b >> 4]);
                dst[0] = s1;
                dst[1] = s2;
                dst += 2;
                count -= 2;
                prev = s2;
            }
        } else if (kind == 0) {                       // 2-bit deltas
            for (unsigned n = data + 1; n != 0; --n) {
                uint8_t b = *src++;
                incount++;
                for (int k = 0; k < 4; ++k) {
                    prev = yr_zap_clamp(prev, Yr_Zap2Bit[(b >> (2 * k)) & 3]);
                    dst[k] = prev;
                }
                dst += 4;
                count -= 4;
            }
        } else {                                     // zero run: data+1 copies
            unsigned n = data + 1;
            memset(dst, prev, n);
            dst += n;
            count -= (int32_t)n;
        }
    }
    return incount;
}
