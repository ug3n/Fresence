# ii by P3DROVFX

Ready wiring: one desktop widget per tile in the shell's Edit Mode, in both looks. The Rules of
[guide.md](../../guide.md) hold: name the files and that tiles are picked in Edit Mode, then wait. `<module>` is the
directory of guide.md. Paths below are from `~/.config/quickshell/ii`.

## Copy

Copy the contents of `files/` over the same paths, then replace `<module>` in the copied QML with the absolute path of
the module:

- `modules/ii/background/widgets/fresence/` (new folder)
- `modules/settings/configs/widgets/DesktopFresenceConfig.qml`

## Join

`modules/ii/background/widgets/WidgetsRegistry.qml`:

- beside the other imports: `import qs.modules.ii.background.widgets.fresence`;
- in `allWidgets`, the list of every widget: add `FresenceEntries.entries` to what is concatenated, as in
  `(builtinWidgets || []).concat(extensionWidgets || [], FresenceEntries.entries)`;
- first in `getWidgetMetadata(widgetId)`:

```qml
if (String(widgetId).startsWith(FresenceEntries.prefix))
    return FresenceEntries.entryFor(widgetId);
```

`modules/common/Config.qml`, inside `options.background.widgets`, beside `lockWidgetPositions`:

```qml
property JsonObject fresence: JsonObject {
    property string look: "fresence"
    property string motion: "calm"
}
```

`look` is what the user chose in the prompt: `"fresence"` (like Fresence) or `"shell"` (the style of the shell). The
settings page of a tile switches it. `apps/settingsApp/modules` is a link to `modules`; if it is a real folder here,
add the same object to its `common/Config.qml`.

## If the shell changed

`git log` of the shell past the `tested` commit of `shell.json` is no reason to rewrite. Check these and adapt only
what differs:

- `WidgetsRegistry` still has `allWidgets`, `getWidgetMetadata`, and entries with `widgetId`, `name`, `category`,
  `qmlPath`, `icon`, `description`, `configPage` (relative to `modules/settings/configs/`);
- `ExpressiveCardWidget` still has `designWidth`, `designHeight`, `showCard`, `cardColor`, `cardRadius`,
  `actionsEnabled`, and `AbstractBackgroundWidget` has `widgetInstance`, `renderScale`, `live`, `editModeActive`,
  `isPreview`;
- `WidgetColorScheme`, `Appearance.m3colors`, `Translation`, `GlobalStates.screenLocked`, `WidgetPageHeader`,
  `DesktopWidgetVisualOptions`, `ConfigSelectionArray` exist.

## Checks

Set `samples` in `fresence/FresenceEntries.qml` to `<module>/samples/rooms.json`, run "Checks" of guide.md in both
looks, set it back to `""`. Read the qs log for warnings that name a Fresence file. `Ignoring unresolvable import`
for the `file://` line is expected: the import works.

Tell the user how to add tiles: right click on the desktop, Edit layout (or Super+Shift+E), Widgets, category
Fresence near the end of the list. The widget list of the Settings app has fixed categories and does not show them.

## Removal

Leave this as `REMOVE.md` in the widget folder. Take the tiles off the desktop in Edit Mode first. Delete the two
paths under "Copy", undo the lines under "Join", delete `$XDG_STATE_HOME/fresence/shell.json` (the sizes of placed
tiles). The shell keeps placed tiles in `background.activeWidgets` (ids `fresence:...`) and the switches in
`background.widgets.fresence` of its `config.json`.
