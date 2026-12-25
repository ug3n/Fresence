---
name: design
description: Fresence visual changes from idea to commit - a new or reworked screen, dialog, editor panel or card tile (protocol.Widget). Use when the user wants a new screen or widget, a redesign, or a change in how something looks - "make a widget", "redo the battery tile", "the 2x2 clock looks empty", "I want to save my own sets", "redo the settings screen", and small look tweaks whose render goes to pick - "move it", "change the button color". Not for server, protocol or `:core` changes with no visible result.
---
# Design

`slopdocs/` and `openspec/` paths below are in the private notes checkout (`CLAUDE.local.md`).

The flow is `~/.claude/skills/uiux` (brief, prior art, options through `pick`, review, result, the `design/` library, second `none` back to step 0). This file adds what Fresence does differently; where they disagree, this file wins.

Contract: [review.md](review.md) (theme, shapes, type, spacing, author's notes) and, for tiles, `slopdocs/tiles.md`. A feature with storage, protocol or rights decisions goes through `/grilling` first; its decisions open `design/tasks/<task>/rounds.md`. Brief content ranges add two devices of one kind.

## Data

What already arrives: `.proto` in `protocol/protobuf/proto/fresence/`, the client model in `client/engine/model/.../model/` (`AppModel`, `CardView`, `Elements.kt`), sample data in `client/engine/demo/.../SampleCast.kt` and `SampleAgent.kt`, screen fixtures in `client/apps/desktop/src/audit/.../RoomFixtures.kt`. An idea that lacks fields is a separate variant on hypothetical data marked "needs protocol: ...". A screen may get a new config field in the same pass if an old agent drops it and the UI says so.

Tile prior art: WidgetKit size families, Pixel and Nothing widgets, Wear OS and Garmin watch faces, the data source's own widget.

Own prior art comes before round 1: earlier versions of the surface in git history (`git log -S '<Composable>'`, `git log --diff-filter=D -- '<path>'`), dead code and `unsynced/design/explore-archive`. Round 1 shows the best old version next to the new options. The story pill of 2026-11-24 won only after five rejected rounds of new concepts, from p3's "n new photos" chevron. Also before round 1: `ls -t design/tasks/ | head` and `rg -l '<surface>' design/tasks/*/rounds.md slopdocs/tile-looks.md` for an earlier or running redesign of the same surface ("we already redesigned the clock", two sessions on chess at once), and `git worktree list` for a branch on it; a found one is continued or named, never redrawn from zero.

Motion, gestures, the viewer, the gallery and the clip button start from working open-source code, not from invention: Telegram Android (`unsynced/refs/telegram-android`, shallow clone; `rg` its `TMessagesProj/src/main/java/org/telegram/ui/` for the story viewer, `PhotoViewer`, halo and dust deletion) Telephoto and Immich for zoom and paging (links in `slopdocs/motion.md`, "Media viewer zoom"). The brief names the file it borrows from. The author asked for this on the viewer, the gallery, the halo, the dust and the sticker tear, each after a hand-made version felt "junky".

## Drawing

A mockup is built from the app: the nearest snapshot in `unsynced/app/snapshots/<Class>/`, its fixture and the `:screens` composables behind it, a private one copied rather than redrawn from `ListItem`, `FilterChip` or a hand-made `Surface`. Rendered on the dynamic scheme too, not only the monochrome fallback. Option 0 is the current snapshot.

Two ways to draw, details in [mockups.md](mockups.md):

- Explore file: A/B/C in `client/ui/render/.../explore/`, `tools/build/gradle :desktopRender:renderExplore --tests '*<Name>Mockups*'`, images in `unsynced/app/explore/`. For tiles, new screens and motion.
- Look switch: a restyle of an existing screen is drawn on a throwaway branch `design/<task>` in `unsynced/wt/<task>`: a `<Task>Looks.kt` behind a `Local<Task>Look` composition local, `look*` tests in the screen's snapshot test, `tools/build/gradle :desktopApp:recordRoborazziJvm --tests '*<Class>.look*'` (14 s warm, ~40 s after a cold compile). The real screen renders with its real states; after the pick the chosen look moves into `:screens` and the switch is saved to `unsynced/wt-backup/<task>.patch`.
- Live tweak: a point fix on an existing desktop screen (padding, size, color) can iterate in the running app: `tools/run/hot up` in the task's worktree, edit, `tools/build/gradle :desktopApp:hotReloadMain` (4-13 s), `tools/run/hot shot` (`slopdocs/testbed/hot-reload.md`). The shot that goes to pick and the phone sizes are still renders. A tile composition fix iterates the same way in the tile studio (`HOT_DEMO=studio tools/run/hot up`, `HOT_STUDIO=<report line>` opens the reported frame), which shows every state, size and move of the kind on a real card.

A wide sheet is cut before Read: `tools/test/sheet strips sheet.png 3 unsynced/design/<task>/`; many images in one Read: `tools/test/sheet grid`. `saveLayout` writes dp measurements for the reviewer.

Round kinds on top of uiux:

- Card concept: only existing `:screens` tiles with their settings (shape, color, background, size). New card visuals were rejected.
- Editor panel: point fixes as before|after pairs first, a rebuild after; every panel variant shows the full set of tile settings.
- Tile: every size in `preferredSizes` (`client/ui/screens/.../editor/Variants.kt`), forms as in `explore/TileAuditScenes.kt`; a larger size shows more content. Three steps, each its own pick:
  1. Reference board before any mockup: 10-15 real widgets of the same data (WidgetKit and StandBy, Pixel, Nothing, Wear OS and Garmin faces, the source's own app) plus `design/refs/tile/`. They come from the tagged library first (`design/refs/README.md`, "Library"): `jq -c 'select(.kinds | index("sun"))' design/refs/library/index.jsonl`, the `borrow` lines pick the candidates; `scout` searches the web only for what the library lacks, and its finds join the library. The author picks 2-3; they go to `design/refs/tile/<kind>/` with a line in `refs/README.md`. Every round the author called boring (since, air, steps, weather) had skipped this; every accepted one copied a picked reference (IQAir cat, StandBy flight, Apple Weather, `myw-*`).
  2. Concepts: 5-6 options, each a different metaphor (numeral, gauge, glyph, character, scene, map), one line each naming the borrowed reference. A big number plus a ring, bar or cells plus a label is not a concept, it is the default every boring round converged to. Each is a rough Compose render (flat tonal M3 Expressive, no gradients, no glow) that picks a direction only.
  3. Compose renders of the picked concept in the explore file at every size, against the "Expressive" checklist in [review.md](review.md); then rounds of one change each.

After a pick the next round follows the answer, not a new idea. A chosen option with "polish" or no note: that option refined plus a/b/c variations of it, nothing else. Several chosen: one round that merges them. `rethink` or `none`: new directions, after the second one the questions from pick's "Rounds". Once a tile direction is chosen, rounds go one size at a time, smallest first, the others only after it is OK ("you rendered everything at once, hard to correct").

A mockup shows the thing where it lives: on a real card among real tiles, in the open card too, with real content (covers, photos, names from `SampleCast`), never placeholder blocks. A card or room mockup uses only looks the editor offers today: no parked or removed tile.

No Sonnet reviewer before a pick: it did not predict the author in shared-space, and the island and widgets rounds were approved without it. It runs on the implemented snapshots.

Picks go through the `pick` skill only; images under `unsynced/`. A note the user repeats in a second round or task becomes a rule in `review.md`, "Author's notes".

## Implementation

One snapshot test per state the spec names (`slopdocs/testbed/render.md`): empty, normal, long names, error, offline, phone and desktop, dark and light; pressed and selected by a click in `rule.scene`. Config edits as separate functions with a `jvmTest`. A new phone screen is shot on `tools/run/android`.

Motion is designed with the states, not after them. The brief lists every pair of states the user can watch change and names for each what moves, from where to where, what stays put, and how it is interrupted; a variant in `pick` shows its transitions as video next to the stills. Implementation follows `slopdocs/motion.md`: the rules, the three proofs (scene, `tools/run/android motion`, `FrameAction`) and a line in its inventory.

Tile, on top of that:

- The brief fills the tile's declaration in `TileFaces.kt` before the first render: its slots, the key fields of each (never a ticking value) and the `SwapLook` each plays, or `Cut` with a reason. The render's moves and the tile's `TileSwap` calls read from it; `TileFacesTest` fails on a kind without one.
- A rule in `protocol/tests/cases/rules/<type>.json` per `slopdocs/tiles.md`, edge cases in its `edges`; the tile marks nodes with `Modifier.slot(id)` and lays out through `RuleLayout`. A new tile gets its check in `TileTextFitTest.kt` (sample `clockFitsEveryLayoutOnEdgeData*`). `tools/build/gradle :screens:jvmTest --tests '*TileTextFit*' --tests '*TileCases*' --tests '*TileRules*'` and `go test ./protocol/...`.
- Code in `client/ui/screens/.../card/`. A shape that comes out crooked at a size is banned in `Widget.fits` (`Resolve.kt`), and the ban goes into the summary.
- A method in `explore/TileAuditScenes.kt` (all sizes x `TileShape` x empty, normal, evening, long, extreme, passed x `fontScale` 1.0 and 1.3); missing data in `TileAudit.kt`. Render `tools/build/gradle :desktopRender:renderExplore --tests '*TileAuditScenes*'`, copy `unsynced/app/explore/audit/` to `audit-before/` before editing, `uv run tools/perf/audit-diff.py` for the changed tiles.

Cost, for a tile, a room list or card expand: read `slopdocs/perf.md` first, then check the touched code for a per-frame value read in composition, `onGloballyPositioned` writing state that moves a sibling (a custom `Layout` or `Modifier.layout` places both), `BoxWithConstraints` or `SubcomposeLayout` inside a list item or a tile, lazy items without `key` and `contentType`, and an effect or flow collection per item. A claim of a gain or a regression comes from `tools/run/android trace`, not from reading the code.

Review prompt: [review.md](review.md) instead of uiux's. Verification: `tools/build/gradle :desktopApp:recordRoborazziJvm`, then `tools/test/verify <own paths>`; each changed snapshot checked against its scenario and the previous line of `client/apps/desktop/snapshots.manifest`. A snapshot that moved with no change in your code is not recorded: record twice and compare bytes first, `snapshotStability` for the whole suite (`slopdocs/testbed/render.md`); the usual causes are a clock, a seed, a looping animation, an image load order. A before|after pair that looks identical means the render missed the change or the change is not visual, say which. A state whose image was not opened is reported as unverified. Result pick: before from the store blob of the previous manifest line (`unsynced/snapshots/blobs/<first two hex>/<sha>.png`), after from the new snapshot. After "ок": commit with the manifest per CLAUDE.md, explore file to `unsynced/design/explore-archive/`.
