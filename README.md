<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/assets/hero-dark.png">
    <img src="docs/assets/hero-light.png" width="100%" alt="Lookout: opens on what needs attention. A Kubernetes and Talos client for Android. Three screens: a pod that keeps crashing, Now with 10 things that need a person, and an Argo CD application out of sync.">
  </picture>
</p>

<p align="center">
  Lookout reads a kubeconfig, and a talosconfig if you have one, and shows the
  cluster from an Android device: what is failing right now, the machines, the events,
  and any object through search.
</p>

<p align="center">
  <a href="https://github.com/aslafy-z/lookout/releases/download/edge/lookout-edge.apk">
    <picture>
      <source media="(prefers-color-scheme: dark)" srcset="docs/assets/download-dark.png">
      <img src="docs/assets/download-light.png" height="48" alt="Download the edge APK">
    </picture>
  </a>
</p>

<p align="center">
  Android 11 or later. Not on an app store: see <a href="#install">Install</a>.
</p>

<p align="center">
  <a href="https://github.com/aslafy-z/lookout/releases/tag/edge"><img src="https://img.shields.io/badge/release-edge-1F52C0" alt="Edge release"></a>
  <a href="https://github.com/aslafy-z/lookout/actions/workflows/release.yml"><img src="https://github.com/aslafy-z/lookout/actions/workflows/release.yml/badge.svg" alt="Release workflow"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-Apache--2.0-5F3DC4" alt="License: Apache-2.0"></a>
</p>

> [!WARNING]
> Lookout is highly experimental and largely vibe-coded: written mostly by an
> AI agent, with little human review. Expect bugs, rough edges and breaking
> changes, and be careful pointing it at a cluster you care about.

## Why Lookout

<table>
  <tr>
    <td width="50%" valign="top">
      <b>Now comes first</b><br>
      Opens on what needs a person, worst first, with the last log line of what
      fails.
    </td>
    <td width="50%" valign="top">
      <b>Built for Talos</b><br>
      With a talosconfig: services, etcd per member, kernel messages, and a
      debug shell that works with Kubernetes down.
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <b>Integrations found, not configured</b><br>
      Metrics, logs, alerts, GitOps, Ceph and more are discovered in the
      cluster.
    </td>
    <td width="50%" valign="top">
      <b>Writes behind a dry run and an unlock</b><br>
      A write shows its exact request, then asks for the fingerprint or screen
      lock. Kubernetes writes pass a server-side dry run first.
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <b>Nothing to install in the cluster</b><br>
      No agent, no operator: the device talks to the Kubernetes API server and
      the Talos API.
    </td>
    <td width="50%" valign="top">
      <b>Everything stays on the device</b><br>
      No account, no server, no call home: configs stay on the device,
      encrypted. The app talks to your clusters and <a href="#privacy-and-security">the services they name</a>;
      updates, off by default, come from GitHub.
    </td>
  </tr>
</table>

## Paged at night, fixed through Git and Argo CD

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/assets/journey-dark.gif">
    <img src="docs/assets/journey-light.gif" width="300" alt="At 02:14 the home-screen widget says two things need you. Now shows a workload that keeps crashing under an Argo CD app that is Degraded. Its log ends on a CUDA error. The Deployment's page says it is owned by the Argo CD app media and that live edits get reverted. The app's page opens its Git repository in the browser, on a mock forge: the pull request behind sync 87 is reverted and the revert merged. Back in Lookout, Refresh shows its request, the API server accepts the dry run, and the screen lock confirms. Argo CD syncs the revert as 88, the app is healthy, and Now says nothing needs you.">
  </picture>
</p>

<p align="center">
  The widget, <b>Now</b>, the log, the Deployment that names its Argo CD
  app, the app's Git repository in the browser, then <b>Refresh</b> behind a
  dry run and the screen lock, and the sync. Filmed on the demo cluster with
  a mock forge; the demo plays the refresh and the sync for the film, and
  the one you explore refuses every change.
</p>

## Kubernetes is down, Talos still answers

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/assets/journey-talos-dark.gif">
    <img src="docs/assets/journey-talos-light.gif" width="800" alt="On a tablet, at 03:41, Now says the cluster is not read: nothing answers at the server's address, and Talos answers. Machines lists six machines from the Talos API alone: cp-2 does not answer and cp-3 is flagged for etcd. The page of cp-3 opens beside the list, without its Kubernetes node. Its services show etcd failed, and the log of etcd ends on a write that was given up. Restart shows what it does to the quorum, the call, that Talos has no dry run, and the screen lock confirms. etcd runs again, with three members and a quorum of two, and Now reads the cluster: nothing needs you.">
  </picture>
</p>

<p align="center">
  On a tablet, a list and what it opens side by side: <b>Now</b> without
  Kubernetes, <b>Machines</b> from the Talos API alone, a control plane's
  services and the log of etcd, then <b>Restart</b> behind the quorum guard
  and the screen lock. Filmed on the demo cluster, on a day made up for the
  film, which plays the restart; the demo you explore refuses every change.
</p>

## From Now to the logs in one tap

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/assets/loop-dark.gif">
    <img src="docs/assets/loop-light.gif" width="300" alt="Now lists a workload that keeps crashing with its last log line. A tap on Logs opens the log of its previous run, which ends on a CUDA error. History reads the last 24 hours back from VictoriaLogs, and Errors only shows that error at every run.">
  </picture>
</p>

<p align="center">
  A failing pod on Now, <b>Logs</b> for its previous run, <b>History</b> for
  every run of the last 24 hours, from VictoriaLogs.
</p>

## More screens

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/assets/screens-dark.png">
    <img src="docs/assets/screens-light.png" width="100%" alt="Three screens. Browse: every kind and namespace with its count, or type to search. Machines: six Talos machines with pods and capacity. A cluster's page: the integrations found, each opening its view.">
  </picture>
</p>

<p align="center">
  <b>Browse</b>: every kind and namespace with its count, or type to search.
  <b>Machines</b>: nodes with pods and capacity.
  <b>Cluster</b>: the integrations found, each opening its view.
</p>

Every screenshot shows the demo homelab of a local Talos cluster
(`mise run dev:demo`). Each screen exists in both themes in
[`docs/screenshots/`](docs/screenshots).

## Install

Lookout is not on an app store. It needs Android 11 or later.

1. On the device, download
   [`lookout-edge.apk`](https://github.com/aslafy-z/lookout/releases/download/edge/lookout-edge.apk)
   from the [edge release](https://github.com/aslafy-z/lookout/releases/tag/edge).
   It is rebuilt on every push to `main` and installs as **Lookout Edge**,
   an app of its own (`casa.nerds.lookout.edge`, teal launcher tile).
2. Open the file and allow your browser or file manager to install apps when
   Android asks.
3. Optional: turn on automatic updates in the first run or in Settings.
   Lookout then downloads each new build from the same release and
   installs it when you open the app or tap Install on its notification,
   after Android asks you to confirm.

The APK is signed with the project's release key, certificate SHA-256
`6119c2139f54e6dd007c9cfefc1ecd2d0bd6c4d62ad87170589090621c7b3b03`, also
given in each release's notes. A build signed with the earlier debug key
updates to it in place.

An edge build installed before edge became Lookout Edge runs under the id of
the regular app (`casa.nerds.lookout`) and updates no more: it says so once,
with a link to Lookout Edge. Install Lookout Edge, add your clusters there
(they do not move: Android keeps them sealed to each app), then uninstall the
old one. See [docs/development.md](docs/development.md#releases) for the
release channels, signing and how updates work.

### First steps

1. Get a kubeconfig onto the device, as a file or on the clipboard, or show
   it as QR codes on another screen.
2. On first start, tap **Add a cluster**. Later, use Settings
   (the gear on Now), **Add a kubeconfig**, then **File**, **Paste** or
   **Scan**. Sharing the text or the file to Lookout from another app, or
   opening the file with it, works too. Whichever way, Lookout shows what
   the config holds, with what keeps a context from working, its line and
   the fix, and adds it once you confirm. Every context of the file becomes
   a cluster. Without a cluster at hand, **Explore a demo cluster**: a small
   homelab held in the app, read-only and offline, tagged "Demo" wherever
   it shows.
3. Optional, for Talos clusters: add a talosconfig from the cluster's page in
   Settings, Talos. It is paired by context name when the names match
   (`admin@lab` and `lab`); the Talos page picks another context, or none.
4. Open Now. The cluster pill at the top switches clusters, opens a
   cluster's page and adds another kubeconfig.

The device must be able to reach the API server (and the Talos API) itself,
for example over a VPN, or through the kubeconfig's `proxy-url` (HTTP, HTTPS
or SOCKS5); `tls-server-name` covers a server reached by an address its
certificate does not name. A kubeconfig that relies on an exec plugin or an
external credential helper cannot work on a device; use one with embedded
certificates or a token. The exceptions are [kubelogin](https://github.com/int128/kubelogin),
whose OIDC issuer Lookout signs in at itself, and the plugins of EKS, GKE,
AKS, DigitalOcean and Rancher, whose token Lookout makes from credentials
given once on the device, see
[OIDC sign-in](docs/features/settings.md#oidc-sign-in) and
[Cloud sign-in](docs/features/settings.md#cloud-sign-in).
A cluster can act as another user and its groups, as `kubectl --as` does,
from the kubeconfig's `as` fields or its page's Act as setting, see
[Acting as another user](docs/reaching-a-cluster.md#acting-as-another-user).
[Reaching a cluster from a device](docs/reaching-a-cluster.md) has the ways
to give the device that path, and a read-only identity to hand it.

## Supported integrations

Lookout finds them by itself in the cluster, and nothing is configured. The
metrics and log stores, Alertmanager, Argo CD, Rook Ceph and Helm can be
turned off per cluster. [Integrations](docs/features/integrations.md) says how
each is found, the versions read and what it adds.

| For | Found |
|---|---|
| Metrics | VictoriaMetrics, Mimir, Prometheus, the Prometheus and VictoriaMetrics operators |
| Logs | VictoriaLogs, Loki |
| Alerts | Alertmanager, vmalert |
| GitOps | Argo CD, Flux |
| Updates step by step | Argo Rollouts |
| Platform | Crossplane |
| Storage | Rook Ceph, Longhorn |
| Certificates | cert-manager |
| Secrets | External Secrets, Sealed Secrets |
| Policies | The reports of Kyverno and Kubewarden |
| Databases | CloudNativePG |
| Backups | Velero, Kopiur |
| Routing | Gateway API, Envoy Gateway, Traefik |
| Load balancer addresses | Cilium LB IPAM, MetalLB |
| Job queues | Kueue |
| Network policies | Kubernetes, Cilium, Calico |
| Node autoscaling | Karpenter, Cluster Autoscaler |
| Autoscaling | Vertical Pod Autoscaler, KEDA |
| Packages | Helm (read-only) |
| Machines | Talos Linux |

Kubernetes's own kinds have designed pages too: Deployments, StatefulSets,
DaemonSets, Pods, Services, EndpointSlices, Ingresses, Nodes, PVCs,
ConfigMaps, Secrets, CronJobs, Jobs, HorizontalPodAutoscalers,
PodDisruptionBudgets and Namespaces. Any other kind, CRDs included, opens on
a generic page.

## Sign-in

| Kubeconfig user | How Lookout signs in |
|---|---|
| Client certificate, token | As written in the kubeconfig |
| [kubelogin](https://github.com/int128/kubelogin) | At the OIDC issuer itself: a device code, else the browser with PKCE |
| EKS, GKE, AKS, DigitalOcean, Rancher exec plugins | Credentials given once on the device; the token is made and renewed on the device |
| Any other exec plugin or credential helper | Not supported: use embedded certificates or a token |

The API server is reached directly or over a VPN, through the kubeconfig's
`proxy-url` (HTTP, HTTPS or SOCKS5) when it sets one. Details in
[First steps](#first-steps) and [docs/features.md](docs/features.md).

## What it does

Each line opens on its detail. The full description of every screen is in
[docs/features.md](docs/features.md).

<details>
<summary><b>Tablets and foldables</b>: two panes, a list that narrows beside a log, a dock on tall windows</summary>

- From 720 dp of room a list keeps the left pane and what it opens shows
  on the right, split on the fold of a foldable and clear of a hinge. No
  pane is empty: each list shows the page of its first row until another
  is opened, and keeps it while it is still a row.
- From 880 dp of width the tabs are a rail, with the cluster at its top
  and Settings at its foot.
- A log or a shell opens beside the list, which narrows by itself to a
  name and one line under it a row. With 1000 dp of height under the tabs
  a log docks under both panes instead, its header one row that drags,
  and stays while they change.
- The divider drags between four widths; sheets stay 560 dp wide over the
  pane that opened them, never across a fold; wide pages lay their Overview in two or three
  columns and keep a page of rows to 640 dp.
- A phone, the cover of a foldable and a phone on its side keep one page.

</details>

<details>
<summary><b>Now</b>: what needs a person in the selected cluster, refreshed every 30 s</summary>

- What needs a person in the selected cluster, refreshed every 30 s: failing
  workloads with their last log line, CronJobs with failed runs, NotReady
  nodes, pods that cannot be scheduled, degraded Argo CD apps, Ceph health,
  certificates that are not Ready or about to expire, PostgreSQL clusters
  without a primary.
- Critical and paging alerts that are not silenced, one item per alert name,
  or one line on the card of the object the alert names when it is listed.
- Slower trouble, each past a delay: nodes under memory, disk or PID
  pressure, nodes cordoned for over 1 h, pods stuck Terminating for over
  10 min, workloads short of pods with no pod to blame (a quota, a webhook,
  a missing ServiceAccount), claims Pending for over 5 min, volumes of claims
  85 % full or more (red from 95 %, or 95 % of their inodes), read from the
  kubelets, or from a metrics store where they cannot be asked, Flux Kustomizations and
  HelmReleases not Ready or suspended for over 24 h, Velero backups that
  failed in the last day (one item per schedule), schedules that are late
  or cannot be read, storage locations unavailable, restores that failed
  or do not end, the same of Kopiur's snapshots, schedules, repositories
  and restores, Helm releases failed
  or pending for over 10 min, Talos machines with
  an unhealthy service, etcd with an alarm or no failure margin.
- Three or more items in the same trouble collapse into one card, opened in
  place.
- Snooze a card or a group for 1 h, 8 h, 24 h or until it changes: it
  leaves the list and the count, and "N snoozed" at the end brings it back.
- Argo CD syncs under way and apps Progressing, as gray rows after the
  items, live ("Syncing · 4 of 15 · wave 1 · 23 s"), until they end or run
  past 30 min.
- Tiles for nodes, pods and firing alerts, then one per integration in use.
- While nothing needs a person, what comes next: the CronJobs that run
  within the hour, certificates and volumes close to their limit, and what
  Argo CD, Flux and Helm changed in the last week.
- The last state is kept encrypted on disk, so a cold start shows it at once
  with the time it was read.
- A home-screen widget shows what needs you in one or several clusters
  and when it was read, from a count and the worst item to the tiles and
  five items: see
  [Home-screen widget](docs/features/now.md#home-screen-widget) for how and
  how often it reads. A tap opens Now, or the item tapped.

</details>

<details>
<summary><b>Machines and Talos</b>: nodes by zone, and the Talos API per machine</summary>

- Machines grouped by zone, or by a node label chosen per cluster, a machine that is down first, with pod counts and
  capacity, CPU and memory in use, and links to etcd, Ceph and the Talos
  resources.
- How each node was installed: its distribution and version (k3s, RKE2,
  EKS, GKE, AKS, OpenShift, kind, kubeadm and more), system and cloud,
  from what its Node tells.
- With a talosconfig: Talos version, unhealthy services, KubeSpan, service
  logs and kernel messages, and etcd per member (quorum, leader, database
  size, alarms).
- When the Kubernetes API does not answer, Machines lists the machines from
  the Talos API alone (role, Talos version, health, etcd membership), each
  opening its page, and etcd still opens. Without a leader, etcd lists no
  member: each control plane then tells of its own, and Now's etcd tile
  counts those that answer.
- Per machine, from the Talos API: load, CPU, memory with its cache and
  swap right now, the health and wear of its disks (Talos 1.15), mounts
  with their fill (flagged above 85 %), processes by memory or CPU time, and
  listening sockets or every connection.
- Files of a machine, read-only: list a directory, read the first 256 KiB of
  a text file, preview an image, download or share any regular file (bytes
  Lookout cannot check leave the device only after the unlock). Keys,
  secrets, credentials and the machine configuration are marked, and are
  shown, downloaded or shared only after the device unlock, each time. The
  page of a PersistentVolumeClaim opens the files of its volume the same
  way.
- Talos resources, as `talosctl get` reads them, per machine or across the
  fleet, each with a page of its own: metadata, labels, the fields of its
  spec and its YAML. A machine's list and a resource's page follow a watch,
  so they change when the machine does. Types that hold secrets (sensitive
  types, the `secrets` namespace, the machine configuration) carry a lock
  and are read only after the device unlock, each time, for that screen.

</details>

<details>
<summary><b>Events</b>: listed, then watched live, with filters</summary>

- Events listed then watched live, with warnings and fold filters, chips by
  namespace, kind and reason built from the events listed, and a text
  filter; a long message opens whole in place.

</details>

<details>
<summary><b>Search and browse</b>: every kind the cluster serves, CRDs included</summary>

- Search by name, or with `ns:`, `on:machine`, `kind:`, `is:failing`,
  `deploy/name`, `app=x` (labels complete as you type), `of:deploy/web`
  (what it owns), `uses:cm/name` (the pods that read it), or a pasted
  `kubectl` line. An arrow on a machine or a namespace found searches in it.
- The Browse tab lists every namespace and every indexed kind by what it is
  for, with counts and how many fail.
- A magnifier on every other tab opens the search ready to type.
- Every kind the cluster serves can be opened, CRDs included.
- A CRD's page lists its objects (Instances tab), with their health,
  failing ones first, and explains its schema field by field (Schema tab,
  per version).
- Any kind's schema, built-in ones too, as `kubectl explain` tells it:
  "Schema of this kind" on an object's page (in its menu for a built-in kind), or a `lookout://explain/` link.
- Recent and pinned objects per cluster.

</details>

<details>
<summary><b>Objects and integrations</b>: a page per kind, logs, metrics, Argo CD, alerts</summary>

- A page per kind (workloads, Pods, Services, EndpointSlices, Nodes, PVCs,
  ConfigMaps, Secrets, Ingresses, HTTPRoutes, CronJobs, Jobs, HorizontalPodAutoscalers,
  PodDisruptionBudgets, Namespaces) with tabs for metrics, events and YAML,
  and a last Admission tab when webhooks or admission policies apply to
  the object, its label telling the webhooks that are down (red when one
  fails closed, amber when they fail open). Any
  other kind gets a generic page. A workload names its autoscaler and
  the budgets over its pods; a namespace shows its quotas used against
  their caps.
- Network policies of Kubernetes, Cilium and Calico on one page: the pods a
  policy selects, whether it denies by default, and each rule in words
  ("Allows TCP 8080 from pods app=web in namespace shop"). A pod lists the
  policies that apply to it and what they leave of its traffic.
- Gateway API pages: Gateways with every route attached, HTTP, gRPC, TLS,
  TCP and UDP routes with their backends and weights, and ReferenceGrants
  with the routes that rely on them; a backend no grant allows is flagged.
- A rollout in progress on a Deployment, StatefulSet or DaemonSet shows live
  on its page: new and old pods, progress, and why it is stuck when it is.
- One log view for pods, workloads (pods merged by time, every container of
  each with All containers) and Talos services, with follow, filter,
  structured JSON, logfmt and zap console lines, and the colors of
  colored loggers in the theme's own. A log links to its workload and to
  the Argo CD app, Flux object or Helm release that owns it, as an
  object's page does from its owner banner.
- With VictoriaLogs or Loki in the cluster, the history of a pod's or a
  workload's logs over an hour to a week, read back as you scroll, and the
  logs of a pod that is gone.
- Integrations are discovered, not configured: VictoriaMetrics, Mimir or Prometheus
  (CPU and memory graphs against requests and limits, restarts, network,
  how full a volume is), VictoriaLogs or Loki, Alertmanager, Argo CD, Argo Rollouts, Rook Ceph, Longhorn, cert-manager,
  External Secrets, Sealed Secrets, CloudNativePG, Gateway API, Envoy Gateway, Traefik, Cilium LB IPAM, MetalLB, Kueue, the Vertical Pod Autoscaler, KEDA, Flux, Crossplane, Karpenter, Cluster Autoscaler, Velero, Kopiur, the policy reports of Kyverno and Kubewarden, Helm and Talos.
- The Prometheus and VictoriaMetrics operators: what each ServiceMonitor,
  PodMonitor, Probe, ScrapeConfig or VM scrape selects and whether its
  targets are up, with the last error in plain words; what a Prometheus,
  agent, Alertmanager or ThanosRuler runs and selects; Alertmanager
  configurations, VMAuth and VMUser (no secret shown). Now lists scrapes
  with targets down or that select nothing.
- Helm releases, read-only: status, revisions, chart, the objects of the
  manifest, notes, and the values, hidden until asked for like a Secret's,
  and the manifest in a YAML tab, hidden the same way.
- Argo CD apps, filtered by state (In progress among them), project or
  text, a sync under way told live on its row: why one is not synced
  or healthy (conditions, the last sync, every
  source, which opens in the browser), its
  resources on their own tab, worst first, filtered by state or kind, each
  with its sync, health and last sync result and opening its object, and its history,
  with a refresh or a sync under way followed live (hooks, waves, what
  waits or fails, how it ended), on its object page with Events and YAML, as a CephCluster and a Ceph
  pool have.
  An AppProject's page says in words what its apps may deploy and where,
  which sync windows are open now, its roles and its apps.
- Alerts grouped by name, filtered by severity, silenced or inhibited; an
  alert's page has its labels and annotations, the runbook link, its
  silences, the alerts that inhibit it and the objects it names.
- Silences, active, pending and lately expired, each with its matchers,
  comment, author, times and the alerts it covers.
- Every value on screen can be copied: a long press selects data (names,
  values, messages, YAML, log lines), and only data.

</details>

<details>
<summary><b>Actions and shell</b>: a short list of writes, a terminal, port-forwards</summary>

- A short list of writes: restart, scale, roll back a Deployment,
  StatefulSet or DaemonSet to a revision picked from its history, pause and
  resume a Deployment's rollout, targeted edits shown as a diff before they are sent
  (one container's image, one environment variable, one request or limit,
  one key of a ConfigMap or a Secret, one plain field of a custom
  resource's spec, the size of a claim whose StorageClass lets it grow,
  one label or annotation), create objects from YAML (one
  or several documents, every one dry run before any is sent, or a duplicate
  of an object), delete an object of any kind (the confirmation counts
  what goes with it; a Namespace or a CRD asks for its name; a pod nothing
  owns is gone for good), force delete a pod stuck past its grace period, cordon,
  uncordon and drain a node (the plan first: what is evicted, what is left,
  what is lost, which PodDisruptionBudgets hold; then one pod after the
  other, with Retry and Stop), run a CronJob now, suspend and resume it, Argo CD
  sync, refresh and rollback to an earlier deployment, Flux reconcile, suspend and resume, Argo Rollouts promote, abort, retry, restart, pause and resume, Crossplane pause and resume, cert-manager renew,
  External Secrets refresh, CloudNativePG restart and switch primary, Velero back up now, pause and
  unpause a schedule, restore and delete a backup (through a
  DeleteBackupRequest), read a backup's or a restore's log, contents and
  errors (through a DownloadRequest), Kopiur back up now, suspend and
  resume, run maintenance or a replication now, restore a snapshot to a
  new claim, Alertmanager silence and expire.
- Each write names its target, shows the exact request, passes a server-side
  dry run and asks for the fingerprint or screen lock. Alertmanager has no
  dry run: its sheet counts the firing alerts a silence covers instead.
- A terminal in a running container (`vi`, `top` and `less` work), or a shell
  line by line, behind the same unlock. An image without a shell gets a debug
  container on request.
- Port-forward from a pod, a Service or a workload, as `kubectl
  port-forward` gives: a port on `127.0.0.1` of the device, behind the same
  unlock, opened in the browser when it is a web page. It stays open when
  you leave the app, with a notification that has Open in browser, Copy
  and Stop, and a row on Now.
- A shell on a node, as `kubectl debug node` gives: a privileged pod with the
  node's root at `/host`, shown before it is created, deleted on leaving or
  listed until it is.
- On a Talos machine: restart a service, reboot (after a drain when it is a
  Ready node), hand off etcd leadership, defragment an etcd member and
  disarm the alarm of a full database, through the Talos API. It has no dry
  run: the call is shown field by field before the screen lock. A
  reboot or a restart of etcd that would cost etcd its quorum is refused.
- An etcd snapshot, as `talosctl etcd snapshot` takes it, from the etcd
  screen or a control plane's page: written straight to a file you pick,
  with its progress, a Cancel and the checksum etcd sends checked. It holds
  every Secret of the cluster, so it asks for the screen lock each time and
  Lookout keeps no copy. Restoring is `talosctl bootstrap --recover-from`
  from a computer: the sheet gives the steps and the Talos guide.
- A debug shell on a Talos machine, as `talosctl debug` gives, through the
  Talos API alone: it works with Kubernetes down. The machine pulls the
  image, the container is removed when the session ends.

</details>

<details>
<summary><b>Links</b>: <code>lookout://</code> opens a page from a notification</summary>

- `lookout://` links open a page from a notification: an alert by its
  fingerprint, an object, a pod's logs, a machine, a search, with the cluster
  named in the link. They only navigate. A long press on the app's icon offers
  Search, Machines and Events. [docs/links.md](docs/links.md) has the
  scheme and examples for ntfy and Alertmanager.

</details>

<details>
<summary><b>Security and app lock</b>: encrypted configs, OIDC and cloud sign-in, a read-only switch</summary>

- Kubeconfigs and talosconfigs are stored encrypted with an Android Keystore
  key.
- OIDC sign-in for kubeconfigs that use the kubelogin exec plugin: the device
  grant (a code and an address) when the issuer has it, else the browser
  with PKCE. The ID token is renewed on its own, and the tokens are stored
  encrypted and never shown.
- Cloud sign-in for kubeconfigs that run the exec plugin of EKS, GKE, AKS,
  DigitalOcean or Rancher: credentials asked once (an access key or IAM
  Identity Center, a Google account through your OAuth client, an Entra ID
  account or service principal, an API token or key), checked with the
  cloud, stored encrypted and never shown again; the token is made on the
  device (SigV4 for EKS) and renewed before it expires. An EKS cluster whose
  kubeconfig names an AWS profile starts from the laptop's `~/.aws/config`,
  imported like a kubeconfig (access keys only with `~/.aws/credentials`,
  when you choose to send it).
- Optional app lock: fingerprint or screen lock when Lookout opens and when
  it comes back after a chosen time away.
- A per-cluster read-only switch that refuses every write, every shell and
  every port-forward.

</details>

<details>
<summary><b>Updates</b>: off by default</summary>

- Off by default. When switched on, a sideloaded Lookout follows the GitHub
  releases of its channel, downloads on Wi-Fi, checks the download against
  its SHA-256, and installs it when you open Lookout or tap Install on its
  notification. Nothing installs in the background, and Android asks to
  confirm each install. Android closes Lookout to install it and, from
  Android 17, opens it again; before, a notification says it was updated
  and opens it on a tap.

</details>

Also: light, dark and auto themes, a welcome on first start, and a
read-only demo cluster held in the app to explore before importing one.

## Privacy and security

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/assets/journey-tied-dark.gif">
    <img src="docs/assets/journey-tied-light.gif" width="300" alt="A Secret lists its keys with their values masked. Once one is shown, the screenshot is black. Restart on a Deployment shows its exact request, which the API server accepts in a dry run. On another the dry run fails on a webhook that is down, and nothing is sent. Then the cluster is set read-only on its page, and the same Deployment has Shell, Edit and Restart dimmed.">
  </picture>
</p>

<p align="center">
  Hands tied on purpose: a <b>Secret</b> stays masked and out of
  screenshots, a change shows its request and passes a <b>dry run</b> before
  the screen lock, and a <b>read-only</b> cluster takes none. Filmed on the
  demo cluster, where nothing is confirmed.
</p>

- Configs stay on the device, encrypted (AES-GCM) with a key held in the
  Android Keystore. So are the last Now and Events states. A config shared
  by another app or scanned from QR codes is shown first and stored only
  once you confirm; the camera is used for a scan only, without Google Play
  services, and no picture is kept.
- Nothing is installed in the cluster. Lookout talks to the Kubernetes API
  server, reaches integrations through the API server proxy, and talks to the
  Talos API directly.
- Everything stays on the device: no account, no Lookout server, no
  analytics or tracking library, no call home. The app connects only to:
  - your clusters: the Kubernetes API server, and the Talos API with a
    talosconfig;
  - the sign-in services a config names, when a cluster signs in through
    them: AWS (SSO and STS), Google, Microsoft Entra ID, DigitalOcean, a
    Rancher server, or an OpenID Connect issuer;
  - the object store of a Velero backup, when you open its log or one of its
    files: Velero gives a signed link to it, which Lookout reads directly;
  - GitHub, for updates only, when you check or when automatic updates are
    on (off by default): it downloads the release files (`version.json`, or
    `lookout-edge.json` for Lookout Edge, and the APK) straight from this repository's releases. The stable channel
    adds one anonymous GitHub API call to find the newest tag.
- Reads are the default. Every write needs the fingerprint or screen lock,
  and a device without a screen lock cannot write.
- With the app lock on, the home-screen widget shows counts and cluster
  names, never the name of an object, unless its setup says otherwise (which
  asks for the unlock). The notifications of drains, shells and
  port-forwards name none either.

<details>
<summary>Read-only clusters, port-forwards, secrets and reports</summary>

- A cluster can be set read-only (Settings, the cluster's page, **Safety**):
  every write, every shell and every port-forward is then refused before
  anything is sent.
- A port-forward listens on `127.0.0.1` only, never on the network, and
  keeps nothing of what passes. While it runs, any app on the device can
  connect to its port; its notification stays until it is stopped.
- Secret values stay hidden until **Show**, and are copied as sensitive
  content. Nothing of a shell session is stored: not its commands, not
  what was typed, not the output.
- "Report a problem" sends versions only, nothing that names a cluster.

</details>

## Development

You need a JDK, the Android SDK and [mise](https://mise.jdx.dev), as
[docs/development.md](docs/development.md) details. `mise tasks` lists the tasks:

```bash
mise run emulator      # start the medium_phone emulator
mise run run           # build, install and launch
mise run test          # JVM unit tests
mise run dev:talos     # a six-machine Talos cluster in Docker
mise run dev:demo      # a homelab on it: the data of the in-app demo
mise run shots         # screenshots from the in-app demo, on an emulator
mise run dev:fixtures  # load sample objects into a local kind cluster
mise run dev:rollout   # start a slow rollout on its rollout fixtures
```

Testing uses local clusters only: a Talos cluster in Docker
(`mise run dev:talos`, three control planes and three workers) that
`mise run dev:demo` fills with a homelab, for the Talos API and the data
of the demo cluster the screenshots are taken on, and a `kind` cluster filled by `mise run dev:fixtures` with
sample objects of every integration in every state.

| Read | For |
|---|---|
| [docs/features.md](docs/features.md) | Every screen and every write, in detail: the list of its pages |
| [docs/development.md](docs/development.md) | Requirements, the local clusters, every task, releases and signing |
| [docs/reaching-a-cluster.md](docs/reaching-a-cluster.md) | How the device reaches the Kubernetes and Talos APIs, and a least-privilege kubeconfig |
| [docs/links.md](docs/links.md) | The `lookout://` links, with examples for ntfy and an Alertmanager receiver |
| [docs/architecture.md](docs/architecture.md) | The code layout and the rules the code follows |
| [docs/ui.md](docs/ui.md) | The rules of the interface: identity, layout, content |
| [AGENTS.md](AGENTS.md) | Guidance for AI coding agents |

## Contributing

Issues and pull requests are welcome. Read
[CONTRIBUTING.md](CONTRIBUTING.md) first.

## License

Lookout is licensed under the [Apache License 2.0](LICENSE). Parts of the
cloud sign-in are ported from [kubenav](https://github.com/kubenav/kubenav)
under the MIT License, and the definitions of the Talos API are files of
[Talos](https://github.com/siderolabs/talos) under the Mozilla Public License
2.0. The bundled fonts come under the SIL Open Font License and libvterm,
inside the shell's terminal library, under the MIT License.
[THIRD_PARTY_NOTICES](THIRD_PARTY_NOTICES) names each part and its files, the
license texts are in `app/src/main/assets/licenses/`, and the app lists the license of every
dependency in Settings, About.
