# OpenMLS binding

Crate `fresence-mls`, rust 1.99.1 (`rust-toolchain.toml`), build output in `unsynced/native/target`. Direct pins: `openmls =0.9.2` with `default-features = false, features = ["libcrux-provider"]`; `hpke-rs`, `hpke-rs-libcrux`, `hpke-rs-crypto =0.7.0`, and `libcrux-ed25519 =0.0.9`, the versions `openmls_libcrux_crypto` 0.4.0 resolves. Ciphersuite `MLS_128_DHKEMX25519_AES128GCM_SHA256_Ed25519`.

Kotlin binding: uniffi `=0.33.0` proc macros, the object `MlsDevice`, the foreign traits `DeviceKey` and `GroupRules` and the Ed25519 functions of the device key (`src/sign.rs`) in `src/ffi.rs`. `:core:buildMlsHost` builds the debug host `.so`, `:core:generateMlsBindings` runs the `uniffi-bindgen` workspace member on it into `client/engine/core/build/generated/uniffi` (package `app.fresence.mls`, `uniffi.toml`), and `:core:test` loads the `.so` through JNA (`jna.library.path`). `:core:mlsAndroidLibs` and `:core:mlsDesktopLibs` build the release natives the apps pack.

## Dependencies

`locked-graph.txt` lists every crate built for the four targets with its licence and features. All licences are compatible with AGPL-3.0-only; the MPL-2.0 crates (hpke-rs, uniffi) are used unmodified.

CI checks security advisories with cargo-deny. `deny.toml` names each ignored one and why the code we call does not reach it.

I found no public audit of the versions used here. The SRLabs audit of OpenMLS (2026-05-27) predates the 0.9 line. The libcrux primitives come from formally verified code; the crates that connect them have no audit or proof. `tests/hpke.rs` runs the RFC 9180 `mode_psk` vectors.

## OpenMLS behaviour the code relies on

- The device's own PrivateMessage comes back as `ProcessedMessageContent::OwnPrivateMessage`, not as an error; the plaintext kept at send is the only copy.
- `process_message` on a commit writes one record (`MessageSecrets`, the advanced handshake ratchet) before the commit is merged or discarded; a discard writes nothing, and the same commit cannot be decrypted again from that state. A crash between staging and settling therefore rolls back the transaction and stages again from the log.
- `StagedWelcome::new_from_welcome` deletes the KeyPackage it opened; a rollback of the transaction restores it, so `join_welcome` deletes the addressed KeyPackages after a refused Welcome.
- A committer drops a duplicate Remove of one leaf both by reference and inline; a received commit carrying two Removes of one leaf cannot be built through the public API, so the receiver side is untested.
- The `CommitBuilder` proposal filter also applies to the committer's own inline proposals.
- The `CommitBuilder` drops a ReInit proposal (openmls #751), and a receiver refuses an ExternalInit in a member commit (`ExternalInitProposalInRegularCommit`) before the rule hook sees it; a PreSharedKey proposal reaches the hook.
- `StagedWelcome::new_from_welcome` refuses a Welcome for a group already in storage (`GroupAlreadyExists`).

## Upgrade checklist

On an OpenMLS bump: `cargo test --locked` must open `protocol/tests/testdata/vectors/mls/storage_golden.json` (`tests/storage_golden.rs`); a failure there means a stored record changed and needs a migration. Regenerate the file only after the migration exists: `cargo test --locked --test storage_golden -- --ignored write_storage_golden`.

## Reproducible build

`client/release/reproducible/Dockerfile` pins the toolchains, and `natives.sh` builds the four release libraries in it and prints their sha256. Two clean builds of one commit gave the same hashes.
