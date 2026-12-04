# Lookout

Android client for Kubernetes with first-class Talos support. It opens on what
needs attention, reaches any object from search, and discovers the cluster's
integrations (metrics, alerts, GitOps, Rook Ceph) instead of asking for them.

Design canvas: https://claude.ai/artifact/Cqrr21koBp5WzYdqs3dnzg (private).

## State

The app shell only: dark theme with the design tokens, and four tabs (Now,
Orbit, Events, Fleet) on an adaptive navigation bar, which becomes a rail on
tablets and foldables. Each tab shows a placeholder.

## Requirements

- JDK 17 or newer
- Android SDK in `/opt/android-sdk` with cmdline-tools, platform 37.0,
  build-tools 37 and the emulator. On Arch, the AUR packages
  `android-sdk-cmdline-tools-latest`, `android-platform`,
  `android-sdk-build-tools` and `android-emulator` provide them.
- Write access to the SDK for Gradle (group `android-sdk` with an ACL on
  `/opt/android-sdk`).
- An emulator named `medium_phone`: `android emulator create medium_phone`.

The SDK names the platform `android-37.0`, so `app/build.gradle.kts` declares
`compileSdk` with `release(37) { minorApiLevel = 0 }`; a plain
`compileSdk = 37` does not find it.

## Tasks

```bash
mise run emulator      # start medium_phone
mise run run           # build, install and launch
mise run test          # JVM unit tests
mise run test:device   # Compose UI tests on the running emulator
mise run shot          # screenshot to build/shot.png
```

## Layout

- `app/src/main/kotlin/casa/nerds/lookout/LookoutApp.kt`: navigation suite and
  the tab back stack (Navigation 3).
- `navigation/Destinations.kt`: tab keys, labels and icons.
- `ui/theme/`: color tokens, Material color scheme and the extra colors for
  health states and the machine layer.
