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
- **Verification:** Pending CI & `B23` publish.
