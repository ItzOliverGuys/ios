# Developer notes

Detailed technical notes moved from the README. Some sections describe earlier phases of the app.

## Configuration

- **Application ID:** `com.tml.pockethoster`
- **Minimum SDK:** 26
- **UI:** Jetpack Compose + Material 3, system light/dark theme with a near-black grid background and lime accent
- **Navigation:** Floating bottom bar with Home, Console, Create (+) action, Files and Profile
- **Persistence:** everything in private app storage: server profiles in `filesDir/profiles/<serverId>/server.properties`, server files in `filesDir/servers/<serverId>/`. Server files are shared with other apps through the system file picker by a `DocumentsProvider` (no storage permissions at all)
- **Build target:** Android Debug APK

## Project structure

```
app/src/main/java/com/tml/pockethoster/
├── MainActivity.kt
├── data/          # server profiles, private file storage, migration
├── domain/        # server models, validation and software types
├── provider/      # DocumentsProvider exposing servers/ to the system file picker
├── install/       # Installations: sources, downloader, verification, extraction, jobs (plain Kotlin)
├── compat/        # researched compatibility data + recommendation engine (plain Kotlin; data in assets/compat/)
├── service/       # install foreground service, notifications, controller
└── ui/
    ├── components/  # reusable Compose components (cards, grid, empty state)
    ├── model/       # UI mappings for software and world settings
    ├── navigation/  # floating bottom navigation and MainScreen
    ├── screens/     # Home, Create wizard, Console, Files, Profile & Settings
    └── theme/       # Material 3 theme and colors
```

## Navigation performance note

All four bottom-navigation destinations are composed together at startup and kept alive in place:

- Switching tabs only changes which composed destination is drawn, receives input and is exposed to accessibility. First clicks no longer load screen classes, build icons or run debug-build JIT on demand.
- `GridBackground` is mounted once in `MainScreen`, so switching tabs does not recreate its canvases or restart the Liquid Glass animation loop.
- Hidden tabs skip drawing and semantics, block no touches because the selected tab's full-size layer is on top, and have focus cleared when leaving a tab.
- Tab scroll/text state still survives configuration changes through `rememberSaveable` and `SaveableStateHolder`.

## Building

The project is built in CI with GitHub Actions (`.github/workflows/android-build.yml`):

- Every push to `main` and pull request targeting `main`
- Manual runs via `workflow_dispatch`
- Output artifacts (raw `.apk` files, not zipped): `tML-Pocket-Hoster-arm64-v8a-debug.apk` and `tML-Pocket-Hoster-armeabi-v7a-debug.apk`

Local build requires JDK 17 and the Android SDK (API 36):

```bash
./gradlew assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

## Server profiles

The Create (+) action opens a five-step wizard: basic information, version, memory, world settings and review. Confirming creation validates the input, generates a unique ID, writes the profile atomically to `filesDir/profiles/<serverId>/server.properties` and creates the server's empty files folder `filesDir/servers/<serverId>/`. Profiles are reloaded on app start. Create does not start the server: for a tModLoader server it copies tModLoader into the server's own folder (progress on its Home card), then lands on Home with a short note to add mods in Files or Mods & Workshop and press Start, which generates the world. Metadata and settings always remain in private app storage.

Tapping a Home server card opens its details. From there the saved configuration can be edited and validated, or the server profile and its app-owned data directory can be permanently deleted after confirmation. Editing preserves the server ID, creation time, selected software and data directory; software is chosen only during creation and shown read-only afterward. Profile updates use an atomic replace so a failed write does not overwrite the existing configuration.

The settings icon on a server card opens that server's dedicated settings screen directly, loaded by its UUID from `ServerRepository`. Settings are grouped into General (name, read-only software and saved version), World and Network, with validation and immediate updates to Home and Server Details. The global Profile tab remains separate for app-wide settings.

- **Version selection:** no version discovery is implemented, so no versions are invented or offered. Profiles are saved without a version.
- **Memory:** per-server memory limits are not configurable because no server runtime is available. The wizard only shows device RAM for reference.
- **World settings:** Terraria-supported world name, size, difficulty, seed, max players and port.

### Public IP (frp relay) and the single port

- A server has **one port** (`WorldSettings.port`). The game listens on it, and with Public IP on, `frpc` asks the relay to open the same number, so players join `<relay>:<port>` and Wi-Fi players `<phone IP>:<port>`. `PublicIpConfig.remotePort` only mirrors it; `UnifiedPort.reconcile` folds the separate public port older profiles saved into the single port on load (the saved public port wins when the relay accepts it).
- Public IP uses one relay only: freefrp.com (`FreeFrpRelay`: 140.238.31.98, control port 8000, token `public.freefrp.com`, frps 0.68.0, open ports 10000–60000, as its page listed on 2026-12-20). There is no relay picker; the Network page has only the toggle and the port. With Public IP on, the port must be in 10000–60000 (`ValidationIssue.FRP_PORT_OUTSIDE_RELAY_RANGE`).
- Earlier builds offered frp.wo25.net (`wo25`), freefrp.net (`freefrp_net`) and a custom relay (`custom`). Those profiles load as freefrp.com, `UnifiedPort.reconcile` moves a port outside 10000–60000 into it, and `ServerRepository.loadServer` rewrites the file once so it stops carrying the old relay keys.
- One port, three places: serverconfig.txt `port=` (neither launch passes `-port`), frpc.toml `localPort` and `remotePort`, all from `ServerPort.of(server)`; `FrpLinuxLaunchTest.serverConfigLaunchArgsAndFrpcAllUseTheSamePort` checks they agree.
- frpc version: frp asks that frpc is never newer than frps. Setup installs the newest frpc of freefrp.com's frps minor (0.68.x) and the service runs that one when several are installed (`FrpcVersion`). frpc 0.72+ ships fatedier/yamux 0.3.x, which closes the whole relay session when one write to the relay stays blocked for 10 s; frps 0.68 then keeps the player's stream until its keepalive times out. That is the leading suspect for joins that stall on "Receiving tile data" through the relay while LAN joins work. It is not confirmed on a device.
- frpc.toml only uses keys frpc 0.68 knows (frpc rejects unknown keys): TLS on, `tcpMux = true` (must match freefrp.com's frps), `poolCount = 1`, no encryption, compression or bandwidth limit. frpc runs with `GODEBUG=asyncpreemptoff=1` to cut ptrace stops under PRoot.
- frpc cannot run outside PRoot from a downloaded file: Android (targetSdk 29+) refuses to exec files in app storage. Running it natively would mean shipping frpc in the APK as a native library, a packaging change not made here.
- The console prints `Relay: frp proxy <name> started on freefrp.com:<port> -> 127.0.0.1:<port>` when frpc reports the proxy started, and Relay lines when frpc cannot reach the game server, loses the relay session, or reconnects.

## Private storage and the system file picker

The app requests no storage permissions (no `MANAGE_EXTERNAL_STORAGE`, no legacy storage access, no root). Everything lives in private app storage:

```
filesDir/
├── servers/<server-uuid>/   server files only — the one folder shared with other apps
├── profiles/<server-uuid>/server.properties   server profiles (never shared)
├── migration/               journal and staging for moving files from the old shared folder
├── linux/distros/{debian-13,ubuntu-24.04}/   installed root filesystems (Installations)
├── runtimes/dotnet/<version>/                installed .NET runtimes, shared by both distros
├── software/{terraria,tmodloader}/<version>/ installed server software
├── downloads/temporary/                      .part downloads and extraction staging
└── installations/{jobs,manifests}/           install job state and install manifests
```

A new server's folder is created empty; the app adds no `world`, `config`, `mods` or `logs` folders of its own. Profiles, settings and migration state are kept outside `servers/`, so nothing but server files is ever exposed. Versions before Phase 3.5 kept each profile at `servers/<uuid>/server.properties`; on first use it is copied to `profiles/<uuid>/`, read back, and only then removed from the server folder (an interrupted move is finished next time, and a `server.properties` that is not this app's own profile, e.g. one written by server software, is never touched).

### Document provider ("Open from" in the system picker)

`com.tml.pockethoster.provider.ServerDocumentsProvider` (authority `com.tml.pockethoster.documents`) exposes `filesDir/servers/` and nothing else through the Storage Access Framework, so the Files app and any app's file picker can browse and change server files while they stay in private storage.

- **One provider, one root:** root ID `tml-pocket-hoster-servers`, title **tML Pocket Hoster — Servers**, summary "N servers", available space reported, flags `FLAG_SUPPORTS_CREATE | FLAG_SUPPORTS_IS_CHILD | FLAG_LOCAL_ONLY | FLAG_SUPPORTS_SEARCH`.
- **Server folders show the server's name** (from its profile); their document IDs stay UUID-based (`servers/<uuid>/…`), so renaming a server never breaks a grant. A folder without a profile shows its UUID.
- **Operations:** list, open for read/write (`r`, `w`, `wt`, `wa`, `rw`, `rwt`), create files and folders, rename, delete, copy, move, search and `isChildDocument` (so apps can be granted a whole server folder). Rows carry display name, MIME type, size, last-modified time and accurate `FLAG_SUPPORTS_WRITE / DELETE / RENAME / MOVE / COPY / REMOVE` and `FLAG_DIR_SUPPORTS_CREATE` flags.
- **Rules:** server folders themselves can be filled but not renamed, moved or deleted from outside the app (they belong to profiles; delete a server from the app instead). Nothing can be created at the top level. Copies and moves stay inside one server, like in the app. Nothing is overwritten: new, renamed, copied and moved items get a free `name (1).ext` name.
- **Safety:** document IDs are never trusted. Every segment is validated, the second must be a server UUID, the resolved path must stay inside the canonical `servers/` folder, and no part of it may be a symbolic link, so `..`, absolute paths and links cannot reach profiles, other private files or another server. Deletes never follow links. Missing or invalid documents fail with `FileNotFoundException`; refused operations with `UnsupportedOperationException`.
- **Change notifications:** the provider notifies the folder (and the roots when a server is added or removed) after every change, including when a writer closes a file. The in-app Files screen announces its own changes the same way and watches the provider, so both show the same real files after a refresh — there is no second copy and nothing to sync.
- The manifest registers it with `android:exported="true"`, `android:grantUriPermissions="true"`, `android:permission="android.permission.MANAGE_DOCUMENTS"` and the `android.content.action.DOCUMENTS_PROVIDER` intent filter.

All path and ID logic lives in the plain-Kotlin `ServerDocumentTree`, which the unit tests exercise directly.

### Moving files from the old shared folder

Phase 3.4 kept server files in a shared folder chosen with the system folder picker (`…/tML Pocket Hoster/servers/<uuid>/`). They are copied into `filesDir/servers/<uuid>/`:

- **Automatically**, on start, when the folder chosen in the earlier version still has its persisted grant.
- **"Import from old location"** (the icon next to refresh on the Files tab, and a prompt when the old folder can no longer be read): pick the old `tML Pocket Hoster` folder, its `servers` folder or the folder containing it. Without a grant the app cannot read shared files at all and asks for no broad permission to do so; the picker's grant is used once and not kept.

Only folders named with the UUID of an existing server are copied (UUIDs and profiles stay as they are); other folders are reported and left. Each file is copied to a staging folder outside `servers/`, its SHA-256 (and reported size) checked against the source, and only then renamed into place, so an interrupted run never leaves a half-written file among server files. Nothing in private storage is overwritten: identical files count as done, different ones are reported as conflicts and kept. Failures are per item and reported ("Moved N files…, K items could not be moved…"); running again copies only what is missing (a journal in `filesDir/migration/` records progress and completion). When there is no old data this is a no-op. **The originals are never deleted**: the Files tab says they were left in the old folder and can be deleted once you have checked your servers. After a complete automatic migration the old folder's grant is released.

### Files screen

The Files tab is organised by server, never by storage folder. It works on the private `servers/` folder directly, so there is no folder to choose first. Its root lists your servers **by name** (from the saved server profiles) as cards showing the item count and when the folder last changed, with a search bar that filters the list. Tapping a server, or the folder icon on its Home card, opens that server's own folder as the root, showing whatever it holds (a new server's folder starts empty). The `servers/<uuid>` layout behind it is never shown, and you cannot browse up into it or into another server's folder.

- **Navigation:** breadcrumbs read `Home › {server name} › subfolder…`; tapping Home returns to the server list. Android back leaves selection first, then clears the search, then goes up one folder, and from a server's root returns to the server list. Open sheets close first.
- **Listing:** folders and files are rounded cards with type icons; folders show `N items · 5 hr. ago`, files show size and type (e.g. `9 B · Text`, `1.3 KB · Config`). Sort chips: Name, Newest, Largest (folders always first).
- **Add (+):** the + button next to the search bar opens the "Add to {server name}" sheet with exactly four actions: Import files ("Upload one or more files from your phone."), Import a folder ("Upload a whole folder from your phone."), New folder ("Create a new folder.") and New text file ("Create a new text file."). The last two open an "Add new folder" or "Add new text file" sheet: the relevant icon, a name field, a Create button and Cancel below it. The bottom-navigation Create button is unchanged and still creates servers.
- **Item menu (⋮, or tap a file):** header with icon, name, size/type and date; quick Copy, Cut, Move and ZIP; then Rename, Export ("Save a copy to your phone"), Select, Details and Delete.
- **Selection:** long-press an item or use the select button, tap to add or remove items, Select all, Clear and ✕ to exit, with the selected count and green-outlined cards.
- **Selection toolbar:** Copy, Cut (paste in another folder of the same server), Move to... (folder picker limited to this server), ZIP, Export, Rename (single item) and Delete (with confirmation). Cut, Move, Rename and Delete are hidden only for items the provider cannot rename or delete. Every folder and file inside a server can be created, renamed, moved and deleted freely.
- **Search:** recursive, case-insensitive name search inside the current server folder only, updating as you type, with a clear button. Opening a folder result navigates into it; a file result opens its folder and its item menu.
- **Feedback:** long operations show a progress bar (determinate for imports), results and errors appear as snackbars, and the listing refreshes after every operation.

### File operations and safety

All operations go through `ServerFiles` (scoped to one server) and `SharedStorageRepository`, on top of a file store rooted at `filesDir` and confined to its `servers/` child (`PrivateServerStorage.repository`), so profiles and other private data cannot be reached from the Files screen. Unit tests run the same repository on the same store:

- `ServerFiles` takes only paths relative to the server's folder and validates every segment before joining it onto `servers/<uuid>`, so browsing, search, copy, cut/paste, Move to..., ZIP, import and export cannot leave that server. The repository additionally refuses any copy, move or ZIP whose source and destination are in different servers, and refuses creating items outside a server folder.
- Every path segment is validated, so `..`, separators and control characters are rejected and nothing outside `servers/` can be reached. File names are also checked for reserved characters, trailing dots or spaces and length.
- Nothing is overwritten: creating or renaming onto an existing name fails, while copy, move, ZIP, import and export pick a free `name (1).ext` style name.
- Multi-item copy, move, delete and ZIP handle each item on its own. A request that is invalid as a whole (a protected item, another server, a bad destination) changes nothing; otherwise items that fail are listed with their reason while the rest still complete, and the snackbar says so, e.g. "Copied 3 of 5 items. 2 failed: …". These are not transactions: items that succeeded stay done.
- Copy is recursive. A failed item's partial copy (file or folder) is removed and its source is untouched.
- Move uses the provider's native move when supported and otherwise copies, verifies the copy against the original (same item types, every folder's items, and file sizes where the provider reports them) and only then deletes the original. If verification fails the copy is removed and the original kept. If the original cannot be deleted and is still complete, the copy is removed; if it was only partly deleted, both are kept and the error says so, so no data is lost. Folders cannot be copied or moved into themselves or their subfolders.
- ZIP writes a real archive that preserves the folder structure (one item is named after itself, several become `Archive.zip`). Every item is read through before the archive is created: unreadable items are left out and reported, the rest are archived, and when nothing can be read no archive is created. A failure while writing removes the incomplete archive.
- Import and export use the system pickers: import files ("Open documents") or a whole folder ("Open document tree"); export a single file with "Create document", anything else into a folder you choose. Each pick grants access to that pick only.
- Nothing can be added to the managed root or directly to `servers/`, which only hold app-managed structure. The `servers/` folder and each server's own folder cannot be renamed, moved or deleted from the Files screen; everything inside a server's folder can.
- Symbolic links are never followed out of `servers/`, and deletes remove a link itself, never its target.

## Installations

**Profile › Installations** (and a tap on any install notification) opens a screen that downloads, verifies and unpacks the pieces a future server launcher will need. It is not a bottom-navigation tab. Installing only stores files in private app storage; **nothing on this screen starts a server**, and no Start button exists anywhere.

| Section | Source (metadata read live) | Integrity | Installable on ARM64? |
| --- | --- | --- | --- |
| Debian 13 (trixie) ARM64 — default | `debuerreotype/docker-debian-artifacts`, branch `dist-arm64v8`, `trixie/slim`: the branch head is pinned to its commit, `rootfs.debian_version` / `rootfs.dpkg-arch` give version and arch, the OCI `image-manifest.json` gives the layer size and SHA-256, and `oci/blobs/rootfs.tar.gz` is downloaded from that commit | SHA-256 (OCI layer digest) | Yes (arm64 rootfs) |
| Ubuntu 24.04 LTS ARM64 — optional | `cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/`: every `ubuntu-base-24.04.x-base-arm64.tar.gz` listed in `SHA256SUMS` (newest point release by default, older ones selectable) | SHA-256 | Yes (arm64 rootfs) |
| .NET Runtime 8.0 (the version tModLoader targets; no other channel is offered) | Microsoft `release-metadata/releases-index.json` → channel `releases.json` → `dotnet-runtime-linux-arm64.tar.gz` of the latest runtime; support phase and end-of-support date from the same metadata (.NET 8.0 is shown as end of support when Microsoft lists it so) | SHA-512 | Yes (linux-arm64 build) |
| Terraria Dedicated Server | `terraria.org/api/download/pc-dedicated-server/terraria-server-<digits>.zip` for the known versions 1.4.6.2 … 1.4.2.3 (plus any newer one `api/get/dedicated-servers-names` lists) | CRC-32 of every file, from the zip's central directory | Yes, as managed files — only `Linux/TerrariaServer.exe`, `FNA.dll` and, when present, `FNA.dll.config`, `OpenNAT.dll`, `TerrariaServer.exe.config` are fetched with HTTP range requests (about 5–8 MB instead of 42–57 MB) and run with the distribution's Mono; the x86-64 launcher, `lib64` and the bundled Mono class libraries are never downloaded. Labelled **Unverified** until it has run on a phone |
| tModLoader Dedicated Server | GitHub releases API `tModLoader/tModLoader`, asset `tModLoader.zip` (stable by default, previews selectable) | SHA-256 from GitHub's asset `digest` when present, otherwise the published size only (the app says so) | Files can be installed, labelled **Compatibility unverified on ARM64**: it is a .NET program; releases from 2025.09.2.19 on also ship `Libraries/Native/Linux-arm64` (FNA, SDL2), older ones only x86-64 natives, Steamworks (`libsteam_api.so`) is linux-x64 only, and no launcher exists. The required .NET version is read from `tModLoader.runtimeconfig.json` after extraction (currently `Microsoft.NETCore.App` 8.0.0) and shown with whether a matching runtime is installed |

Each entry shows name, version, architecture, status (Installed, Not installed, Update available, Installing, Paused, Install failed, Not compatible with ARM64 / this device), installed size, location as an app-relative label (e.g. `App storage › linux/distros/debian-13`), and only the actions that work: Install, Update, Pause (only when the server supports HTTP ranges), Resume, Cancel, Retry, Remove (with confirmation) and View details (sources, checksums, sizes, publish dates, end-of-support, per-version selection).

**Before offering an install** the app checks that the device reports `arm64-v8a`, that the upstream build is arm64 (or architecture-neutral for tModLoader), and that free space covers the download plus an estimated unpacked size (shown in details). On an x86_64 emulator every install is refused with the reason.

**How an install runs** (`install/` is plain Kotlin and unit-tested; `service/` is the Android side):

1. **Download** into `downloads/temporary/<job>.part`. A resumed download sends `Range` (and `If-Range` with a strong ETag); a `206` with a matching `Content-Range` appends, a `200` starts over. Redirects are followed manually (HTTPS→HTTP refused). Transient errors are retried with backoff from where the file stopped. Progress, size and speed are reported.
2. **Verify** the whole file against the published SHA-256/SHA-512 (or the published size when nothing else exists). A mismatch deletes the file.
3. **Extract** into `downloads/temporary/<job>.stage/` with commons-compress. Entry names with `..`, absolute paths or drive letters are rejected (zip-slip / tar traversal), nothing is written through a symbolic link, symlinks are created with `Os.symlink` (targets kept, never followed), hard links with `Os.link` only to files already extracted inside the folder (Android 9+ SELinux normally refuses `link()` in app storage — seen on the API 34 emulator — so they become identical copies with the same mode, and the count is shown in details), permission bits including executable bits are kept (setuid/setgid dropped), and device nodes/FIFOs are skipped and counted.
4. **Install**: the staged folder is moved into place with an atomic rename (an update moves the old install aside first and deletes it afterwards), then the install manifest in `installations/manifests/` is written atomically. **Only the manifest makes an entry "Installed"**, and it is written last. Temporary files are deleted after success.

**Jobs and restarts.** Job state is saved in `installations/jobs/` after every phase change and about once a second while downloading. On the next start, jobs that were running are shown as paused ("Interrupted when the app was closed") with their `.part` kept, so Resume continues the download; extraction staging is cleared, an update interrupted mid-swap is rolled back to the previous version, and orphaned temporary files are deleted. Only one unfinished job per component is allowed, and an installed version is never reinstalled.

**Removal** deletes only a folder the layout recognises as an install folder (`linux/distros/<distro>`, `runtimes/dotnet/<version>`, `software/<name>/<version>`), resolved without links; anything else — `profiles/`, `servers/`, `filesDir` itself, a component root — is refused. Server profiles and server files are never touched.

**Notifications.** Jobs run one at a time in a `dataSync` foreground service. The running job has one ongoing notification (stable id per job, only-alert-once, updated in place at most once a second) showing component, version, downloaded/total, percent, speed and phase (Downloading, Verifying, Extracting, Installing), with Pause (when ranges are supported) and Cancel. Tapping it opens Installations. When the job ends the ongoing notification is replaced by a dismissible one: Installed, Paused (Resume opens the app, since Android only lets a visible app start a foreground service) or failed with the reason. On Android 13+ the notification permission is requested when the first install is started; if it is denied, installs still run and progress is shown on the screen. On Android 15+ the daily `dataSync` limit triggers `onTimeout`, which pauses the job (keeping the partial download) and stops the service. Installed components are excluded from Auto Backup so they cannot push the app over the backup quota.

Nothing is bundled in the APK; everything is downloaded on demand. The downloads are about 30 MB (each distro, .NET 8) and 61 MB (tModLoader); a full set unpacked is estimated at roughly 0.5 GB, well under the 3 GB target. Each installed entry shows its measured size.

## Runtime compatibility

Server profile creation and server launching are separate. On the target ARM64 Android device no runtime is available yet:

- **Terraria Dedicated Server:** official Linux releases ship x86/x86_64 binaries only, not ARM64 Android binaries.
- **tModLoader Dedicated Server:** Android ARM64 is not supported by the app; upstream tModLoader ARM64 Linux support is not an Android runtime and does not make the server launchable on Android.

Creating a profile therefore succeeds and persists, but the app reports "Runtime unavailable" and offers no Start button or fake progress. The Installations screen can now download and install an ARM64 Linux root filesystem, a linux-arm64 .NET runtime and tModLoader's files, but nothing runs them yet: there is no launcher (proot or similar) in the app, and running tModLoader on Android ARM64 has not been verified. Launching will be added only after a compatible runtime is integrated and verified.

## Recommendations (Create wizard)

Steps 1 (Basics) and 2 (Version) of the Create wizard show a **Recommendation** card for the chosen software and version: recommended server version, runtime and version (Mono or .NET), Linux environment, architecture check, required components with their installed/missing state (read from install records only), a status chip, warnings, and a "Why?" section with dependencies and sources. Manual version selection stays; the card follows it. **Use recommended** only changes the wizard selection (and only to installed versions); **Install** opens a confirmation and then goes through the same InstallationManager path as Profile › Installations. An installed compatible runtime (any .NET 8.0.x at or above what `tModLoader.runtimeconfig.json` requires) is reused, never downloaded again. The rule that Continue on step 1 stays locked until the software, Linux environment and .NET 8 are installed is unchanged.

The engine (`compat/RecommendationEngine.kt`) is plain Kotlin. Its data (`app/src/main/assets/compat/compatibility.json`) lists, per software version range: runtime type and version, per-distro status, supported CPU architectures, native dependencies, minimum memory (null — none verified), status (Verified / Supported / Unverified / Unsupported / Unknown), sources and the date they were **researched** (2026-12-19). Nothing has been tested on a device, so **no entry is Verified**; a unit test enforces that and that every entry has a source and a date.

What the research found (from the release zips' central directories, package pages and Microsoft's metadata):

- **Terraria (1.4.4.9, 1.4.6.1, 1.4.6.2 checked):** the Linux launcher is `TerrariaServer.bin.x86_64` (MonoKickstart, x86-64) with x86-64 `lib64` libraries → **Unsupported**. `TerrariaServer.exe` is a managed AnyCPU .NET Framework 4 assembly, so a distribution Mono (`mono-runtime` arm64 exists in Debian 13 and Ubuntu 24.04) could in principle run it → **Unverified**, but its bundled natives are x86-64 and the app cannot install Mono (no apt step inside the Linux environment), so it is shown as a missing component that cannot be installed yet. The newest official server is recommended because clients must run exactly the same version.
- **tModLoader:** releases from 2025.09.2.19 to 2026.11.2.1 (checked: 2025.09.2.19, 2025.09.3.0, 2025.10.2.0, 2025.10.3.1, 2026.06.3.6, 2026.10.3.1, 2026.11.2.1) target `net8.0` / Microsoft.NETCore.App 8.0.0 and ship AArch64 `Libraries/Native/Linux-arm64` (PR #4826) → **Unverified**; 2025.06.3.0–2025.09.2.0 have x86-64 natives only → **Unsupported**; legacy 2022.09.47/48 target .NET 6 → **Unsupported**; anything else → **Unknown**. The newest *stable* release in the supported range is recommended (previews and unresearched releases are skipped). `libsteam_api.so` is linux-x64 only (warned).
- **Linux:** Debian 13 and Ubuntu 24.04 are both on Microsoft's .NET 8 supported list for Arm64; neither base root filesystem contains ICU (`libicu76` / `libicu74`), which .NET needs unless globalization-invariant mode is used — shown as a missing dependency the app cannot install yet. Debian 13 stays the default; Ubuntu is recommended only when it is the one already installed. No speed difference is claimed.
- **.NET 8 reached end of support on 2026-11-10** (Microsoft metadata); the card warns about it. tModLoader still targets .NET 8.

## Scope

Server profile creation, details, editing, deletion, persistence, private storage layout with system file picker access, migration from the old shared folder, and file management in the Files tab (browse, search, create folders and empty text files, import, export, copy, cut/move, ZIP, rename, delete). Installations (download, verify, extract, install, update and remove Linux distributions, .NET runtimes and tModLoader files). Not yet: editing file contents inside the app, extracting ZIPs in the Files tab, console output or a server runtime/launcher.

## Tests

**Unit tests** (`./gradlew testDebugUnitTest`, run in CI before building) cover validation, profile persistence, updates and deletion safety; moving profiles out of server folders (interrupted moves, foreign `server.properties`, unreadable profiles never overwritten); the private store's confinement to `servers/` (profiles and links unreachable); file operations (create, rename, delete, recursive copy, move with copy-verify-delete fallback, partial multi-item results, ZIP, import/export, search, invalid destinations, permission failures); server confinement; the document provider core `ServerDocumentTree` (stable root ID and title, only server folders at the root with server names, profiles never exposed, listing with names/MIME types/sizes/dates/flags, invalid IDs, `..` and absolute-path traversal, symbolic links, missing files, create/mkdir/rename/delete/copy/move/search, no overwrites, concurrent creates, in-app and provider changes on the same files); and the migration (UUID-preserving copy, originals kept, no overwrites, conflicts, unknown folders, partial failure and retry, interrupted runs with staging leftovers, size/hash verification, revoked access, no-op without old data).

**Installations unit tests** (`app/src/test/.../install/`, against a local `com.sun.net.httpserver` server and generated fixture archives, no real downloads): full download with progress, redirects, resume of an interrupted download with `Range`, resume of a `.part` after restart, servers that ignore ranges, pause/cancel, 404 and repeated-failure handling, published-size mismatch; checksum failure; extraction of symlinks/hard links/exec bits, `..`/absolute/zip-slip/symlink-escape/outside-hard-link rejection, device nodes, corrupt archives; parsers for the real upstream metadata formats; manifest written only after success and temporary files cleaned; extraction failure; duplicate-job and reinstall prevention; removal never touching `profiles/` or `servers/` (including a link placed as an install folder); restart recovery and resume; interrupted update rollback; side-by-side versions; required .NET from `runtimeconfig.json`; status/action mapping for each section; and notification state transitions (phase → title/text/progress/actions, ongoing vs dismissible, throttling).

**Recommendation unit tests** (`app/src/test/.../compat/`): Terraria and tModLoader version recommendations (stable over preview, unresearched releases skipped), Mono vs .NET selection, ARM64 incompatibility (x86-64-only releases, non-ARM64 devices), missing runtime and ICU dependencies with install targets, reuse of an installed compatible .NET 8.0.x, unsupported (.NET 6) and unknown versions, an installed `runtimeconfig.json` overriding researched data, manual version selection, updates when the selection changes, distro choice, the .NET 8 end-of-support warning, and a data validation test (no Verified entries, every entry sourced and dated, no overlapping ranges). The emulator job also loads the bundled data from the APK's assets.

**Instrumentation tests** (`app/src/androidTest`, `./gradlew connectedDebugAndroidTest`) run the real provider through `ContentResolver`/`DocumentsContract`: exactly one registered provider with the right manifest attributes, one root with the stable ID/title/flags, root listing by server name, profiles unreachable, create/write/read/rename/delete, folders, refused operations on server folders and the top level, copy/move, search, tree grants confined to their folder, missing and invalid documents, change notifications (provider and in-app), in-app Files and provider on the same files, concurrent creates, and migration results visible through the provider; plus the installer on a real device: `Os.symlink`/`Os.link`/`Os.chmod` extraction, traversal rejection, the removal guard in the real `filesDir`, notification channels and ongoing/dismissible notifications. CI compiles them (`assembleDebugAndroidTest`) and runs them on an emulator.

## Vanilla Terraria servers

A Terraria (vanilla) server runs `TerrariaServer.exe` from the official terraria.org package with Debian 13's Mono, inside the same PRoot environment as tModLoader:

- **Install:** Profile › Installations › Terraria Dedicated Server. Only the managed Linux files are downloaded, by range request, from terraria.org (nothing from Terraria is in the app or this repository). Progress counts the bytes actually received; each file is checked against the zip's CRC-32 and written atomically into `software/terraria/<version>/`.
- **Mono:** while a Terraria server exists, the required-components dialog and Installations offer "Mono runtime for Terraria", installed with `apt-get install --no-install-recommends` in Debian 13: `mono-runtime`, `libmono-system-runtime-serialization4.0-cil`, `libmono-system-data4.0-cil`, `libmono-system-xml-linq4.0-cil`, `libmono-system-drawing4.0-cil`, `libmono-system-windows-forms4.0-cil`, `libmono-windowsbase4.0-cil`.
- **Per-server copy:** like tModLoader, Create (or the first Start) copies the installed files into the server's own folder, which holds nothing else from the package.
- **Launch:** `mono TerrariaServer.exe -nogns -config /srv/server/serverconfig.txt` from the server folder, no LD_PRELOAD, `MONO_GC_PARAMS=max-heap-size=<RAM allocation>m`. `serverconfig.txt` is generated from the server's settings (world path, autocreate size, world name, difficulty, seed, max players, port, password, message of the day), so the world is created on the first Start. The server counts as running at "Listening on port …"; Stop sends `exit` (the world is saved).
- Mods, Workshop and the mod dependency check are hidden for Terraria servers.

