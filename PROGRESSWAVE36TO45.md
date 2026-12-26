# Android Mod Compatibility & Engine Progress (Waves 36–45)

Rolling wave log continuing from [PROGRESSWAVE26TO35.md](PROGRESSWAVE26TO35.md) (baseline: `integration/upstream-0.1.10` tracking `fork/android-upstream-next`, public GPL-3.0 `RA2_PHOBOS=true, RA2_ARES=false` builds).

---

## Wave 36 (`B23`) — Clean Return from Engine to Mod Shell, Teardown Mutex `SIGABRT` Fix & Startup Movie Skip

- **Trigger:** Device diagnostics (`RA2 Android diagnostics 2026-12-26 17:50`, `Xiaomi 2412DPC0AG`, `B22` on `ra20xx_v1-0-8-rar-1`):
  1. Direct skirmish fast-path **worked** (`mod: direct skirmish fast-path map -> Maps/ModMap/absolute_zero.map`), full match played cleanly, and leaving the match logged `mod: shell session: game over -> back to the Mod Shell` -> `one-game: Yuri's Revenge ended (0): back to the launcher`.
  2. Immediately afterward, `yr/combined/one_game.cpp` called `finalize_linked(game)` **before** `host.stop_threads()`, destroying static `std::mutex`es while background threads were still active → `FORTIFY: pthread_mutex_lock called on a destroyed mutex` (`SIGABRT`), killing the entire Android process (including `ModShellActivity`).
  3. On Android, `one_game.cpp` also set `return_to_launcher = true`, attempting to launch the C++ SDL launcher instead of returning `0` from `SDL_main` so `RA2Activity` finishes and Android resumes `ModShellActivity`.
  4. `host.skip_intro` was `0` on the first run, so mods with startup movies still played the intro/skip screen before launching skirmish.
- **Changes (100% generic across all CnCNet/DTA mods, zero mod hardcoding, GPL-3.0 safe):**
  - **Mod Shell Round-Trip (`RA2Activity.java`, `ModShellActivity.java`, `yr/combined/one_game.cpp`):**
    - Passed `EXTRA_MOD_SHELL` (`RA2_NATIVE_MOD_SHELL=1`) from `ModShellActivity` to `RA2Activity`, and cleared one-shot `EXTRA_MENU_ACTION` after reading.
    - Set `host.skip_intro = 1` when `mod_shell_return` is true so Mod Shell launches skip startup intro movies completely.
    - When a Mod Shell engine session ends (`!host.swap && mod_shell_return`), `one_game.cpp` stops all threads first, skips `finalize_linked(game)` (preventing static destructor races; next start resets engine data via `start_linked`), destroys the SDL window, calls `SDL_Quit()`, and returns `0` so Android seamlessly resumes `ModShellActivity` right where the player left off.
  - **Teardown Order & Static Mutex Hardening (`yr/combined/one_game.cpp`, `port/src/user32.cpp`, `port/src/port_core.cpp`, `port/src/ole.cpp`, `port/src/wsock32.cpp`):**
    - Moved `host.stop_threads()` **before** `finalize_linked(game)` / `finalize_engine(e)` in both `return_to_launcher` and `host.swap` exit paths.
    - Converted `queue_lock`, `dir_cache_lock`, `game_clock_lock`, `com_lock`, and `ipx_lock` to immortal heap-allocated mutex accessors (matching `gdi_winmm_advapi.cpp` and `icons.cpp`).
- **Verification:**
  - `python tools/preflight.py --python`: `preflight: ok` (467 units emitted).
  - Android CI run `51930954740` (`57e53d0`): `arm64`, `combined`, `apk`, and `ModShellConfigTest` all green; published as top-of-page pre-release **`B23`** on `shietgrupe-cpu13/RA2ModernFiles` (`RA2Native-phobos-57e53d0b5415.apk`, `71,600,738` bytes, SHA-256 `f06b5970bcd63a083156348857f325c3224a8e913cca1eae81167e87653a03ff`).

---

## Wave 37 (`B24`) — Mod Theme Music & UI SFX, Full Mod-Themed Adaptive Options Screen, & Instant Launch Feedback

- **Context:** Diagnostics `18:12` were still captured from `B22` (prior to installing `B23`, same `18:09`→`18:12` session). User requested mod theme music from game menus, fully modified adaptive mod Options, and snappy launch feedback.
- **Changes (100% generic across all CnCNet/DTA mods, zero mod hardcoding, GPL-3.0 safe):**
  - **Theme Music, UI SFX & `optionsBg` (`ModShellConfig.java`, `tests/ModShellConfigTest.java`):**
    - Resolved `optionsBg` (`optionsbg.png` / `options.png`, falling back to `lobbyBg`), `menuMusic` (`MainMenuTheme.{ogg,mp3,wav,wma}`, `theme.*`, `music.*`), and UI SFX (`button.wav`, `checkbox.wav`, `return.wav`) generically from `Resources/<theme>/` then `Resources/`.
    - Added pure-Java `patchIniSection(File, Map<String, Map<String, String>>)` to safely update `[Sound]` / `[Options]` keys in `RA2MD.INI` without clobbering other sections or comments, with full unit tests in `ModShellConfigTest.java`.
  - **Audio Playback, Full Mod-Themed Adaptive Options Screen & Launch Overlay (`ModShellActivity.java`):**
    - Added safe `MediaPlayer` looping for `cfg.menuMusic` and `SoundPool` playback for button/checkbox/back WAV SFX (gracefully ignoring unsupported codecs like `.wma`), paused automatically on `onPause()` / launch and released in `onDestroy()`.
    - Built **View 3 (`showOptionsView`)** — a full responsive 2-column landscape Options screen using each mod's own `optionsbg.png` and palette:
      - *Audio & Display:* Mod Menu Music (live toggle), UI Click Sounds, In-Game Music/SFX/Voice volume (`[Sound]`), Scroll Speed, Detail Level, In-Game Tooltips (`[Options]`), Display Scaling, VSync, and HD Vehicles.
      - *Controls & Shell:* Control Profile (`Mobile` / `PC`), Mod Menu Mode (`CnCNet Shell` / `Classic Menu`), Camera Speed, Two-Finger Tap, Pinch Zoom, Edge Scrolling, Tap Again to Deploy, Double-Tap Type Select, Haptics, and Performance Stats.
      - Bottom bar with **BACK**, **CLASSIC OPTIONS** (YR built-in dialog), and **SAVE & APPLY** (writes `prefs()`, patches mod `RA2MD.INI`, updates launcher `settings`).
    - Added an instant dark `"Launching ..."` overlay in `launchEngine(...)` cleared on `onResume()`.
- **Verification:** Pending CI & `B24` publish.
