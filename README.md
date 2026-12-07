<p align="center">
  <img src="docs/assets/logo.svg" width="112" height="112" alt="Lookout logo">
</p>

<h1 align="center">Lookout</h1>

<p align="center">
  A Kubernetes and Talos client for Android that opens on what needs attention.
</p>

<p align="center">
  <a href="https://github.com/aslafy-z/lookout/releases/tag/edge"><img src="https://img.shields.io/badge/release-edge-8AB4FF" alt="Edge release"></a>
  <a href="https://github.com/aslafy-z/lookout/actions/workflows/release.yml"><img src="https://github.com/aslafy-z/lookout/actions/workflows/release.yml/badge.svg" alt="Release workflow"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-Apache--2.0-B69CFF" alt="License: Apache-2.0"></a>
</p>

> [!WARNING]
> Lookout is highly experimental and largely vibe-coded: written mostly by an
> AI agent, with little human review. Expect bugs, rough edges and breaking
> changes, and be careful pointing it at a cluster you care about.

Lookout reads a kubeconfig, and a talosconfig if you have one, and shows the
cluster from a phone: what is failing right now, the machines, the events,
and any object through search. It finds the cluster's integrations (metrics,
alerts, GitOps, Rook Ceph and more) by itself, and installs nothing in the
cluster.

## Screenshots

All screenshots show sample data from a local test cluster.

<table>
  <tr>
    <td><img src="docs/screenshots/now-light.png" width="250" alt="Now, light theme"></td>
    <td><img src="docs/screenshots/search-light.png" width="250" alt="Search, light theme"></td>
    <td><img src="docs/screenshots/object-light.png" width="250" alt="A pod page, light theme"></td>
  </tr>
  <tr>
    <td align="center"><b>Now</b>: what needs a person, worst first</td>
    <td align="center"><b>Search</b>: browse kinds and namespaces, or type</td>
    <td align="center"><b>Object</b>: a failing pod with logs, events and YAML</td>
  </tr>
  <tr>
    <td><img src="docs/screenshots/argo-dark.png" width="250" alt="An Argo CD application, dark theme"></td>
    <td><img src="docs/screenshots/machines-dark.png" width="250" alt="Machines, dark theme"></td>
    <td><img src="docs/screenshots/cluster-dark.png" width="250" alt="A cluster's page, dark theme"></td>
  </tr>
  <tr>
    <td align="center"><b>Argo CD</b>: an app with Sync and Refresh</td>
    <td align="center"><b>Machines</b>: nodes with pods and capacity</td>
    <td align="center"><b>Cluster</b>: the integrations found, each opening its view</td>
  </tr>
</table>

Each screen exists in both themes in [`docs/screenshots/`](docs/screenshots).

## Features

The full description of every screen is in
[docs/features.md](docs/features.md).

**Now**

- What needs a person in the selected cluster, refreshed every 30 s: failing
  workloads with their last log line, CronJobs with failed runs, NotReady
  nodes, pods that cannot be scheduled, degraded Argo CD apps, Ceph health,
  certificates that are not Ready or about to expire, PostgreSQL clusters
  without a primary.
- Critical and paging alerts that are not silenced, one item per alert name,
  or one line on the card of the object the alert names when it is listed.
- Slower trouble, each past a delay: nodes under memory, disk or PID
  pressure, nodes cordoned for over 1 h, pods stuck Terminating for over
  10 min, claims Pending for over 5 min, Flux Kustomizations and
  HelmReleases not Ready or suspended for over 24 h, Helm releases failed
  or pending for over 10 min, Talos machines with
  an unhealthy service, etcd with an alarm or no failure margin.
- Three or more items in the same trouble collapse into one card, opened in
  place.
- Snooze a card or a group for 1 h, 8 h, 24 h or until it changes: it
  leaves the list and the count, and "N snoozed" at the end brings it back.
- Tiles for nodes, pods and firing alerts, then one per integration in use.
- The last state is kept encrypted on disk, so a cold start shows it at once
  with the time it was read.

**Machines and Talos**

- Machines grouped by zone, a machine that is down first, with pod counts and
  capacity, CPU and memory in use, and links to etcd, Ceph and the Talos
  resources.
- With a talosconfig: Talos version, unhealthy services, KubeSpan, service
  logs and kernel messages, and etcd per member (quorum, leader, database
  size, alarms).
- Per machine, from the Talos API: load, CPU and memory right now, mounts
  with their fill (flagged above 85 %), processes by memory or CPU time, and
  listening sockets or every connection.
- Files of a machine, read-only: list a directory, read the first 256 KiB of
  a text file. Keys, secrets, credentials and the machine configuration are
  never read, whatever the talosconfig allows.
- Talos resources, as `talosctl get` reads them, per machine or across the
  fleet, each with a page of its own: metadata, labels, the fields of its
  spec and its YAML. A machine's list and a resource's page follow a watch,
  so they change when the machine does. Sensitive types, the `secrets`
  namespace and the machine configuration are never requested.

**Events**

- Events listed then watched live, with warnings and fold filters, chips by
  namespace, kind and reason built from the events listed, and a text
  filter; a long message opens whole in place.

**Search and browse**

- Search by name, or with `ns:`, `on:machine`, `kind:`, `is:failing`,
  `deploy/name`, `app=x`, or a pasted `kubectl` line.
- An empty search browses every indexed kind and the busiest namespaces,
  with counts.
- Every kind the cluster serves can be opened, CRDs included.
- Recent and pinned objects per cluster.

**Objects and integrations**

- A page per kind (workloads, Pods, Services, Nodes, PVCs, ConfigMaps,
  Secrets, Ingresses, HTTPRoutes, CronJobs, Jobs) with tabs for metrics,
  events and YAML. Any other kind gets a generic page.
- One log view for pods, workloads (pods merged by time) and Talos services,
  with follow, filter and structured JSON or logfmt lines.
- With VictoriaLogs or Loki in the cluster, the history of a pod's or a
  workload's logs over an hour to a week, read back as you scroll, and the
  logs of a pod that is gone.
- Integrations are discovered, not configured: VictoriaMetrics, Mimir or Prometheus
  (CPU and memory graphs against requests and limits, restarts, network,
  how full a volume is), VictoriaLogs or Loki, Alertmanager, Argo CD, Rook Ceph, cert-manager,
  CloudNativePG, Gateway API, Flux, Helm and Talos.
- Helm releases, read-only: status, revisions, chart, the objects of the
  manifest, notes, and the values, hidden until asked for like a Secret's.
- Argo CD apps, filtered by state, project or text: why one is not synced
  or healthy (conditions, the result of the last sync per resource, every
  source), its resources by kind, each opening its object, and its history.
- Alerts grouped by name, filtered by severity, silenced or inhibited; an
  alert's page has its labels and annotations, the runbook link, its
  silences, the alerts that inhibit it and the objects it names.
- Silences, active, pending and lately expired, each with its matchers,
  comment, author, times and the alerts it covers.
- Every value on screen can be copied: a long press selects data (names,
  values, messages, YAML, log lines), and only data.

**Actions and shell**

- A short list of writes: restart, scale, roll back a Deployment to its
  previous revision, targeted edits shown as a diff before they are sent
  (one container's image, one environment variable, one request or limit,
  one label or annotation), delete a pod (its controller recreates it; a
  pod nothing owns is gone for good, as the confirmation says), cordon,
  uncordon and drain a node (the plan first: what is evicted, what is left,
  what is lost, which PodDisruptionBudgets hold; then one pod after the
  other, with Retry and Stop), run a CronJob now, suspend and resume it, Argo CD
  sync, refresh and rollback to an earlier deployment, Flux reconcile, suspend and resume, cert-manager renew,
  CloudNativePG restart and switch primary, Alertmanager silence and expire.
- Each write names its target, shows the exact request, passes a server-side
  dry run and asks for the fingerprint or screen lock. Alertmanager has no
  dry run: its sheet counts the firing alerts a silence covers instead.
- A terminal in a running container (`vi`, `top` and `less` work), or a shell
  line by line, behind the same unlock. An image without a shell gets a debug
  container on request.
- Port-forward from a pod, a Service or a workload, as `kubectl
  port-forward` gives: a port on `127.0.0.1` of the phone, behind the same
  unlock, opened in the browser when it is a web page. It stays open when
  you leave the app, with a notification that has Open in browser, Copy
  and Stop, and a row on Now.
- A shell on a node, as `kubectl debug node` gives: a privileged pod with the
  node's root at `/host`, shown before it is created, deleted on leaving or
  listed until it is.
- On a Talos machine: restart a service, reboot (after a drain when it is a
  Ready node) and hand off etcd leadership, through the Talos API. It has
  no dry run: the call is shown field by field before the screen lock. A
  reboot or a restart of etcd that would cost etcd its quorum is refused.
- A debug shell on a Talos machine, as `talosctl debug` gives, through the
  Talos API alone: it works with Kubernetes down. The machine pulls the
  image, the container is removed when the session ends.

**Links**

- `lookout://` links open a page from a notification: an alert by its
  fingerprint, an object, a pod's logs, a machine, with the cluster named in
  the link. They only navigate. [docs/links.md](docs/links.md) has the
  scheme and examples for ntfy and Alertmanager.

**Security and app lock**

- Kubeconfigs and talosconfigs are stored encrypted with an Android Keystore
  key.
- OIDC sign-in for kubeconfigs that use the kubelogin exec plugin: the device
  grant (a code and an address) when the issuer has it, else the browser
  with PKCE. The ID token is renewed on its own, and the tokens are stored
  encrypted and never shown.
- Optional app lock: fingerprint or screen lock when Lookout opens and when
  it comes back after a chosen time away.
- A per-cluster read-only switch that refuses every write, every shell and
  every port-forward.

**Updates**

- Off by default. When switched on, a sideloaded Lookout follows the GitHub
  releases of its channel, checks the download against its SHA-256 and
  installs it.

Also: light, dark and auto themes, and an introduction on first start.

## Install

Lookout is not on an app store. It needs Android 10 or later.

1. On the phone, download
   [`lookout-edge.apk`](https://github.com/aslafy-z/lookout/releases/download/edge/lookout-edge.apk)
   from the [edge release](https://github.com/aslafy-z/lookout/releases/tag/edge).
   It is rebuilt on every push to `main`.
2. Open the file and allow your browser or file manager to install apps when
   Android asks.
3. Optional: turn on automatic updates in the introduction or in Settings.
   Lookout then updates itself from the same release.

The release notes give the SHA-256 of the certificate that signs the APK.
Until the release key is in place, that is a debug key kept in this
repository, which proves nothing about who built it; the switch to the
release key installs as a normal update. See
[docs/development.md](docs/development.md#releases) for the release channels
and how updates work.

## First steps

1. Get a kubeconfig onto the phone, as a file or on the clipboard.
2. On first start, the introduction offers to add it. Later, use Settings
   (the gear on Now), **Add a kubeconfig**, then **File** or
   **Paste**. Every context of the file becomes a cluster.
3. Optional, for Talos clusters: add a talosconfig from the cluster's page in
   Settings. It is paired by context name when the names match (`admin@lab`
   and `lab`).
4. Open Now. The cluster pill at the top switches clusters, opens a
   cluster's page and adds another kubeconfig.

The phone must be able to reach the API server (and the Talos API) itself,
for example over a VPN. A kubeconfig that relies on an exec plugin or an
external credential helper cannot work on a phone; use one with embedded
certificates or a token. The exception is kubelogin (`kubectl oidc-login`):
Lookout signs in at its OIDC issuer itself, see
[OIDC sign-in](docs/features.md).
[Reaching a cluster from a phone](docs/reaching-a-cluster.md) has the ways
to give the phone that path, and a read-only identity to hand it.

## Privacy and security

- Configs stay on the phone, encrypted (AES-GCM) with a key held in the
  Android Keystore. So are the last Now and Events states.
- Nothing is installed in the cluster. Lookout talks to the Kubernetes API
  server, reaches integrations through the API server proxy, and talks to the
  Talos API directly.
- No analytics or tracking library is bundled. Besides your clusters, the app
  only contacts GitHub, to check for updates when you ask or when automatic
  updates are on.
- Reads are the default. Every write needs the fingerprint or screen lock,
  and a phone without a screen lock cannot write.
- A cluster can be set read-only (Settings, the cluster's page, **Safety**):
  every write, every shell and every port-forward is then refused before
  anything is sent.
- A port-forward listens on `127.0.0.1` only, never on the network, and
  keeps nothing of what passes. While it runs, any app on the phone can
  connect to its port; its notification stays until it is stopped.
- Secret values stay hidden until **Show**, and are copied as sensitive
  content. Nothing of a shell session is stored: not its commands, not
  what was typed, not the output.
- "Report a problem" sends versions only, nothing that names a cluster.

## Development

You need JDK 17 or newer, the Android SDK (platform 37.0, build-tools 37, the
emulator) and [mise](https://mise.jdx.dev). `mise tasks` lists the tasks:

```bash
mise run emulator      # start the medium_phone emulator
mise run run           # build, install and launch
mise run test          # JVM unit tests
mise run dev:fixtures  # load sample objects into a local kind cluster
mise run dev:rollout   # start a slow rollout on its rollout fixtures
```

Testing uses local clusters only: a `kind` cluster filled by
`mise run dev:fixtures` with sample objects for every integration, and a
local Talos cluster in Docker for the Talos API.

- [docs/development.md](docs/development.md): requirements, the local
  clusters, every task, releases and signing.
- [docs/reaching-a-cluster.md](docs/reaching-a-cluster.md): how the phone
  reaches the Kubernetes and Talos APIs, and a least-privilege kubeconfig.
- [docs/links.md](docs/links.md): the `lookout://` links, with examples for
  ntfy and an Alertmanager receiver.
- [docs/architecture.md](docs/architecture.md): the code layout and the rules
  the code follows.
- [AGENTS.md](AGENTS.md): guidance for AI coding agents.

## Contributing

Issues and pull requests are welcome. Read
[CONTRIBUTING.md](CONTRIBUTING.md) first.

## License

Lookout is licensed under the [Apache License 2.0](LICENSE). The bundled
fonts come under the SIL Open Font License and libvterm, inside the shell's
terminal library, under the MIT License (see `app/src/main/assets/licenses/`),
and the app lists the license of every
dependency in Settings, About.
