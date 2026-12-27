# Development

How to build, run and test Lookout. The code map is in
[architecture.md](architecture.md); what a change is expected to respect is
in [CONTRIBUTING.md](../CONTRIBUTING.md).

## Requirements

- A JDK to run Gradle, 17 or newer; CI runs Temurin 25
  (`.github/workflows/ci.yml`). The code compiles for Java 17 with a JDK 17
  toolchain (`jvmToolchain(17)` in `app/build.gradle.kts`): Gradle uses an
  installed JDK 17, or downloads one (the foojay resolver in
  `settings.gradle.kts`).
- Android SDK where `ANDROID_HOME` says, `/opt/android-sdk` when it is not
  set, with cmdline-tools, platform 37.2
  (`sdkmanager "platforms;android-37.2"`), build-tools 37 and the emulator.
  On Arch, the AUR packages `android-sdk-cmdline-tools-latest`,
  `android-sdk-build-tools` and `android-emulator` provide the tools.
- Write access to the SDK for Gradle (for one in `/opt/android-sdk`, a group
  `android-sdk` with an ACL on it).
- The `android` command line tool, which the emulator and run tasks call:
  [Android CLI](https://developer.android.com/tools/agents/android-cli).
- An emulator named `medium_phone`: `android emulator create medium_phone`.

The SDK names the platform `android-37.2`, so `app/build.gradle.kts` declares
`compileSdk` with `release(37) { minorApiLevel = 2 }`; a plain
`compileSdk = 37` does not find it. `targetSdk` is 37 and `minSdk` 30.

## Testing against a local cluster

Writes are never tested against a real cluster. Two local ones cover the
app: a Talos cluster in Docker with a homelab in it, for both APIs and for
the screenshots, and a `kind` cluster with the fixtures, which hold every
state of every integration.

### The Talos cluster `lookout-demo`

```bash
mise run dev:talos        # six Talos machines in Docker, Ready in about 100 s
mise run dev:demo         # a homelab on them, about 80 s more
mise run dev:talos:adb    # reach it from the emulator named by ANDROID_SERIAL
mise run dev:talos:down   # remove it; --purge also drops what it keeps
```

The demo cluster held in the app is this homelab as `mise run dev:demo:capture`
(`dev/demo/capture.py`) reads it, a few minutes after `dev:demo`: every
listable kind, the pod table, discovery, the last lines of every container,
the alerts and silences of the Alertmanager, with Secrets turned to obvious
fakes (a Helm release keeps its Secret, cut to what the Helm screens read:
name, revision, status, description, notes and times, the chart's name and
versions, the values given with credentials faked, and the kind, name and
labels of each object of its manifest) and the machine ids, certificates and the warnings about the host's
disk left out. What the kubelet in Docker reads from the host becomes the
machine's own: a Node's capacity is what it allocates, its disk
(ephemeral storage) is a drive of its own (256 GB on a control plane, 512 GB
or 1 TB on a worker, picked by its name, less the GiB of the other Talos
partitions), its kernel is the one its Talos release ships
(`TALOS_KERNELS`: a release missing there stops the capture), the host's
swap is gone, and a Go program that logs `GOMAXPROCS` counts the cores of
its machine. Each kubelet's `stats/summary` is made from the claims and the
running pods held rather than read (a host path in Docker reports the
host's disk): every claim a running pod mounts reports its own size, less
what ext4 keeps, filled as `VOLUME_FILLS` says (the photo library 91 %, the
first PostgreSQL instance 96 %, the others 12 to 64 % by name).
The Service of VictoriaLogs is held and the store is not read (its answers
are bound to the time of the question): the app answers the history of a
log from the lines held. A kubelet keeps two runs of a container, so the
earlier runs of one that restarted are made (`history`): a stand-in writes
the same lines at every run, and each earlier run is the run before the
current one, written when the kubelet's restart delays (none, 10 s, 20 s,
up to 5 min) say it started, never before its pod did.
Each line is moved with the rest of the cluster, and so is the time the app
printed in it when it is within a day of the line's own (`[12/07/26
16:37:10]`, klog's `I1207 16:37:10`, ISO, `2026/12/07`; read as UTC): a
line reads as written when the store says it was. A build date or an
expiry printed in a line stays as written.
The metrics store is not captured either (its answers too are bound to the
time asked): `DemoMetrics` adds a Service `monitoring/vmsingle-homelab` and
answers the range queries Lookout asks of it with made-up series. Each
starts from what metrics-server said of the machine or the pods at the
capture and moves with the time of day: a daily wave at 1 at 16:30 UTC
(a chart ending then meets the Overview; at other hours its CPU ends up to
a quarter under it), some noise, a burst from 14:05 to 14:20 UTC that is
loud on `worker-1` and the `media` pods, and a backup bump at 02:14.
Its node-exporter series (load, cache, waits, disk and network
throughput, filesystems, temperature) give `worker-2` some memory pressure
all day and fill `worker-3`'s `/var` to 88 %. The alert on the volume of
the first PostgreSQL instance carries the expression of its rule
(`ALERT_RULES`), and that volume passes it when the alert starts. The
same instant always gives the same value, so a zoom finds what the wide
view showed.
The schemas are not captured either: the homelab's CRDs are schemaless
stand-ins, and the OpenAPI v3 documents weigh megabytes. `mise run
dev:demo:schemas` (`dev/demo/schemas.py`) writes them from upstream into
`app/src/main/assets/demo/schemas/`, gzipped and the same at every run: for
each CRD the demo holds, a file with the `openAPIV3Schema` of each of its
versions from the release the homelab runs (`CRD_SOURCES`; a CRD with no
source stops the script), and for each built-in group version it holds a
list of, the document Kubernetes publishes (`api/openapi-spec/v3`), without
its paths.
`DemoSchemas` puts the schemas in the CRDs as the API server serves them
and answers `/openapi/v3/...` from the documents, so explain pages, the
Schema tab and the create skeleton can be tried in the demo
(`DemoSchemasTest`). Run it again after a capture changes the demo's CRDs
or groups.
The status of each autoscaler, PodDisruptionBudget and ResourceQuota is
made from the pods held as their controllers make it: an autoscaler reads
the CPU load `AUTOSCALER_LOADS` gives it (the demo has no metrics-server;
one missing there stops the capture), a budget counts the ready pods its
selector picks, a quota sums what its namespace's pods ask for. Those of
the homelab's manifests a capture predates are added from the manifests
(PyYAML reads them), with ids made from their names.
`dev/demo/capture.py --rewrite` runs that rewrite alone over
the `cluster.json` held, with no cluster. Then `DemoTalosCapture` records what the machines answer
through the talosconfig: their reads, every resource of every type that
holds no secrets (all of them on `cp-1` and `worker-1`, the light ones on
the others, the software bill of materials on `cp-1` only), a few
directories and files, service logs and events. The types TalosGate locks
(the control plane's manifests among them, which hold the bootstrap
token's Secret) and the kernel log (the host's) are never asked for, and
`DemoTalos` refuses a read of a locked type even if the data held one.
What a machine in Docker reads from the host's kernel is turned to the
machine's own share, as its Node allocates it (`DemoHostFigures`): the
CPU count and the CPU counters are its cores, the memory its own with what
metrics-server saw its pods use, a tmpfs sized from the host's memory is
sized from the machine's, the host's disk under `/var` is the Node's
(`/dev/nvme0n1p6`, EPHEMERAL, 15 to 45 % of it used), and the load is a quiet one, 0.1 to 0.4 times
its cores, seeded by its name. `worker-1`, where Jellyfin and the failing
library backup run, is the one machine whose load is a reason to look: above
its 8 CPUs, which marks it amber. `CPUStats` and `MemoryStats`, the host's `/proc` and nothing
of the machine's, are left out. `LOOKOUT_DEMO_TALOS_REWRITE=1 ./gradlew
:app:testDebugUnitTest --tests casa.nerds.lookout.demo.DemoTalosCapture
--rerun` runs that rewrite alone over the `talos.json` held, with no
cluster. Both steps fail when the data names the host or
the person running it, or holds one of its figures (its kernel, its memory,
swap or disk size, a `/dev/mapper/` device, its processor count in a Node's
capacity, a log or a machine's CPUs), and the second when it holds a
private key or a token secret. `DemoDataSetTest` holds the committed data
sets to the same: every Node's capacity is what it allocates, and every
machine's CPUs, memory and disk are its Node's. The homelab runs no
Crossplane: `dev/demo/crossplane.py` writes that of the demo by hand (a
definition, its composition, the apps it publishes and what they are made
of, one of them not ready), `dev/demo/devices.py` the GPUs of its
machines, one of them held by Jellyfin through a claim,
`dev/demo/reports.py` what a policy engine would say of two of its apps,
`dev/demo/rollouts.py` an app that Argo Rollouts updates, whose new version
waits for a person with half of the work, and
`dev/demo/acme.py` the Order and the Challenge of the certificate that is not
renewed. `dev/demo/tls.py` makes with openssl the certificate of a Secret that a
Certificate names, for its names and dates, and throws its key away.
`capture.py` adds them at every run;
`python3 dev/demo/capture.py --rewrite` alone puts a change of them in the data
held, with no cluster. Run the capture again and commit `app/src/main/assets/demo/cluster.json`
and `talos.json` when the demo or what Lookout reads changes.

`dev:talos` (`dev/talos/up.sh`) needs Docker and `talosctl`, no root. It
runs three control planes (`cp-1` to `cp-3`, 10.7.0.11 and up) and three
workers (`worker-1` to `worker-3`, 10.7.0.21 and up) on the Docker network
`lookout-demo`, and writes `kubeconfig` and `talosconfig` to
`~/.talos/lookout-demo/` (`LOOKOUT_DEMO_DIR`). The APIs of `cp-1` are
published on `127.0.0.1:26443` (Kubernetes) and `127.0.0.1:25000` (Talos),
the same at every run. `dev:talos:adb` runs the two `adb reverse` lines for
them and pushes both files to `/sdcard/Download/`; import them from
Settings. The talosconfig names the forwarded `cp-1` as its endpoint, and
the Talos API forwards each call to the machine named by its address, so
every machine answers through that one port. The certificate authorities of
the cluster stay in `secrets.yaml` beside the two files: a cluster made
again is the same one to an emulator that already holds them.

`talosctl cluster create docker` is not used: it makes one control plane,
names the machines after the cluster and publishes the APIs on ports that
change. The script runs the same containers itself, with a configuration
from `talosctl gen config`. What a Talos machine needs to work in Docker on
this kind of host is in its patches:

- Images. Docker's embedded DNS does not answer inside the machines, so
  they pull nothing by themselves. A pull-through cache per registry
  (`registry:2` in proxy mode for `docker.io`, `ghcr.io`,
  `registry.k8s.io`, `quay.io` and `gcr.io`) runs on the cluster's network,
  and a `RegistryMirrorConfig` per registry points the machines at it: any
  image pulls, nothing is pushed beforehand, and the layers stay in Docker
  volumes for the next cluster (the first one took 500 s to be Ready on a
  slow link, the next ones 83 to 99 s).
- Evictions. The kubelet sees the disk of the host and evicts every pod
  when it is nearly full: `evictionHard` is `0%` for `nodefs.available`,
  `nodefs.inodesFree` and `imagefs.available`.
- Services. A host without the `br_netfilter` module (it cannot be loaded
  without root) drops the answer of a pod reached through a Service from a
  pod of the same machine, which breaks DNS for every pod beside a CoreDNS:
  kube-proxy masquerades all Service traffic (`masqueradeAll`).
- Size. The kubelet also sees the processors and the memory of the host.
  `systemReserved` takes away what the host has above 4 CPUs and 8 GiB on a
  control plane, 8 CPUs and 16 GiB on a worker, so the capacity of a machine
  and what its pods request compare as on a small server.

What Lookout shows of Talos on this cluster, checked on the emulator on
2026-12-07 (Talos 1.14.6):

| Feature | In Docker | Why, or what was seen |
|---|---|---|
| Machines: every node, its role, Talos version and address | works | six machines, grouped by zone |
| Services, and the restart of one | works | `kubelet` restarted on a worker |
| etcd: members, quorum, leader, database size | works | three members, quorum 2 |
| The Kubernetes API down: Machines and etcd from the Talos API alone | works | kube-apiserver given a missing image on every control plane (a `KubeAPIServerConfig` patch); etcd frozen (SIGSTOP) on two members for a lost quorum, its member list then fails with "no leader" |
| Talos resources, of one machine and of every machine | works | `MachineStatuses`, `Diagnostics` over the six |
| Files: a directory, a file | works | `/etc`, `/etc/hosts` |
| Debug shell | works | its image comes through the cache |
| Node shell | works | in `kube-system`, the one namespace Talos lets a privileged pod in |
| Metrics of a machine | works | from the VictoriaMetrics of the demo |
| Kernel log | limited | the kernel is the host's: the same lines on every machine |
| Load, CPU, memory, processes | limited | the host's numbers: a busy host puts "Load over twice its CPUs" on every machine; the in-app demo turns them to each machine's share |
| Disks and mounts | limited | no disk is reported; the mounts are the host's file system; the in-app demo gives each machine a disk of its own |
| Reboot | limited | refused: "method is not supported in container mode" |
| Upgrade, shutdown, etcd hand-off and defragment, network connections | not tested | |
| A clock out of sync, Talos versions that differ, a staged upgrade | not tested | cannot be staged in containers; `FleetHealthTest` holds their rules |
| A volume that failed, a service that waits for one | not tested | a container has no volume of its own; `FleetHealthTest` and `AttentionTalosTest` hold their rules |
| The SMART health of a disk | not tested | a container has no disk; `DiskHealthTest` holds specs as Talos 1.15 writes them |

The QEMU provisioner (`talosctl cluster create qemu`) would lift the limits
of the table, each machine having its own kernel, disks and clock, and a
reboot or an upgrade that really happens. It sets up its network as root;
no rootless way was found.

`ghcr.io/siderolabs/nixybox` is a small image with the Nix layout the
`HOST_NS` profile of the debug shell needs; it holds `sh` only, so give
`sh` as the argument.

### The demo homelab

`dev:demo` (`dev/demo/apply.sh`) fills `lookout-demo`, and only it, with
what a homelab runs, healthy overall:

- `media` (Jellyfin, Immich, Sonarr, Radarr, Prowlarr), `home` (Home
  Assistant, Mosquitto, Zigbee2MQTT, ESPHome), `monitoring`, `databases` (a
  CloudNativePG cluster of three instances), `argocd`, `cert-manager`,
  `gateway` (a Gateway and a route per application) and `rook-ceph` (three
  monitors, six OSDs): about 100 pods, with requests that fill two thirds of
  the workers, ConfigMaps, Secrets with made-up values, claims, CronJobs
  and their past runs.
- `velero`: a storage location, a nightly schedule of the applications
  with their volumes and an hourly one of the home automation, and their
  last backups, all fine (`homelab/backups.yaml`). The capture of
  2026-12-07 got them from that file applied as a capture would read it,
  not from a new run of `dev:demo`.
- Three Helm releases, installed with the `helm` CLI (Helm 3 through mise
  when it is not on the PATH) by `dev/demo/helm.sh`: `home/homepage` (an
  install, two upgrades and a rollback to the second revision),
  `gateway/cloudflared` (an install and an upgrade, a fake tunnel token in
  its values) and `monitoring/uptime-kuma`, whose upgrade to a chart that
  changes the selector of its Deployment the API server refuses, so the
  release is failed. They come from one local chart, `dev/demo/helm/app`,
  packaged under the name and versions of the real chart at each revision,
  with the values of `dev/demo/helm/values/`: nothing is pulled.
- Eight things for Now, and no more: a pod that crashes on a CUDA error, a
  pod no machine can take (it asks for a GPU), a backup CronJob whose last
  run failed, a certificate three days from its end, an Argo CD
  application out of sync, the failed Helm release, and the two volumes
  nearly full (the first PostgreSQL instance and the photo library). Two
  alerts fire, on the first and the fourth.
- For the pages that tell no Now item: an autoscaler that holds Immich's
  server at its maximum of two past its CPU target, a budget over it that
  lets one pod go and one over the single Home Assistant pod that lets none
  go, and a quota and a LimitRange in `media`, its memory requests 90 %
  used and its memory limits 96 %.
- Pods of several containers, for the container chips of a log and the
  Containers of a pod: Grafana as its chart runs it, two `k8s-sidecar`
  containers next to it and `kubectl.kubernetes.io/default-container:
  grafana`, whose first run ends on PostgreSQL not answering yet, so its
  previous run has lines; `gateway/cloudflared`, whose second revision adds
  a Fluent Bit native sidecar (an init container with `restartPolicy:
  Always`) to both replicas; and CloudNativePG's `bootstrap-controller` init
  container on each `pg-main` instance, which writes three lines and ends.
  The capture of 2026-12-07 predates them: they were written into
  `cluster.json` as a capture reads them.

Every application is one small program, `dev/demo/standin`: a busybox that
listens on the application's ports, holds some memory, burns some CPU and
writes the application's log lines, picked by the name of its pod out of
`dev/demo/standin/apps/` (a sidecar or an init container names its file in
`STANDIN_APP`, which the capture leaves out). It is pushed to the cluster's own registry under
the name of each real image (`ghcr.io/jellyfin/jellyfin:10.11.4`), and the
mirrors ask that registry first, so the pods carry the real names and no
application image is pulled. The workloads are a table in
`dev/demo/workloads.sh`, the routes one in `dev/demo/routes.sh`, the rest
is YAML in `dev/demo/homelab/`.

What Lookout talks to is real: metrics-server, an Alertmanager, and the
VictoriaMetrics and VictoriaLogs of the fixtures. The volumes are real too:
the StorageClasses `ceph-block` and `ceph-filesystem` are served by two
local-path-provisioners that answer to the names of the Ceph CSI drivers.
No operator runs: the objects of Argo CD, cert-manager, CloudNativePG, the
Gateway API and Rook carry the status one would write, with the CRDs and
the relative dates of the fixtures (`dev/fixtures/lib.sh`).

### Taking screenshots

Screenshots for a pull request and for the README come from the demo
cluster held in the app: no cluster and no network, and the same pictures
at every run.

```bash
ANDROID_SERIAL=emulator-5554 mise run shots         # build/shots/<screen>-<theme>.png
ANDROID_SERIAL=emulator-5554 mise run screenshots   # the same, then docs/screenshots and the README images
```

Neither needs an emulator of your own: the Screenshots workflow (`gh workflow
run Screenshots --ref <branch>`) takes the README pictures and every film
below on runners of GitHub, each on an emulator of its own. It commits nothing: the
`taken-*` artifacts of the run hold the new files under their paths in
`docs/`, to look at and then copy over. `dev/screenshots/widget.py` puts the
Now widget on the home screen there, for the on-call journey. A text the
walk of `shots.py` no longer finds does not stop it: they are all named at the end,
and the run fails.

`dev/screenshots/shots.py` installs the debug build (or `--apk`, such as a
pull request's release APK from CI) and, for each theme,
clears its data, explores the demo from the welcome and walks a fixed
list of screens: `intro`, `now`, `crash-logs`, `workload`, `restart` (the
sheet of a restart, its dry run answered), `restart-refused` (its dry run failed), `pod`, `object`, `pod-logs`, `argo`, `events`,
`search`, `machines`, `machine`, `files`, `file`, `settings`, `cluster`,
`now-quiet`. The last one is Now on a day when nothing needs a person: the
app started with the `demo_quiet` extra (`--ez demo_quiet true`)
answers as `demo/DemoQuiet.kt` says, the same data set without the
workloads that fail or wait for a person, its alerts and its failed Helm revision, with a certificate and a
volume some way from their limit and a CronJob that runs every hour.
Then it starts the app once more with the `demo_machines` extra, which makes
it list 194 made-up nodes after the demo's six (`demo/DemoFleet.kt`:
five pools, three zones, two nodes not ready, one cordoned, one under disk
pressure), and takes the Machines tab of that large cluster:
`machines-large` (rows by pool), `machines-large-menu`,
`machines-large-grid`, then `search-pool` and `pool-label`. The
demo's data was captured at one moment (`capturedAt` of
`assets/demo/cluster.json`): the app is started with that instant as the
demo's clock (the `demo_now` extra) and the
emulator's clock is set to it, in UTC, before each screen, so ages and times
read alike at every run. The status bar shows 12:00 with full Wi-Fi and
battery; animations are off while it runs, and the clock, time zone and
animations are put back after. Where a field takes the focus (Search) the
keyboard is hidden: its toolbar would show, and with it what the clipboard
holds, which an emulator shares with its host. Two runs give the same
pixels but for the cursor of that field, which may be caught on or off, and
the end of the gesture handle. Give the pull request's pictures from
`build/shots/`, light and dark.

The `demo_busy` extra (`--ez demo_busy true`) makes the demo's Argo CD app
`monitoring` a busy one (`demo/DemoBusy.kt`), for the pictures of an app's
page: 47 resources of the monitoring and logging namespaces, of
kube-system and the metrics store's Service, a long ComparisonError, a last sync that failed on a Deployment
and a PreSync hook, resources out of sync, missing and to prune, and the
eight objects of its namespace that Helm installed or that were left behind
as the orphans Argo CD warns about. The objects it adds to the app carry no
tracking annotation, so their pages name no owner.

Any build honours `demo_now`, `demo_quiet`, `demo_busy`, `demo_story` and `demo_down`, release builds
too: they only change what the demo cluster answers, which a real cluster
never reads, so another app sending them changes nothing else.

What the capture does not read but makes, the same at every run: the status
of each autoscaler, budget and quota (`policies`), the log history of the
crash loop (`history`), what the kubelets tell of the volumes (`kubelets`),
and the tracking annotation of Argo CD on every object an Application lists
(`tracked`). The homelab runs Argo CD without a repository to sync from, so
the status of its Applications is written by hand and nothing marks what
they manage; the annotation is what makes an object's page name its app.
The Applications name their repository `https://forge.example/homelab/gitops`,
a name that resolves nowhere.

The update toast needs a release to offer: "Testing updates on an emulator"
under "Updates in the app" serves one from the PC.

With `--readme` (`mise run screenshots`) it also writes the screenshots the
README is drawn from (`docs/screenshots/`, half size) and runs
`dev/screenshots/compose.py`, which draws `docs/assets/hero-*` and
`screens-*` and needs no device. They need Pillow.

The README's on-call journey (`docs/assets/journey-*.gif`) is filmed on a
day of the demo that is made up for it, the story day:

```bash
ANDROID_SERIAL=emulator-5554 LOOKOUT_PIN=<the emulator's PIN> mise run screenshots:journey   # docs/assets/journey-light.gif and journey-dark.gif
ANDROID_SERIAL=emulator-5554 LOOKOUT_PIN=<the emulator's PIN> dev/screenshots/journey.py --road rollback   # build/journey/journey-rollback-*.gif
```

The app started with the `demo_story` extra (`--es demo_story rollback` or
`revert`; any other word ends it) answers as `demo/DemoStory.kt` says: the
quiet day with one thing wrong. Sync #87 of the Argo CD app `media` put the
`-cuda` image on `immich-machine-learning` minutes ago, its pod crashes as
in the demo, the Deployment has the ReplicaSet of its working revision next
to the new one, and the app is Degraded. None of that was captured: it is
written from the demo's data, and `DemoStoryTest` holds it.

**The film plays one change.** The demo a person explores refuses every
change, after answering its dry run. On the story day the gate lets a
confirmed operation through (still behind the screen lock), and the demo
answers the one change of the road as if it had been sent, then moves its
day on a step at a time, as Argo CD would write it, so the app's page
follows it live (the demo's watch of that app tells each step): on the
revert road the refresh asked (10 s), then the app compared and found out
of sync with the revert (10 s); on both roads a sync that applies the
app's resources in three waves, the first (10 s), then the second while
the workload rolls out (12 s); then the day is at its after. The steps are
long enough for a page to show each and for the film to catch it. Nothing
is sent anywhere, and every other change is refused as ever. The two roads:

- `revert`, the README's: `media` syncs by itself, so the fix belongs in
  Git. The app's page opens its repository in the browser, on the **mock
  forge** of `dev/demo/forge/`, "forgehub": a made-up forge (one page, its style and
  its script, no request to anywhere else) with the pull request behind
  #87, a Revert button and a Merge button. The change Lookout plays is then
  a Refresh: the app syncs the revert as #88 and is healthy. The forge's
  commits are those of the demo's app, and `DemoStoryTest` holds that too.
- `rollback`: `media` syncs by hand, and the change is its rollback to
  deployment #86. The workload runs again and the app stays OutOfSync,
  which Now keeps telling.

`dev/screenshots/journey.py` works as the loop's recorder below (the shared
parts are in `dev/screenshots/film.py`): stills of the emulator, with the
marks of the taps, the magnified log line and the captions drawn over them,
on a held clock (02:14), so two runs give the same film. Each tap mark sits
on the middle of the control as the screen (or the forge's page) reports its
bounds. It needs, besides what the loop needs:

- a screen lock with a PIN on the emulator, given as `LOOKOUT_PIN`: the
  change goes through the real unlock. The `medium_phone` snapshot has a
  PIN nobody knows, so use an AVD of your own (`avdmanager create avd`,
  then `adb shell locksettings set-pin`). The system keeps its prompt out
  of screenshots, so the film has no frame of it;
- the Now widget on one of the first two home screens, for the first beat; without it
  the film starts on Now;
- for the revert road, Chrome on the emulator and `openssl` on the PC. The
  recorder starts `dev/demo/forge/serve.py` (HTTPS on `127.0.0.1:18443`,
  with a certificate made for the run), brings that port into the emulator
  with `adb reverse`, and leads Chrome to it under the demo's name: it sets
  Chrome as the debug app, which makes it read
  `/data/local/tmp/chrome-command-line`, and writes there
  `--host-resolver-rules="MAP forge.example 127.0.0.1:18443"` and
  `--ignore-certificate-errors-spki-list=<the key of that certificate>`. So
  Lookout shows and opens `https://forge.example/homelab/gitops` as it
  would any repository, and the address bar reads `forge.example`. The
  recorder removes the file, the debug app and the port when it ends. The
  forge tells its own server where it drew its buttons, which is how the
  recorder taps them: a web page is not in the screen's own description.

The README's Talos journey (`docs/assets/journey-talos-*.gif`) is filmed
on a tablet, on another day made up for a film, the down day:

```bash
ANDROID_SERIAL=emulator-5554 LOOKOUT_PIN=<the emulator's PIN> mise run screenshots:journey:talos   # docs/assets/journey-talos-light.gif and journey-talos-dark.gif
```

The app started with the `demo_down` extra (`--ez demo_down true`; `false`
ends it) answers as `demo/DemoDown.kt` says. Until its one change is
played:

- every call to the Kubernetes API fails as a server that is not there
  (a refused connection), so Lookout reads no node, no pod, nothing;
- the Talos API answers on five machines. `cp-2` is restarting and does
  not answer. On `cp-3` the etcd service is "Failed", and its log ends on
  three lines that say why (a disk too slow, then a write given up);
- etcd has no quorum: the member of `cp-1` answers without a leader, and
  the list of members fails with "etcdserver: no leader".

**None of this was captured from a broken cluster.** It is written over the
one capture the demo holds (`assets/demo/talos.json`): the recorded
answers are changed in code, and the three log lines and the failure
message are made up. The shapes are those a Docker Talos cluster gave when
it was broken that way for real, which is how the app's side was checked
(the member list failing after a few seconds with "no leader", each
member's own status with leader 0, a silent machine). `DemoDownTest`
holds the day.

**The film plays one change**: the restart of etcd on `cp-3`. The gate
lets it through behind the screen lock, the demo answers the call as a
machine answers one, and from then on the cluster is whole: the Talos API
as captured, `cp-2` back, and the Kubernetes API on the quiet day. Why a
restart cures that etcd is not told, because nothing was cured: it is a
film of where Lookout takes a person, not of a repair. Every other change
is refused as ever.

`dev/screenshots/journey_talos.py` is the journey's recorder, on the same
helpers (`film.py`), twice as wide as a phone's film. It needs a tablet
emulator, wider than high, with a PIN of its own given as `LOOKOUT_PIN`
(`avdmanager create avd -d pixel_tablet`, then `adb shell locksettings
set-pin`). The README's films are taken at 2000x1500 pixels and 320 dpi
(`adb shell wm size 2000x1500`), a 4:3 tablet of 1000x750 dp: two panes
beside the rail, and text that still reads at the 800 pixels the README
shows the film at. Under the notice of the refused connection the row of
etcd can start below the fold, so the recorder scrolls the machine's page to
it. It clears what Lookout kept of the demo cluster first (the cluster's Clear
cache), so Now starts with nothing saved, as on a cluster
never read: with a saved state Now would show it, dated, over the failure.

The README's third journey (`docs/assets/journey-tied-*.gif`), over
"Privacy and security", is what Lookout does not let happen by accident:

```bash
ANDROID_SERIAL=emulator-5554 mise run screenshots:journey:tied   # docs/assets/journey-tied-light.gif and journey-tied-dark.gif
```

`dev/screenshots/journey_tied.py` films the demo a person explores, on no
made-up day: a Secret masked then shown, a restart the API server accepts in
a dry run and one it refuses, and the cluster set read-only. Nothing is
confirmed, so it needs no PIN. A shown value leaves the screenshot black
(`SecureWindow`): the recorder stops if it does not, and writes on the black
screen why it is. The read-only switch is put back off.

The README's demo loop (`docs/assets/loop-*.gif`) comes from the same demo
cluster:

```bash
ANDROID_SERIAL=emulator-5554 mise run screenshots:loop   # docs/assets/loop-light.gif and loop-dark.gif
```

`dev/screenshots/take.py` installs the debug build (or `--apk`), holds the
clock and the status bar as above, and takes five screenshots per theme
(kept in `build/loop/`): Now, the log of the crashing pod's previous run,
the clock of its bar open on the windows of the log store, its history
over 24 h, and its errors only. It draws the rest itself: the mark of each tap, the last
error magnified over its line, and a caption under the screen for each of
the three beats. The loop is 600 pixels wide, twice the width the README
shows it at, lasts 10 s, and every frame shares one palette of 96 colors,
which keeps each file under 450 KB; the times of the beats are the
constants at the top of the script. It never clears the app's data: Lookout
must be new, or have the demo cluster in use or on offer in Settings, with
its theme on Auto.

### The fixtures on kind

A `kind` cluster of your own (`kind create cluster --name lookout
--kubeconfig <file>`) holds the fixtures. Forward its API port into the
emulator with `adb reverse tcp:<port> tcp:<port>`, push its kubeconfig to
`/sdcard/Download/` and add it from Settings.

`mise run dev:helm` installs the Helm fixtures with the `helm` CLI from the
chart in `dev/fixtures/helm/demo`, in the namespace `helm-demo`: `shop`
(three revisions, labelled as a Flux HelmRelease that is created with it),
`cache` (deployed), `broken` (failed: an object in a namespace that does not
exist), `stuck` (pending-install: Helm is killed while it waits for a hook,
and the revision is dated 15 min back) and `legacy` (kept in a ConfigMap).
It leaves the releases that exist as they are. `dev:fixtures` runs it too
when `helm` is installed.
It also creates two ServiceAccounts with the read-only `view` role, to see
Helm under limited access: `helm-lister` may list Secrets but not read one,
`helm-viewer` may do neither. `kubectl -n helm-demo create token <name>`
gives the token of a kubeconfig for one.

`mise run dev:fixtures` (with `KUBECONFIG` set to the kind cluster) loads
schemaless CRDs and sample objects for every integration (Argo CD, Rook Ceph,
cert-manager, CloudNativePG, Gateway API, the VictoriaMetrics and Prometheus
operators, Flux, Velero, Crossplane) in good and bad states (`ceph.yaml` has two CephClusters,
pools of each kind, their StorageClasses, OSDs that crash, cannot be
scheduled or are scaled down, and a stand-in for the metrics of each
ceph-mgr), an Alertmanager with two test alerts
and a single-node VictoriaMetrics scraping cAdvisor, the kubelet (volume
stats) and a kube-state-metrics that watches pods, and in the namespace
`logging` a single-node VictoriaLogs fed by a vlagent that reads the
container logs of each node (seven days kept, on a 1 Gi claim), so every
integration screen, kind page, chart, Now item and log history has data. No operator runs: the objects carry
the status a real one would write, with dates set relative to the load.
`crossplane.yaml` holds a platform in the namespace `platform`: a composite
`Website` that is ready (`shop`), one a bucket holds back and whose route is
missing (`blog`), one its composition cannot make (`wiki`), one paused
(`docs`), and a provider that is not healthy; `crossplane.sh` loads it.
`autoscalers.yaml` and `autoscaling.yaml` hold the node autoscalers:
Karpenter's NodePools (`default` at its limits, `gpu` whose EC2NodeClass
finds no subnet), NodeClaims ready, drifted and being replaced, failing to
launch and never registered, a ProvisioningRequest, a batch in the
namespace `autoscaling` that no node can take, and a stand-in of Cluster
Autoscaler in kube-system (a Deployment and a Service named as its chart
names them, and the status it publishes, with a node group in backoff).
`autoscalers.sh` writes Cluster Autoscaler's events on the batch's pods;
events last an hour, so run it again to see them. The status reads as
silent 10 min after a load, as a Cluster Autoscaler that stopped would:
load the fixtures again to see it healthy. The pages were checked against
the upstream CRDs (Karpenter v1.15.2, its AWS provider v1.15.4) on a
throwaway kind cluster; the fixtures' CRDs are schemaless. It
also creates namespaces to try the shell in. `shell` has a busybox Deployment
with two replicas and a `pause` pod, whose image has no shell.
`shell-restricted` enforces the restricted Pod Security Standard on its `pause`
pod, and in `shell-locked` an admission policy refuses every debug container.
The namespace `rollout` has a Deployment (`slow-web`, four replicas), a
StatefulSet (`slow-db`) and a DaemonSet (`slow-agent`) whose pods are ready
12 seconds after they start, so a rollout lasts long enough to be watched.
`mise run dev:rollout` starts one on all three (or `mise run dev:rollout
deployment`, `statefulset`, `daemonset`) by swapping their image between two
tags of the same busybox, which also gives them revisions to roll back to;
`mise run dev:rollout fail` gives the Deployment an image that does not
exist, and after a minute its rollout is `ProgressDeadlineExceeded`. A
ReplicaSet no Deployment owns (`alone`) is there for the page of one that
can be scaled.

`mise run dev:fixtures:netpol` loads network policies of the three families
Lookout reads, after the examples of their docs, in the namespaces
`netpol-shop` (web, api, db) and `netpol-ops` (prometheus): the CRDs of
Cilium (v1.20.5) and Calico (v3.33.1) come from their upstream releases, and
neither CNI runs, so kindnet enforces nothing and the objects are only read.
Calico's `projectcalico.org/v3` needs its API server, which is not installed:
the Calico fixtures are `crd.projectcalico.org/v1`, of the same shape. The
unit tests read these objects as the cluster served them
(`app/src/test/resources/netpol`).

The log store keeps the lines of pods that are gone. To get one, run a pod
that writes and delete it; its events stay an hour, so it can still be
opened from the Events tab, where its page offers the lines VictoriaLogs
kept:

```bash
kubectl run gone --image=busybox:1.36 --restart=Never -- sh -c 'echo hello; echo "level=error msg=boom"; sleep 5'
sleep 15 && kubectl delete pod gone
```

A kind node that cannot pull images gets the fixtures' images from
the host: `docker pull <image>`, then
`kind load docker-image <image> --name lookout`. The log store's are
`victoriametrics/victoria-logs:v1.55.0` and `victoriametrics/vlagent:v1.55.0`.

### Velero on kind

The fixtures of the Velero pages (`app/src/test/resources/velero/`) were
written by a real Velero server, 1.19.0, on a throwaway kind cluster of
its own (never the shared `lookout` one): the CRDs from the release's
source archive (`config/crd/v1/bases`, `config/crd/v2alpha1/bases` of
`https://github.com/vmware-tanzu/velero/archive/refs/tags/v1.19.0.tar.gz`),
`velero install --provider aws --plugins
velero/velero-plugin-for-aws:v1.15.0 --use-node-agent` (the CLI through
mise, `mise exec velero@1.19.0`) against a SeaweedFS
(`chrislusf/seaweedfs:3.80`, `server -s3` with an identity for the
credentials) standing in for the bucket. Backups were made by hand, from
schedules (one of them partly failed by a pre hook that exits 1), with a
file system backup of an `emptyDir` (a local-path volume is a host path,
which the node agent does not back up), and against a read-only location
whose bucket does not exist; then two restores, one into another
namespace. `dev/velero/capture.py` writes the lists again from such a
cluster (`KUBECONFIG` set to it, `kind/name` arguments to keep some
objects of a kind only). What no server made there, a DataUpload (it
needs CSI snapshots) and a restore that does not end, is written by hand
in the tests.

`dev:fixtures` loads schemaless stand-ins of Velero's CRDs and objects in
good and bad states (`dev/fixtures/velero.yaml`), with no server: their
status is the one a server would write.

### Kopiur on kind

The fixtures of the Kopiur pages (`app/src/test/resources/kopiur/`) were
written by a real Kopiur, 0.11.4, on a throwaway kind cluster of its own
(never the shared `lookout` one): the published chart (`helm install
kopiur oci://ghcr.io/home-operations/charts/kopiur --version 0.11.4
--namespace kopiur-system --create-namespace --set installScope=cluster`)
against a SeaweedFS (`chrislusf/seaweedfs:3.80`, `server -s3` with an
identity for the credentials, buckets made with `weed shell`) standing in
for the bucket. In `media`: a Repository on S3 (plain HTTP,
`tls.disableTls`) with its Maintenance, one whose endpoint does not
resolve, a policy of a claim with a schedule every 20 min and a snapshot
by hand, a policy whose claim does not exist, one whose `beforeSnapshot`
HTTP hook fails, a suspended weekly schedule on the failed repository, a
restore into a new claim and one of a snapshot id that is not there, a
second repository with a RepositoryReplication and a SnapshotReplication
into it. In `home`: a policy on a ClusterRepository whose credentials are
not in the namespace. Every policy copies with `copyMethod: Direct`
(kind has no CSI snapshots). `dev/kopiur/capture.py` writes the lists
again from such a cluster (`KUBECONFIG` set to it, `plural/name`
arguments to keep some objects of a kind only). A Maintenance that keeps
failing and a restore that does not end are written by hand in the
tests.

The fixtures of a repository's snapshots
(`app/src/test/resources/kopiur/shared-repository/`, written with
`capture.py --out shared-repository`) come from a second such cluster
(chart with `features.credentialProjection.enabled=true`): a
ClusterRepository allowed in `team-a`, `team-b` and `team-c` (with
`credentialProjection.allowed`), a policy into it in each namespace
(`credentialProjection.enabled`), a schedule every 10 min in `team-a`, a
snapshot by hand in the others and one of a claim that does not exist,
and a Repository of `team-c` with its own policy and snapshot. Kopiur
scans a repository's catalog at bootstrap only (then on a spec change, on
request or with `catalog.periodicRefresh`), so its
`status.storageStats.snapshotCount` stays 0 there.

`dev:fixtures` loads schemaless stand-ins of Kopiur's CRDs and objects in
good and bad states (`dev/fixtures/kopiur.yaml`), with no server: their
status is the one Kopiur would write.

### Create skeletons on kind

`SchemaSkeletonTest` builds the text the create editor opens on from
OpenAPI documents captured on kind (`app/src/test/resources/openapi/`).
`mise run dev:skeleton` fills each empty value of those skeletons and
creates them in a server-side dry run on the kind cluster of `KUBECONFIG`:
every one must be accepted. The fixtures' Gateway API CRDs have no schema,
so run it on a throwaway kind cluster with the real ones
(`GATEWAY_API_CRDS=<dir of the standard CRDs>`); the script adds
`dev/skeleton/crd.yaml` (a CRD with `oneOf`) and a namespace, and deletes
both after. `dev/skeleton/capture.py` writes the fixtures again from such a
cluster.

### OIDC sign-in against a local Dex

A kind cluster whose API server trusts a local [Dex](https://dexidp.io)
covers the sign-in of kubelogin kubeconfigs. Dex has to answer under one
issuer URL for the API server, the app and the emulator's browser, so it runs
in the network namespace of the kind node as `https://localhost:15629`,
published on the host and forwarded into the emulator. Everything below
lives in a scratch directory `$D`; none of it belongs in the repository.

```bash
# A CA and a certificate for localhost.
openssl req -x509 -newkey rsa:2048 -nodes -days 30 -subj "/CN=lookout-oidc test CA" -keyout $D/ca.key -out $D/ca.crt
openssl req -newkey rsa:2048 -nodes -subj "/CN=localhost" -keyout $D/tls.key -out $D/tls.csr
printf "subjectAltName=DNS:localhost,IP:127.0.0.1\n" > $D/ext.cnf
openssl x509 -req -in $D/tls.csr -CA $D/ca.crt -CAkey $D/ca.key -CAcreateserial -days 30 -extfile $D/ext.cnf -out $D/tls.crt
chmod 644 $D/*
```

`$D/kind.yaml`:

```yaml
kind: Cluster
apiVersion: kind.x-k8s.io/v1alpha4
name: lookout-oidc
networking:
  apiServerAddress: 127.0.0.1
  apiServerPort: 6628
nodes:
- role: control-plane
  extraMounts:
  - hostPath: <$D>/ca.crt
    containerPath: /etc/dex-ca/ca.crt
    readOnly: true
  extraPortMappings:
  - containerPort: 15629
    hostPort: 15629
    listenAddress: 127.0.0.1
  kubeadmConfigPatches:
  - |
    kind: ClusterConfiguration
    apiServer:
      extraArgs:
        oidc-issuer-url: https://localhost:15629
        oidc-client-id: lookout-public
        oidc-username-claim: email
        oidc-ca-file: /etc/dex-ca/ca.crt
      extraVolumes:
      - name: dex-ca
        hostPath: /etc/dex-ca
        mountPath: /etc/dex-ca
        readOnly: true
```

`$D/config.yaml`, with a public client (the device grant and any
`http://localhost` redirect are allowed to it) and a confidential one, whose
tokens the API server takes through Dex's cross-client trust. The memory
storage forgets every refresh token when Dex restarts, and the 3 min ID
tokens make the renewal show within a test:

```yaml
issuer: https://localhost:15629
storage:
  type: memory
web:
  https: 0.0.0.0:15629
  tlsCert: /etc/dex/tls.crt
  tlsKey: /etc/dex/tls.key
oauth2:
  skipApprovalScreen: true
expiry:
  idTokens: 3m
  deviceRequests: 5m
enablePasswordDB: true
staticPasswords:
- email: ada@example.com
  hash: "<bcrypt hash of a test password>"
  username: ada
  userID: 08a8684b-db88-4b73-90a9-3cd1661f5466
staticClients:
- id: lookout-public
  name: Lookout public client
  public: true
  trustedPeers: [lookout-confidential]
- id: lookout-confidential
  name: Lookout confidential client
  secret: <random>
  redirectURIs:
  - http://localhost:8000
  - http://localhost:18000
  - /device/callback
```

```bash
kind create cluster --config $D/kind.yaml --kubeconfig $D/admin.kubeconfig
docker run -d --name lookout-oidc-dex --network container:lookout-oidc-control-plane \
  --user "$(id -u)" -v $D:/etc/dex:ro ghcr.io/dexidp/dex:v2.44.0 dex serve /etc/dex/config.yaml
kubectl --kubeconfig $D/admin.kubeconfig create clusterrolebinding ada-view --clusterrole=view --user=ada@example.com
adb reverse tcp:6628 tcp:6628 && adb reverse tcp:15629 tcp:15629
```

`view` holds no cluster-scoped kind: Now and Machines also want `get`,
`list` and `watch` on `nodes`. Dex runs from the host's Docker, so the kind
node pulls nothing. The kubeconfig to import has the server and
`certificate-authority-data` of `$D/admin.kubeconfig` and this user (the
device grant; `base64 -w0 $D/ca.crt` gives the CA):

```yaml
users:
- name: ada
  user:
    exec:
      apiVersion: client.authentication.k8s.io/v1
      command: kubectl
      args:
      - oidc-login
      - get-token
      - --oidc-issuer-url=https://localhost:15629
      - --certificate-authority-data=<base64 of ca.crt>
      - --oidc-client-id=lookout-public
      - --oidc-extra-scope=email
      - --oidc-extra-scope=offline_access
```

For the authorization code flow, use the confidential client:
`--oidc-client-id=lookout-confidential`, `--oidc-client-secret=<secret>`,
`--oidc-extra-scope=audience:server:client_id:lookout-public` (the audience
the API server wants) and `--grant-type=authcode`.

The emulator's Chrome does not know the test CA and opens on its first-run
screens. For a test emulator only, its command line skips both:

```bash
adb shell "echo 'chrome --disable-fre --no-first-run --ignore-certificate-errors' > /data/local/tmp/chrome-command-line"
adb shell am set-debug-app --persistent com.android.chrome
```

What to try: sign in both ways, wait past the 3 min of an ID token (the
cluster's page shows the next expiry move on), `docker restart
lookout-oidc-dex` (the refresh token is gone: Now offers "Sign in again"),
Sign out. A restarted Dex also signs with new keys, which the API server
does not read again by itself: `docker exec lookout-oidc-control-plane pkill
kube-apiserver` restarts it, or every new token gets "Unauthorized". Remove
it all with `docker rm -f lookout-oidc-dex` and
`kind delete cluster --name lookout-oidc`.

## Tasks

```bash
mise run emulator      # start medium_phone
mise run run           # build, install and launch
mise run test          # JVM unit tests
mise run test:device   # Compose UI tests on the running emulator
mise run bench:scale   # time the derivations over a made-up 3000-pod cluster (see below)
mise run shot          # screenshot to build/shot.png
mise run dev:qr        # the current context as QR codes in the terminal, -o build/qr for SVG files (see reaching-a-cluster.md, "QR codes")
mise run shots         # screenshots of the demo held in the app to build/shots (see above)
mise run screenshots   # the same, then docs/screenshots and the README images
mise run release       # release APK, signed when LOOKOUT_KEYSTORE is set (not used by CI)
```

A release APK built here is about 10 MB larger than CI's: the terminal
library ships its debug symbols, and the build strips them only where
`ANDROID_NDK_HOME` names an NDK, as on GitHub's runners. The build needs none
otherwise. CI fails above 23.75 MB, and tells the size against the last edge
build in the summary of its run.

## Measuring performance

Measure the release build, never the debug one, and compile its baseline
profile first: before Android 15, a build installed with adb runs interpreted
until Android gets to it.

```bash
./gradlew assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
adb shell am start -W -n casa.nerds.lookout/.MainActivity
adb shell am broadcast -a androidx.profileinstaller.action.INSTALL_PROFILE \
  casa.nerds.lookout/androidx.profileinstaller.ProfileInstallReceiver
adb shell cmd package compile -m speed-profile -f casa.nerds.lookout
```

**Cold start.** `adb shell am force-stop casa.nerds.lookout`, then
`adb shell am start -W -n casa.nerds.lookout/.MainActivity`: `TotalTime` is
the time to the first frame, which Now draws from its snapshot.

**Frames.** Reset the counters, make the gesture with `adb shell input`
(`tap`, `swipe`, `text`), then read them:

```bash
adb shell dumpsys gfxinfo casa.nerds.lookout reset
adb shell 'for i in 1 2 3 4; do input swipe 540 1800 540 600 250; sleep 0.7; done'
adb shell dumpsys gfxinfo casa.nerds.lookout framestats | dev/perf/frames.py
```

`frames.py` prints the system's frame time percentiles and janky share, the
main thread's part of each frame, and the frames as bursts in time. After a
single tap, the bursts tell when the screen changed: with animations off
(`adb shell settings put global animator_duration_scale 0`, and the same for
`window_animation_scale` and `transition_animation_scale`), the first burst
is the tap and each later one a change on screen, so their start is how long
a page took to show. A screen at rest draws nothing: frames counted over 5 s
without a touch are a bug, except the cursor of a focused field.

**Main thread.** The `profile` build type is the release build with readable
names and `profileable` in its manifest, so simpleperf may sample it; it is
never shipped. Install it the same way
(`./gradlew assembleProfile`, `app/build/outputs/apk/profile/app-profile.apk`),
then sample while using the app:

```bash
dev/perf/main-thread.sh 10   # 10 s; CPU by thread, then the main thread's, callees included
```

One sample is 1 ms of CPU. Anything of the app on the main thread that is
not composition, layout or drawing (JSON, regex, sorting, list building)
belongs on `Dispatchers.Default`.

**A slow link.** A local cluster answers in a millisecond, which hides every
round trip. `dev/perf/slowlink.py 36941 <API port> 250` relays the API server
with 250 ms each way; `adb reverse tcp:<API port> tcp:36941` puts the
emulator behind it. Requests made one after the other then show as one
round trip each in the bursts.

**A busy log.** `dev/perf/chatty.sh 60` (with `KUBECONFIG` set to the kind
cluster) makes a busybox pod of the `shell` fixtures write 50 JSON lines a
second for a minute, to follow in the app.

**A return to the app.** `dev/perf/return.sh <name> <seconds away>` (add
`recents` to come back through the Recents card) records the screen while
the task comes back and names every frame at 60 fps: the launcher, the
app's content, a flat page (the cover the system shows until the app has
drawn, or the empty lock screen) or something else (a frame of an
animation). With the app lock on, set a screen lock on the emulator
(`adb shell locksettings set-pin <pin>`), turn the lock on in Settings, and
check both sides of the chosen time: a return within it reaches content
with no frame of another color than the app's background, a return after
it shows no frame of content at all. The sheet of frames in
`build/return/` is there to look at.

On the emulator, only main thread numbers mean something. It draws without
a GPU: every frame waits for the host in the render thread (about 85% of
that thread's samples sit in the read of the emulator's GL pipe), so frame
times and the janky share are several times a phone's and move with the
host's load. Compare them between two builds on the same emulator, in
alternating runs, and trust the main thread's part and the simpleperf
samples. R8 merges classes, so a sampled lambda can carry the name of
another screen's file; the callers around it tell which screen it is.

### The profile compiled at the install

An update throws away what Android compiled of the app. The APK carries the
profile of its hot code (`assets/art-profile/baseline.prof`), by which
Android 15 and later compiles it during the install; without it, the app runs
interpreted until the phone charges for a night. The profile is made from the
rules the libraries ship and from `app/src/main/baselineProfiles/app.txt`:
all of the app's own code, and what reads JSON, the network and coroutines.

Release build, Android 16 emulator on a GitHub runner of 4 cores, 12 cold
starts of the demo each, two installs (2026-12-25):

| Profile in the APK | CPU of the first 5 s | First frame | Install |
|---|---|---|---|
| None read at the install | 2490 and 2425 ms | 1174 and 792 ms | 4.1 and 1.8 s |
| The libraries' rules | 1965 and 2025 ms | 808 and 768 ms | 3.0 and 2.3 s |
| With `app.txt` | 1640 and 1690 ms | 783 and 762 ms | 5.2 and 5.2 s |

`adb shell dumpsys package dexopt` says how the app was compiled: read
`speed-profile` with the reason `install`, not `verify`.

### Numbers of 2026-12-22: lists read as they arrive

One run on the development laptop, JVM 17, median of 15. A list is
decoded from the body as it comes (`KubeClient.decode`, `PodTable.read`),
where reading it as text first holds it as bytes, then as text. The time
is the same.

| Derivation | Held as text | As it arrives |
| --- | --- | --- |
| Pods: Table JSON of 3000 rows (8049 KiB) | 29.9 ms, 44993 KiB | 29.5 ms, 36999 KiB |
| Argo CD: 300 apps of 40 resources (6366 KiB) | 25.6 ms, 38342 KiB | 25.3 ms, 32020 KiB |

The bytes of the body, as long as the list, come on top of the first
column only. What a list costs on the network is what `ListPoll` answers:
an app with 40 resources is about 21 kB of JSON at each read. The sizes of
real clusters of hundreds of apps are not measured.

### Numbers of 2026-12-10: opening a log

A Talos log was one followed stream that starts with a replay (the kernel's
whole buffer, a service's last 500 lines), drawn as it came, a batch every
150 ms, the followed log moving with each batch. It now reads its recent
lines in one call that ends, beside a stream of its new lines, and draws
the read in one batch (`LiveTail`, `Seam`, `LogOpening`).

Where the time of a kernel log went, a `profile` build with timing logs,
its baseline profile compiled, emulator `medium_phone`, a Docker Talos
cluster of one control plane and one worker, 2,035 kernel messages:

| Step | Stream (before) | Read (now) |
| --- | --- | --- |
| Answer, and the bytes | first message at 4 to 62 ms | 216 KB in at 67 to 82 ms |
| gRPC frames read | 10 ms in all (2,029 frames, one a message) | one body |
| Decode and split into lines | 5 to 12 ms | 8 to 60 ms, in one pass |
| Parse (`LogLine.parseDmesg`) | 67 to 103 ms | 75 to 122 ms |
| Main thread, per line | 19 to 35 ms in all | none |
| Waiting on the hand-offs between threads | 321 to 717 ms (the reader blocked) | none |
| All lines handled | 350 to 810 ms after the first frame | 172 to 278 ms after the call |

Each line crossed three coroutine hand-offs (the frame channel, the parser
on `Dispatchers.Default`, the main thread): their cost, not the bytes or the
parsing, set the pace, 2,500 to 5,800 lines a second; in a debug build, about
1,500 (parse 539 ms, main thread 521 ms). `talosctl` on the host gets the
same buffer in 15 ms. A service's log comes in a few messages (117 for 500
kubelet lines) and was handled in 39 ms already.

On screen, the CI APK of `main` (edge) and of the change, same emulator and
cluster, the lines area of a screen recording: when the first lines replace
the skeleton, and how many times the lines are drawn anew in the 3 s after
(1 s for a pod, whose live lines come every 0.2 s). Two runs of `main`,
three of the change:

| Log | `main` | Change |
| --- | --- | --- |
| Kernel, 2,035 lines | 4 to 5 draws: first at 0.34 to 0.41 s, last at 0.82 to 1.01 s | 1 draw at 0.19 to 0.29 s (0.82 s the first time after the install) |
| kubelet, 500 lines | 2 draws: 0.24 to 0.35 s, then 0.42 to 0.51 s | 1 draw at 0.22 to 0.25 s |
| etcd, 86 lines | 1 draw at 0.19 to 0.28 s | 1 draw at 0.11 to 0.20 s, once before a skeleton showed |
| Pod, 500 lines | 1 draw at 0.30 to 0.38 s | 1 draw at 0.29 to 0.53 s |
| Deployment of 3 pods, 1,500 lines | 1 draw at 0.35 to 0.45 s | 1 draw at 0.29 to 0.39 s |

The two calls are asked for at once. A service's stream starts with its last
100 lines, which the read ends with too, so whichever the machine serves
first no line written between them is lost or shown twice. The kernel's
stream can only start at its end, and gRPC sends no headers before a first
message, so a kernel line written between the read and the stream's start
can be missed.

### Numbers of 2026-12-07: a return with the app lock on

Emulator `medium_phone` (Android 16, no GPU) on a loaded host, screen lock
set, app lock on with 1 min, Now on the kind cluster with the fixtures.

| Measure | Value |
| --- | --- |
| Main thread CPU per return (simpleperf, 8 returns) | 18 ms, 7 ms of it in the frame |
| Render thread CPU per return, the emulator's GL pipe | 229 ms |
| `am start -W` `TotalTime` of a return, median of 10 | 310 to 640 ms with the host's load |
| Frames of content before the lock, return after 75 s, and with Always | 0 of 600, `am start` and Recents |
| Cover of the system on return and in Recents, dark | `#0E1012`, the app's background |
| Same, light | `#F6F7F9`, the app's background |

The app has nothing to cut on a return: its main thread works 18 ms, the
rest is the system bringing the window back and the first draw. With no
picture kept, what shows meanwhile is the system's cover, which fades into
the first frame; in the color of the task description it is the page the
screen then appears on. A build that kept the picture and asked the system
to drop it 5 s after leaving (`setRecentsScreenshotEnabled(false)` and
`FLAG_SECURE` on the stopped activity) still showed the last screen in
Recents and on return: the picture is taken once, when the app leaves.

### Numbers of 2026-12-05

Emulator `medium_phone` (Android 16, no GPU) on a loaded host, kind cluster
with the fixtures (22 pods, 78 indexed objects). Before is `62a6cd0`, after
is the three fixes that followed it.

| Measure | Before | After |
| --- | --- | --- |
| Search: `kube-apiserver` typed 10 times, field holds it | 2 of 10 | 10 of 10 |
| Following a JSON log at 50 lines/s, main thread CPU per 10 s | 907 to 926 ms | 424 to 447 ms |
| Same, garbage collector CPU per 10 s | 842 to 882 ms | 95 to 108 ms |
| Same, frames drawn in 10 s | 94 to 102 | 111 to 170 |
| Pod page shown, 500 ms round trip, animations off | 1050 to 1150 ms | 530 to 620 ms |
| Deployment page shown, same link | 2080 to 2150 ms | 1050 to 1250 ms |
| Log shown from a Pod page, same link | 1080 to 1170 ms | 1100 to 1180 ms |
| Cold start to first frame, 15 alternating starts each | 538 ms median | 547 ms median |

The typed keys were lost because the field took back the text the results
were worked out for. The log pane read all 2000 lines apart again at each
batch, in composition. The pages asked for their lists one after the other:
a Pod page took two round trips and takes one, a Deployment page four and
two.

What the same pass found fine and left alone, in main thread CPU on the
profile build: 37 ms for a tab switch, 39 ms for a Pod page tab, 57 ms to
open a Pod page, 8 ms a key in Search, 26 ms for a swipe of Now, 64 ms for a
fling through a log. Every screen draws no frame at rest. A cold start
measured 175 to 260 ms on a quiet host. All of it on a small cluster: what
grows with the number of pods is timed by the scale benchmark below.

### At the size of a real cluster

The test cluster has 22 pods. What the app works out from its lists
(the search index and a query, Now's items, the pods of each machine, the
event fold, the pod Table, a log) is timed on the JVM over a made-up
cluster: 3000 pods on 60 nodes in 80 namespaces, 400 Deployments, 15 000
events, 300 CRD kinds, 2000 objects of one of them and a log of 10 000
lines.

```bash
mise run bench:scale   # about a minute; prints the table, kept in app/build/reports/scale-benchmark.md
```

`ScaleCluster` (`app/src/test/kotlin/casa/nerds/lookout/scale/`) builds the
cluster as the API server would send it, the pod list as the JSON text of a
Table with the metadata and managed fields a real answer carries.
`ScaleBenchmark.largeCluster` runs each derivation until the JIT has
compiled it, then 15 times, and prints the median, the worst run and the
memory a run allocates. It only runs with `-Pscale`; `mise run test` skips
it and runs every derivation once over a 60-pod cluster instead, so the
benchmark cannot go stale. A new derivation that grows with the cluster
gets a case there.

How a log's lines are split is timed apart, over a made-up Talos kernel log
of 2,035 lines (`KernelCorpus`) and the same messages as a pod's log:

```bash
./gradlew testDebugUnitTest -Pscale --tests '*LogParseBenchmark'   # table in app/build/reports/log-parse-benchmark.md
```

Its numbers of 2026-12-10, JVM 17, median of 60 runs, one run each on the
same laptop: the error words (`ErrorWords`) took 6.4 ms of the 8.8 ms a
kernel log took to split; a pass over the characters that lets through only
the lines the regex could match brings them to 0.95 ms, the kernel log to
4.1 ms and a pod's log from 6.7 to 2.6 ms. The same lines are errors
(`ErrorWordsTest` checks the pass against the regex alone on 20,000 made-up
lines). On the device the parse measured 75 to 122 ms ("Numbers of
2026-12-10: opening a log"); not measured again there.

The budgets are JVM times: 16 ms for what a keystroke costs, 100 ms for
what a refresh costs, 2 ms for what runs in composition. A phone is slower:
count 10 times the JVM time for a mid-range one (an assumption, not
measured), and more where a run allocates a lot, since its garbage
collector is slower too. A log holds 2000 lines in the app, a fifth of the
benchmark's.

### Numbers of 2026-12-08: Machines of a large cluster

The Machines tab groups a cluster of more than 12 machines by pool.
`bench:scale` has three new rows over 500 made-up nodes (`DemoFleet`), one
run on a loaded laptop (load average near 35): "Machines: 500 nodes as
machines with their pools, by label", 11.7 ms (budget 100, 2548 KiB),
"Machines: 500 nodes given their pools by name", 11.0 ms (budget 100, 508
KiB), both at each new node list and off the main thread, and "Machines:
500 machines grouped by pool and folded, per change of the list", 1.06 ms
(budget 2, 19 KiB; worst run 3.5 ms), on the main thread when the list
changes, not at each frame.

Every build takes the `demo_machines` extra
(`adb shell am start -n casa.nerds.lookout/.MainActivity --ei demo_machines 494`,
2000 at most), so the release and the profile builds can be started on a
large demo to measure the tab on the emulator. The frames read that day say nothing:
with the host at a load of 35 the emulator drew every frame late in every
variant, the cards of before included (frame time p50 150 to 450 ms; the
tab settled 1.3 to 2.0 s after the tap as rows and as a grid, 0.9 to 3.7 s
as cards, with 200 and with 500 machines alike). To do again on a quiet
host.

### Numbers of 2026-12-08: Services and a CronJob's runs

The page of a pod or a workload read every Service of its namespace, whole,
at each 30 s re-read, to link those whose selector picks its pods. It now
takes them from one read per namespace shared by every page
(`ClusterData.serviceSelectors`): the Services' Table lines without the
objects, name and Selector column, read again every 5 min or at a pull.
The page of a CronJob read every Job of its namespace, whole; it now reads
its own runs by name, the names found by owner in a metadata list of the
namespace's Jobs (or Now's shared list of every Job's owner when recent),
listed again only once a schedule may have added a run
(`CronJobRuns.holdsEveryRun`).

Bytes on the wire, kind cluster, a namespace with 23 Services, 21
Deployments, 6 CronJobs every minute (25 Jobs), `curl` with a client user
agent (compact JSON) `| wc -c`:

| Read | Before | After |
| --- | --- | --- |
| Services, at each 30 s re-read of a pod or workload page | 35 516 | 7 128, every 5 min, for every page of the namespace |
| Services of `kube-system` (1 Service) | 1 675 | 4 568, every 5 min |
| Jobs of CronJob `cron0` (3 runs kept), at each 30 s re-read | 79 798 | 3 × 3 432, plus 48 312 for the owners once a schedule may have added a run |

A Table answer carries about 4.5 KB of column descriptions, so a namespace
of 3 Services or fewer answers more bytes than the objects; it is read 10
times less often, once for all the pages of the namespace.

### Numbers of 2026-12-08: merged logs and a workload's reads

A workload's log listed every pod of its namespace, then read and followed
all of its own, each followed pod holding one thread of `Dispatchers.IO`
(64 threads, which every read also needs). It now lists the pods by the
workload's label selector, reads and follows at most 20 of them (failing
first, then newest), and streams (followed logs, watches) run on a view of
`Dispatchers.IO` beyond its 64 threads. An object page of a Deployment,
StatefulSet or DaemonSet asks for its ReplicaSets or revisions and its pods
by the same selector, along with the object from its second read on.

`bench:scale` has a new row, "Logs: 20 of 500 pods of a workload picked to
follow, and their containers", 0.11 ms (budget 100, 155 KiB) on a loaded
laptop (load average near 30).

Bytes on the wire, kind cluster, a namespace with a Deployment `web` of 25
pods, a pod in Init:Error and 30 other Deployments (61 ReplicaSets in all),
`kubectl get --raw | wc -c`:

| Read | Whole namespace | By selector |
| --- | --- | --- |
| ReplicaSets of `web`, at each 30 s re-read of its page | 145 719 | 2 769 |
| Pods of `web`, for its log and its page | 142 954 | 134 736 |
| Pods of CoreDNS in `kube-system` | 68 880 | 18 080 |

`KubeClientTest.followedLogsLeaveReadsTheirThreads` holds 72 followed logs
open against a local server and then reads: before the change only 64
streams ever opened, every thread of `Dispatchers.IO` taken.

### Numbers of 2026-12-07: long lists on object pages

An object page laid out every row of its lists in one item, so a workload
of 400 pods composed 400 rows before its first frame. The lists now show 5
rows, worst first, each row an item of the page's list, and "See all"
opens Search (`kind:pod of:deploy/web`), which pages its results.

Emulator `medium_phone`, release build compiled with its profile, a host
under heavy load (a load average near 60), kind with a Deployment of 400
pods that stay Pending, the page opened by its link after a cold start,
three runs each:

| Measure | Before | After |
| --- | --- | --- |
| Longest main thread frame while the page opens | 447, 1004, 890 ms | 172, 328, 261 ms |
| Median main thread frame while the page opens | 248, 309, 283 ms | 66, 116, 124 ms |
| Frames until the page is still | 1317 to 2754 ms | 650 to 1161 ms |

`bench:scale` has two new rows, run once each on the same loaded laptop:
"Search: key `kind:pod of:deploy/… ns:…`", the See all of a workload over
the index of 7625 objects (ReplicaSets now in it), 2.89 ms (budget 16, 658
KiB), and "Object page: 500 pods of a workload ordered worst first", 0.19
ms (budget 100). The index grew from 6825 to 7625 objects with the
ReplicaSets; its build stayed under 1 ms. The other rows moved with the
host's load only: their allocations are the same to 1%.

### Numbers of 2026-12-07

One run on the same laptop after the Now rules added on 2026-12-06 (pods
that do not start, workloads not ready, Argo errors and long syncs, Talos
fleet health): "Now: items from pods and nodes" went from 0.17 to 0.35 ms
(91 items, 327 KiB), far under its 100 ms budget. Every other row stayed
within the noise of the table below.

### Numbers of 2026-12-06

JVM 17 on the development laptop, median of three runs of the benchmark,
each run alternating the code before (`d12e0ed`) and after the three fixes
that followed it.

| Derivation | Before ms | After ms | Before KiB | After KiB |
| --- | --- | --- | --- | --- |
| Pods: Table JSON of 3000 rows read (8012 KiB) | 42.88 | 18.21 | 76113 | 25655 |
| Search: index of 6825 objects built | 0.50 | 0.61 | 1759 | 1763 |
| Search: key, nothing typed | 0.28 | 0.28 | 121 | 121 |
| Search: key `k` | 1.28 | 1.19 | 1432 | 1432 |
| Search: key `ku` | 0.91 | 0.91 | 891 | 891 |
| Search: key `kube-api` | 0.76 | 0.75 | 513 | 513 |
| Search: key `kind:pod ns:media` | 0.09 | 0.09 | 9 | 9 |
| Search: key `10.42.3.1` | 0.75 | 0.77 | 491 | 491 |
| Search: key `ns:te` | 0.09 | 0.09 | 8 | 8 |
| Search: key `kind:c` (300 CRD kinds) | 0.15 | 0.16 | 30 | 30 |
| Search: key `is:failing` | 0.32 | 0.32 | 66 | 66 |
| Search: key `certificate api` (2000 custom objects) | 0.79 | 0.76 | 465 | 465 |
| Now: pod lines as pods | 0.20 | 0.16 | 1291 | 1289 |
| Now: items from pods and nodes (86 items) | 0.24 | 0.17 | 262 | 259 |
| Now: items sorted, snoozed and grouped | 0.03 | 0.02 | 81 | 81 |
| Machines: 60 rows from nodes | 0.09 | 0.08 | 253 | 257 |
| Machines: pods counted on each machine | 1.30 | 0.09 | 101 | 133 |
| Machines: summary line and sites, per composition | 0.11 | 0.02 | 39 | 36 |
| Events: list of 15 000 read from JSON (8632 KiB) | 15.49 | 15.11 | 29603 | 30892 |
| Events: 15 000 folded, warnings only | 5.41 | 0.55 | 17464 | 876 |
| Events: all folded | 17.55 | 1.55 | 50774 | 2138 |
| Events: all, one row each | 15.87 | 2.30 | 49277 | 3575 |
| Events: all folded, the first time after a list | 19.05 | 20.11 | 51827 | 50183 |
| Events: snapshot of all written as JSON | 20.24 | 20.06 | 58907 | 58907 |
| Logs: 10 000 lines split from their timestamps | 23.40 | 23.40 | 27339 | 27339 |
| Logs: 10 000 lines read apart, first view | 12.84 | 12.22 | 32344 | 32344 |
| Logs: a batch of 50 new lines while following | 0.46 | 0.49 | 671 | 671 |
| Logs: key `error` in the filter | 7.73 | 7.67 | 3827 | 3827 |

Nothing was over its budget on the JVM before the fixes. Three derivations
were, once counted 10 times for a phone, or ran on the main thread:

- **The pod Table.** The answer was parsed into a JSON tree, managed fields
  included, which are most of it. It is now read straight into the fields a
  line needs; an answer that does not fit is read through the tree as
  before.
- **The event fold.** Each fold read the time of every event from its text,
  several times, and a busy cluster refolds every 300 ms. An event now
  reads its times once, the first time it is asked: the first fold after a
  list costs what it did, the next ones a tenth.
- **The pods of each machine.** Every machine scanned the whole pod list,
  on the main thread, and the summary line worked out each pod's state
  again in composition. The pods are sorted by machine once, off the main
  thread, and a pod line works out its state once.

The Events filters came after these numbers (same laptop, one run):
making 15 000 unfolded rows ready to narrow, with their chips, takes
4.89 ms and 13 MiB at each refresh; a keystroke in the text filter over
them takes 0.36 ms, and a namespace chip, a reason chip and a text
together 0.07 ms.

The snapshot of the events, written every 5 s while they change, cost 20 ms
and 58 MiB with all 15 000 events; it now keeps the newest 1000, enough for
a cold start that a list answer replaces soon after.

Left alone, with their cost known: a key in Search (1.2 ms over 6825
objects), splitting log lines from their
timestamps and filtering them (2.3 µs and 0.8 µs a line, for 2000 lines at
most in the app). Not measured: a phone, the garbage collector's pauses,
the network and the JSON of the other lists (nodes, the metadata of the
index), drawing the lists.

## Releases

Lookout is built as three apps, one per channel, which install next to each
other. `-Plookout.channel=` picks the app of a release build
(`app/build.gradle.kts`); a debug build is always Lookout Dev. Edge and dev
take their name and launcher tile color from `app/src/edge/res` and
`app/src/dev/res`; the icon drawing is the same.

| App | Application id | Built by | Signed with | Updates from |
| --- | --- | --- | --- | --- |
| Lookout | `casa.nerds.lookout` | a tag `vX.Y.Z` (`lookout.channel` release, the default) | the release key | the stable releases (`version.json`) |
| Lookout Edge | `casa.nerds.lookout.edge` | each push to `main` (`lookout.channel=edge`) | the release key | the `edge` release (`lookout-edge.json`) |
| Lookout Dev | `casa.nerds.lookout.dev` | pull requests in CI (`lookout.channel=dev`), every debug build | `dev/debug.keystore` | never |

Each manifest names the application id of its APK (`id`), and an app takes
no APK of another. The OpenID Connect return (`<application id>:/oidc`), the
FileProvider and the widget follow the application id, so two apps never
take each other's sign-ins or files; `lookout://` links are shared, and
Android asks which app opens one.

`.github/workflows/device.yml` runs the instrumented tests on an emulator
(Android 14, no window) for a pull request that touches the app or its build:
what stands over what when the app locks, the clipboard, the lists of the app
over the demo cluster. A failure names the tests that failed and keeps the
report and the emulator's log. It runs on `main` once a day too, which fills the
Gradle cache its other runs start from.

`.github/workflows/ci.yml` checks every pull request against `main` the
same way, unit tests of the release build beside `assembleRelease -Plookout.channel=dev`, and keeps
the APK for 7 days as the run's artifact `lookout-pr-<number>`, signed with
`dev/debug.keystore` like local builds. That APK takes the demo's intent extras and the test
source of updates (see "Taking screenshots" and "Testing updates on an
emulator"), so no check needs a debug build. A second job starts that APK on an emulator
and goes through the demo (`dev/walk.py <apk>`): it is the build that ships, after R8. It leaves
a picture of each page it opens in the run's artifact `walk-<number>-<attempt>`, for 7 days: add
the page a change is about to the walk to see it. The log of the job has the words of each page, and
"said 2 times" for those that more than one text of a screen says. The
demo makes no TLS connection, so a change of Bouncy Castle's version or of
`app/proguard-rules.pro` still asks for a walk by hand on a cluster whose Talos
keys are Ed25519, RSA and ECDSA. To try a pull request on an
emulator without building it:

```sh
gh run download "$(gh pr view <number> --json headRefName -q .headRefName | xargs -I{} gh run list -b {} -w CI -L 1 --json databaseId -q '.[0].databaseId')" -n lookout-pr-<number> -D /tmp/pr-apk
adb -s <serial> install -r /tmp/pr-apk/*.apk
```

A pull request's APK installs next to Lookout and Lookout Edge, as Lookout
Dev (amber launcher tile), with data of its own: add a cluster or open the
demo in it.

`.github/workflows/release.yml` runs the unit tests, builds the APK and
publishes it on one of two channels. The build and the publish are two jobs:
the one that runs Gradle has a read-only token and no secret, and the one that
has the release key and may write to the repository runs no Gradle. The build
is itself one job for the unit tests and one for each APK, side by side. A push
cancels the build of the push before it, never a publish, and a publish that
fails is tried again. Actions are named by commit; Renovate updates them.

- **edge**: each push to `main` replaces the `edge` release with a build of
  Lookout Edge. versionName `edge-<code>-<sha>`; `lookout-edge.apk` is always
  the newest build, `lookout-edge.json` its manifest.
- **stable**: a tag `vX.Y.Z` creates the release of that tag, a build of
  Lookout. versionName `X.Y.Z`, manifest `version.json`. The tag must be on
  `main`, or nothing is built. Its notes list the pull requests since the
  stable release before; the first one has none to list, so write them by hand
  once it is out, and add its download to Install in the README.

The versionCode is 100 plus the workflow's run number, one counter for both
channels. Each release also carries `SHA256SUMS`; a manifest holds
versionCode, versionName, channel, apk, sha256, size, signer, id and changes:
the titles of the last 100 pull requests merged, the newest first, each with
its merge commit (`dev/changes.sh`). The title of a pull request is therefore
read by who updates the app. The notes of the edge release list those since
the edge it replaces.

Edge ran under the id of Lookout until it became Lookout Edge. Those builds
read the `edge` release's `version.json`, so the edge release also carries the
same build as Lookout (`lookout-edge-<code>-<sha>-moved.apk`) under that
name. They update to it, and it follows no channel any more: once, a toast
says that edge now installs as Lookout Edge, with its download, and Settings,
Updates keeps saying it. Clusters do not move from one app to another: their
credentials are sealed by the Android Keystore of the app that stored them.

### Updates in the app

Lookout updates itself only when it was sideloaded: installed with adb, from
an APK file through the system package installer, or by an earlier
self-update. When anything else installed it, that is an app store and the
store owns the updates: the Settings card, the toast, the dot on the gear,
the daily job and the install are all absent.

A build belongs to the channel its versionName shows (`edge-...` or `X.Y.Z`)
and only follows that one; a local build (`dev`) follows none, but edge
when a test source is set (below). Edge reads
`lookout-edge.json` of the `edge` release; stable asks the GitHub API for the
highest `vX.Y.Z` tag, across majors, and reads that release's `version.json`.
A release is an update when its versionCode is higher than the installed one.
Each push to `main` deletes the `edge` release and creates it again; a check
that finds no manifest (a 404, nothing else) in between tries again 5,
15 and 30 seconds later, then fails until the next check.

The changes of an edge manifest say what an update brings (`WhatsNew`): those
merged after the commit in the versionName of the installed build, by the type
of their title (`feat`, `fix`, `perf`; the other types are not told). The list
is kept, with the versionName of the build that ran before, so the new build
tells what it changed, however it was installed. A stable release, whose
versionName has no commit, tells none.

With automatic updates on, Lookout checks each time it comes to the front, at
most every 10 minutes, and once a day in the background (unmetered network, battery
not low). A newer APK is downloaded on an unmetered network and kept only if
its size and SHA-256 match the manifest. Nothing installs while Lookout is
not on screen: a download that ends in the background posts a notification
naming the release, with Install, and the release waits. The install starts
on the first open of Lookout after its process started, once per release,
unless its toast was dismissed (`InstallOnOpen`): coming back from Home,
Recents or Android's prompt does not start it again, a new process does.
Install on the notification brings Lookout to the front and starts it every
time. Android asks to confirm each install. A toast
above the tab bar says the release is ready, with Update and a cross; Update turns
into the download's progress, then a spinner until Android's prompt, and
comes back with the reason when either fails. The installer opens only
while Lookout is on screen: when it left during the download, the release
waits, and the toast, the Settings card and a notification offer the install
on return. A horizontal swipe past
its threshold, either way and in every state, dismisses it like the cross;
a shorter drag springs back. Once dismissed,
that release keeps only a dot on the Settings gear of Now, while it is
found, downloads (or failed to), is downloaded or installs, and the Settings
card installs it. The first install also asks to allow Lookout to install
apps.
Notifications need the permission asked when the switch is turned on; the
toast and the dot do not depend on it.

When the phone refuses installs from Lookout, the toast says so in one line
and the Updates card of Settings tells why and the way out
(`InstallBlock`, `BlockedInstall`). Before a session, a user restriction
(`no_install_apps`, `no_install_unknown_sources`,
`no_install_unknown_sources_globally`, which Android's package installer
checks) stops the install at once: it also turns that switch gray and makes
`canRequestPackageInstalls()` false (seen on API 37), so Lookout does not
send the person to a switch they cannot turn. The "Install unknown apps" switch
still off when the person comes back from it is told with Allow installs.
After a session, `STATUS_FAILURE_BLOCKED` is told as a refusal, and an abort
is read with the restriction and the switch again; an abort with neither is
the person's cancel and stays silent, except on a Samsung phone, where
it is told in Settings only, as it may still be a cancel. Samsung's
Auto Blocker (One UI 6 and later, on by default from One UI 6.1.1) lets only
Google Play and the Galaxy Store install apps and has no public API or
intent, so on a Samsung phone every refusal, an abort and a plain failure
name Settings > Security and privacy > Auto Blocker, and Security settings
opens the page that holds it. Every such notice also names the release page
and says that updaters such as Obtainium meet the same rule. Checked on an
emulator with the restriction set and with the switch denied; Auto Blocker
itself was not reproduced.

Android ends Lookout's process to replace it, once the person confirmed the
install and Play Protect, when present, had its say, and Lookout's screen
goes. From Android 17 (API 37) Android opens it again by itself: when the
process it stops for an update holds the root activity of a task, the
window manager (`stopAndKillProcessForUpdate` in `WindowProcessController`,
`PackageUpdateController` in the shell, flag
`enable_app_restart_after_update`) shows a placeholder in that task and,
once the update is in, starts the task's base intent again in the new
build. Checked on API 37 emulators, with and without Play Protect, for
install on open, Update on the toast, Install on the notification and with
the app lock on: Lookout came back each time, about a second after the
install. It did so before #75 too, when installs started from Lookout
needed no confirmation.

Up to Android 16 the person is left on what was under Lookout, the home
screen most often, with or without a confirmation (checked on API 34, 35 and
36 with builds from before #69, before #75 and after it). Lookout cannot open
itself again there. The new build's process starts for
`MY_PACKAGE_REPLACED` (`UpdatedReceiver`), without a window, and Android
blocks activity starts from the background on every version Lookout runs
on (checked on API 34, 35 and 36, each logging `Background activity launch
blocked` and `BAL_BLOCK`):

- `startActivity` from the receiver: the new process never had an activity,
  so the grace period after one (`BackgroundLaunchProcessController`) does
  not apply, and installing the package grants no exemption;
- a `PendingIntent` sent from the receiver with
  `setPendingIntentBackgroundActivityStartMode`, or created with
  `setPendingIntentCreatorBackgroundActivityStartMode` (API 35): both lend
  only the privileges of an app on screen, and Lookout is not;
- an activity `PendingIntent` as the install session's status receiver:
  `PackageInstallerSession` sends it with background activity starts
  denied, so after the install it is blocked; from API 35, without the
  creator's opt-in, it does not even open Android's prompt while Lookout is
  on screen.

So the receiver posts a heads-up notification, "Lookout updated to
<version>", on a channel of its own ("Installed updates", high importance),
whose tap opens Lookout. It posts it only when Lookout itself installed the
new build (`UpdateSettings.selfInstalled`, the installer of record): not
after adb, a file manager or a store. It waits 3 seconds first
(`Updater.UPDATED_WAIT_MS`) and posts nothing when a screen of Lookout is
up by then: Android 17 opens Lookout about a second after the replacement,
sometimes before the receiver runs and sometimes after, and a notification
posted and cancelled within a second could stay over the reopened app.
Opening Lookout removes it.
Either way the new build opens on the view the person left
(`navigation/LastView.kt`, see [Updates](features/settings.md#updates)).
An install of the same APK over itself counts as an update for that, so
a pull request's APK installed twice with `adb install -r` checks it.
Without the notification permission nothing shows; the launcher icon is
then the way back.

The SHA-256 guards against a broken download, not against a forged release:
the manifest and the APK come from the same place. What an update can be is
bounded by HTTPS to GitHub, write access to this repository, and Android
refusing an APK signed with another key (see below for what that key proves).

#### Testing updates on an emulator

A local or pull request build follows no channel, so it never shows the
update toast by itself. To check the toast through the real check, download
and install, serve an APK as a newer edge release from the PC, here the
pull request's APK from CI (see above), installed as Lookout Dev:

```bash
ANDROID_SERIAL=emulator-5554 dev/update/serve.py /tmp/pr-apk/app-release.apk --rate 300   # until Ctrl-C
adb -s emulator-5554 shell am force-stop casa.nerds.lookout.dev   # in another terminal, then open Lookout Dev
```

`dev/update/serve.py` serves `edge/lookout-edge.json` (versionCode 999999,
the APK's size, SHA-256 and application id) and `edge/lookout-edge.apk` on
port 8765, reaches it from the emulator with `adb reverse`, and writes
`http://127.0.0.1:8765` to the test source of the app the APK is,
`/sdcard/Android/data/<application id>/files/update-source`. Lookout
reads that file when it starts (`UpdateTestSource`): a build without a
channel then follows edge, and checks, downloads and installs from that URL
in place of GitHub. Check for updates in Settings, Updates, or turn them on:
the toast offers the release. `--rate` (KiB a second) slows the download to
show its progress, `--cut 0.5` breaks it halfway for a failed download, and
Update once it is downloaded hands it to Android's installer. Ctrl-C removes
the file and the reverse; restart the app after.

Android accepts the same APK again over itself, so serving the installed
build checks the whole round: confirm the install, and the "Lookout updated"
notification heads up over the home screen a few seconds later (`adb shell
dumpsys notification | grep casa.nerds.lookout` lists it). An install with
adb afterwards says nothing: adb is then the installer of record. On a Play
image, Play Protect may ask to scan an APK it has not seen: "More details",
then "Install without scanning", goes on without sending it, and asks for
the screen lock when one is set.

Only adb writes that file: it is in the app's own external files dir, which
no other app can write. Plain HTTP is allowed to the device's loopback only
(`res/xml/network_security_config.xml`). Whatever the source serves, Android
installs an APK only when the installed build's key signed it: a local or CI
build (`dev/debug.keystore`) takes the APK served, a published build refuses
one the release key did not sign.

### Signing

Both channels ship release builds (R8 and baseline profiles: Compose stutters
in debug builds). Gradle signs them with `dev/debug.keystore`, a debug key
kept in the repository on purpose (password `android`, like any Android debug
key), so local builds share the signature with the CI builds made before a
release key exists. A local build has versionCode 1, so it installs over a CI
build only with `LOOKOUT_VERSION_CODE` set above the installed one. That key
proves nothing about who built an APK: anyone can sign with it.

The release key replaces it without a reinstall, through key rotation (APK
Signature Scheme v3, Android 9 and later). `dev/signing-lineage.bin` is the
proof, signed by the debug key, that the release key follows it; it holds
certificates only and is committed. When the repository has the secrets
`LOOKOUT_KEYSTORE_BASE64`, `LOOKOUT_KEYSTORE_PASSWORD` and
`LOOKOUT_KEY_ALIAS`, the publish job signs the APK again with
`apksigner sign --lineage`, old signer the debug key, next signer the release
key. A device with a debug-signed Lookout installs that APK as an update and
keeps its data; from then on it refuses any APK signed only with the debug
key. The release notes and `version.json` (`signer`) give the SHA-256 of the
signing certificate; compare it with `apksigner verify --print-certs` on a
downloaded APK.

Creating the key is a one-time step for the owner of the repository:

```bash
mise run release:key
```

It takes the password from `LOOKOUT_RELEASE_PASSWORD` (read it from your
password manager) or asks for it, writes the key to
`~/.local/share/lookout-release/release.p12` (never into the repository),
writes `dev/signing-lineage.bin` and prints the certificate SHA-256. Then set
the three secrets, for example with `gh`:

```bash
base64 -w0 ~/.local/share/lookout-release/release.p12 | gh secret set LOOKOUT_KEYSTORE_BASE64
printf '%s' "$LOOKOUT_RELEASE_PASSWORD" | gh secret set LOOKOUT_KEYSTORE_PASSWORD
gh secret set LOOKOUT_KEY_ALIAS --body lookout
```

Commit the lineage file; the next
push to `main` publishes the first build signed with the release key. Back up
the key and its password: without them, no later build installs over it.

`mise run release` still signs a local build with a key of your own when
`LOOKOUT_KEYSTORE`, `LOOKOUT_KEYSTORE_PASSWORD`, `LOOKOUT_KEY_ALIAS` and
`LOOKOUT_KEY_PASSWORD` are set.
