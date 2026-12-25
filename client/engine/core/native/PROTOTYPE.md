# OpenMLS binding

Crate `fresence-mls`, rust 1.99.1 (`rust-toolchain.toml`), build output in `unsynced/native/target`. Direct pins: `openmls =0.9.2` with `default-features = false, features = ["libcrux-provider"]`; `hpke-rs`, `hpke-rs-libcrux`, `hpke-rs-crypto =0.7.0`, the version `openmls_libcrux_crypto` 0.4.0 resolves. Ciphersuite `MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519`.

Kotlin binding: uniffi `=0.33.0` proc macros, the object `MlsDevice` and the foreign traits `DeviceKey` and `GroupRules` in `src/ffi.rs`. `:core:buildMlsHost` builds the debug host `.so`, `:core:generateMlsBindings` runs the `uniffi-bindgen` workspace member on it into `client/engine/core/build/generated/uniffi` (package `app.fresence.mls`, `uniffi.toml`), and `:core:test` loads the `.so` through JNA (`jna.library.path`). `:core:mlsAndroidLibs` and `:core:mlsDesktopLibs` build the release natives the apps pack.

## Locked graph and licences

`locked-graph.txt` lists the 155 crates that are built for the four targets (normal and build edges, `cargo tree --locked -p fresence-mls --target <t>`, union), each with its licence from `cargo metadata` and its enabled features. Licences: 104 MIT/Apache-2.0 dual, 23 Apache-2.0 (the libcrux crates and hax-lib), 10 MIT (the openmls crates among them), 9 MPL-2.0 (hpke-rs, hpke-rs-crypto, hpke-rs-libcrux and six uniffi crates), 3 BSD-3-Clause (curve25519-dalek, ed25519-dalek, subtle), 2 Apache-2.0 WITH LLVM-exception OR Apache-2.0 OR MIT (rustix, linux-raw-sys, build time of uniffi only), 1 each of Unlicense OR MIT, BSD-2-Clause OR Apache-2.0 OR MIT, and (MIT OR Apache-2.0) AND Unicode-3.0. All are compatible with AGPL-3.0-only; MPL-2.0 is file-level copyleft, so the hpke-rs and uniffi sources are offered unmodified. `crabgrind` (and through it `bindgen`) appears only under `cfg(valgrind_ct_test)` and is not built.

## RustSec

CI checks advisories with cargo-deny. `deny.toml` lists the five ignored ones, each with the reason it is not reachable from the code we call. Leaving them needs `openmls_libcrux_crypto` 0.5 (0.5.0-rc.3 now) and `hpke-rs` 0.8 (0.8.3 now), that is a later OpenMLS.

## Audit coverage

`openmls` 0.9.2: the SRLabs audit (2026-05-27) predates the 0.9 line, so the code we call is covered by our tests only. `libcrux-*` 0.0.x: the primitives come from formally verified HACL* (`libcrux-hacl-rs`) and hax-verified code (ML-KEM); the glue crates (`libcrux-kem`, `-aead`, `-traits`, `-hmac-drbg`) have no audit or proof I found. `hpke-rs` 0.7.0: no public audit found; the RFC 9180 `mode_psk` vectors run in `tests/hpke.rs`. `tls_codec` 0.5.0 and the openmls helper crates: none found.

## Upstream CI targets (openmls v0.9.2, `.github/workflows`)

`tests.yml` runs the tests on x86_64-unknown-linux-gnu (debug, release, feature sets), x86_64-pc-windows-msvc, aarch64-apple-darwin, aarch64-unknown-linux-gnu, and wasm32 (`js`). `build.yml` builds only, release, for aarch64, armv7, x86_64 and i686 Android and aarch64-apple-ios; a feature powerset `cargo check` includes `libcrux-provider`. Upstream never runs tests on Android or on windows-gnu, and never tests `libcrux-provider` outside the powerset check; the results below are the only test runs of this combination on those targets.

## Results (`tests/mls.rs` 20, `tests/hpke.rs` 3)

- Linux x86_64: `cargo test --locked`, 23 passed.
- Android x86_64, emulator sdk_gphone64_x86_64, Android 15: NDK 28.2 clang, API 26 linker, test binaries run from `/data/local/tmp`, 23 passed.
- Android arm64, Pixel 6 Pro, Android 16: same, 23 passed.
- Windows x86_64 (tools/run/win, mingw-w64 cross-build): 23 passed.

## OpenMLS behaviour the design relies on

- The device's own PrivateMessage comes back as `ProcessedMessageContent::OwnPrivateMessage`, not as the error `CannotDecryptOwnMessage` the task text names; the plaintext kept at send is the only copy.
- `process_message` on a commit writes one record (`MessageSecrets`, the advanced handshake ratchet) before the commit is merged or discarded; a discard writes nothing, and the same commit cannot be decrypted again from that state. A crash between staging and settling therefore rolls back the transaction and stages again from the log.
- `StagedWelcome::new_from_welcome` deletes the KeyPackage it opened; a rollback of the transaction restores it, so `join_welcome` deletes the addressed KeyPackages after a refused Welcome.
- A committer drops a duplicate Remove of one leaf both by reference and inline; a received commit carrying two Removes of one leaf cannot be built through the public API, so the receiver side is untested.
- The `CommitBuilder` proposal filter also applies to the committer's own inline proposals.
- The `CommitBuilder` drops a ReInit proposal (openmls #751), and a receiver refuses an ExternalInit in a member commit (`ExternalInitProposalInRegularCommit`) before the rule hook sees it; a PreSharedKey proposal reaches the hook.
- `StagedWelcome::new_from_welcome` refuses a Welcome for a group already in storage (`GroupAlreadyExists`).

## Upgrade checklist

On an OpenMLS bump: `cargo test --locked` must open `protocol/tests/testdata/vectors/mls/storage_golden.json` (`tests/storage_golden.rs`); a failure there means a stored record changed and needs a migration. Regenerate the file only after the migration exists: `cargo test --locked --test storage_golden -- --ignored write_storage_golden`.

## Reproducible build

`client/release/reproducible/Dockerfile` pins debian bookworm-20261218, rustc 1.99.1 (`rust-toolchain.toml`), NDK r28c (28.2.13676358) and mingw-w64 GCC 12-win32 with binutils 2.40; `natives.sh` builds the four release natives with `--locked`, `--remap-path-prefix` and `--build-id=none` and prints their sha256 and the tool versions. Two clean container builds of one commit (db38eb3e30) gave equal hashes (sha256 prefixes): arm64-v8a bbc562ca, x86_64 7c1718b0, linux-x86-64 fc65e817, win32-x86-64 2d5c26cf. Recorded versions: rustc and cargo 1.99.1, NDK r28c clang 19.0.1 (28.2.13676358), mingw-w64 GCC 12-win32, GNU ld 2.40. `cache-key.sh` hashes the whole `client/engine/core/native` tree, the target and the flags for the dev cache; `FRESENCE_RELEASE=1` returns `none`.
