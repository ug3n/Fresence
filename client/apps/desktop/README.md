# :desktopApp

The Linux and Windows desktop application: window, tray, flyout, autostart, clip decoding, system integration, packaging.

- Package `app.fresence.desktop` with `steam`, `windows`, `linux`, `ffmpeg`, `flyout`, `keyring` below it.
- Uses `:core` and `:screens`; `:demo` outside release builds. It must hold no screen logic.
- Entry point: `Main.kt`; `DesktopCore.kt` builds `Core`.
- `src/snapshot` holds the Roborazzi snapshot tests of product code. Mockups and audit scenes are in `:desktopRender`.
