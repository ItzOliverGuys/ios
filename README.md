# tML Pocket Hoster

Android app scaffold for tML Pocket Hoster, built with Kotlin, Jetpack Compose and Material 3.

## Configuration

- **Application ID:** `com.tml.pockethoster`
- **Minimum SDK:** 26
- **UI:** Jetpack Compose + Material 3, system light/dark theme with a lime accent
- **Build target:** Android Debug APK

## Project structure

```
app/src/main/java/com/tml/pockethoster/
├── MainActivity.kt
├── data/          # planned: local persistence
├── domain/        # planned: business logic
├── service/       # planned: hosting services
└── ui/
    ├── components/  # reusable Compose components
    ├── navigation/  # bottom navigation tabs and MainScreen
    ├── screens/     # Home, Servers, Downloads, Files, Settings
    └── theme/       # Material 3 theme and colors
```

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

Initial scaffold only: no server, networking, file manager or download features yet.
