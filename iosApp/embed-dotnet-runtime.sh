#!/bin/sh
# Xcode build phase: puts the embedded .NET (Mono) runtime into the app bundle.
#  - Frameworks/: libmonosgen-2.0, its components and the System.*.Native libraries (from the Mono
#    runtime pack that :shared downloads from nuget.org at build time; never committed).
#  - dotnet/: the base class library assemblies from the same pack, plus PocketHost.Bootstrap.dll
#    (the app's own managed entry point, built from iosApp/Bootstrap).
# Nothing from Terraria is bundled: the server files are downloaded from terraria.org in the app.
set -eu

case "${PLATFORM_NAME}" in
  iphonesimulator) RID=iossimulator-arm64 ;;
  iphoneos) RID=ios-arm64 ;;
  *) echo "error: unsupported platform ${PLATFORM_NAME}"; exit 1 ;;
esac

PACK="${SRCROOT}/../shared/build/mono-runtime/${RID}/runtimes/${RID}"
APP="${TARGET_BUILD_DIR}/${WRAPPER_NAME}"
BOOTSTRAP="${SRCROOT}/Bootstrap/bin/Release/net10.0/PocketHost.Bootstrap.dll"

if [ ! -d "${PACK}/native" ]; then
  echo "error: Mono runtime pack not found at ${PACK}. Run ./gradlew :shared:downloadMonoRuntimeIosSimulatorArm64 (or IosArm64)."
  exit 1
fi
if [ ! -f "${BOOTSTRAP}" ]; then
  echo "error: ${BOOTSTRAP} not built. Run: dotnet build -c Release iosApp/Bootstrap/PocketHost.Bootstrap.csproj"
  exit 1
fi

mkdir -p "${APP}/Frameworks" "${APP}/dotnet"
for lib in "${PACK}"/native/*.dylib; do
  cp -f "${lib}" "${APP}/Frameworks/"
  # Every arm64 binary must be signed to load; ad-hoc is enough on the simulator.
  if [ "${PLATFORM_NAME}" = "iphonesimulator" ]; then
    # The pack's dylibs ship ad-hoc signed already; only re-sign when needed, with no
    # secure timestamp (a clock-skew warning from the timestamp server failed the phase).
    dest="${APP}/Frameworks/$(basename "${lib}")"
    codesign --verify "${dest}" 2>/dev/null || codesign --force --sign - --timestamp=none "${dest}"
  fi
done
cp -f "${PACK}"/lib/net10.0/*.dll "${APP}/dotnet/"
cp -f "${PACK}"/native/System.Private.CoreLib.dll "${APP}/dotnet/"
cp -f "${BOOTSTRAP}" "${APP}/dotnet/"
echo "Embedded Mono runtime (${RID}) and $(ls "${APP}/dotnet" | wc -l | tr -d ' ') managed assemblies"
