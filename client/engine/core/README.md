# :core

The plain JVM engine behind `Agent`: server connection, local storage, keys and sealing, sync, uploads, self-update.

- Package `app.fresence.client`; `rpc` talks to the server, `store` holds state on disk, `crypto` holds the keys, `tiles` runs the programs of custom tiles and draws their scenes.
- Depends on `:model` only. It must not import any UI module.
- Entry point: `Core.kt`; `CoreGraph.kt` wires the parts.
- `src/testFixtures` holds `NextHarness` and `TestDevice` for other modules; `src/test/.../client/contract` runs one contract per capability interface against `Core` and the in-memory agent.
