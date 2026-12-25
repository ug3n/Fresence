# tools/

Scripts that build, check and run Fresence locally. No product code lives here.

Run them from the repo root. Generated state goes to `unsynced/`. The header comment of a script lists its commands and settings. Python scripts run through [uv](https://docs.astral.sh/uv/).

They need Linux, Docker, Go, Rust, JDK 25 and, for Android, the SDK; `test/verify` also needs `golangci-lint` in `$(go env GOPATH)/bin`. `run/server` listens on all interfaces with public dev secrets, so keep it off untrusted networks. `build/gradle` waits while free memory is low; `FRESENCE_GATE_OFF=1` skips that.

## Start here

```sh
tools/run/server up                # local server with Postgres, NATS and Garage
tools/run/desktop up               # second desktop app against that server
tools/run/android create           # once: the emulator image
tools/run/android up               # Android emulator with the dev build
tools/run/shell-render s.json out  # draw local API scenes with the QML player in a headless sway; --compare: every example scene, QML against the app
tools/build/gradle :core:test      # any Gradle task, queued machine-wide
tools/test/verify <changed paths>  # checks for your change only
```

Use `tools/build/gradle` instead of `./gradlew`: it keeps parallel builds from pushing the machine into swap. The older `dev/<name>` commands are links to these.

## Folders

Tests sit beside their code as `*_test.py`. A directory named `<script>.d/` holds that script's files.

- `run/` - `server` (local backend), `android` (emulator and phones), `desktop` (Linux app, also headless), `win` (Windows 11 guest), `web` (web demo and web page checks), `hot` and `hot-mcp` (Compose Hot Reload), helpers of these test beds
- `build/` - `gradle` behind a machine-wide queue, build statistics, `offload.d/` to turn another computer into a build host
- `test/` - `verify` (tests and linters scoped to the given paths), the choice of which tests a change needs, linters, `quirks` (platform quirks in changed lines), `sheet` (contact sheets and glitch detection for renders and recordings)
- `merge/` - the landing queue: checks each commit and moves `master`
- `perf/` - performance, motion and render measurements
- `release/` - `check-tree` (leak and license checks of the tracked tree and of built packages), `fixtures` (files written by past releases, for upgrade tests)
- `generate/` - `flight-tables` (airline and airport tables bundled in the app), `m3shapes` (Material shapes as SVG paths)
- `hooks/` - git and Claude Code hooks, `plan` (the current session's plan)

`merge/harness.py`, `build/offload_hosts.py`, `build/offload.d/` and `hooks/plan` serve the maintainer's own machines and board.
