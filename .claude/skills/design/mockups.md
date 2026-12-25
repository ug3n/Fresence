# Mockups

`slopdocs/` and `openspec/` paths here are in the private notes checkout (`CLAUDE.local.md`).

How images are drawn and checked is in `slopdocs/testbed/render.md`: the snapshot suite for real UI states, explore scenes for design material. This file adds the design rules on top.

`client/ui/render/.../explore/` holds open design variants not yet chosen: redrawn tiles and screens, letters A/B/C on one sheet. Run with `tools/build/gradle :desktopRender:renderExplore --tests '*<Name>Mockups*'`, images in `unsynced/app/explore/`; the user sees them through the `pick` skill. A scene that goes to pick saves one file per variant and color scheme (`<name>-a-dark.png`, `<name>-a-light.png`), not variants and themes tiled on one sheet; a tiled sheet is only for review. A sheet is saved with `scene.settle()` and `saveMockup`; `saveLayout` next to it writes `<path>.layout.txt` with semantics node bounds in dp, font size, text clipping and touch targets under 48dp. A real screen is drawn on its fixture from `src/audit/.../RoomFixtures.kt` with the same state holders its snapshot test uses, then changed only where the variant differs.

The commit that closes a round takes its explore files out of the tree, whatever the answer: after a choice the variant moves into `:screens` and its states become snapshot tests, after a rejection or a dropped round nothing moves. The files go to `unsynced/design/explore-archive/` and the decision is recorded in the matching doc in `slopdocs/`. A scene stays only while a tracked doc outside `openspec/changes/archive/` names it (a `slopdocs/motion.md` proof scene, an open openspec change, a `dev/` tool); a kit file stays while a kept scene uses it. An explore file broken by UI changes is archived, not fixed.

Mockups need no personal data: names from `Sample` in `client/engine/demo/.../SampleCast.kt` (Nika, Theo, Maya, Jonas, Ilya, Nora), hosts `example.com`.

## Motion

The user sees motion as video: `saveVideo(path, scene, durationMs, slowdown)` writes an mp4, `step(ms)` advances the scenario; a second file with `slowdown = 3` goes next to it. Frames for your own analysis come from the video with `tools/test/sheet frames`. A finger gesture is `scene.swipe(from, to)` with frames between moves, a tap is `scene.tapText(text)`, both in `RenderOutput.kt`; video sample `explore/ClipHandsFreeMotion.kt`.

A spring or tween is judged on a curve: a scene runs the real composable with several settle specs, drives a flick and a slow drag with event timestamps (`sendPointerEvent(timeMillis = ...)`, so the release velocity is real), traces a tagged node's bounds per frame and writes `summary.txt` with time to rest, overshoot and speed 10 dp before the end; `tools/test/sheet pair` stacks the variants for `pick`. Copy it for another animation. An env var does not reach an offloaded render; variants go in the scene.

Motion is accepted on numbers, not by eye on a few stills: `tools/test/sheet motion <video> [x,y,w,h]` flags placeholder frames, blinks, jumps and dropped frames, exit 3 on any. A flow that crosses a platform surface (camera, player, decoder, image load) blinks only on a device, so it is recorded with `tools/run/android record` on the phone; a render video covers pure Compose motion. Record the current flow before the first edit, run `motion` on it and walk every handoff in a frame strip: what is on screen in the last frame of the old state and the first frame of the new one.

Motion follows `MaterialTheme.motionScheme` (`MotionScheme.expressive()` in `Theme.kt`): position, size, scale and shape on `*SpatialSpec()` springs, which overshoot; alpha and colour on `*EffectsSpec()`, which do not. Fast for small parts, default for a panel, slow for full screen. A `tween` with an easing is for time-locked things only (countdowns, playback, progress). A secondary property (scrim, controls) runs on its own spec, not on the eased value of the moving element.
