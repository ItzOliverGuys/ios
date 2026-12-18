# tML Pocket Hoster

Android app scaffold for tML Pocket Hoster, built with Kotlin, Jetpack Compose and Material 3.

## Configuration

- **Application ID:** `com.tml.pockethoster`
- **Minimum SDK:** 26
- **UI:** Jetpack Compose + Material 3, system light/dark theme with a near-black grid background and lime accent
- **Navigation:** Floating bottom bar with Home, Console, Create (+) action, Files and Profile
- **Persistence:** App-owned server profiles in `filesDir/servers/<serverId>/server.properties`; user-managed server files in shared storage via All files access (with Storage Access Framework fallback)
- **Build target:** Android Debug APK

## Project structure

```
app/src/main/java/com/tml/pockethoster/
├── MainActivity.kt
├── data/          # persistent server profile repository
├── domain/        # server models, validation and software types
├── service/       # planned: hosting services
└── ui/
    ├── components/  # reusable Compose components (cards, grid, empty state)
    ├── model/       # UI mappings for software and world settings
    ├── navigation/  # floating bottom navigation and MainScreen
    ├── screens/     # Home, Create wizard, Console, Files, Profile & Settings
    └── theme/       # Material 3 theme and colors
```

## Navigation performance note

The first visit to each bottom-navigation tab can feel slightly slower than later visits. This is expected one-time warm-up in the debug build, not expensive app initialization:

- No screens perform I/O, networking, heavy calculations, bitmap decoding or background work during composition.
- Each destination is composed for the first time when selected, loading its Compose classes, Material icons and Canvas drawing path on demand.
- The bottom bar and theme recompose with trivial work (four tabs, the Create action and preallocated color schemes); there are no recomposition loops or animations.
- Later switches are faster because ART JIT compilation and Compose/Material caches are warm. Release builds with R8 are faster still.

Tab state is preserved with `rememberSaveable` and `SaveableStateHolder`; composition is intentionally not kept alive for every tab to avoid holding every screen in memory.

## Building

The project is built in CI with GitHub Actions (`.github/workflows/android-build.yml`):

- Every push to `main` and pull request targeting `main`
- Manual runs via `workflow_dispatch`
- Output artifact: `tML-Pocket-Hoster-debug` (contains `app-debug.apk`)

Local build requires JDK 17 and the Android SDK (API 36):

```bash
./gradlew assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

## Server profiles

The Create (+) action opens a five-step wizard: basic information, version, memory, world settings and review. Confirming creation validates the input, generates a unique ID, creates `filesDir/servers/<serverId>/`, and writes the profile atomically. Profiles are reloaded on app start. Metadata and settings always remain in private app storage.

Tapping a Home server card opens its details. From there the saved configuration can be edited and validated, or the server profile and its app-owned data directory can be permanently deleted after confirmation. Editing preserves the server ID, creation time, selected software and data directory; software is chosen only during creation and shown read-only afterward. Profile updates use an atomic replace so a failed write does not overwrite the existing configuration.

The settings icon on a server card opens that server's dedicated settings screen directly, loaded by its UUID from `ServerRepository`. Settings are grouped into General (name, read-only software and saved version), World and Network, with validation and immediate updates to Home and Server Details. The global Profile tab remains separate for app-wide settings.

- **Version selection:** no version discovery is implemented, so no versions are invented or offered. Profiles are saved without a version.
- **Memory:** per-server memory limits are not configurable because no server runtime is available. The wizard only shows device RAM for reference.
- **World settings:** Terraria-supported world name, size, difficulty, seed, max players and port.

## Shared storage and Files

On Android 11 and newer, grant All files access from the Files tab; the app then automatically creates and manages `/storage/emulated/0/tML Pocket Hoster/` without requiring you to create the folder. On Android 10 and older, the app requests the storage write permission instead. Access is checked at runtime and is never assumed. If All files access is not granted, the Storage Access Framework folder picker remains available as a fallback and the app creates `tML Pocket Hoster/` inside the selected folder.

Server files use the layout `tML Pocket Hoster/servers/<server-uuid>/{world,config,mods,logs}/`. The server UUID and path segments are validated before resolving directories, and navigation is restricted to the chosen app directory. Missing storage access or revoked permissions are shown as explicit states instead of failing silently.

Existing profiles keep their private metadata. When shared access is granted, non-metadata files from legacy `filesDir/servers/<serverId>/` directories are copied into the matching shared server directory without overwriting existing shared files or deleting the originals.

### Files screen

The Files tab browses the managed shared directory with a search bar, tappable breadcrumbs (server folders are shown by server name), and folders and files as rounded cards with type-specific icons. Real names and sizes are shown where the storage provider reports them. Android back closes the selection, then clears the search, then goes up one folder; open sheets close first.

- **Add (+):** opens the "Add to {server name}" sheet with Import files (system file picker, multiple selection), Import a folder (system folder picker, structure preserved), New folder and New text file. The last two open a "New file or folder" sheet with name validation, Create and Cancel.
- **Selection:** long-press an item (or tap a file) to select it, tap to add or remove items, Select all and Clear selection, with the selected count and green-outlined cards.
- **Selection toolbar:** Copy, Cut (paste in another folder), Move to… (folder picker limited to the managed directory), ZIP, Export, Rename (single item) and Delete (with confirmation). Cut, Move, Rename and Delete are hidden when the provider reports the item cannot be renamed or deleted, and for the managed structure (`servers/`, each server folder and its `world`, `config`, `mods`, `logs` folders).
- **Search:** recursive, case-insensitive name search under the current folder that updates as you type; opening a folder result navigates into it and a file result opens its folder with the file selected.
- **Feedback:** long operations show a progress bar (determinate for imports), results and errors appear as snackbars, and the listing refreshes after every operation.

### File operations and safety

All operations go through `SharedStorageRepository` on top of either direct file access or the persisted SAF tree:

- Every path segment is validated, so `..`, separators and control characters are rejected and nothing outside `tML Pocket Hoster/` can be reached. File names are also checked for reserved characters, trailing dots or spaces and length.
- Nothing is overwritten: creating or renaming onto an existing name fails, while copy, move, ZIP, import and export pick a free `name (1).ext` style name.
- Copy is recursive. A failed copy, ZIP or import removes its partial output and leaves the source untouched.
- Move uses the provider's native move when supported and otherwise copies and then deletes. The original is deleted only after the copy succeeded, and if it cannot be deleted the copy is removed instead. Folders cannot be copied or moved into themselves or their subfolders.
- ZIP writes a real archive that preserves the folder structure (one item is named after itself, several become `Archive.zip`).
- Export uses the system document picker: a single file is saved with "Create document", anything else is written into a folder you choose. No broad storage access is assumed.
- Nothing can be added directly to `servers/`, which only holds app-managed server folders.
- Revoked permissions are reported as such and return the screen to the storage access prompt.

## Runtime compatibility

Server profile creation and server launching are separate. On the target ARM64 Android device no runtime is available yet:

- **Terraria Dedicated Server:** official Linux releases ship x86/x86_64 binaries only, not ARM64 Android binaries.
- **tModLoader Dedicated Server:** Android ARM64 is not supported by the app; upstream tModLoader ARM64 Linux support is not an Android runtime and does not make the server launchable on Android.

Creating a profile therefore succeeds and persists, but the app reports "Runtime unavailable" and offers no Start button or fake progress. Launching will be added only after a compatible runtime is integrated and verified.

## Scope

Server profile creation, details, editing, deletion, persistence, shared storage layout, and file management in the Files tab (browse, search, create folders and empty text files, import, export, copy, cut/move, ZIP, rename, delete). Not yet: editing file contents, opening files in other apps, extracting ZIPs, downloads, networking, console output or a server runtime.

## Tests

Unit tests cover validation, repository persistence, profile updates, deletion safety, shared directory creation, UUID/path-traversal rejection, missing directories, safe legacy-file migration, shared-storage profile integration, and file operations (folder and empty text-file creation, invalid and duplicate names, rename, delete, recursive copy, move with native and copy-then-delete fallback, ZIP contents, import/export, search, invalid destinations, failed operations and permission failures) (`./gradlew testDebugUnitTest`), and run in the GitHub Actions workflow before building the debug APK.
