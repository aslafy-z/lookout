# Lookout

Android client for Kubernetes with first-class Talos support. It opens on what
needs attention, reaches any object from search, and discovers the cluster's
integrations (metrics, alerts, GitOps, Rook Ceph) instead of asking for them.

> [!WARNING]
> Lookout is highly experimental and largely vibe-coded: written mostly by an
> AI agent, with little human review. Expect bugs, rough edges and breaking
> changes, and be careful pointing it at a cluster you care about.

Design canvas: https://claude.ai/artifact/Cqrr21koBp5WzYdqs3dnzg (private).

## State

Tabs: Now, Machines, Events, Search, swiped between like every tabbed view (an
object's tabs, Firing and Silenced alerts). Settings sits behind the gear on Now.
The cluster pill on Now, or a tap on the Now tab while it shows, opens a sheet
with the cluster's views (Argo CD apps, Ceph, Alerts, etcd, each with what it
shows right now), its settings page, and the clusters to switch to. Every
screen keeps its last data per cluster in memory: opened again it shows at
once and refreshes behind, after 30 s or when pulled down. Now and Machines
fill in part by part as calls answer.
Now and Events also keep their last state on disk, encrypted, so a cold start
opens on it, marked with the time it was read, while fresh data loads.

- **Now**: what needs a person in the selected cluster, polled every 30 s:
  failing workloads (with the last log line), NotReady nodes, pods the
  scheduler cannot place, degraded Argo CD apps, Ceph health, cert-manager
  Certificates that are not Ready, expired, or within 7 days of their end
  with their renewal overdue, and CloudNativePG clusters without a primary
  or short of ready instances. Tiles for nodes, pods and firing alerts (or
  warnings when no Alertmanager is found), then one per integration in use,
  each opening its view: Argo CD apps synced, Ceph health and fill, etcd
  members.
- **Search**: indexes object names of the common kinds with metadata-only
  lists (pods whole, for their machine and problem), then matches as you type
  (`ns:`, `on:machine`, `is:failing`, `deploy/name`, `app=x`, a pasted
  `kubectl` line). `ns:`, `on:` and `kind:` complete from the cluster, in a
  bar above the keyboard. An empty search browses: the cluster's views
  (Argo CD apps, Ceph, Alerts, etcd), every indexed kind and the busiest
  namespaces with their counts; a kind alone lists its objects by
  namespace. Every other kind the cluster serves, CRDs included, comes from
  API discovery (two calls with aggregated discovery, however many CRDs):
  typing `kind:` lists the matching kinds, and a custom kind's objects are
  read only while a search shows them. Any kind opens, with a generic page
  (its Ready condition or phase, labels, events, YAML) where Lookout has no
  page of its own. Recent and pinned objects per cluster; pins also show on
  Now.
- **Objects**: a page per kind, with its numbers as tiles and its own list:
  workloads (rollout, strategy, containers with images and resources), Pods,
  Services (endpoints and their pods, ports), Nodes (capacity, pods, OS,
  kubelet, taints), PVCs (who mounts them), ConfigMaps (keys and values, each
  copyable), Secrets (keys and sizes; a value shows on Show and copies as
  sensitive content), Ingresses and
  HTTPRoutes (each route to its Service), CronJobs (last runs, jobs) and Jobs.
  Kinds of integrations that have no screen get one too, told apart by API
  group: cert-manager Certificates (Ready, time to expiry and renewal, names,
  issuer and secret), Issuers and CertificateRequests; CloudNativePG Clusters
  (primary, instances, last backup, WAL archiving) and Backups; Gateways
  (listeners with their state, attached routes), GatewayClasses and what each
  gateway said of an HTTPRoute; VMSingle, VMCluster, VMAgent, VMAlert, and the
  groups of a VMRule or PrometheusRule; Flux Kustomizations and HelmReleases
  (Ready, revision, source). Every kind also shows age, owner, conditions,
  labels and annotations; tabs for metrics, events and YAML, swiped between.
  Chips link the objects around it, and an "alerts N" chip opens Alerts while
  firing alerts name it; an alert card opens the pod, workload, claim or node
  it names.
- **Metrics**: CPU and memory over the last hour for pods, workloads and
  machines, from VictoriaMetrics or Prometheus (cAdvisor series).
- **Logs**: one view for pod logs, Talos service logs (tap a service on a
  machine) and kernel messages: newest line at the bottom, followed from the
  start (Follow floats over the lines), times on the phone's clock, one chip row
  (previous run, pods, containers, errors only, Structured) and a filter with
  Copy. Structured reads JSON and logfmt lines into level and message, the
  fields folded to two lines until tapped. Pods: current or previous run, and a
  workload's pods merged by time, each tagged and filterable.
- **Events**: list then watch, paged, warnings and fold filters.
- **Machines**: the machines grouped by site (zone label), a machine that is
  down first; pod counts and capacity per machine, and with Talos its
  version, unhealthy services, KubeSpan link and the etcd card. Tap a machine
  for its troubled pods, its Node and its pods.
- **Integrations**: found from nodes, API groups and services, reached through
  the API server proxy: Talos Linux, VictoriaMetrics or Prometheus,
  Alertmanager (alerts screen), Argo CD (apps, resources, history), Rook Ceph
  (health, capacity, OSDs, pools, filesystems, object stores), plus
  cert-manager, CloudNativePG, Gateway API and Flux, whose kinds have pages
  of their own, and vmalert detection. An object of an integration opens on
  the screen that knows it, from Search, Events or a link: an Argo CD
  Application on its app, an ApplicationSet or AppProject on the apps, a Ceph
  pool, filesystem or object store on Ceph, an Alertmanager or VMAlertmanager
  on the alerts. The ones that add screens, tiles or panels (metrics,
  Alertmanager, Argo CD, Rook Ceph) can be turned off per cluster. The last
  discovery is kept per cluster, so a failed read never shows as "nothing
  found".
- **Talos** (an integration): with a talosconfig paired to the cluster,
  the Machines tab fills in through the Talos API, and etcd per member: quorum and
  failures it survives, leader, database in use, raft progress, alarms, and
  what to look at. A context with no endpoint is reached on the cluster's API
  server host. Without Talos, Machines shows Kubernetes nodes only.
- **Talos resources**: a machine's page ends with what `talosctl get` reads
  (COSI resources). Shortcuts open the usual ones (machine status,
  diagnostics, members, addresses, links, routes, volumes and more), and "All
  types" lists every type the cluster defines, with a filter. A type opens its
  resources on that machine: id, the columns `talosctl get` prints, and the
  YAML behind a tap, read again every 30 s while shown. A talosconfig is
  usually `os:admin` and the server would hand over secrets, so Lookout
  refuses them itself: types marked sensitive, the `secrets` namespace and the
  machine configuration are never requested or listed (one line counts them),
  and the machine token SideroLink authenticates with is masked until shown.
  Ids, column values and YAML each have a copy action. "Talos resources,
  every machine" on the Machines tab reads one type across the fleet: the
  type picker, then a header per machine with the same rows, one call per
  machine (the first 12; a chip reads any other alone), read again every
  5 minutes while shown and on a pull. A machine that is still answering or
  cannot be reached takes one line under its header, after the ones that
  answered. In thumb reach, chips narrow the view to one machine and a field
  filters rows by value (id, columns and YAML; the id alone for the masked
  token), with a count such as "2 of 6 machines match". Next: the same entry
  from Search, live updates through Watch, and a page per resource.
- **Settings**: clusters from a kubeconfig file or the clipboard, encrypted
  with an Android Keystore key. Importing a file with the same contexts
  replaces it. Each cluster has its own page: its views (Argo CD apps, Ceph,
  Alerts, etcd) with what each shows right now, its integrations with their
  switches and Rescan, Talos, and Remove, which drops what was kept for the
  cluster. A cluster that is not in use only offers to be used or removed.
  A talosconfig is paired on import, by hand, or by name (`admin@lab` and
  `lab`). App lock: fingerprint or screen lock when Lookout starts and when
  it comes back after a chosen time away (right away to 15 min); turning it
  on or off asks too.
  Theme: Auto (the default) follows the phone, Light and Dark stay put. The
  switch applies at once, logs and YAML included, and the splash screen
  already wears the chosen theme on Android 12 and later.
  About, at the bottom: the versions (Lookout, channel, commit, and for the
  cluster in use Kubernetes and Talos), each copyable and all at once; Report
  a problem, which opens a GitHub issue with those versions filled in and
  nothing that names a cluster; credits and the open-source licenses of
  every dependency, listed at build time by the AboutLibraries plugin.
- **Introduction**: a first start with no cluster opens on a short sequence
  (what Lookout is, add a kubeconfig and an optional talosconfig, the app
  lock), every step skippable, ending on Now. Settings, About shows it again.
- **Updates**: off by default; a switch in Settings makes Lookout follow the
  GitHub releases of its own channel (see Releases). The card also shows the
  installed build and channel, and checks, downloads and installs on request.

Writes are few and guarded: restart, scale (Deployment, StatefulSet),
deleting a pod its controller recreates, and what each integration's own tool
does:

- Argo CD, on the app's page: Refresh and Hard refresh (the
  `argocd.argoproj.io/refresh` annotation), Sync (the `operation` the Argo CD
  server writes, with Prune, Dry run, Only out-of-sync and Force as options)
  and Terminate while an operation runs.
- Flux Kustomizations and HelmReleases: Reconcile (the
  `reconcile.fluxcd.io/requestedAt` annotation, with `forceAt` for a forced
  HelmRelease upgrade), Suspend and Resume.
- cert-manager Certificates: Renew, as `cmctl renew` (an `Issuing` condition
  on the status).
- CloudNativePG Clusters: Restart, as `kubectl cnpg restart`, and Switch
  primary to a chosen healthy replica, as `kubectl cnpg promote`, marked as
  risky.

Each one names its target, shows the exact request, is checked with a
server-side dry run, needs the phone's screen lock or a fingerprint, and
carries the field manager `lookout`. A phone without a screen lock cannot
write. Everything else is read-only.

A pod or workload page also opens a shell in a running container, from the
Shell button or a tap on a container card. It is line mode: every line typed
runs as a command of its own (`sh -c <line>`, `bash`, or a command of your
choosing) over the API server's exec WebSocket, with no terminal, so `cd` and
variables do not carry over, and Stop closes the connection without
signalling the command, which may run on in the container. The connect sheet names the target, shows the
exact argv, and checks what it can without running anything: the right to
`create pods/exec` and the container's state. There is no dry run, and Argo CD
neither sees nor reverts what a command does. The screen lock or a fingerprint
unlocks one container's shell at a time, until 10 min pass without a command,
the app lock engages, or the app spends more than 60 s in the background.
Output stays on the screen and in memory only; each session leaves an
encrypted record per cluster (target, command, every line with its exit code,
never output), the last 200 kept. A cluster can be set read-only: the data
layer then refuses every write and every shell before anything is sent, and
the buttons are dimmed with the reason.

The actions of a page sit in one bar at its bottom, above the navigation bar,
on every page that has some (objects, Argo CD apps, machines, etcd, a
cluster's settings): reads first, then changes, removals apart at the end,
and a menu for those that do not fit. The rule, and what stays out of the
bar, is in [`docs/ui.md`](docs/ui.md).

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
also creates a `shell` namespace to try the shell in: a busybox Deployment
with two replicas, and a `pause` pod, whose image has no shell.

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

## Layout

- `app/src/main/kotlin/casa/nerds/lookout/LookoutApp.kt`: navigation suite and
  the tab back stack (Navigation 3).
- `navigation/Destinations.kt`: tab keys, labels and icons.
- `kube/`: kubeconfig parsing, TLS from embedded certificates, a read-only API
  client with watches, the few writes, exec over WebSocket, and event folding.
- `data/`: what the screens read of a cluster, shared and queued, and the gate
  every write and shell passes.
- `talos/`: talosconfig parsing and the Talos API client. Talos client keys are
  Ed25519, which Android's TLS stack cannot sign with, so this connection uses
  Bouncy Castle's TLS provider, and gRPC calls are plain HTTP/2 requests through
  OkHttp. Message classes are generated from the protos in
  `app/src/main/proto/`.
- `store/`: encrypted storage of imported configs.
- `update/`: self-update from GitHub releases: channel and `version.json`
  rules, the download with its hash check, the install session and the daily
  job.
- `ui/`: screens per tab, shared components and the theme (a light and a
  dark palette, their Material color schemes, bundled fonts; a unit test holds
  both palettes to WCAG contrast). Font licences are in `app/src/main/assets/licenses/`.
  `ui/components/ActionBar.kt` is the bottom action bar every page uses; its
  rule is in `docs/ui.md`.
