# :media

The media object behind photos and clips: `MediaHost` holds the `MediaStore` of `MediaObject`s and the clip engine; `ViewerPhase` is the viewer's state machine; `FlightClip` is the flight of a picture between a tile and the screen.

- Package `app.fresence.media`; targets android, jvm, wasmJs.
- Uses `:design`. It must not import `:model`, `:core`, `:card` or `:screens`; `ModuleBoundaryTest` scans it.
- Entry point: `MediaObject.kt` (`MediaHost`); `:card` provides the host to tiles.
- `src/fakes` (`FakeClipEngine`, `MediaSandbox`) is a test source dir of this module and of `:screens`.
