# Architecture

Fresence is a client that runs on each device and one server between them. The client reads what the device is doing, encrypts it for a room and sends it. The server puts messages in order, stores them and tells members that something new has arrived. Each friend's client fetches the message, decrypts it and draws the card.

```mermaid
sequenceDiagram
  participant A as Your device
  participant S as Server
  participant B as Friend's device
  A->>A: collect and encrypt
  A->>S: send
  S->>S: add to the room's log
  S-->>B: new entry in a room
  B->>S: read the log
  S-->>B: encrypted entries
  B->>B: decrypt and draw the card
```

## The parts

| Path | What it is |
|---|---|
| `protocol/protobuf/proto/` | Protobuf definitions: the server's API, what goes inside encrypted messages, what the client stores on disk |
| `protocol/go/` | Go package with the code generated from them and the rules shared with the client |
| `server/` | The server, in Go. It needs PostgreSQL, NATS and S3-compatible storage |
| `client/` | The client, in Kotlin and Compose Multiplatform: Android, Linux, Windows and a web demo |
| `cli/` | The `fresence` command and a small Go helper for Windows (`fresence-helper`) |
| `packaging/` | `install.sh`, the Windows installer and distribution packages |

### Client

Modules in `client/`, described in more detail in its `README.md`:

- `:model` - the data model and the `Agent` interface, the only thing screens know about the engine.
- `:core` - the engine behind `Agent`: network, storage, keys, sync, uploads, self-update. `Core` is its entry point. `client/engine/core/native` is the Rust crate that does the group encryption.
- `:screens` - screens and their state. `:card` draws the card and its tiles, `:media` handles photos and clips, `:design` holds the theme and shared controls.
- `:androidApp` and `:desktopApp` - the two apps. Each connects `:core` and `:screens` to its platform.
- `:webDemo` - the screens running in a browser on sample data from `:demo`, with no server.

The platform difference that matters most is the collector, the code that reads the device:

- `AndroidCollector` reads the app in use, music, battery, steps, sleep and do-not-disturb.
- `DesktopCollector` reads the active window, the playing track, the Steam game, system metrics and the output of commands you configure. On Linux the track comes from MPRIS and the window is read under Hyprland, sway and other compositors with the wlr-foreign-toplevel protocol. On Windows the track and the installed apps come from `fresence-helper.exe`, which the desktop app runs and talks to in JSON lines.

Android keeps the server stream open only while you are using the phone, plus a short grace period. In the background a push message from Google tells the app to connect and catch up. The desktop app keeps the stream open.

### Server

`server/cmd/fresence-server` puts together independent parts from `server/internal/`:

| Part | Job |
|---|---|
| `identity` | accounts, devices, sign-in |
| `rooms` | the ordered log of each room, invites, join requests |
| `delivery` | the live stream, online status, push messages |
| `media` | photo and clip uploads and downloads |
| `catalog` | shared card packs, app release downloads |
| `stats` | daily activity counts |
| `health` | readiness check |
| `platform` | configuration, HTTP, database, message bus, limits |

`server/cmd/fresence-ops` is a separate program that turns user feedback into issues.

## How a change reaches a friend

1. The collector returns readings, such as the current track or the battery level.
2. `Publisher` turns them into elements and, for each room where they changed, writes one message with this device's part of the card. What you set yourself for a room, such as the name and the tile layout, travels in a separate message, `Card`.
3. The message is saved to an outbox on disk, encrypted for the room and sent with `SendMessage`. If the network is down, it is sent later.
4. `rooms` checks that the sender belongs to the room and that the message was encrypted for its current membership, gives it the next number in the room's log and stores it.
5. `delivery` hears about the new entry over NATS and sends the room id and number down each member's `Subscribe` stream. The stream carries no content.
6. The friend's client reads the log with `GetLog`, decrypts the new entries, drops those from devices it does not accept and keeps the latest value of each item.
7. `resolveCard` combines the owner's layout with their devices' elements, and `:card` draws the result.

Photos and clips go a different way. The client encrypts the file, uploads it to `media`, which keeps it in S3, and sends the room a message that points to it and carries its key.

Online and last-seen status do not go through rooms. The client reports them to `delivery` in the clear, so the server can read them.

Your own devices share one more encrypted group, for account settings.

## Boundaries and invariants

- The server has no keys to room content. It reads the outer header of a message to order it, and what is inside stays opaque. [End-to-end encryption](e2ee.md) lists what it does learn.
- Screens reach the engine only through `Agent`. `:screens` does not depend on `:core`, and `:core` does not depend on any UI module.
- While incognito is on, nothing the collector reads is published. Nothing is published either until the app has loaded your account settings after start.
- A server part imports another only through its `events` package, and each has its own database schema. Events between parts are saved in the same transaction as the change that caused them.
- Business rules in the server's `domain` packages do no network or database access.
- Every server method declares whether it needs sign-in.
- Some rules exist twice, in Go and in Kotlin. Shared test files in `protocol/tests/testdata/` and `protocol/tests/cases/` keep them in step.
- `protocol/go/gen/` is generated from `protocol/protobuf/proto/` and is not edited by hand.

## Where to look

| To change | Start at |
|---|---|
| What a device reports | `AndroidCollector`, `DesktopCollector` |
| When and what is published | `Publisher` in `:core` |
| What a card can contain | `protocol/protobuf/proto/fresence/content/v1/` |
| How a card is drawn | `client/ui/card`, starting at `CardList.kt` |
| Rooms and membership on the client | `Rooms`, `RoomRules` in `:core` |
| Accounts and linked devices | `Identity` in `:core`, `server/internal/identity` |
| A server API | its `.proto` file, then the matching part in `server/internal/` |
| The database schema | `server/migrations/` |
