# Android RA2/YR launcher, touch, command rail and performance plan — revision 1

Audit date: 2026-12-15 (Asia/Manila)  
Branch: `android-port`  
Audited HEAD: `5b0490b531b86ddaa67154cddaa953054516d815`  
Scope: launcher orientation and control profiles, touch gesture timing, pinch/camera correctness, customizable mobile command rail, live performance metrics, and post-fix device benchmarks.  
Status: source audit and implementation plan only. No game source, launcher source, or workflow was changed by this revision.

## 0. Revision and execution contract

- This is PLAN1.md, revision 1. Keep PLAN.md (revision 0) unchanged as the earlier audit snapshot. Future owner-approved revisions are PLAN2.md, PLAN3.md, and so on. The highest numbered plan is authoritative for new work, but it must carry forward unresolved earlier gates.
- PLAN.md's G0–G5 and A01–A20 remain in force. This revision adds the Android UX/input/performance work below; it does not waive combined-link, lifecycle, data-isolation, packaging, or gameplay gates from PLAN.md. Reconcile each earlier finding against current HEAD and PROGRESS.md before touching its code. Do not mark a previous gate passed based only on this audit.
- Before implementation, reread this entire plan, PLAN.md, current HEAD, PROGRESS.md, docs/ANDROID-PORT.md, and repository instructions. The progress file's top-level update date is older than some appended entries, and its touch-model description does not match the latest commit; treat source at the pinned HEAD as authoritative.
- Preserve the working RA2 baseline, current RA2/YR combined architecture, game data, saves, mods, and user settings. No destructive reset/clean, no replacing existing user data, and no game assets or private device data in commits or public CI artifacts.
- Make small, separately reviewable changes. Do not bundle launcher redesign, gesture state changes, camera math, rail rendering, and performance instrumentation into one opaque patch.
- Use CI for host regression tests and Android builds. A host test or successful APK build is not an Android device test. Do not claim a device gate passed without a real install/run receipt.
- Use one event-driven watcher per dispatched workflow run. Verify the exact commit SHA, terminal result, required jobs, and artifacts. Do not poll repeatedly or treat a skipped test as passed.
- If a new implementation exposes a genuine architecture or input-semantics choice not settled here, stop and ask rather than silently changing the game's behavior.

## 1. Audit basis and current evidence

### Repository and latest branch state

- Repository: https://github.com/shietgrupe-cpu13/redalert2-modern
- Active branch inspected: `android-port`
- Latest inspected commit: `5b0490b531b86ddaa67154cddaa953054516d815`.
- That commit changes the launcher to a multi-section RA2Modern-style layout and changes the touch model to one-finger pan plus hold-then-drag selection. Its commit description reports a Java compile with javac against android-35's android.jar. The GitHub workflow-run lookup for this exact commit returned no runs. Do not treat that Java compile as a full Gradle/APK build or device validation.
- .github/workflows/android.yml runs host touch/control tests and Android native/APK/combined build jobs. It does not currently run tests/zoom_input.py, yr/tests/yr_map_zoom.py, an Android instrumentation suite, or a connected-device gesture/benchmark suite.
- PROGRESS.md records Android device work through 2026-12-15, including RA2 operation and YR menu/tap checks. It also records the existing three-finger performance overlay. It does not establish that the latest launcher layout, latest touch model, pinch anchoring, rail, or live performance breakdown has been validated on-device.

### Current source findings

| ID | Priority | Finding | Evidence and consequence |
|---|---|---|---|
| UX-01 | P1 | Launcher is landscape, not portrait. | android/app/src/main/AndroidManifest.xml declares LauncherActivity as sensorLandscape. RA2Activity is also sensorLandscape. Change the launcher only; retain landscape for the game. |
| UX-02 | P1 | Launcher exposes too many controls for the requested first screen. | LauncherActivity currently shows game cards, a profile panel, Play and Reset, Controls/Display/System tabs, several tuning controls, and a session summary. The requested main flow is simply game choice, Mobile/PC controls, essential game-data status, and Play. |
| UX-03 | P1 | Mobile is not the displayed/default profile. | LauncherActivity.DEFAULTS stores controls=hybrid; its choice list exposes classic, modern, mobile, and hybrid. platform/sdl/enhancements.cpp independently defaults Android to hybrid. The launcher and native fallback must agree on a single Mobile default. |
| UX-04 | P1 | Input modality and cursor visibility are not controlled by the selected profile. | platform/sdl/host.cpp initializes touch_ui from SDL_HasScreenKeyboardSupport(), with only RA2_NATIVE_TOUCH_UI as an override. ra2_host_touch() also ORs in SDL_HasScreenKeyboardSupport(). set_relative_cursor() hides the SDL cursor whenever touch_ui is true. The control-scheme value affects game click rules, not this host-level modality decision. A PC choice therefore cannot reliably enable the normal pointer path. |
| UX-05 | P1 | The game-cursor hide hook needs a real implementation check. | host.cpp has a weak ra2_native_hide_game_cursor() fallback that does nothing. The current tracked tree contains no file named native_touch_cursor.cpp despite the nearby comment referring to one. Verify the actual linked symbol; do not assume SDL_HideCursor hides a cursor drawn by the game itself. |
| IN-01 | P1 | Selection-box activation waits too long because a configured 250 ms threshold is ignored. | platform/sdl/touch.hpp declares selection_hold_ms=250. host.cpp update_touch_config() computes a separate selection_hold_ms (normally 250 ms), but platform/sdl/touch.cpp never reads cfg.selection_hold_ms. tick_state() only waits for cfg.hold_ms, currently 450 ms. The latest touch implementation therefore waits for the 450 ms long-press before a drag can become a band box. |
| IN-02 | P1 | The separate 40 ms pointer synchronization wait adds another input delay. | host.cpp kPointerSeenMs is 40 ms. It exists for a real reason: the game's mouse thread updates the pointer about every 16 ms, and a press before that thread sees the new position can become a wrong click/selection/scroll. Measure it separately; do not delete it blindly. |
| IN-03 | P1 | Current touch model is one-finger pan, hold-then-drag box, hold-release right click. | The latest commit explicitly changed early one-finger drag to Panning and selection to Held then BandDrag. The host tests were changed to assert that model. This is compatible with the intended mobile convention if selection is armed at 250 ms, not 450 ms. |
| ZOOM-01 | P0 | RA2 and YR coalesce zoom factors but keep only the last anchor. | ra2/glue/zoom_native.inc and yr/glue/yr_map_zoom.cpp both multiply pending_factor for every event while overwriting pending_ax/pending_ay with the newest midpoint. If several pinch events arrive before the next game frame and the midpoint moves, the accumulated scale is applied around only the final anchor. That is not equivalent to applying each incremental zoom about its own midpoint and can cause anchor drift/jumps. |
| ZOOM-02 | P1 | Pinch and two-finger pan are not fully separated once a pinch starts. | platform/sdl/touch.cpp can fall through to centroid panning on the event that first crosses the pinch threshold. After pinching is active, an event with unchanged span but a moved centroid can also fall through to pan. The recognizer needs an explicit gesture mode and hysteresis so one gesture does not unexpectedly switch between zoom and pan. |
| ZOOM-03 | P1 | Existing map-anchor conversion is a good starting point, but needs full device proof. | host.cpp map_anchor() uses the tactical region and zoom_full when zoomed, otherwise the window-to-game mapping and the tactical rectangle. It rejects points outside the map region. The map/sidebar and command-bar layout is designed to keep the sidebar fixed and zoom only the tactical area. The new rail must also be excluded from the map input region and zoom transform. |
| ZOOM-04 | P1 | RA2 pinch tests are incomplete; YR pinch is not covered. | tests/zoom_input.py includes scripted RA2 pinch movement and checks zoom/no click/no pan, map mapping, sidebar placement and menus. It does not assert world-space midpoint invariance over successive moving-anchor samples or finger add/remove transitions. yr/tests/yr_map_zoom.py tests scripted zoom/map layout but does not run a touch pinch. |
| HUD-01 | P1 | Current mobile HUD is a fixed column, not a configurable rail. | host.cpp defines eight fixed controls (FIRE, MOVE, ADD, A-MOVE, DEPLOY, GUARD, KEYS, ESC), each 44 points with a 6-point gap, placed in a fixed left column. There is no scrollable command list, draggable rail, persisted ordering/visibility, tile zoom, or launcher editor. |
| PERF-01 | P1 | A three-finger live-statistics overlay already exists; do not duplicate it. | host.cpp counts a quick three-finger tap and toggles stats_shown. draw_stats currently shows FPS, time between present calls, window size, and RSS. |
| PERF-02 | P1 | Current live statistics are too limited for the requested diagnosis. | stats_frame() uses SDL_GetTicks() and counts present_now() calls. It does not measure logic ticks/s or input/update/render/present phase costs, and it has no frame-time percentiles or 1% low. redraw() also calls present_now(), so synthetic redraws/screenshots must not inflate gameplay FPS. |
| PERF-03 | P1 | Current RSS calculation assumes 4 KB pages. | draw_stats() multiplies /proc/self/statm resident pages by 4 KB. Use sysconf(_SC_PAGESIZE) so memory is correct on 4 KB and 16 KB Android page-size devices. |
| TEST-01 | P1 | Host gesture tests do not prove Android event timing or camera anchoring. | tests/touch_gestures_test.cpp tests the recognizer in isolation. It does not exercise the 40 ms mouse-thread queue, Android device timestamps, the host window-to-map transform, or real device input. |
| TEST-02 | P1 | Latest launcher and mobile/PC cursor behavior lack device validation. | The latest commit reports javac only and has no workflow run attached. The manifest, launcher persistence, SDL cursor, game cursor, external mouse and keyboard behavior need real-device checks. |

### Reference research

1. IronHarborMobile's command-rail implementation is the visual/interaction reference: android/app/src/main/java/org/vera20k/ShortcutRailLayout.kt, TouchHudOverlay.kt, and TouchHudSettings.kt. Use the owner's latest fixed-width rail direction: approximately 78 dp, about ten normal-zoom shortcuts visible, no physical resize handle, tile-only zoom, scroll, whole-rail drag, collapse, ordering/visibility, color and opacity controls. Do not copy an older physical panel-resize behavior.
2. IronHarborMobile's TouchHud.kt uses a 250 ms long press to start dragging the dock grip. That is a responsiveness reference for a rail grip, not a battlefield selection-box implementation.
3. The more direct selection timing reference is RA2AndroidPort-private's engine/touch_gestures.hpp and engine/touch_gestures.cpp: long_press_ms=450, selection_hold_ms=250, and one-finger pan before the selection hold. Its documented rule is a 250 ms hold followed by drag for a band box, while a stationary hold released at the longer 450 ms threshold is a right click. RA2Modern already has the 250 ms field and host-side calculation; it is not consumed by touch.cpp.
4. RA2AndroidPort-private's engine/app_perf.inc is the functional performance reference. It uses a high-resolution performance counter, a real logic-tick counter, input/update/render/present timing, a worst frame, p50/p95/p99 frame time, p99-derived 1% low, and periodic log lines. Port the measurement design, not the unrelated scene engine.
5. Android MotionEvent exposes event timestamps in the uptime clock domain, including getEventTimeNanos() on API 34+. Keep timestamp domains consistent when measuring input-to-action latency: https://developer.android.com/reference/android/view/MotionEvent#getEventTimeNanos()
6. Android FrameMetrics exposes rendering milestones such as input handling, draw, GPU, swap-buffers and total duration: https://developer.android.com/reference/android/view/FrameMetrics
7. Perfetto FrameTimeline can help distinguish app deadlines, GPU/post time, SurfaceFlinger and display presentation jank on Android 12+: https://perfetto.dev/docs/data-sources/frametimeline. Its current documentation notes SurfaceView limitations, so treat it as a corroborating system trace, not the only SDL-native measurement source.

## 2. Product behavior and UI design

### Launcher: portrait and intentionally minimal

- Set LauncherActivity to portrait in AndroidManifest.xml. Keep RA2Activity sensorLandscape; the launcher is portrait, the RTS game remains landscape.
- Keep the RA2 and Yuri's Revenge game selector.
- Show exactly two user-facing control profiles: Mobile and PC. Mobile is selected on a fresh install.
- Keep only essential game-data readiness/choose-folder status and the Play action on the main screen.
- Remove the main-screen Display/System tabs, session summary, Reset button, and low-level tuning rows from the primary flow. Do not delete their underlying settings or data; move genuinely needed options to a secondary settings page or leave them in the in-game options.
- When Mobile is selected, show one concise Customize command rail action. It opens a dedicated rail editor; it does not clutter the main launcher.
- When PC is selected, hide/disable mobile rail customization and show a short note that mouse/keyboard input is intended.
- Design for phone portrait widths first: compact brand header, clear RA2/YR selection, two-option segmented control, compact game-data status, one primary Play button. Use a scrollable content area only when required by short screens; keep the primary action easy to reach.
- Retain the existing dark-green RA2Modern palette, distinct Yuri accent, flat surfaces, readable contrast, labelled controls and no unnecessary decoration.
- Preserve the existing shared settings file and storage/data path. Launcher selection must be the same setting the native host reads before the game starts; do not maintain separate launcher-only and engine-only values.

### Mobile and PC profile contract

- Mobile: default on a fresh install; enables direct-touch gesture handling and the mobile command rail; hides both the SDL pointer and the game's own cursor.
- PC: enables standard mouse/keyboard input and a visible cursor; disables the mobile touch rail/gesture overlay. Verify the real game cursor as well as SDL's cursor.
- Keep only Mobile/PC visible in the launcher. Map those profiles deliberately onto the existing engine rules rather than adding a second competing settings system. The strict Mobile mode is the intended mobile default; PC should use the original desktop mouse/keyboard rules unless a later owner decision explicitly selects the existing Modern left-select/right-order rules.
- Preserve existing saved values during migration. Existing classic/modern values must still behave as PC profiles; existing mobile/hybrid values must still behave as Mobile profiles. Do not silently overwrite a user's saved choice on upgrade.
- Make host modality explicit on Android. SDL_HasScreenKeyboardSupport() is a capability signal, not the user's selected control profile. It must not override an explicit PC choice. Preserve iOS behavior behind platform-specific logic.
- Ensure a PC profile still receives real mouse and keyboard events from supported Android peripherals. If no mouse is connected, display a clear non-blocking hint rather than silently pretending the mobile gesture controls are active.

## 3. Touch gesture and timing work package

### Required gesture contract

Keep the current mobile convention: one-finger drag pans the map; a long-press followed by drag creates a selection box; two-finger drag pans; two-finger pinch zooms; taps remain taps; sidebar and menu gestures keep their own behavior.

Use two separate timing thresholds:

| Gesture | Target behavior |
|---|---|
| One-finger movement beyond touch slop before selection is armed | Pan the map |
| Finger held still for 250 ms, then dragged | Start a band-box selection from the original down point |
| Stationary finger released before 450 ms | Normal tap; no accidental right click |
| Stationary hold reaches 450 ms and is released without dragging | Right click |
| Sidebar swipe | Scroll the sidebar; never pan/zoom the battlefield |
| Menu/dialog swipe or tap | Preserve menu-specific scrolling/click behavior and dialog-generation guard |

- Wire cfg.selection_hold_ms in touch.cpp. Do not use cfg.hold_ms for both selection arming and right-click maturity.
- Keep the 250 ms selection threshold as the initial target, matching the existing header/host calculation and the reference behavior. Validate on the actual phone; do not tune it from desktop mouse timing alone.
- Keep the 450 ms long-press/right-click threshold separate. A 250–449 ms stationary release must not become a right click.
- Keep touch slop expressed in a device-independent way or converted correctly into the recognizer's game-pixel coordinate space. Test portrait/landscape densities and render scale.
- Measure kPointerSeenMs=40 separately. Preserve the mouse-thread ordering guarantee until a test proves an event-driven acknowledgement or smaller delay is safe. If improved, retain ordered press/move/release delivery and prove the original wrong-position regression cannot return.
- Use Android event timestamps and a monotonic clock consistently. Do not subtract uptime-based MotionEvent timestamps directly from an unrelated clock without an explicit conversion.
- Test 249/250/251 ms and 449/450/451 ms boundaries, movement just below/above slop, tap at the down/lift positions, cancellation, finger loss, menu transition, sidebar drag, command-bar team hold, and second-finger takeover.
- Keep the existing three-finger performance-toggle gesture independent of the one/two-finger state machine. Align the recognition window with the reference's 500 ms only after checking device false positives; preserve the low-movement requirement and handle ACTION_CANCEL/lost fingers without a stuck count.

### Gesture acceptance

- A normal one-finger swipe pans without selecting units.
- A 250 ms stationary hold followed by drag starts a band box promptly from the original down point.
- A 250–449 ms stationary release is a tap; a 450 ms stationary release is a right click.
- No wrong-position click, unintended deselection, stuck button, false menu click-through, or command modifier left held after cancellation.
- RA2 and YR produce the same intended gesture semantics.

## 4. Pinch zoom and camera correctness work package

### Source-level issues to resolve

1. Replace factor-only coalescing with an anchor-preserving composition. The current RA2 and YR zoom functions multiply pending_factor but overwrite pending_ax/pending_ay with the latest event. Multiple input samples before a frame must produce the same final camera transform as applying each sample in order about its own midpoint. Either queue ordered zoom steps for frame-boundary application or compose the incremental scale/translation transform mathematically. Do not simply multiply factors and keep the last anchor.
2. Make the two-finger recognizer classify a gesture explicitly as pending, two-finger pan, or pinch. Use thresholds/hysteresis to avoid switching modes due to small noise. The event that first crosses the pinch threshold must not also emit an unintended pan. Once pinch mode is active, do not emit a separate pan because the centroid moved while span stayed momentarily constant. If midpoint translation during a pinch is intentionally supported, compose it as part of the same anchored transform and test it.
3. Preserve world-space position under the two-finger midpoint through every zoom sample. A moving midpoint must not re-anchor all earlier pending zoom steps to the newest location.
4. Re-anchor cleanly when a finger is added, removed, canceled, or replaced. A surviving finger must not generate a phantom tap, click, pan jump or sudden zoom ratio.
5. Audit window-to-game and game-to-world conversions at every zoom level. Verify both the unzoomed and zoomed branches of host.cpp map_anchor(), including render_scale and zoom_full.
6. Recalculate camera bounds using the current zoom and the actual tactical viewport. Confirm TacticalRect/Get_Title_Screen_Area and the per-game view dimensions agree at minimum, 1x, intermediate and maximum zoom.
7. Keep the sidebar, bottom command bar/hotbar, launcher UI, and command rail outside battlefield scaling. map_anchor() should accept only tactical-map points. The rail is a screen-space overlay and must never become part of the map's world transform.

### Zoom test matrix

- Test 0.5x, 0.75x, 1.0x, 1.37x, 2.0x and 3.0x.
- Test midpoint anchors at center, all four map quadrants, near each map edge, and just outside the tactical region.
- Test a stationary midpoint, a midpoint moving during pinch, fingers moving symmetrically, two-finger pan without scale change, pinch followed by pan, pan followed by pinch, and pinch followed by lifting either finger.
- Test several zoom events queued before a single game frame; compare the resulting transform with sequential application.
- Test repeated zoom in/out cycles for drift and exact return to the original view.
- Test unit selection, movement orders, attack orders, building placement, sidebar interaction and minimap interaction at each scale.
- Run the same cases for RA2 and Yuri's Revenge. Do not count the RA2 wheel test as YR pinch coverage.

### Zoom acceptance

- The world point under the midpoint remains stable within a documented pixel tolerance except when the camera reaches a real map boundary.
- No sudden camera jump when fingers are added, removed, repositioned, or canceled.
- Pinch scaling and two-finger panning are distinguishable and repeatable.
- Sidebar and bottom command bar retain their screen-space positions and dimensions.
- RA2 and YR both pass the same anchor, mapping, boundary, and command-accuracy matrix on the actual Android device.

## 5. Scrollable SKEYS command rail and launcher editor

### In-game rail

- Replace the fixed eight-button column with a narrow vertical, scrollable SKEYS/Command Rail for Mobile mode.
- Target approximately 78 dp fixed width and approximately ten visible shortcuts at normal tile zoom. Maximize usable vertical space; avoid a large title/footer or group headings.
- The rail is draggable as one unit, collapsible, vertically scrollable, and safely clamped inside the usable display area. A small grip/header is the only drag surface; normal tile taps must dispatch commands.
- Do not add a physical panel-resize handle or pinch-resize interaction. Rail width and viewport footprint stay fixed. Zoom changes only tile height and text size, so larger shortcuts naturally mean fewer visible entries while the rest remain scrollable.
- Keep the rail in screen coordinates. Battlefield pinch/pan must not scale, translate, or change the rail's dimensions.
- Include the core shortcut catalog after verifying each real engine action/key mapping: control groups C1–C10, force attack, hold/stop, guard, deploy, base/home, and the other currently supported mobile commands. Do not invent shortcuts or map an action to a key that the engine does not actually support.
- Preserve existing command dispatch behavior, modifier press/release safety, and RA2/YR parity. Hiding, collapsing, changing games, pausing, or losing focus must release any held modifier/input.
- Use clear visual states for enabled/disabled/held actions. Keep touch targets comfortably tappable, labels readable, and accessibility descriptions meaningful.
- Hit-test the rail before battlefield gestures. A rail scroll must never pan the map, issue a game order, or start a pinch. A tile tap must never leak through to the battlefield.

### Launcher rail customization

- The main launcher remains minimal. Show a single Customize command rail action only when Mobile is selected.
- Open a dedicated portrait editor with a live rail preview and focused controls for shortcut order, visibility, tile zoom, palette/colors, opacity, and reset-to-default.
- Let the user reorder shortcuts and hide/show them. Do not require editing an in-game file or restarting the app just to change the catalog.
- Persist launcher edits in the same canonical settings store consumed by the native host. Validate settings versioning/migration and preserve old saved values.
- The editor should preview the fixed-width rail and its scrolling behavior; do not offer a width/height resize control that contradicts the in-game design.
- Keep whole-rail drag position and collapsed state persistent. The in-game grip can still reposition the rail.
- PC mode hides the mobile rail and its customization entry; switching back to Mobile restores the saved rail layout.

### Rail acceptance

- Ten normal-zoom shortcuts fit in the intended viewport on the target phone without wasting vertical space.
- More commands are reachable by smooth vertical scrolling.
- Tile zoom changes only tile/text dimensions, never rail width or viewport footprint.
- Drag, collapse, scroll, tap, visibility, order, colors and opacity work and persist after app restart and RA2/YR switch.
- Pinch zoom over the battlefield never affects the rail; rail gestures never leak into the map.
- Existing settings and v7/legacy backup compatibility are preserved where applicable.

## 6. Live performance overlay work package

### Keep and extend the existing implementation

- Keep the existing three-finger tap toggle in platform/sdl/host.cpp. Do not create a duplicate overlay or a second independent toggle state.
- Retain the current quick visual panel, but expand it to include:
  - rendered FPS;
  - actual game logic ticks per second;
  - input processing milliseconds;
  - simulation/update milliseconds;
  - render/build-draw-list milliseconds;
  - present/swap/vsync-wait milliseconds;
  - worst frame time;
  - p50, p95 and p99 frame time;
  - p99-derived 1% low FPS;
  - process RSS in MB, using the actual system page size;
  - output resolution and display refresh rate when available.
- Add a low-overhead periodic log line (for example every five seconds) so ADB/logcat can capture the same measurements even when the visual overlay is hidden.
- Use SDL_GetPerformanceCounter()/SDL_GetPerformanceFrequency() for native phase timings. Avoid SDL_GetTicks() as the only frame timer.
- Count logic ticks at the real RA2/YR simulation tick seam. Do not use present count or render FPS as a substitute for logic tick rate.
- Measure input, update, render and present as separate phases. Keep instrumentation optional and low-overhead; compare overlay-off and overlay-on runs to quantify its cost.
- Use a bounded rolling sample buffer for percentiles; reset windows safely and avoid per-frame heap allocations/sorts.
- Do not call SDL_RenderPresent duration "GPU time" unless a real GPU timestamp source is used. Label it present/wait or swap duration. Use Perfetto/GPU tooling as a separate corroboration.
- Exclude redraw-only presentations, screenshots and synthetic refreshes from gameplay FPS/tick-rate accounting.
- Fix RSS page-size calculation with sysconf(_SC_PAGESIZE), not a hard-coded 4 KB.
- Keep the overlay away from the command rail, minimap, sidebar, objectives/EVA text and critical game controls. Allow it to collapse or move to a safe corner if necessary.
- Keep the three-finger gesture quick and reliable; test it does not interfere with two-finger pan/pinch, three-finger OS gestures, or normal selection. The private reference supports a keyboard toggle too; add a PC keyboard toggle only if it does not conflict with existing bindings.

### Performance HUD acceptance

- Three-finger tap toggles the panel on/off reliably on Android.
- The overlay and periodic logs show real FPS, logic/s, phase milliseconds, worst frame, p50/p95/p99, 1% low and correct RSS.
- Phase sums and frame intervals are internally consistent; redraws do not inflate gameplay FPS.
- Metrics are collected separately for RA2 and YR and remain accurate during a real skirmish.
- Instrumentation overhead is measured and documented.

## 7. Heavy benchmark and regression campaign

Do not start the heavy benchmark as a substitute for fixing correctness. First capture a baseline on the current known-good APK, then run the same suite after each relevant work package is complete.

### Benchmark protocol

1. Record the exact APK SHA-256, source commit, Android version, device model, display refresh mode, game data version/hash (hash only; never upload game assets), game speed, map, AI difficulty, player count, unit cap and graphics settings.
2. Keep the device plugged in or at a consistent battery state, allow thermal state to settle, close unrelated heavy apps, and record thermal/refresh state. Run cold-start and warm-start cases separately.
3. Warm up for 60 seconds before collecting the measured interval. Run at least three repetitions per game/scenario. Do not compare a cold thermally-throttled run with a cool baseline.
4. Use identical scenario inputs for baseline and candidate builds. Prefer scripted/replayable setup where the original game allows it; record any unavoidable manual setup.
5. Test RA2 and YR independently. A working RA2 run does not imply YR performance or stability.

### Scenarios

- Menu idle and menu navigation.
- 1v1 skirmish with moderate unit count.
- Four-player skirmish.
- Maximum practical player/AI load with large unit counts.
- Large combat with mass movement, projectiles, explosions, aircraft, and multiple active production queues.
- Camera panning, two-finger pan, repeated pinch zoom in/out, and rail scrolling during gameplay.
- Ten-minute sustained gameplay run per scenario, plus a 20-minute soak run for memory growth, input stability, and thermal behavior.
- RA2-to-YR and YR-to-RA2 launch/switch cycles after the existing combined-app lifecycle gate is safe to exercise.

### Required report

- FPS average/median and 1% low.
- Frame time p50/p95/p99 and worst frame.
- Logic ticks/s.
- Input/update/render/present average and p95 milliseconds.
- RSS at start, after warm-up, at end, and growth over the soak.
- CPU/GPU/thermal/refresh context where available.
- Touch-to-action latency p50/p95/p99 for tap, band-box start, pan and pinch.
- Zoom-anchor error and command-selection correctness.
- Crashes, ANRs, missed inputs, stuck modifiers, dropped frames and any skipped test with its reason.

### Benchmark acceptance

- All correctness tests pass before performance results are considered.
- No unexplained regression against the same-device baseline. Set explicit FPS/frame-time targets only after the baseline is recorded; do not invent a target from desktop results.
- No unbounded RSS growth, stuck input, camera drift, control loss or crash during the soak.
- Report raw logs and a concise comparison table for RA2 and YR, baseline and candidate, with the exact APK/source identifiers.

## 8. Ordered implementation gates

| Gate | Work | Must pass before proceeding |
|---|---|---|
| U0 | Reconcile PLAN.md A01–A20/G0–G5 with current HEAD and PROGRESS.md; capture current APK/device baseline. | Existing combined/lifecycle gates are understood; baseline receipt exists. |
| U1 | Portrait minimal launcher, Mobile/PC profiles, default Mobile, cursor policy. | Launcher portrait; Mobile default and persistence; PC mouse/keyboard/cursor verified; game remains landscape. |
| U2 | Separate 250 ms selection arming from 450 ms right-click; measure 40 ms pointer queue. | Timing boundary and gesture regression tests pass for RA2/YR; no wrong-position mouse events. |
| U3 | Fix pinch/pan classification and anchor-preserving zoom composition in RA2 and YR. | Multi-sample moving-midpoint, add/remove-finger, boundary, coordinate and gameplay tests pass on device. |
| U4 | Implement SKEYS rail and launcher editor. | Rail interactions, command dispatch, persistence, viewport exclusion and settings migration pass. |
| U5 | Extend existing live stats overlay and log output. | Metrics validated against independent timing traces; overlay overhead documented. |
| U6 | Run the heavy benchmark campaign and publish receipts. | Three-run comparisons and soak results for RA2 and YR; no unexplained correctness/performance regression. |

Do not combine U1–U5 into one commit. Keep each gate's source changes, host tests, CI result, device result and progress entry distinguishable.

## 9. Required tests to add or extend

- Touch recognizer: 249/250/251 ms selection arm; 449/450/451 ms right-click; drag before/after slop; stationary release; cancellation; two-finger takeover; surviving-finger re-anchor; sidebar/menu paths.
- Host pointer queue: verify press is delivered only after the game mouse thread has observed the new pointer position; verify ordered release and no queue stall.
- Pinch math: sequential-vs-coalesced transform equivalence with different anchors; stationary/moving midpoint; pinch threshold crossing; stable-span centroid movement; finger add/remove/cancel; min/max bounds.
- RA2 and YR integration: same pinch scripts, mapcheck, tactical viewport, sidebar/command bar fixed placement, unit hit tests and build placement at every zoom.
- Android device tests: launcher portrait, mode persistence, cursor visibility, external mouse/keyboard, mobile touch, rail scroll/drag/collapse/tap, three-finger stats toggle.
- Rail tests: hit-testing and scroll isolation, fixed width, tile-only zoom, order/visibility migration, colors/opacity, saved position, collapse and settings persistence.
- Performance tests: known synthetic frame workloads for phase timing, logic tick counter, percentile math, page-size-aware RSS, redraw exclusion and overlay-on/off overhead.
- CI must run host tests and build RA2/YR Android artifacts. Add YR pinch and relevant zoom tests to an appropriate supported harness; do not mark Android device behavior as covered by host-only tests.

## 10. Progress/evidence requirements

For each gate, update PROGRESS.md with:
- gate and finding IDs;
- exact source SHA and changed paths;
- exact CI run/job/artifact and whether the run matches the source SHA;
- host test counts and skipped tests;
- exact APK SHA and device/Android version for device checks;
- gesture timings measured on-device;
- zoom-anchor error measurements and RA2/YR results;
- performance logs, baseline comparison and thermal context;
- unresolved issues and the next smallest action.

Keep docs/ANDROID-PORT.md and its touch description synchronized with the actual implementation. The current documentation/progress descriptions must not claim a one-finger band box if the active implementation is one-finger pan plus hold-to-select.

## 11. Source references

Pinned Android branch:
- [LauncherActivity.java](https://github.com/shietgrupe-cpu13/redalert2-modern/blob/5b0490b531b86ddaa67154cddaa953054516d815/android/app/src/main/java/io/github/ra2native/RA2/LauncherActivity.java)
- [AndroidManifest.xml](https://github.com/shietgrupe-cpu13/redalert2-modern/blob/5b0490b531b86ddaa67154cddaa953054516d815/android/app/src/main/AndroidManifest.xml)
- [touch.cpp](https://github.com/shietgrupe-cpu13/redalert2-modern/blob/5b0490b531b86ddaa67154cddaa953054516d815/platform/sdl/touch.cpp)
- [touch.hpp](https://github.com/shietgrupe-cpu13/redalert2-modern/blob/5b0490b531b86ddaa67154cddaa953054516d815/platform/sdl/touch.hpp)
- [host.cpp](https://github.com/shietgrupe-cpu13/redalert2-modern/blob/5b0490b531b86ddaa67154cddaa953054516d815/platform/sdl/host.cpp)
- [zoom_native.inc](https://github.com/shietgrupe-cpu13/redalert2-modern/blob/5b0490b531b86ddaa67154cddaa953054516d815/ra2/glue/zoom_native.inc)
- [yr_map_zoom.cpp](https://github.com/shietgrupe-cpu13/redalert2-modern/blob/5b0490b531b86ddaa67154cddaa953054516d815/yr/glue/yr_map_zoom.cpp)
- [touch_gestures_test.cpp](https://github.com/shietgrupe-cpu13/redalert2-modern/blob/5b0490b531b86ddaa67154cddaa953054516d815/tests/touch_gestures_test.cpp)
- [zoom_input.py](https://github.com/shietgrupe-cpu13/redalert2-modern/blob/5b0490b531b86ddaa67154cddaa953054516d815/tests/zoom_input.py)
- [yr_map_zoom.py](https://github.com/shietgrupe-cpu13/redalert2-modern/blob/5b0490b531b86ddaa67154cddaa953054516d815/yr/tests/yr_map_zoom.py)
- [.github/workflows/android.yml](https://github.com/shietgrupe-cpu13/redalert2-modern/blob/5b0490b531b86ddaa67154cddaa953054516d815/.github/workflows/android.yml)
- [PLAN.md revision 0](https://github.com/shietgrupe-cpu13/redalert2-modern/blob/5b0490b531b86ddaa67154cddaa953054516d815/PLAN.md)
- [PROGRESS.md](https://github.com/shietgrupe-cpu13/redalert2-modern/blob/5b0490b531b86ddaa67154cddaa953054516d815/PROGRESS.md)
- [ANDROID-PORT.md](https://github.com/shietgrupe-cpu13/redalert2-modern/blob/5b0490b531b86ddaa67154cddaa953054516d815/docs/ANDROID-PORT.md)

Reference repositories:
- [IronHarborMobile ShortcutRailLayout.kt](https://github.com/shietgrupe-cpu13/IronHarborMobile/blob/feature/b105-upstream-cloak-diagnostics/android/app/src/main/java/org/vera20k/ShortcutRailLayout.kt)
- [IronHarborMobile TouchHudOverlay.kt](https://github.com/shietgrupe-cpu13/IronHarborMobile/blob/feature/b105-upstream-cloak-diagnostics/android/app/src/main/java/org/vera20k/TouchHudOverlay.kt)
- [IronHarborMobile TouchHud.kt](https://github.com/shietgrupe-cpu13/IronHarborMobile/blob/feature/b105-upstream-cloak-diagnostics/android/vera-activity/src/main/java/org/vera20k/TouchHud.kt)
- [RA2AndroidPort-private touch_gestures.hpp](https://github.com/shietgrupe-cpu13/RA2AndroidPort-private/blob/fix/yuri-maps-powers-50/engine/touch_gestures.hpp)
- [RA2AndroidPort-private touch_gestures.cpp](https://github.com/shietgrupe-cpu13/RA2AndroidPort-private/blob/fix/yuri-maps-powers-50/engine/touch_gestures.cpp)
- [RA2AndroidPort-private app_perf.inc](https://github.com/shietgrupe-cpu13/RA2AndroidPort-private/blob/fix/yuri-maps-powers-50/engine/app_perf.inc)

## Audit limitations

This is a focused static audit of the pinned Android branch and the named reference files. It is not an exhaustive review of every generated game unit, native cursor implementation, every SDL platform backend, or every Android device configuration. The zoom coalescing and gesture-state findings are directly visible in source and require regression proof; no camera or input fix has been implemented by this document. No APK was installed or benchmarked as part of this audit. Re-check HEAD before implementation and preserve the earlier PLAN.md gates.
