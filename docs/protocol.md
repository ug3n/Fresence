# Protocol

Clients talk to the Fresence server with Protocol Buffers RPCs and a few plain HTTP routes. The schemas are in `protocol/protobuf/proto/fresence/`. What the encryption protects and what the server learns is in [End-to-end encryption](e2ee.md).

## Transport

TLS is terminated by a reverse proxy (Caddy in the compose file). Behind it, the server speaks HTTP/1.1 and HTTP/2 without TLS (h2c) on one port. RPCs are served by Connect, so a client may use the Connect, gRPC or gRPC-Web protocol. The apps use gRPC.

| Service | Schema | Purpose |
|---|---|---|
| `identity.v1.AccountService` | `identity/v1/identity.proto` | accounts, device list, key packages, device pairing |
| `identity.v1.SessionService` | `identity/v1/identity.proto` | sign-in |
| `rooms.v1.RoomService` | `rooms/v1/rooms.proto` | rooms, message log, invites, join requests |
| `delivery.v1.DeliveryService` | `delivery/v1/delivery.proto` | notification stream, presence, push target |
| `media.v1.MediaService` | `media/v1/media.proto` | download links, lifetime, deletion |
| `catalog.v1.PackService` | `catalog/v1/catalog.proto` | shared card packs |
| `health.v1.HealthService` | `health/v1/health.proto` | health check |

Each method carries an `access` option: public or authenticated.

Plain HTTP routes:

- `/media/uploads/`: [tus](https://tus.io) uploads, authenticated. `Upload-Metadata` holds `kind` (`photo` or `clip`), `rooms` (base64url ids, comma separated), `ttl` (seconds) and an optional `token` (hex). The response's `Media-Id` header names the object.
- `GET /media/objects/<id>?exp=&sig=`: download through the signed URL that `GetMedia` returns. Range requests work.
- `GET /ug3n/Fresence/releases/...`: a mirror of the GitHub releases, used for updates.
- `GET /join` and `GET /link`: the pages behind invite and device links.

Authenticated calls send `Authorization: Bearer <token>`. A client also sends `Fresence-Client: <platform>/<version>`, with the platform `android`, `desktop-linux` or `desktop-windows`.

An RPC error has a status code and, where a client needs to branch, a `google.rpc.ErrorInfo` detail with the domain `fresence`, a `reason` and metadata. Rate limit refusals carry `retry_after_ms`. Plain routes answer with HTTP status codes.

## Accounts and sign-in

An account is a chain of signed links (`identity/v1/chain.proto`): genesis, add device, revoke device, close. The account id is the SHA-256 of the genesis link bytes, and a device id is its Ed25519 public key. A link signature covers `"fresence/account-link/v1" || 0x00 || link`. Each link has a sequence number and the SHA-256 of the previous link. Adding a device also needs a signature from the new key. The server validates each appended link, and clients validate fetched chains again.

To sign in, a device takes a nonce from `Challenge` (valid 60 seconds) and sends `SignIn` with an `AuthProof` holding its id, the nonce, the server origin and the account id, signed over `"fresence/auth/v1" || 0x00 || proof`. The origin must equal the server's [`FRESENCE_ORIGIN`](configuration.md). The token lasts 24 hours. Revoking a device deletes its sessions and ends its streams.

A server may require a proof of work or a Play Integrity token for `CreateAccount`; see `GetRegistrationChallenge`.

## Envelopes

A room is an [MLS](https://www.rfc-editor.org/rfc/rfc9420) group with a 32-byte id chosen by its creator. An account's own devices form one more group, whose id is `SHA-256("fresence/account-group" || account_id)`.

Commits and application messages must be MLS 1.0 `PrivateMessage`s; the server refuses anything else. From the header it takes the group id, epoch and content type. The header's `authenticated_data` is readable too: a `0x01` byte and the first 4 bytes of `SHA-256("fresence/epoch-tag/v1" || epoch, 8 bytes big-endian || epoch authenticator)`. A receiver that cannot decrypt a message uses it to tell a diverged history from a broken message.

`SendCommit` also carries in the clear the account and device ids added and removed (`Meta`), and for each Welcome its recipient and KeyPackage reference. The server uses `Meta` only for routing. An added device stays pending until it acknowledges its Welcome, and clients take membership from the MLS group.

The plaintext of an application message is one `content.v1.Content` (`content/v1/content.proto`): a card, a device's state section, a shared item or an action on one, an avatar, a sticker or account data.

The room name, roles, bans and invite policy are in an MLS group context extension of type `0xF2E1`. Its encoding is in `RoomRules.kt` under `client/engine/core`, not in a `.proto` file.

A photo or clip is uploaded as a 12-byte nonce followed by AES-256-GCM ciphertext and tag. Its id and key travel inside the sender's state section.

An invite link is a `rooms.v1.InviteLink` in base64url after `https://<server>/join#`. A join request carries `HMAC-SHA256(secret, "fresence/join-request/v1" || group_id || invite_id || request_id || account_id || device_key)`, which the inviting device checks.

## Delivery and ordering

Each group has a log, and the server numbers its entries from 1.

- `SendMessage` and `SendCommit` name an epoch and are accepted only at the group's current one. Otherwise the call fails with `ABORTED`, reason `epoch_moved`: read the log, encrypt again.
- An accepted commit moves the epoch by one.
- Resending the same commit bytes from the same device returns the first result. Messages have no such check, so a retry can add a second entry.
- `GetLog(after_seq)` returns up to 100 entries and the head sequence number.

Clients apply entries in log order. A `Content` writes one object, identified by the group, the author and the body: the card, a device's section, one shared item. The highest sequence number wins, and a deletion is a `Tombstone` write. A device that receives a commit breaking the room rules drops the group.

`Subscribe` is a server stream of notifications without content. On opening it sends a `GroupLogItem` with `seq` 0 for each group, chain heads and presence of the accounts in those groups, and a heartbeat. After that it sends changes as they happen, with a heartbeat every 25 seconds. A client that reconnects reads the log from its own position. The server closes a stream that falls 512 items behind.

A new member device reads `GetWelcomes`, joins and answers with `AckWelcomes`. A removed account can read the log up to the commit that removed it. An Android device with a registered push target also gets an empty wake-up.

Log entries, Welcomes and join requests are deleted after 90 days; a client that finds a gap drops the group.

## Versioning and compatibility

- Protobuf packages end in `.v1`. Changes are checked with `buf breaking`, `FILE` rules, except in `fresence/local`, which never crosses the network.
- A server can set a minimum app version per platform. Older clients get `FAILED_PRECONDITION`, reason `upgrade_required`, with `platform` and `minimum_version`; plain routes answer 426. Calls without `Fresence-Client` pass, a `-dev` version counts as its release, and the release mirror is never gated.
- Every validator rejects a chain link with an unknown body or an unknown `required_features` entry. No features are defined.
- A client drops a message whose body it does not know. In a known shared app, an item with an unknown variant or brick shows as needing an update.

## Limits

| What | Limit |
|---|---|
| RPC request message | 4 MiB |
| Application message, commit, Welcome | 320 KiB each |
| State section (client side) | 64 KiB |
| Messages per device | 20 per second, burst 100 |
| Commits per room | 1 per second by default |
| Proposals per device per epoch | 10 |
| Pending Welcomes per device | 64, 8 from one sender, 8 MiB |
| Devices added and removed in one commit | 500 |
| Rooms per account | 500; creating one is refused from 50 |
| Log of a room with one account / of an account group | 10 000 / 2 000 entries |
| Invites | 20 live per device, 30 days, 100 join requests each |
| Devices per account | 10 |
| Account chain | 4 KiB per link; after 1024 links only revoke and close |
| Key packages | 1280 bytes each, 64 per publish, 128 stored |
| Pairing channel | 3 messages of 16 KiB, 10 minutes |
| Media | 16 MiB per object, 50 rooms, 7 days, 100 MiB per account, 4 unfinished uploads |
| Card pack | 80 KiB, 200 per account |
| Streams per device | 3 per server replica; the oldest ends |

Sign-in, chain reads and appends, pairing and several other calls are rate limited as well. With [`FRESENCE_ENFORCE_TIERS`](configuration.md), accounts that never shared a room get lower limits.

## Example: one card update

```mermaid
sequenceDiagram
  participant A as Device A
  participant S as Server
  participant B as Device B
  B->>S: Challenge, SignIn
  S-->>B: token
  B->>S: Subscribe
  S-->>B: GroupLogItem (seq 0), ChainNotice, Presence, Heartbeat
  A->>S: SendMessage (group_id, epoch, PrivateMessage)
  S-->>A: seq
  S-->>B: GroupLogItem (group_id, seq)
  B->>S: GetLog (group_id, after_seq)
  S-->>B: entries, epoch, head_seq
  Note over B: decrypt, apply the Content
```

A has signed in the same way. If another commit moved the epoch first, `SendMessage` fails with `epoch_moved`, and A reads the log and sends again.

## Test vectors

`protocol/tests/testdata/vectors` holds cases shared between the Go, Kotlin and Rust code:

- `chain/valid.json`, `chain/invalid.json`: account chains, with a failing case for each rule.
- `mls/framing.json`: message headers the server accepts and refuses.
- `mls/epoch_tag.json`, `mls/join_request.json`, `mls/provision.json`: the epoch tag, the join request MAC and device pairing.
