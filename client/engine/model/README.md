# :model

Wire messages generated from `protocol/protobuf/proto/fresence/**`, and the hand-written `app.fresence.model`: `Agent` (the sum of the capability interfaces in `Capabilities.kt`), `AppModel` with its slices, id value classes, `ClientError`, and the pure functions that core, demo and the renders share (`cardFor`, `resolveCard`, `mergeContent`, `foldSharedFeed`).

- Targets: jvm and wasmJs.
- Imports no other module of `client/`.
- Entry point: `model/Capabilities.kt`; add a method to the smallest interface that owns the concern.
- Packages: `app.fresence.model` for model types, `app.fresence.protocol` for wire rules.
