# :desktopRender

Mockups, videos and tile audit sheets drawn from product code with `ImageComposeScene`, without a window. Review material, not snapshots: nothing here is compared automatically.

- Package `app.fresence.desktop` (`explore`, `audit`); source set `render`.
- Uses `:desktopApp`, `:core`, `:screens` and `:demo`. No product module depends on it.
- Entry point: `./gradlew :desktopRender:renderExplore --tests '*<Name>'` from `client/`.
