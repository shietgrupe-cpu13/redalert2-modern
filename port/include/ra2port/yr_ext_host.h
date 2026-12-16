/* SPDX-License-Identifier: GPL-3.0-or-later */
/* The extension layer's host side (batches B1-B7, PHOBOS-PORT-PLAN.md): the YR
 * units call these C functions, implemented in ra2_port
 * (port/src/yr_ext_host.cpp).
 *
 * Why a C bridge: the registries and side tables are C++ with libc++, but the
 * YR units are compiled with _WIN32 defined for the VC6 headers, and libc++
 * then takes its MSVC/Windows configuration against bionic and does not
 * compile (verified with the NDK 27 toolchain). ra2_port is compiled in the
 * host environment, where libc++ is used correctly by the whole port layer,
 * so all of the extension logic lives there and the units only pass opaque
 * engine pointers and strings across.
 *
 * Plain C on purpose: include it from a unit together with the game headers. */
#ifndef RA2PORT_YR_EXT_HOST_H
#define RA2PORT_YR_EXT_HOST_H

#ifdef __cplusplus
extern "C" {
#endif

/* Reads a value from the engine's INI (the returned string is valid until the
 * next read). */
typedef char const *(*yr_ext_read_fn)(void *context, char const *section, char const *key);

/* Calls emit(emit_context, name) for each key of the section, in file order,
 * and returns how many there were. */
typedef int (*yr_ext_entries_fn)(void *context, char const *section,
                                 char const *(*emit)(void *emit_context, char const *name),
                                 void *emit_context);

/* The engine's armor type name (armor.hh's ArmorType order). */
typedef char const *(*yr_ext_armor_name_fn)(int index);

/* The rules load pass: replaces the registries, reads [ArmorTypes],
 * [AttachEffectTypes], [ShieldTypes] and the per-type data. The overlay file
 * named by RA2_NATIVE_EXT_INI (when set) is asked first. */
void yr_ext_load_rules(yr_ext_read_fn read, yr_ext_entries_fn entries,
                       yr_ext_armor_name_fn armor_name, int armor_count, void *context);

/* Caches one techno type's AttachEffect.AttachTypes, keyed by the type's
 * pointer (call for every type after yr_ext_load_rules). */
void yr_ext_cache_type(void const *type_key, char const *type_name);

/* Caches one warhead type's Versus.<armor> values, keyed by its pointer (call
 * for every warhead after yr_ext_load_rules). */
void yr_ext_cache_warhead(void const *warhead_key, char const *warhead_name);

/* The armor registry index of a name when it is one of the extension's own
 * armor types (never an engine one), else -1: the engine's own lookup then
 * handles it, so its indices keep their meaning. */
int yr_ext_armor_index(char const *name);

/* A warhead's damage multiplier for an extension armor index (>= the engine's
 * armor count; the unit side reads the engine's own entries itself). */
double yr_ext_warhead_versus(void const *warhead, int armor);

/* Drops the rules source: after this the caching functions are no-ops (the
 * engine's INI is not kept beyond the load pass). */
void yr_ext_source_release(void);

/* The techno path: attach on creation, tick each frame, scale damage (the
 * source's firepower, then the target's shield and armor), forget on
 * destruction (all keyed by the techno's pointer). */
void yr_ext_techno_init(void *techno, void const *type_key, char const *type_name);
void yr_ext_techno_ai(void *techno, char const *type_name);
int yr_ext_techno_damage(void *techno, void *source, int damage);
void yr_ext_techno_destroy(void *techno);

#ifdef __cplusplus
}
#endif

#endif /* RA2PORT_YR_EXT_HOST_H */
