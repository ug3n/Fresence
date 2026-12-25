# cli

There is no background daemon: the desktop app in `client/apps/desktop` collects and publishes status itself. This directory holds the Go commands; the installers are in `../packaging/`.

- `fresence` - the command over the local API of the desktop app ([scripts and status bars](../docs/scripts.md)), built into the Linux app image. `../packaging/completions/` complete it in bash, fish and zsh by asking the command itself.
- `fresence-helper` - Windows helper for the two things the app does not reach from the JVM: media sessions (SMTC) and the Start menu apps. The app runs it and exchanges JSON lines over stdin and stdout; the types are in `protocol/json/schema/helper.json`.
- `../packaging/` - `install.sh` for Linux, third-party notices, the Inno Setup script for the Windows installer (`windows/`) and one folder per distribution (`arch/`). A distribution folder holds its recipe and `update.sh <tag> <checksums.txt>`, which rewrites the recipe and prints the commit subject; the release job runs every `packaging/*/update.sh`.

```bash
go test ./cli/...
GOOS=windows go build ./cli/fresence-helper
```

Run from the repository root.
