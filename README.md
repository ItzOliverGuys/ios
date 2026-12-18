# tML Pocket Hoster

Android app scaffold for tML Pocket Hoster, built with Kotlin, Jetpack Compose and Material 3.

## Configuration

- **Application ID:** `com.tml.pockethoster`
- **Minimum SDK:** 26
- **UI:** Jetpack Compose + Material 3, system light/dark theme with a near-black grid background and lime accent
- **Navigation:** Floating bottom bar with Home, Servers, Create (+), Files and Profile
- **Build target:** Android Debug APK

## Project structure

```
app/src/main/java/com/tml/pockethoster/
├── MainActivity.kt
├── data/          # planned: local persistence
├── domain/        # planned: business logic
├── service/       # planned: hosting services
└── ui/
    ├── components/  # reusable Compose components (cards, grid, empty state)
    ├── model/       # UI models such as server types
    ├── navigation/  # floating bottom navigation and MainScreen
    ├── screens/     # Home, Servers, Create, Files, Profile & Settings
    └── theme/       # Material 3 theme and colors
```

## Navigation performance note

The first visit to each bottom-navigation tab can feel slightly slower than later visits. This is expected one-time warm-up in the debug build, not expensive app initialization:

- No screens perform I/O, networking, heavy calculations, bitmap decoding or background work during composition.
- Each destination is composed for the first time when selected, loading its Compose classes, Material icons and Canvas drawing path on demand.
- The bottom bar and theme recompose with trivial work (five tabs and preallocated color schemes); there are no recomposition loops or animations.
- Later switches are faster because ART JIT compilation and Compose/Material caches are warm. Release builds with R8 are faster still.

Tab state is preserved with `rememberSaveable` and `SaveableStateHolder`; composition is intentionally not kept alive for all five tabs to avoid holding every screen in memory.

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

## Scope

UI foundation only: no server backend, networking, file manager, downloads or runtime features yet. Server cards use clearly labeled sample data and non-functional preview controls.
