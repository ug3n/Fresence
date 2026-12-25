# :androidApp

The Android application: wiring of `Core` and `:screens`, services, widgets, the platform bridges.

- Package `app.fresence` with `platform`, `widget`, `service`, `devcapture` below it.
- Uses `:core` and `:screens`; `:demo` only in the debug and dev flavors. It must hold no screen logic.
- Entry point: `FresenceApplication.kt`.
- Build: `./gradlew :androidApp:assembleDebug` from `client/`.
