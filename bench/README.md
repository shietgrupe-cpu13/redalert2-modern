# PLAN1 U6 benchmark harness

One run: a scene from `scenes.json`, the game started with its environment
(the `ra2_env` extra of the Android test hook), the log kept, and a summary of
the periodic `stats:` lines, zoom anchor errors, mapcheck round trips and the
touch/rail/overlay markers.

```
.\bench\run.ps1 -Scene skirmish-idle -Game yr
.\bench\run.ps1 -Scene skirmish-pinch -Game yr -Seconds 300 -Tag after
```

Each run writes a folder (`%TEMP%\ra2bench\<scene>-<time>` unless `-OutDir`):
`manifest.json` (commit, dirty state, APK SHA-256, device, thermal/battery,
the exact `RA2_NATIVE_*` environment and measured seconds), `ra2-native.log`
(the raw evidence), `summary.json` and `summary.txt`.

Rules the harness assumes (PLAN1 section 7): the phone is free (the game must be
in front), the battery/thermal state is comparable between paired runs, and the
first five-second window plus the last (cut by the stop) are dropped
(`analyze.py --warmup`). Never compare a cold, throttled run with a warm one.

The scenes start a skirmish with the existing `--play` harness switches
(`RA2_NATIVE_PLAY=#5`): no menu navigation. `zoom-check` also runs `mapcheck`
and ends itself (`quit`), so its log has the full run.

Not yet measured: the instrumentation's own overhead (the overlay off/on
comparison) and touch-to-action latency; both need device time and are
recorded in PROGRESS.md when collected.
