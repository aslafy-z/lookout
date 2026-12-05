# Development

How to build, run and test Lookout. The code map is in
[architecture.md](architecture.md); what a change is expected to respect is
in [CONTRIBUTING.md](../CONTRIBUTING.md).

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

## Testing against a local cluster

Writes are never tested against a real cluster. A local Talos cluster in Docker
covers both APIs:

```bash
D=~/.talos/lookout-dev
KUBECONFIG=$D/kubeconfig talosctl cluster create docker --name lookout-dev \
  --workers 1 --talosconfig-destination $D/talosconfig
```

The cluster publishes its Kubernetes and Talos APIs on random `127.0.0.1`
ports (see `docker ps`). On this machine the Talos nodes could not pull images
(Docker's embedded DNS does not answer inside them), so Kubernetes never came
up; the Talos API still answers, and a `kind` cluster
(`kind create cluster --name lookout --kubeconfig <file>`) covers Kubernetes. Forward each one into the emulator with
`adb reverse tcp:<port> tcp:<port>`, push both files to
`/sdcard/Download/` with `adb push`, and add them from Settings.

`mise run dev:fixtures` (with `KUBECONFIG` set to the kind cluster) loads
schemaless CRDs and sample objects for every integration (Argo CD, Rook Ceph,
cert-manager, CloudNativePG, Gateway API, the VictoriaMetrics and Prometheus
operators, Flux) in good and bad states, an Alertmanager with two test alerts
and a single-node VictoriaMetrics scraping cAdvisor, so every integration
screen, kind page and Now item has data. No operator runs: the objects carry
the status a real one would write, with dates set relative to the load. It
also creates namespaces to try the shell in. `shell` has a busybox Deployment
with two replicas and a `pause` pod, whose image has no shell.
`shell-restricted` enforces the restricted Pod Security Standard on its `pause`
pod, and in `shell-locked` an admission policy refuses every debug container.

## Tasks

```bash
mise run emulator      # start medium_phone
mise run run           # build, install and launch
mise run test          # JVM unit tests
mise run test:device   # Compose UI tests on the running emulator
mise run shot          # screenshot to build/shot.png
mise run release       # release APK, signed when LOOKOUT_KEYSTORE is set (not used by CI)
```

## Releases

`.github/workflows/release.yml` runs the unit tests, builds the APK and
publishes it on one of two channels:

- **edge**: each push to `main` replaces the `edge` release. versionName
  `edge-<code>-<sha>`; `lookout-edge.apk` is always the newest build.
- **stable**: a tag `vX.Y.Z` creates the release of that tag. versionName
  `X.Y.Z`.

The versionCode is 100 plus the workflow's run number, one counter for both
channels: a build made later installs over any earlier one, edge or stable.
Each release also carries `SHA256SUMS` and `version.json` (versionCode,
versionName, channel, apk, sha256, size).

### Updates in the app

Lookout updates itself only when it was sideloaded: installed with adb, from
an APK file through the system package installer, or by an earlier
self-update. When anything else installed it, that is an app store and the
store owns the updates: the Settings card, the prompt, the daily job and the
install are all absent.

A build belongs to the channel its versionName shows (`edge-...` or `X.Y.Z`)
and only follows that one; a local build (`dev`) follows none. Edge reads
`version.json` of the `edge` release; stable asks the GitHub API for the
highest `vX.Y.Z` tag, across majors, and reads that release's `version.json`.
A release is an update when its versionCode is higher than the installed one.

With automatic updates on, Lookout checks each time it comes to the front, at
most every 10 minutes, and once a day in the background (unmetered network, battery
not low). A newer APK is downloaded on an unmetered network and kept only if
its size and SHA-256 match `version.json`. It is then installed without a
prompt when Android allows it (Android 12 or later, and Lookout installed the
running build itself, so from the second update on) and the app is not on
screen, followed by a notification naming the new version. Otherwise the
app shows a prompt over its screens (Update, or Later until the next app
start), next to a notification and the Settings card. Android asks to confirm
that install and, the first time, to allow Lookout to install apps.
Notifications need the permission asked when the switch is turned on; the
prompt does not depend on it.

The SHA-256 guards against a broken download, not against a forged release:
`version.json` and the APK come from the same place. What an update can be is
bounded by HTTPS to GitHub, write access to this repository, and Android
refusing an APK signed with another key (see below for what that key proves).

Both channels ship release builds (R8 and baseline profiles: Compose stutters
in debug builds) signed with `dev/debug.keystore`, a debug key
kept in the repository on purpose (password `android`, like any Android debug
key): CI needs no secret, and local builds share the signature. A local build
has versionCode 1, so it installs over a CI build only with
`LOOKOUT_VERSION_CODE` set above the installed one. The key proves nothing about who built an APK; a
store release would need a real key, which `mise run release` takes from
`LOOKOUT_KEYSTORE`, `LOOKOUT_KEYSTORE_PASSWORD`, `LOOKOUT_KEY_ALIAS` and
`LOOKOUT_KEY_PASSWORD`.
