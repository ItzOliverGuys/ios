#!/usr/bin/env bash
set -euo pipefail

# Cross-compiles native/hoster-ui-rs into libhoster_ui.so for Android ABIs
# with 16 KB ELF page alignment and zero crates.io dependencies.
#
# Usage:
#   native/hoster-ui-rs/build-hoster-ui.sh <output-jniLibs-dir> [abi1 abi2 ...]

OUT_DIR="${1:?output directory required}"
shift
if [ "$#" -gt 0 ]; then
  ABIS=("$@")
else
  ABIS=(arm64-v8a armeabi-v7a x86_64)
fi

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
NDK="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-}}"
if [ -z "$NDK" ] || [ ! -d "$NDK" ]; then
  echo "ANDROID_NDK_HOME is not set or does not exist" >&2
  exit 1
fi

TOOLCHAIN="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
if [ ! -d "$TOOLCHAIN" ]; then
  echo "NDK llvm toolchain not found at $TOOLCHAIN" >&2
  exit 1
fi

MAP_FILE="$SCRIPT_DIR/libhoster_ui.map"

for ABI in "${ABIS[@]}"; do
  case "$ABI" in
    arm64-v8a)
      TARGET="aarch64-linux-android"
      LINKER="$TOOLCHAIN/aarch64-linux-android26-clang"
      CARGO_ENV_TARGET="AARCH64_LINUX_ANDROID"
      ;;
    armeabi-v7a)
      TARGET="armv7-linux-androideabi"
      LINKER="$TOOLCHAIN/armv7a-linux-androideabi26-clang"
      CARGO_ENV_TARGET="ARMV7_LINUX_ANDROIDEABI"
      ;;
    x86_64)
      TARGET="x86_64-linux-android"
      LINKER="$TOOLCHAIN/x86_64-linux-android26-clang"
      CARGO_ENV_TARGET="X86_64_LINUX_ANDROID"
      ;;
    *)
      echo "Unsupported ABI: $ABI" >&2
      exit 1
      ;;
  esac

  echo "=== Building libhoster_ui.so for $ABI ($TARGET) ==="
  env \
    "CARGO_TARGET_${CARGO_ENV_TARGET}_LINKER=$LINKER" \
    "CARGO_TARGET_${CARGO_ENV_TARGET}_RUSTFLAGS=-C link-arg=-Wl,-z,max-page-size=16384 -C link-arg=-Wl,--version-script=$MAP_FILE -C link-arg=-Wl,--gc-sections" \
    cargo build \
      --manifest-path "$SCRIPT_DIR/Cargo.toml" \
      --release \
      --offline \
      --target "$TARGET"

  SRC_SO="$SCRIPT_DIR/target/$TARGET/release/libhoster_ui.so"
  mkdir -p "$OUT_DIR/$ABI"
  cp "$SRC_SO" "$OUT_DIR/$ABI/libhoster_ui.so"
  ls -lh "$OUT_DIR/$ABI/libhoster_ui.so"
done
