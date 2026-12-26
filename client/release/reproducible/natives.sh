#!/usr/bin/env bash
# Builds the release natives of client/engine/core/native for the four targets and prints
# "<sha256>  <path>" per library plus the tool versions.
# usage: natives.sh <repo root> <out dir>
set -euo pipefail

repo=$(realpath "$1")
out=$2
native=$repo/client/engine/core/native
ndk_bin=${ANDROID_NDK_HOME:?ANDROID_NDK_HOME is not set}/toolchains/llvm/prebuilt/linux-x86_64/bin
cargo_home=${CARGO_HOME:-$HOME/.cargo}

# ld writes it into the DLL header; a commit time here would break the CI cache, whose key is the sources alone.
export SOURCE_DATE_EPOCH=0
export CARGO_TARGET_DIR=$out/target
export CARGO_INCREMENTAL=0
export RUSTFLAGS="--remap-path-prefix=$native=/fresence/native --remap-path-prefix=$cargo_home=/cargo --remap-path-prefix=$CARGO_TARGET_DIR=/target -C link-arg=-Wl,--build-id=none"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER=$ndk_bin/aarch64-linux-android31-clang
export CARGO_TARGET_X86_64_LINUX_ANDROID_LINKER=$ndk_bin/x86_64-linux-android31-clang
export CARGO_TARGET_X86_64_PC_WINDOWS_GNU_LINKER=x86_64-w64-mingw32-gcc

cd "$native"
targets=(aarch64-linux-android x86_64-linux-android x86_64-unknown-linux-gnu x86_64-pc-windows-gnu)
cargo build --locked --release -p fresence-mls "${targets[@]/#/--target=}"

unoptimized_dependencies=(--config 'profile.dev.package."*".opt-level=0')
cargo "${unoptimized_dependencies[@]}" build --locked -p fresence-mls
cargo "${unoptimized_dependencies[@]}" run --locked -q -p uniffi-bindgen -- generate --library "$CARGO_TARGET_DIR/debug/libfresence_mls.so" --language kotlin --out-dir "$out/uniffi" --no-format

mkdir -p "$out/libs"
cp "$CARGO_TARGET_DIR/aarch64-linux-android/release/libfresence_mls.so" "$out/libs/arm64-v8a-libfresence_mls.so"
cp "$CARGO_TARGET_DIR/x86_64-linux-android/release/libfresence_mls.so" "$out/libs/x86_64-libfresence_mls.so"
cp "$CARGO_TARGET_DIR/x86_64-unknown-linux-gnu/release/libfresence_mls.so" "$out/libs/linux-x86-64-libfresence_mls.so"
cp "$CARGO_TARGET_DIR/x86_64-pc-windows-gnu/release/fresence_mls.dll" "$out/libs/win32-x86-64-fresence_mls.dll"

{
  (cd "$out/libs" && sha256sum -- *)
  echo "rustc: $(rustc --version)"
  echo "cargo: $(cargo --version)"
  echo "mingw-w64: $(x86_64-w64-mingw32-gcc --version | head -1)"
  echo "ndk clang: $("$ndk_bin/aarch64-linux-android31-clang" --version | head -1)"
  echo "ld: $(ld --version | head -1)"
} | tee "$out/natives.txt"
