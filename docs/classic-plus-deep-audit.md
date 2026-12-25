# Classic + deep performance audit

Source snapshots: [Classic + beta-1](https://github.com/ZHclassicplus/Zero-Hour-Classic-Plus/tree/b3df1a7b8adf9314724b5f2c308b56317ec9eca8) and RA2Modern at 58de5327968a3421eb3218ad3264ddf496683f45. Static source review only. No binaries were built or benchmarked for this audit.

## Findings

### Scheduling and synchronization

[LogicJobs.h](https://github.com/ZHclassicplus/Zero-Hour-Classic-Plus/blob/b3df1a7b8adf9314724b5f2c308b56317ec9eca8/GeneralsMD/Code/GameEngine/Include/Common/LogicJobs.h) defines a separate logic fork-join pool. The render pool and logic pool have distinct scheduling state. Jobs write preallocated per-item outputs, avoid shared simulation mutations and random draws, and merge in a stable order. Nested or competing forks run inline.

[JobSystem.cpp](https://github.com/ZHclassicplus/Zero-Hour-Classic-Plus/blob/b3df1a7b8adf9314724b5f2c308b56317ec9eca8/GeneralsMD/Code/GameEngine/Source/Common/System/JobSystem.cpp#L1771) publishes a generation and chunk claim word, uses atomic claims, and joins on a completed-item counter with release/acquire ordering. Workers sleep on a condition variable after a bounded spin. The caller participates. The pool also copies the x86 floating-point control state where available. That does not solve ARM floating-point equivalence. Windows affinity and priority tuning should not be carried over to Android unchanged.

[LogicThread.cpp](https://github.com/ZHclassicplus/Zero-Hour-Classic-Plus/blob/b3df1a7b8adf9314724b5f2c308b56317ec9eca8/GeneralsMD/Code/GameEngine/Source/Common/System/LogicThread.cpp#L1138) hands ticks to the logic thread and waits for completion; it falls back to inline execution for selected cases. Between-tick work is separately synchronized. Threading the entire RA2 tick alongside rendering would require a safe state snapshot or strict barriers, because rendering can read live objects.

### Object iteration and spatial queries

[GameLogic.cpp](https://github.com/ZHclassicplus/Zero-Hour-Classic-Plus/blob/b3df1a7b8adf9314724b5f2c308b56317ec9eca8/GeneralsMD/Code/GameEngine/Source/GameLogic/System/GameLogic.cpp#L7260) maintains a dense object row for a parallel eligibility pass, then processes candidates in original list order and rechecks eligibility. It compacts removed entries after a threshold. The same file's [steering phase](https://github.com/ZHclassicplus/Zero-Hour-Classic-Plus/blob/b3df1a7b8adf9314724b5f2c308b56317ec9eca8/GeneralsMD/Code/GameEngine/Source/GameLogic/System/GameLogic.cpp#L7760) computes selected work in helpers and resolves remaining interactions in order. These are carefully selected phases, not arbitrary parallel object AI.

[PartitionManager.cpp](https://github.com/ZHclassicplus/Zero-Hour-Classic-Plus/blob/b3df1a7b8adf9314724b5f2c308b56317ec9eca8/GeneralsMD/Code/GameEngine/Source/GameLogic/Object/PartitionManager.cpp#L4770) splits large cell walks and whole-map searches. It only parallelizes filters marked safe; otherwise filters run on the caller. Fixed per-chunk hit capacity has an overflow fallback to the original walk. Results are merged in walk order and multi-cell objects are deduplicated. Thresholds and capacities are tuned to that engine and should be measured afresh.

### Rendering

[W3DDisplay.cpp](https://github.com/ZHclassicplus/Zero-Hour-Classic-Plus/blob/b3df1a7b8adf9314724b5f2c308b56317ec9eca8/GeneralsMD/Code/GameEngineDevice/Source/W3DDevice/GameClient/W3DDisplay.cpp#L4719) exposes begin/end/flush for 2D batches and counts flushes and vertices. [W3DView.cpp](https://github.com/ZHclassicplus/Zero-Hour-Classic-Plus/blob/b3df1a7b8adf9314724b5f2c308b56317ec9eca8/GeneralsMD/Code/GameEngineDevice/Source/W3DDevice/GameClient/W3DView.cpp#L3259) records selected drawable operations on workers and leaves refused cases for the main thread. [SideJobs.h](https://github.com/ZHclassicplus/Zero-Hour-Classic-Plus/blob/b3df1a7b8adf9314724b5f2c308b56317ec9eca8/GeneralsMD/Code/GameEngine/Include/Common/SideJobs.h) describes independent render tasks and dependencies. This design relies on a GPU renderer and cannot directly replace RA2's software drawing.

## Mapping to RA2Modern

- `vendor/ra2-rebuild/src/logic.cpp`, `LogicClass::AI` and `Logic_Objects_AI`: multiple ordered object loops and scenario state. Begin with profiling each loop and read-only eligibility scans. Avoid changing live vector iteration or object lifetime semantics.
- `LogicClass::Environment_AI`: iterates foot objects and processes locomotion. Movement can change occupancy and shared state. A snapshot and ordered application would need proof of equivalence before parallelizing.
- `vendor/ra2-rebuild/src/astar.cpp`, `AStarClass::Find_Path_Regular`: bounded search over mutable map and occupancy state. Investigate repeated requests and reusable scratch storage first. Route caching needs invalidation for map changes, footprints and dynamic blockers.
- `vendor/ra2-rebuild/src/display.cpp`, `DisplayClass::Submit`: inserts into ordered layers. Preserve ground sorting, palette and transparency semantics when collecting draw commands.
- `port/src/ddraw_dsound.cpp`: DirectDraw copy/stretch currently operate on CPU RGB565 pixels. `platform/sdl/host.cpp` uploads and presents the surface. Batching SDL presentation alone will not remove per-sprite CPU drawing. Profile software blits, surface uploads and simulation separately.
- YR uses a separate vendored game tree. Validate equivalent paths independently; shared platform glue does not imply identical simulation behavior.

## Implementation order

1. Instrument release builds with per-phase timers, active object counts, path requests, candidate visits, blit pixels and frame-time percentiles. Keep instrumentation optional.
2. Create deterministic offline scenarios at 1k, 5k, 10k and 20k live units. Separate idle, movement, congestion and busy scenes. Record sustained Poco X7 Pro thermal behavior and memory as well as desktop results.
3. Optimize serial hot paths first. Test preallocated scratch buffers, safe spatial filtering and fewer redundant queries against the baseline.
4. Introduce one read-only parallel phase behind a switch with a serial fallback. Use stable indexed outputs, explicit join barriers and main-thread ordered commits. Test on 0, 1, 2 and 4 workers.
5. Compare per-tick state hashes, RNG state and object order across modes and devices. Run existing played/differential checks, save/load, replay and LAN tests. Measure frame pacing and sustained speed before enabling by default.
6. Consider GPU sprite rendering only if measurements justify the compatibility work. Preserve the existing software path for comparison.

## Limits

Classic + reports 100 armies and measurements on a 24-core RTX 4090 laptop. Player count is not an active-unit count. No 20k-unit result, Android benchmark, race-freedom proof or cross-architecture determinism result was established by this review. No Classic + source was copied into the engine. Review GPL and file-specific notices before incorporating code.
