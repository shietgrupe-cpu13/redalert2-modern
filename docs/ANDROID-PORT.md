# Native RA2/YR on Android (arm64, SDL3)

Goal: the decompiled engine of this repository, running natively on Android ARM64 against SDL3,
starting with Red Alert 2 and then Yuri's Revenge, without replacing reconstructed gameplay code.

This document records the plan, the findings and the evidence for each milestone. It is updated as
the port progresses.

## Upstream state (inspected at fork time, 2026-12-12)

- `meastes/redalert2-modern` main, commit `ec1e5b1`: a native SDL3 port of Red Alert 2 (rebuild tree
  of redalert2-decomp) for macOS, iPhone/iPad and Windows x86_64. Yuri's Revenge is built from the
  pinned `vendor/ra2-decomp` tree, and a combined app (`RA2_NATIVE_COMBINED`) exists.
- The platform layer already has: the SDL host with touch controls (`platform/sdl/touch.cpp`), the
  first-run setup and Enhancements page, Bink video, mod import, and a `hostos` service interface
  (`platform/sdl/host_os.hpp`) implemented per platform (`host_apple.mm`, `host_win.cpp`).
- Open upstream work that overlaps: PR #4 "Native x86_64 Linux build" (draft, wormeyman), and
  issue #3 "Android support". The issue's own analysis (wormeyman) lists what Android needs:
  - an arm64 Android target in the probe and layout scripts,
  - the game built as SDL's `libmain.so` with a Gradle project and `SDLActivity`,
  - `-fsigned-char` (char is unsigned on Android arm64; the game expects signed),
  - a small Android host file,
  - `android_dlopen_ext` or a cached copy for loading both engines in the one-game build,
  - importing game files through the system folder picker into app storage,
  - a real arm64 phone to test (an x86_64 emulator hides the signed-char problem).

## References

- `shietgrupe-cpu13/RA2AndroidPort-private` (read-only clone under `.reference/`): a complete Android
  port of the ra2-engine codebase with SDL2, Gradle, SDLActivity, SAF game-file importer, touch
  controls, launcher, mod manager and diagnostics. Its proven pieces to adapt:
  - `android/app/build.gradle` + `jni/CMakeLists.txt`: libmain.so, `arm64-v8a`, `ANDROID_STL=c++_shared`,
    `-ffp-contract=off`, 16 KB page-size support, release signing rules, versioning from VERSION.
  - `org.ra2.engine.SetupActivity`/`RA2Activity`: SAF folder picker and the import into app storage.
  - `TouchLayout`/`TouchSettings`: touch layout and gesture tuning.
  - `Diagnostics`: logcat/report capture.
- `shietgrupe-cpu13/AndroidDevSkill` (read-only clone under `.reference/`): the porting methodology
  (evidence gates G0-G9, CI-first development, rolling nightly policy).

## Architecture decisions

1. **One engine, upstream code**: the Android port is the same engine built for `ANDROID`
   (`platform/android/host_android.cpp` implements `hostos`). No gameplay code is rewritten.
2. **SDL3**: the upstream platform layer is SDL3; Android uses the same SDL3 host, not the SDL2 of
   the reference port.
3. **CI first**: the NDK build runs on GitHub Actions (`.github/workflows/android.yml`); the local
   machine only edits and dispatches. The first milestone is `ra2-native` linked for arm64-v8a.
4. **Probe/layout/link tools get an `android` target**: `-fsigned-char` and no `-arch arm64` in
   `ra2_probe.py`; the NDK sysroot's headers as the host headers; ELF system exports in
   `link_closure.py` (NDK platform stubs, `libc++_shared`, clang builtins).
5. **Packaging later**: after the executable links, the game becomes `libmain.so` + a Gradle app
   using SDL3's Android template, with the SAF importer and the existing touch controls.

## Touch controls

The Enhancements page (Options -> Enhancements) is the controls configuration; its
settings live in the one settings file the native engine reads, so the page and the
game cannot disagree.

The launcher (portrait) shows the two control profiles, Mobile and PC, and the
command rail editor; the Enhancements page (Options -> Enhancements) keeps the
detailed rows. Both read and write the one settings file the native engine reads,
so the screens and the game cannot disagree.

The Mobile/PC profile (the launcher; PLAN1 U1) is a view of the existing control
scheme (Classic is the original mouse, Modern is left-select/right-order, Mobile
and Hybrid are the touch schemes):

| Profile | Stored scheme | Behaviour |
| --- | --- | --- |
| Mobile (the fresh-install default) | mobile or hybrid | touch input, no pointer: the SDL cursor and the game's own cursor are hidden, the touch controls and the command rail are shown |
| PC | classic or modern | standard mouse and keyboard, the pointer and the game's cursor shown, no touch rail |

Existing saved values keep their meaning: classic/modern show as PC, mobile/hybrid
as Mobile. Choosing PC writes classic (the original desktop rules) unless the saved
value is already classic or modern; choosing Mobile writes mobile. Mobile is the
default of a new Android install.

Deployment goes through the game's own command (`Command_Deploy`, the D key's: MCVs, GIs,
Siege Choppers, Desolators and mod-defined units by their real rules), never by editing
unit state. Other rows: tap-again deployment, double-tap type selection, the two-finger
tap action (right click or nothing), long-press time, double-tap time, gesture
sensitivity, camera speed, edge scrolling, and Reset controls. Pinch zoom is the
existing Zoom gestures row. Rows apply to the next touch (the gesture layer reads them
per event) and are saved on Accept.

The gesture recogniser (platform/sdl/touch.cpp) is RA2AndroidPort-private's
TouchGestures, adapted to the reference's model: one finger drags the map (a swipe over
the sidebar wheels its list); a finger held still for 250 ms arms the band box, and a
drag from then on selects from the down point; a stationary hold released after 450 ms
is a right click, released before it is a tap; a tap clicks where the finger lifts; two
fingers pan, a pinch zooms (an explicit pinch/pan mode with hysteresis), and a
two-finger tap is the configured right click (never in a menu); a second finger takes
over a band box (releasing it) and the surviving finger continues without a phantom
click; a new dialog drops the gesture begun in the old one and a menu ignores a tap at
the same spot within 300 ms of the last click (no click-through).
tests/touch_gestures_test.cpp covers these on a host, including the 249/250/251 and
449/450/451 ms boundaries, the double-tap and dialog-scoping regressions.

In play the SKEYS command rail (platform/sdl/command_rail.cpp, host.cpp) replaces the
fixed toggle column: a fixed-width column of shortcuts (Fire, Move, Add, A-Move,
Deploy, Guard, C1-C10, Keys, Esc) whose order, visibility, tile zoom, colour and
opacity are edited in the launcher's rail editor and stored as the enh_rail value of
the same settings file; the grip drags it, a grip tap collapses it, the body scrolls,
and a tile tap dispatches. C1-C10 assign the current selection on a tap and recall it on a hold. An empty selection leaves the group unchanged. A quick repeated hold centers the view. The rail is hit-tested before the battlefield gestures and
never follows a battlefield zoom.

Verified on the device (POCO X7 Pro, Android 17, arm64): the app starts with the game
folder read in place, its data in Documents/Ra2Native (Game, Logs, Mods, settings,
in_place), the main menu shows and settles its dialogs, and taps in the YR menu run
without a trap or a crash. Not yet verified on a device: the portrait launcher, the
PC profile's cursor and mouse/keyboard, the gesture timing boundaries, rail
interaction, tap-again deployment in a running skirmish, and the Enhancements page.

## Milestones and evidence

| Milestone | Gate | Evidence |
| --- | --- | --- |
| M1: `ra2-native` compiles and links for arm64-v8a (NDK) | G3 | CI run 48840683111 passed; the artifact `ra2-native-android-arm64` is an ELF 64-bit AArch64 executable (57,786,216 bytes, `llvm-readelf -h`) |
| M2: Gradle APK with `libmain.so`, launches to the first-run screen | G4/G5 | APK artifact, logcat, device screenshot |
| M3: imported game files, main menu renders | G6 | device screenshot, logcat |
| M4: skirmish gameplay with touch controls | G7 | device recording/log, replay determinism |
| M5: performance, low-end tuning, regression suite | G8 | frame-time traces, ctest |

## Progress log

- 2026-12-12: upstream forked and cloned into `E:\RA2DEC`; references cloned;
  `platform/android/host_android.cpp` added; CMake/ra2.cmake/tooling Android branches added; CI
  workflow added. First CI run dispatched.
- 2026-12-12 (CI iterations, run ids 48824848655, 48825142464, 48825259922, 48825878354,
  48826371966, 48827065038, 48827708649, 48828370326, 48829231706): fixed `setup-android@v3` (the
  runner image has no `tools` package) by calling `sdkmanager` from `ANDROID_HOME`; the probe reads
  `RA2_LLVM_MINGW` from the environment; SDL3 3.4.2 renamed `SDL_AndroidGetInternalStoragePath` to
  `SDL_GetAndroidInternalStoragePath`; `futimes` is absent from bionic (`SetFileTime` uses `futimens`
  on Android); bionic has no `backtrace` before API 33 (`ra2port/backtrace_port.hpp` unwinds with
  `_Unwind_Backtrace`, verified to link at android-24); `sin_len` exists only on the BSDs;
  `mod_import.cpp` needs `<unistd.h>` for `rmdir`; the Android link branch no longer uses the
  Mach-O alias list; the mingw SDK rewrite for Android renames the MS intrinsics clang has as
  builtins and the Winsock `select`, pre-includes bionic's `string.h` (included by mingw's
  guiddef.h inside `extern "C"`), drops the `off64_t` redefinition, declares `aligned_alloc`
  (API 28+, implemented in `port_core.cpp`), keeps wchar_t as the compiler's own type and compiles
  with `-fms-compatibility-version=19` (char16_t/char32_t for libc++).
  Configure for arm64-v8a passes; the local SDK test TU (`windows.h`, `comutil.h`, `excpt.h` with
  the unit flags) compiles with the NDK 27.2.12479018 clang.
- Local evidence: the NDK 27.2.12479018 at `E:\Android\Sdk\ndk` compiles `host_android.cpp`,
  `kernel32.cpp`, `port_core.cpp`, `run_progress.cpp`, `app_mode.hpp` and the SDK test TU for
  `aarch64-linux-android24` with no errors (single-file `-fsyntax-only` checks, not a full build).
- Game files for testing: `D:\Games\Red Alert 2\Game` (own copy, never bundled).
- 2026-12-12: **first device run.** The CI APK installed on the POCO X7 Pro (Android 17, arm64-v8a)
  and started; it crashed with SIGSEGV at startup. The tombstone showed the crash inside
  `linker64 call_constructors` -> the units' C++ static initialisers (`MouseClass`,
  `ScrollClass`, `TabClass`, `SidebarClass`, `PowerClass`, `RadarClass` constructors) ->
  `ra2port::os::monotonic_ns()` - they ran at `dlopen` time, before the port loaded game.exe's
  data. Fixed by the ELF initialiser deferral above. The device also showed a page-size mismatch
  dialog, so the Gradle build now passes `ANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON`.
- 2026-12-12: second device run (same APK): the loader-time crash is gone (the initialisers run after the
  data now), the process then died in `install_crash_handler` (`dladdr`) with another corrupted
  pointer. The device (POCO X7 Pro, Android 17) showed the system's "not 16 KB-compatible" dialog for
  `libSDL3.so`, `libmain.so` and `libc++_shared.so`: the APK predates the page-size flag, and a
  misaligned ELF mapped on a 16 KB-page device is the likely cause of the corrupted pointers. The
  next APK is built with the flag and is being tested.
- 2026-12-12: the corrupted pointers were the link closure's traps: the NDK stub libraries are
  stripped and GNU `nm` reads only `.symtab`, so `stderr`, `stdout`, `dladdr`, `dlsym`, `pow`,
  `log`... were taken for missing and replaced by trap functions (`stderr` as a "function" is why
  `fprintf` faulted). The Android closure now uses llvm-nm, and the stub API level comes from the
  compiler's target triple (the NDK toolchain leaves `CMAKE_SYSTEM_VERSION` at 1, so the API folder
  lookup found nothing). `atexit` (declared by bionic, not exported by the stubs) is provided by
  the port over `__cxa_atexit`.
- 2026-12-12: the SAF importer is added: `RA2Activity` (an `SDLActivity` subclass) opens the
  system folder picker, copies the chosen tree into the app's staging folder, and
  `host_android.cpp` hands it to the engine's existing import (`import_game_files`), which copies
  the game's data files into `GameData`.
- 2026-12-12 (device, third run): the app starts, finds the game folder and `game.exe`, sizes the
  screen (2712x1220 → play 1336x600), loads the original data, and then hit the next trap:
  `_Unwind_Backtrace` (clang's runtime provides the `_Unwind_*` functions but the NDK stubs do not
  list them). Added to the fixed system names. The log file:
  `/data/data/io.github.ra2native.RA2/files/RA2Native/Logs/ra2-native.log`.
- 2026-12-12: **M1 (G3) reached.** CI run 48840683111 built and linked the whole engine for
  arm64-v8a with SDL3; the uploaded artifact is ELF 64-bit AArch64 (verified with llvm-readelf).
  The Android target is then changed to the Gradle app's shape (a shared library `libmain.so`
  whose entry is SDL_main, SDL3 shared), with the Gradle project under `android/`.
- Local verification loop (lightweight): the units are generated with `ra2_units.py` and single
  units are compiled with the NDK clang and the exact probe flags; around 70 units plus the SDK
  test TU, all port sources and the host sources have been checked this way.
- 2026-12-12: the Android target is the Gradle shape from SDL's documentation: on Android
  `ra2-native` is a shared library named `main` (`libmain.so`, entry `SDL_main`), SDL3 is shared,
  and the Gradle project in `android/` reads SDL's Java activity from the SDL source tree. CI has
  an `apk` job (assembleDebug, APK artifact) besides the native job; the native job builds
  `libmain.so` successfully.
- 2026-12-12 (the SIGBUS investigation; no speculative engine changes): the third run's log ended at
  the game.exe image load with `crash: signal 7 (SIGBUS)` and no fault pc, fault address or
  register; its three backtrace frames are the handler's own (frame 0 is `on_crash+0x68`, the
  instruction after the inlined `_Unwind_Backtrace` call, so the unwinder only saw the handler).
  The audit of that path, each point verified in the sources or the built artifacts, found:
  - the deferred initialisers' section boundaries `__start_ra2_init_array`/`__stop_ra2_init_array`
    were link-closure traps: `rb_host_glue`'s loop read the trap's machine code as function
    pointers and called them (`nm`: both symbols are `T` inside the trap code, not at
    `ra2_init_array`, which holds 270 relocated `_GLOBAL__sub_I_*` entries). The first word at
    `__start` is `0xf9000bf3a9be7bfd` (the trap's `stp`/`str` instructions), a not 4-byte-aligned
    address: an instruction fetch there is a PC alignment fault, which arm64 Linux delivers as
    SIGBUS (BUS_ADRALN). That is the observed SIGBUS;
  - the `ra2port::os` services had no Android implementation (`os_apple.cpp` is Apple-only), so
    `monotonic_ns`, `thread_id`, `file_times`, `volume`, `physical_memory` and `fault_registers`
    were closure traps;
  - the original-address aliases were applied only on Mach-O (`-alias_list`) and COFF
    (`-alternatename`); on ELF the aliased globals became zero holes;
  - the SAF picker's staging folder (`ImportSource`) is under the app's own files, which
    `import_game_files` rejected: the device log's `choose a folder outside the app's own files`.
  Fixes in that round: the fault handler writes the evidence first (si_code, si_addr, pc/sp/fp/lr,
  x0..x30, module-relative names from an address-space snapshot taken at install time, the
  faulting thread's frame chain from fp, then the handler's backtrace last); every startup
  milestone goes to the persistent log on Android and each deferred initialiser logs its index;
  `port/src/os_android.cpp` implements the os services for bionic; the linker's
  `__start_`/`__stop_` symbols are never trapped; the aliases are LLD `--defsym` options on ELF;
  the importer is transactional (`ImportSource` staged, validated, then swapped) and the
  GameData swap keeps the old files until the new ones are in place.
- 2026-12-12 (device runs with the evidence in place): the SAF import ran on the device (54
  files, 1.1 GB) and the deferred initialisers reached #90, `_GLOBAL__sub_I_globals.cpp`, where
  `SessionClass::SessionClass()` wrote `ManglerAddresses` - a link-closure trap in read-only
  `.text` (SEGV_ACCERR; the handler's register dump and fp chain named it). Root cause: the tools
  assumed the Mach-O/COFF symbol spelling (`sym[1:]`, `__Z...`), so on ELF every name lost its
  first character, catalog lookups failed and data symbols without storage became function
  traps. After the ELF-aware fix (96 .bss storages, 69 unsourced initialised, 66 globals loaded
  from game.exe) all 270 initialisers ran and the game reached the menus: it created its
  dialogs, drew surfaces, opened AAudio at 44100 Hz and answered touch. The next trap was
  `Hash_Window(HWND&)` (the window dictionaries), now implemented.
- 2026-12-12: reading the game files in place (the user's request): the folder picker's tree
  URI is mapped back to a real path; with All-files access (MANAGE_EXTERNAL_STORAGE on Android
  11+, READ_EXTERNAL_STORAGE below) the engine reads the folder directly - no copy, GameData
  untouched - and remembers it in `RA2Native/in_place`; otherwise the transactional import is
  used. Verified on the device: a picked folder under `/storage/emulated/0` was read in place
  (`app: game folder in place ...`), with no import.
- 2026-12-12: crash diagnostics export on the next launch (`RA2Application`, `Diagnostics`,
  `ReportProvider`): device identity, Android exit reasons, the system's traces for native
  crashes, and the native logs, zipped and shared on request (the device exported one).
- 2026-12-12: **the main menu runs on the device.** The remaining trap class was closed as a
  class, not one by one: the address-alias step had the same Mach-O underscore assumption as
  the other tools, so on ELF no duplicate name was ever bound. With ELF names kept,
  `ra2_aliases` bound 26 undefined functions to the function the rebuild defines at the same
  original address (verified pairs: `Audio_Update`=`Audio_Service`,
  `Pause_Game_Audio`=`Movie_Audio_Suspend`, `Resume_Game_Audio`=`Movie_Audio_Resume`,
  `MSEngine::Redraw`=`Restore_And_Advance`, `MSEngine::Broadcast`=`Restore_Anims`,
  `Get_Alternate_Drawer`=`Get_Button_Anim_Drawer`,
  `OwnerDraw::Get_Keyboard_Key_String`=`Hotkey_Text`, ...), and the final closure dropped from
  95 to 63 undefined symbols (27 resolved in the link). `Point_Copy` and the OwnerDraw mouse
  capture pair were implemented from their use. The device run then went through all 270
  initialisers, WinMain, the DirectDraw surfaces, AAudio at 44100 Hz, the menu dialogs and
  touch input with **no trap reached**, and the process stayed up. The remaining 63 are
  mostly online-play and late-game functions (WOL lobby, TechnoClass queries).

