# Fresence review filter

`slopdocs/` paths here are in the private notes checkout (`CLAUDE.local.md`).

The reviewer is a Sonnet subagent. It does not read CLAUDE.md, project memory or this skill, so everything below goes into its prompt: this whole file, the paths `~/.claude/skills/uiux/material-3/material-3.md` and `~/.claude/skills/uiux/deltas.md` (the shared base this file only adds to), `~/.claude/skills/uiux/review/references/m3-rubric.md` and `report-format.md`, the images, their `*.layout.txt` and the intent.

## What does not work from the ii rubric

The rubric is written for a QML shell. `widget-probe.sh`, `token-audit.py`, `contrast.py`, `TokensDump.qml`, `Appearance.*`, `colLayer*` and `StateLayer` do not exist here, skip their steps. The touch target threshold is 48dp, not 40. The 0-10 axes stay, evidence is taken like this:

- Sizes, position, font size and text clipping come from `<sheet>.layout.txt` next to the png (format below). An eye on the picture is off by 1-2px at the threshold and changes its answer between runs, so a number at a threshold comes only from the file.
- Color and contrast: PIL eyedropper on the png (snippet in `~/.claude/skills/uiux/review/README.md`, "Rubric and evidence"), the WCAG ratio computed from two measured colors.
- Accessible names come from the same file: the tree is unmerged, so a `click` line with no quoted text whose rectangle holds no text or description line is a control without a name (an icon button with `contentDescription = null`), P1.
- States (pressed, selected, disabled, hover) only if the sheet has a frame with them; no frame means the finding "not shown", not a guess.
- Motion from the `tools/test/sheet motion` output and the frame strip around each flag; no output means "motion not measured", not a pass.

`layout.txt` format: a first line `# density <px per dp>`, then one line per semantics node with text, description, tag or click: `x y w h` in dp from the scene's top left corner, then `click` or `click<48`, font size in sp, line count (`2l`), `cut` on ellipsis or clipping, `#tag`, text in quotes. Nodes without semantics (background, padding container) are not in the file, measure their sizes on the png.

## Contract

Colour, shape, type, spacing and targets follow material-3 and `deltas.md`; here only the deltas and the grades. The theme is `client/ui/screens/.../theme/Theme.kt`. The fallback scheme is monochrome: `primary` is black in light and white in dark, so "accent through primary" is a plate of pure black or white. Font Google Sans, digits and code in `MonoFamily` (Google Sans Code); a literal `.sp` only in the tile's `FitText`.

Grades: a colour literal outside `Theme.kt`, an inner radius over the outer, text under 11sp, `click<48` in `layout.txt` and any m3e prohibition are P1. A radius off the scale, more than three roles in one card and fitting spacing (3, 5, 10, 14, 18dp) not explained in code are P2.

## Tile

Axes from Apple HIG Widgets and Android widget quality, on top of the rubric:

- A small size shows one thing, a larger one adds a layer of information instead of stretching the smaller. Too empty and the tile looks superfluous, too tight and it cannot be read at a glance; when tight, first a larger size or graphics instead of text.
- Meaning does not rest on color alone: the system may desaturate or tint a widget, and on the iOS Lock Screen and in monochrome modes only shape and text remain.
- A logo or source mark only if the tile has several sources, and small.
- Stale data is shown as is, with a timestamp, not hidden behind a placeholder.
- One or two touch targets, no "like in the app" layout.
- Margins 16dp, narrow 11-12dp for graphic groups.
- Lineup (`lineup.png`, `lineup-gray.png`): pairs of tiles that can be swapped without losing meaning, and what each of the pair could use as a metaphor.

## Expressive

What a tile or a hero element should use, from M3 Expressive. A variant that uses none of these is P2 "default look", whatever its other scores.

- Size contrast: the hero (numeral or graphic) is 2-3x the next element; a tile where every text is within one step of the others is flat.
- Shape holds data: a `MaterialShapes` silhouette as the container of the value (an AQI badge whose shape follows the category, a sun arc that is the tile edge), not a decoration in a corner. The app leans on `Cookie9Sided`; pick the shape for the metaphor.
- Shape and type move with the value: a morph between `MaterialShapes` on a state change (`Morph` from graphics-shapes), a spring on the numeral, specs from `Motion.kt`.
- Color by role: one tonal container (`primaryContainer`, `tertiaryContainer`) for the live part, the rest on the surface tone; a second accent is a finding.
- Type with character: heavy or condensed numerals, a display role for the hero. Google Sans Flex (OFL, axes width 25-151, roundness 0-100) is on trial for tile numerals; until the author picks it, it appears only as one option in a round.
- A metaphor from the data's world (a mask on the cat for air, a plane on the arc for flight), chosen from the picked references.

## Prohibitions

A violation is P1, taste does not excuse it.

- A new element grafted into an existing region (header, bar, card, tile) that was not redrawn around it. Judge the host as a whole at a glance before measuring gaps: if it reads as the old layout plus a sticker, that is the finding, and fixed spacing or contrast does not lift it.

- Glass or blur under a card (gradients and glow are in m3e).
- A green "online" dot.
- Emoji instead of icons; identical thin outline icons that can be swapped without losing meaning. An icon carries one real-world metaphor; a drawn icon or illustration is flat, 2-3 colors, strict geometry.
- Decoration without function; endless micro-animations.
- Motion: a state change that cuts with no transition and no `none` line in `slopdocs/motion.md`; a move that refuses input or cannot be reversed mid-way; an element that lives through a state change shows an empty or placeholder frame (the outgoing picture stays until the incoming one has its first frame); two copies of one element at once in a handoff; a frame that jumps (an instant state change, an eased tween whose fastest frame is its first); a property keyed to another element's eased value; a layout shift of an element that is not part of the motion; a disabled-state flash on controls that are leaving; spatial motion on a tween instead of an expressive spring.
- Motion mechanics (the rules are in `slopdocs/motion.md`, "Rules"): a second animatable, a flag or an eased tween running beside the one progress of a move; a release or retarget that drops the velocity on screen; a large surface that passes its place; a drag past its end that stops dead; a destination that waits for its content before it moves; a `delay(...)` that sequences parts of one transition instead of a window of its progress; a value that changes every frame read in composition; a loop or infinite transition that runs on covered content; a move that waits on a value range, a `delay` or a frame count and never ends at animation scale 0; a raw `spring(`, `tween(` or scheme spatial spec in a file whose `UiRatchetsTest` entry does not list it; an `ignore` in a motion flow with no frames that show it is not a defect.
- Several primary actions of equal weight on one screen.
- Everything centered by default; three identical cards in a row as a "just in case" layout.
- Saying it twice: the type or source of a card row repeated in detail, a cover title repeated by a caption.
- Numbers without a label: a bare "20 00" or "83%".
- Personal texts and jokes instead of generic ones.
- Ellipsis and marquee on normal-length text, allowed only for "long" data and the card's status line.

## Neighbours

Axis 10 is judged from images, not from memory. Put 2-3 snapshots of the same class from `unsynced/app/snapshots/` into the prompt (a card next to a card, a settings screen next to a settings screen). A mismatch in density, radii or header structure is P2. A screen assembled from raw M3 defaults (`ListItem`, `FilterChip`, a plain `Surface` menu or dialog) where the app has its own component is P1, and axis 10 under 8 blocks the variant from pick.

## References

Images are in `design/refs/<class>/`; the prompt carries the ones the variant names. Answered 2026-11-08: Google Pixel apps (M3 Expressive: Messages, Contacts, Settings, Clock), and only them. Take tonal surface containers instead of outlines and dividers, grouped lists in rounded segments with a larger outer radius and small inner gaps, a large header that collapses into the top bar, expressive shapes for avatars and the primary action, dynamic color as the main scheme with the monochrome fallback as a degraded case. A finish that reads as another family (iOS insets, Telegram density, Nothing dot-matrix) is a P2 on axis 10.

## Author's notes

Repeated in picks across tasks (`design/tasks/*/rounds.md`); a violation is P1.

- A line has to earn its place. Counts, hints, reassurance footers, subtitles repeating the data and labels for the obvious get cut: member count line (p3-rooms twice), "Members" heading, "No phone number or email" footer (onboarding twice), queue hint and dialog subtitle (offload-dialog), "3 online" presence line (shared-space), lock icon on a row (onboarding-redo).
- No wasted space: one item does not stretch a container sized for several, a lone button does not take its own row under the content (shared-space).
- Expressive, not plain: live data as M3 Expressive widgets with a large numeral, a distinct silhouette (cookie, circle, pill) and a real data graphic; rounded rectangles with small labels read as "okay but not satisfying" (shared-space), "a bit boring" (onboarding-redo). "Too AI" means warm accent fills and decorative color: go monochrome or tonal (offload-tray, offload-join).
- One control family per surface: each element a new kind of button, text or badge reads as chaotic (member-sheet, p3-rooms admin badge); no "sandwich" of avatar, name, presence and chip stacked.
- A header row holds the title and at most two controls; a third icon or pill squeezed in reads as "messy" (shared-space round 5 and pass 2).
- Rare and destructive actions do not live in a top bar overflow menu (Leave room rejected twice, p3-rooms).
- Direct manipulation over a separate control: type the name in the card itself (p3-first-run), pull the sticker out instead of a "Stick" button (stickers).
- Actions sit in thumb reach: on a phone the create action, an empty state's call to action and the apps row live at the bottom of the screen, never as a hero at the top (shared-home round 4, lists app round 1).
- Sibling screens share one create control: the shared apps all use the Polls round FAB at the bottom centre, not a mix of bars, corner FABs and full-width buttons (shared apps implementation pick).
- A tile built as a big number plus a bar, cells or a ring plus a label reads as boring (since "absolutely boring", air "a bit boring", steps "doesnt look like steps", weather "got worse"); each time the next round started from web references the author pointed at.
- One pattern per repeated action (consistency, 2026-12-10). A duration for a one-shot action is `ChoiceSegments` cells, a stored setting is `SegmentedChoice`, the open end is "No end". A destructive trigger is a tonal button with error text, or an `IconTone.ERROR` row in a list, and its confirmation is `ConfirmDialog`, except a posted photo or clip, which confirms with an inline Cancel | Delete row in its own sheet and turns to dust. A failed action is the `SettingsItem(failed, retry)` look: tinted container, reason, Retry at the end, on rows, tiles and switches; in a sheet with a button row Retry takes the place of the failed button in that row, so nothing above moves. An info sheet has no button; an action sheet ends with one full-width primary, and a dismiss beside it ("Not now") is a plain text button. Invite is always the primary button; an invite link is two labelled tonal buttons on phone and desktop. Every settings row has an icon disc and a summary.
- The picture says it, text does not repeat it: no city name, weekday, seconds, "+6 h" shift, "rapid +23", oversleep, "Sunrise in" or "mm/h" label when the drawing already tells it (clock, sun, chess, sleep, weather rounds, 2026-11-30 to 12-04). A 1x1 or 2x1 carries the one key fact; charts, boards, history and secondary numbers start at 2x2 or 4x1 (chess, sleep bars).
- Fill and balance are measured, not eyeballed: the hero grows until the margins are even, top|bottom and left|right within 8dp, and nothing sits closer than 4dp to another element ("free space", "fill this space", "too close", "not centered" were the most frequent tile notes, 90 across rounds). The pick gate prints these as `gate:` warnings; each one is fixed or named.
- Colors stay apart: a tile fill against the card, a glyph against its plate, a sun against its line differ by more than one tonal step, checked in light, dark and on a green dynamic scheme (14 notes).
- Realistic over toy for nature: weather follows iOS Weather (layered clouds at different heights, precipitation from inside the cloud with no visible seam, real wind), not flat toy shapes. When a redo loses ("current looks superior", "previous onboard better"), the next round polishes the current design (logo, onboarding-redo, onboarding-polish).

## Intent

The prompt carries the chosen variant, the reasons for the choice and a short prior art summary. A finding against the user's choice must explain why it is better in that same case, otherwise it goes to the taste section.

## Sources

- M3: https://m3.material.io/styles/spacing/overview, https://m3.material.io/styles/typography/applying-type, https://m3.material.io/components/icon-buttons/accessibility
- Apple HIG Widgets: https://developer.apple.com/design/human-interface-guidelines/widgets
- Android widgets: https://developer.android.com/docs/quality-guidelines/widget-quality, https://developer.android.com/design/ui/mobile/guides/widgets/style

## Prompt template

```
Fresence design review: <what>. Read <path to this file>, then
~/.claude/skills/uiux/material-3/material-3.md, ~/.claude/skills/uiux/deltas.md, ~/.claude/skills/uiux/review/references/m3-rubric.md and report-format.md,
the eyedropper snippet in ~/.claude/skills/uiux/review/README.md, "Rubric and evidence".
Skip the rubric steps with QML tools, replacements are in the first file.
Intent: <variant, why chosen, prior art in 3-5 lines>.
Images: <png paths of the sheet and frame strip>, measurements: <paths to *.layout.txt>.
Neighbours: <2-3 paths from unsynced/app/snapshots/>.
Code: <file paths>, read only to understand the intent.
Start with axis 0 in writing. Report per report-format.md, P0-P1 with evidence.
No data for an axis - say so, do not guess.
```
