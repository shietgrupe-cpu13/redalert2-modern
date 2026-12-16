# Mod capabilities from Ares and Phobos: roadmap

Status: audit and plan (2026-12-16). Sources read-only in `.reference/Ares`
(mainline) and `.reference/Phobos` (`0.5.0.0-alpha1`). Phobos is GPL-3.0, as is
this port: code reuse is license-compatible; keep its attribution. Ares (and
ra2yr-ares) is BSD-4-Clause: its semantics may be studied and reimplemented
independently, but its code is never copied into this GPL tree and a combined
binary is personal-use only (PLAN2.md section 3.2).

## Why the approach differs from theirs

Ares and Phobos are DLLs injected by Syringe into `gamemd.exe`; they hook fixed
addresses (about 1,190 and 1,818 sites), read registers and stack slots, and
patch bytes. This port builds both engines from reconstructed source
(`vendor/ra2-decomp`, `yr/glue`), so:

- every hook becomes an edit of the engine function in source;
- their `ExtData` side tables stay the model for extension state, but for a
  different reason: new members on the engine's saved classes would break the
  original-layout check and the save format, so extension state lives in
  pointer-keyed side tables or parallel registries (yr/glue/yr_ext_map.hpp,
  PLAN2.md section 4);
- their save/checksum/copy-protection layers are not targets: this port has its
  own save format and platform.

What survives is the useful half of both projects: the INI schema, the type
registries, and the algorithms of the self-contained systems.

## What is portable, ranked

| # | Capability | From | Why it is cheap in this tree |
|---|---|---|---|
| 1 | INI typed-field vocabulary (`Valueable`, `Nullable`, `Parser<T>`, `INI_EX`) | both | Pure C++ over `CCINIClass`; keeps mod INI keys compatible |
| 2 | `Enumerable<T>` type registries (armor types and verses, rad types, prerequisites, shield/effect/trail types) | both | Self-contained registries loaded from their own INI sections |
| 3 | AttachEffect (temporary stat modifiers, auras, attached anims) | both | Own type/entity classes; only generic Techno update/damage intercepts |
| 4 | Shields (damage-absorbing with respawn and pips) | Phobos | One damage interception point plus type data |
| 5 | Trajectories (straight, parabola, bombard) | Phobos | A clean virtual interface; a few Bullet AI intercepts |
| 6 | Weapon/Warhead data extensions (verses, EMP/IC durations, crits, splash lists, beam colors) | both | Small isolated edits in the damage paths |
| 7 | Superweapon framework (new types: drop pod, convert, warhead at target, unit delivery) | Ares | High value but the largest integration surface; a few types first |
| 8 | Tech-tree data: factory owners, build limits, stolen tech, paradrops | Ares | Rules logic; the UI half is the risky part |
| 9 | AI: the 100-unit production fix, base-plan weights | Ares | Re-derive against this port's AI code |
| 10 | Scripting: new trigger actions/events, AI missions | both | Needs the script VM in source, then it is plain logic |
| 11 | UI: superweapon sidebar, digital displays, extended tooltips | both | Player-facing, but tied to sidebar/render internals |

## What is not ported

- Savegame compatibility with Ares/Phobos saves (their streams hold DLL heap
  addresses, canaries and VC6 layouts; this port has its own save format).
- Multiplayer checksum parity with modded original clients.
- The Interop DLL ABI, the exception handler, copy-protection patches.
- Any feature defined by Ares internals (e.g. `ConvertTypeTo`, `ApplyAbductor`,
  `SWTypeExtMap`) until a native Ares equivalent exists; then it is a new
  design, not a port.

## Gates

Each gate is small, independently reviewable, host-tested where possible, and
carries CI evidence. Physical device qualification of the integrated candidate
comes last (PLAN2.md section 0 and P5): a gate can be integrated but unvalidated
on the device, and is never called device-validated without a device run.

- **M0 - the foundation.** Typed INI fields in the YR engine's headers, an
  `Enumerable<T>` registry, and one existing type (armor types) moved onto it.
  Host test: parse/serialize round trips, unknown values logged, defaults kept.
- **M1 - AttachEffect.** The type registry, the entity with duration and
  stacking, stat modifiers applied on the damage/update path, save fields.
  Host test: the registry and the stacking math; device: an attached effect
  changing a unit's stats.
- **M2 - Shields.** Type data, the absorb path, respawn timer, pip display.
- **M3 - Trajectories.** The virtual interface and two trajectories.
- **M4 - Weapon/Warhead extensions**, one feature at a time, each its own A/B.
- **M5 - Superweapon types**, a few, each with its sidebar entry.
- **M6 - Tech-tree and AI data**, after M0-M2 settle the schema.

RA2 (the base game) keeps the original behavior: these extensions target the YR
engine, as Ares and Phobos do. A feature that must work in both games is a
separate decision.

## Status (2026-12-16)

The pure, host-tested half of each gate is in place under `yr/glue/`, each with a
test run by CI:

| Gate | Done so far | Next |
|---|---|---|
| M0 | `yr_ext.hpp`: `IniSource`, `Valueable`/`Nullable`/`ValueableVector`, `Promotable`, colours, `Enumerable<T>` registries and `TypeRef` | the engine's `CCINIClass` adapter and a first real enumerable |
| M1 | `yr_attacheffect.hpp`: type, list, capped stacking, groups, expiry, multiplier products | apply it on the techno update/damage path |
| M2 | `yr_shield.hpp`: type, points, absorb with armor, respawn, self-heal | intercept damage in the engine, draw the pips |
| M3 | `yr_trajectory.hpp`: straight, parabola and bombard positions | move a bullet along it |
| M4-M6 | not started | |

The engine wiring of M1-M3 is the point where a device run and an A/B are required,
per the plan's rules.

## Test and evidence rules

- Host tests for every pure part (INI parsing, registries, math).
- One Android run per gate with the benchmark harness (`bench/`): the stage
  table before and after, so an extension's cost is measured, not assumed.
- `PROGRESS.md` records the commit, the CI run, the device run and any feature
  that was dropped with its reason.
