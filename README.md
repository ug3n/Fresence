# Fresence

An app for a group of friends that shows who is online, what game they are in
and what they are listening to. Android, Linux and Windows.

I built it for a few friends of mine and spent a lot of time on the interface:
the animations, the small interactions, the look.

<p>
  <img src=".github/screenshots/android-room.png" width="280" alt="A room on Android">
  <img src=".github/screenshots/android-welcome.png" width="280" alt="The home screen on Android before the first friend joins">
</p>

![A room in the desktop app](.github/screenshots/desktop.png)

## Cards

Each person has a card made of tiles, such as the active window, the current
track, the Steam game, battery or a photo. You pick the tiles and arrange them.
People in your room see changes as they happen.

You can draw or type a sticker and put it on a friend's card. Photos and clips
expire. Incognito hides what you are doing.

## Custom tiles and integrations

- Custom tiles: in the card editor, open "Make your own" and connect a coding
  agent on your computer over MCP. It reads the tile guide and adds the tile.
  A tile is a JavaScript file, so you can also write it
  [by hand](client/README.md#devices-and-services).
- Scripts (Linux): `fresence set <name> <value>` puts a value on your card
  ([docs](docs/scripts.md)).
- Quickshell and other QML shells (Linux): friends' tiles can be desktop
  widgets. Settings > Advanced > Connect your shell gives you a prompt for your
  agent, which names the files it will change and waits for your answer
  ([docs](docs/scripts.md#friends-tiles-on-your-desktop)).
- Waybar: there is an [example script](docs/scripts.md#waybar) that shows how
  many friends are online.

## Rooms and privacy

You join a room with a link or a QR code from someone in it. An account is a set
of linked devices. There is no email or password, and no account recovery, so
link a second device with "Link a device" in Settings.

Cards, posts and photos are end-to-end encrypted with MLS (RFC 9420, OpenMLS).
The server sees who is in which room, who is online and how much is sent and
when, but not the content ([details](docs/e2ee.md)).

The [docs](docs/index.md) cover the [architecture](docs/architecture.md), the [encryption](docs/e2ee.md), the [protocol](docs/protocol.md), [scripts and status bars](docs/scripts.md), [self-hosting](docs/self-hosting.md) and [configuration](docs/configuration.md).

## Install

Builds are on [Releases](https://github.com/ug3n/Fresence/releases) and update themselves. A package installed by the system's package manager is updated by it instead.

- Android 12 or newer: install `fresence-android.apk`.
- Windows x86_64: run `fresence-windows-amd64-setup.exe`.
- Linux x86_64: `curl -fsSL https://raw.githubusercontent.com/ug3n/Fresence/master/packaging/install.sh | bash`. It needs `curl` or `wget`, OpenSSL 3 to check the release signature, and the X11, OpenGL and fontconfig libraries; on a Wayland compositor XWayland must be on. A desktop system normally has them; if not, install `libx11-6 libxext6 libxrender1 libxi6 libxtst6 libgl1 libfontconfig1` (Debian, Ubuntu) or `libX11 libXext libXrender libXi libXtst libglvnd-glx fontconfig` (Fedora).
- Arch Linux: add the repository to `~/.config/paru/paru.conf`, then `paru -Sy --pkgbuilds && paru -S fresence-bin`.

  ```ini
  [fresence]
  Url = https://github.com/ug3n/Fresence
  Path = packaging/arch
  ```

On Linux the card shows the active window under Hyprland, sway and other compositors with the wlr-foreign-toplevel protocol.

If a player, game or other app shows wrong or not at all on Linux, open it, turn on Settings > Advanced > Local API, run `fresence doctor` and paste the output into an [App not recognized](https://github.com/ug3n/Fresence/issues/new?template=unrecognized_app.yml) issue.

The apps talk to `fresence.ug3n.com` unless you give them another address. To run your own server see [server/README.md](server/README.md).

## What it does on your device

### Where it connects

- `fresence.ug3n.com` or your own server: rooms, cards, photos.
- `github.com`: `install.sh`, and app updates when your server's release mirror does not answer, see Updates below.
- Sentry: reports, see below.
- Android: Firebase Cloud Messaging for push.
- Android: `play.google.com`, for the art of the game you are playing, asked by its package name.
- Desktop: `connectivitycheck.gstatic.com` and `www.msftconnecttest.com`, over plain http, to tell whether the internet is reachable while the window is in view and you are not away.
- Cover art, desktop apps only: `api.music.yandex.net` and `itunes.apple.com`, searched by artist and title. With "Cover art lookup" off in Settings (on by default) neither is asked.
- Only for tiles that need them: `open-meteo.com` for weather (with no place set, `ipwho.is` or `ipapi.co` locate you by IP), `api.airvisual.com` for air quality with your IQAir key, `opendata.adsb.fi` for flights, `api.chess.com`, `store.steampowered.com` for game art, and the https address a custom tile of yours names.
- Pictures on cards load from where they are hosted, such as YouTube, Steam, Giphy or Unsplash.

### Reports

Release builds send crashes, app errors and session health to Sentry. App errors carry only a fixed list of log fields, without window titles, tracks or room names. In error text, links are cut to the host name, and email addresses and your home folder path are masked. With "Crash reports" off in Settings (on by default) nothing goes to Sentry unless you write feedback and send it. Feedback can carry the app log and a screenshot. A build you make yourself has no Sentry key.

### Autostart

- Linux: turns on after your first sign-in (`~/.config/autostart/fresence.desktop`). Turn it off with "Start on login" in Settings.
- Windows: the installer turns it on. Turn it off in Windows Settings > Apps > Startup.
- Android: the presence service starts after a reboot and after an update.

### Updates

The apps update when the server says their version is too old; they do not look for other new releases. With "Automatic updates" on in Settings (the default) the app then downloads the release from your server's mirror, or from GitHub if that fails, and installs it; off, it says an update is needed and downloads and installs only when you press. The apps and `install.sh` check the Ed25519 signature of a release before installing it, see [Verify a release](#verify-a-release). A package manager install is updated by the package manager and has no such toggle.

### Android permissions

- Internet and network state: talk to the server, notice when you are offline.
- Foreground service, run at boot, ignore battery optimizations: keep sharing your status while the app is closed.
- Notifications: show them.
- Usage access: which app is open.
- Notification access: what is playing. The app asks for no notification types.
- Camera: scan QR codes, take photos and clips. Microphone: sound of clips.
- Approximate location: the city of the weather and air tiles, read only when you press "Use my location" there. The system geocoder turns it into a city name.
- Vibrate: touch feedback.
- Activity recognition and Health Connect steps and sleep, also in the background: the steps and sleep tiles.
- Install packages: install its own update.

### Custom tiles

A custom tile is a JavaScript program. Friends get the part that draws it and its data, and it runs on their devices in a QuickJS engine that gives it no network, files or shell. The part that fetches the data stays on your devices. It may name one shell line, which runs with your rights on a computer and only after you approve its exact text on that computer; a changed line waits for a new approval.

### Local API

Off by default (Settings > Advanced > Local API). While on, programs on your computer can read friends' cards, add values to your card and press your tiles, through a Unix socket that only your user can open ([docs](docs/scripts.md)). Connecting a coding agent to make tiles is separate: an MCP server on `127.0.0.1` behind a token.

### Removal

- Linux: `rm -rf ~/.local/share/fresence ~/.local/bin/fresence ~/.local/bin/fresence-desktop ~/.local/share/applications/fresence.desktop ~/.config/autostart/fresence.desktop ~/.config/systemd/user/app-fresence@autostart.service.d ~/.config/systemd/user/graphical-session.target.wants/app-fresence@autostart.service ~/.local/share/bash-completion/completions/fresence ~/.local/share/fish/vendor_completions.d/fresence.fish`, then `update-desktop-database ~/.local/share/applications; sed -i '/^x-scheme-handler\/fresence=/d' ~/.config/mimeapps.list` to drop the `fresence://` links. Settings and account data stay in `~/.config/fresence`, `~/.local/state/fresence` and `~/.cache/fresence`; delete them too for a clean removal. The key to the local data stays in your system keyring if you have one.
- Arch: `paru -R fresence-bin`, then `rm -rf ~/.config/autostart/fresence.desktop ~/.config/systemd/user/app-fresence@autostart.service.d ~/.config/systemd/user/graphical-session.target.wants/app-fresence@autostart.service` and delete the settings folders above.
- Windows: uninstall from Settings > Apps. Settings and account data stay in `%APPDATA%\fresence` and `%LOCALAPPDATA%\fresence`.
- Android: uninstall the app.

## Layout

- [client/](client/README.md) - the Compose Multiplatform client: Android, Linux and Windows apps, web demo.
- [cli/](cli/README.md) - the `fresence` command and a Windows helper.
- `packaging/` - `install.sh`, the Windows installer, distribution packages.
- [server/](server/README.md) - the Go server.
- [protocol/](protocol/README.md) - what clients and the server say to each other, and the rules both check.
- [docs/](docs/index.md) - the documentation site.
- `tools/` - builds, test beds, checks.

## Build

You need Go (version in `go.mod`), JDK 25 and Rust (rustup picks the version in `client/engine/core/native/rust-toolchain.toml`); the APK also needs the Android SDK with NDK r28c. No secret is required: a build without them has push and crash reports off, and its release APK is unsigned.

```bash
go build ./cli/... ./protocol/... ./server/...
cd client && ./gradlew :androidApp:assembleGithubRelease :desktopApp:compileKotlin
```

Tests, from the repository root (the server tests need Docker):

```bash
go test ./cli/... ./protocol/... ./server/...
cd client && ./gradlew :model:jvmTest :core:test
```

Gradle output goes to `unsynced/app/build`.

## Verify a release

Each release has `checksums.txt` and `checksums.txt.sig`, an Ed25519 signature over it. The public key is the one the apps and `install.sh` check against (`RELEASE_PUBLIC_KEY_B64` in `client/engine/core/src/main/kotlin/app/fresence/client/selfupdate/ReleaseUpdater.kt`). Save it as `release.pem`:

```
-----BEGIN PUBLIC KEY-----
MCowBQYDK2VwAyEANjwJv7b0UNifT19wenVYSLlJQgBcWCUlU7v4Z4iLUrw=
-----END PUBLIC KEY-----
```

```bash
openssl pkeyutl -verify -pubin -inkey release.pem -rawin -in checksums.txt -sigfile checksums.txt.sig
sha256sum -c --ignore-missing checksums.txt
```

The `release` line of `checksums.txt` names the release it was signed for.

The Android APK is signed with one certificate. `apksigner verify --print-certs fresence-android.apk` should print this SHA-256 digest:

```
68bcde40f9550457076d04bb9a9f1c2948e2353ee9f5cd1cb10a96790a77aa7f
```

Every asset except the `mpl-sources` archive also has a build provenance attestation, which ties the file to the commit and workflow run that built it:

```bash
gh attestation verify fresence-android.apk --repo ug3n/Fresence
```

The Android APK can be rebuilt from the tag in a pinned container and compared entry by entry (git, unzip and Docker):

```bash
git clone --branch v1.2.3 https://github.com/ug3n/Fresence && cd Fresence
client/release/reproducible/verify.sh v1.2.3 ../fresence-android.apk
```

`equal <n> entries` means the APK is the source of the tag. Details are in [client/release/reproducible/](client/release/reproducible/README.md).

## Plans

Next is getting Fresence to work well for groups other than my own, then a
public release on Google Play. There is no iOS or macOS app yet.

## Other clients

You can build your own client. The [protocol](docs/protocol.md) is documented,
and the code is AGPL-3.0, so a fork or a port has to publish its source. The
[App Store permission](LICENSE-APP-STORE.md) covers forks and ports too.

Develop against [your own server](server/README.md). If you want your client to
use `fresence.ug3n.com`, open an issue first. The protocol may still change.

## Contributing

See [CONTRIBUTING.md](CONTRIBUTING.md). Security reports: [SECURITY.md](SECURITY.md).

## License

AGPL-3.0-only, see [LICENSE](LICENSE), with a [permission](LICENSE-APP-STORE.md) to distribute through the App Store. The Android build depends on Firebase Cloud Messaging and Google Play services, which are proprietary.
