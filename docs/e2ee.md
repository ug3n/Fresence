# End-to-end encryption

Cards, posts, photos, names and room settings are encrypted on your devices. The Fresence server delivers them and cannot read them, but it does see who talks to whom, when and how much. This page assumes the worst case: a server run by someone hostile.

```mermaid
flowchart TB
  A[Your devices] -->|encrypted data and addresses| S[Server]
  S -->|encrypted data| B[Friends' devices]
  A -.->|invite link or QR, sent by you| B
```

## How it works

### Accounts

There is no email, phone number or password. Each device has its own key, and an account is a list of records signed by those keys: create the account, add a device, revoke a device, close the account. The account id is a hash of the first record, so the server cannot swap in other devices under the same id.

Adding a device needs a signature from a device already in the account and one from the new device. All devices are equal. If you lose all of them, the account is gone.

### Rooms

Rooms use Messaging Layer Security (MLS), an IETF standard for group encryption. Your own devices form one more group for data only they need.

The room's name, member roles, bans and invite policy are part of the encrypted data, and the server has no copy. Each member's device checks every membership change against the same rules and rejects a change that breaks them.

A new member cannot read anything sent before they joined. When they join, the other members' devices send them what is current again: cards with the posts and photos still on them, notes and avatars.

### Photos and clips

Each file is encrypted with its own random key before upload. The key travels to the room inside an encrypted message. An honest server deletes a file within 7 days; your app cannot check that it did.

### Joining a room

An invite link holds a secret after the `#`, a part that browsers do not send to web servers. The newcomer's app uses the secret to prove that its join request comes from someone who has the link. The inviter's device checks the proof and adds the newcomer, and the newcomer's app accepts the room only from that inviter. The Fresence server never has the secret, so it cannot forge a request or a room.

Treat the link as a key to the room:

- anyone who gets it can join until it expires or runs out of uses (50 at most). The app asks for 30 days at most but takes the deadline from the server, so a hostile server can keep a link working longer;
- the inviter's device lets them in without asking;
- the room name and the inviter's name can be read from the link itself.

### Adding your own device

One device shows a QR code with a one-time key and the other scans it. The server passes a few encrypted messages between them and keeps them for 10 minutes. Without the QR code it cannot read or replace them.

## What the server sees

The times below are for an honest server. A hostile one can keep everything it has seen.

| Data | Kept for |
|---|---|
| Account ids, device public keys, when devices were added and revoked | permanently, also after account deletion |
| Which devices are in which room, updated with each membership change | current state |
| Invites: who made one and when it expires | while the invite lives |
| Join requests: who asks to join which room | up to 90 days |
| For every message: room, sending device, whether it changes membership, size, time | 90 days |
| For every photo or clip: uploader, kind, size, rooms it is shared to, lifetime | until it expires, 7 days at most |
| Which devices are connected and active, and when each account was last seen | while the account is in use |
| Per account and day: online, sent a message, uploaded media, paired a device, created or joined a room, made an invite | 400 days, or until the account is deleted |
| App version and platform of a signed-in device | 24 hours per session |
| IP address of a new registration (for IPv6, the network prefix) | 1 hour |
| Push token of an Android device, if it registered one | until replaced or cleared |

Message sizes are not padded. A card update is sent soon after something on the card changes, so timing and size show when you are active and how much is changing, though not what.

The server also sees the IP address of every connection. Its own request log records the call, the result and the duration, without address or account. Some error messages include account or device ids. A proxy in front of the server may log much more.

## What the server cannot do

- Read cards, posts, photos, profile names, room names or roles.
- Forge or alter a message. Each one is signed and checked by the receiving device.
- Replay an old message: a device deletes the key of each message after using it.
- Add itself or anyone else to a room, or add a device to an account.
- Ship you a modified desktop build. The app installs an update only if it is signed with the release key built into the app. Android checks the package signature itself.

## What a hostile server can do

It can drop, delay or withhold anything, delete data and refuse service. Your app does not notice withheld messages. The server also sets the order and receive time of messages, and nothing signs them.

It can show different members different histories of one room. A device notices once messages from the two histories meet, and the app shows a warning.

It can hide the revocation of a device. Members who never receive the revocation go on trusting the revoked device. If someone stole that device's key, a server working with the thief can keep it trusted by those members.

A stolen or misused device key can also produce two conflicting versions of one account. A device that sees both keeps the version it had and stops adding that account's devices. It shows a warning and remembers the conflict.

When you are added to a room, the adder uses a one-time key that your device uploaded earlier. The server can hold those back, so that a reserve key is used again and again. Someone who later takes that key from your device can then open a recorded invitation and read what followed it.

If the server's owner also controls the web pages behind invite links, they can serve a script that reads the secret when a link is opened in a browser, and ask to join as a new account. The join page that comes with the server reads the secret only to open the app and sends it nowhere.

## Keys over time

A message key is used once and deleted, so copying a device later does not open the messages it already processed.

Recovery from a copied device is slow. A device replaces its room key when it changes that room's membership or settings, and otherwise every 7 days while the app is running and online. Someone who copied a device's data can keep reading a room until the next replacement or until the device is removed. The key that identifies the device never changes, so revoke the device to get rid of it. The next member device that sees the revocation removes it from the room.

## Your device

Decrypted content is kept on the device, so anyone who can use your unlocked device can read it. Downloaded photos and clips are ordinary, unencrypted files in the app's data folder. Cards, posts and room keys are stored encrypted with a key held by:

- Android Keystore, usable while the screen is locked so that the app can keep publishing;
- Windows Credential Manager;
- the Secret Service on Linux.

On Linux without a Secret Service the key is written to a file next to the data. That protects nothing against someone who can read your files.

## Who else sees something

These requests are not end-to-end encrypted, and most do not touch the Fresence server.

- Android wake-ups go through Google's push service. The wake-up carries no content, but Google sees the timing.
- Official builds send crash reports, and the feedback you write with its attachments, to Sentry. On Android they also send a daily report of processor time, traffic and readings, with the settings that affect battery use. With "Crash reports" off in Settings (on by default) only the feedback you send goes there. A build configured without Sentry sends nothing there.
- The desktop app sends the artist and title of the playing track to Yandex Music and Apple's iTunes search to find cover art, unless "Cover art lookup" is off in Settings.
- The Android app asks Google Play for the art of a game you are playing, by its package name.
- The desktop app checks that the internet is reachable with plain requests to Google and Microsoft, which see your IP address.
- Tiles such as weather, air quality or flight status ask public services from your device. They see your IP address and the query, such as a place or a flight number.
- GIFs, stock photos and video thumbnails on a card load from their hosts, which see the IP address of everyone who views the card.
- A shared card pack is stored encrypted, and its key comes from the pack's contents, so someone who already has the exact pack can confirm that the server holds it. The web page that opens a pack link reads the key in your browser, so whoever serves that page can read the pack.

## Not provided

- Hiding from the server who is in a room or when you are online.
- A way to compare key fingerprints with a friend, or a public log of keys.
- Account recovery.
- Message padding.
- Post-quantum encryption.

## Algorithms and code

| Use | Choice |
|---|---|
| Rooms | [MLS, RFC 9420](https://www.rfc-editor.org/rfc/rfc9420), OpenMLS, `MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519` |
| Device keys | Ed25519 |
| Account id | SHA-256 of the first record |
| Photos and clips | AES-GCM with a random key per file |
| Adding your own device | [HPKE, RFC 9180](https://www.rfc-editor.org/rfc/rfc9180), with a pre-shared key |

The MLS code is the Rust crate in `client/engine/core/native`. The membership rules are `RoomRules` and `AccountRules` in the Kotlin core. The server's database schema is in `server/migrations`. Test vectors shared between the implementations are in `protocol/tests/testdata/vectors`.
