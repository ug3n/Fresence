# Server architecture

How `fresence-server` is put together and the rules its code follows. For what the server does in the product, read [docs/architecture.md](../docs/architecture.md) first; settings are in [docs/configuration.md](../docs/configuration.md).

The server is one Go binary that can run as several replicas. Postgres holds all state, NATS carries events between contexts and notices between replicas, and an S3 bucket holds encrypted media. It never holds a key to room content.

## Contexts

Code is split into bounded contexts under `internal/`. Each owns its Postgres schema and its part of the API.

| Context | Owns |
|---|---|
| `identity` | accounts, device chains, sessions, KeyPackages, pairing |
| `rooms` | the ordered log of each MLS group, Welcomes, invites, join requests |
| `delivery` | live streams, presence, push wake-ups |
| `media` | uploads, downloads and expiry of encrypted files |
| `catalog` | shared card packs, the mirror of app releases |
| `stats` | daily totals |
| `health` | the readiness check |

`internal/platform` is the shared base: configuration, HTTP and RPC, the database pool, transactions, the event bus and limiters. `cmd/fresence-ops` is a separate process built from `internal/feedback`.

A context looks like this:

```
internal/<context>/
  module.go         wiring (fx.Module)
  <context>.go      facade for other contexts
  events/           events it publishes
  internal/
    presentation/   RPC and HTTP handlers, error codes
    application/    use cases, authorization, transactions, ports
    domain/         aggregates, value objects, invariants
    infrastructure/ Postgres, S3, external APIs
```

Dependencies point inwards: `presentation` calls `application`, which works on `domain`; `infrastructure` implements the ports that `application` declares. `domain` does no IO and imports only the standard library and `protocol`. A plain read may go from `application` straight to a port, without an aggregate.

A context never imports the internals of another. It either subscribes to the other's events, or declares a port that `cmd/fresence-server` connects to the other's facade. `internal/archtest` and depguard enforce these rules.

`identity` is the reference for all four layers.

## Requests

RPCs use [Connect](https://connectrpc.com) (connect-go v2). Every method declares `ACCESS_PUBLIC` or `ACCESS_AUTHENTICATED` in its `.proto`; a method without it is refused at call time and fails a test.

The session is checked before the body is read, so an account can be closed while a request is still arriving. A use case that writes for the caller therefore calls `platform.CheckSession` first inside its transaction. It takes the account lock, which comes before any other lock, and no call locks another account.

A unary call has 30 seconds. Request bodies and large answers are charged to fixed memory pools, so slow or large requests cannot exhaust the process.

Uploads and downloads are plain HTTP routes registered with `platform.ProvideRoute`. RPC interceptors do not run there: `RawGuard` checks the session and the client version, and the handler logs its own faults.

### Errors

| Refusal | RPC code | HTTP status |
|---|---|---|
| too large | `ResourceExhausted`, reason `<thing>_too_large` | 413 |
| quota used up | `ResourceExhausted`, reason `<thing>_quota` | 429 |
| too many requests | `ResourceExhausted`, reason `rate_limited` or `<thing>_rate_limited`, with `retry_after_ms` | 429 |
| not a member, or not visible | `NotFound` | 404 |
| a member without the role | `PermissionDenied` | 403 |

Reasons are the values of `fresence.errors.v1.ErrorReason` and part of the API: clients decide by them whether to retry. The message sent to a client is written on purpose; the cause goes to the log only.

## Storage

Migrations are in `migrations/`, in goose format, with one linear history for all contexts. The server applies them at startup under an advisory lock. The previous release must keep working on the new schema, so a removal takes two releases: stop using it, then drop it.

Queries are SQL files compiled by sqlc. Every table is named with its schema, and a context may query only its own.

A use case opens a transaction with `platform.TxManager.InTx`. Nested calls join it, and an error rolls everything back.

## Events

Events between contexts use a transactional outbox:

1. The use case writes the event with `platform.Outbox.Add` in the transaction that makes the change.
2. After the commit, a relay publishes it to JetStream. One replica runs the relay at a time.
3. Each subscriber handles it in a transaction that also records it in an inbox, so a redelivery has no effect.

A failed handler is retried with a growing delay for up to 7 days. Later events do not wait for it, so handlers must accept events out of order.

## Rooms

`rooms` is an MLS Delivery Service. It reads the framing header of a message, checks membership and epoch, and appends the message to the group's log. The log keeps 90 days.

Clients keep one extra group per account for settings shared between their own devices. Its id is derived from the account id and reserved when the account is created.

Quotas apply per device, account and room. A full room still accepts the commit that removes a member.

## Delivery

`Subscribe` is a stream of notices without content: "room X has entry N". The client then reads the entry with `GetLog`. On connect the stream names every group of the account once, so a client that was away catches up from the log.

Each replica runs one hub that holds its open streams and listens on NATS for the rooms and accounts they need. A replica that loses NATS closes its streams, and the clients reconnect.

Devices with no open stream get a push through FCM. It says only that there is something to fetch.

## Media

Clients upload encrypted files with the tus protocol and download them through signed URLs that last 10 minutes. Transactions never wait for the bucket: they mark a file expired, and a janitor deletes the bytes and then the row.

## Limits

Rate limits are kept in memory per replica. Quotas are kept in Postgres, except the upload counters.

Where a total for the whole server exists, one account may use at most a sixteenth of what is still free (`platform.FairShare`). A few accounts therefore cannot fill the server for everyone else.

The values are constants next to the code that applies them. The ones an operator may want to change are settings.

## Observability

- Logs are JSON, with one `rpc_request_handled` line per call.
- Prometheus metrics are served on `FRESENCE_METRICS_ADDR`. Labels never contain ids or addresses.
- Traces go to an OTLP collector when one is configured, and follow an event through the outbox and the bus.

## Tests

`go test ./server/...` needs Docker. Postgres and Garage run in containers that stay up between runs; NATS runs in the test process.

- `domain`: table tests.
- `application`: use cases against the real database and bus, without mocks.
- `presentation`: scenarios through the whole app with `platformtest.App`, set up by calling the API rather than by inserting rows.

`platformtest` can also take Postgres or NATS down in the middle of a test and start two replicas on the same storage. `internal/testkit` builds accounts, devices and signed messages.

## Adding an API method

1. Describe it in `protocol/protobuf/proto/fresence/<context>/v1/`, with its access option.
2. Run `(cd protocol/protobuf && go tool buf generate)` and commit the generated code.
3. Write the use case in `application` and the handler in `presentation`.
4. For a new query, add it to `infrastructure/queries/`, run `go tool sqlc generate -f server/sqlc.yaml` and commit the result.
5. Cover it with a scenario test.

A new context also needs a `module.go`, listed in `cmd/fresence-server/main.go`, an entry in `sqlc.yaml` and a migration that creates its schema.

Before sending a patch, also run:

```bash
golangci-lint run ./...
go tool buf lint protocol/protobuf
go tool sqlc vet -f server/sqlc.yaml
```
