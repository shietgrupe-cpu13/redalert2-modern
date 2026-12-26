# Android Mod Compatibility & Engine Progress (Waves 26–35)

Rolling wave log continuing from [PROGRESS.md](PROGRESS.md) (baseline: `integration/upstream-0.1.10` tracking `fork/android-upstream-next`, public GPL-3.0 `RA2_PHOBOS=true, RA2_ARES=false` builds).

---

## Wave 26 (`fa309db`) — VXL/HVA loader hardening & `VoxelLibrary::Get_Layer_Info` NULL fix

- **Trigger:** Rise of the East skirmish loading crash (`RA2 Android diagnostics 2026-12-25 23:36`, Wave 25 `a498138`), `SIGSEGV` (`fault=0x0`) inside `VoxelLibrary::Get_Layer_Info(0, 0)` during `ObjectTypeClass::Fetch_Voxel_Image`.
- **Changes (`yr/fixups.json`):**
  - Zeroed `LayerCount`, `LayerInfoCount`, and `DataSize` in `VoxelLibrary::Clear`.
  - Validated VXL header reads, layer counts (`1..256`), `DataSize` (`<= 64 MB`), `InfoIndex`, and `StartOffset`/`EndOffset`/`DataOffset` bounds before pointer arithmetic.
  - Guarded `VoxelLibrary::Get_Layer` / `Get_Layer_Info`, `MotionLibrary::Scale` / `Clear` / `Get_Layer_Matrix`, `ObjectTypeClass::Fetch_Voxel_Image` / `Fetch_Aux_Voxel_Image`, `BuildingTypeClass::Fetch_Building_Voxel_Image`, and `TechnoTypeClass::Read_INI` (`VoxelCenterX/Y`) against failed/empty VXL/HVA loads.
- **Verification:** CI run `51810280423` (`arm64`, `combined`, `apk`) green; `RA2Native-phobos-fa309db35283.apk` uploaded to `RA2ModernFiles` `nightly`. Confirmed on device (`Xiaomi 2412DPC0AG`) that the `VoxelLibrary::Get_Layer_Info` crash was eliminated.

---

## Wave 27 — Clean-room Ares extended `WeaponCount` (>18), `TurretWeapon`, & Gattling `WeaponStages`

- **Trigger:** Two independent crashes symbolizing to the **exact same instruction** `RulesClass::Objects(CCINIClass&)+0x3c8` (`UnitTypes[index]->Read_INI(ini)` vtable call):
  - **Mental Omega 3.3.6** (`ra2-diagnostics-20261226-000226.7z`, `Xiaomi 23090RA98G`, Wave 25): `pc=libmain.so+0xcd0fcc`, `fault=0x198` (`vtable=0xa0` = `160`, a `FireFLH.X` value!).
  - **Rise of the East** (`Xiaomi 2412DPC0AG`, Wave 26 `fa309db`): `pc=libmain.so+0xcd122c`, `fault=0x1ac` (`vtable=0xb4` = `180`, a `FireFLH.X` value!).
- **Root cause:**
  - `TechnoTypeClass` has fixed-capacity arrays `Weapons[18]`, `EliteWeapons[18]`, and `TurretWeapon[18]` (`MAX_WEAPONS = 18`).
  - Mods using Ares's expanded multi-weapon/gunner/IFV support set `WeaponCount > 18` (e.g., Rise of the East units up to `WeaponCount=84`, `TurretCount=44`; Mental Omega units `WeaponCount > 18`).
  - Both loops in `TechnoTypeClass::Read_INI` (`Weapon%d`/`EliteWeapon%d` and ArtINI `Weapon%dFLH`/`BarrelLength`/`BarrelThickness`/`TurretLocked`) indexed `Weapons[index]` and `EliteWeapons[index]` up to `WeaponCount` without bounds checks, overflowing ~2 KB past the end of `UnitTypeClass` and overwriting the adjacent `UnitTypeClass` object's vtable pointer on the heap.
  - Additionally, `TechnoTypeClass::Set_Turret_Weapon(index, weapon)` wrote `TurretWeapon[-1]` whenever optional `*TurretWeapon` INI keys defaulted to `-1`, and `TechnoTypeClass::Read_INI` indexed `WeaponStage[6]`/`EliteStage[6]` without clamping `WeaponStages`.
- **Changes (100% generic, clean-room GPL-3.0, zero `TechnoTypeClass` layout change):**
  - Added [`yr/glue/yr_mod_weapons_helpers.hpp`](yr/glue/yr_mod_weapons_helpers.hpp) and [`yr/glue/yr_mod_weapons.cpp`](yr/glue/yr_mod_weapons.cpp): pure-C dynamic side-table keyed by `TechnoTypeClass const *` serving overflow weapon slots `18..511` (`Weapons`, `EliteWeapons`, `TurretWeapon`) while keeping inline slots `0..17` unchanged for zero overhead and save-layout preservation.
  - Added `yr/fixups.json` seams in `src/techtype.cpp` and `src/techno.cpp`:
    - Route `Weapon19+` / `EliteWeapon19+` rules and ArtINI FLH/barrel/TurretLocked reads to the overflow table; widen `key`/`elite` stack buffers; clear overflow weapons on `ClearAllWeapons=yes`; free side-table entries in `~TechnoTypeClass()`.
    - Route `GetWeapon`, `GetEliteWeapon`, `Set_Turret_Weapon`, and `Get_Turret_Weapon` through inline fast-paths (`0..17`) + overflow table (`18..511`), rejecting `weapon < 0` (`TurretWeapon[-1]` underflow) and returning a zeroed fallback struct for out-of-range reads.
    - Clamp Gattling `WeaponStages` to `0..6` and widen `Stage%d`/`EliteStage%d` stack buffers.
    - Update `TechnoClass::Set_Current_Weapon` to accept `0 .. max(18, WeaponCount)-1` instead of hardcoding `18`, and reject any negative index in `TechnoClass::Get_Class_Weapon_Data`.
  - Added host unit test [`tests/yr_mod_weapons_helpers_test.cpp`](tests/yr_mod_weapons_helpers_test.cpp) and registered it in `tools/preflight.py`.
- **Verification:**
  - `python tools/preflight.py --python`: `preflight: ok`.
  - `python yr/tools/check_fixups.py`: exit 0, all 8 new rows matched cleanly (`ok 1`).
  - Android CI run `51817771909` (`4a15275`): `arm64`, `combined`, and `apk` all green (including host & ASan/UBSan `yr_mod_weapons_helpers_test`); uploaded `RA2Native-phobos-4a15275c2cad.apk` to `RA2ModernFiles` `nightly`.
  - **On-device verified (`Xiaomi 2412DPC0AG`):** Rise of the East loaded `GRINDER.MAP` (`Maps/Yuri's Revenge/RiseoftheEast/grinder`), 444 client maps, 207 ArmorTypes, 29 ShieldTypes, 9 RadiationTypes, and ran live in-game at **71–84 FPS** with zero crashes.

---

## Wave 28 — Generic Mod Health/Integrity Checker & CnCNet Mod Menu Button Theming

- **Audit & Motivation:**
  - During Wave 26–27 device testing, a partially truncated copy of Rise of the East (`expandmd82.mix` 0 B, `expandmd80/81/91.mix` truncated, `INI/mpmaps.ini` 0 B) gave zero warning in the Android launcher, causing silent missing maps/assets.
  - Audited Rise of the East MIX archives (`expandmd80–98.mix`) and `Resources/RotE Theme/MainMenu.ini`: confirmed the 81 missing sound warnings are dead entries in the mod's own `soundmd.ini`, while all 3,432 real WAV samples load cleanly; also confirmed CnCNet themes ship self-labeled button PNGs (`skirmish.png`/`skirmish_c.png`, `campaignbutton.png`, `loadgame.png`, `playonline.png`, `localnetwork.png`, `extras.png`, `options.png`, `exitbutton.png`, `back.png`) + `ForeColor` accent RGB.
- **Changes (100% generic, zero mod hardcoding, GPL-3.0 safe):**
  - **Launcher Mod Health Audit (`ModsCatalog.java`, `LauncherActivity.java`, `tests/ModsCatalogTest.java`):**
    - Added `ModsCatalog.auditHealth` + `inspectMixFile` to detect: (1) 0-byte non-stub `.mix` archives (ignoring intentional 0-byte stub overrides like `movies01.mix`/`maps01.mix`/`multi.mix`), (2) truncated/corrupt unencrypted MIX headers (`expected > len + 1 MB && len < 95%`), (3) misplaced double-nested mod folders (including folders with `.nomedia` beside an inner subfolder), (4) 0-byte `.ini` files in `INI/`, (5) missing/empty `ClientDefinitions.ini` `MPMapsPath=`, and (6) missing base-game files listed in `ClientDefinitions.ini` `RequiredFiles=` (skipping Windows `.dll`s).
    - Surfaced non-blocking `CHECK FILES (N)` badges, detailed `modStatus` warnings, Play-button `runSummary` warnings, and `issues=` in `Diagnostics` `startupSummary` (no full paths leaked).
    - Extended `tests/ModsCatalogTest.java` with full coverage of all health-check cases.
  - **Generic CnCNet/DTA Main Menu Button Theming (`mod_menu_theme.hpp`, `mod_menu_theme.cpp`, `user32.cpp`, `host.cpp`, `tests/mod_menu_theme_test.cpp`):**
    - Parsed `[btnNewCampaign]`, `[btnLoadGame]`, `[btnSkirmish]`, `[btnCnCNet]`, `[btnLan]`, `[btnExtras]`, `[btnOptions]`, `[btnExit]`, `[btnBack]` from each mod's `MainMenu.ini` (plus `MainMenu/back.png` fallback and `ForeColor` accent RGB).
    - Distinguished self-labeled mod button PNGs (no `Text=` overlay and not generic blank `button.png` frames) from blank-frame themes so mods like Mental Omega keep crisp native labels while mods with custom button art (like Rise of the East) render their own idle/hover PNG buttons on a sleek dark-glass accented sidebar panel (hiding the stock Yuri red sidebar chrome while preserving every native hitbox and keeping `Single Player` / `Play Red Alert 2` cleanly readable).
    - Exposed `ra2port_menu_sidebar_buttons` in `port/src/user32.cpp` and extended `tests/mod_menu_theme_test.cpp`.
- **Verification:**
  - `python tools/preflight.py --python`: `preflight: ok`.
  - `python yr/tools/check_fixups.py`: exit 0.
  - Android CI run `51820961293` (`6af09c6`): `arm64`, `combined`, and `apk` all green (including Java `ModsCatalogTest` and C++ `mod_menu_theme_test`); uploaded `RA2Native-phobos-6af09c69f2f1.apk` to `RA2ModernFiles` `nightly`.

---

## Wave 29 — Skirmish/AI Crash Hardening, Ares `NOSTR:` & `StartInMultiplayer.Types`, Prereq Capacity 512, and Generic Lobby/Submenu UI Theming

- **Trigger & Audit (Wave 28 device testing on `Xiaomi 2412DPC0AG`, Rise of the East playing China `side=3`):**
  1. **Frame-1 crash (`Logic::AI houses`, `SIGSEGV`, `fault=0x116c`, `pc=libmain.so+0xb229d4`):** Symbolized via unstripped `libmain.so` (CI `51820961293`) to `HouseClass::Can_Make_Money()` calling `Get_First_Ownable(Rule->BaseUnit)->HeapID` with a `NULL` pointer. Also audited `HouseClass::Get_First_Ownable` / `FirstBuildableFromArray` (`1 << -1` UB when `ParentCountry` is unset, missing `RequiredHouses`/`ForbiddenHouses` checks in `Get_First_Ownable`) and all remaining unguarded dereferences across `house.cpp`, `scenario.cpp`, and `multiplayer.cpp`.
  2. **Cross-faction starting units:** Both `MultiplayerGameMode::GenerateStartingUnits` (`multiplayer.cpp`, Skirmish path) and `Create_Units` (`scenario.cpp`) checked only `Ownable & mask` and ignored Ares `[Country] StartInMultiplayer.Types=` plus `RequiredHouses`/`ForbiddenHouses`, causing subfactions (e.g. China) to spawn other countries' and dummy units.
  3. **`MISSING:'NOSTR:'` / `MISSING:''` strings:** RotE `rulesmd.ini` contains 516 `NOSTR:` entries (Ares literal-text prefix); without `NOSTR:` and empty-label handling, `StringTable::LoadString` formatted them as `MISSING:'NOSTR:...'` / `MISSING:''`.
  4. **`[GenericPrerequisites]` overflow:** `yr_mod_prereq.cpp` capped `kMaxGroups` at `70` (6 built-ins + 64 custom); mods with >64 custom groups (RotE has 69) silently dropped the trailing groups.
  5. **Submenu / Skirmish / remaining button theming:** Non-sidebar dialogs (Skirmish, Options, Load Game, Campaign) rendered over dimmed `mainmenubg.png` without using each mod's `gamelobbybg.png` / `optionsbg.png`, unmapped native buttons (`Single Player`, `Play Red Alert 2`) retained harsh stock Yuri crimson, and submenus lacked mod-accent framing and themed `Back` button art.
- **Changes (100% generic, zero mod hardcoding, GPL-3.0 safe):**
  - **Engine crash & faction-accuracy fixes (`yr/fixups.json`, `yr/glue/yr_mod_country.cpp`, `yr/glue/yr_mod_country_helpers.hpp`, `yr/glue/yr_mod_prereq.cpp`, `yr/glue/yr_ext_engine.cpp`):**
    - NULL-guarded `BaseUnit`, `HarvesterUnit`, `BuildWeapons`, `BuildRefinery`, `Shipyard`, and `ConcreteWalls` in `HouseClass::Can_Make_Money`, `AI_Raise_Money`, `Find_Build_Location`, `AI_Base_Construction`, `Create_Units`, and `MultiplayerGameMode::SpawnBaseUnits`.
    - Hardened `HouseClass::FirstBuildableFromArray` and `HouseClass::Get_First_Ownable` to avoid `1 << -1` UB, include both `ParentCountry` and self house bits, and enforce `RequiredHouses`/`ForbiddenHouses` on MCV/harvester selection.
    - Parsed Ares `[Country] StartInMultiplayer.Types=` (with `ParentCountry` inheritance) and implemented `Yr_Mod_Country_Populate_Start_Pool`, wired into both `MultiplayerGameMode::GenerateStartingUnits` (`src/multiplayer.cpp`) and `Create_Units` (`src/scenario.cpp`), with fallback `RequiredHouses`/`ForbiddenHouses` filtering, empty-infantry-pool guard, and zero-cost infinite-loop guard.
    - Added clean-room Ares `NOSTR:` prefix and active-mod empty-label (`""`) handling in `YR_Ext_Mod_String_LoadString` (`yr/glue/yr_ext_engine.cpp`).
    - Raised `yr_mod_prereq.cpp` limits (`kMaxGroups: 70 -> 512`, `kMaxMembers: 32 -> 64`, `kMaxAlts: 16 -> 32`).
  - **Generic Lobby / Skirmish / Submenu UI Theming (`port/include/ra2port/mod_menu_theme.hpp`, `port/src/mod_menu_theme.cpp`, `platform/sdl/host.cpp`):**
    - Added `candidate_lobby_bg_paths` and `ra2port_mod_lobby_bg_path()` resolving each mod's `gamelobbybg.png` / `skirmishbg.png` / `optionsbg.png` (with `Resources/*` discovery fallback).
    - Rendered mod lobby wallpaper behind Skirmish/Options/Load/Campaign dialogs, added a 2 px mod-`ForeColor` accent frame around the 800×600 dialog card (`draw_mod_submenu_chrome`), and skinned the right-column `Back` (`0x686`) button with each mod's `BTN_BACK` PNG when present.
    - Cohesively neutral-tinted and mod-accent-framed unmapped Main Menu buttons (`Single Player`, `Play Red Alert 2`) on custom-button sidebars, and added a 2 px `ForeColor` sidebar edge accent for blank-frame themes (e.g. Mental Omega).
  - **Tests (`tests/yr_mod_country_helpers_test.cpp`, `tests/mod_menu_theme_test.cpp`):**
    - Added unit tests for `split_csv_tokens` and `candidate_lobby_bg_paths`.
- **Verification:**
  - `python tools/preflight.py --python`: `preflight: ok`.
  - `python yr/tools/check_fixups.py`: exit 0 (all 13 new Wave 29 rows matched cleanly `ok 1`).
  - Android CI run `51877413978` (`b3d85af`): `arm64`, `combined`, and `apk` all green; published as top-of-page pre-release **`B16`** on `shietgrupe-cpu13/RA2ModernFiles` (`RA2Native-phobos-b3d85af41b56.apk`, SHA-256 `571f9bbc25acf3b820adc8afc9962db857cabfe839f1d85331b91ae4c43bd124`).
  - **On-device result (`Xiaomi 2412DPC0AG`, `RA2 Android diagnostics 2026-12-26 09:50`):** Wave 28 frame-1 `HouseClass::Can_Make_Money` crash is eliminated; Rise of the East ran ~3.5 min at **73–82 FPS** before crashing in `Logic::AI object (GGI)`.

---

## Wave 30 (`B17`) — Combat/Weapon NULL Hardening (`GGI` Crash) & Full Generic Mod Menu/Submenu Overhaul

- **Trigger:** `B16` device diagnostics (`2026-12-26 09:50`), `SIGSEGV` (`fault=0x0`, `x0=0x0`, `x1=0xffffffff`) in `Logic::AI object (GGI)`:
  - Symbolized via unstripped `B16` `libmain.so` (CI `51877413978`): `TechnoClass::CanAutoTargetObject+0x8c` (`pc=0xd76fc4`) -> `Greatest_Threat` -> `InfantryClass::Update_Deployed_Attack` -> `Do_MISSION_GUARD`.
  - Root cause: deployed infantry (`GGI`) returned `DeployFireWeapon = -1` from `What_Weapon_Should_I_Use`, `TechnoClass::Get_Class_Weapon_Data(-1)` returned `NULL`, and `CanAutoTargetObject` immediately dereferenced `->Weapon`.
- **Changes (100% generic, zero mod hardcoding, GPL-3.0 safe):**
  - **Combat / Weapon / Targeting Crash Hardening (`yr/fixups.json`):**
    - Updated `TechnoClass::Get_Class_Weapon_Data` to return a static zeroed fallback `WeaponDataStruct` for negative indices or NULL `GetWeapon()` returns (eliminates the `GGI` crash and protects all 40+ unguarded `Get_Class_Weapon_Data(...)->Weapon` sites across the engine).
    - Honored Ares/Phobos `DeployFireWeapon=-1` in `InfantryClass::What_Weapon_Should_I_Use` (falls back to `BASECLASS::What_Weapon_Should_I_Use(target)`) and `UnitClass::What_Weapon_Should_I_Use`.
    - Added NULL guards in `TechnoClass::CanAutoTargetObject` (`object == NULL`), `TechnoClass::What_Weapon_Should_I_Use` (`secondary->Bullet`), `UnitClass::Greatest_Threat` (`yr_cw`), `UnitClass::Can_Enter_Cell` (`Bullet`), `InfantryClass::Greatest_Threat` (`Weapon`/`WarheadPtr`), `InfantryClass::Firing_AI` (`wdata->Weapon`), `TechnoClass::TechnoClass` (`WarheadPtr` for MindControl/Parasite/Temporal), `TechnoClass::AI` (`WarheadPtr` for ElectricAssault), `BuildingClass::Take_Damage` (`Bullet`), and `AircraftClass::Mission_Attack` (`Weapon`).
  - **Full Generic Mod Menu & Submenu UI Overhaul (`port/include/ra2port/mod_menu_theme.hpp`, `port/src/mod_menu_theme.cpp`, `platform/sdl/host.cpp`, `tests/mod_menu_theme_test.cpp`):**
    - Parsed each mod's `[General]` palette from `GlobalThemeSettings.ini` (base) + `<theme>/DTACnCNetClient.ini` (override): `AltUIBackgroundColor`, `PanelBorderColor`, `WindowBorderColor`, `UILabelColor` (supporting both `R,G,B` and `R,G,B,A`, with `MainMenu.ini` `ForeColor` fallback).
    - Omitted unsupported Main Menu online/LAN controls (`0x684` Play Online, `0x578` Network/LAN) from the custom mod sidebar.
    - Overhauled all 800×600 submenu screens (`!so`: Skirmish, Options, Load Game, Campaign) to split left content (`0..632`) inside a mod-palette frame and replace the stock Yuri crimson metallic right action bar (`632..800`) with a sleek mod-palette dark-glass sidebar hosting themed PNG buttons (`Back`, `Options`, `Skirmish`, `Campaign`, `Load Game`) and cohesive neutral-tinted + mod-bordered native action buttons (`Start Game`, `Choose Map`, `Game Options`, `OK`, `Cancel`, etc.), falling back safely when no right-column buttons exist.
    - Framed in-play dialog boxes (`dialog_box_shown`) with the mod's `WindowBorderColor`.
    - Added unit tests in `tests/mod_menu_theme_test.cpp` for `parse_rgb_triplet`, `parse_theme_palette`, and `is_unsupported_main_menu_button`.
- **Verification:**
  - `python tools/preflight.py --python`: `preflight: ok` (467 units emitted, zero unmatched fixups).
  - `python yr/tools/check_fixups.py`: exit 0 (all new Wave 30 rows matched cleanly `ok 1`).
  - Android CI run `51881687584` (`342626b`): `arm64`, `combined`, and `apk` all green; published as top-of-page pre-release **`B17`** on `shietgrupe-cpu13/RA2ModernFiles` (`RA2Native-phobos-342626b9ce0c.apk`, `71,537,646` bytes, SHA-256 `bda264ee73bdc528dffa52776fce7c9a33a6be835cf8cf3c7ada0f3d04f5eb84`).
  - **On-device result (`Xiaomi 2412DPC0AG`, live ADB check):** Zero in-game crashes across Rise of the East and RA20XX; caught `pthread_mutex_lock called on a destroyed mutex` abort on exit back to launcher, and confirmed YR's baked-in 800×600 Skirmish dialog / blank-button themes needed a true CnCNet-style Mod Shell.

---

## Wave 31 (`B18`) — Full CnCNet-Style Mod Shell (Main Menu + 3-Pane Skirmish Lobby) & Exit Mutex Fix

- **Architecture (100% generic across all CnCNet/DTA mods, zero mod hardcoding, GPL-3.0 safe):**
  - **Exit-to-launcher `SIGABRT` fix (`port/src/gdi_winmm_advapi.cpp`, `port/src/icons.cpp`):** Converted `reg_lock` and `icon_lock` from static-duration `std::mutex` to immortal heap-allocated accessors (`new std::mutex`), preventing `pthread_mutex_lock called on a destroyed mutex` during teardown back to the launcher.
  - **Native direct skirmish spawner (`yr/glue/yr_mod_skirmish_spawn.cpp`, `yr/fixups.json`):** Added `Yr_Mod_Try_Direct_Skirmish()` hooked at the start of `Select_Game`'s menu loop in `src/init.cpp`. Reads `RA2_NATIVE_SKIRMISH_LAUNCH` (`mod_skirmish_launch.ini`) once per session, sets `Session.Type = GAME_SKIRMISH`, loads `HouseTypes`/`Sides`/scenarios, selects map & game mode, configures player + AI slots (`Difficulties`, `Countries`, `Colors`, `Starts`, `Allies`), credits, starting units, speed, and rules flags, and jumps straight into `Start_Scenario` — bypassing YR's 800×600 menus completely (matching PC CnCNet clients).
  - **Pure-Java CnCNet metadata parser (`ModShellConfig.java`, `tests/ModShellConfigTest.java`, `.github/workflows/android.yml`):** Parses `ClientDefinitions.ini`, `GlobalThemeSettings.ini` + `<theme>/DTACnCNetClient.ini` palette (`AltUIBackgroundColor`, `PanelBorderColor`, `WindowBorderColor`, `UILabelColor`), `MainMenu.ini` self-labeled PNG buttons & blank `button.png` frames, `GameOptions.ini` (`Sides`/`InternalSideIndices`, `MPColors`, dynamic `[SkirmishLobby]` checkboxes & `MapCode` dropdowns), and `MPMaps.ini` (`[GameModes]`, `[MultiMaps]` verified on disk + companion `.png` previews). Runs as a pure JVM host test in CI.
  - **Landscape CnCNet-Style Mod Shell (`ModShellActivity.java`, `RA2Activity.java`, `LauncherActivity.java`, `AndroidManifest.xml`):**
    - **Mod Main Menu:** Fullscreen mod `mainmenubg*.png`, mod logo, themed sidebar using each mod's own button PNGs or blank frames + `labelColor` text — showing **only supported actions** (Skirmish, Campaign, Load Game, Classic Menu, Exit; omitting Online/LAN/Discord/Map Editor).
    - **3-Pane Skirmish Lobby:** Mod `gamelobbybg.png`, Game Mode filter + searchable map list with Random Map button, 8 player/AI slots (Difficulty, Faction, Color with live swatch, Start, Team), companion map preview thumbnail, core skirmish rules + dynamic mod options from `GameOptions.ini`, and **Launch Game** handoff directly into `RA2Activity` via `EXTRA_SKIRMISH_LAUNCH` / `EXTRA_GAME_MODE` / `EXTRA_GAME_OPTIONS`.
- **Verification:**
  - `python tools/preflight.py --python`: `preflight: ok` (467 units emitted, zero unmatched fixups).
  - `python yr/tools/check_fixups.py`: exit 0 (`src/init.cpp` row `ok 1`).
  - Android CI run `51885590621` (`a46bad1`): `arm64`, `combined`, `apk`, and Java `ModShellConfigTest` all green; published as top-of-page pre-release **`B18`** on `shietgrupe-cpu13/RA2ModernFiles` (`RA2Native-phobos-a46bad129734.apk`, `71,594,914` bytes, SHA-256 `60c24906ae2f198c3587db2fa6bddf3f314232e757cb8feae52a2a18c7c4cce6`).

---

## Wave 32 (`B19`) — Mod Shell Faction Flag Icons (Selected + Dropdown) & Full Classic Menu Support

- **Changes (100% generic across all CnCNet/DTA mods, zero mod hardcoding, GPL-3.0 safe):**
  - **Faction Flag Icons in Mod Shell (`ModShellConfig.java`, `ModShellActivity.java`, `tests/ModShellConfigTest.java`):**
    - Resolved each side's `<side>icon.png` (and `<side without spaces>icon.png` fallback) plus `randomicon.png` case-insensitively from `Resources/<theme>/` then `Resources/`.
    - Decoded compact flag bitmaps (`<= 96 px`) on the background loader thread with full `onDestroy()` cleanup.
    - Upgraded every player/AI slot's Faction `Spinner` (`factionSpinner`) to show `[flag ImageView + faction TextView]` in **both** the selected slot view (`getView`) and the dropdown list (`getDropDownView`). Adjusted slot weights (`0.24 / 0.31 / 0.21 / 0.12 / 0.12`) for crisp fit.
    - Extended `ModShellConfigTest.java` to verify theme side icon, shared `Resources/` side icon, `randomicon.png`, and missing icon (`null`).
  - **Full Classic Menu Support & Direct Actions (`platform/sdl/host.cpp`, `yr/glue/yr_mod_skirmish_spawn.cpp`, `yr/fixups.json`, `RA2Activity.java`, `ModShellActivity.java`, `LauncherActivity.java`):**
    - Updated `draw_mod_menu_sidebar` so **all** mods (including blank-frame themes like RA20XX, Mental Omega, Red Resurrection) render the sleek dark-glass mod-palette sidebar panel with neutral-tinted + mod-bordered native buttons (omitting unsupported Online `0x684` and LAN `0x578`), instead of falling back to stock Yuri crimson metallic chrome.
    - Added `last_sidebar_only` hysteresis in `mod_menu_sidebar_only()` when a transitioning menu momentarily has 0 visible controls, eliminating the YR silver TV bezel flash during dialog transitions.
    - Added `Yr_Mod_Initial_Menu_Selection()` hooked in `Select_Game` (`src/init.cpp`) reading `RA2_NATIVE_MENU_ACTION` (`campaign` -> `8`, `load` -> `9`, `options` -> `5`, `skirmish` -> `11`) via `RA2Activity.EXTRA_MENU_ACTION`, so Mod Shell's **Campaign** and **Load Game** buttons jump straight to YR's Campaign / Load Game dialogs while **Classic Menu** opens the themed Classic Main Menu.
    - Added **Mod menu** selector (`CnCNet Shell` / `Classic Menu`, settings key `modmenu`) under Display in `LauncherActivity.java`.
- **Verification:**
  - `python tools/preflight.py --python`: `preflight: ok` (467 units emitted, zero unmatched fixups).
  - `python yr/tools/check_fixups.py`: exit 0 (`src/init.cpp` row `ok 1`).
  - Android CI run `51888453833` (`72dcbfe`): `arm64`, `combined`, `apk`, and Java `ModShellConfigTest` all green; published as top-of-page pre-release **`B19`** on `shietgrupe-cpu13/RA2ModernFiles` (`RA2Native-phobos-72dcbfe949e7.apk`, `71,596,854` bytes, SHA-256 `f6b9c72cb6168dec9ada37a84af8b7879b758d7b0790b28f08c0a01183e16a39`) and sideloaded to `192.168.1.52:46527` (`adb install -r`: Success).

---

## Wave 33 (`B20`) — Mod Shell Map Discovery (`GameModes`) & Clipped/Invisible Spinner Text Fixes

- **Trigger:** `B19` device screenshot on Rise of the East showed:
  1. `"No maps found"` with `"Mode: Standard"` because `INI/MPMaps.ini` has no `[GameModes]` section while maps declare `GameModes=Battle,Competitive,...`.
  2. Clipped or blank text inside `Spinner` controls (`PLAYER/AI`, `FACTION`, `COLOR`, `POS`, `TM`, `Credits`, `Start Units`, `Speed`) on Android/MIUI due to `android.R.layout.simple_spinner_item` internal padding + `width=0, weight=1f` inside `Spinner.getView()`.
- **Changes (100% generic across all CnCNet/DTA mods, zero mod hardcoding, GPL-3.0 safe):**
  - **Generic `GameModes` Discovery & Cached Map Resolution (`ModShellConfig.java`, `tests/ModShellConfigTest.java`):**
    - Added per-load directory cache (`findPathICaseCached`) to resolve hundreds of `.map`/`.yrm`/`.mpr` files and companion `.png` previews cleanly without repeated `listFiles()` scans.
    - Collected all unique non-Co-op game modes observed across parsed maps, filtered declared `[GameModes]` to modes that actually have maps, and prepended `"All Maps"` so the lobby immediately displays all maps and lets users filter by real mod modes (`Battle`, `Competitive`, `Standard`, etc.).
    - Extended `ModShellConfigTest.java` to verify both `[GameModes]`-present mods and no-`[GameModes]` mods (like Rise of the East).
  - **Direct Spinner Views & Color Swatches (`ModShellActivity.java`):**
    - Replaced `android.R.layout.simple_spinner_item` inflation with direct `TextView`/`LinearLayout` views and zero `Spinner` padding (`setPadding(0,0,0,0)`, `setIncludeFontPadding(false)`), eliminating MIUI/HyperOS vertical clipping and collapsed widths across all lobby controls.
    - Fixed `buildFactionItemView` text collapse by removing `width=0, weight=1f` inside `Spinner.getView()`.
    - Added `colorSpinner` showing `[color swatch + color name]` in **both** the selected slot view and the dropdown list.
    - Treated `"All Maps"` as matching all maps and cleared stale `selectedMap` when switching modes; tightened preview height (`96dp`) and raised slot/option spinner heights (`32dp` / `30dp`) for readability.
- **Verification:**
  - `python tools/preflight.py --python`: `preflight: ok` (467 units emitted).
  - Android CI run `51891110384` (`d993cd5`): `arm64`, `combined`, `apk`, and Java `ModShellConfigTest` all green; published as top-of-page pre-release **`B20`** on `shietgrupe-cpu13/RA2ModernFiles` (`RA2Native-phobos-d993cd5195ee.apk`, `71,596,854` bytes, SHA-256 `924bae4a028b5729f3154f23369d39d6281c953cf6f75f0c0048949b04bff07d`) and sideloaded to `192.168.1.52:46527` (`adb install -r`: Success).

---

## Wave 34 (`B21`) — Post-Match Return to Mod Shell, Yuri `Layout_Sidebar_Art` Crash Fix (`fault=0x2`), & Direct-Skirmish Double-Load Elimination

- **Triggers:**
  1. Leaving a match (after the score screen) or cancelling a submenu in a Mod Shell session dropped back into YR's Classic Menu instead of resuming the Mod Shell Skirmish Lobby / Main Menu.
  2. Two independent Drive diagnostics (`151053` on `Apo`, `135749` on vanilla YR) hit the **exact same** `SIGSEGV` (`fault=0x2`, `pc=libmain.so+0xdb6cf0`) right after `mod: Prep_For_Side side=2 -> SIDEC03MD.MIX`. Symbolized via `B20` unstripped `libmain.so` (CI `51891110384`) to `Layout_Sidebar_Art+0x6c` (`shape->Width`). Root cause: `Yr_Mod_Side_Sidebar_Mix_Index(2)` returned `3` (`SIDEC03MD.MIX`), which doesn't exist in stock YR; `Prep_For_Side` fell back to Allied `SIDEC01MD.MIX`, leaving every Yuri `y*` sidebar SHP `NULL`.
  3. Direct skirmish launch from Mod Shell still scanned all 444–708 client maps twice (`SessionClass::One_Time` + `Yr_Mod_Try_Direct_Skirmish`), redundantly re-parsed `HouseTypes`, played `INTRO` music, and ran the black screen fade before loading the match.
- **Changes (100% generic across all CnCNet/DTA mods, zero mod hardcoding, GPL-3.0 safe):**
  - **Post-Match Return to Mod Shell, Options Button & Lobby Persistence (`yr/glue/yr_mod_skirmish_spawn.cpp`, `yr/fixups.json`, `ModShellActivity.java`):**
    - Tracked `g_shell_session` and `g_select_game_entries`; on any later `Select_Game` entry after a match (score screen / abort / failed load) or any redirect back to Main Menu (`0x12`) / Single Player (`1`), return `7` (exit `Select_Game` cleanly without Exit-Game prompt) so Android resumes the Mod Shell screen the player came from.
    - Added a dedicated **OPTIONS** button on Mod Shell's Main Menu (`"options"` → `selection = 5`), separated from **Classic Menu**.
    - Added `SharedPreferences` persistence for mode, map, player name, all 8 slots, core rules, and dynamic mod options (`SaveSkirmishGameOptions`), plus `onSaveInstanceState` restoration of `showingLobby`.
  - **Yuri `side=2` `Layout_Sidebar_Art` Crash Fix (`yr/glue/yr_mod_sides.cpp`, `yr/fixups.json`):**
    - Fixed `Yr_Mod_Side_Sidebar_Mix_Index(2)` to return `2` (`SIDEC02MD.MIX`, matching stock YR's Yuri sidebar art).
    - Updated `Prep_For_Side` fallback to pick `SIDEC02(MD).MIX` when `Yr_Mod_Side_Yuri_File_Names(yr_orig_side)` is set, else `SIDEC01(MD).MIX`.
    - Added defensive NULL guards on all 12 sidebar `SHPStruct *` pointers at the top of `Layout_Sidebar_Art`.
  - **Direct-Skirmish Double-Load Elimination (`yr/glue/yr_mod_skirmish_spawn.cpp`, `yr/fixups.json`):**
    - Skipped `Read_Scenario_Descriptions()` in `SessionClass::One_Time` when `RA2_NATIVE_SKIRMISH_LAUNCH` is set.
    - Fast-pathed `Yr_Mod_Try_Direct_Skirmish()` to check `CCFileClass(map_name).Is_Available()` (with `/` ↔ `\` fallback) and jump straight into `Start_Scenario` without scanning all client maps or re-parsing already-loaded `HouseTypes`.
    - Suppressed `INTRO` music and the pre-match black fade (`Yr_Mod_Is_Shell_Session()`) for instant Mod Shell → match loading transitions.
- **Verification:**
  - `python tools/preflight.py --python`: `preflight: ok` (467 units emitted).
  - `python yr/tools/check_fixups.py`: exit 0 (all new Wave 34 rows `ok 1`).
  - Android CI run `51926638363` (`866bde8`): `arm64`, `combined`, `apk`, and `ModShellConfigTest` all green; published as top-of-page pre-release **`B21`** on `shietgrupe-cpu13/RA2ModernFiles` (`RA2Native-phobos-866bde807ab2.apk`, `71,598,882` bytes, SHA-256 `b6613eb59b2e2fd90e43e96da0d8228194c2685152cb34563238c833ffcaf9f5`). Wireless ADB `192.168.1.52:46527` timed out (port likely rotated/offline).

---

## Wave 35 (`B22`) — Fix Direct-Skirmish `Start_Scenario` NULL Crash (`fault=0x1a0`) & Crash-Restart Loop

- **Trigger:** Device diagnostics (`RA2 Android diagnostics 2026-12-26 17:26`, `Xiaomi 2412DPC0AG`, `B21` on `ra20xx_v1-0-8-rar-1`): `SIGSEGV` (`fault=0x1a0`, `x0=0x0`, `pc=libmain.so+0xd0dafc`) immediately after `Start_Scenario` inside `ra2-native.previous.log`, causing Android to crash-loop `RA2Activity`.
- **Root cause:**
  - Wave 34's `direct_map_ok` fast-path skipped `Session.Read_Scenario_Descriptions()` (leaving `Session.Scenarios.Count() == 0`) while setting `Session.Options.ScenarioIndex = 0`.
  - `Start_Scenario` (`src/scenario.cpp:373`) checked `if (Session.Options.ScenarioIndex != -1)`, fetched `Session.Scenarios[0]` (`NULL`), and dereferenced `multi->Is_On_CD(...)` (`fault=0x1a0`).
  - Because `mod_skirmish_launch.ini` stayed on disk and `RA2Activity`'s `Intent` retained `EXTRA_SKIRMISH_LAUNCH`, Android's crash-recovery auto-restart repeatedly replayed the crashing launch.
- **Changes (100% generic, GPL-3.0 safe):**
  - `yr/glue/yr_mod_skirmish_spawn.cpp`: set `scen_idx = -1; Session.Options.ScenarioIndex = -1; Session.Skirmish.ScenIndex = -1;` on the `direct_map_ok` fast-path, and `remove(path);` immediately after reading & closing `mod_skirmish_launch.ini`.
  - `yr/fixups.json` (`src/scenario.cpp`): guarded `Start_Scenario`'s `Session.Scenarios[Session.Options.ScenarioIndex]` lookup with bounds + non-NULL check.
  - `android/app/src/main/java/io/github/ra2native/RA2/RA2Activity.java`: verified `new File(skirmishPath).isFile()` before exporting `RA2_NATIVE_SKIRMISH_LAUNCH` and cleared `EXTRA_SKIRMISH_LAUNCH` from the `Intent` after applying it so a recreation/auto-restart never replays a stale skirmish launch.
- **Verification:**
  - `python tools/preflight.py --python`: `preflight: ok` (467 units emitted).
  - `python yr/tools/check_fixups.py`: exit 0 (`src/scenario.cpp` row `ok 1`).
  - Android CI run `51928299773` (`2794cff`): `arm64`, `combined`, `apk`, and `ModShellConfigTest` all green; published as top-of-page pre-release **`B22`** on `shietgrupe-cpu13/RA2ModernFiles` (`RA2Native-phobos-2794cffa480a.apk`, `71,598,914` bytes, SHA-256 `6c2d5a6b7074406c34b1abb43f482213a54cf87fa0698a2d026ef0c6f47d3d76`).

