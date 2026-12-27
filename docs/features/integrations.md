# Integrations

What Lookout finds in the cluster and shows with pages of its own.

## Integrations

Nothing is configured: Lookout finds what the cluster runs, and reads it
through the API server like the rest. Those that answer over HTTP (metrics,
logs, alerts) are found by the names of their Services and by the labels
their charts and operators set, the others by the API group they serve,
Helm by what it stores and Talos by its nodes. The kinds of an API group
have pages of their own, and Now tells what is wrong with them (see
[Now](now.md)); the last column says what comes besides.

| Integration | Found by | Versions read | What it adds |
|---|---|---|---|
| VictoriaMetrics | Its Service | | Graphs of CPU, memory, network, restarts and volumes |
| Mimir | Its Service | | The same graphs; on Now, alerting rules that do not evaluate |
| Prometheus | Its Service | | The same as Mimir |
| VictoriaLogs | Its Service | | The history of logs |
| Loki | Its Service | | The history of logs |
| Alertmanager | Its Service | | The Alerts view, silences, the alerts that page on Now |
| vmalert | Its Service | | On Now, alerting rules that do not evaluate |
| Prometheus operator | `monitoring.coreos.com` | v1, v1alpha1 | The scrapes that pick a Service or a Pod, on its page; on Now, those with targets down and the rules refused |
| VictoriaMetrics operator | `operator.victoriametrics.com` | v1beta1 | The same as the Prometheus operator |
| Argo CD | `argoproj.io`, when it serves Applications | v1alpha1 | The Argo CD apps view and tile, sync, refresh, roll back |
| Argo Rollouts | `argoproj.io`, when it serves Rollouts | v1alpha1 | Updates step by step and what measures them; promote, abort, retry, restart, pause |
| Flux | `kustomize.toolkit.fluxcd.io` | Kustomizations v1; HelmReleases v2, v2beta2, v2beta1; sources and images v1, v1beta2 | Reconcile, suspend, resume |
| Helm | Secrets or ConfigMaps labelled `owner=helm` | | The Helm view and tile, read only |
| Rook Ceph | `ceph.rook.io` | v1 | The Ceph view and tile: health, capacity, placement groups, OSDs, pools |
| Longhorn | `longhorn.io` | v1beta2 | The volume behind a claim: its copies, its disks, its backups |
| Crossplane | `apiextensions.crossplane.io` | v1; definitions v2, v1; the Objects and Releases of its Kubernetes and Helm providers | What a composite is made of; pause, resume |
| cert-manager | `cert-manager.io` | v1 | The Certificate behind a Secret or an Ingress; renew |
| External Secrets | `external-secrets.io` | v1, v1beta1; PushSecrets v1alpha1 | The ExternalSecret behind a Secret; refresh |
| Sealed Secrets | `bitnami.com` | v1alpha1 | The SealedSecret behind a Secret |
| Policy reports of Kyverno and Kubewarden | `wgpolicyk8s.io`, `openreports.io` | v1alpha2, v1alpha1 | On an object's page, the policies it does not follow; nothing on Now |
| CloudNativePG | `postgresql.cnpg.io` | v1 | Restart, switch primary, lift a fence, back up now, grow its volumes, suspend and resume a schedule |
| Gateway API | `gateway.networking.k8s.io` | v1, v1beta1; TCP and UDP routes v1, v1alpha2; TLS routes v1, v1alpha3, v1alpha2 | The routes to a Service, on its page |
| Envoy Gateway | `gateway.envoyproxy.io` | v1alpha1 | The policies that apply, on the page of a route or a Gateway |
| Traefik | `traefik.io` | v1alpha1 | The routes to a Service, on its page |
| Cilium LB IPAM | `cilium.io` | Pools v2, v2alpha1; announcements v2alpha1 | The pool of an address, on the page of its Service |
| MetalLB | `metallb.io` | v1beta1 | The pool of an address, on the page of its Service |
| Kueue | `kueue.x-k8s.io` | v1beta2, v1beta1 | On a Job's page, what it waits for in its queue |
| Velero | `velero.io` | v1, v2alpha1 | Back up, restore, delete a backup, pause a schedule; logs and contents |
| Kopiur | `kopiur.home-operations.com` | v1alpha1 | Back up, restore, run maintenance or a replication, suspend, resume |
| Karpenter | `karpenter.sh` | v1; AKSNodeClasses v1beta1 | The NodePools view and tile; what it says of a pod that waits for a node |
| Cluster Autoscaler | Its status ConfigMap, else the Service of its chart | ProvisioningRequests v1, CapacityBuffers v1beta1 | Its view and tile; what it says of a pod that waits for a node |
| Vertical Pod Autoscaler | `autoscaling.k8s.io` | v1 | What it sets, on the page of its workload |
| KEDA | `keda.sh` | v1alpha1 | What scales a workload, on its page; pause, resume |
| Talos Linux | The OS its nodes report | | The machines, see [Talos](machines.md#talos) |

A group serves some kinds at more than one version: Lookout reads the
newest it was written for, so an operator upgrade that adds a version
changes nothing until Lookout knows it. A kind served only at versions
Lookout does not know opens on the generic object page, with one gray
line: "Lookout's page for Application does not know version v1 yet;
showing the object as it is.", and offers no action. An integration none
of whose kinds is served at a known version is listed on the cluster's
page as found, with "argoproj.io serves v1, a version Lookout does not
know yet" in gray, adds no view, and Now skips it. The Projects of Argo
(CD, Rollouts, Workflows, Events) share `argoproj.io`, so each is told by
its own kind.

An object of an integration opens on its page from Search, Events or a
link, like any object: its designed content is the Overview, beside the
Events and YAML tabs of every object. A Helm release is no API object, and
has a page of its own.

The metrics stores, the log stores, Alertmanager, Argo CD, Rook Ceph and
Helm have a switch on the cluster's page, kept per cluster. The others are
listed there as found.

### Which one is asked

- **Metrics**: the first found and on, in the order VictoriaMetrics, Mimir,
  Prometheus. A Prometheus found next to one of the other two starts off.
  Two in one namespace have a row each.
- **A Prometheus or an Alertmanager of an operator** is asked under the
  `routePrefix` and over the TLS its object sets, one installed otherwise
  at the root and over HTTP.
- **Mimir** is asked at the gateway of its chart (nginx in older versions),
  else its query frontend, else the single binary on 8080 or 9009, always
  under `/prometheus`. Its row has the tenant sent as `X-Scope-OrgID`,
  `anonymous` until changed, kept per cluster.
- **Logs**: VictoriaLogs when both are on. Loki is asked at its gateway,
  else its query frontend, read path or querier, else the single binary.
  Its row has the tenant too, none until one is named.
- **Cluster Autoscaler** is looked for by its status across the cluster,
  else in `kube-system`. One known by its Service alone has no page.

### One that is not found

A metrics store, a log store or an Alertmanager that is not found, or is
taken for something else, is added by hand on the cluster's page (`integrations/GivenService.kt`):
what it is and its address as the pods use it, `https://prometheus.monitoring:9090/path`,
where the scheme gives the port when none is typed. It is reached through
the API server proxy like the others, so an address outside the cluster is
refused; a Service the last discovery did not see is told, and may be saved.
Add asks it once (`integrations/GivenCheck.kt`) and saves it when it answers as
what it was said to be; else the sheet says what answered (a web page, HTTP 404,
no running pod, nothing) and the button becomes Add anyway. It is asked before those found, until it is
turned off or removed, and is kept per cluster.

A cluster where no metrics store was found says so among its integrations,
with how many Services were read for one (none when the credentials may not
list them). Credentials held to some namespaces have their Services looked
for there only: a line says which, over the way to add one of another
namespace. The gap also names up to 3 Services named after one that
discovery does not know how to ask (a Thanos query, a Prometheus on a port
of its own), each with Add, which fills the same sheet
(`integrations/MetricsGap.kt`).

The last discovery is kept per cluster, so a failed read never shows as
"nothing found". One that failed is made again once the cluster's nodes and
pods answer, so the cluster page stops saying why it could not be read, and
an app opened again more than an hour after the last one looks again.

## Argo CD

The list of apps, the ones that need a look first
(degraded or missing, then out of sync, with an error condition, such
as an app Argo CD cannot compare with its source, or with a health it
cannot tell, then progressing), each
with its project, its namespace and the first error Argo CD reports on
it, and under them a pill for its sync or its health only when that is
not Synced or Healthy, so the name keeps the width of the row. A state
Argo CD cannot tell reads "Sync Unknown" or "Health Unknown", on the row
and on Now, since one "Unknown" alone does not say which. A text field narrows it by name, namespace or project, and chips by
state (out of sync, degraded or missing, with an error condition, health
unknown, progressing) and by project when
the apps span several; each chip carries the count it would show. An
app opens on the object page: its sync state and health are the
headline ("OutOfSync · Degraded"), Sync, Refresh and Hard refresh lead
its actions, and its Overview says why it is not synced or healthy, in
the order a person asks: the health message, its conditions
(ComparisonError, SyncError, InvalidSpecError,
OrphanedResourceWarning...), errors first, a row each with a red glyph
for an error and an amber one for a warning: what is wrong, for how
long, and the cause without the steps and the Helm command Argo CD
writes before it; a tap unfolds the type and the whole message, with
Copy, a row that counts the
resources that need a look when some do, opening its Resources
tab on them, how the last sync ended under "Last sync" (its phase, when, and, unless
it went well, the cause in Argo CD's message, whole on a tap when it failed and is cut,
Copy on the title when it failed, and "2
objects failed" (resources and hooks) and "3 objects changed", which open
the tab on them), every source with the
revision last compared under "Source" (an app with several sources has
one per source, under "Sources 2"), its project and its history. That tab ("Resources N", after the Overview) lists every resource once
with what Argo CD knows of it merged on its row: its sync and health state
(where Argo CD keeps resource health out of the Application, the
resources its health message names, "Caused by apps/Deployment:shop/web",
take the health of the app), "To prune", and what the last sync did to it
("Failed last sync" with the sync's own words). "Resources N" and the
Overview's row count only what Argo CD manages, as Argo CD does: a hook
is not one, and a resource the last sync pruned is gone. Each hook the
last sync ran gets one row under Hooks, its phases joined ("PreSync,
PostSync hook"), and under Failed last sync when it failed. Rows come
worst first (failing, out of sync, under way, the rest), each with its
kind, and chips filter them, each with its count within the kind picked
and shown only when it keeps a row: All, Need a look, Out of sync, Failed
last sync, Changed last sync (what the sync made or changed, by the words
`kubectl apply` gave Argo CD for each object: a preview changes nothing, a
sync tried again tells its last try alone, and an app that syncs with a
server-side apply or a replace has no such chip), Hooks, Orphaned,
and a Kind chip for one kind (with its group
when two groups name it). Every row opens its
object. Where Argo CD warns of orphans (the project's
`orphanedResources.warn`), Lookout lists them from its own reads of
that namespace alone: the objects of the app's destination namespace
that no app deploying to this cluster manages (by group, kind and name)
and nothing owns, less the project's ignore list (with Argo CD's globs:
`*`, `?`, `[abc]`, `{a,b}`) and what the API server or a controller makes
(pods, events, endpoints, leases, ReplicaSets, Jobs, the root CA
ConfigMap, the default ServiceAccount, the `kubernetes` Service of
`default`). They stay out of All, the warning opens them ("8
orphaned resources"), the tab says they are Lookout's finding, and when Argo CD
counts another number it says which way and why it may: fewer found, Argo
CD reads kinds Lookout does not; more found, the project's ignore list
could not be read, or Argo CD's settings (resource exclusions) leave out
more. The history
lists the syncs the app kept; a row opens a sheet with what it deployed
(each source and its revision), when, who started it, and Roll back. A
Git source has a button that opens it in the browser, on the app's page
and in that sheet: the commit where the address of one is known, the
repository on any other forge; a Helm chart and an OCI source have none.
That is GitHub, GitLab, Codeberg and Bitbucket, and a forge of one's own
whose host starts with `gitlab.`, `github.`, `gitea.` or `forgejo.`.
Under a commit in that sheet, "Changes since #11" opens what came in since
the sync before of the same source, as the forge compares the two commits
(Bitbucket aside): an app follows a branch, so the last commit alone is
often not the one that changed it. Not for a commit an earlier sync of the
history deployed already, as after a roll back.
Messages and revisions copy, and so do the rows the Resources tab shows,
as tab-separated lines. The app's page links its project by name, and
says in a sentence when the project's sync windows keep it from syncing
now: an open deny window that applies to it, or allow windows that apply
to it all closed, and whether manual syncs still run (Argo CD's rule:
a deny window wins, manual syncs pass a deny only when every open deny
window allows them, and a window whose schedule or duration does not read
holds every sync; a time zone that does not is UTC).
A Sync or a Rollback asked while no manual sync may run is refused before
it is sent, as the Argo CD server does: written on the app, it would wait
as Running and run by itself when a window lets it. With credentials that
cannot read the project, the sheet says that this is not known.
What is under way on the app leads its Overview, live: the app is
watched while a sync is asked or runs, started from the page or by
auto-sync, or while a refresh asked from the page is not done (and, when
it finds an app with auto-sync OutOfSync, for 20 s more while no sync has
started, so the sync Argo CD starts then shows at once), or while the app
is Progressing, as in the list of apps (30 min at most), then the
page goes back to its poll (where the cluster refuses the watch, it is
read every 5 s meanwhile). A sync shows its phase in words, "3 of 5
resources synced" with a bar, the hooks that run (PreSync, PostSync) or
the sync wave it is at when the app's resources span several, Argo CD's
message, how long it has run, and the resources that failed, run or wait,
each opening its object; Terminate takes the place of Sync meanwhile.
A sync stopped at an object to prune with `Prune=confirm` says "Waiting for
approval" and names it, with Approve prune in the action bar, in the error
color as what it lets go is deleted.
Once it ends the block says how: synced to which revision and in how
long, or what failed. A refresh says "Refreshing" until Argo CD has
removed its `argocd.argoproj.io/refresh` annotation or compared the app
again (`status.reconciledAt` later than before the request), then what it
found ("OutOfSync at 1a2b3c4", "Still Synced at 1a2b3c4"), or that it is
not done after 2 min; Refresh and Hard refresh turn meanwhile. The line
above the action bar says the same in a few words. A sync succeeds once
its objects are applied, before they work: the line goes on with the
health it leaves, "Synced to 1a2b3c4", then "· Progressing", then
"· Healthy" in green or "· Degraded" in red. That health is told once
Argo CD has compared the app after the sync (the app is watched up to
30 s for it): until then it is the one of before, and the line stays gray
at "Synced to 1a2b3c4". It turns only while the page follows the app.
Once the app has been healthy for 2 min the line keeps "Healthy": what
breaks the app later is told by its state, not put on the sync.

- **An AppProject** has its page, for argoproj.io/v1alpha1: its
  description, source repositories and the namespaces its apps may live
  in, its destinations, the kinds its apps may create in words ("May
  create only Namespace", "May create any namespaced kind except
  NetworkPolicy", as Argo CD reads its allow and deny lists: no
  cluster-scoped kind without an allow list, any namespaced kind without
  one), orphaned resources monitoring and how many signature keys its
  commits need. Its sync windows each say whether they are open now and
  for how long, or when they next open, computed on the device's clock in
  each window's time zone, with what they apply to and whether manual
  syncs run; the headline says when a deny window is open or all its
  allow windows are closed. Its apps follow, worst first (those naming
  it, beside it or in its source namespaces), then its roles with their
  description, policy count and groups; their tokens are never shown. The
  page reads the project in v1alpha1 whenever the cluster serves it, a
  newer version preferred or not; a project served only in a version
  Lookout does not know opens on the generic page, with a line saying so.
- **An ApplicationSet** tells the error Argo CD reports on it, its
  generators, project and strategy, and the apps it made with the state of
  each. One that syncs step by step (`RollingSync`) says the step it is at,
  what the next one waits for and the step of each app; an app in no step is
  synced by hand.

## Helm

The releases installed with the helm CLI or library, read from
what Helm stores: Secrets of type `helm.sh/release.v1` labelled
`owner=helm`, and ConfigMaps with the same label for `HELM_DRIVER=configmap`.
Helm is found when a metadata-only list with that label returns an object.

- **The list** comes from names and labels alone (`name`, `version`,
  `status`, `modifiedAt`), so no Secret data leaves the API server for it:
  one row per release with its latest revision, the failed first, then
  the ones stopped half way, then anything not deployed. A row shows a
  status only when it is not `deployed`. A text field narrows by name,
  namespace or status. The list is read every 5 min while shown, and on a
  pull.
- **A release's page** shows its status, revision and last change at once,
  from the same labels, and the history of its revisions with their
  status. The rest is in the payload of the latest revision (`data.release`:
  gzip of the release as JSON, in base64), read as one Secret when the
  page opens: chart name and version, app version, first and last
  deployment, description (for a failed release, a notice under the
  headline: "Revision 2 failed", Helm's reason under it from its cause on), the notes and
  the values. The objects the manifest names are on the Resources tab,
  one row each with what Lookout's search index holds of it: the problem
  it sees (a Deployment whose pods fail), or "Missing" for an object of a
  kind the index lists everywhere that is not in the cluster, in a
  namespace it holds objects of that kind in, when the index was read in
  this run after the release last changed (a Job or a Pod, which the
  cluster deletes by itself, is never missing); the
  Overview has a row when some need a look. An object
  opens its page where the cluster serves its kind, and is plain text
  where it does not. The page has the Overview, Resources and YAML tabs of
  an object page:
  the status is the headline, and the YAML tab is the manifest of the
  latest revision, with the find and copy of any YAML tab. It holds the
  Secrets the chart renders, so it is masked like the values until Show,
  and its copy is marked sensitive. A release is no Kubernetes object: no
  Events tab.
- **What a release changed**: for a day, and while the release is failed or
  stopped half way, the page has a "Changed" row with what the latest
  revision changed of the last one deployed before it: the chart with both
  versions, then the values given that differ by their path ("chart 1.4.0 →
  1.5.0 · image.tag · ingress"), as `--set` takes it. Names and never a
  value, nor the keys of a map of users, tokens, keys or secrets, which is
  named whole. That earlier revision is read once, behind the page's own reads,
  and the row is left out when it cannot be read or nothing differs.
- **An API the cluster dropped**: `helm upgrade` first builds the manifest
  it stored, and fails when the cluster no longer serves an API in it, as
  after an upgrade of Kubernetes, however right the new chart is. The page
  compares the manifest of a deployed release with the versions the cluster
  serves and says it in amber in place of "Deployed" ("The next upgrade
  fails: this cluster no longer serves policy/v1beta1
  PodDisruptionBudget."), with the command that rewrites the stored
  release to copy, Helm's `mapkubeapis` plugin. No command when an API is
  not one of Kubernetes, which the plugin does not know, nor for a release
  that Flux manages. A kind the cluster does not serve at any version is
  named only when Kubernetes dropped it whole (the `extensions` group,
  PodSecurityPolicy): another may be one the read of the kinds missed. The
  list says nothing of it, as it reads no manifest.
- **The history** fills in by itself with the chart and chart version each
  revision ran. Once the latest revision is read, the older ones are read
  one at a time from the newest, behind every read a screen or a person
  asked for. Helm writes one object per revision and never rewrites its
  chart, so an older revision is read once: its summary (chart name, chart
  version, app version, status) is kept for as long as the cluster's data
  is, and in an encrypted snapshot keyed by the name and uid of the object
  that stores it, so the page shows it at once when opened again or after
  a restart, without a read. Only the latest revision is read again, every
  5 min while its page is shown. A revision that cannot be read says why
  in its row and is tried again when the page is opened again. Summaries
  of revisions the cluster no longer lists are dropped, and "Clear cache"
  drops them all.
- **Values** are the ones given at install or upgrade (`helm get values`),
  as YAML. They may hold credentials, so they follow the rule of a
  Secret's values: masked until Show, with nothing to select before, and
  copied as sensitive content. A payload is kept in memory only: nothing
  of it goes to a snapshot or to disk but the summary of the history
  (values, notes and manifest never do), and the manifest, which may hold rendered
  Secrets, is never shown: only the kind, namespace and name of its
  objects are kept.
- **Access**: credentials that may list Secrets but not read them still
  get the list, and a release's page says that the Secret cannot be read
  in place of what it holds. Where Secrets cannot be listed at all, Helm
  shows on the cluster's page as "may not list Secrets", without a view,
  and releases kept in ConfigMaps still list when there are some.
- **Links**: a release whose objects carry the `helm.toolkit.fluxcd.io/name`
  label links to that Flux HelmRelease, and a HelmRelease that released
  links to its release (the storage namespace and release name of its
  status, else as helm-controller names them from the spec). An object
  Helm installed (the `meta.helm.sh/release-name` annotation) links to its
  release while Helm stores that release, from its owner banner when
  neither Argo CD nor Flux owns it: an object Argo CD adopted from a
  Helm install keeps the annotation, not the release, and links to its
  Argo CD app only. The release links to the Secret or ConfigMap that
  stores it, and the page of each Secret or ConfigMap that stores a
  revision links back to the release with a short chip, "helm" then the
  release and the revision ("homepage v3"): a chip, not the owner banner,
  since Helm's record of a
  release is not an object the release manages. The release's page tells
  the revisions; the chip opens it.
- **Read-only**: no rollback, no uninstall, no upgrade. Each of them is
  Helm's own logic (hooks, three-way merges, release records) that Lookout
  does not reproduce. The page gives the command instead, to copy: for a
  release that failed or stopped half way, `helm rollback` to the last
  revision that was deployed, right under what went wrong; for any
  earlier revision that was deployed, on a tap on its row. A release left
  pending says that Helm refuses every upgrade until this is undone, and a
  first install that never ended gives `helm uninstall`, as does an uninstall
  that never ended. Not for a
  release that Flux manages, which is reconciled from its HelmRelease.

## Rook Ceph

The Ceph view is the object page of a CephCluster, with
its Events and YAML tabs. With several, a chip per cluster under the
header (its namespace, a glyph when it is not healthy) chooses, and the
one that needs a look first shows: errors, warnings, then the healthy.
A health the operator has not checked for 10 minutes (and five of its own
intervals) is not taken for the health of now: Now says "Ceph not checked"
with when it last was, and so does the page. Both also tell the error of
Rook when it could not configure the cluster (`state: Error`), which Ceph's
own health does not show.
Now's tile reads that same cluster. A cluster shows its namespace and
version, its health only when that is not `HEALTH_OK`, its phase and
message while Rook is not done with it, and its health checks by what
they threaten (data out of reach, then lost copies and daemons, slow
operations, settings last). Capacity reads in fitting binary units (GiB,
TiB): used, total, free.
What a check asks for next is a `ceph` command: Ceph shell in the action
bar opens a shell in Rook's toolbox (the pod with `app=rook-ceph-tools` in
the cluster's namespace), and without one a line under the checks says that
it can be deployed. An integration gives its page such a shell with
`DesignedPart.shell`.

- **Placement groups**, with a metrics store in use that scrapes the
  Prometheus module of the ceph-mgr: how many there are, are active and
  are clean, then one line per state that is not the good one, worst
  first (inactive, down, incomplete, stale, inconsistent; then degraded,
  undersized; then peering, recovering, backfilling, remapped), the
  recovery rate in objects and bytes per second, and the objects
  degraded, misplaced and unfound. One query reads it all
  (`ceph_pg_*`, `ceph_osd_up`, `ceph_osd_in`, `ceph_osd_stat_bytes`,
  `ceph_osd_stat_bytes_used`, `ceph_pool_*`,
  `ceph_num_objects_*`); series are matched to a cluster by their
  `namespace` label, and a single cluster takes them whatever their
  labels. Without a store the section says so in a line, and the health
  checks carry what the CephCluster reports; a store without Ceph series
  says that the ceph-mgr is not scraped.
- **OSDs**: how many are up, then one row each, the ones that are down
  first. A row names the OSD, its machine and device class, and says why
  it is down as far as Rook's pods tell: its node is not ready, its pod
  is being deleted, cannot be scheduled (and why no node takes it),
  fails (CrashLoopBackOff), has not started or is not ready, or its
  Deployment is scaled to 0 or has no pod. The metrics add what the pods
  cannot: an OSD Ceph counts down while its pod runs, and one that is
  out, and how full each one is (amber from 85 %, where Ceph warns by
  default; those come after the ones that are down, the fullest first).
  A row opens the machine when its node is the reason, else the OSD's pod,
  or its Deployment when it has none.
  Past 12 OSDs, the ones without trouble wait behind a row.
- **Block pools, filesystems, object stores**: a row each with its layout
  ("3 replicas · host · ssd", "Erasure coding 2+1"), what it stores when
  the metrics tell, and its phase as a pill only when it is not Ready.
  A row opens the object's page: its phase as the headline, what Rook
  says is wrong under it (its message or its failing condition), a link
  to its cluster, its spec
  (replication or erasure coding, failure domain, device class, CRUSH
  root, quota, compression, mirroring, other parameters; the metadata
  and data pools and the metadata servers of a filesystem; the pools,
  gateway and endpoints of an object store), the usage of each Ceph pool
  behind it (stored, free, how full, objects, and its placement groups
  when some are not active and clean), the StorageClasses that provision
  from it (RBD by `pool` or `dataPool`, CephFS by `fsName`, buckets by
  `objectStoreName`), each opening its page, then the conditions,
  labels and annotations of every object page. The usage and the
  StorageClasses are each a read of their own with their own line of
  state.
