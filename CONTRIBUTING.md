# Contributing

Please open an issue before writing code, with your version, your platform and
what happened. For a bug, add the steps to reproduce it. For a feature, we can
agree on how it should work first.

Small, focused pull requests against `master` are welcome.

## Where to start

If Fresence does not recognize something on your machine, you can add it. Each
of these is one file or one table entry, with a recipe in
[Devices and services](client/README.md#devices-and-services):

- "Add a player": a music player, video service or site.
- "Add a compositor": active window, screen lock and autostart on a Linux
  desktop.
- "Add a cover source": another catalog of cover art.
- "Add a game launcher": games outside Steam.
- "Add a distribution": a package for your Linux.

On Linux, `fresence doctor` shows what the app saw and prints the entry to
paste ("Find what is missing").

Adding an app on your own computer or a tile of your own needs no patch, see
the same section. Other known gaps are listed under
[Missing](client/README.md#missing).

A recipe's test runs on a reply recorded from your machine, so it can be checked
without that program. Before committing a recording, remove titles you would not
publish, file paths and your user name.

## Before sending a patch

From the repository root:

```bash
go build ./cli/... ./protocol/... ./server/...
go test ./cli/... ./protocol/... ./server/...
```

For changes in `client/`, also run the Gradle tests of the module you changed.
The server tests need Docker. The `:core:test` scenarios run against a real
server, so they need Linux with Docker, Go and Rust; the Postgres and Garage
containers start on the first run (`server/testenv/`).

## License

There is no CLA. Your patch is licensed like the rest of the project:
AGPL-3.0-only with the [App Store permission](LICENSE-APP-STORE.md). There is no
plan to relicense, and doing so would need the consent of every contributor.

References like `#123` in older code and commit messages point to a private
tracker, not to the issues here.
