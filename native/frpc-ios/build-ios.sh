#!/bin/bash
# Builds the in-app frpc library (this folder) as a static C archive for the iOS app:
#   out/iphoneos/libfrpc.a        (device, arm64)
#   out/iphonesimulator/libfrpc.a (Apple-silicon simulator, arm64)
# Needs macOS with Xcode and Go (CI: actions/setup-go). composeApp/build.gradle.kts links whichever exists.
set -euo pipefail
cd "$(dirname "$0")"
MIN_IOS=15.0
export CGO_ENABLED=1 GOOS=ios GOARCH=arm64 GOFLAGS=-mod=mod
build() {
  local sdk=$1 target=$2
  local sysroot clang
  sysroot=$(xcrun --sdk "$sdk" --show-sdk-path)
  clang=$(xcrun --sdk "$sdk" -f clang)
  mkdir -p "out/$sdk"
  CC="$clang" CXX="$(xcrun --sdk "$sdk" -f clang++)" \
  CGO_CFLAGS="-isysroot $sysroot -target $target" \
  CGO_LDFLAGS="-isysroot $sysroot -target $target" \
    go build -buildmode=c-archive -tags ios -trimpath -ldflags "-s -w" -o "out/$sdk/libfrpc.a" .
  for sym in tph_frpc_start tph_frpc_stop tph_frpc_state tph_frpc_last_error tph_frpc_version; do
    nm -gU "out/$sdk/libfrpc.a" 2>/dev/null | grep -q "_${sym}\$" || { echo "error: $sym missing from out/$sdk/libfrpc.a"; exit 1; }
  done
  ls -la "out/$sdk/libfrpc.a"
}
build iphoneos "arm64-apple-ios${MIN_IOS}"
build iphonesimulator "arm64-apple-ios${MIN_IOS}-simulator"
