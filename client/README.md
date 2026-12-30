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

Add a language. Create `values-<code>/strings.xml` in four modules: `ui/screens`, `ui/design`, `ui/card` (`src/commonMain/composeResources`) and `apps/android` (`src/main/res`). The Android language list follows the folders.

- Date order, the decimal mark and the thousands mark are strings too: `date_*`, `decimal_separator`, `tile_thousands_separator`.
- A string with a count is a `plurals`, even when English has one form.
- Add the language to `PluralForms` if `TranslationsTest` does not know it, to `MatrixAxes` of `TileTextFitTest`, and to the `TEXT` table of `server/internal/platform/linkpage.html`.

`TranslationsTest` checks names, arguments, plural forms and letters the font lacks. `TileTextFitTest` finds texts that do not fit a tile.

Exemplar: `client/ui/screens/src/jvmTest/kotlin/app/fresence/ui/app/TranslationsTest.kt`.

Cache recent values. `RecentCache<K, V>(capacity)` evicts the least recently used.
Exemplar: `client/ui/media/src/commonMain/kotlin/app/fresence/media/RecentCache.kt`, `client/ui/media/src/commonTest/kotlin/app/fresence/media/RecentCacheTest.kt`.

Write a ViewModel test. Extend `MainClockTest` (it parks the main dispatcher after the test) or use `runOnMainClock` for a compose test; build the ViewModel through `closing(...)` over a `SampleAgent(clock)`; `runCurrent()` after the build.
Exemplar: `client/ui/screens/src/jvmTest/kotlin/app/fresence/ui/app/MainClock.kt`, `client/ui/screens/src/jvmTest/kotlin/app/fresence/ui/rooms/InviteStateTest.kt`.

### Devices and services

Extension points of "Rules": a player, desktop, service, launcher or distribution Fresence does not know yet. Strip titles you would not publish, paths and your user name from anything recorded on your machine.

In this section paths are from the repository root: `go` runs there, `./gradlew` in `client/`. The Gradle tests of `:core` and `:desktopApp` build natives, so besides JDK 25, Go and the Android SDK they need the Rust toolchain of `client/engine/core/native` with the `x86_64-pc-windows-gnu` target and mingw-w64; the `extensions` job of `.github/workflows/public-ci.yml` installs exactly that.

#### Find what is missing

`fresence doctor` (Linux) lists the windows, players and games the running app has seen since it started, and the name it gave each. Things you hid from friends are left out.

1. Turn on Settings > Advanced > Local API.
2. Focus the window or play something.
3. Run `fresence doctor`, or `go run ./cli/fresence doctor` from a checkout.

For a player or window it does not know, it prints a JSON entry. Check `id`, `name` and `player` (`video` for a video player), then paste it into your local `apps.json` or, for everyone, into the catalog. Both are described below.

#### Add a player

1. Add an entry to `protocol/go/apps.json`, the catalog of known apps, sorted by `id`.
2. Run `go generate ./protocol/go` and commit the generated Kotlin.
3. Add the ids or sites to `MediaPlayersTest`.

| Field | Meaning |
|---|---|
| `id`, `name` | key of the entry and the name shown to friends |
| `player` | `music` or `video`: playback of this app is shared. Leave it out for an app that is no player |
| `music_only` | keeps back whatever a Windows session of this app does not report as music until the player is picked |
| `android` | package names |
| `desktop` | Linux: MPRIS bus name, `Identity` or `DesktopEntry`. Windows: exe name without `.exe` |
| `smtc` | the whole Windows `app_id` of a packaged app |
| `sites` | hosts |
| `mpris_prefix` | MPRIS name prefix of a player that is music even without an album |
| `player_contains` | part of the player name that tells a video service apart |
| `window_classes` | Linux window classes, in their exact case |
| `tile` | look of the app tile: `code`, `web`, `chat`, `game` or `music` |
| `tile_names` | names the app reports, when they do not start with `name` |

Ids are lower case, except window classes. A video service gets its own colours from a `VideoPlatform` entry named after its `id`.

Record the values while the player is playing. Linux:

```
busctl --user list | grep org.mpris
busctl --user get-property org.mpris.MediaPlayer2.<name> /org/mpris/MediaPlayer2 org.mpris.MediaPlayer2 Identity DesktopEntry
busctl --user --json=pretty get-property org.mpris.MediaPlayer2.<name> /org/mpris/MediaPlayer2 org.mpris.MediaPlayer2.Player Metadata
```

Android: `adb shell dumpsys media_session | grep package=`.

Windows: run `go run ./cli/fresence-helper` and type `{"id":1,"method":"MediaSessions"}`. Put the `app_id` and the expected name into `player_names` of `protocol/tests/testdata/vectors/collect_smtc.json`.

If Linux metadata is read wrong, copy the case `spotify playing` in `tracks` of `protocol/tests/testdata/vectors/collect_mpris.json`. Its `metadata` is the `data` of the last command above, keeping only values of type `s`, `as`, `x`, `t`, `i` or `o`.

```bash
./gradlew :core:test --tests '*collect.MediaPlayersTest' --tests '*SmtcSourceTest' --tests '*MprisSourceTest'
./gradlew :model:jvmTest --tests '*PlayerTableTest'
```

#### Add an app on your own computer

No build is needed. The desktop app reads `apps.json` from its config folder at start: `~/.config/fresence/apps.json` on Linux (`$XDG_CONFIG_HOME` if set), `%APPDATA%\fresence\apps.json` on Windows. It is a list of entries in the format above, in any order:

```json
[
  {"id": "my-editor", "name": "My Editor", "tile": "code", "window_classes": ["my-editor"]},
  {"id": "spotify", "name": "Music"}
]
```

- An entry with the `id` of a built-in app replaces only the fields it writes; `null` removes one. A new `id` needs a `name`.
- An id, site or window class written here is taken from the built-in app that had it.
- `name` replaces window names on Linux and media player names on Windows. `tile` changes the cards you see on this computer.
- One invalid entry makes the app ignore the whole file; `collect_local_apps_ignored` in its log says why.

On Linux `hyprctl -j activewindow` shows the `class` of a window. A class no entry names takes the `Name` of its `.desktop` entry.

#### Add a compositor

1. Implement `Compositor` in its own file in `linux/` of `:desktopApp`. A property is null where the compositor cannot do it.
2. Return null from `detect(env)` on any other desktop.
3. Add it to `compositorDetectors`. The order matters: a compositor's own protocol goes before one that many compositors speak.
4. In `CompositorContractTest` add the session variables and an unanswering instance to `listed()`, in the same order, and a case over recorded replies.

The first detector that matches answers everything but the active window. The active window comes from the first match whose `windows.open(scope)` delivers data within a second, and is chosen again when that source fails.

A window source keeps its connection in `scope`. `window()` returns only after data has arrived, with null when nothing has focus, and throws when the connection failed. When the compositor does not answer, `window()` throws or does not return, `screenLock` throws, the other queries return null and `windowWatch` reports the window as shown.

Window classes are named in `protocol/go/apps.json`. The text of an autostart hint goes beside `settings_autostart_hyprland` in `values` and `values-ru` of `:screens`.

Record the replies your class parses into `client/apps/desktop/src/test/resources/<name>/`, as `hyprland/` does (`hyprctl -j activewindow` is `activewindow.json`).

```bash
./gradlew :desktopApp:test --tests '*CompositorContractTest'
```

Exemplar: `client/apps/desktop/src/main/kotlin/app/fresence/desktop/linux/Hyprland.kt`.

#### Add an accent colour source

1. In its own file in `linux/` or `windows/` of `:desktopApp`, write a function that returns an `AccentSource`: a flow of the colour now and after every change, null while there is none. For a file or a registry key use `polledAccent { read() }`; a throwing read keeps the last colour.
2. List it in `accent` of `capabilitiesOf` (`os/OsCapabilities.kt`). The earlier source wins while it has a colour.
3. Test it over a temporary file or a private D-Bus, without the program installed.

```bash
./gradlew :desktopApp:test --tests '*Accent*Test'
```

Exemplar: `client/apps/desktop/src/main/kotlin/app/fresence/desktop/linux/IllogicalImpulseAccent.kt`.

#### Add a cover source

1. Create `<Name>Covers.kt` beside `Covers.kt` with two functions: `search<Name>`, a `CoverSearch`, and `decode<Name>(body, query)`, which returns the https URL of the first result that passes `query.matches(artists, title)`, or null.
2. Add `::search<Name>` to `searches` of `CoverResolver`. The first catalog with a cover wins.
3. Name the service in `docs/e2ee.md`: it receives the artist and title of what people play.
4. Add cases to `protocol/tests/testdata/vectors/collect_cover.json`, with the reply of the search URL as `body`, and a `"<name>"` branch in `CoversTest.coverLookupsMatchTheSharedVectors`.

`fetch(endpoint, params)` is a GET without a key or headers. It throws when the catalog cannot be asked.

```bash
./gradlew :core:test --tests '*CoversTest'
```

Exemplar: `client/engine/core/src/main/kotlin/app/fresence/client/catalog/ItunesCovers.kt`.

#### Add a game launcher

1. Add `GAME_SOURCE_<NAME>` to `enum GameSource` in `protocol/protobuf/proto/fresence/content/v1/state.proto`. The Gradle build generates the Kotlin.
2. Create a package beside `steam/` with a `GameSource` (declared in `DesktopCollector.kt`). `game()` returns the running `Game` with `name`, `id`, `started_at` and an https `art`, or null when nothing runs.
3. List it in `gameSources` of each system it runs on, in `capabilitiesOf` (`os/OsCapabilities.kt` of `:desktopApp`). The game started last wins.
4. Test the parsers over `protocol/tests/testdata/vectors/collect_<name>.json`, read with `readVectors`.

Record the files your reader parses and, while a game runs, its command line: `tr '\0' '\n' < /proc/<pid>/cmdline`.

```bash
./gradlew :desktopApp:test --tests '*<Name>GamesTest'
```

Exemplar: `client/apps/desktop/src/main/kotlin/app/fresence/desktop/steam/SteamGames.kt`.

#### Add a distribution

1. Create `packaging/<distro>/` with the package recipe. The package installs `fresence-desktop-linux-amd64.tar.gz` and the third-party notices outside `$HOME`, so the app leaves updates to the package manager.
2. Add an executable `update.sh <tag> <checksums.txt>` that rewrites the recipe to that release and prints only the commit subject. The release job runs every `packaging/*/update.sh`.
3. Build and install the package, run `update.sh` with the `checksums.txt` of the latest release and build again.

Exemplar: `packaging/arch/PKGBUILD`, `packaging/arch/update.sh`.

#### Add a tile of your own

No build is needed. In the card editor open "Make your own" and either connect an agent on your computer, or choose "No agent at hand, through a chat" and use "Paste the answer" with the text of `tile.js` on the clipboard, `source.js` below it when there is one. The app checks the tile in every size and says what is wrong.

A tile is a JavaScript program, `tile.js`, with `source.js` beside it when it reads data. The format is described in [guide.md](engine/core/src/main/resources/app/fresence/client/tiles/guide.md); working ones are in `examples/` next to it, such as `coffee.js`, or `gpu.js` with `gpu.source.js`.

## Missing

Known gaps on Linux, each open to a patch:

- Autostart on sway, i3, niri and river: they skip `~/.config/autostart`, and only Hyprland answers `arrangeAutostart`.
- The active window outside Hyprland and wlr-foreign-toplevel (sway and other wlroots): COSMIC's own protocol, a KWin script on KDE, the Focused Window D-Bus extension on GNOME. In a Wayland session X11 through XWayland answers wrongly, so choose by `XDG_SESSION_TYPE` and compositor.
- aarch64: only x86_64 is built (`client/build-logic/src/main/kotlin/HostPlatform.kt`, `packaging/install.sh`). musl does not run either.
- A shell or tmux that outlived a Hyprland restart passes the old instance signature, and the app finds no socket.
- Non-reparenting WMs (i3, bspwm, dwm) show a gray window; `_JAVA_AWT_WM_NONREPARENTING=1` is not checked on the bundled JDK.
- With the POSIX locale, Cyrillic in command arguments is corrupted.
- Not looked at: Snap, the tray flyout on sway, niri and river.
