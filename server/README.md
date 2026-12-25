# server

Accounts, rooms, the event stream, photo and clip blobs and a mirror of the app releases. It stores and forwards encrypted data it cannot read. Go, with Postgres, NATS and Garage (S3).

## Run your own

From the repository root:

```bash
docker compose -f server/compose.yaml up --build
```

It is healthy in about 50 s and listens on port 8080 of this machine only:

```bash
curl -X POST -H 'Content-Type: application/json' -d '{}' http://localhost:8080/fresence.health.v1.HealthService/Check
```

`{"status":"STATUS_SERVING"}` means Postgres and NATS answer.

### HTTPS

Phones and other computers need HTTPS. Point a domain at the machine, open ports 80 and 443 and write `server/.env`:

```sh
FRESENCE_DOMAIN=presence.example.org
FRESENCE_MEDIA_URL_SECRET=<output of: openssl rand -hex 32>
```

```bash
docker compose -f server/compose.yaml --profile https up --build -d
```

This adds Caddy, which gets the certificate. Set `https://presence.example.org` as the server address in the apps.

The server refuses to start with the secret from `compose.yaml` unless its address is a local `http://` one.

Other settings, all optional:

- `FRESENCE_ORIGIN` - the address the apps use, if it is not `https://FRESENCE_DOMAIN`. It must match exactly: a device signs it to sign in.
- `FRESENCE_BIND` - `0.0.0.0` publishes the plain HTTP port to the network.
- `FRESENCE_PORT` - the port on this machine, 8080 by default.
- `FRESENCE_TRUSTED_PROXIES` - whose `X-Forwarded-For` to believe, for rate limits per client. With `FRESENCE_DOMAIN` set these are the Docker networks. Set it for your own reverse proxy.
- `FRESENCE_MEDIA_TOTAL_LIMIT` - bytes of photos and clips of all accounts together, 5368709120 (5 GiB) by default. One account holds at most 100 MiB, and no more than a sixteenth of what is still free, then its new uploads are refused.
- `FRESENCE_ROOM_LOG_TOTAL_LIMIT` - bytes of all room logs together, 2147483648 (2 GiB) by default. One account fills at most 256 MiB, and no more than a sixteenth of what is still free, then its new messages are refused.
- `FRESENCE_ENFORCE_TIERS` - `true` gives lower limits to accounts that never shared a room with another account, off by default.
- `FRESENCE_REGISTRATION_PROOF` - `optional` or `required` asks a new account for a proof of work, `off` by default.
- `FRESENCE_REGISTRATION_KEY` - signs the proof challenges, at least 16 bytes, needed unless the proof is `off`.

### What differs from fresence.ug3n.com

- Push is not supported on your own server.
- Invite and new-device links open a page of your server with an "Open in Fresence" button, not the app directly.

The database and storage passwords in `compose.yaml` are fixed; none of those services is published outside the compose network.

## Code

- `cmd/fresence-server` - the server. `cmd/fresence-ops` - a separate process that turns crash feedback into issues; not needed to run your own.
- `internal/platform` - config, HTTP, interceptors, Postgres, outbox, event bus, S3.
- `internal/<context>` - `identity`, `rooms`, `delivery`, `media`, `catalog`, `stats`, `health`: each wired by its `module.go`, with `domain`, `application`, `infrastructure` and `presentation` layers inside. `identity` is the one to read first.
- `internal/feedback` - used by `fresence-ops` only.
- `migrations/` - applied at startup.

How the code is organized and the rules it follows: [ARCHITECTURE.md](ARCHITECTURE.md). Every setting: [docs/configuration.md](../docs/configuration.md).

The API is in [protocol/](../protocol/README.md).

```bash
go test ./server/...    # needs Docker
```
