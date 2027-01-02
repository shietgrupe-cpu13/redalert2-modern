# RA2Modern handoff

Updated 2027-01-01 UTC. Checkout: `/tmp/ra2modern-mod-compat`, branch `codex/mod-compatibility`. Remote target: `shietgrupe-cpu13/redalert2-modern:android-upstream-next`.

## Goal and current device

Continue improving Phobos/Ares compatibility and Android FPS without changing gameplay cadence or dropping unit behavior. Stress target is 5,000 active units; do not promise smooth 60 FPS at that population. Connected device: Xiaomi `2412DPC0AG`, Mali-G720 MC7, GLES 3.2, 1220x2712, ADB serial `emulator-5554`. The user mentioned a Galaxy F22/Mali-G52; that is not the device currently connected. Benchmarks must use the modified shell route.

Ares is not available in these APKs. The private build workflow currently builds Phobos only.

## Current code and installed APK

Current engine HEAD: `88ccdddd965bff4d006d06f24457d92ead6ce961` (`perf: avoid double sqrt wrapper in A* scoring`), branch `codex/mod-compatibility`. B53 private Phobos run [53162113006](https://github.com/shietgrupe-cpu13/redalert2-modern/actions/runs/53162113006) succeeded. Its receipt SHA-256 is `f949392f93e980bed39467711d48854e6ec27852c5044d65772f6878e5002880`; versionCode 53 is installed, and the installed file matches the receipt. The APK and unstripped library both have build ID `5b3d22adad61ec1e49386b19a8bfbf75d7a6d24e`.

B50 adds runtime application of Phobos `[AttachEffectTypes] WeaponRange.Multiplier` and `WeaponRange.ExtraRange`. Its first benchmark hit a missing `YR_Ext_*` bridge and aborted on the first AI tick. B51 adds the explicit engine wrapper; preflight passed (272/272 linkage symbols). The B50 crash log is `/tmp/ra2-b50-bench-1/ra2-native.previous.log`, with `unrecovered yr_ext_techno_weapon_range(void*, int) reached` and SIGABRT in `Logic::AI object (APOC)`. B51's retry did not complete measurement; `/tmp/ra2-b51-bench-1/summary.json` is incomplete and the engine logged `host: background` / `pause on` as Zero Hour Reforged returned to the foreground. This is not a B51 engine crash or FPS result. Retry when RA2 can stay foreground through startup and measurement.

B52 moves the virtual `GetFireErrorWithoutRange`/`Can_Fire` call later in `CanAutoTargetObject`, after cheap target validity, cloak, playfield, mission, height, and MZone rejection. Candidates that pass those checks still use the same fire-error gate. This targets the hottest profiled AI scan; CI passed and four device runs completed, but the runs were too variable to establish a performance delta.

B53 changes A* node scoring to call `fastmath::sqrtf` directly. The old double overload converts its argument to float, calls `sqrtf`, and converts the same float result back to double; `Score` is float. The direct call preserves the score and removes the wrapper/conversions. It passed source preflight, fixup linkage checks, and Android CI; device FPS measurement is pending.

B45 was built by public Actions run `52952683510` from source `ed33f3f604e8e24bb4e457f880b837f632f1167b`. Its Android debug-signed native library uses CMake Release optimization (`-O3`). The matching private receipt verified the APK hash. B45 is a small but repeatable improvement so far; more sampling is needed before calling it material.

The `-O3` setting is in `android/app/build.gradle`. An LTO experiment using `CMAKE_INTERPROCEDURAL_OPTIMIZATION=ON` failed at link time because LLVM found conflicting `wchar_size` module flags across engine object groups. It was reverted in commit `9d2b71ba`. Do not force `-fshort-wchar` globally; that could change ABI compatibility.

## 5k benchmark results

Scenario is `Maps/Yuri's Revenge/RiseoftheEast/2p_acrossf.map`, 2,500 per side, fixed seed, modified shell route, 800x600, thermal status 0. On this map 18 loaded unit IDs cannot be placed; the harness repeats placeable types to reach 2,500 per side. It exercises 1,657 distinct placed types out of 1,675 loaded. Keep the skipped-type list in benchmark records.

| Build | Runs | Mean FPS | Mean low-1% | Notes |
|---|---:|---:|---:|---|
| B43 | 2 | 7.486 | 3.405 | APK SHA `83d95180...` |
| B44 / `c4f30f1` | 1 exact-source run | 7.554 | 3.215 | p95 173.720 ms; APK SHA `5c8c9fc2...` |
| B45 / `-O3` | 2 (60s) | 7.780 | 3.413 | 7.767 and 7.793 FPS; p95 172.175 and 169.142 ms |
| B45 / prior 40s control | 1 | 9.394 | 3.307 | p95 145.842 ms; see caveat below |
| B46 / coordinate reuse | 2 (40s) | 9.409 | 3.370 | 9.525 / 9.292 FPS; p95 138.026 / 140.646 ms; no material FPS change established |
| B47 / skip negative-range distance | 1 contaminated | — | — | The measurement logged a 67.5s worst frame and four steady windows; device focus later showed Zero Hour Reforged, though timing of the focus change is unclear. Do not compare or use it as a result. |
| B48 / hoist scan eligibility | not measured | — | — | No clean matched device run recorded. |
| B49 / cache house and ally relation | not measured | — | — | CI passed; no clean matched device run recorded. |
| B50 / WeaponRange support | failed before measurement | — | — | Missing engine-to-host wrapper, now fixed in B51. |
| B51 / WeaponRange bridge | not measured | — | — | APK installed; the device left RA2 during startup. Retry only with stable foreground. |
| B52 / defer Can_Fire scan | 4 (40s) | 7.928 | 2.852 | 7.85 / 6.60 / 8.68 / 8.58 FPS; p95 174.085 / 206.768 / 150.735 / 158.701 ms; all reached 2,500 units per side. Start battery temperatures were 42.4 / 41.9 / 40.6 / 37.9 C. These runs are too variable for an FPS claim. First run's harness receipt is marked incomplete only because the CLI requested 50,000 credits but the mod shell launched at 10,000; later runs requested 10,000 and completed population validation. All used the same settings hash. The latest exact private APK SHA is `90640845...`. |
| B53 / direct float A* heuristic | 1 (40s) | 10.149 | 3.643 | 5k roster complete at 37.9 C; p95 150.856 ms. APK SHA `f949392f...`; installed. Same-temp B52 run is 8.576 / 3.126 / 158.701 ms, but needs replicate. |

B45 averaged about +3.9% FPS versus the B43 controls and +3.0% versus the exact-source B44 run. B45 started at 39.6 C and 40.3 C; B44 started at 41.0 C. Keep the claim modest because this is a small sample and temperatures differ. Logic objects dominate: B45 spent about 35.9 seconds in `logic_objects` over 459 calls during the 60-second measurement; render spent 18.6 seconds.

B46 runs used a 10-second warmup and 40-second measurement on the same map, settings, device, 800x600 resolution, and modified shell route. Both reached 2,500 units per side, with 1,657 distinct placed types out of 1,675. Mean was 9.409 FPS, low-1% 3.370, p95 139.336 ms, and worst frame 441.621 ms. This is effectively unchanged versus the prior single B45 40-second control (9.394 / 3.307), within run-to-run variance; don't claim a meaningful FPS gain from coordinate reuse. B46 `logic_objects` took 22.251 seconds and software `render` 13.070 seconds on average. `upload` plus `present` took about 0.71 seconds, confirming the dominant costs are CPU object logic and software rendering. Thermal status stayed at 0. Full B46 receipts are `/tmp/ra2-b46-bench-1/summary.json` and `/tmp/ra2-b46-bench-2/summary.json`.

## PGO work in progress

Web research points to Clang Profile-Guided Optimization as the next compiler experiment: it uses a representative runtime profile for inlining and code layout. Android apps must explicitly call the profile write function because app termination does not run `atexit` handlers. Sources: [Android NDK PGO](https://developer.android.com/ndk/guides/pgo), [Simpleperf](https://developer.android.com/ndk/guides/simpleperf).

Commits `095aec0c` through `9b6f7534` add opt-in instrumentation and profile-use CMake modes. PGO generation is controlled by the `pgo_generate` input to `.github/workflows/android-phobos-private.yml`; generated builds get a `-pgo` APK suffix. `bench/device.py --pgo` passes a private app-files profile path, and `host.cpp` writes the profile after the benchmark finishes.

Instrumented APK: `/tmp/ra2-pgo-instrumented/RA2Native-phobos-9b6f75340759-pgo.apk`, SHA-256 `e6bb02f0f75b70c0d2f3a530bad51403438b03f0cd70fbd6b1da71f73e6071c4`, source `9b6f75340759ffa2c2165c7690fd81296977097c`, Actions run `52958759874`. It compiled, passed APK verification, and was delivered successfully. It is not installed now; normal B45 was restored.

The instrumented PGO APK repeatedly exited with SIGSEGV/status 139 before a valid profile was written. The cause is unresolved; no PGO profile exists. Normal B45 was restored. PGO is not the current FPS baseline.

For later PGO work:

1. Install the verified instrumented APK, run the same command with `--pgo`, and check for `pgo: profile_write=0` plus a new `ra2-pgo-*.profraw` under `/data/user/0/io.github.ra2native.RA2/files/`.
2. Pull that file with `adb exec-out run-as io.github.ra2native.RA2 cat files/<profile> > /tmp/ra2-pgo.profraw`.
3. Merge with `llvm-profdata` from NDK 27.2.12479018 (the local `llvm-profdata` is LLVM 21.1.8, while this NDK uses an older Clang; prefer the matching NDK tool or verify compatibility explicitly).
4. Extend the private workflow to accept the profile-use input, build a normal optimized APK, install it, and run at least two matched unprofiled 5k battles.
5. Keep PGO only if the mean gain survives repeated runs and low-1%/p95 do not regress. Do not use instrumented FPS as the production comparison.

## Renderer and profiling status

- Android `platform/sdl/host.cpp` requests SDL's `opengles2` renderer. The game paints its frame in software and presents it as one streaming texture; it is not a GPU scene of per-unit meshes. Current measured `upload` + `present` is about 1 second per minute, much less than object logic and software rendering.
- The current renderer is GLES2 path even though this connected device advertises GLES 3.2. Do not add Vulkan/instancing/shader settings as FPS fixes without a replacement renderer and matched measurements.
- CI run `53012493023` rebuilt the B45 source and uploaded `RA2Native-phobos-symbols-ed33f3f604e8e24bb4e457f880b837f632f1167b`. The unstripped library build ID matches the original B45 APK (`5544031101778312abbf1a740cac66ea67e4b73d`). Artifact is downloaded at `/tmp/ra2-profile-build/symbols/build/intermediates/cxx/Release/5s3r6f4l/obj/arm64-v8a/libmain.so`.
- `bench/device.py` compares new session marker values and slices the log at that marker because Android can deny log deletion and the engine may truncate it. Startup timeout is configurable with `--startup-timeout` (default 600 s). The valid profile at `/tmp/ra2-profile-build/ra2-5k-awake-report.txt` has 10,584 samples, zero lost, and was captured only after both 2,500-unit rosters were confirmed and battle had started. Its top self samples are voxel rendering 9.71%, `TechnoClass::Detach` 6.00%, regular A* 4.73%, auto-targeting 4.41%, and transparent SHP blitting 3.98%. Its call graph puts `LogicClass::AI()` at 60.41% children; hunt/target scans dominate the logic branch, with repeated `Can_Fire`, visibility, height, and map queries below `CanAutoTargetObject`. These are profile weights, not percentages of total frame time.

## Other relevant changes

- `vendor/ra2-decomp/src/techno.cpp`: auto-target checks now test for empty occupancy before the map-zone lookup and reuse `Combat_Damage()` once per occupied-cell check.
- `port/src/yr_ext_host.cpp` and `yr/glue/yr_ext_save.hpp`: O(1) extension techno-type lookup with deterministic save ordering.
- Earlier B41 fixes preserve Mental Omega forced skirmish game modes and explicit zero-AI selection; still needs a live Mental Omega lobby reproduction.
- `bench/device.py` accepts `--target all` or 1..5000 per side. Use the full shell-catalog map path above; the shorter engine-only path without `RiseoftheEast` is absent from the shell catalog.
- B46 caches candidate/self center coordinates within the profiled `CanAutoTargetObject` call. Matched device runs show no material overall gain, so the next FPS work should target hunt/target scans and software rasterization with finer profiles and A/B runs.
- B47 avoids all distance, `In_Air`, and square-root work in `CanAutoTargetObject` when `range < 0`; profiled `Greatest_Threat` full candidate scans pass `-1`, and neither the distance nor its calculations affect that call's result. The first device run was contaminated by a foreground switch and is not evidence of a speedup; repeat only after the user is done with the other app.
- B48 computes `Greatest_Threat`'s friendly-target eligibility once per scan rather than calling `Combat_Damage(-1)` and re-reading attacker flags for every allied candidate. This predicate is constant during the synchronous scan; candidate iteration and selection order are unchanged. The engine generator accepted all fixups and public CI passed, but device performance is not yet measured.
- B46 adds the Ares `General.EngineerAlwaysCaptureTech=no` tech-building threshold behavior. It does not implement Ares `EngineerDamage` or its menu checkbox; those limits are recorded in the generated feature matrix. No Ares source is present in the private repo; do not run the workflow that fetches `lastowl/ra2yr-ares` because it conflicts with the user's clean-room constraint.

## Next work

1. Investigate hunt auto-targeting cost without changing AI cadence. `CanAutoTargetObject` and `Can_Fire` account for much of `LogicClass::AI`; audit repeated map/height/visibility/weapon checks and mod callbacks before designing caches. Any cache needs explicit invalidation for movement, cloak, mind control, veterancy, weapon disable, bridge state, and house/alliance changes.
2. Investigate object detach cost and worst-frame causes separately. `TechnoClass::Detach` plus tracker removal is 8.66% combined self samples. `Detach_This_From_All` broadcasts object deletion through `ObjectPtrTracker` and `Logic`, whose contents include many live objects; quantify tracker counts, detach calls per deletion, and death bursts before changing lifetime behavior. A reverse-reference optimization must cover all tracked pointer fields and preserve save/load and mod hooks. Correlate long frames against unit death/weapon effects with per-frame diagnostics.
3. Investigate the 9.71% voxel raster cost and 3.98% transparent SHP blit cost in the software renderer. Do not assume GPU instancing, shader precompile, or Vulkan will help: the current game rasterizes software frames and the texture upload/present phases are small.
4. Use Android GPU Inspector system profiling on Mali to capture GPU busy/frequency and CPU scheduling before changing SDL/GLES. The profile is CPU-dominated, but AGI data can establish whether a separate GPU limit exists at another resolution/device.
5. Revisit PGO only after isolating the instrumented-startup SIGSEGV. Slow save loading remains unverified; capture a real load session with phase timing if pursuing it.
6. Run paired B53/B52 5k measurements from similar starting temperatures to measure the direct-float A* score change. Keep the map, scenario settings, and foreground state fixed.

B46 also has a third 40-second run at 38.5 C: 7.690 FPS, low-1% 2.693, p95 175.282 ms. The nearby B52 run at 37.9 C measured 8.576 / 3.126 / 158.701 ms, while the two cooler B46 controls measured 9.525 and 9.292 FPS. Comparing the B52 run with B46 run 1 gives -0.949 FPS and -0.290 low-1%; against the B46 mean it is -0.833 FPS. Device scheduling/thermal behavior or battle variability is large enough that these runs do not isolate the code delta. Do not revert B52 on this evidence.

`bench/device.py` now falls back to comparing the exact map path when an older receipt lacks `scenario_sha256`; direct comparison of the B52 cooler run with B46 run 1 returns the deltas above instead of raising `KeyError`.

B53 first device run (`/tmp/ra2-b53-bench-pair-1/summary.json`) and B52 cooler run (`/tmp/ra2-b52-bench-cool-1/summary.json`) both started at 37.9 C, used the same map/settings/seed and completed 2,500 units per side. B53 measured +18.3% FPS, +16.5% low-1%, and 4.9% lower p95 than that one B52 run. A second B52 control was interrupted before its scenario started when the phone foreground moved to Termux/Discord; it is not a game failure or measurement. Treat the promising first pair as provisional until replicated.

## B52 5k profile

One B52 run at 40.6 C captured 1,339 `cpu-cycles` samples (zero lost) over about 9 seconds near the end of the 5k fight. The unstripped library from public run `53117279145` has build ID `855b8464bfe156eeda474b9e1c8042075117b0a3`, matching the installed APK. Private run `53117281843` uploaded a different build ID, confirming the duplicate release-asset race. The private workflow now uses a `RA2Native-phobos-private-...apk` release asset name so it cannot overwrite the public lane's APK and manifest. Profile output is `/tmp/ra2-b52-profile-report.txt`; raw data is `/tmp/ra2-b52-battle.perf.data`.

Inclusive profile weights: `LogicClass::AI()` 60.08%, `GScreenClass::Render()` 33.46%, `TechnoClass::Greatest_Threat()` 17.83%, `TechnoClass::Draw_Voxel()` 16.96%, `FootClass::Basic_Path()` 16.50%, `AStarClass::Find_Path_Regular()` 14.95%, and `Detach_This_From_All()` 13.40%. Self weight includes voxel raster `Draw_Voxel_Regular_Normals_ZBuffer_Lighting()` 9.94%, `TechnoClass::Detach()` 4.83%, `AStarClass::Find_Path_Regular()` 3.95%, and `TechnoClass::CanAutoTargetObject()` 1.15%. `Can_Fire`/`UnitClass::Can_Fire` account for about 4.7% self combined in the report. This is directional, not a paired B46 profile; treat pathing, voxel rasterization, and deletion bursts as next investigation targets.

## B54 map follow-up (2027-01-02)

- The B53 Android map path uses one `ModShellConfig` snapshot for the native map catalog. The current Mental Omega files parse to 504 playable rows across 13 modes; all 536 `[MultiMaps]` entries have matching `.map` files, and Battlebase Hexis is row 353. `ModShellConfigTest` also covers Mental Omega-style maps in a MIX. The native catalog parser and shell now consume the same snapshot, so the reported shell/engine list divergence is addressed in code; a live Mental Omega lobby/game launch remains unverified.
- B37 diagnostics recorded an adjusted isometric tile index of 1092 against 970 entries before SIGSEGV. B54 adds a bounds/null check after tile-insertion offsets, uses `TILE_CLEAR` for invalid entries, and emits the diagnostic only once to avoid log spam on bad maps.
- B54 carries B38-B53 engine work forward. B53's direct float A* score path has one 5k run at 10.149 FPS average and 150.856 ms p95; replicate before claiming a reliable FPS gain. No new performance claim is attached to the map guard.
- `ModShellConfigTest`, the launcher catalog and diagnostics host tests, `tools/preflight.py --python`, and `tools/preflight.py --host` passed in this workspace. Android CI still needs to compile the B54 APK; the attached device is offline for a live map check.

## B55 LAN compatibility follow-up

- The old LAN “SYNC” fingerprint was CRC32 and truncated each rules file at 64 KiB and the selected map at 512 KiB. It could report equality when late-file content differed. B55 uses SHA-256 over the complete selected map, known rules/art/options files, referenced checkbox `CustomIniPath` files, and all `.mix` archives in the active mod directory; it includes missing-file markers and salts the digest with app version and engine build mode.
- Host launch now waits for every human peer's fingerprint and blocks a mismatch. This follows VERA20K's public multiplayer design principle of agreeing on build, rules, and effective map before the session starts; its wire protocol is independent and is not reused here.
- Full hashing runs on a background thread for host room creation and map changes. A pending hash leaves launch disabled until the map check completes.
- The standard Android workflow's private nightly APK delivery is now opt-in via `publish_private_apk`; ordinary pushes still build and upload the candidate artifact without silently updating the private nightly release.
- Java host regressions cover content beyond both former truncation limits, referenced option INIs, and MIX archive bytes. The Ares capability remains separate and is not advertised by the standard Phobos APK. The Ares manual feature matrix still has substantial unimplemented coverage; no broad Ares compatibility claim is made.
- GitHub Actions run `53259247037` passed arm64, combined, and APK jobs. The Phobos-only candidate artifact is `RA2Native-phobos-ad96957c421b.apk`, 191,048,758 bytes, SHA-256 `06dbb5b1487dd206077c13ade5d20ae29d1ce4a05ea65a7cc539bd052253e625`. Private nightly delivery was skipped.
- No live LAN pair, Ares gameplay, or 5k FPS result has been validated for B55. Keep the reported B53 FPS sample provisional.

## B56 APK size follow-up

- B55 was 191,048,758 bytes. Its combined `libmain.so` was 90,282,472 bytes; Gradle also packaged unused standalone `libyr-native.so` (81,448,024 bytes) and `libra2-native.so` (15,047,872 bytes). `RA2Activity.getLibraries()` loads SDL3 and the combined main library, and the combined host contains both game engines.
- B56 excludes the two standalone libraries at APK packaging and adds a CI check that `libmain.so` remains while both unused copies are absent. GitHub Actions run `53269051410` passed arm64, combined, and APK jobs. The Phobos-only candidate `RA2Native-phobos-e3a56b73bb30.apk` is 94,533,935 bytes, SHA-256 `3acab0d16d9b7bb42db0da7731ef78a4d00bb3cfb5ef2a89c5f547676c697da5`; measured reduction from B55 is 96,514,823 bytes (~50.5%). The APK contains `libSDL3.so`, `libc++_shared.so`, and `libmain.so`, with neither standalone engine library. Private nightly delivery was skipped. This is an APK size/install-storage improvement, not an FPS change.

## B57 LAN and touch follow-up

- Guest lobby content hashes are computed asynchronously. If the host changes maps while an older guest hash is still running, the old worker could previously finish last and overwrite the new fingerprint. The guest now sends a result only while its captured map key still matches the current lobby map. This prevents stale state and false mismatch blocks; the host's existing mismatch and incomplete-hash guards remain in place.
- The existing Android touch changes make the `Two-finger tap: Nothing` setting take effect immediately instead of waiting through the former second-finger recognition window. The native gesture test covers the fast-tap path and verifies a cameo/sidebar gesture does not become a battlefield pan.
- Mod-folder inspection confirms remaining Ares gaps, including non-self `SW.AITargeting` modes, `SW.AITargeting.Constraints` / `.Preference`, and `Cursor.Frame`. B57 does not claim complete Ares or all-mod compatibility. Encrypted Elaina archives also limit static inspection.
- The Phobos/Android Java regression tests and `tools/preflight.py --python` / `--host` pass. No live LAN pair, mod gameplay, or fresh device FPS trace has been run for B57. The standard APK remains Phobos-only; no APK build or release is recorded until the Android workflow produces and verifies the artifact.
