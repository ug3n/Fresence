# Scripts and status bars

Fresence on Linux can talk to programs on your computer. A script can put its own value on your card, and a bar can show who is online.

![A card with three values filled by scripts: players on a Minecraft server, what a coding agent is doing and the commits made today](assets/scripts/card-light.png#only-light){ width="382" }
![A card with three values filled by scripts: players on a Minecraft server, what a coding agent is doing and the commits made today](assets/scripts/card-dark.png#only-dark){ width="382" }

The three values come from [the scripts below](#what-to-put-on-your-card): who is on your Minecraft server, what your coding agent is doing and how much you committed today.

## Turn it on

Settings > Advanced > Local API. It is off by default: while it is on, any program you run can read your friends' cards. Friends are not notified.

## Your first value

Put the number of players on your server on your card:

```sh
fresence set server "3 online"
```

`server` is the name of the value, `3 online` is what it shows. The first time the command answers `SAVED` and says the value is not on your card yet. Open your card, find `server` under "From scripts", drag it where you like and label it "Minecraft". Each later `set` updates the tile.

![The "From scripts" group of the card editor with the values server, agent and commits](assets/scripts/editor-light.png#only-light){ width="394" }
![The "From scripts" group of the card editor with the values server, agent and commits](assets/scripts/editor-dark.png#only-dark){ width="394" }

Nothing leaves your computer until a tile shows it. Friends receive at most one update per value every 5 seconds, and none while you are incognito.

## What to put on your card

### Who is on the Minecraft server

Put your server's address in place of `mc.example.org`. The script asks it with [mcstatus](https://github.com/py-mine/mcstatus) through `uvx`. The `slots` view draws `count` taken slots out of `max`, here players and the server's limit. `fill`, from 0 to 1, is the same share for the bar in a terminal.

```sh
#!/bin/sh
while sleep 60; do
  value=$(uvx mcstatus mc.example.org json | jq -c 'select(.online) | .status.players
    | {text: "\(.online) online", fill: (.online / .max), view: "slots", count: .online, max: .max}')
  [ -n "$value" ] && fresence set server --ttl 3m --json "$value"
done
```

`--ttl 3m` takes the tile off your card 3 minutes after the server or the script stops.

### What your coding agent is doing

For Claude Code, add hooks to `~/.claude/settings.json`:

```json
{
  "hooks": {
    "UserPromptSubmit": [{ "hooks": [{ "type": "command", "command": "fresence set agent working --mood working || true" }] }],
    "Notification": [{ "hooks": [{ "type": "command", "command": "fresence set agent 'waiting for me' --mood waiting || true" }] }],
    "Stop": [{ "hooks": [{ "type": "command", "command": "fresence set agent done --mood done --ttl 10m || true" }] }]
  }
}
```

`|| true` keeps the hook quiet while the app is closed.

### Commits today

Put the path of your repository in place of `~/code/project`:

```sh
#!/bin/sh
while sleep 300; do
  count=$(git -C ~/code/project log --since=midnight --oneline | wc -l)
  fresence set commits "$count today" --ttl 15m
done
```

Without `--ttl` a value lasts 24 hours, `--ttl 0` keeps it until you clear it. `fresence set` without arguments lists what you have set. `fresence clear <name>` removes one.

### How a tile looks

The data picks the tile's look, and `fresence set` flags change it: `--view days|slots|agent|level|bars|plain`, `--color primary|secondary|tertiary` (a color of the viewer's theme), `--mood working|waiting|done` for a coding agent and `--of 3/20` for taken slots out of all, up to 1000. `--mood` and `--of` work without a text. `level` needs `fill`, `days` and `bars` also need `parts`, a list of numbers from 0 to 1, one per day or bar; a value with `fill` needs a `text` too. These go through `--json`, where the flags become the fields `view`, `color`, `mood`, `count` and `max`.

## See your friends outside the app

### In a terminal

`fresence get` prints what the app shows, `fresence watch` keeps it on screen and updates it: arrows scroll, `q` quits.

![Output of fresence get: four people of the room Friends with their tiles](assets/scripts/terminal-light.png#only-light){ width="560" }
![Output of fresence get: four people of the room Friends with their tiles](assets/scripts/terminal-dark.png#only-dark){ width="560" }

In a pipe both print JSON, `watch` one line after every change. The examples below read that.

### A notification when a friend comes online

```sh
fresence watch | jq --unbuffered -rn '
  foreach (inputs
    | [.rooms[].people[] | select(.online and (.me | not)) | .name] | unique) as $now
    ({}; {new: (if .now then $now - .now else [] end), now: $now}; .new[])' |
while read -r name; do notify-send "$name is online"; done
```

### Quickshell

![A bar with the text "Theo, Maya online"](assets/scripts/bar.png){ width="760" }

```qml
import QtQuick
import Quickshell
import Quickshell.Io

PanelWindow {
    anchors { top: true; left: true; right: true }
    implicitHeight: 36
    color: "#1b1b1b"

    Process {
        command: ["fresence", "watch"]
        running: true
        stdout: SplitParser {
            onRead: line => {
                const names = new Set();
                for (const room of JSON.parse(line).rooms)
                    for (const person of room.people)
                        if (person.online && !person.me) names.add(person.name);
                label.text = Array.from(names).join(", ") + " online";
            }
        }
    }

    Text {
        id: label
        anchors.centerIn: parent
        color: "white"
        font.pixelSize: 15
    }
}
```

### Friends' tiles on your desktop

![A friend's commit streak, your own coffee counter and a friend's music beside the clock of a Quickshell desktop](assets/scripts/desktop.png){ width="560" }

Tiles of a Fresence card can sit among your shell's desktop widgets: a friend's timer beside your clock. Your coding agent does the wiring.

1. Turn on the [Local API](#turn-it-on).
2. Open Settings > Advanced > Connect your shell.
3. Choose the look of built-in tiles, "Like Fresence" or "My shell's style", and copy the prompt.
4. Paste it to your agent. It reads your shell, names the files it will touch and waits for your answer.
5. Add the tiles you want in your shell's list of widgets.

The module the agent imports is for Quickshell and other QML shells. It comes with the app and updates with it.

A widget system that is not QML can show the same tiles two ways. It can draw them itself: the app ships the drawing core as JavaScript and a page for the agent, `surface.md`, beside the module. Or it can show pictures: `fresence watch --pictures` gives each tile a PNG of it at rest, light or dark as the app is.

```sh
fresence watch --pictures | jq --unbuffered -r '.rooms[].people[] | .name as $name | .tiles[] | select(.picture) | "\($name) \(.picture.path)"'
```

The pictures are drawn after the first request, so the first line has none. A picture is drawn only while a program asks, at most once in 5 seconds per tile. A new file name means a new picture. It goes away when the card is closed, a photo expires, in incognito and when the Local API is off.

### Tap your own tiles from a script

`fresence act` lists the taps your custom tiles offer. Add the tile and the tap to make one:

```sh
fresence act coffee add 1
```

It works on your own card only. When the same tile is in two rooms, put the room first: `fresence act Friends coffee add 1`. Names and ids both work.

### Waybar

Save the script as `~/.config/waybar/fresence.sh` and make it executable. The bar shows how many friends are online, the tooltip their names.

```sh
#!/bin/sh
fresence watch | jq --unbuffered -c '
  [.rooms[].people[] | select(.online and (.me | not))] | unique_by(.id)
  | {text: "\(length) online", tooltip: (map(.name) | join("\n"))}'
```

```jsonc
"custom/fresence": {
    "exec": "~/.config/waybar/fresence.sh",
    "return-type": "json"
}
```

## If it does not answer

`fresence` exits with code 3 when the app is not running, the API is off or the app is still waiting for your keyring. The message says which.

When the app itself fails, the command prints a link to a GitHub issue with the version and the error filled in. Issues are public: read it before you send it.

Every command has `--help`, and Tab completes commands, values and tiles in bash and fish. For zsh, add this to `~/.zshrc` above `compinit`, the Arch package needs nothing:

```sh
fpath=(~/.local/share/fresence/desktop/lib/app/resources/completions $fpath)
```

The socket protocol and the field list are in `protocol/json/schema/local_api.json`.
