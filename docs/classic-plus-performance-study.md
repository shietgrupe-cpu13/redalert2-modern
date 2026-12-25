# Zero Hour Classic + performance study

Research for the RA2Modern Android fork. This is a design study; no engine changes or performance guarantees are included.

## Sources

- [Classic + repository](https://github.com/ZHclassicplus/Zero-Hour-Classic-Plus) and [change notes](https://github.com/ZHclassicplus/Zero-Hour-Classic-Plus/blob/main/CHANGES.md)
- [LogicRate.h](https://github.com/ZHclassicplus/Zero-Hour-Classic-Plus/blob/main/GeneralsMD/Code/GameEngine/Include/Common/LogicRate.h) and [GameCommon.h](https://github.com/ZHclassicplus/Zero-Hour-Classic-Plus/blob/main/GeneralsMD/Code/GameEngine/Include/Common/GameCommon.h)
- [GameLogic.cpp](https://github.com/ZHclassicplus/Zero-Hour-Classic-Plus/blob/main/GeneralsMD/Code/GameEngine/Source/GameLogic/System/GameLogic.cpp) — object rows, helper jobs, steering and ordered updates
- [InGameUI.cpp](https://github.com/ZHclassicplus/Zero-Hour-Classic-Plus/blob/main/GeneralsMD/Code/GameEngine/Source/GameClient/InGameUI.cpp) — worker pool and 2D batching examples
- [Classic + build notes](https://github.com/ZHclassicplus/Zero-Hour-Classic-Plus/blob/main/BUILDING.md)
- [Our fork](https://github.com/shietgrupe-cpu13/redalert2-modern), [RA2 build](../ra2/ra2.cmake), [YR build](../yr/yr.cmake), [behavior differences and differential gate](differences.md)

## What the code shows

Classic + is based on Zero Hour Reforged 4.0.0. Its engine is SAGE, while RA2/YR uses a different engine. Classic + reports support for 100 armies. Its published results describe replay tests on a 24-core laptop with an RTX 4090 Laptop GPU, including 15.4–20.7 ms per logic step in its 100-player examples. These are author-reported measurements and do not establish a 20,000-unit limit or Android performance.

| Technique | Source observation | RA2Modern adaptation |
| --- | --- | --- |
| Parallel read checks | GameLogic.cpp, around lines 7260–7325, gathers object flags in parallel and processes eligible objects in list order, rechecking because earlier objects may change later ones. | Start with read-only candidate gathering. Preserve original ordering and revalidate before applying changes. |
| Steering | Around lines 7760–7815, helper jobs compute steering information and the main logic thread handles remaining interactions in order. | Separate movement planning from occupancy, collision and mission state changes. Start with serial commits. |
| Scheduled updates | Around line 8130, the code selects specific scheduled work and distributes eligible jobs. | Profile existing RA2/YR update scheduling first. Avoid changing update frequency or skipping active objects without equivalence tests. |
| Batching | InGameUI.cpp around line 18117 batches 2D HUD elements. The change notes also report world drawing batches. | Measure sprite, shadow, projectile and health-bar draw calls separately. Batch compatible draws while preserving transparency and layer order. |
| Logic rate | LogicRate.h fixes 60 or 30 steps per second at build time; big maps use a separate 30-step executable. | Preserve RA2/YR timing. If exploring alternate timing, treat it as a separate compatibility mode with dedicated save, replay and multiplayer tests. |

These observations are a selective source review, not an audit of every Classic + optimization. The worker code has platform-specific assumptions and cannot be copied directly into RA2/YR.

## Proposed work

1. Establish release-build baselines on desktop and the Poco X7 Pro. Record simulation milliseconds per tick, render CPU/GPU time, draw calls, memory, and frame-time percentiles.
2. Add reproducible offline stress scenarios at 1,000, 5,000, 10,000 and 20,000 active units. Separate stationary, moving, congested and combat workloads. Track actual live units, not just player count.
3. Inspect spatial searches and pathfinding. Evaluate spatial indexing and shared routes with explicit invalidation for bridges, terrain changes and unit footprints. Preserve tie-breaking and random number consumption.
4. Profile rendering independently. Cull off-screen sprites only from rendering, batch compatible sprite and health-bar work, and retain draw order and palette behavior.
5. Experiment with bounded parallel read-only jobs. Keep simulation mutations and random number generation ordered until equivalence is demonstrated. Use a serial fallback for small workloads.
6. Run existing RA2/YR played and differential checks before and after each change. Add deterministic state hashes per tick and compare serial vs parallel across thread counts and architectures. Include saves, replays, mods and LAN desync tests.

## Constraints

The reconstruction contains exact and draft functions, platform glue and generated compilation units. Keep vendored trees pinned and place experimental changes in reviewed glue or upstream them through the established rebuild workflow. Preserve Android touch controls, launcher, mod behavior and compatibility with original game data.

20,000 units is a benchmark target, not a verified capability. Mobile thermal throttling and memory bandwidth may dominate sustained performance. Do not infer a supported unit cap from Classic +'s player count. Measure sustained sessions on the target device.

## Licensing

Classic + and this project describe GPL-3.0 licensing with upstream terms. Review each source file's notices and dependencies before incorporating code. This study proposes architectural adaptations only and includes no copied implementation or game assets.
