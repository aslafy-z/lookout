# Lookout

Android client for Kubernetes with first-class Talos support. It opens on what
needs attention, reaches any object from search, and discovers the cluster's
integrations (metrics, alerts, GitOps, Rook Ceph) instead of asking for them.

Design canvas: https://claude.ai/artifact/Cqrr21koBp5WzYdqs3dnzg (private).

## State

- **Fleet**: import kubeconfig files and one talosconfig. Both are stored
  encrypted with a key held in the Android Keystore. Contexts that need an exec
  plugin, an auth provider or files on disk are listed with the reason they
  cannot be used.
- **Events**: lists the selected cluster's events, then follows them with a
  watch (relists on `410 Gone`, reconnects with backoff). Filters: warnings
  only, fold repeats of the same reason on the same object.
- **Orbit**: for now a machine list. Machines come from the cluster's nodes, or
  from the talosconfig when Kubernetes is not reachable; each shows its Talos
  version, architecture and services, read through the Talos API (gRPC, mTLS).
  The etcd members come from the first control plane.
- **Now**: placeholder.

Everything is read-only: no call writes to a cluster.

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
`/sdcard/Download/` with `adb push`, and import them from Fleet.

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
- `kube/`: kubeconfig parsing, TLS from embedded certificates, a read-only API
  client with watches, and event folding.
- `talos/`: talosconfig parsing and the Talos API client. Talos client keys are
  Ed25519, which Android's TLS stack cannot sign with, so this connection uses
  Bouncy Castle's TLS provider, and gRPC calls are plain HTTP/2 requests through
  OkHttp. Message classes are generated from the protos in
  `app/src/main/proto/`.
- `store/`: encrypted storage of imported configs.
- `ui/`: screens per tab, shared components and the theme (tokens, Material
  color scheme, bundled fonts). Font licences are in `app/src/main/assets/licenses/`.
