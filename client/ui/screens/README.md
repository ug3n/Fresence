# :screens

Screens, ViewModels and the `AppGraph`.

- Package `app.fresence.ui`; sub-packages follow what the app does (`app`, `rooms`, `room`, `settings`, `editor`, `feedback`, `onboarding`, ...).
- Uses `:card` (and through it `:model`, `:design`, `:media`). It must not import `:core`; the UI sees `Agent` only, and a ViewModel takes the smallest capability interface.
- Entry point: `app/Shell.kt`; routes are `app/HomeRoute.kt`, page motion is `app/PageStack.kt`; a ViewModel is made through `viewModelOf` from `app/AppGraph.kt`.
- No `Agent` call or snapshot write inside a composable. Sample data belongs to `:demo`; `:demo` is a test dependency only.
- Guard tests in `src/jvmTest` scan this module, `:card` and `:design` together.
