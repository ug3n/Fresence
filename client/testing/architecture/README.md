# :architecture

Source-scanning tests that fail the build on a rule break, and ratchets that only fall.

- Reads the sources of the other modules as text; has no production code.
- `StructureRulesTest`: package under its module root, no package split across modules, no `Sample*` in `:screens` main, no new `Common`, `Types`, `Helper` or `Utils` file, file caps for package roots and sub-packages. Each rule has a fixture that must fail it.
- `UiRatchetsTest` and `ArchRulesTest`: ceilings on suppressions, raw gestures, colour literals and similar.
- Lower a ceiling when the code it counted is deleted; never raise one to fit a change.
- Run: `./gradlew :architecture:test` from `client/`.
