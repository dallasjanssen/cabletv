# Guide and playback performance: status

Last updated after build 127 (PR #47). Tested on the Google TV Streamer, release build installed through the in-app updater.

## Shipped

- **Chunkless HLS preparation** for live TV (build 118). Zap-time gain not measured; inconclusive.
- **Cold-start empty state fixed**: "No channels yet" no longer shows on the first open after an update (build 119).
- **Refresh guide reachable with a held Up** from the top row of the guide (build 120). Needs a test with the physical remote: adb cannot hold a key.
- **Last-watched channel shared to the Lounge home screen** through `content://com.dallas.cabletv.favorites/last` (build 121). The Lounge tile itself is not built here.
- **Guide row layout** (PR #44): no measurable frame gain, kept.
- **Focus highlight drawn in the draw phase** (PR #47, build 127). The animated colour is no longer read during composition, so each fade frame redraws the button instead of recomposing it. Recomposition during the sweep fell from 82 to 35 frames in one trace.

## Measured, not fixed

Guide movement is still above target (target: under 5% janky frames and a 99th percentile under 32 ms). Results vary a lot between runs on the same build:

| Build | Sweep | Janky | 99th percentile |
|---|---|---|---|
| 126 (preview on) | run 1 / run 2 | 16% / 13% | 250 ms |
| 127 | run 1 / run 2 | 20% / 8% | 300 ms / 117 ms |
| 127 | traced run | 3.8% | 129 ms |

(The sweep: 8 right, 4 down, 8 left, 4 up. Scripts in the working scratchpad, not in the repo.)

## What was ruled out

- **The live preview is not the cost.** With the preview off (build 125), the guide was worse: 42–60% janky. Preview restored in build 126.
- **Accessibility service** on or off made little difference.
- **Key handling** in the guide takes about 1 ms per key.
- **Animations**: the only animations on the guide's path are the two in `Focusable` (`Theme.kt`). Both are now read in the draw phase.

## Open

1. **Remaining recomposition during focus movement.** Some frames still recompose the guide (about 20 ms average, up to about 115 ms). The animations above are no longer the cause, so the likely trigger is the focus-change path: `onFocusChanged` in `Focusable`, and the `focusTick` handling in `Guide.kt`. Next step: add trace labels there and capture a trace.
2. **Layout cost.** Single frames still spend up to about 240 ms in `measureAndLayout`. Likely the grid's `LazyColumn` (`Guide.kt`, around line 1102).
3. **Playback settings never tested**: buffer size (small vs auto), auto frame rate, and tunneled playback.
4. **Refresh guide hold-Up** on the physical remote.
5. **"Look back" setting** on Movies & Shows: shows 30 days after an accidental change. Confirm it is the intended value.
6. **Lounge tile**: the Lounge project is not in this workspace.

## Install

A debug build can no longer be installed over the release build on the TV (signatures differ). Ship through the normal path: PR, merge to `main`, CI release, then the in-app updater ("Install now", then Android's "Update").
