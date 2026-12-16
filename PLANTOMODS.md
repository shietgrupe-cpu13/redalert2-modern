# PLANTOMODS — Complete native Ares + Phobos mod integration

Revision 1 | 2026-12-16 | android-port

## 0. Scope and execution contract

This is the focused implementation companion to PLAN2.md, sections P1–P5. PLAN2 remains the master plan for regression safety, device qualification, security, licensing and release policy. This document supersedes only conflicting mod-infrastructure and extension scheduling details. Both native Ares and native Phobos are primary development objectives; neither is to be abandoned after successful compilation. Preserve independent Phobos support and vanilla RA2/YR behavior. Work on shared seams together and independent subsystems in parallel where safe. The combined Ares+Phobos personal-use configuration is the target for the broadest mod compatibility, not proof of support for every mod.

- Work autonomously, reconcile Savant's local queue and current remote SHA before editing; pull this documentation commit without discarding code. Never force-push or duplicate completed work.
- E: workspace, GitHub-hosted runners for heavy compilation, one run per meaningful integration batch and one quiet terminal-result watcher per workflow; avoid overlapping/cancelling heavy runs. Advance unrelated research/tests while CI runs. Do not stop at documentation or ask for routine approval.
- Host tests, actual native integration, deterministic regressions and CI throughout. **Comprehensive physical Android testing is the final gate after full integration**, not a requirement after every slice. Earlier device work only for a specific blocker or agreed smoke test; no repeated installs just because a build passed. Keep existing app data; verify signer, hash and package before adb install -r; never uninstall/reset to fix an install failure.
- All APKs (Vanilla, Phobos-only, Ares+Phobos) and APK build artifacts stay exclusively in private RA2ModernFiles. No public APK release or public Actions APK artifact. Ares-linked builds remain personal-use only, no distribution or sharing pending license resolution. Private storage does not waive third-party licensing. Public engine source stays GPL-compatible with required notices and corresponding-source obligations.
- No Windows extension DLL execution, no Syringe, no x86 emulation. DLLs in a mod are dependency evidence only. Native build capabilities, current runtime activation and tested feature coverage are three distinct facts.

## 1. Verified baseline and actual gaps

Audit head eab60c87463c06083505c018fe4960428d7a0515, 2026-12-16. Re-check newer work before making changes.

| Evidence | Result |
|---|---|
| 39083ae | GPL-compatible extension build mechanism RA2_YR_EXTENSION / RA2_EXT_* / yr_units.py --extra-fixups; Android ZIP enabled |
| 187683e | Antares lane added, fetch pin 47510c339c3d24c777838f235f917b23cb718d34 |
| 6bbdeb5 | Fixup collision workaround; 10 rows skipped when external extension configured; native Ares+Phobos library links |
| fbd31b8 / bcd35dd / 64b083b | Portrait Mods list, per-game choices and layer switches; both defaults on; Ares unavailable in standard APK |
| 49729957765 | arm64, combined, ares-phobos and apk all success |
| Private nightly | RA2Native-vanilla-64b083b4c094.apk, 49,277,249 bytes, SHA-256 24c661a58692bd8e3ac687bb07b4a507fad1598ec2eac7dbdf73cd88ce14f740; standard APK has no Antares |
| Device | PROGRESS reports d4c18bf installed and smoke-tested; 64b083b not installed at snapshot (ADB disconnected); not independently verified |
| Phobos | Pin 6878a4949cc54e19cf998b7b7656091779485d0f; generated inventory 2,099 sites / 2,050 addresses; 2 recorded implemented, 0 recorded integrated or validated. Some native seams implemented beyond tracker; no reliable completion percentage. |
| Antares | Pinned native Ares 3.0p1 reconstruction compiles/links; no combined APK or gameplay qualification. Do not equate upstream coverage or linker success with parity. |

Prior fixes to preserve: numbered INI registry values, damage interception moved after original rejection checks, custom armor accessors (standard build), bridge tests, opt-in frequent diagnostics, rules-source release, repeated-init shield preservation, ASan/UBSan, private read/write sentinel, private APK readback/hash, transient Gradle retry, zoom queue bound/reversal and rail scale, existing controls and saves.

Concrete remaining defects at audited SHA:
1. Antares extension.cmake emits RA2_HAVE_ARES=1; main.cpp checks RA2_NATIVE_ARES as a compile definition. Antares src/ares_core.cpp instead uses RA2_NATIVE_ARES as a runtime environment override (atoi). The combined yr_engine_host_objs target does not propagate RA2_EXT_DEFINITIONS; standalone yr_host_objs does. Java ModsCatalog.BUILD_ARES is hardcoded false and Gradle never passes RA2_YR_EXTENSION. Packaging alone cannot resolve this.
2. Antares starts with ares::enabled=false and exposes extern C ra2_ares_enable(int). No invocation in current main.cpp. Both UI switches feed a single RA2_NATIVE_EXTENSIONS flag, which enables the Phobos bridge, not necessarily Ares. Phobos ext_enabled() caches first read in a static bool and accepts any string starting with o, including off; stale process environment also possible. Ares env override expects numeric values, not on/off strings.
3. Ten skip_with_extension rows remain: Phobos Techno AI tick (AttachEffect expiry and shield heal/respawn), eight armor/versus reads and the Android ellipse lock guard. Ares's replacement guard only protects when ares::enabled. The Phobos armor-index lookup still exists in combined code; two registry owners can disagree. The destructor relocation already done must be preserved.
4. Java and C++ only infer ares.dll requirement after successful mod.ini parsing; no equivalent Phobos.dll detection in audited catalog. C++ substring matching differs from Java exact-token matching. Native startup checks requirements but not Game= in that path; unsupported mod falls back to vanilla with a log instead of explicit launch refusal. A raw --mod / RA2_NATIVE_MOD route also requires review. Empty per-game selection falls back to legacy mod key, risking reactivation after choosing None.
5. Android ZIP parser loads whole archive into RAM and allocates entry-sized buffers; no comprehensive extraction budget or RAR path. Launcher currently lists folders and pending ZIPs, not a complete import/remove workflow. Game write directories separate per game and mod, but global settings, resume marker and live extension lifecycle need review.
6. Ares CI still uses ccache of derived objects and public raw log artifact; remove per PLAN2 before restricted packaging. Native tests and normal APK do not prove combined runtime activation.

## 2. M0 — Build capabilities and independent layer activation (first blocking batch)

### M0.1 One authoritative capability contract

Use one reviewed build configuration for each variant, not hand-edited Java booleans or three duplicated engines. Proposed names (adapt existing build architecture): VANILLA, PHOBOS, ARES_PHOBOS. Each capability must come from actual linked code and the exact pinned source, not a CI job label. A shared generated capability descriptor / native JNI query plus Gradle BuildConfig may be used; choose one authority, test agreement, fail on mismatch. Prefer native capability probe independent of game initialization, which reports per-engine availability, extension revisions and build mode; ensure correct symbol export/localization.

- Preserve Antares's RA2_HAVE_ARES build definition, normalize capability naming in our code, and propagate RA2_EXT_DEFINITIONS/includes to all appropriate YR units and standalone/combined host objects. Do not define an Ares capability for base RA2. Separate compile-time availability from runtime variable RA2_NATIVE_ARES.
- Gradle passes exact extension directory and variant flags into jni/CMakeLists.txt and top-level CMake; native linkage must match launcher descriptor. Standard APK contains Phobos implementation but not Antares; Vanilla profile/build cannot advertise absent features. If choosing a separate Vanilla artifact, verify actual compile-out; if a vanilla runtime profile instead, label it honestly.
- Remove hardcoded BUILD_ARES=false / BUILD_PHOBOS=true as independent sources of truth. Make Java catalog tests accept capabilities explicitly; test native and Java behavior against the same fixture set. Default preference on is not proof of compiled availability.
- Make combined library and APK use same configuration, pins and actual libmain.so. Verify packaged ELF architecture, required libraries, expected symbols/capability marker and hash. Do not infer capability by string presence alone; use link closure and callable native capability probe or equivalent test.

### M0.2 Runtime contract (not another shared flag)

Define explicit per-run state: selected game/mod, offered capabilities, persisted preferences, required features, effective Phobos enabled and effective Ares enabled. Both preferences default ON for valid YR mods when their respective layer is present; vanilla/no mod and base RA2 run with YR extensions OFF. Optional diagnostic overrides are debug-only, validated and clearly separated from normal launch policy.

- Replace first-letter parser with strict case-insensitive exact boolean parsing (on/off, true/false, 1/0 and explicitly supported synonyms). Invalid/empty values cannot silently enable. Replace cached process-static activation with explicit initialize/reset at session boundaries. A normal launch must clear stale overrides; no reliance on absence of intent extra or inherited environment. Legacy RA2_NATIVE_EXTENSIONS may be translated once for debug compatibility, never implicitly enable Ares.
- Provide a Phobos C-bridge configure/reset entrypoint; call it at correct lifecycle boundaries before rules load. Invoke pinned Antares ra2_ares_enable(int) in Ares-capable YR host, using its expected numeric environment semantics only when needed. Its environment override must not override the normal user's OFF choice; clear it or set validated numeric state from the effective configuration. Do not copy incompatible Antares implementation into GPL code.
- Engine and launcher use same resolver for requirements and preferences. A Phobos-required mod cannot start with Phobos OFF; likewise Ares. A mod requiring both cannot start unless both are actually available/enabled. A mod requiring neither may run with either layer OFF, and on-by-default if chosen. Do not automatically turn an explicitly disabled layer back on.
- Recompute and reset configuration on engine restart, scenario/rules reload as appropriate, mod changes and failed load. Test real combined engine switching in a single process, plus process recreation. No global pointer or env state leakage.

Mandatory effective-state test matrix (YR, compiled combined unless noted):

| Selection | Phobos preference | Ares preference | Expected effective state |
|---|---|---|---|
| None | on | on | both off |
| Base-only mod | on | on | both on |
| Base-only mod | off | on | Phobos off, Ares on |
| Base-only mod | on | off | Phobos on, Ares off |
| Base-only mod | off | off | both off |
| Phobos-required | off | on | refuse with reason |
| Ares-required | on | off | refuse with reason |
| Both required | on | on | both on |
| Ares-required in Phobos APK | on | on | refuse; unavailable not enabled |
| RA2 game | on | on | YR extensions off; incompatible YR mods refused |
| Switch YR mod → vanilla → another mod → RA2 → YR | varied | varied | exact independent fresh state on each launch |

Also test all malformed boolean values, missing settings, old settings migration, invalid overrides, rejected launch, debug overrides and state cleanup. Instrument concise per-session capability/activation receipt. Host tests and CI integration gate first; actual game-state proof deferred to final Android campaign.

## 3. M1 — Reconcile all shared native seams

Treat skip_with_extension as a temporary source-generation workaround, never final compatibility. Create an explicit overlap table for all 16 original zero-match rows and ten suppressed local rows: original function/anchor, upstream intended semantics, Phobos equivalent, Antares equivalent, ordering/ownership, shared native dispatch, tests, status. Require exact fixup hit counts in each configuration; no permissive blanket skipping. Review derived copies, actual generated code, link symbols and ABI. Preserve earlier Android fixes across all modes.

- Restore Phobos Techno AI tick at a compatible anchor exactly once per simulation update even if Ares compiled in. Antares's attach_update and convert_amphibious ordering needs semantic review; do not call Phobos on a destroyed/replaced techno. Both layers must tick when enabled, only their own effects when independently enabled. Regression: expiry, stacks, shield healing/respawn, limbo and transformations, disabled/inert cases.
- Unify armor identities and warhead/versus lookup with a stable registry authority and adapter for the other extension. Audit all eight suppressed reads plus Armor_From_Name, stock Modifier[] array bounds, target acquisition, passive acquisition/retaliation/force-fire, inherited armor and unknown IDs. Avoid independently allocated numeric IDs, double multipliers and incorrect array indexing. Test shared and conflicting definitions with all four runtime layer combinations.
- Specify shared damage pipeline from original game/upstream semantics, not guesswork. Preserve rejected damage, Iron Curtain/immunity, forced/healing/negative hits, veterancy, warhead verses, Ares damage/AttachEffect and Phobos shields/stat modifications, death and return semantics. Check which upstream multipliers represent division versus multiplication and at which stage. Ensure each logical effect applies once; make ownership of overlapping legacy Ares and newer Phobos tags explicit. Test cross-layer interactions and vanilla equivalence. Do not blindly multiply both effects from identical tags.
- Preserve unconditional Android DSurface::Lock null check in Draw_Ellipse, including Ares-built but runtime-off profile. Restore all platform safety fixes independently of extension toggles. Test surface loss/focus regression in generated code and host harness.
- Audit extension lifecycle: scenario init/end, type cache, object creation/destruction/reuse, save/load, transformations, owner changes, failed init, engine/mod switching. Keep state outside reconstructed saved classes, use stable IDs in persistence, no raw pointers serialized, clear/remap dependent registries safely. Antares and Phobos must each clean up; audit actual external reset/save interfaces, not invented APIs. Keep GPL public adapter independent of incompatible source.
- Save chunks schema/version, bounded decode, unknown-version rejection, transactional restore, deterministic ordering/hash and mod/build revision compatibility. Keep stock saves readable where supported; explicitly reject unsupported modded save formats. Restore actual extension timers, shield HP, effects, projectile and other state. Test failed loads and pointer reuse with sanitizers.
- Regression coverage: generated-source seam assertions, mock/host behavioral tests with both layers, exact-SHA native compile/link and headless/desktop actual gameplay where feasible; distinguish not-run from passed. Never label the combined mode complete from a green library alone.

## 4. M2 — Mod catalog, dependencies and safe launcher behavior

Build on existing ModsCatalog.java, mod_catalog.hpp, mod_import.cpp and LauncherActivity.java. Preserve portrait launcher, per-game selection and switches, command rail/controls, existing user-data paths, and a clear Play summary. Do not duplicate complete catalog logic without cross-language conformance tests.

- Detect folders in Documents/Ra2Native/Mods and supported game-root Mods location; resolve nested roots consistently, ignore staging/temp/metadata-only folders, support case-insensitive names, deterministic duplicate handling, normalized stable mod IDs rather than innermost folder basename. Handle SAF permissions and actual settings/data paths. Distinguish unreadable/missing/invalid from an empty list. Preserve existing mod contents.
- Parse [Mod] Id, Name, Description, Version, Game and Requires; optional manifest, BOM, comments, case and delimiter handling. Detect actual ares.dll and phobos.dll files (case-insensitive), independently of a valid manifest; no Windows DLL execution. Include known dependency metadata and explicit user-supplied requirements where justified; do not promise detection of all INI-only extension usage. Unknown dependencies produce reason and refusal, not guessed support. Use exact tokens, not substring. Detect incompatible game family/version; fail clearly on invalid Game value or require an explicit choice when genuinely unknown.
- Native startup is final authority for both selected profile and --mod/debug launch, including Game=, required layers, effective state, path safety, missing base data and invalid mod. Do not silently enter vanilla on explicit unsupported mod selection; show actionable error and return safely to launcher. Revalidate immediately before launch so a deleted or modified folder cannot bypass check. Make debug paths opt-in and subject to same safety boundaries.
- Migration: distinguish missing mod_ra2/mod_yr key from an explicit empty value. Migrate legacy mod only once, store result, never let stale legacy key override None. Persist independent selections; clearing a selection cannot modify another game's selection or silently choose incompatible mod. When disabling a required layer, make consequence visible and either clear selection or disable Play according to consistent policy.
- UI: No mod (Vanilla), selectable installed entries, ACTIVE/NEEDS ARES/NEEDS PHOBOS/WRONG GAME/MISSING FILES/UNVERIFIED FEATURE SUPPORT as grounded states. Separate installed capability and actual compatible feature coverage; do not call a mod playable solely because both layer names are present. Show name/version/game/requirements, import status, progress, cancel, refresh, remove with explicit confirmation. Removal only managed mod data; never delete base game or user saves automatically. Preserve backups/offer separate save deletion only with consent.
- Tests: shared fixtures for no manifest, empty/malformed manifests, both DLLs, uppercase names, substring trap, wrong game, unknown req, nested folders with metadata, duplicate IDs/names, explicit None after migration, removed selected folder, disabled switch, missing data, read failures, actual launcher/native selection equivalence. Check controls and settings regressions.

## 5. M3 — Streaming ZIP/RAR importer and original asset resolution

### Import
- Replace/augment current memory-heavy zlib importer with compatible libarchive-based streaming implementation after reviewing Lastowl's GPL mod-support source and dependency licenses/pins. Build ARM64 in NDK and package only required archive dependencies. Support ZIP and RAR formats supported by chosen libarchive, manually extracted folders and SAF file/folder selection. No implication that every encrypted/multi-volume archive works; reject unsupported formats clearly.
- Stream in bounded chunks, enforce archive entry count, path length, per-file/total uncompressed byte limits, expansion ratio and free-space reserve; configure practical limits based on real mod sizes. Handle truncation/CRC errors, malformed archives, duplicate/case-collision paths, zip bombs, symlinks/hardlinks, absolute/drive paths, traversal, embedded NUL, special files and pre-existing symlink staging. Canonical containment, no following links, safe exclusive creation, atomic final rename, cancellation and cleanup. No recursive deletion of untrusted paths.
- Import before launching the engine (worker/background UI task, progress/cancel); do not require starting vanilla just to unpack an archive. Atomic catalog refresh when done; preserve original archive unless user explicitly removes it. Handle interrupted imports and available storage safely. Manual folder detection must not overwrite base files.
- Host regression fixtures for valid ZIP/RAR, nested root, malformed/truncated, path traversal, huge declared sizes, symlink attacks, duplicates, cancellation, disk-full simulation. Use synthetic redistributable test assets only.

### Asset inheritance / archive precedence
- The player imports original RA2/YR data once; selected mods are overlays. Do not require duplicating all original assets inside every mod or replacing the original executables/MIX files. Audit ra2port::set_mod_dir, actual file resolver, MIX archive registration and precedence for the selected game. Define and test deterministic ordering for mod loose files, mod MIX entries/remaps, applicable base loose files/MIX archives and user writes. Match actual original/upstream mod semantics when priorities differ; do not guess an order solely from folder structure.
- Resolve case-insensitive names consistently, RA2 vs YR file variants, rules/art/AI INI, map packs, CSF strings, SHP/VXL/HVA, audio, theater assets, custom MIX names and valid archive remaps. Verify nested resource lookup and original asset fallback. Do not treat shipping an executable/DLL as permission to run it; use native extension logic and authorized original data.
- Test synthetic same-name collisions across loose and MIX resources, mod-only and base-only assets, missing required files, corrupt MIX, map discovery, localized names, multiple mods with same filename, switching back to vanilla. Missing resources produce useful private diagnostics and a clear error; no silent broken launch or fallback to wrong game.
- Isolate writes per game + stable mod ID; preserve existing saves/settings via reversible migration, distinguish global UI preferences vs per-mod game settings. Resume checkpoints/markers belong to same profile and compatible extension version. On switch flush saves, release archive handles/side tables, clear resource caches and old mod path, safely restart engine and restore correct controls. Repeated switches must not leak memory or assets.

## 6. M4 — Continue Ares and Phobos implementation, not only the mod manager

- Phobos B1–B3 complete real upstream schema and behavior (armor and verses, AttachEffect speed/firepower/armor and lifecycle, shields armor/absorb/regen/pips and persistence); current models cover only a subset. Match pinned actual tags and math; add upstream-shaped fixtures rather than custom-only tags. Implement B4 live projectile trajectories, B5 weapon/warhead behaviors, B6 radiation/trails/animations and B7 superweapons, tech/AI/triggers/UI, plus remaining mapped hooks under PLAN2. Split large groups logically. Maintain hook status with per-site evidence, distinct duplicate-address sites, integrated vs validated and unsupported reasons.
- Antares pin already available and linking; do not waste time reacquiring it. Audit its own implementation gaps and current engine API drift; compare native source and supported semantics at pin, not assume all Ares hooks complete. Preserve its separate source tree and license; compatible public build machinery/adapters only. Build an Ares feature matrix with upstream evidence, native seam, runtime test and limitations (superweapons, prerequisite/armor types, unit conversion, AI, UI/campaign, saves and other features required by target mods). Where implementation is missing, plan licensed separate work or independent lawful implementation; never merge BSD-4-Clause code into GPL distribution.
- Research independent subsystems in parallel; shared armor/damage/INI/AI/save/initialization seams have one owner. Avoid duplicate systems or conflicting application of Ares/Phobos features. Pin dependencies, review every upstream change, retain notices. Do not postpone all Ares preparation until Phobos completion; no premature compatibility claims either.
- Target Mental Omega, D-Day and other owner-provided mods as compatibility goals, not guarantees. Use authorized mod copies and exact revisions privately; build a dependency/feature checklist for each. Distinguish Ares-only, Phobos-only and both; check campaigns/skirmishes and not just menu load. No game/mod assets bundled in APK.

## 7. M5 — Package real Ares-enabled APK, private delivery only

Prerequisite: M0 capability/activation and M1 critical seam reconciliation, plus private workflow hygiene. Create a real variant in Gradle/CMake and CI, not a hardcoded boolean or APK rename. Keep standard Phobos APK and vanilla profile/build independently functional. If a packaging candidate is produced before full feature integration, label it experimental and unvalidated; it is not a final mod-compatible release.

- Pin Antares full SHA and extension tree; propagate exact RA2_YR_EXTENSION to actual APK native build, not merely separate library job. Preserve ABI arm64-v8a, existing package/signing upgrade path, minSdk/target and 16KB alignment. Use correct build type and actual packaged libmain.so, verify native capability and dependencies. Test Ares-enabled and standard APK manifests/capability probes with exact SHA. Same debug signer for private upgrade if appropriate; no uninstall/data clear.
- Remove public Ares-derived ccache and raw log artifact; audit all upload-artifact, caches, job summaries and logs. Public-safe toolchain caching only. Restricted inputs/output job must run trusted manual dispatch at reviewed pinned commit, no fork PR or untrusted execution, no broad credentials. If public workflow cannot guarantee confidentiality, run private job in RA2ModernFiles with GitHub-hosted runners; same public-source/private-output architecture. A publicly accessible upstream input is not permission to distribute an incompatible combined binary.
- RA2_PRIVATE_TOKEN scoped only to private repository, use at authenticated fetch/upload steps only; public GITHUB_TOKEN read-only. Existing private write sentinel validated. Never request token value, print secrets or private filenames. No public fallback on upload failure. Disable restricted compilation cache/verbose public output; keep authorized restricted logs private. Preserve separate licensing boundaries, do not share Ares binary.
- Private release assets named by actual mode and commit, not vanilla for a Phobos-capable mode unless clearly labelled vanilla profile; include SHA-256, full source and extension pins, package/version/signing fingerprint, actual capabilities, CI result and validation status. Upload readback and hash verify before delivery success; record private release/asset identity. Avoid storing APK blobs in Git history. Retain prior compatible recovery APK; ask owner before deleting historic releases.
- For failure: classify configure, generator, compile, link, host regression, packaging, download rate limit, upload, readback or runtime. Fix first actual error. Only bounded retries for verified transient Maven/network errors. Keep one quiet watcher per meaningful run; docs-only commits skip heavy CI. Do not repeatedly install every experimental APK.

## 8. M6 — Final integration/qualification gates

Host/CI for every coherent implementation batch; real physical-device campaign last under PLAN2 P5.

| Gate | Exit criteria |
|---|---|
| G-M0 | Build capabilities agree with linked code and launcher; all independent layer matrix cases pass |
| G-M1 | Shared seams reconciled; no unreviewed skip_with_extension losses; lifecycle/persistence and vanilla regressions pass |
| G-M2 | Catalog/native requirement parity; unsupported launch refused; correct game/profile migration and selection |
| G-M3 | Streaming importer, archive safety and original asset inheritance proven via tests; no base overwrite, correct teardown |
| G-M4 | In-scope pinned Ares/Phobos feature integration complete, per-feature/hook evidence and explicit exclusions |
| G-M5 | Exact integrated candidate CI green, private artifacts only, verified capabilities and hashes |
| G-M6 | Full physical Android campaign passes claimed scope; unresolved tests explicitly pending, not falsely green |

Final test sequence on owner's POCO X7 Pro (verify actual firmware, storage, game data and settings): backup, adb install -r verified frozen candidate, portrait Mods UI and toggles, ZIP/RAR/manual imports, original game data fallback, independent Ares/Phobos toggles and actual native runtime state, repeated mod/engine switching including vanilla and RA2, synthetic combined feature scenarios, authorized Mental Omega/D-Day and Phobos-only fixtures, skirmish/campaign/save/load where supported, deterministic LAN on matching builds if second device available, controls/rail/pinch regression, matched performance A/B and stress/soak under PLAN2 safety bounds. No ANR/crash/data loss/desync in claimed supported scope; if unavailable device/fixture, report blocker. Confirm actual gameplay effects, not only logs or menu screenshots. Fix failures narrowly, rebuild and rerun affected plus baseline tests.

## 9. Reporting and immediate execution order

1. Reconcile current local and remote state; implement M0 capability + separate activation first (including actual Antares enable call and strict OFF parsing). No new device install required.
2. Reconcile M1 overlapping fixups and state/persistence; in parallel advance M2 catalog conformance and M3 importer/overlay research. No blind skipping or repeated placeholder commits.
3. Finish mod UX, archive/resource semantics and isolation. Continue both extension feature workstreams, with unified ownership of shared seams.
4. Harden restricted workflow and package actual combined variant privately when critical gates pass. Mark intermediate candidates experimental; full Android qualification remains last, after integration.
5. Update PROGRESS.md, PHOBOS-HOOK-STATUS.md via generator, Ares feature matrix and CI-RUNBOOK.md after each meaningful batch. Record exact SHA, job IDs, tests actually executed, first failure, fixed seams, supported/unsupported and next action. Preserve PLAN2 and older history; no fictitious percentage or "full compatibility" without evidence.

This plan is a source/CI audit and execution specification, not a code change, APK build or device test. The owner has requested both extension systems as primary goals, all APKs private and final physical testing after integration. The separate personal-use Ares licensing boundary remains mandatory.

## 10. Pinned source references

- Audit snapshot: https://github.com/shietgrupe-cpu13/redalert2-modern/tree/eab60c87463c06083505c018fe4960428d7a0515
- PLAN2.md; PROGRESS.md; PHOBOS-HOOK-STATUS.md; CI-RUNBOOK.md.
- platform/sdl/main.cpp (capability, selection, launch); mod_catalog.hpp, mod_import.cpp; android/app/src/main/java/io/github/ra2native/RA2/ModsCatalog.java, LauncherActivity.java, RA2Activity.java.
- port/src/yr_ext_host.cpp; yr/glue/yr_ext_engine.cpp; yr/fixups.json; yr/tools/yr_units.py; yr/yr.cmake; yr/combined.cmake; android/app/build.gradle; android/app/jni/CMakeLists.txt.
- .github/workflows/android.yml; private nightly receipt for 64b083b; https://github.com/shietgrupe-cpu13/redalert2-modern/actions/runs/49729957765
- Antares pinned extension configuration and runtime switch: https://github.com/lastowl/ra2yr-ares/blob/47510c339c3d24c777838f235f917b23cb718d34/extension.cmake and src/ares_core.cpp at same revision.
- Antares overlap: fixups.json at same pin; https://github.com/shietgrupe-cpu13/redalert2-modern/commit/6bbdeb5c3d4c4d320d866304b9a7eab92e0685bc
- Lastowl mod infrastructure: https://github.com/meastes/redalert2-modern/pull/24 (review exact current/pinned license and code before reuse).
- Phobos pin: https://github.com/Phobos-developers/Phobos/tree/6878a4949cc54e19cf998b7b7656091779485d0f

