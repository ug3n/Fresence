# Server configuration

`fresence-server` is configured with environment variables and takes no flags. It exits at startup when a required value is missing or a value does not parse. Durations are Go durations such as `10s`, booleans are `true` or `false`.

The subcommands use the same variables. `fresence-server erase-account <account id in hex>` erases an account. `fresence-server notice set <duration> <text>` shows a notice to everybody signed in: plain text up to 280 characters that ends after the duration, such as `48h`. A new one replaces the old, `fresence-server notice` prints the live one and `fresence-server notice clear` removes it. Connected clients get a change within 30 seconds.

## Listening

| Variable | Default | Meaning |
|---|---|---|
| `FRESENCE_ORIGIN` | required | Public `http://` or `https://` origin. Clients sign it when they sign in, and media and upload URLs start with it |
| `FRESENCE_ADDR` | `:8080` | Listen address |
| `FRESENCE_METRICS_ADDR` | empty | Listen address of `GET /metrics` (Prometheus, no authentication). Empty serves none |
| `FRESENCE_TRUSTED_PROXIES` | empty | Comma separated IPs or CIDRs whose `X-Forwarded-For` is trusted. Behind a proxy that is not listed, all clients share one rate limit |
| `FRESENCE_SHUTDOWN_TIMEOUT` | `10s` | Time given to a graceful shutdown |

## Logs and telemetry

| Variable | Default | Meaning |
|---|---|---|
| `FRESENCE_LOG_LEVEL` | `info` | `debug`, `info`, `warn` or `error`; JSON on stderr |
| `FRESENCE_OTLP_ENDPOINT` | empty | `host:port` of an OTLP gRPC collector, connected without TLS. Empty exports nothing |

## Database and message bus

| Variable | Default | Meaning |
|---|---|---|
| `FRESENCE_DSN` | required | PostgreSQL URL starting with `postgres://`. Migrations run at startup |
| `FRESENCE_DB_MAX_CONNS` | `24` | Connections per server replica |
| `FRESENCE_NATS_URL` | `nats://127.0.0.1:4222` | NATS with JetStream enabled |

## Object storage

Media is stored in an S3 compatible bucket.

| Variable | Default | Meaning |
|---|---|---|
| `FRESENCE_S3_ENDPOINT` | required | Storage URL |
| `FRESENCE_S3_BUCKET` | required | Bucket name |
| `FRESENCE_S3_ACCESS_KEY` | required | Access key |
| `FRESENCE_S3_SECRET_KEY` | required | Secret key |
| `FRESENCE_S3_REGION` | `us-east-1` | Region used to sign requests |
| `FRESENCE_S3_PATH_STYLE` | `false` | Put the bucket in the path instead of the host name |

## Media and limits

| Variable | Default | Meaning |
|---|---|---|
| `FRESENCE_MEDIA_URL_SECRET` | required | Signs download URLs; at least 16 bytes, the same on all replicas |
| `FRESENCE_MEDIA_ACCOUNT_QUOTA` | `104857600` | Media bytes per account (100 MiB) |
| `FRESENCE_MEDIA_TOTAL_LIMIT` | empty | Media bytes of all accounts together; over it new uploads are refused. Empty means no cap |
| `FRESENCE_ROOM_LOG_TOTAL_LIMIT` | empty | Bytes of the message logs of all rooms and of the pending invitations to them together; over it new messages and room changes are refused, except removing a device. Empty means no cap |
| `FRESENCE_ENFORCE_TIERS` | `false` | Lower limits for accounts that never shared a room with another account: no media upload, 3 rooms, 3 card packs, 64 log entries in a room of one, 64 MiB of logs |
| `FRESENCE_COMMIT_GAP` | `1s` | Shortest time between two commits in a room |
| `FRESENCE_MIN_CLIENT` | empty | Minimum app versions, such as `android=0.30.0,desktop-linux=0.30.0`. Platforms: `android`, `desktop-linux`, `desktop-windows` |

## Registration

Anyone who can reach the server can create an account. These variables limit how fast, and can require a proof with each new account. A network is an IPv4 address or an IPv6 /64.

| Variable | Default | Meaning |
|---|---|---|
| `FRESENCE_REGISTRATION_LIMIT` | `5` | New accounts per network per hour, counted per proof kind. An IPv6 /48 gets four times this |
| `FRESENCE_REGISTRATION_PROOF` | `off` | `off`, `optional` or `required` |
| `FRESENCE_REGISTRATION_KEY` | empty | Signs proof challenges; at least 16 bytes, required unless the proof is `off` |
| `FRESENCE_REGISTRATION_POW_BITS` | `4` | Leading zero bits a proof of work needs |
| `FRESENCE_REGISTRATION_POW_MEMORY_KIB` | `4096` | Argon2id memory |
| `FRESENCE_REGISTRATION_POW_ITERATIONS` | `2` | Argon2id iterations |
| `FRESENCE_REGISTRATION_POW_PARALLELISM` | `1` | Argon2id parallelism, at most 255 |
| `FRESENCE_PLAY_INTEGRITY_CREDENTIALS` | empty | Path to a Google service account JSON file, to accept Play Integrity proofs |
| `FRESENCE_PLAY_PACKAGE` | empty | Android package name for those proofs. Set both of these or neither |
| `FRESENCE_REGISTRATION_INTEGRITY_LIMIT` | `10` | Play Integrity attempts per network per hour |

## External services

| Variable | Default | Meaning |
|---|---|---|
| `FRESENCE_GITHUB_URL` | `https://github.com` | Where the release mirror downloads from |
| `FRESENCE_FCM_CREDENTIALS` | empty | Path to a Google service account JSON file for push wake-ups. Empty sends none |

## Feedback service

`fresence-ops` is a separate, optional binary that shows feedback reports at `GET /feedback/<report id>`. It reads its reports from the Sentry organization of the Fresence project, fixed in the code, so a self-hosted server does not need it. It also reads `FRESENCE_LOG_LEVEL`.

| Variable | Default | Meaning |
|---|---|---|
| `FRESENCE_OPS_DB` | required | SQLite file path |
| `FRESENCE_OPS_ADDR` | `:8081` | Listen address |
| `FRESENCE_SENTRY_TOKEN` | empty | Sentry API token. Empty turns the sync off |
| `FRESENCE_GITHUB_TOKEN` | empty | GitHub token for issue status |
| `FRESENCE_FEEDBACK_REPO` | set at image build | `owner/name` of the repository for feedback issues. Required when the Sentry sync is on |

## Development compose file

`server/compose.yaml` runs the server with PostgreSQL, NATS and Garage, and with Caddy under the `https` profile. Without settings it serves `http://localhost:8080` on this machine only. Its secrets are public; [Self-hosting](self-hosting.md) says which of them must change.

| Variable | Value in the file | For a real deployment |
|---|---|---|
| `FRESENCE_ADDR` | `:8080` | keep |
| `FRESENCE_METRICS_ADDR` | `:9090` | keep the port unpublished: `/metrics` has no authentication |
| `FRESENCE_ORIGIN` | `http://localhost:8080`, or `https://` and `FRESENCE_DOMAIN` | set the domain, or this with your own proxy |
| `FRESENCE_TRUSTED_PROXIES` | empty, or Docker's private networks when `FRESENCE_DOMAIN` is set | set it with your own proxy |
| `FRESENCE_DSN` | `postgres://postgres:fresence@postgres:5432/postgres?sslmode=disable` | change the password, here and in `POSTGRES_PASSWORD` |
| `FRESENCE_NATS_URL` | `nats://nats:4222` | keep while NATS stays private |
| `FRESENCE_S3_ENDPOINT` | `http://garage:3900` | keep, or point at your storage |
| `FRESENCE_S3_BUCKET` | `fresence` | keep, or your bucket |
| `FRESENCE_S3_ACCESS_KEY` | `GKfresencedev00000000000000` | change, here and in `GARAGE_DEFAULT_ACCESS_KEY` |
| `FRESENCE_S3_SECRET_KEY` | `fresence-dev-secret-0000000000000000000000000000000000` | change, here and in `GARAGE_DEFAULT_SECRET_KEY` |
| `FRESENCE_S3_PATH_STYLE` | `true` | keep for Garage |
| `FRESENCE_MEDIA_URL_SECRET` | `fresence-dev-media-url-secret` | change; the server refuses this value unless its origin is a local `http://` one |
| `FRESENCE_MEDIA_TOTAL_LIMIT` | `5368709120` (5 GiB) | size to your disk |
| `FRESENCE_ROOM_LOG_TOTAL_LIMIT` | `2147483648` (2 GiB) | size to your disk |
| `FRESENCE_ENFORCE_TIERS`, `FRESENCE_REGISTRATION_PROOF`, `FRESENCE_REGISTRATION_KEY` | empty | optional, from `server/.env` |

These are read by the compose file, not by the server:

| Variable | Default | Meaning |
|---|---|---|
| `FRESENCE_DOMAIN` | empty | Public domain; sets the origin and the trusted proxies for Caddy |
| `FRESENCE_BIND` | `127.0.0.1` | Host address the HTTP port is published on |
| `FRESENCE_PORT` | `8080` | Host port |
| `FRESENCE_TAG` | `latest` | Server image tag |

Garage's `rpc_secret` in the file is all zeros; its RPC port listens inside the container only.
