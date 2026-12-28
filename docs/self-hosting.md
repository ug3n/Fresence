# Self-hosting

One compose file runs the Fresence server with PostgreSQL, NATS, Garage for file storage and Caddy for HTTPS. You need a machine with Docker and Compose, a domain that points at it and ports 80 and 443 open.

## Run it

In a checkout of the repository, write `server/.env`:

```sh
FRESENCE_DOMAIN=presence.example.org
FRESENCE_MEDIA_URL_SECRET=<output of: openssl rand -hex 32>
```

From the repository root, start the server:

```sh
docker compose -f server/compose.yaml --profile https up --build -d
```

Caddy gets the certificate. This request should answer `{"status":"STATUS_SERVING"}`:

```sh
curl -X POST -H 'Content-Type: application/json' -d '{}' https://presence.example.org/fresence.health.v1.HealthService/Check
```

To try the server on one machine first, skip `.env` and `--profile https`. It then answers at `http://localhost:8080`.

## What to change

`FRESENCE_DOMAIN` sets the server's address. Devices sign it when they sign in, so apps must use exactly `https://` and that domain.

`FRESENCE_MEDIA_URL_SECRET` signs download links. The value in `compose.yaml` is public, and the server refuses to start with it unless its address is a local `http://` one.

The database and storage passwords in `compose.yaml` are public too, but those services are not published outside the compose network. If you want your own, change them [before the first start](configuration.md#development-compose-file).

With your own reverse proxy instead of Caddy, leave out `--profile https`, set `FRESENCE_ORIGIN` and `FRESENCE_TRUSTED_PROXIES` in `server/.env`.

`FRESENCE_MEDIA_TOTAL_LIMIT`, `FRESENCE_ROOM_LOG_TOTAL_LIMIT`, `FRESENCE_ENFORCE_TIERS`, `FRESENCE_REGISTRATION_PROOF` and `FRESENCE_REGISTRATION_KEY` also work from `server/.env`. The other [settings](configuration.md) go into the `environment` of the `server` service in `compose.yaml`; adding them to `.env` alone has no effect.

## What is exposed

- Caddy listens on ports 80 and 443, including UDP 443.
- The server's plain HTTP port is published on `127.0.0.1:8080` only. `FRESENCE_BIND=0.0.0.0` opens it to the network.
- Metrics are on port 9090 inside the compose network, without a password, and the port is not published.
- PostgreSQL, NATS and Garage are not published.
- Anyone who can reach the server can create an account, by default 5 per network per hour. See [registration settings](configuration.md#registration).
- Apps download updates through your server, which passes releases through from GitHub without sign-in.

[End-to-end encryption](e2ee.md) lists what the server can see.

## Backup

Lasting data is in PostgreSQL. Keep a dump of it with a copy of `server/.env`:

```sh
docker compose -f server/compose.yaml exec -T postgres pg_dump -U postgres -Fc postgres > fresence.dump
```

The dump leaves out photos and clips, which expire within 7 days.

To restore, on the same machine or a new one:

```sh
docker compose -f server/compose.yaml stop server
docker compose -f server/compose.yaml up -d --wait postgres
docker compose -f server/compose.yaml exec -T postgres psql -U postgres -c 'CREATE ROLE fresence_stats NOLOGIN'
docker compose -f server/compose.yaml exec -T postgres pg_restore -U postgres -d postgres --clean --if-exists --single-transaction < fresence.dump
docker compose -f server/compose.yaml --profile https up --build -d
```

The dump does not carry the `fresence_stats` role, so the third command creates it. An "already exists" error there is fine.

## Update

Make a dump, then pull and rebuild. Database migrations run when the server starts.

```sh
git pull
docker compose -f server/compose.yaml --profile https up --build -d
```

## Connect the apps

The apps use `https://fresence.ug3n.com` by default. To change it, press the server button next to the settings gear on the home screen, type your address and press **Use this server**. The same button is on the screen that shows the code for linking a new device.

Do this first: an account with rooms or other devices stays on its server. An invite link or a device code from another server also moves an app that has neither.

All your devices and everyone in your rooms must use the same server. An invite link to your server opens a page there with a button that opens the app.

## What does not work

- Push notifications are not supported.
- Official builds still send crash reports and feedback to the Fresence project, not to you, and the app cannot show the status of that feedback. The daily battery report from Android goes there too. "Crash reports" in Settings turns the automatic reports off.
