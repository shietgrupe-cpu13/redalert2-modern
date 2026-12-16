# Progress

Updated 2026-12-12. Details and evidence: `docs/ANDROID-PORT.md`.

## Working on Android (verified on the device)

- Red Alert 2, arm64-v8a, Android 17 (POCO X7 Pro): the engine starts, runs its 270
  deferred initialisers, reaches the main menu and takes touch input.
- Game files read where they are (a picked folder under `/storage/emulated/0`, All-files
  access) or imported transactionally through the SAF picker; `GameData` is never
  destroyed by a failed import.
- User data in `Documents/Ra2Native`: settings, RA2.INI and saves (`Game`), mods, logs,
  and the remembered in-place folder.
- The launcher before the game: Play and the Controls section (scheme, tap-again deploy,
  double-tap type select, two-finger tap, hold/double-tap times, sensitivity, camera
  speed, edge scrolling, haptics, reset) on the same settings file the engine reads.
- Touch gesture engine from RA2AndroidPort-private (plus IronHarborMobile's cursor-first
  touch UX): tap selects/orders, second tap deploys, hold is a band box or right click,
  two fingers pan and pinch, sidebar swipes wheel, dialog-scoped taps.
- Crash diagnostics: full register/fault context in the log, and an exportable ZIP on
  the next launch.

## In progress: the combined RA2 + YR app

- The YR engine now **compiles and links for arm64-v8a**: `libyr-native.so`
  (`[739/740] Linking CXX shared library libyr-native.so`, run 48988391557). The
  combined configuration (YR + combined + one executable) also configures.
- Android compatibility applied to the YR pipeline by class, mostly reused from the
  RA2 build: dialect flags (`-fsigned-char`, `-fms-compatibility-version=19`), the SDK
  intrinsic renames (`yr_sdk.py --target android`), the wide-character shim,
  `_malloca`/`_freea`, case-correct includes, YR glue includes, the ELF host-glue
  branch, the Android closure target, `yr_data.py`'s NDK system exports, the NDK link
  libraries, `--allow-multiple-definition`, the `--defsym` aliases, and the shared
  library target (the app's entry is `SDL_main`).
- The one-executable (`ra2yr-one`) now reaches its final link on Android: both engine
  partial links pass (`ra2-engine-one.o`, `yr-engine-one.o`, with `--defsym` entry
  aliases) and `one_game.cpp` compiles with its ELF branch. The last error is duplicate
  symbols between the two engines (`app::support_dir`, `hostos::settings_dir`, ...): the
  Mach-O build localises everything but each engine entry and its markers with
  `-exported_symbol`, which on ELF is an `objcopy --keep-global-symbol` pass after each
  partial link (the same set: `<engine>_*_begin/end`, `ra2_engine_main_<engine>`).
- Next after that: package `libra2yr-one.so` as the APK's `libmain.so`, add the
  RA2/YR choice to the launcher, and validate both games on the device.

## Open

- YR engine runtime on Android (its trap list will be audited like RA2's).
- Device validation of tap-again deployment and the Mobile scheme in a live skirmish.
- The APK job's occasional failure is a Maven Central HTTP 429 on the shared runner,
  not the code (reruns pass).

## PLAN.md (revision 0) reconciliation - started 2026-12-13

Audit SHA 73e66d6; reconciled at HEAD 8d5e66d (PLAN.md itself is 58c5bd9). No finding is
closed by this entry; it records what the newer commits already changed and what is next.

- A01 (combined step continue-on-error): **open**. The arm64 job still marks the combined
  probe continue-on-error; the APK job does not consume a verified combined result.
- A02 (duplicate definitions between the engines): **in progress**. Since the audit, the
  ELF partial link got its response file, Android target triple, multiple-definition
  allowance and entry alias, and one_game.cpp compiles; the final link still stops on
  cross-engine duplicates. Next: llvm-objcopy --keep-global-symbol localization per engine
  object, validated on a fixture first (G2).
- A03 (undefined-internal section boundaries): **open**. one_game.cpp declares the
  __start_*e_init arrays inside start_linked(); move them to file scope with C linkage.
- A04 (YR unit deferral: 0 sections in 435 objects): **open**. yr.cmake's deferral has no
  --objcopy on Android and yr_host_glue.cpp does not run a YR unit list.
- A05 (address aliases in the combined partial links): **open**. Only the entry alias is
  applied there; the standalone engines use alias_defsym.txt.
- A06 (__cxa_finalize_ranges called on Android): **open**.
- A07 (engine_marker.c Mach-O section names / contiguous span reset): **open**.
- A08 (defer_initializers.py exact-match only): **open**.
- A09 (one JNI bridge, engine routing): **open** - host_android.cpp is compiled into both
  engines in the combined build.
- A10 (HOME/Library path in one_game.cpp): **open**.
- A11 (deterministic teardown/switch): **open**.
- A12 (Gradle does not enable the combined options): **open**.
- A13-A20: **open / to verify** (no newer evidence yet).

Verified evidence this session: YR compiles and links standalone for arm64-v8a (run
48988391557); the combined YR units compile (link errors only at the final combined
link); RA2 remains the working device baseline. Next smallest action: G0's CI contract
(separate required combined lane) and A03's file-scope declarations, then the G2
localization fixture.
## PLAN.md gate evidence - 2026-12-13

- G0/A01: **executed**. The combined build is its own required combined CI job (no
  continue-on-error); its log and unstripped library are always archived. Baseline
  arm64 and apk lanes stay independent. Run 49064312440: combined failed, baseline
  passed - the intended honest signal.
- A03: **executed**. The engine initialiser boundaries are file-scope extern "C".
- A02/G2 localization: **executed, duplicates resolved**. llvm-objcopy -G keeps only
  each engine's entry and markers global (fixture verified first: other globals local,
  undefined imports stay U). Run 49065628134: the final libra2yr-one.so link no longer
  reports cross-engine duplicate symbols (app::support_dir and the rest are gone).
- A06: **now the first final-link error**: ld.lld: error: undefined symbol:
  __cxa_finalize_ranges - the host still calls Apple libSystem's range finalizer on
  Android (finalize_linked). Engine-scoped teardown is required (no global
  __cxa_finalize, no no-op).
- Cross-engine undefined references after localization: FUN_006CFD40(int),
  FUN_0040A7A0(), FUN_0050DAC0(HouseClass*), FUN_0050DA80(HouseClass*) are undefined in
  the final link. The localization must keep intentional cross-object contracts: the
  next step is the ownership audit the plan requires (which partial object or closure
  defined each name, and whether the reference crosses engines), not widening the
  keep list blindly.
- A04: implemented locally (yr_init_array deferral + yr_host_glue runner); not yet
  pushed/tested. A08's shared-object interaction remains open.
## A02 ownership audit (run 49067537492, archived partial objects)

llvm-nm on a2-engine-one.o[.local] and yr-engine-one.o[.local]:
- __cxa_finalize_ranges: no definition anywhere (the host's call; A06, Apple-only API).
- _Z12FUN_006CFD40i, _Z12FUN_0040A7A0v, _Z12FUN_0050DAC0P10HouseClass,
  _Z12FUN_0050DA80P10HouseClass: referenced **U** by the YR engine object only.
  For the last two the object also defines the member spellings
  _ZNK10HouseClass12FUN_0050DAC0Ev / _ZNK10HouseClass12FUN_0050DA80Ev (T, then t
  after localization): the same original function under a free-function name, an
  address-alias pair the YR alias generation does not bind (the RA2 alias tool was
  fixed for ELF; the YR one was not). The member call and the free call have the same
  arm64 argument shape (	his/HouseClass* in x0).
- Next: extend the YR alias generation for these pairs (same-address, shape-compatible
  member/free) and let alias_defsym.txt bind them, then rerun the combined lane.
## A02 alias audit follow-up (2026-12-13)

- Run 49069927663 still listed the four YR alias symbols. Running yr_aliases.py on
  the archived yr-engine-one.o with --target android binds all of them locally
  (274 address names bound), e.g. FUN_0050DAC0 -> HouseClass::FUN_0050DAC0,
  FUN_006CFD40 -> TabClass::Get_Button.
- The gap: the combined engine partial links applied only the entry alias, not the
  engines' alias_defsym.txt response files. Commit 0dca06b adds both engines'
  response files to their partial links (and carries A06's teardown wiring).
- Pending: run 49071939154's combined log.
## Combined link: PASSED (run 49071939154, 0dca06b)

- combined CI job: success. [739/740] Linking CXX shared library libyr-native.so
  and the final libra2yr-one.so link completed (Build the combined library ✓).
  The alias response files on the partial links resolved the four YR symbols.
- Not yet done: packaging libra2yr-one.so as the APK's libmain.so, the RA2/YR
  selector in the launcher, and any device run of the combined library. The APK job
  still packages the RA2-only libmain.so from the RA2 lane: an APK success is not
  combined-engine success until the packaged library's provenance is checked.
## 2026-12-13 (later): combined links, APK packaging under test

- Runs 49071939154 and 49075813428: the combined CI job passed again
  (libra2yr-one.so links) and the RA2 lane stayed green.
- APK packaging: the Gradle app builds only ra2yr-one (the packaged libmain.so),
  with a CI provenance check that it carries both games; the Debug keystore is
  fixed in the repository. Packaging was still being fixed in CI
  (build.gradle syntax, then the run in progress).
- A10: one_game.cpp's settings path on Android is the app's own storage, not
  HOME/Library (committed).
## 2026-12-13: Yuri's Revenge starts on Android (device)

- logcat of the combined APK (run 49082339968 installed): "one-game: starting
  Yuri's Revenge (the game chosen last)", "engine 0: Yuri's Revenge", "yr engine first
  start: data 3481076 + bss 20 + common 20 bytes, 19 initialisers".
- Not yet observed: a YR menu. The process ends before the YR engine opens its log and
  no tombstone was written; the crash record went to fd 2, which is not the log before
  open_log. a45491b routes the handler's record to logcat as well (run 49083801236).
- Next batch: install that run, start with game=yr, read the fault record from logcat,
  fix the first YR startup fault and the YR initialiser-order items (A04/A08) together.
## YR trap audit (subagent, read-only) - 2026-12-13

832 undefined YR symbols from build/run49078180492/gen-yr/link_closure.json, classified
in C:\Users\justi\AppData\Local\Temp\opencode\yr-trap-audit.md:
- (a) online-play/WOL only: 60 (32 have a vendor body)
- (b) member/free alias pairs: 61 (55 already in name_aliases/member_aliases TSVs;
  6 spelling leaks: 5 Mach-O __Z spellings, 1 LoadStringA)
- (c) vendor body in ra2-decomp/tibsun: 43
- (d) SDL3/Win32: 210 (94 SDL_* - now covered by SDL3 as a closure system lib -
  and 109 COM GUIDs plus 7 Win32/OLE calls)
- (e) other: 458 (170 have a body in vendor/ra2-rebuild; 257 declared/assigned only,
  225 with a pinned address in globals.tsv; 26 use-only; 5 no reference)
577 of 832 carry a gamemd.exe address in yr/data/globals.tsv.

Batch order after the current run: SDL3 (done in 20a48c3) -> COM GUIDs and the Win32/OLE
calls in port/src -> the member_aliases pairs (the ELF application of member_aliases.tsv)
-> the 225 addressed data names through yr_data.
## YR runtime crash symbolized (2026-12-13)

The YR start now survives the initialiser traps (SDL3 as a closure system library, 20a48c3)
and crashes later with SIGSEGV at address 0x0. Symbolized with the archived unstripped
libmain.so (run 49125687397) through llvm-symbolizer:

  Run_Order (yr/glue/yr_harness.cpp:602)
   -> FUN_00732950 (vendor/ra2-decomp/src/uicmnds.cpp:1007)
   -> VectorClass::Clear (gen-yr/hdr/vector.h:145)
   -> Send_Packets (vendor/ra2-decomp/src/queue.cpp:1076)
   -> FUN_00575870 (vendor/ra2-decomp/src/map.cpp:5062)
   -> cfb_less (port/src/storage.cpp:433)
   -> std::string::__get_long_pointer (libc++ string)
   -> compound_streams (port/src/storage.cpp:367)  <- null pointer

Next: inspect the null in port/src/storage.cpp:367/433 (the compound-file storage the YR
asset load uses) and map.cpp:5062; decide whether it is a port defect, a YR data-binding
hole (a global left zero), or a closure placeholder - with the ownership evidence from
the archived objects, then fix and retest on the device.

## YR data: ELF names lost their first character (2026-12-14)

The YR data table loaded 2 of 1055 globals. The combined artifact's
yr_original_data.json (now archived) shows the cause: every unloaded name is
reported as `AT_007E1748` - logical_name (tools/link_closure.py) strips the
first character of a symbol unless link_closure.ELF is set, and yr_data.py was
invoked with --android-sysroot but no --target android, so the Linux CI read
plain ELF names as Mach-O ones. The declaration index is keyed by the real
names, so the lookup missed and the storage stayed a zero block
(DAT_008427D0, the 11 command-bar sound names: strcmp(NULL, "AttackMove") in
tab.cpp crashed YR's static initialisers).

- yr_data.py: --target android (or an Android sysroot) sets link_closure.ELF.
- yr_data.py: pick_declaration prefers the first usable declaration, and
  stars >= 1 covers any pointer depth (4be155b).
- The combined artifact carries yr_original_data.json and aliases.tsv.

## YR: the static initialisers run; the first link trap named (2026-12-14)

Run 49136289840 (7501fbe): yr_data loads 526 globals from gamemd.exe (was 2;
1015 .bss, 13 zero left - the ELF name spelling fix). On the phone YR then
runs 268 static initialisers after the original data, reaches main and
winmain, and stops at the first link trap: StringTable::LoadStringA(char
const*, char**, char const*, int), the Windows LoadString macro spelling of
the defined StringTable::LoadString (vendor/ra2-decomp/data/names.csv,
0x00734E60). Bound with a name alias
(__ZN11StringTable11LoadStringAEPKcPPcS1_i -> __ZN11StringTable10LoadStringEPKcPPcS1_i).

## YR: the name aliases are applied on ELF (2026-12-14)

The LoadStringA trap survived 4caa5ea because yr_aliases.py looked up the
name_aliases.tsv rows verbatim: the file is written in the Mach-O spelling
(one leading underscore) and ELF symbols have none, so every row was skipped
on Android ("alias in undefined" was never true). The rows are now stripped
of that underscore when ELF, which applies the whole alias file (the audit's
55 alias pairs) instead of one at a time.

## YR: the next traps are the screen-effect states (2026-12-14)

fca224c's device run: ChronoScreenEffect::Active is past, the next trap is
NukeFlash::IsFadingIn. Both NukeFlash functions are 15-byte reads of
NukeFlash::Status (0x00A9FABC, already bound): IsFadingIn is Status == 1,
IsFadingOut Status == 2, now in yr/glue/yr_chrono.cpp from gamemd.exe's
disassembly (0x0053A110/0x0053A120).

## YR: PsyDom::Active (2026-12-14)

The device run after 6ccd5e9 stops at PsyDom::Active, the last of the four
tiny screen-effect state reads functions.csv lists (with NukeFlash's two and
ChronoScreenEffect::Active, all now defined from gamemd.exe's bytes).
0x0053B400 is 11 bytes: PsyDom::Status (0x00A9FAC0) != 0.

## YR: the COM ids and WideToCharString in one batch (2026-12-14)

After PsyDom::Active the next trap is OwnerDraw::WideToCharString, and the
link-closure audit's (d) batch is 109 COM ids with no definition:
- yr/glue/yr_ownerdraw.cpp: WideToCharString from the tree's RA2 twin
  (vendor/ra2-rebuild/src/strtable.cpp:867), exact behaviour.
- yr_data_obj now compiles the 15 MIDL *_i.c units of
  vendor/ra2-rebuild/include (nothing linked them). They are compiled with
  yr/sdk/iid32.h so IID is the Windows 16-byte layout: midliid.h's
  unsigned long field is 8 bytes on LP64. Verified locally with the NDK
  clang (all 15 compile; the GUID bytes are Data1/2/3/4).

## YR: the click path is one real function, not missing code (2026-12-14)

ProcessClickCoords is not unimplemented: gamemd.exe has exactly one function
at 0x00692300 and its symbol is ScrollClass::Resolve_Point
(vendor/ra2-decomp/data/manifest.csv). display.h declares the same address a
second time as DisplayClass::ProcessClickCoords and display.cpp calls it
under that name, but the decomp already implements it
(vendor/ra2-decomp/src/scroll.cpp:97) and house.cpp:2260 calls
Map.Resolve_Point. yr/glue/yr_display.cpp forwards the DisplayClass spelling
to that one implementation (Map is a MouseClass, which derives from
ScrollClass) instead of carrying a second copy of the code.

The same batch closes the two other traps the click run named:
- INIClass::GetTechnoType (0x00476EB0, yr/glue/yr_ini.cpp): read the entry as
  a string, then Infantry, Unit, Aircraft, Building TypeClass::From_Name over
  their type arrays, returning the first match.
- HouseClass::IonSensitivesShouldBeOffline (0x0053A130, yr/glue/yr_house.cpp):
  3 bytes, `xor al,al; ret` - always false.

## Java: the launcher log (2026-12-14)

Everything before the engine starts is now recorded, not just shown on screen:
- SessionLog (android/app/src/main/java/io/github/ra2native/RA2/SessionLog.java)
  sends every line to logcat and appends it to Logs/java.log next to the
  engine's log (Documents/Ra2Native when shared storage is available, else the
  app's private folder), fsynced, one rotation at 1 MB.
- RA2Application logs the process start; its uncaught-exception handler now
  writes the full stack trace to the same file (the Diagnostics record stays).
- LauncherActivity logs onCreate/onPause, every settings read and write (the
  file and the values) and the Play choice.
- RA2Activity logs the SDL library list (getLibraries), onCreate/onResume/
  onPause/onDestroy, the folder-picker flow, the in-place-or-copy decision and
  the nativeFolderChosen JNI call.
Compiled locally with javac against android-35's android.jar (SDLActivity
stubbed - SDL is fetched in CI, never copied here): exit 0.

## YR: the click crash is a missing return, not a missing function (2026-12-14)

The first tap on the menu after bd39cc9 crashed with SIGSEGV at fault address
0x3b9 and no trap in the log. Symbolized with the run's own unstripped
libmain.so: the fault is `ldr x8,[x0,#0x3b8]` (SlaveOwner) at the entry of
TechnoClass::Response_Select with x0 = 1, reached from the VoiceDeploy slot of
the vtable (a25c8c `blr QueueVoice`, no epilogue, falling into Response_Select).

Cause: TechnoClass::VoiceDeploy (gamemd 0x00708E00) is declared `int` but the
decompiled source has no return statement. That is undefined behaviour, and
clang emits no epilogue for it: QueueVoice returns to the next function in the
layout. The original binary returns normally at 0x708EA0 (its eax is whatever
the last call left; no caller reads it).

Fix: yr/fixups.json appends `return(0);` to VoiceDeploy's body. Verified with
the real generator (yr/tools/yr_units.py, 435 units) - the fixup applies and
the generated techno.cpp has the return.

The same class, found by scanning the shipped libmain.so for functions whose
last instruction is not a terminator (27958 functions; 10 candidates, of which
one is .plt): TechnoClass::VoiceCapture, VoiceEnter, VoiceHarvest, DisguiseAs,
InfantryClass::DisguiseAs and BuildingClass::VoiceDeploy also end in a call
with no return. Each original returns at a real ret (0x709050/0x709090/
0x70E2A2/0x522754/0x459C95) with garbage eax that no caller reads; all six got
a `return(0);` fixup and were verified in the generated units.

## YR: the duplicate names, one batch (2026-12-14)

The real YR link closure (build/run49307273555-combined/gen-yr/link_closure.json,
108 symbols - an earlier 63-name list was the RA2 side) plus an audit of
same-address/different-name functions found 12 where the build references a name
nothing defines while the same gamemd address is implemented under another name.
Fixed with the mechanism that fits each:
- call-site renames via yr/fixups.json: Map.sub_657CE0() ->
  Map.Complete_Radar_Refresh() (map, saveload, techno; 8 calls),
  Line_In_Bounds -> Clip_Line_To_Rect (planmgr, radbeam), the local OwnerDraw
  struct in mpscore.cpp -> Get_Display_Rect, and ConvertIMECharToWide's
  WPARAM/LPARAM declaration -> (unsigned int, long).
- forwards in yr/glue: OwnerDraw::DrawItem -> Draw_Item (yr_ownerdraw.cpp),
  INIClass::GetSection -> Find_Section (yr_ini.cpp), UI::CenterWindow ->
  Center_Window_Within_Window (yr_ui.cpp), InputManagerClass::DoSomething ->
  WWKeyboardClass::Clear (yr_input.cpp), Speech_Name -> FUN_00752460
  (yr_vox.cpp), LightningStorm/PsyDom::PrintMessage -> FUN_0053AE00/B410
  (yr_ion.cpp). Each was checked not to recurse.
- yr_aliases.py now also accepts ELF's one-underscore C++ spelling, so the
  automatic functions.csv-name binding runs on Android too.
All 336 fixups verified with yr_units.py (435 units).

## YR: the menu-tap crash was a failed surface lock (2026-12-15)

After the click-path batch, a tap in the menu crashed with SIGSEGV at fault
address 0x13689e and no trap. Symbolized with the run's unstripped libmain.so:
XSurface::Draw_Ellipse wrote through Lock()'s NULL. DSurface::Lock returns
NULL while the window is not in focus (Restore_Surface's
!WindowedMode && !GameInFocus), and the port keeps rendering the menu when
unfocused (the phone was locked during the adb test); RA2's menu simply never
draws a radial indicator. The original never draws while unfocused, so it has
no check; Put_Pixel does, and Draw_Ellipse's own result is Unlock()'s, so the
fixup makes it return false. Device check after the fix: four taps, no trap,
no crash.

## YR: the UI/data and codec trap batches (2026-12-15)

The YR closure (108 symbols) shrinks by these, all verified with yr_units.py:
- MSTextLayout is the original's BinkHandle (same five gamemd addresses), so
  yr/glue/yr_msbink.cpp forwards through a heap BinkHandle (the storage is the
  32-bit size, 0x34) with fixups widening the truncated Surface* arguments.
- Data defined as the original stores it: ObjectType SelectShapes/Pip2Shapes
  (NULL), OwnerDraw combo-drop HWNDs (NULL), Game::bVideoBackBuffer (true),
  TeamEvent/TeamNumber (0). The sidebar shape statics are really
  DAT_00B0B468/6C/70 (fixup, no split storage), and EnableMPSyncDebug is the
  same byte as DAT_00B04880 (fixup).
- LCW_Comp gets its C linkage (lcw.h declares it extern C; the body was
  already the RA2 transliteration); TechnoClass::ForceCreate returns false
  like the original's shared base slot; VeinholeMonsterClass::Class_Of
  returns Rule->VeinholeTypeClass.
- ELF label spellings: the StringTable::LoadStringA alias target, the
  member-alias owner symbol in yr_units.py, and the two FUN_0072D450/
  FUN_0072E280 asm labels in ownrdraw_native.inc (Mach-O has two leading
  underscores, ELF one).
- Reports not yet integrated: the VQA/voxel codec group (ASM_UnVQ*, SOS,
  AudioUnzap - movie playback) and the Int<64>/getch group, in
  C:\Users\justi\AppData\Local\Temp\opencode\yr-batch-codec.md.
Device check: the YR menu runs four taps with no trap and no crash; RA2 still
runs the same taps.

## YR: the VQA codecs, the reference touch model, scrollbars (2026-12-15)

- yr/glue/yr_vqa_asm.cpp: the ten VQA/audio C symbols of the codec batch, with
  the project's VC6 32-bit long types (RA2_ULONG/RA2_LONG) as their headers
  declare them (the first push failed on LP64 `unsigned long`).
- touch.cpp: the IronHarborMobile model - one finger is the left button (band
  box, sidebar slider/list drag), two fingers pan, a hold's right click fires
  when it matures, a second finger takes over a band after releasing it, the
  survivor is re-anchored (its lift is not a tap), a tap clicks at the lift
  point. tests/touch_gestures_test.cpp updated and passing locally
  (g++ -std=c++17 -Wall -Wextra).
- port/src/user32.cpp: a window keeps Windows' canonical class name
  ("ScrollBar" for the game's "Scrollbar"), the menus' missing scrollbars'
  root cause: OwnerDraw::InitializeCtrl compares the class name with strcmp
  and installed SysListViewHandler instead of ScrollBarHandler.
- host.cpp: a three-finger tap toggles a performance overlay (FPS, frame
  time, window size, RSS); the SDL pointer and the game cursor stay hidden on
  touch (RA2_NATIVE_TOUCH_CURSOR keeps both).
- Cursor audit (yr-cursor.md): the shape table, frame layout and action
  mappings already match the original; no cursor symbol is trapped. The
  visible suspects left are asset/host policy, to be checked on the device.
- Power bar audit (yr-scrollbars.md): the YR code path is complete and
  nothing on it is trapped; its global DAT_00884B8D is the member
  Map.IsSidebarActive, already aliased in yr/data/member_aliases.tsv.

Device check: YR taps run with no trap and no crash on 49463285669.

## U0: the PLAN1 reconciliation and the baseline (2026-12-15)

Status: passed (the earlier gates are reconciled below; the baseline receipt exists).
Source: `709fc10` (PLAN1/docs only; the code is `5b0490b`, the last code commit).
Device baseline: POCO 2412DPC0AG, Android 17 (SDK 37), arm64-v8a, serial
adb-PVIJX4R4TGN7AIRS-QxxMVT; installed APK `build/run49496029709/app-debug.apk`,
SHA-256 87210A96E13BF124426D18CEBF26B4221CF1A5BC0D907C03529BB7F7B1E1D1AC (run 49496029709,
green: arm64 + combined + apk).

PLAN.md A01-A20 against this HEAD (re-verified in the tree, not taken from the old
audit):

| ID | Now | Evidence |
|---|---|---|
| A01 | addressed | .github/workflows/android.yml has no continue-on-error; the combined job's failure failed runs 49461517963 and 49473582256. |
| A02 | carried open | yr/combined.cmake:48 and :218 still pass -Wl,--allow-multiple-definition; per-engine localization is in place (--keep-global-symbol, combined.cmake:227). |
| A03 | addressed structurally | one_game.cpp:96-98 declares the section boundaries in extern "C". |
| A04 | addressed | yr/yr.cmake:319 passes --objcopy/--only for the YR units; the YR initialisers run (268 after the original data, PROGRESS). |
| A05 | carried open | alias_defsym/entry alias flags remain (combined.cmake:218); ELF name binding improved (yr_aliases.py). |
| A06 | addressed for Android | __cxa_atexit is engine-scoped (one_game.cpp:99-105); finalize_engine is the Apple path only. PLAN.md's appendix keeps three proofs open. |
| A07 | carried open | engine_marker.c:12-13 still names Mach-O sections (__DATA,__bss). |
| A08 | addressed | defer_initializers.py is run with --objcopy and an explicit unit filter for YR (yr.cmake:315-326). |
| A09 | addressed | one process-wide JNI bridge (host_android.cpp); the single nativeFolderChosen export is in the combined library. |
| A10 | addressed | one_game.cpp settings_path has an explicit Android branch (Documents/Ra2Native); the HOME path is the macOS/iOS one. |
| A11 | addressed on the main path | engine_teardown runs the engine's registrations; G5's device switch soak stays open. |
| A12 | addressed | build.gradle builds the combined target; the apk job's "Verify the packaged libmain.so is the combined library" step passes. |
| A13 | carried open | per-game saves/settings isolation is implemented (RA2.INI/RA2MD.INI); the device switch test is G5. |
| A14 | carried open | one_game.cpp:226 still readlinks /proc/self/exe on the desktop path. |
| A15 | addressed | combined builds through ccache too (the combined job's ccache steps). |
| A16 | carried open | lifecycle audit is a runtime gate (G3/G5). |
| A17 | in progress | the YR closure is the work queue (link_closure.json; batches in PROGRESS). |
| A18 | carried open | the MCV voice report is a runtime check (G5). |
| A19 | carried open | desktop-executable CTests in combined.cmake remain host-only. |
| A20 | addressed by this entry | receipts distinguish RA2-only, YR-only and combined.

## U1-U5: implementation receipts (2026-12-15)

Source: the commits named below on android-port. Baseline device: POCO 2412DPC0AG,
Android 17 (SDK 37), arm64-v8a.

| Gate | Commit | Host test | CI | Device |
|---|---|---|---|---|
| U1 portrait launcher, Mobile/PC, Mobile default, modality | 38d5c96 | javac (android-35 android.jar) exit 0 | run 49509611050, green (arm64 + combined + apk) | pending: needs the APK with U1 installed |
| U2 250 ms arm vs 450 ms right click | af38959 | touch_gestures_test: all checks pass, incl. 249/250/251 and 449/450/451 | run 49509611050, green | pending |
| U3 ordered zoom steps + pinch/pan mode | 901991d | touch_gestures_test: all checks pass, incl. pinch-crossing/centroid | run 49511856611 (with U4a), pending | pending: RA2 and YR zoom anchor checks |
| U4a rail model | 34d2bb3 | command_rail_test: all checks pass | run 49511856611, pending | n/a (model) |
| U4b in-game rail | 914c83d | none (host.cpp needs SDL) | not yet dispatched | pending |
| U4c launcher rail editor | 54af29d | javac exit 0 | not yet dispatched | pending |
| U5 overlay phases | 8764829 | none (host.cpp needs SDL) | not yet dispatched | pending: overlay-on/off overhead |

Unresolved / next: push U4b-U5 once 49511856611 ends, then device-test
launcher portrait, Mobile/PC cursor, gesture timings, rail interaction and
the overlay, and only then start U6. |

## PLAN1 U1-U5 audit fixes and early device receipts (2026-12-15)

Status: source fixes committed, CI green through d7a85e5, the device matrix still
pending on the owner's phone. No gate is claimed passed by this entry alone.

CI runs (exact SHAs):
- 49515275779 @ ccac16d: failed, the U5 compile error below (arm64 + combined).
- 49516602158 @ d225f43: green (arm64, combined, apk). APK SHA-256 07DD763C...C0727.
- 49518977599 @ d7a85e5: green (arm64, combined, apk). APK SHA-256 15A0D03C...38890.
- 49521449720 @ d9c157f: pending when this was written.

Commits after the U1-U5 receipt table:
- d225f43 U5: SDL3's SDL_GetCurrentDisplayMode returns a pointer (49515275779 caught it).
- 4b5d43f Touch tests: band takeover and survivor re-anchor (host test passes).
- 99cbb7c U4c: the editor previews the rail's real tile height.
- c1fc11e Android test hook: RA2_NATIVE_* environment from an adb extra.
- dc283ab U4b: 30-point tiles with rows capped by the usable height (the old
  40-point tiles made a 464-point rail on a 375-point screen), reload on entering
  play, clamped saved place, opacity on the rail and tiles, modifiers released on pause.
- d7a85e5 U5: the second's worst frame (it was never written) and input/game/present
  averages and p95; the overlay sits beside the rail.
- 81aef1b U5: the stats math in platform/sdl/perf_stats.hpp with tests/perf_stats_test.cpp.
- d2c64d4 U1: the SDL pointer switches with the profile, not once per process.
- d9c157f U3: port/include/ra2port/zoom_steps.hpp shared by both engines, with
  tests/zoom_steps_test.cpp (order, anchors, bound, sequential-vs-coalesced).
- e73a069 U4: a control group tile recalls on tap, assigns on a 500 ms hold
  (Ctrl+digit), centres on the game's double press.
- d5ae485 Android test hook: the --play/--skirmish harness switches from the environment.

Device evidence so far (POCO 2412DPC0AG, Android 17, arm64-v8a):
- Launcher portrait: uiautomator hierarchy rotation=0, bounds [0,0][1220,2712];
  the game's SurfaceView is 2712x1220 at rotation=1 (the game stays landscape).
- The launcher shows the Mobile profile with its touch note and Customize command
  rail (the saved enh_controls=mobile); the rail editor opened on the device and
  its onPause saved enh_rail=v1;... (18 items) to the one settings file.
- Two-finger tap: the device had enh_twofinger=none, so the gesture did nothing by
  setting; it is rightclick now (the owner asked for the deselect action).
- Not yet verified on device: the PC profile and its cursor, the 249/250/251 and
  449/450/451 ms boundaries, pinch anchor stability in RA2 and YR, rail
  scroll/drag/collapse/tap in play, the three-finger overlay. The owner is using
  the phone; these need it in the foreground.

## PLAN1 U6 device evidence (2026-12-15, APK 11DB7809)

Status: the gesture/rail/overlay items below are verified on the device; the
benchmark campaign has its baseline started (not finished), and the phone is
now disconnected from adb (wireless debugging off), so nothing more can run
until it is reconnected.

Source and APK: run 49526408001 @ f296bd1 (arm64 + combined + apk green),
installed APK SHA-256 11DB7809896DB410F828A393AFC372082E7503029E22B35FB96AE5825909C9C6
on the POCO 2412DPC0AG, Android 17 (SDK 37), arm64-v8a.

Device receipts, from the game's own log (Documents/Ra2Native/Logs/ra2-native.log):
- Launcher: uiautomator hierarchy rotation=0, bounds [0,0][1220,2712] (portrait);
  the game SurfaceView is 2712x1220 at rotation=1 (the game stays landscape).
- Modality follows the profile, not SDL's capability: "host: control profile
  Mobile (mode 2)" with enh_controls=mobile and "host: control profile PC
  (mode 0)" with enh_controls=classic.
- YR r-pinch (scripted two fingers, midpoint moving 424-429,308): 19 anchored
  zoom steps 2.000 -> 3.071 -> 2.500, "anchor error 0.00,0.00" at every step;
  mapcheck at 2.5x: 8710 pixels, largest error 0.0001, 0 come back as another;
  no click during the pinch.
- RA2 (game=ra2), the same script: 19 anchored steps, anchor error 0.00,0.00;
  mapcheck at 2.5x: 8710 pixels, largest error 0.0001, 0 come back as another.
- Two-finger tap (both engines): "touch: two-finger tap: right click"
  (enh_twofinger was none on the device, which is why the owner saw nothing;
  set to rightclick).
- Three-finger tap (both engines): "host: performance stats on (three-finger
  tap)" toggles the one existing overlay.
- Rail (YR skirmish, real taps): the FIRE tile: "host: toggle FIRE on"; the grip:
  collapsed, "host: toggle FIRE off" (the held modifier released) and
  enh_rail persisted with collapsed=1; the C1 tile: "1 (control group)
  pressed"; an 800 ms hold: "Ctrl+1 (assign group) pressed" and
  "host: rail group 1 assigned".
- Baseline benchmark (YR skirmish idle, 120 s): the first run measured 7 stats
  windows, fps 126-135, logic ~130/s, p95 8-10 ms, 1% low 66-113, RSS 418 MB -
  but the phone's screen slept mid-run and paused the app, so it is not a
  finished baseline. bench/run.ps1 now keeps the screen on.

Not yet verified: the PC cursor visually (the modality log is the receipt), the
250/450 ms boundaries on the device (the host tests cover them), the rail scroll
gesture, and the U6 campaign itself. Next: reconnect the phone, rerun the
baseline scenes, then the heavy/3k scenes.

## PLAN1 U6 device benchmarks: start-present and the instant ceiling (2026-12-16)

The phone: POCO 2412DPC0AG, Android 17 (SDK 37), arm64-v8a. The screenshots and
logs are in %TEMP%\ra2bench\<scene>-<time>-<tag> (manifest, monitors.csv,
ra2-native.log, summary.json). fps/p95/1% low are the medians of the measured
window between the "bench: STARTED" and "bench: DONE" markers (warm-up
dropped); the stages are the overlay's wall-time bands.

| scene | game | APK SHA-256 | fps | p95 ms | 1% low | stages avg ms (game/present/input) | spawns | units |
|---|---|---|---|---|---|---|---|---|
| start-present | RA2 | D54EAE25...C29 | 62.0 | 16.5 | 56.5 | 10.0 / 6.0 / 0.0 | 500 ok, 0 no room | 254 |
| start-present | YR | C9B19A05...AF8 | 71.0 | 15.0 | 64.0 | 2.1 / 5.95 / 5.95 | 500 ok, 0 no room | - |
| 500-instant (as defined) | YR | C9B19A05...AF8 | 1.0 | 30.4 | 28.0 | 1420.5 / 14.6 / 0.0 | 79895 ok, 0 no room | - |

- start-present = "spawn MTNK x500" as ONE burst at the first harness frame
  (RA2_NATIVE_ORDERS="+1 spawn MTNK x500", no repeat). Both games: every
  spawn succeeded and the midpoint anchor error was 0.00 at every zoom step.
- 500-instant was defined as "+1800/1 spawn MTNK x500": 500 EVERY frame, not
  500 at once. Over about 160 frames 79,895 tanks were created (no "no room"
  at all), game time reached 1420 ms a frame, RSS 792 MB, and the phone became
  unresponsive; the scene now reads "+1800 spawn MTNK x500" (one burst).
- The spawn ceiling is therefore not 500 and not 80k: the ring search kept
  finding cells; the limit observed is CPU/memory (the 80k run at 1 fps), not
  "harness-spawn: no room". No run has produced a "no room" line yet.
- units = the count in the last harness-state line; RA2's 254 of the 500 spawned
  is the enemy AI's kills over the measured window, not a spawn failure.
- Zoom defects seen on device and fixed in source since (not in these APKs):
  the 1.0x crossing logged a 57 px anchor error (a stale pixel origin), and the
  pinch jumped up to 6x per event; the current tree reads the origin after its
  update, rebases impossible span jumps and slew-limits a frame's zoom to 8%.

## Mod port batches (B1-B7)

- **B1, INI and registries**: the extension layer's engine wiring is in
  (`63a353f`). `yr_ext_registry.hpp` holds the armor type registry, seeded with
  the engine's own names so index i is ArmorType i, extended by `[ArmorTypes]`
  (`Name=<armor>` inherits that armor's multipliers). `EngineIniSource` adapts
  `INIClass` (`Get_String`, `Entry_Count`/`Get_Entry`), and `YR_Ext_Load_Rules`
  runs right after `Rule->Initialize(*RuleINI)` (a fixup of the scenario unit).
  Host test: `tests/yr_ext_registry_test.cpp`. Device check: the
  `ext: armor types ...` line read from the real rules INI.
- **B2, AttachEffect**: the techno path hooks are wired through a C bridge.
  The extension logic (registries, the per-type data, the per-techno side table
  keyed by the techno's pointer) lives in `ra2_port` (`port/src/yr_ext_host.cpp`,
  reached through `ra2port/yr_ext_host.h`), because the YR units define `_WIN32`
  for the VC6 headers and libc++ then takes its MSVC/Windows configuration
  against bionic and does not compile (reproduced locally with NDK 27:
  `<vector>`/`<map>` fail in `locale_win32.h`, `<string>` alone is fine). The
  unit side (`yr/glue/yr_ext_engine.cpp`) is C only: it passes `INIClass`
  pointers, armor names and type names across. Hooks: attach on
  `TechnoClass::Init` from the type's `AttachEffect.AttachTypes`, tick and
  expiry on `TechnoClass::AI`, the armor multiplier on the damage seam in
  `TechnoClass::Take_Damage`, and the entry erased in the destructor (fixups of
  the techno unit). The overlay INI (`RA2_NATIVE_EXT_INI`, on Android through
  the `ra2_env` intent extra) adds test or mod sections without touching the
  user's rules. Host test: `tests/yr_ext_host_test.cpp` drives the bridge
  (attach, halved damage, expiry, destroy, unknown type). Device check: spawn
  MTNK with an attached effect from the overlay and read the
  `ext: ... armor x0.50` line.

## PLAN2 (authoritative since 2026-12-16)

- PLAN2.md (commit f0215ed) supersedes the scheduling, architecture and release
  policy of PLAN1/PHOBOS-PORT-PLAN/MOD-PORT-ROADMAP/CI-RUNBOOK where they
  conflict. Integrate first; the full physical device campaign qualifies the
  final integrated candidate. All APKs (Vanilla, Phobos, Ares+Phobos) are
  private in RA2ModernFiles.
- P0 batch (`1f319c0`): every APK now goes to the private `nightly` release in
  RA2ModernFiles (read back and hashed before delivery is claimed; the token is
  in that step's environment only); docs-only pushes skip the build; Gradle
  dependency resolution retries a verified transient error (429/5xx/reset) up
  to three times; `mod-inputs.yml` logs fixed labels only and validates write
  access with a sentinel that is read back, deleted and verified gone (run
  49691858503, success); the hook-status sidecar migrated to `phobos_revision`
  + `hooks` (the 58 IDA notes kept, the 0x%08X key format fixed so they apply)
  and the report now shows the pinned revision
  `6878a4949cc54e19cf998b7b7656091779485d0f` and 2 implemented hooks.
- B1/B5 batch (`9701d32`): custom armor reaches the live damage and threat
  paths - `Armor_From_Name` resolves `[ArmorTypes]` names and every
  warhead-versus-armor read in `combat.cpp`/`techno.cpp` goes through the
  extension accessor, so no read indexes the engine's `Modifier[]` out of
  bounds. Warheads are enumerated and cached at load. The extension layer is
  opt-in (`RA2_NATIVE_EXTENSIONS`, default off: inert, no allocations or logs);
  `yr_ext_source_release` drops the engine INI after the load pass; CI runs the
  extension tests under ASan/UBSan.

## Ares seam reconciliation and the zoom/rail batch (2026-12-16)

- `6bbdeb5` (run 49715048688, four jobs green): the `ares-phobos` lane's first
  real failure was configuration, not code - 16 fixup rows matched nothing once
  the pinned Antares fixups were applied after ours, because ten of our rows had
  already consumed the same original text. Those rows now carry
  `skip_with_extension` and are left out only when an extension is configured
  (the Phobos-only build is unchanged), so Ares's fuller logic applies at those
  seams; the techno-destructor hook moved before the managers, out of the
  `PlanningToken` block Ares edits. The pinned ra2yr-ares now configures,
  compiles and links against our engine. Re-adding our AttachEffect tick at an
  anchor Ares does not edit is the follow-up.
- `4a7d5ea`+`d4c18bf` (run 49719398275, four jobs green): the pinch stopped
  working through a backlog - `ZoomSteps` keeps at most `kKeep` (4) samples and
  a direction reversal drops the other direction's waiting samples, so the zoom
  tracks the fingers instead of replaying stale motion; each kept sample still
  keeps its own midpoint anchor. A "Command rail size" row (100/85/70%) now
  writes `command_rail::Config::scale`, which the rail had but nothing exposed.
  Host test `tests/zoom_steps_test.cpp` covers the bound and the reversal.
- `d4c18bf` APK (sha 4E2214B5...F232) installed with `adb install -r`, data
  kept, launched without a crash, force-stopped: smoke test only, not the
  physical zoom campaign.

## Mods in the launcher (2026-12-16)

- `fbd31b8`+`bcd35dd` (runs 49726454559 cancelled by the follow-up push,
  49728083155 success, four jobs green): the portrait launcher has a
  `04 / Mods` section - one row per `Mods/<name>` for the chosen game plus
  vanilla, the chosen one marked IN USE, a summary under Play naming what
  Play will start, and a per-game choice (`mod_ra2`/`mod_yr`, the keys
  main.cpp reads) saved on the tap. `ModsCatalog.java` mirrors
  `mod_catalog.hpp`/`mod_import.cpp` (the same `[Mod]` keys, nested root,
  `Game=` filter, and the rule that a folder shipping `ares.dll` needs
  Ares); a mod the build cannot run is marked and unselectable.
  `tests/ModsCatalogTest.java` runs in CI with javac/java.
- The layers are launcher switches (`ext_phobos`, `ext_ares`; `64b083b`,
  run 49729957765, four jobs green): both default on. main.cpp checks a
  mod's requirements against the switches (`off` counts as absent) and
  turns the layer on for a mod's start (`RA2_NATIVE_EXTENSIONS`), so a
  launcher start and an adb start agree; vanilla still starts with the
  layer off. A layer switched off clears a selection that needs it. The
  shipped APK has no Ares (`BUILD_ARES`/`kBuildOffersAres` false), so its
  switch is disabled and Ares mods stay NEEDS ARES; an APK from the
  ares-phobos lane defines `RA2_NATIVE_ARES` and gets both layers on.
- APK `64b083b` (sha 24C661A5...F740) is verified in the private nightly
  but not yet installed: the phone was off the wireless adb link when the
  install ran (the earlier `d4c18bf` APK remains installed).

## Session state (for a context compaction, 2026-12-16)

1. Goal: native Phobos/Ares mod capabilities in this RA2/YR Android port,
   batched B1-B7 (docs/MOD-PORT-ROADMAP.md, PHOBOS-PORT-PLAN.md), with real
   device validation.
2. Branch: android-port; last pushed 64b083b (run 49729957765, all four jobs
   success, including the Ares+Phobos lane).
3. Phone: POCO 2412DPC0AG, Android 17, arm64. Latest installed APK
   4E2214B51660066D9398A72DCA202BD6FC78D255F1FEBFD519FAA6D765B0F232 (d4c18bf);
   64b083b (24C661A5...F740, the Mods section + layer switches) is in the
   private nightly and installs at the next adb connection - the phone was
   off the wireless link at install time.
   Settings: controls=mobile, twofinger=rightclick, zoomgestures=on, game=yr.
4. Next step: install 64b083b and check the Mods section on the phone, then
   re-add the AttachEffect tick (and the other seams marked
   `skip_with_extension`) at anchors Ares does not edit.
5. Rules: one CI run and one quiet watcher; extension state only in side
   tables or parallel registries (never new members on saved engine classes);
   Phobos is GPL and reusable, Ares/ra2yr-ares are BSD-4-Clause (never
   combined into a distributed build), YRpp is reference-only.
