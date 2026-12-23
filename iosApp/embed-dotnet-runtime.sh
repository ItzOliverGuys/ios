#!/bin/sh
# Xcode build phase: puts the embedded .NET (Mono) runtime into the app bundle.
#  - Frameworks/: libmonosgen-2.0, its components and the System.*.Native libraries (from the Mono
#    runtime pack that :shared downloads from nuget.org at build time; never committed).
#  - dotnet/: the base class library assemblies from the same pack, plus PocketHost.Bootstrap.dll
#    (the app's own managed entry point, built from iosApp/Bootstrap) and the Microsoft packages it
#    references (System.Security.Permissions, System.Windows.Extensions, System.IO.Packaging), which .NET Framework code
#    such as Terraria's embedded Newtonsoft.Json and the runtime pack's WindowsBase facade need and
#    the base class library lacks; Mono.Cecil,
#    with which the bootstrap patches the app's own copy of the downloaded server; and our inert
#    System.Windows.Forms stand-in (iosApp/Compat), which some server methods mention.
# Globalization data: none to copy. The .NET 10 iOS runtime packs ship no ICU data file (no
#    icudt*.dat); on iOS CoreLib uses Apple's globalization (libSystem.Globalization.Native links
#    the system libicucore), and the app runs invariant mode with PredefinedCulturesOnly=false by
#    default (see tph_mono_init). This holds for both iossimulator-arm64 and ios-arm64.
# Nothing from Terraria is bundled: the server files are downloaded from terraria.org in the app.
set -eu

case "${PLATFORM_NAME}" in
  iphonesimulator) RID=iossimulator-arm64 ;;
  iphoneos) RID=ios-arm64 ;;
  *) echo "error: unsupported platform ${PLATFORM_NAME}"; exit 1 ;;
esac

PACK="${SRCROOT}/../shared/build/mono-runtime/${RID}/runtimes/${RID}"
APP="${TARGET_BUILD_DIR}/${WRAPPER_NAME}"
BOOTSTRAP_DIR="${SRCROOT}/Bootstrap/bin/Release/net10.0"
BOOTSTRAP="${BOOTSTRAP_DIR}/PocketHost.Bootstrap.dll"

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
# iPhone: the ios-arm64 pack's libmonosgen-2.0.dylib loads its components (marshal-ilgen, ...) as
# separate dylibs, but that pack ships the components only as static libraries. Without
# marshal-ilgen the interpreter crashes (SIGSEGV in emit_native_wrapper_ilgen) the first time it
# compiles a P/Invoke. The simulator pack has libmono-component-marshal-ilgen.dylib, which is why
# the simulator worked. So on iPhone, relink libmonosgen-2.0.dylib from the static runtime with
# marshal-ilgen built in and the other components as their stubs (same install name and exports).
if [ "${PLATFORM_NAME}" = "iphoneos" ]; then
  N="${PACK}/native"
  OUT="${DERIVED_FILE_DIR:-${TARGET_TEMP_DIR}}/mono-static/libmonosgen-2.0.dylib"
  mkdir -p "$(dirname "${OUT}")"
  set -- \
    -dynamiclib -arch arm64 -isysroot "$(xcrun --sdk iphoneos --show-sdk-path)" \
    -miphoneos-version-min="${IPHONEOS_DEPLOYMENT_TARGET:-15.0}" \
    -install_name "@rpath/libmonosgen-2.0.dylib" \
    -Wl,-force_load,"${N}/libmonosgen-2.0.a" \
    "${N}/libmono-component-marshal-ilgen-static.a" \
    "${N}/libmono-component-debugger-stub-static.a" \
    "${N}/libmono-component-hot_reload-stub-static.a" \
    "${N}/libmono-component-diagnostics_tracing-stub-static.a" \
    -framework CoreFoundation -framework Foundation -lz -liconv -lc++ -lobjc
  if xcrun --sdk iphoneos clang "$@" -o "${OUT}"; then
    echo "note: relinked libmonosgen-2.0.dylib with marshal-ilgen (static components)"
  else
    echo "warning: strict relink failed; retrying with -undefined dynamic_lookup"
    xcrun --sdk iphoneos clang "$@" -Wl,-undefined,dynamic_lookup -o "${OUT}"
  fi
  cp -f "${OUT}" "${APP}/Frameworks/libmonosgen-2.0.dylib"
fi
cp -f "${PACK}"/lib/net10.0/*.dll "${APP}/dotnet/"
cp -f "${PACK}"/native/System.Private.CoreLib.dll "${APP}/dotnet/"
cp -f "${BOOTSTRAP}" "${APP}/dotnet/"
# The bootstrap's dependencies (Microsoft's and Mono.Cecil, MIT; our System.Windows.Forms stand-in). Only top-level managed assemblies of the
# bootstrap's own build output; the runtimes/win folder (Windows-only implementations) is skipped.
for dep in "${BOOTSTRAP_DIR}"/*.dll; do
  case "$(basename "${dep}")" in
    PocketHost.Bootstrap.dll) ;;
    Terraria*|FNA*|ReLogic*|tModLoader*|MonoMod*) echo "error: ${dep} must not be bundled"; exit 1 ;;
    *) cp -f "${dep}" "${APP}/dotnet/" ;;
  esac
done
for required in System.Security.Permissions.dll System.IO.Packaging.dll Mono.Cecil.dll System.Windows.Forms.dll PocketHost.TmlHooks.dll; do
  if [ ! -f "${APP}/dotnet/${required}" ]; then
    echo "error: ${required} missing from ${BOOTSTRAP_DIR} (restore/build iosApp/Bootstrap)"
    exit 1
  fi
done

# --- System.Private.CoreLib AOT image for the interpreter -----------------------------------
# On Apple silicon (simulator and device) this Mono build cannot map writable+executable memory,
# so it cannot generate its trampolines at run time (MONO_AOT_MODE_INTERP_ONLY asserts in
# mono_global_codeman_reserve). The supported setup is MONO_AOT_MODE_INTERP with CoreLib
# compiled by the matching AOT cross compiler with --aot=interp: that image carries the
# trampolines and wrappers, and all managed code (CoreLib included) still runs in the
# interpreter. It goes to Frameworks/, with a symlink from dotnet/ where Mono's AOT loader looks.
CROSS="${SRCROOT}/../shared/build/mono-runtime/${RID}/aot-cross/tools/mono-aot-cross"
case "${PLATFORM_NAME}" in
  iphonesimulator) CLANG_TARGET="arm64-apple-ios${IPHONEOS_DEPLOYMENT_TARGET:-15.0}-simulator" ;;
  *) CLANG_TARGET="arm64-apple-ios${IPHONEOS_DEPLOYMENT_TARGET:-15.0}" ;;
esac
AOT_WORK="${TARGET_TEMP_DIR:-${SRCROOT}/../build/ios-aot}/mono-aot-${RID}"
CORELIB="${PACK}/native/System.Private.CoreLib.dll"
AOT_DYLIB="${AOT_WORK}/System.Private.CoreLib.dll.dylib"
AOT_STAMP="${AOT_WORK}/stamp"
corelib_sum="$(shasum -a 256 "${CORELIB}" | cut -d' ' -f1)-$(shasum -a 256 "${CROSS}" 2>/dev/null | cut -d' ' -f1)"

aot_compile_corelib() {
  [ -f "${CROSS}" ] || { echo "error: ${CROSS} not found (re-run ./gradlew :shared:downloadMonoRuntime...)"; return 1; }
  chmod +x "${CROSS}"
  rm -rf "${AOT_WORK}" && mkdir -p "${AOT_WORK}/in"
  cp -f "${CORELIB}" "${AOT_WORK}/in/"
  # Same AOT arguments the .NET Apple build uses for JustInterp mode, as assembly output.
  (cd "${AOT_WORK}/in" && MONO_PATH="${AOT_WORK}/in" MONO_ENV_OPTIONS="" "${CROSS}" -O=gsharedvt \
    "--aot=mtriple=arm64-ios,mattr=+crc,interp,asmonly,outfile=${AOT_WORK}/System.Private.CoreLib.dll.s,temp-path=${AOT_WORK},nimt-trampolines=2000,ntrampolines=40000,nrgctx-fetch-trampolines=256,ngsharedvt-trampolines=4400,nftnptr-arg-trampolines=4000,nrgctx-trampolines=110000" \
    System.Private.CoreLib.dll) || return 1
  xcrun -sdk "${PLATFORM_NAME}" clang -target "${CLANG_TARGET}" -c \
    "${AOT_WORK}/System.Private.CoreLib.dll.s" -o "${AOT_WORK}/System.Private.CoreLib.dll.o" || return 1
  # The image's references into the runtime are resolved by Mono itself, not by the linker.
  xcrun -sdk "${PLATFORM_NAME}" clang -target "${CLANG_TARGET}" -dynamiclib \
    -Wl,-undefined,dynamic_lookup -install_name "@rpath/System.Private.CoreLib.dll.dylib" \
    "${AOT_WORK}/System.Private.CoreLib.dll.o" -o "${AOT_DYLIB}" || return 1
  echo "${corelib_sum}" > "${AOT_STAMP}"
}

if [ -f "${AOT_DYLIB}" ] && [ "$(cat "${AOT_STAMP}" 2>/dev/null)" = "${corelib_sum}" ]; then
  echo "Reusing AOT-compiled System.Private.CoreLib (${RID})"
elif aot_compile_corelib; then
  echo "AOT-compiled System.Private.CoreLib for the interpreter (${RID}, --aot=interp)"
else
  # Without it the interpreter cannot start on Apple silicon; the app reports that honestly.
  if [ "${PLATFORM_NAME}" = "iphonesimulator" ]; then
    echo "error: AOT compilation of System.Private.CoreLib failed"
    exit 1
  fi
  echo "warning: AOT compilation of System.Private.CoreLib failed for ${RID}; the device engine stays unavailable"
fi
if [ -f "${AOT_DYLIB}" ]; then
  # Frameworks/, not dotnet/: iOS runs only signed code, and the tools that re-sign a sideloaded
  # app (AltStore, Sideloadly, SideStore, ...) sign the dylibs in Frameworks/. The app tells Mono
  # loads it through the dotnet/ symlink below (see tph_mono_init).
  rm -f "${APP}/dotnet/System.Private.CoreLib.dll.dylib"
  cp -f "${AOT_DYLIB}" "${APP}/Frameworks/"
  # Mono's AOT loader opens "<CoreLib>.dylib" next to CoreLib: point it at the signed copy.
  ln -sf "../Frameworks/System.Private.CoreLib.dll.dylib" "${APP}/dotnet/System.Private.CoreLib.dll.dylib"
  if [ "${PLATFORM_NAME}" = "iphonesimulator" ]; then
    codesign --force --sign - --timestamp=none "${APP}/Frameworks/System.Private.CoreLib.dll.dylib"
  fi
fi
echo "Embedded Mono runtime (${RID}) and $(ls "${APP}/dotnet" | wc -l | tr -d ' ') managed assemblies"
