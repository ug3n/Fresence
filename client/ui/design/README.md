# :design

Theme and `Motion` tokens, fonts, `Symbol`, time texts, haptics, `Pressable`, the gesture owner (`Gesture.kt`), frame waits (`Signals.kt`) and the shared material3 wrappers.

- Package `app.fresence.uikit`; targets android, jvm, wasmJs.
- Uses `:model`. It must not import `:card`, `:screens` or `:media`, and knows no card or screen.
- Entry point: `theme/` for tokens, `Pressable.kt` and `Gesture.kt` for input.
- The `frameProbe` and `twitchy` source sets hold test tools (`FrameChecks`, `LayoutChecks`, `Twitchy`) used by the tests of other modules.
