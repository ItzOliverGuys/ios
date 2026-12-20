# iOS port (Kotlin Multiplatform) — phase 1

Goal of this phase: start a vanilla Terraria server **on the iPhone itself**.

## Layout

| Module | What it is |
|---|---|
| `shared/` | Kotlin Multiplatform core (androidTarget, iosArm64, iosSimulatorArm64). Platform-free models and logic moved out of `app/`, the `Engine` interface, and in `iosMain` the Darwin engine. |
| `composeApp/` | Compose Multiplatform UI for iOS (iOS targets only for now, so the Android app's Compose is untouched). Builds `ComposeApp.framework`. |
| `iosApp/` | The Xcode app (XcodeGen spec `project.yml`, SwiftUI entry, `Info.plist`), the build phase that embeds the .NET runtime, and `Bootstrap/` (the app's own managed entry point). |
| `app/` | The Android app, unchanged in behaviour; it now depends on `:shared` and has `ProotEngine`, an `Engine` adapter over its existing controllers. |

## How the Darwin engine runs a server

iOS gives an app no second process (no fork/exec) and no JIT on devices, so the server runs
in-process:

1. `:shared` downloads the .NET Mono runtime pack (`Microsoft.NETCore.App.Runtime.Mono.<rid>`,
   version in `gradle.properties`) from nuget.org at build time. Nothing from it is committed.
2. Kotlin/Native cinterop (`shared/src/nativeInterop/cinterop/mono.def`) binds the Mono embedding
   API plus a small C shim; the frameworks link `libmonosgen-2.0`.
3. The Xcode build phase copies `libmonosgen-2.0`, its components and the `System.*.Native`
   libraries into `Frameworks/`, and the base class library plus `PocketHost.Bootstrap.dll` into
   `dotnet/` in the app bundle.
4. At Start, the app writes `serverconfig.txt`, opens two pipes, starts Mono once in
   **interpreter-only mode** on a 16 MB-stack thread, and runs the bootstrap with
   `run <TerrariaServer.exe> -nogns -config <path>`. The bootstrap points `Console.Out/Error/In`
   at the pipes (iOS has no console for apps) and invokes Terraria's entry point. The app reads
   the console pipe into the Console screen and writes commands (`exit` to stop) to the other.
5. Vanilla `TerrariaServer.exe` + `FNA.dll` are downloaded at runtime from terraria.org with
   range requests (the zip parsing is shared with Android; transport is NSURLSession, inflate is
   zlib). Terraria is never bundled.

## Build locally (macOS with Xcode)

```sh
dotnet build -c Release iosApp/Bootstrap/PocketHost.Bootstrap.csproj   # .NET 10 SDK
./gradlew :shared:downloadMonoRuntimeIosSimulatorArm64
brew install xcodegen && (cd iosApp && xcodegen generate)
open iosApp/iosApp.xcodeproj
```

## Known limits (honest status)

- **Simulator only.** CI builds and runs it on the iOS simulator. The simulator allows JIT, so a
  simulator run does not prove device behaviour. On a device the engine reports itself
  unavailable: interpreter mode there needs an AOT-compiled `System.Private.CoreLib` (Mono AOT
  cross compiler, `MONO_AOT_MODE_INTERP`) and a statically linked runtime with a P/Invoke table
  for the `System.*.Native` libraries. Neither is built yet.
- **Vanilla Terraria only.** tModLoader needs .NET 8 with JIT-generated MonoMod detours (W^X),
  which iOS forbids. It is refused.
- `TerrariaServer.exe` is a .NET Framework 4 assembly; the embedded runtime is .NET 10's Mono
  (CoreLib, with the mscorlib facade). Whether every API Terraria calls exists there (for example
  `Console.Title`, which may be unsupported on iOS) is only known from the CI experiment step.
- If managed code calls `Environment.Exit`, the whole app exits (it is the same process).
- Mono starts once per process and cannot be restarted; a second server run in one session is
  untested.
- Storage (same layout and profile format as Android): each server's files are in
  `Documents/tML Pocket Hoster/servers/<uuid>/` (`serverconfig.txt`, `SaveData/Worlds`,
  `logs/latest.log`), shown by the Files app under On My iPhone > Pocket Hoster
  (`UIFileSharingEnabled`, `LSSupportsOpeningDocumentsInPlace`). Profiles are
  `server.properties` files (Android's keys and format) in Application Support
  `PocketHoster/profiles/<uuid>/`, out of Files. Downloaded Terraria server files stay in
  Application Support. Files from earlier builds' `worlds/` and `terraria-save/` folders are
  moved to `tML Pocket Hoster/Recovered/` on first launch. The Files app shows the folder
  names on disk (including the server ids); the in-app Files tab shows servers by name.
