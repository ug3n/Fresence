# :demo

An in-memory `Agent` with sample data, for tests, previews and the web demo.

- Package `app.fresence.demo`; targets android, jvm, wasmJs.
- Uses `:model` and `:screens`. Product code must not depend on it; `:screens` and `:card` use it in tests only, the debug and dev apps in their own flavors.
- Entry point: `SampleAgent.kt` (applies every `Agent` call in memory); `OnboardingAgent` starts at `NoAccount`; `DemoClock` and `DemoFault` drive time and failures.
- `studio/` holds the tile studio.
