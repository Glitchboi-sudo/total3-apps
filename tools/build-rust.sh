#!/bin/bash
# Build a Rust cdylib crate for the device (arm64) with the pinned NDK and copy the .so files
# into an Android jniLibs directory.
#   tools/build-rust.sh <crate-dir> <jniLibs-dir>
# Example: tools/build-rust.sh apps/knownfc/core apps/knownfc/app/src/main/jniLibs
# The crate pins its Rust version in rust-toolchain.toml; rustup must be installed (~/.cargo/bin).
set -euo pipefail
. "$(dirname "$0")/lib.sh"
. "$T3_TOOLS/versions.conf"
[ $# -eq 2 ] || { echo "usage: $0 <crate-dir> <jniLibs-dir>" >&2; exit 2; }
CRATE="$(cd "$1" && pwd)"; mkdir -p "$2"; OUT="$(cd "$2" && pwd)"
[ -f "$CRATE/Cargo.toml" ] || t3_die "$CRATE has no Cargo.toml."
CARGO="${CARGO:-$HOME/.cargo/bin/cargo}"
[ -x "$CARGO" ] || t3_die "cargo not found at $CARGO. Install rustup (https://rustup.rs) for this user."
NDK="$ANDROID_HOME/ndk/$NDK_VERSION"
# The NDK ships one prebuilt toolchain per host system (the macOS one is universal).
case "$(uname -s)" in
  Darwin) NDK_HOST=darwin-x86_64 ;;
  Linux) NDK_HOST=linux-x86_64 ;;
  *) t3_die "no NDK toolchain known for $(uname -s). Build on macOS or Linux." ;;
esac
BIN="$NDK/toolchains/llvm/prebuilt/$NDK_HOST/bin"
API=35
[ -x "$BIN/aarch64-linux-android$API-clang" ] || t3_die "NDK $NDK_VERSION not found at $NDK. Run tools/setup.sh."
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$BIN/aarch64-linux-android$API-clang"
export CC_aarch64_linux_android="$BIN/aarch64-linux-android$API-clang"
export AR_aarch64_linux_android="$BIN/llvm-ar"
export PATH="$HOME/.cargo/bin:$PATH"
(cd "$CRATE" && "$CARGO" build --release --target aarch64-linux-android)
mkdir -p "$OUT/arm64-v8a"
found=0
for so in "$CRATE"/target/aarch64-linux-android/release/*.so; do
  [ -f "$so" ] || continue
  cp "$so" "$OUT/arm64-v8a/"; found=1
  echo "native: $OUT/arm64-v8a/$(basename "$so") ($(wc -c < "$so" | tr -d ' ') bytes)"
done
[ "$found" = 1 ] || t3_die "the crate produced no .so. Its Cargo.toml needs crate-type = [\"cdylib\"]."
