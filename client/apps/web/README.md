# :webDemo

The wasmJs build of the client running on sample data in a browser.

- Package `app.fresence.web`.
- Uses `:screens` and `:demo`. It must not import `:core`.
- Entry point: `src/wasmJsMain/.../web/Main.kt`, which runs `Shell` on an `AppState` over `SampleAgent`.
- Compile check: `./gradlew :webDemo:compileKotlinWasmJs` from `client/`.
