---
hide:
  - navigation
  - toc
---

# Fresence

An app for a group of friends that shows who is online, what game they are in and what they are listening to.

Each person has a card made of tiles, such as the active window, the current track, battery, weather or a photo. You pick the tiles and arrange them. You can draw or type a sticker and put it on a friend's card. Photos and clips expire.

You join a room with a link or a QR code from someone in it. There is no email or password: an account is a set of your linked devices. Incognito hides what you are doing until you turn it off or its timer runs out. Cards and photos are end-to-end encrypted, so the server passes them on without being able to read them.

You can add tiles of your own, put values on your card from a script and, on Linux, keep friends' tiles on your desktop. [Scripts and status bars](scripts.md) shows how.

There are apps for Android, Linux and Windows, on the [releases page](https://github.com/ug3n/Fresence/releases). On Linux the card shows the active window under Hyprland, sway and other compositors with the wlr-foreign-toplevel protocol.

## Where to go next

- [Architecture](architecture.md): the parts of the code and how data moves between them.
- [End-to-end encryption](e2ee.md): what the server can and cannot see.
- [Protocol](protocol.md): the messages between the apps and the server.
- [Self-hosting](self-hosting.md): run your own server.
- [Configuration](configuration.md): server settings.
- [Scripts and status bars](scripts.md): the command line and the local socket.

## Read the docs locally

```sh
uv tool install zensical
zensical serve
```

The site opens at `localhost:8000` and reloads on every save.
