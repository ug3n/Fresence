# Fresence client

The Compose Multiplatform client of Fresence: Android, Linux and Windows desktop, and a web demo. This file is the map; each module has a README of its own.

## Modules

Dependencies point one way: `:design` and `:core` use `:model`; `:media` uses `:design`; `:card` uses `:media`; `:screens` uses `:card`; `:demo` uses `:screens`. The apps use `:core` and `:screens`; `:desktopRender` uses `:desktopApp`.

- `:model` wire messages, the `Agent` interface, `AppModel` and the pure functions every client shares.
- `:core` the JVM engine behind `Agent`: network, storage, keys, sync.
- `:design` theme, motion tokens, gestures, shared wrappers.
- `:media` the media object behind photos and clips.
- `:card` card tiles, the grid, the media stage and viewer.
- `:screens` screens, ViewModels, `AppGraph`.
- `:demo` an in-memory `Agent` and sample data for previews, tests and the web demo.
- `:androidApp`, `:desktopApp`, `:webDemo` the apps. `:desktopRender` mockups and audit scenes that draw product code.
- `:architecture` source-scanning rules and ratchets; `:baselineprofile` and `:watchdog` support the Android build and the tests.

Package roots follow modules: `app.fresence.model` and `app.fresence.protocol` in `:model`, `app.fresence.client` in `:core`, `uikit`, `media`, `card`, `ui`, `demo` and `desktop` under `app.fresence`.

## Entry points

- Desktop: `Main.kt` in `:desktopApp`. Android: `FresenceApplication` in `:androidApp`.
- The UI root is `Shell` in `ui/app` of `:screens`; routes are `HomeRoute.kt` next to it, `PageStack.kt` only animates the Nav3 back stack.
- The engine is `Core` in `:core`.
- Tiles outside the app, in a shell or bar: [apps/desktop/shell/surface.md](apps/desktop/shell/surface.md).

A call goes from a method of `Agent` (declared per concern in `model/Capabilities.kt` of `:model`) to its implementation in `Core`, then to `client/rpc`, which talks to the server.

## Commands

Run from this directory. A stock build talks to `fresence.ug3n.com`; for another server give the app its address, or build it in with `-PserverOrigin=<url>` (`:androidApp:assembleDev`) or start the desktop JVM with `-Dfresence.origin=<url>`.

```
./gradlew :architecture:test
./gradlew :screens:jvmTest --tests '*RoomsState*'
./gradlew :desktopApp:compileKotlin
./gradlew :androidApp:assembleDebug
```

## Dependencies

Gradle checks every artifact against `gradle/verification-metadata.xml` (sha256), so a new or bumped dependency fails the build until the file records it. Write it with an empty Gradle home, a warm cache skips parent POMs:

```
export GRADLE_USER_HOME=$(mktemp -d)
write="--write-verification-metadata sha256 --no-configuration-cache"
./gradlew $write help
./gradlew $write :androidApp:assembleGithubRelease :androidApp:assembleDebug :androidApp:assembleDev :androidApp:verifyDistribution :androidApp:lintVitalGithubRelease :androidApp:lintVitalPlayRelease :screens:lintAndroidMain :desktopApp:createDistributable :webDemo:wasmJsBrowserDistribution
```

`:desktopApp:trainAotCache` needs a display, or `xvfb-run -a`. Gradle only adds entries, remove stale ones by hand. A Compose, skiko, javacpp or ffmpeg bump also needs a write run on Windows, merged into the file. An AGP, Node or Binaryen bump also needs the hashes of its Windows artifacts, checked against the publisher's checksums.

## Tests

- Plain JVM state and phase tests first: a phase is a sealed type with a pure `on(event)`, covered by a table test.
- Compose UI tests on the JVM (`jvmTest` of `:screens`, `:card`, `:design`), with seeded chaos runs through `Twitchy` and frame checks from `FrameChecks`.
- Contract tests in `:core` run each capability interface against `Core` and `SampleAgent`.
- Roborazzi snapshots in `:desktopApp`.
- `:architecture` fails the build on a rule break and holds ratchets that only fall.

## Naming

- `Screen`: a routed full-screen composable. `Page`: a page of a pager or a `HomeRoute` entry shown by `PageStack`. `Sheet`: a modal bottom sheet or dialog. `Panel`: an inline region of a larger screen.
- `*State` holds UI state and is the lifecycle owner (a `UiViewModel`); `*UiState` is its immutable state.
- A file is named after what it holds. `Common`, `Types`, `Helper` and `Utils` are not new file names; `:architecture` rejects them.
- A package belongs to one module and sits under that module's root. A package root keeps at most 15 files and a sub-package at most 40; `:architecture` holds today's counts as the ceiling.
- Sample data lives in `:demo`, not in a `:screens` main source set.

## Shape

`Agent` is the only surface the UI sees. A screen is a `UiViewModel` plus a stateless content composable: the ViewModel reads one slice of the model, owns the state and the work, the composable renders `state` and calls `events`. A state with phases is a sealed type changed only by a pure `on(event)`.

## Rules

- State has one owner. A value is not copied between a composable and its ViewModel, and a flag does not sit beside a sealed phase that should carry it.
- A ViewModel extends `UiViewModel` and is made through `viewModelOf` from the `AppGraph` factory. No `Holder`, no `retain`, no `Agent` call or snapshot write inside a composable.
- Names: the ViewModel is `XState`, its immutable state `XUiState`, the stateless composable `XContent(ui, events)`, which takes no ViewModel and no `Agent`. The stateful composable that takes the ViewModel, collects `uiState` and calls the content is `XPage(state)` for a route of settings, the editor and the rooms list (the majority, about 10) and `XScreen(state)` for rooms home, the room page, security, link device and the packs screen. A new route takes `XPage`. Exceptions: `ReportsScreen`, `ReportScreen` and `EnergyScreen` take no ViewModel, `HomeScreen` is private in `Shell.kt` and holds the routes.
- A ViewModel takes the smallest capability interface of `:model` (`Capabilities.kt`, each extends `ModelSource`), not `Agent`.
- A phase is a sealed type with a pure `on(event)`; every edge is in a table test, and a chaos or sandbox test asserts every move it makes is an edge.
- A wait is a signal, not a `delay` or a frame count: `awaitDrawn`, `awaitUntil`, `awaitSteadyFrames`, or a `Signal` raised by the thing waited for (`Signals.kt`).
- A press is `PressSurface` for a surface and `Pressable` or `Modifier.pressable` for bare content, not `clickable`. A control that keeps its color under the mouse passes `hover = false`.
- Dialogs, sheets, notices and the report layer mount through `OverlayHost`, one layer order.
- A bounded cache of recent values is `RecentCache`.
- Ratchets only fall (`UiRatchetsTest`, `StructureRulesTest`, the ceilings of `ArchRulesTest` whose rules fail the build above them, the `detekt-baseline.xml` of each module). A new suppression or baseline entry means the code changes instead; lower a ceiling when the code it counted is deleted.
- ViewModel tests extend `MainClockTest` or run in `runOnMainClock`, and wrap every ViewModel in `closing(vm)` so tickers stop with the test.
- A log or error text is Latin script with a snake_case `domain_what_happened` event.
- The desktop app picks its operating system once, in `capabilitiesOf` (`OsCapabilities.kt` of `:desktopApp`). What differs between systems is a small capability interface with one implementation per system in `linux/` and `windows/`, without default bodies; a system that lacks a capability says so there.
- What differs between people's machines is an extension point: a music player, a game launcher (Steam today, Epic Games next), a compositor, a distribution, an architecture, a cover or weather source, a chess site, a browser. A new one is one file behind a small interface or one entry in a table, plus one line where they are listed.
  - The interface speaks the app's words (`GameSource.game()`), never the vendor's. The vendor's name, ids, paths and formats stay in its own file or package; shared code has no `if (steam)`.
  - One that is absent or fails gives "nothing", logs it and leaves the others working. An unknown one behaves like none, it does not crash.
  - Its test runs on a recorded reply (`protocol/tests/testdata/vectors`, `src/test/resources`), so a reviewer without that program can check the patch.
  - The second of a kind makes the interface and moves the first behind it. The first one alone needs no interface, only its own file.

## Recipes

Add a screen. A `XState : UiViewModel` over a capability interface and an immutable `XUiState` with an `XEvents` interface; a `val x = factory { XState(agent) }` entry in `AppGraph`; `XPage(state)` collects `uiState` and calls `XContent(ui, remember(state) { state.events() })`; the route reads the state with `viewModelOf<XState>(graph.x)`. The state test is the one under "Write a ViewModel test".
Exemplar: `client/ui/screens/src/commonMain/kotlin/app/fresence/ui/settings/IntegrationKeysState.kt`, `client/ui/screens/src/commonMain/kotlin/app/fresence/ui/settings/IntegrationsPage.kt`.

Add a capability method. Put it on the smallest interface of `Capabilities.kt` that already owns the concern, or a new interface extending `ModelSource` when none does; implement it in `Core` and in `SampleAgent`; a holder asks for the interface, never `Agent`.
Exemplar: `client/engine/model/src/commonMain/kotlin/app/fresence/model/Capabilities.kt`.

Add a phase. A sealed interface with one object or class per phase, events as a sealed type, `on` as a total `when`; a table test of every edge and the ones that must stay put. The ViewModel holds the phase in its `UiState`, never a flag beside it.
Exemplar: `client/ui/media/src/commonMain/kotlin/app/fresence/media/ViewerPhase.kt`, `client/ui/media/src/commonTest/kotlin/app/fresence/media/ViewerPhaseTest.kt`; in `:screens` `client/ui/screens/src/commonMain/kotlin/app/fresence/ui/rooms/PersonCardPhase.kt`, `client/ui/screens/src/jvmTest/kotlin/app/fresence/ui/rooms/CardPhaseTest.kt`.

Add a gesture. A touch gesture that owns the pointer is a `GesturePhase` driven by `Modifier.gestureOwner`; the arbitration with other gestures is the phase's edges, not a flag.
Exemplar: `client/ui/design/src/commonMain/kotlin/app/fresence/uikit/Gesture.kt`, `client/ui/design/src/jvmTest/kotlin/app/fresence/uikit/GestureOwnerTest.kt`; a user is `client/ui/design/src/commonMain/kotlin/app/fresence/uikit/PageScrubber.kt`, with `client/ui/screens/src/jvmTest/kotlin/app/fresence/ui/app/PageScrubberChaosTest.kt`.

Add a chaos test. A new or reworked gesture or phase gets a seeded `Twitchy` run on its screen that asserts frame checks and that every move is an edge of the phase.
Exemplar: `client/ui/screens/src/jvmTest/kotlin/app/fresence/ui/rooms/PersonCardChaosTest.kt`, with `client/ui/screens/src/jvmTest/kotlin/app/fresence/ui/app/TwitchyScreens.kt`.

Add a wait. Raise a `Signal` where the thing happens (`raisedWhen`, `raisesWhenLaidOut`) and await it; for a condition or a settle use `awaitUntil` and `awaitSteadyFrames` with a timeout.
Exemplar: `client/ui/design/src/commonMain/kotlin/app/fresence/uikit/Signals.kt`, `client/ui/design/src/jvmTest/kotlin/app/fresence/uikit/SignalsTest.kt`.

Add a pressable. `Pressable` from `:design` carries the press feedback and the disabled state; `clickable` is capped by a ratchet.
Exemplar: `client/ui/design/src/commonMain/kotlin/app/fresence/uikit/Pressable.kt`, `client/ui/design/src/jvmTest/kotlin/app/fresence/uikit/PressableTest.kt`.

Add an overlay. A dialog, sheet or notice goes into the matching slot of `OverlayLayers`; the host orders the layers.
Exemplar: `client/ui/screens/src/commonMain/kotlin/app/fresence/ui/layer/Overlays.kt`, `client/ui/screens/src/jvmTest/kotlin/app/fresence/ui/app/OverlayHostTest.kt`.

Add a cat scene. One file `<Act>Scene.kt` with a `catScene { }` of beats and one entry in `CatAct`; the seat it needs is a `SeatWish`, `reason = CatReason.CAME_ONLINE` keeps it for a friend who just came online, and `reach` is how far a paw or an ear goes to the side (`CatReachTest` measures it). The engine owns the quick leave, the 30 s cap and the return of what the cat moved; `CatScenesTest` checks every scene of the list. Play it from the debug panel, film it with `CatFilm`.
Exemplar: `client/ui/card/src/commonMain/kotlin/app/fresence/card/cat/TailScene.kt`, `client/ui/card/src/commonTest/kotlin/app/fresence/card/cat/CatScenesTest.kt`.

Add a language. `values-<code>/strings.xml` in `ui/screens`, `ui/design`, `ui/card` (`src/commonMain/composeResources`) and `apps/android` (`src/main/res`); the Android language list follows the folders. The order of a date, the decimal mark and the thousands mark are strings of the same files (`date_*`, `decimal_separator`, `tile_thousands_separator`). `TranslationsTest` finds the folders and checks names, arguments, plural forms and letters the font lacks; a language it does not know needs a row in `PluralForms`. Then a row in `MatrixAxes` of `TileTextFitTest`, which finds texts that do not fit a tile, and the `TEXT` table of `server/internal/platform/linkpage.html`. A string with a count of things is a `plurals`, also when English has one form.
Exemplar: `client/ui/screens/src/jvmTest/kotlin/app/fresence/ui/app/TranslationsTest.kt`.

Cache recent values. `RecentCache<K, V>(capacity)` evicts the least recently used.
Exemplar: `client/ui/media/src/commonMain/kotlin/app/fresence/media/RecentCache.kt`, `client/ui/media/src/commonTest/kotlin/app/fresence/media/RecentCacheTest.kt`.

Write a ViewModel test. Extend `MainClockTest` (it parks the main dispatcher after the test) or use `runOnMainClock` for a compose test; build the ViewModel through `closing(...)` over a `SampleAgent(clock)`; `runCurrent()` after the build.
Exemplar: `client/ui/screens/src/jvmTest/kotlin/app/fresence/ui/app/MainClock.kt`, `client/ui/screens/src/jvmTest/kotlin/app/fresence/ui/rooms/InviteStateTest.kt`.

### Devices and services

Extension points of "Rules": a player, desktop, service, launcher or distribution Fresence does not know yet. Strip titles you would not publish, paths and your user name from anything recorded on your machine.

In this section paths are from the repository root: `go` runs there, `./gradlew` in `client/`. The Gradle tests of `:core` and `:desktopApp` build natives, so besides JDK 25, Go and the Android SDK they need the Rust toolchain of `client/engine/core/native` with the `x86_64-pc-windows-gnu` target and mingw-w64; the `extensions` job of `.github/workflows/public-ci.yml` installs exactly that.

Find what is missing. `fresence doctor` (Linux) lists the windows, players and games the running app has seen since it started and how it named each. Turn on Settings > Advanced > Local API, focus the window or play something, then run `fresence doctor`, or `go run ./cli/fresence doctor` from a checkout. Under a player no entry matches, and under a window named only by its desktop entry or class, it prints a JSON entry: paste it into your local `apps.json` (below) or, for everyone, into the catalog, after checking `id`, `name` and `player` (`video` for a video player). Things you hid from friends are left out.

Add a player. One entry in `protocol/go/apps.json`, the catalog of known apps, sorted by `id`, then `go generate ./protocol/go` and commit the generated Kotlin. An entry has `id`, the display `name` and lower-case ids: `android` package names; `desktop` the MPRIS bus name, `Identity` or `DesktopEntry` on Linux, the exe name without `.exe` on Windows; `smtc` the whole Windows `app_id` of a packaged app; `sites` hosts. `player` is `music` or `video` and marks an app whose playback is shared, `mpris_prefix` is the MPRIS name prefix of a player that is music even without an album, `player_contains` is a part of the player name by which a video service is told apart, `tile` (`code`, `web`, `chat`, `game`, `music`) picks the app tile look for a window whose name starts with the words of `name`, or of `tile_names` when the app reports other names. `window_classes` are Linux window classes in their exact case. A video service gets its own colours on the tile from a `VideoPlatform` entry named after its `id`. A known app that is no player is an entry without `player`. Test: add the ids or sites to `MediaPlayersTest` (`./gradlew :core:test --tests '*collect.MediaPlayersTest'`); `PlayerTableTest` rejects a duplicate, empty or upper-case id (`./gradlew :model:jvmTest --tests '*PlayerTableTest'`).
Record with the player playing. Linux:

```
busctl --user list | grep org.mpris
busctl --user get-property org.mpris.MediaPlayer2.<name> /org/mpris/MediaPlayer2 org.mpris.MediaPlayer2 Identity DesktopEntry
busctl --user --json=pretty get-property org.mpris.MediaPlayer2.<name> /org/mpris/MediaPlayer2 org.mpris.MediaPlayer2.Player Metadata
```

Android: `adb shell dumpsys media_session | grep package=`. Windows: `go run ./cli/fresence-helper` from the repository root, then type `{"id":1,"method":"MediaSessions"}`; put the `app_id` and the expected name into `player_names` of `protocol/tests/testdata/vectors/collect_smtc.json` (`SmtcSourceTest`). If Linux metadata is read wrong, copy the case `spotify playing` in `tracks` of `protocol/tests/testdata/vectors/collect_mpris.json`: the `data` of the last command is its `metadata`, without values of a type other than `s`, `as`, `x`, `t`, `i`, `o` (`MprisSourceTest`).
Exemplar: `protocol/go/apps.json`, `client/engine/core/src/test/kotlin/app/fresence/client/collect/MediaPlayersTest.kt`.

Add an app on your own computer, without a build. The desktop app reads `apps.json` from its config folder at start: `~/.config/fresence/apps.json` on Linux (`$XDG_CONFIG_HOME` if set), `%APPDATA%\fresence\apps.json` on Windows. It is a list of entries in the format above, in any order:

```json
[
  {"id": "my-editor", "name": "My Editor", "tile": "code", "window_classes": ["my-editor"]},
  {"id": "spotify", "name": "Music"}
]
```

An entry with the `id` of a built-in app replaces only the fields it writes (`null` removes one), a new `id` needs a `name`, and an id, site or window class written here is taken from the built-in app that had it. If any entry is invalid the whole file is ignored and `collect_local_apps_ignored` in the app log says why. Restart the app after an edit. A `tile` picks the look of the cards you see on this computer. `name` replaces window names on Linux and media player names on Windows. On Linux `hyprctl -j activewindow` shows the `class` of a window; a class no entry names takes the `Name` of its `.desktop` entry.

Add a compositor. A class implementing `Compositor` in its own file of `linux/` in `:desktopApp`, answering every member (`windows` for the active window, window on a hidden workspace, screen lock, own window, screen geometry, XWayland scale, drops, autostart); a property is null where the compositor cannot do it. Its `detect(env)` returns null on any other desktop; list it in `compositorDetectors`, which is ordered, a compositor's own protocol before one that many compositors speak: the first match answers everything but the active window. That one is taken from the first match whose `windows.open(scope)` source delivers data within a second, and chosen again when the source fails. A source keeps its connection in `scope`; `window()` returns only after data arrived (null: nothing has focus) and throws when the connection failed. When nothing answers, `window()` and `screenLock` throw or `window()` does not return, the other queries return null and `windowWatch` reports the window shown. Window class to app name is `window_classes` of the app's entry in `protocol/go/apps.json` (see "Add a player"); the string of an autostart hint sits beside `settings_autostart_hyprland` in `values` and `values-ru` of `:screens`. Test: in `CompositorContractTest` add the session variables and an unanswering instance to `listed()` in list order, add a case over recorded replies (`./gradlew :desktopApp:test --tests '*CompositorContractTest'`). Record the replies your class parses into `client/apps/desktop/src/test/resources/<name>/`, as `hyprland/` does (`hyprctl -j activewindow` is `activewindow.json`).
Exemplar: `client/apps/desktop/src/main/kotlin/app/fresence/desktop/linux/Hyprland.kt`, `client/apps/desktop/src/test/kotlin/app/fresence/desktop/linux/CompositorContractTest.kt`.

Add a cover source. A file `<Name>Covers.kt` beside `Covers.kt` with `search<Name>`, a `CoverSearch`, and `decode<Name>(body, query)`, which returns the https URL of the first result that passes `query.matches(artists, title)`, or null. `fetch(endpoint, params)` is a GET without a key or headers and throws when the catalog cannot be asked. Add `::search<Name>` to `searches` of `CoverResolver`; the first catalog with a cover wins. The catalog receives the artist and title of what people play, so name the service in the patch: `docs/e2ee.md` lists them. Test: cases in `protocol/tests/testdata/vectors/collect_cover.json` and a `"<name>"` branch in `CoversTest.coverLookupsMatchTheSharedVectors` (`./gradlew :core:test --tests '*CoversTest'`). Record: `curl` the search URL and put the reply into `body`.
Exemplar: `client/engine/core/src/main/kotlin/app/fresence/client/catalog/ItunesCovers.kt`, `client/engine/core/src/test/kotlin/app/fresence/client/catalog/CoversTest.kt`.

Add a game launcher. A package beside `steam/` with a `GameSource` (declared in `DesktopCollector.kt`): `game()` returns the running `Game` with `name`, `id`, `started_at` and https `art`, or null when the launcher is absent or nothing runs. List it in `gameSources` of each system it runs on, in `capabilitiesOf` (`os/OsCapabilities.kt` of `:desktopApp`); the latest started game wins. It gets its own `GAME_SOURCE_<NAME>` in `enum GameSource` of `protocol/protobuf/proto/fresence/content/v1/state.proto`; the Gradle build generates the Kotlin. Test: the parsers over `protocol/tests/testdata/vectors/collect_<name>.json`, read with `readVectors` (`./gradlew :desktopApp:test --tests '*<Name>GamesTest'`). Record the files your reader parses and, while a game runs, its command line (`tr '\0' '\n' < /proc/<pid>/cmdline`).
Exemplar: `client/apps/desktop/src/main/kotlin/app/fresence/desktop/steam/SteamGames.kt`, `client/apps/desktop/src/test/kotlin/app/fresence/desktop/steam/SteamGamesTest.kt`.

Add a distribution. A folder `packaging/<distro>/` with the package recipe and an executable `update.sh <tag> <checksums.txt>`, which rewrites the recipe to that release and prints only the commit subject; the release job runs every `packaging/*/update.sh`. The package installs `fresence-desktop-linux-amd64.tar.gz` and the third-party notices outside `$HOME`, so the app leaves updates to the package manager. Test: build and install the package, run `update.sh` with the `checksums.txt` of the latest release, build again.
Exemplar: `packaging/arch/PKGBUILD`, `packaging/arch/update.sh`.

Add a tile of your own, without a build. A custom tile is a JavaScript program, `tile.js`, with `source.js` beside it when it reads data; `client/engine/core/src/main/resources/app/fresence/client/tiles/guide.md` is the format, `examples/` next to it holds working ones. In the card editor open "Make your own": either connect an agent on your computer, which reads the guide and puts the tile itself, or choose "No agent at hand, through a chat" and use "Paste the answer" with the text of `tile.js` on the clipboard, `source.js` below it when there is one. The app checks the program in every size and says what is wrong; no patch is needed.
Exemplar: `client/engine/core/src/main/resources/app/fresence/client/tiles/examples/coffee.js`; with a source, `gpu.js` and `gpu.source.js`.

## Missing

Known gaps on Linux, each open to a patch:

- Autostart on sway, i3, niri and river: they skip `~/.config/autostart`, and only Hyprland answers `arrangeAutostart`.
- The active window outside Hyprland and wlr-foreign-toplevel (sway and other wlroots): COSMIC's own protocol, a KWin script on KDE, the Focused Window D-Bus extension on GNOME. In a Wayland session X11 through XWayland answers wrongly, so choose by `XDG_SESSION_TYPE` and compositor.
- aarch64: only x86_64 is built (`client/build-logic/src/main/kotlin/HostPlatform.kt`, `packaging/install.sh`). musl does not run either.
- A shell or tmux that outlived a Hyprland restart passes the old instance signature, and the app finds no socket.
- Non-reparenting WMs (i3, bspwm, dwm) show a gray window; `_JAVA_AWT_WM_NONREPARENTING=1` is not checked on the bundled JDK.
- With the POSIX locale, Cyrillic in command arguments is corrupted.
- Not looked at: Snap, the tray flyout on sway, niri and river.
