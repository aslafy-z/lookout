# Features in detail

What each part of Lookout does today. The [README](../README.md) has the
short list.

## Screens

Tabs: Now, Machines, Events, Browse, swiped between like every tabbed view (an
object's tabs). Settings sits behind the gear on Now. A magnifier at the top
right of Now, Machines and Events (in the rail, under the cluster, on a large
screen) opens Browse ready to type. Back from another tab
returns to Now; Back from Now leaves the app.
On a tablet, an unfolded foldable or any window that large, a list keeps
the left pane while what it opens shows on the right, split on the fold
where there is one, and no pane is ever empty: each list shows its first
row's page until another is opened. From 880 dp of width the bar is a rail
with the cluster at its top and Settings at its foot. A log opens beside
the list, which narrows by itself to a name and a line under it a row
(the kind in Search, a problem as its glyph);
with 1000 dp of height under the tabs it docks under both panes instead,
its header one row that drags it, and stays while they change. The divider
drags between four widths; on a fold its handle keeps a gutter of the
page beside it, and a sheet opens in the half that asked. Another cluster
closes the pages still open (a shell open beside the list asks first, as
before a row, a tab or Settings closes it): until its lists have read, they and the pane
beside them show their skeleton or the page each list offered when that
cluster was last in use. The rules are in [ui.md](ui.md), "Large
screens". A phone, also on its side, keeps one page at a time.
The cluster pill on Now, or a tap on the Now tab while it shows, opens the
cluster sheet (beside a page, a menu by the pill): a tap on a cluster puts it in use and
closes the sheet, its pencil opens its page without switching, and "Add a
cluster" opens Settings, where clusters are added; there too, the radio of a cluster puts it in use and
the rest of its row opens its page. Every
screen keeps its last data per cluster in memory: opened again it shows at
once and refreshes behind, after 30 s or when pulled down. Now and Machines
fill in part by part as calls answer.
While a page is brought up to date (a pull, Refresh, the read that follows
a change such as a Restart, a Scale or a cordon, or a page opened again on
data older than its poll), a thin gray line runs along its top until the
reads it shows have answered; routine polls show nothing, and a read that
answers within half a second after it was not asked for shows nothing
either. Each pane of two has its own.
Now and Events also keep their last state on disk, encrypted, so a cold start
opens on it, marked with the time it was read, while fresh data loads. On Now,
what was not read again yet stands on a skeleton from the first frame, with
all its words, figures and glyphs, until its own source answers; the same
after more than two minutes away.
While the nodes or pods fail to be read, Now never tells what it shows as
current: the headline is dimmed and a strip under it says "Data from
14:02" (the time of the snapshot, or of the last read of this run), how
long ago, and why, with what helps (see "Notices" in `docs/ui.md`). Once the
cluster answers again, every list that failed with it is read again at
once, and what the snapshot held of a part not read again since (nearly
full volumes, from the kubelets, say) goes until that part's read answers.

- **Now**: what needs a person in the selected cluster, polled every 30 s
  (the pods every minute from 2000 of them and every 2 min from 5000, the
  Argo CD apps the same from 100 and 250; an app that syncs is followed
  all the while):
  failing workloads (the first one told in full: what is wrong, when the
  kubelet tries again, the last log line or, for a container that cannot
  start, what the kubelet says, how the last run ended and after how long,
  and the Argo CD app that lists the workload among its resources as a line
  that opens the app), CronJobs with failed runs (one
  item per CronJob, with the count of failed runs and the last failure, not
  one per Job; a failed pod is no item once its Job completed on another
  try, or once a later run of its CronJob completed, nor is it failing in
  Search or counted by the pods tile), NotReady nodes, pods the scheduler cannot place, Argo CD
  apps that are degraded, missing or out of sync, or that Argo CD reports an
  error on (a ComparisonError, SyncError or InvalidSpecError condition,
  with its message; such an app may be neither out of sync nor unhealthy,
  and fails only when it is also degraded or missing), Argo CD apps whose
  health is Unknown (not in the first 2 min of an app that dates its
  creation), Ceph health (an item per CephCluster, named when the cluster
  has several),
  cert-manager Certificates that are not Ready,
  expired, or within 7 days of their end with their renewal overdue, and
  CloudNativePG clusters without a primary or short of ready instances,
  whose WAL has not been archived for over 10 min, or whose last backup
  failed (as the status tells it of backups set in the cluster itself).
  With the Vertical Pod Autoscaler found, a workload with a container
  OOMKilled in the last hour whose memory limit, or else request, is below
  the target of the VPA that sizes it: one item per workload, naming the
  container, what it had and the target, opening the VPA (a workload
  without a VPA has no such item).
  With Karpenter found, a tile counts its NodePools that can launch (Ready
  and under their limits) of all, amber while a pool or a NodeClaim has an
  item; it opens that pool when one alone is flagged, else the NodePools in
  Search, whose rows say "At its limits" or "Not ready". With Cluster
  Autoscaler found by its status, a tile counts its node groups healthy and
  not in backoff of all ("5/5 node groups"; its state in the page's words,
  "Healthy", "Not reporting", when it has no group), amber while it has an
  item, opening its page. The tiles of the integrations
  stand three to a row, as many rows as they need.
  With Karpenter found, its NodePools that launch no node (at 95 % of a
  limit, or not Ready: a NodeClass not ready, a spec not valid), only while pods wait for a node, with how many wait;
  and its NodeClaims stuck before they are ready: a launch failing for over
  2 min, a node not joined 10 min after the launch, a node not finished
  starting 10 min after it joined, each with what Karpenter says. With
  Cluster Autoscaler found by its status, the autoscaler when it is
  Unhealthy (it stops scaling) or silent (its status not written for
  10 min: it does not run, a red item), and each node group in backoff with
  the cloud's error. A pod the scheduler cannot place carries what a node
  autoscaler said last about it: Cluster Autoscaler adding nodes (the group
  and its size) or not, and why (a group at its maximum size, a selector no
  group matches, the cluster at its maximum), Karpenter making room on a
  NodeClaim or refusing with its reason. A failing, not ready, stuck
  starting or stuck terminating workload whose pods sit on a node Karpenter
  (`karpenter.sh/disrupted`) or Cluster Autoscaler
  (`ToBeDeletedByClusterAutoscaler`) is taking away says so in a calm line:
  the failure may be the drain.
  It lists the scrapes of the Prometheus and VictoriaMetrics operators (ServiceMonitor,
  PodMonitor, Probe, ScrapeConfig, VMServiceScrape, VMPodScrape, VMNodeScrape,
  VMProbe, VMScrapeConfig) with targets down, from the `/api/v1/targets` of
  every Prometheus, Prometheus agent and vmagent the operators run, one item
  per object with how many are down and the last error in plain words
  ("Nothing listens on that port."), failing when all are; or whose selector
  picks no Service, Pod or Node, past 5 minutes after its creation. A scrape
  the VictoriaMetrics operator converted from a Prometheus operator object
  shows on that object's item, and an alert about a Service or Pod a down
  target scrapes (TargetDown names the Service) is one more line on it.
  It lists each admission webhook configuration with webhooks whose
  Service has no ready endpoint for 5 minutes or more (a one-replica
  webhook restarting is not listed), from the same read as the Admission
  tab, every 2 min: one item per configuration saying what becomes of the
  writes and naming the Services down, then its kind, failing when one of
  them fails closed (every write it catches fails, whatever object it is;
  the Services of the ones down that fail open are one more line) and
  amber when they all fail open (writes go through unchecked), opening the
  configuration's page, which lists the webhooks. A
  webhook called by URL or through an ExternalName, or whose endpoint
  slices could not be read, is not listed. The widget's background read
  reads them too, and counts the 5 minutes from one read to the next (from
  a read over 3 h old it starts again); a failed read keeps the last.
  With an Alertmanager in use it lists the alerts that page: firing with a
  severity of `critical` or `page`, neither silenced nor inhibited, one item
  per alert name with the count of its instances, opening the alert's page
  (the alert list when several fire). An alert that names an object already
  listed (a pod or its workload, a node, a claim) is not an item of its own:
  it shows as one more line on that object's card, "Alert X firing".
  Warnings and the other severities stay behind the alerts tile, which
  counts every firing alert but those of severity `none`: the Watchdog of
  kube-prometheus-stack always fires, by design, and its InfoInhibitor
  serves inhibit rules. An alert another cluster sends to the same
  Alertmanager counts for nothing here (see Alerts).
  With vmalert, the ruler of Mimir or a Prometheus found, the `/api/v1/rules` of each (of a
  Prometheus that is off next to a store too, when it answers) says whether the
  alerting rules evaluate: rules that fail, or a rule engine that does not
  answer, make one item "Alerts not evaluated" with the first error, so a
  count of zero alerts is not read as all clear.
  It also lists what is wrong without failing yet, each only past a delay so
  that work under way stays out:
  - nodes under MemoryPressure, DiskPressure or PIDPressure, one item per
    node with every pressure it reports;
  - nodes cordoned for over 1 h, dated by the unschedulable taint or, without
    a time on it, by when `spec.unschedulable` was written (managed fields).
    A cordon the cluster does not date is not listed, nor is a node already
    listed as NotReady or under pressure;
  - pods on a node for over 10 min whose containers have not started
    (ContainerCreating, Init), one item per workload, with the last warning
    event of one of them (FailedAttachVolume, FailedMount);
  - pods running but not ready for over 10 min (since their Ready condition
    turned false), one item per workload, with the last warning event of one
    of them (a failed readiness probe, say);
  - pods still there 10 min after the end of their grace period (stuck
    Terminating, a finalizer or a dead node), one item per workload;
  - Deployments, StatefulSets, DaemonSets and ReplicaSets of their own (no
    Deployment owns them) short of available pods while
    none of their pods is in trouble (failing, waiting, not ready, being
    deleted: such a pod has its own item), with what the cluster says keeps
    them short, in one line: a Deployment whose ReplicaSet fails to create
    pods (ReplicaFailure: a quota exceeded, an admission webhook that
    denies, a missing ServiceAccount) for over 5 min or whose rollout is
    past its deadline (ProgressDeadlineExceeded), a StatefulSet, a
    DaemonSet or a ReplicaSet by its last warning event, begun over 5 min
    ago and seen in the last 30 min. None available is red, fewer than wanted amber; the
    item opens the workload. The counts come from the Table view of the
    four kinds, read every 2 min while Now shows, and the conditions of a
    short Deployment from the Deployment itself;
  - PersistentVolumeClaims Pending for over 5 min, with the StorageClass
    they ask for and whether the cluster has it. A claim of a class that
    binds at the first consumer is listed only once a pod that mounts it
    has a node: until then it waits as planned;
  - claims whose volume is 85 % full or more (amber), 95 % or more of its
    bytes or of its inodes (red), as the kubelets measure them: one item per
    claim with its namespace, the fill, used of capacity, and the pods that
    mount it, opening the claim. The fill is read from each ready node's
    `stats/summary` through the API server (`nodes/proxy`, get; an admin
    kubeconfig has it), the same read as the claim's page, every 5 min
    while Now shows and not on a pull, and not at all while no claim is
    bound. Credentials refused that access list nothing, without a line. A
    volume whose filesystem is over twice its claim (a local path or a host
    path, which lives on the node's disk) is left out: its fill is the
    node's disk, which the node tells as DiskPressure. The home-screen
    widget does not count these items: it does not read the kubelets;
  - Argo CD apps Progressing for over 30 min, since when their health
    changed (`status.health.lastTransitionTime`, Argo CD 2.14 and later).
    Without it only a sync that still runs dates the app, by its start
    (`status.operationState.startedAt`): a sync that ended says nothing of
    an app that turned Progressing later, so such an app is not listed;
  - Argo CD apps whose sync has run for over 30 min, whatever their
    health ("Sync running for 2 h"): it waits on something that does not
    come, a hook that hangs or a resource that never turns healthy. Within
    those 30 min, an app out of sync or missing what its sync has not
    created yet is no item: it is under way;
  - with Flux found: Kustomizations and HelmReleases whose reconciliation
    failed (Ready is False, not in their first 5 min), and which stay
    listed while the controller tries again after a failure ("Last attempt
    failed (HealthCheckFailed), trying again"): it says Reconciling at the
    start of every try, for as long as the health checks take. So are the
    sources (GitRepository, OCIRepository, Bucket, HelmRepository,
    HelmChart) that fail, one item each: what they feed stays Ready at the
    old revision. A HelmChart is not listed beside its HelmRelease or the
    source it is read from. It is one item by cause: it says how many objects
    wait for it ("12 objects wait for it"), through `dependsOn`, or for a
    source through what is made from it, and a Kustomization or HelmRelease
    that stopped at a failing source has no item of its own. And the ones
    suspended for over 24 h, dated by when `spec.suspend` was written (managed
    fields; not listed when they do not tell);
  - with Velero found: the backups that failed or partly failed in the last
    day, one item per schedule that made them (with how many and the last
    failure; a schedule whose later backup completed has healed and is not
    listed), and a backup made by hand on its own; schedules Velero cannot
    read; schedules with no backup for two of their periods (the longest
    gap between two runs of the cron, counted from the last backup, or from
    the schedule's creation when it made none; not while paused); schedules
    whose last backup failed over a day ago, which no failure of the day
    tells any more (a weekly schedule); BackupStorageLocations Velero
    reports Unavailable, with its message (not in their first 5 min);
    restores that failed in the last day, and the ones still running after
    6 h. An item opens the schedule (its backups worst first), the backup,
    the location or the restore;
  - with Kopiur found: the snapshots that failed in the last day, one item
    per SnapshotSchedule that made them, or per policy for the ones made by
    hand (with how many and why the last one failed: its failure, else the
    condition that names it, such as a hook; a later snapshot that
    succeeded heals the group); snapshots pending for over 15 min with
    Kopiur's reason (a missing claim, missing credentials; left out when
    their repository is listed already); Repositories and
    ClusterRepositories that failed, are degraded, or did not come up
    within 15 min, with Kopiur's message (not while suspended); schedules
    Kopiur stalled, and schedules whose next run, as Kopiur wrote it, is
    over 30 min past (not while suspended); restores that failed in the
    last day, that wait on something for over 15 min, or that run for over
    6 h; Maintenances whose quick or full pass failed on its last runs;
  - with Crossplane found: composites of any kind that are not synced or not
    ready for over 5 min, with what Crossplane says, the ones paused for
    over 24 h, and providers, functions and configurations that are not
    installed or healthy. The definitions name the kinds that are listed. A
    managed resource that no composite made is not told here;
  - with Helm found: releases whose latest revision failed, and the ones in
    a pending status (install, upgrade, rollback) for over 10 min, dated by
    the `modifiedAt` label of the revision: Helm was interrupted. An item
    opens the release. A release with the namespace and name of a Flux
    HelmRelease already listed is told by that item alone;
  - with a talosconfig paired: Talos machines with a service that is not
    healthy (the read per machine that Machines makes, shared with it,
    every 5 min while shown and not on a pull), and etcd when it raises an
    alarm (NOSPACE, CORRUPT; one call to a control plane) or when its voting
    members leave no margin: two, or one where the cluster has several
    control planes. A cluster built on one control plane is not listed for
    it;
  - with a talosconfig paired, from the health each machine reports (the
    reads Machines makes, shared with it, every 5 min while shown and not on
    a pull): a machine whose clock is not in sync for over 5 min (a machine
    told not to sync, a container, is left out), a machine out of the
    `running` stage for over 10 min, dated by when its MachineStatus last
    changed, and Talos versions that differ while nothing is being upgraded:
    every machine runs, none has an upgrade staged, and none changed state in
    the last 30 min. The versions item opens the Version resource of every
    machine; three machines stuck in the same stage, or with a clock out of
    sync, show as one entry;
  - the client certificate of the kubeconfig in its last 14 days (amber),
    or once it has ended (red: the API server answers 401 to it), read from
    the stored kubeconfig and not from the cluster, so it shows whatever the
    reads answer. It opens the cluster page.
  When the nodes or the pods cannot be read and nothing was read before,
  the headline says "Cluster not read" (not "Checking…") and a notice under
  it says why: a short title ("Connection timed out", "Credentials
  refused"), one plain sentence with the next step, the server's own words
  under Technical details, and what helps (Retry while the way or the
  server fails, Cluster settings or Sign in when a person has to mend the
  credentials). The words are the same wherever a read fails (Machines,
  Events, Search, an object's page, logs, a machine's page, the widget):
  the device is offline, the server's
  name does not resolve (a VPN that is off), nothing answers at its
  address, no answer in time, the server's certificate is not trusted, is
  for another name or has expired, the server refused the client
  certificate, the kubeconfig's client certificate has ended, the cluster
  refused the sign-in (OpenID Connect, a cloud) or the credentials of the
  kubeconfig, Talos refused the talosconfig, the credentials may connect
  but not read this (403), or the API server answers 5xx. A failure of no
  such kind keeps its own words. When the cluster page shows beside the list
  it says why, and Now keeps the headline alone. Talos calls are put in
  the same kinds (UNAUTHENTICATED, PERMISSION_DENIED, UNAVAILABLE,
  DEADLINE_EXCEEDED, and the network failures under them); a machine row
  on Machines says "Talos API not answering" when it is silent, and the
  sentence of its kind when it answered and refused.
  Three or more items in the same trouble (workloads that keep crashing,
  that cannot pull their image, CronJobs with failed runs, NotReady nodes,
  apps out of sync, ...) show as one entry with their count and namespaces,
  as bad as the worst of them; a tap opens it in place on each item. An
  Argo CD app has one item, told by its worst trouble: degraded or missing,
  then out of sync, then the type of the error Argo CD reports (apps with a
  ComparisonError go together, apart from those with a SyncError), then
  health Unknown, then Progressing for long. The
  snooze button on the right edge of an item sets it aside for 1 h, 8 h,
  24 h, or until its trouble or its severity changes (a crash loop that
  becomes a pull failure, an app that goes from out of sync to degraded or
  from one error to another);
  on a group it snoozes every item of the group. Every item, every group
  and the items of an open group are flat rows with hairlines between them.
  A tap on the log line of the first failing workload, or on its Logs, opens
  the log. A snoozed item leaves the
  list and the count, and the "N snoozed" line at the end of the list opens
  them, each with Unsnooze. Snoozes are kept on the device per cluster, by
  kind, namespace, name and kind of trouble, and dropped once they end; an
  "until it changes" one holds while its item is not listed. An alert is
  snoozed by its name, every instance with it, and an alert told on an
  object's item is set aside with that item; another critical alert that
  starts on it brings the item back, whatever it was snoozed for. Tiles for nodes, pods and firing alerts (red when
  some are critical, saying how many; or warnings when no Alertmanager is found; the pods tile counts the pods
  running of those that are to run, a Completed pod in neither, nor one its
  ReplicaSet replaced, and opens the failing ones in Search when there are
  some, else every pod), then one per integration in use,
  each opening its view: Argo CD apps synced, Ceph health and fill, etcd
  members, Helm releases deployed (the Argo CD tile is amber only while an
  app has an item). Now lists no event: the warnings tile and the Events tab open
  them. After the items, whatever the headline says, Now lists the Argo CD
  apps with a sync asked, running or terminating, and the apps Progressing
  within 30 min, as gray rows in no count and without a snooze: how far the
  sync is (its hooks, how many resources are synced, its wave) and for how
  long, the time moving each second; three or more under way the same way
  make one row ("3 Argo CD apps syncing"). Each app under way is watched on
  its own while Now or the list of apps shows (eight at most), the rest of
  the list read every 30 s. A sync that ends leaves the list; one that fails
  or lasts past 30 min becomes an item. The list of Argo CD apps tells the
  same on each row, under the name, and its "In progress" chip keeps the
  apps with an operation under way or Progressing. While nothing needs a person ("Nothing needs you"), the room under
  the tiles tells what comes next, from the lists Now reads, in two
  sections of at most five lines, six for both, each line opening the page of what it
  names: "Coming up" (the soonest first; cert-manager Certificates that end within 30 days and
  are not an item, with when cert-manager plans to renew them; the
  kubeconfig's client certificate from 30 days before its end, until it is
  an item at 14; claims whose volume is 70 % full or more, until they are
  an item at 85 %; the CronJobs that run within the hour, suspended ones
  aside, with in how long and at what time, from their schedule (five
  fields or a macro such as `@hourly`) and their time zone, UTC when they
  name none; the next backup of each Velero Schedule within the hour, by
  Velero's own rule: the first time of its cron after its last backup,
  `@every` counted from that backup, paused ones aside); the next snapshot
  of each Kopiur SnapshotSchedule within the hour, at the time Kopiur wrote
  in its status (jitter included), suspended ones aside) and "Changed lately" (the last sync of each Argo CD app
  and the latest deployed revision of each Helm release, within 7 days, the
  newest first). A section with nothing to tell is not shown, and both go
  as soon as an item is listed.
- **Home-screen widget**: what needs you in one or several clusters, with
  the time it was read ("As of Mon 14:02", the weekday because the time
  alone would read as today). While a widget is on the home screen,
  Lookout reads its clusters in the background, the one exception to
  reading nothing in the background: every 30 min by default (15 min,
  1 h, 2 h or off in the setup, for every widget), on any network or on
  Wi-Fi only, never while the battery is low, and later when Android defers
  it (Doze, app standby). Each read asks what Now needs for its list, once:
  nodes, pods, Jobs, claims, warning events and the integrations Now
  lists (alerts, Argo CD, Ceph, certificates, CloudNativePG, Flux,
  Karpenter, Cluster Autoscaler, Helm); the warning events alone tell
  nothing of Cluster Autoscaler's words on a pod, which are Normal events;
  no watch, no log, no metric, and no Talos call: Talos and etcd items stay
  as Now last saw them. It saves the same encrypted snapshot Now saves, so
  the app opens on it. The widget is also drawn again whenever Now saves,
  a snooze changes, a cluster is put in use or removed, or the app lock
  turns. Removing the last widget stops the reads.
  A cluster that does not answer keeps its last state with its age, Now's
  stale icon in the tone of the cause, and the title Now gives the failure
  ("As of Mon 14:02 · Connection timed out", "· Signed out", "· Credentials
  refused", "· Access denied"); one never read says "Cluster not read" and
  the title under it, with where to go ("Credentials refused. Open Lookout
  to see why."). It is asked less often after each failure (up
  to every 4 h); a lapsed sign-in and refused credentials are asked at the
  longest wait, as only the person can end them, in the app. Once the app
  read the cluster itself, that failure is over: the widget says no more of
  it, and the next run asks as usual. A list that fails (events, claims,
  Jobs, the workloads short of pods, an integration) does not fail the
  read: it keeps what the last one said.
  A widget whose chosen clusters were all removed says "Cluster removed",
  and how to choose another.
  Each cluster is drawn as soon as its own read ends; one that is slow to
  answer (a read gives up after 60 s), when the widget is drawn meanwhile
  for another, is told as Now tells a read under way: "As of Mon 14:02 ·
  refreshing…", "prod 3, refreshing…" on the line of several, or
  "Checking…" for one never read. A run stopped on the
  way (Android stops it when the network goes) draws once more.
  Several clusters (all of them, or a chosen few, in the setup) make one
  report: the headline counts every item, a line gives each cluster's
  count (or why it was not read), and the items are mixed worst first,
  each cluster in turn within a severity, tagged with their cluster.
  Sizes: small (the count, the worst item, the cluster), medium (the three
  worst items with their glyph, kind and namespace, five when it is a row
  taller) and large (the tiles for nodes, pods and alerts, red when some are critical, or one tile per
  cluster, and five items). A tap opens Now; a tap on an item opens that
  item's page through its `lookout://` link, so the app lock asks first
  when it is on, and an item of another cluster than the one in use asks
  to switch. Light and dark follow the device, in Lookout's own colors.
  Its setup opens when it is placed (later, from a long press on it); each
  choice is kept as it is made, with no Done to press. It picks the clusters: the one in use (the default), all, or
  some. The snapshots stay encrypted on the device and are decrypted only
  to draw the widget. **With the app lock on, the widget shows counts and
  cluster names only, never the name of an object**, since a home screen
  is seen without the unlock. The setup can show names anyway; turning
  that on asks for the unlock, and the setup itself waits behind the lock.
- **Search**: indexes object names of the common kinds with metadata-only
  lists (pods whole, for their machine and problem; the first time, a list that
  has not answered after 10 s is named under the field and the others are
  searched without it), then matches as you type
  (`ns:`, `on:machine`, `pool:name`, `is:failing`, `deploy/name`, `app=x`, a
  pasted `kubectl` line). Of a kubectl line, the kind, the name, `-n`, `-l`
  with its labels and `kind/name` count; its verb, its other flags with
  their values and what follows `--` or a pipe do not (the pattern of a
  `grep` over a list of names does). Among other words a verb is a
  word (`logs` finds `victoria-logs-0`). When nothing holds what was typed,
  the closest names are listed, under a line that says so: one mistake from
  4 letters and two from 8 (a letter wrong, missing or too many, or two
  swapped), never on a digit; `ns:`, `on:` and `pool:` complete the same way. A bare word that names a kind before
  others (`node exporter`) lists the objects of that kind first, then every
  object whose name holds all the words. `pool:batch` lists the nodes of that pool, as
  Machines groups them, and is offered where a node has one, never beside
  `ns:`, `on:` or `is:failing`, which find nothing in it. `of:deploy/web` lists what that object owns, following
  owner references at any depth (its ReplicaSets and their pods;
  `of:cronjob/backup` gives the Jobs and their pods), and narrows with
  `kind:` (`kind:pod of:deploy/web`); the owner is looked up in every
  namespace, or in the one of `ns:`. `uses:pvc/data` lists the pods that
  read that ConfigMap, Secret or claim, through volumes, projected volumes,
  env, envFrom and image pull secrets, from the pod specs of its namespace,
  read while such a search shows. `is:failing` keeps the pods with a
  problem, the workloads of those pods, and the workloads Now lists as
  short of pods with no pod to blame (their counts and the warning events
  are read while such a search shows). An owner or an object the cluster
  does not have lists nothing and says so. ReplicaSets are indexed for
  `of:` and show only where a search asks for them (`of:`, `kind:rs`, or
  `is:failing` for a ReplicaSet of its own that fails). `ns:`, `on:`,
  `pool:`, `kind:`, `of:` and `uses:` complete from the cluster, in a bar above the
  keyboard. For `ns:`, `on:` and `pool:` the page itself lists the values to
  pick instead of the bar, those that start with what is typed first, each
  with the count of what the rest of the query finds in it; a whole name lists
  what it finds. What the person opened at least twice of late comes before the
  names that hold the text the same way (the text itself, a name that starts
  with it, one that holds it), never before a better match, and up to three
  namespaces or machines used that way lead their list. A list with no text
  keeps its order. The count stays on the device, by cluster, halves every
  two weeks, and is read as a query is typed: a page opened from a list does
  not move its rows. Otherwise the bar offers the filters, the ones the word being
  typed starts first (`n` puts `ns:` first). What is picked takes the place
  of that word (`kin` then `kind:` gives `kind:`, `ns:mon` then
  `ns:monitoring` gives `ns:monitoring`); a filter the word does not start
  goes after it. A label, `key=value`, completes from those the found
  objects carry: the keys the word starts, by their domain
  (`app.kubernetes`) or by what follows it (`inst`), then the values of the
  key, the most common first, in the namespace or of the kind the query
  already names. Not offered: the keys that name one object or one revision
  (`pod-template-hash`, `controller-uid`, one with a value of its own on
  each object); typed by hand, they filter like the others. The arrow at the end of a machine or a namespace found
  searches in it (`on:<machine>`, `ns:<namespace>`) in place of the query,
  which Back gives again. A finished `key:value` is followed by a space, a bare
  `kind:` is not. An empty search is the Browse page: the namespaces on one
  line that scrolls sideways ("See all (N)" unfolds it; a long press on one
  pins it to Now or takes the pin off), the pinned then the
  recent objects on another, then every indexed kind by what it is for (Workloads, Network, Configuration, Storage,
  Cluster, Access, Integrations), Pod and Deployment first, by its own name
  with its count and how many of its objects have a problem, one tap from
  its list; the integrations end with their screens (Argo CD apps, Ceph,
  Helm releases, alerts, node pools, Cluster Autoscaler, etcd), for those
  found and on; then the other kinds by name, those without a row first, and
  the Talos types. The keyboard
  waits for a tap on the field or the magnifier, and the page keeps its
  order while it is up. Back goes from
  a list to the kinds, then to Now. A row of
  objects, found, pinned or recent, starts with its kind (`deploy`,
  `applic.`, `vpa`; the rule is in `docs/ui.md`) and has its namespace
  under the name. The header of the namespaces and of the recent objects
  offers "See all (N)" and "Show fewer"; a list of one
  kind says the namespace at the end of each line, or under a name too long
  for it, and one of a namespace leaves it out. Over the matches, one chip per kind with its count: a tap
  writes `kind:` into the query (or replaces it), "All" takes it out. The
  clear button in the field goes back to the browse page. Every other kind the cluster serves, CRDs included, comes from
  API discovery (two calls with aggregated discovery, however many CRDs):
  typing `kind:` lists the matching kinds, and the objects of a custom kind, or
  of one of Kubernetes the index leaves out (PersistentVolume,
  ServiceAccount, ResourceQuota, LimitRange), are read only while a search
  shows them. A kind is named by its name, its plural or a short name the
  cluster gives it. A search of one word that names a
  custom kind (`cephcluster`, `certs`) lists its objects first, then the
  names that match. The objects of the integrations Now follows are indexed
  by name: the apps and app sets of Argo CD, certificates, CloudNativePG
  clusters, Flux's Kustomizations, HelmReleases and sources, Ceph's clusters,
  pools, filesystems and object stores, and the kinds of Velero and Kopiur.
  Helm releases, which are no API kind, are indexed from
  their own list while Helm is found and on, under the kind `Release`:
  `helm` or `release` as a kind word (`helm shop`, `kind:release`), or alone
  to list them all first. With a talosconfig paired, the resource types of
  the Talos machines are found too. They live on the machines, not in the
  API server, so a row names a type, never one resource: "Talos" where an
  object has its kind, the type, its group, and it opens that type on every
  machine. A word that names a type as `talosctl` reads it (`machinestatus`,
  `members`, an alias) lists it first; three letters or more list the types
  they start or hold after the objects, under a "Talos" header, five at
  most, then "N more Talos types". A type is a kind like the others:
  `kind:service` lists the Services, then the Talos type of that name.
  `is:talos` keeps the types, the ones worth a shortcut first, and
  `is:kubernetes` the objects; the bar above the keyboard offers both where a
  search finds some of each. In an `is:talos` search the `kind:` or the first
  word names the type, and the words left (`is:talos kind:links eth0`) go to
  the view it opens as its value filter, which is how a resource is found by
  its id. `talos:links` is read as `is:talos kind:links`. Typing `kind:` with
  some letters lists the Talos types after the kinds. Search asks the Talos API for the types
  (one call to the endpoint, kept and shared with the other Talos screens)
  only while the text may name one: a single word with no filter, a `kind:`
  or `is:talos`. It reads no machine: the resources are read by the view a
  row opens. The types Lookout never reads are never listed; an `is:talos`
  search that finds nothing counts them. A search that finds nothing says
  that Talos resources are found by type and links to them. Any kind opens, with a generic page
  (its Ready condition or phase, labels, events, YAML) where Lookout has no
  page of its own. Recent and pinned objects per cluster. Pins also show on
  Now, under the tiles, with the kind in short and a state each: red or
  amber as the worst item Now lists about the object (for a namespace, about
  anything in it), a gray dot when there is none, no mark for a kind Now does
  not watch, such as a Secret. One the cluster no longer has says "Gone",
  whatever its kind: each is asked for by its name, every 2 min while Now
  shows, and a read that is refused or fails says nothing. They take two lines at most; a last chip
  counts the others, with the worst of their states, and opens Browse.
- **Made by Crossplane**: an object a composition made names its composite
  in its owner banner ("Owned by PostgresInstance shop-db. Live edits get
  reverted."), which opens it, whatever kinds the cluster composes. One the
  composition made itself says so by its label and its controller. One made
  through an Object of provider-kubernetes carries no owner: its field
  manager (`provider-kubernetes/<Object>`) names that Object, read once when
  the page opens, and its controller is the composite; an Object nobody
  composed is named itself. An Argo CD or Flux mark on the object comes
  first.
- **Crossplane**: the page of a composite of any kind, told by its shape
  (`spec.crossplane`, or `compositionRef` and `resourceRefs` before
  Crossplane 2). Its headline is Ready, Not ready, Not synced or Paused,
  with what Crossplane says of the first condition that does not hold; not
  ready for less than 5 min is work under way. Its Resources tab lists what
  it is made of, each part read for its own state, the ones that hold it back
  first with their message, then what those parts own in turn (a
  Deployment's pods). An Object of provider-kubernetes shows as what it holds
  and opens it; while it could not apply it, the Object opens. A part that is
  not in the cluster is Missing. A chip opens the Composition, and Details
  tell the revision and whether the composite follows new ones. A claim
  links to its composite. The page of a managed resource (a bucket, a role)
  has the same states, its name outside the cluster, its provider config and
  what Crossplane may do to it when that is not everything; an Object links
  to what it holds, and the values of a Secret in it are masked. A
  Composition lists its steps and their functions, a definition the kinds it
  makes, and a Provider, Function or Configuration its version, its health
  and its revision.
- **Objects**: a page per kind, with its numbers as tiles and its own list
  (what the headline says is not a tile too: how many pods of a workload
  are ready, a claim's "Bound"; during a surge the headline says no more
  ready than wanted, "4 of 4 ready", and the rollout block tells the new
  pods from the old):
  workloads (strategy, containers with images and resources, and their
  rollout, see "A rollout, live" below), ReplicaSets (pods available, the
  Deployment revision they hold, containers; no strategy, they roll nothing
  out), Pods
  (containers ready in the headline, its sidecars counted with them as
  Kubernetes counts them, "2 of 2 containers ready", and plain init
  containers left out; under it what is wrong: the reason a
  container fails, or for a pod that does not start or is not ready the
  scheduler's message or its last warning event, "FailedMount: ..."; a pod
  being deleted says in its headline for how long, counted from the
  request as on Now, and, once its grace period is over, which finalizers
  hold it, with the amber glyph once Now lists it as stuck, and no line
  under it; one a ReplicaSet replaced (its node shut down or evicted it, its
  phase is Failed) says why it ended and is no trouble of its workload, of
  Now or of a machine: its row comes last on the workload's page, in gray,
  "Stopped by a node shutdown · Fri 21:00", with no glyph; an init
  container or a sidecar that fails is the pod's problem as a regular
  container is, here and on every list of pods; its containers, init containers and sidecars
  first, one row each with its state, restarts and how its last run ended
  (a container that ended in error because its pod was asked to go reads
  Stopped, in gray: the deletion stopped it, whatever its exit code; one of
  a pod that never restarts its containers counts only when it ended within
  a minute of the deletion),
  a tap unfolding the full image and ports, Logs on any
  container that ran (the run that ended when it waits to start again),
  init containers included, and Open a
  shell on a running container or sidecar, never on a plain init container;
  the phase under Details only while no container has a state),
  Services (how many endpoints are ready, or its type and why they were not
  read, or the name an ExternalName one points to, its EndpointSlices one row each,
  and the endpoints that are not ready with their pods; ports),
  EndpointSlices (discovery.k8s.io/v1: its Service, address type and ports,
  each endpoint with its pod, node, zone and hints, and its state in words
  when it is not ready: "not ready", "terminating", "terminating, still
  serving"; a legacy Endpoints object opens on the plain page with a chip
  to its Service, whose slices hold the same addresses), PVCs (who mounts them, and how
  full the volume is: a bar of what is used of its filesystem, amber from
  85 %, with the bytes, the inodes where the filesystem counts them, the
  bar red with "Nearly full" from 95 % of the bytes or the inodes, and the node and the pod it was measured through,
  from the kubelets' `stats/summary`, the read Now makes, every 5 min while
  shown and again on a pull. A volume on the node's own disk says the fill
  is the disk's. Without access to `nodes/proxy` one gray line says so; a
  kubelet that did not answer and a volume type without stats are said the
  same way. A metrics store, when there is one, keeps the fill over time on
  the Metrics tab), ConfigMaps (keys and values, each
  copyable; a value longer than 3 lines folds to its size and lines until
  tapped; a compressed value says how it is packed, a gzip one (as the
  Prometheus operator writes its configuration) unpacks to the text it
  holds, and a very long one shows its start), Secrets (keys and sizes; a value shows on Show and copies
  as sensitive content, a selection of it included; while one shows, here,
  in a YAML, in a field or among a chart's values, the system takes no
  screenshot and Recents shows no picture), Ingresses and
  HTTPRoutes (each route to its Service), CronJobs (when it runs next, in
  red while its last run failed, its last runs, jobs, each by how it ended)
  and Jobs (headed by how they ended or what they do, "Running ·
  2 of 5 done", "Waiting to try again", never by pods ready),
  HorizontalPodAutoscalers (current, desired, min and max replicas as tiles,
  each metric of any type, resource, pods, object or external, its current
  value against its target, the conditions in plain words, can it scale,
  are its metrics read, is it held at an end of its range, the last scale
  and how its behavior lets the count move; the headline says what matters,
  "At max 2 of 2, CPU 92 % of 70 %" with the amber glyph when it is at its
  maximum and a metric is past its target, its workload as a link),
  PodDisruptionBudgets (disruptions allowed, healthy pods of how many it
  keeps and pods covered as tiles, its min available or max unavailable,
  its selector, and the pods it covers, the failing first; when it lets
  none go the headline says a drain waits, amber, and a row says why: too
  few pods healthy, or a budget that keeps every pod it covers) and
  Namespaces (Active, or Terminating with the amber glyph, for how long and
  what holds it in the words of its conditions; pods ready of how many
  and failing as tiles, the failing pods, the limits of its LimitRanges,
  its ResourceQuotas, each resource a gray bar of what is used of the cap,
  amber from 85 %, red with "Nearly full" from 95 %, and what it holds by
  kind, counted from Search's index, each kind opening Search on
  `ns:<name> kind:<kind>`, See all on `ns:<name>`). A workload names its
  autoscalers and the disruption budgets that cover its pods under
  "Autoscalers and budgets", one row each opening their page, in the words
  of that page: the autoscaler's headline with the amber glyph when it
  cannot scale, its metrics are not read or it is held at its maximum past
  its target, else what it sets and its range ("sets 2 replicas, 1 to 2");
  a budget's headline, amber when it lets no pod go.
  A published host opens in the browser from a control on its row: each host
  and path of an Ingress (https when a TLS section of the Ingress covers the
  host, else http; a path written as a pattern is left out), each hostname
  of an HTTPRoute (on the scheme and port of the Gateway listener it
  attaches to, an HTTPS one first; https when the Gateway cannot be read or
  no listener serves the name), and each address of a LoadBalancer Service
  on its first port when that port is TCP (http unless the port is 443). A
  wildcard host (`*.example.com`) and an Ingress rule without a host have no
  such control. The host stays text to select and copy.
  A Node has no object page: it opens on the page of its machine (see
  "Machine page").
  A custom kind named as a built-in one (a Service of
  `serving.knative.dev`, a StatefulSet of `apps.kruise.io`) has the page
  and the actions of a custom kind: Restart, Scale, the pods and the
  endpoints belong to the built-in kind of the built-in API group.
  The page of an object of a custom kind has a Resources tab when it owns
  objects in its namespace through ownerReferences, at any depth: what its
  operator made for it (a CloudNativePG Cluster's pods, claims, Services
  and Secrets), one row each, a pod that fails in the failing color with
  its problem, a claim 85 % full or more with its fill (the kubelets' read
  Now shares), and a row on the Overview counting them and those that need
  a look. Each of them names its owner in a chip. It reads the names and owners of the pods, Services, claims,
  Secrets, ConfigMaps, ServiceAccounts, Deployments, StatefulSets,
  ReplicaSets, Jobs and disruption budgets of the namespace (the pods
  whole), once for the pages of the namespace, every 5 minutes while one
  shows; a kind the credentials may not list there is left out. A kind of
  Kubernetes' own has no such tab: a workload's page lists its pods,
  ReplicaSets or runs itself.
  Kinds of integrations that have no screen get one too, told apart by API
  group: cert-manager Certificates (Ready, time to expiry and renewal, names,
  issuer and secret), Issuers and CertificateRequests; CloudNativePG Clusters
  (primary, instances, last backup, WAL archiving) and Backups; Gateways
  (listeners with their state, and the routes of every kind that attach,
  each with what the Gateway said of it), GatewayClasses; HTTPRoutes,
  GRPCRoutes, TLSRoutes, TCPRoutes and UDPRoutes (hostnames, what each
  gateway said, accepted and backends resolved in plain words, each rule to
  its backends with their weights, a gRPC rule by service and method, a rule
  with no backend by where it redirects or what it answers; a parent that
  never answered is named, "publlic has not answered"; a
  backend in another namespace that no ReferenceGrant there allows is
  amber on its row, "Refused: no ReferenceGrant in media allows GRPCRoutes
  of home", with RefNotPermitted when the gateway said it); ReferenceGrants
  (what each lets in, "HTTPRoutes of apps may point at Services here", and
  the routes and Gateways that point into its namespace through it). The
  Gateway API pages know the versions of its experimental channel v1.7.0:
  v1 and v1beta1 for Gateway, GatewayClass and HTTPRoute, v1 for GRPCRoute,
  v1, v1alpha3 and v1alpha2 for TLSRoute, v1 and v1alpha2 for TCPRoute and
  UDPRoute, v1 and v1beta1 for ReferenceGrant. Such a page reads its object
  in a version it knows even when a newer one is served, and a kind served
  only in a version it does not know opens on the plain page, with one gray
  line that says so; VMSingle, VMCluster, VMAgent, VMAlert, and the
  groups of a VMRule or PrometheusRule; Flux Kustomizations and HelmReleases
  (Ready, revision, source; a Kustomization's inventory on a Resources tab,
  one row per object it applied with the problem Lookout's search index
  sees on it, or "Missing", and a row on the Overview counting them and
  those that need a look); the kinds of Velero: a Backup (its phase in
  words, items backed up of the total, errors and warnings, how long it
  took, when it expires, the namespaces, resources and labels it takes, its
  storage and snapshot locations, snapshots, plugin operations and hooks,
  the schedule that made it, why Velero refused or failed it, and its
  volumes: the PodVolumeBackups and DataUploads of the backup, failed first,
  each with its progress), a Restore (from which backup, progress, the
  namespace mapping, its PodVolumeRestores and DataDownloads), a Schedule
  (its cron and, for the common shapes, in words with its time zone; the
  next run, worked out with the device's clock as Velero works it out;
  paused or not, the last backup and how it went, how long backups are
  kept, what the template takes, and the backups it made, worst first), a
  BackupStorageLocation (Available or not with Velero's message, provider,
  bucket and prefix, config, default, access mode, last validation and
  sync), a VolumeSnapshotLocation, a BackupRepository (ready, last
  maintenance and its recent runs), a PodVolumeBackup, PodVolumeRestore,
  DataUpload or DataDownload (phase, bytes copied, pod or claim, node),
  each page saying its phase once, in its headline, not again under Details,
  as do the Kopiur pages below whose headline is the phase; the
  kinds of Kopiur (`kopiur.home-operations.com/v1alpha1`): a
  SnapshotSchedule (its cron, in words for the common shapes in its time
  zone, Kopiur's `H` as written; jitter; the next run as Kopiur planned it;
  the last run and how it went, the last success, failures in a row, the
  policy, and the snapshots it made, failed first), a SnapshotPolicy (its
  repository, claims or selector, copy method, what it keeps, the kopia
  identity, the last snapshot and verification, and its snapshots), a
  Snapshot (its phase in words, size, new bytes, files, how long it took,
  how it was made, the kopia snapshot and identity, the claims, the
  repository or the one it was copied from, why it failed with kopia's
  own words, why it waits, its deletion policy, and the log tail Kopiur
  keeps in its status; links to its schedule, policy, repository, claim and
  its mover Job while that Job is there, whose page has its logs), a
  Restore (from which snapshot or policy, into which claim, bytes and files
  restored, why it failed, retries, log tail), a Repository or
  ClusterRepository (Ready, Degraded or Failed with Kopiur's message;
  the snapshots it holds and their size, counted from the Snapshot objects
  that go to it in every namespace, and those snapshots listed by
  namespace, failed first; what Kopiur's catalog last saw in the
  repository, with the time of that scan; index blobs, last healthy probe,
  backend and bucket, mode, namespaces allowed (named, or the selector
  with how many namespaces it matches), maintenance crons; a
  condition that asks for a look, such as a Maintenance it could not
  create, under the headline), a Maintenance (its quick and
  full passes: last run, next run, space reclaimed, failures; the run asked
  by hand; the lease holder), a RepositoryReplication or
  SnapshotReplication (last copy, next run, bytes or snapshots copied, and
  the copies a SnapshotReplication made); VerticalPodAutoscalers in `autoscaling.k8s.io/v1`
  (the workload they size, linked; the update mode in plain words, an unknown
  one as written; RecommendationProvided, LowConfidence, NoPodsMatched and
  ConfigUnsupported in plain words; per container the target and its range
  from lower to upper bound next to the requests of the running pods, the
  biggest gap said as "memory requests 64 MiB, VPA targets 410 MiB", and
  folded under it the uncapped target, the allowed range and what it
  controls; an HPA on the same workload and resource while the VPA applies
  its targets to running pods is said to fight it, amber).
  A VPA served only in a version the page was not written for (any but
  `v1`) opens on the generic page with one gray line saying so;
  VerticalPodAutoscalerCheckpoints stay on the generic page. The page of a
  Deployment, StatefulSet, DaemonSet or ReplicaSet sized by a VPA has its
  row under "Autoscalers and budgets", after the HPA's: the VPA's mode and
  its biggest gap, amber when an HPA fights it, opening the VPA.
  A Karpenter NodePool says what it may launch in
  words (instance categories, families and generations, capacity type, zones,
  architectures; any other requirement as its label), its limits against
  what it uses as bars that turn amber at 85 % and red at 95 % ("At its
  limit: no node launches past it"), how it consolidates and after how long,
  when its nodes expire, each disruption budget with how many nodes may go
  at a time, for which reasons, and for a scheduled one its window and
  whether it holds now (in UTC, as Karpenter reads it), its weight, taints
  and NodeClass, its conditions in plain words (nodes that fail to register
  are told in amber: Karpenter still calls the pool ready and launches), and
  its NodeClaims with their
  instance, capacity type, zone and node. A NodeClaim says where it stands
  (launching, registering, initializing, ready, being replaced and why), its
  instance, capacity type, zone and age, when it expires, whether it drifted
  or can be consolidated, its capacity, and links its NodePool, its node and
  its NodeClass; a node Karpenter made links back to its NodeClaim and
  NodePool from its machine page. An EC2NodeClass or AKSNodeClass says
  whether it is ready, the first condition that is not, and what it
  launches with (image family, role, subnets with their zones, security
  groups, images). The status ConfigMap of Cluster Autoscaler
  (`cluster-autoscaler-status`, in the YAML of 1.30 and later or the text
  of older releases) opens on a page of its own: healthy or not, or not
  reporting when it was not written for 10 min, its nodes in each state,
  its nodes of the sum of its groups' maximums ("42 nodes of 60 at most",
  only when every group has one),
  what scale-up and scale-down do and since when, and each node group with
  its nodes against its size range, at its maximum, growing, in backoff with
  the cloud's error, and its nodes to remove; it links the Deployment that
  runs it. A ProvisioningRequest says whether it was accepted and
  provisioned, and its pod sets; a CapacityBuffer how many spare pods it
  holds of how many.
  The scrapes of the Prometheus and VictoriaMetrics operators (ServiceMonitor,
  PodMonitor, Probe, ScrapeConfig and the VM scrapes) show the namespaces and
  selector they look with, the Services, Pods or Nodes they actually select
  (a Service without the port an endpoint names is marked; See all opens
  Search when the selector is labels alone), their endpoints (port, path,
  scheme, interval, relabelings), the addresses a Probe or a scrape config
  names, and their targets as the scrapers report them: up, down with the
  last error in plain words and the scraper's own under it, or not scraped
  yet, a target of a pod opening it. The headline counts the targets up;
  one that selects nothing says where it looked. A Service's or a Pod's page
  lists under "Scraped by" the ServiceMonitors, PodMonitors and VM scrapes
  that pick it. Prometheus, PrometheusAgent, Alertmanager and ThanosRuler
  show replicas ready of those wanted, version (the spec's, else what the
  pods run), retention, storage (the claim template's size, links to the
  claims), the external URL opening in the browser, remote writes,
  Alertmanagers and query endpoints, their pods, and what they select of
  each kind (ServiceMonitors, PodMonitors, Probes, ScrapeConfigs,
  PrometheusRules, AlertmanagerConfigs): a count, opening Search when the
  selector and its namespace selector can be said there, else unfolding the
  names. AlertmanagerConfig and VMAlertmanagerConfig show where the route
  sends alerts (receiver, group by, matchers, timing, sub-routes) and each
  receiver by name and type only, never its settings. A VMAlertmanager shows
  what the operator says of it, its replicas, version, retention, storage
  (claim links), external URL, its pods and the VMAlertmanagerConfigs it
  takes (a count, opening Search). VMAuth shows its host,
  version, whether requests without credentials pass, and the VMUsers it
  takes; VMUser its username, whether a password or token is set and from
  which Secret, never the value (the YAML tab and Edit YAML hide them too: a
  value left as the word `<hidden>` is kept, a new one is sent but never
  shown in the request or the change), and what it
  may reach. Each of these pages is held to the versions it was built for:
  `monitoring.coreos.com/v1` (`v1alpha1` for ScrapeConfig, PrometheusAgent
  and AlertmanagerConfig) and `operator.victoriametrics.com/v1beta1`,
  tested against the Prometheus operator v0.95.1 and the VictoriaMetrics
  operator v0.75.2. The object is read in such a version even when the
  cluster prefers a newer one; a kind served only in versions the page does
  not know opens on the generic page with one line saying so. Fields a page
  does not know are left out.
  Network policies share one page across their families: Kubernetes
  NetworkPolicy (networking.k8s.io/v1), Cilium CiliumNetworkPolicy and
  CiliumClusterwideNetworkPolicy (cilium.io/v2), and Calico NetworkPolicy and
  GlobalNetworkPolicy (projectcalico.org/v3 through the Calico API server,
  crd.projectcalico.org/v1 where only the CRDs are served). The headline says
  what the policy makes of each direction ("All incoming denied", "Outgoing
  restricted"); tiles count the pods it selects and its rules (and Calico's
  order). Its pods are listed, each opening its page, with "See all" opening
  Search when the selector is one namespace and plain labels; then its
  incoming and outgoing rules, one line per peer, the ports as title and the
  rule in words: "Allows TCP 8080 from pods app=web in namespace shop",
  "Denies all traffic from 192.0.2.0/24", Cilium entities ("anywhere outside
  the cluster (world)") and DNS names, Calico's Log and Pass. A named port of
  an incoming rule shows the number it stands for on the selected pods
  (`TCP http (8080)`); Cilium's HTTP and DNS rules and Calico's HTTP match
  show under their line, and a peer that picks pods lists the first three it
  matches, or opens the pod when it matches one. When the pods cannot be
  read, the list of pods says so where its pods would be and the tile of
  selected pods is left out:
  credentials that may not list them get the gray notice with See access
  that other pages give their pods, any other failure the failed read with
  Retry where asking again may help; the rules then name no pod they match
  and no number for a named port. Calico selectors are read
  in their common forms (`==`, `!=`, `has()`, `in {}`, `all()`, joined by
  `&&`); any other expression is shown as written and matches no pod on the
  page. A policy is read in the version listed above even when the cluster
  prefers a newer one; served only in a version Lookout does not know, it
  opens on the generic page with one gray line saying so. Fields Lookout
  does not know are ignored. A pod's page has a "Network policies" section
  when any policy selects it: what incoming and outgoing traffic become ("All
  denied", "Denied unless one of these policies allows it"), then one line
  per policy, opening its page. Nothing goes to Now: a policy that selects
  no pod is no fault. Admission webhooks and policies (MutatingWebhookConfiguration and
  ValidatingWebhookConfiguration at admissionregistration.k8s.io/v1,
  ValidatingAdmissionPolicy and MutatingAdmissionPolicy with their
  bindings, v1 down to their beta and alpha versions) are matched to every
  object as the API server matches them: rules (operations, groups,
  versions, resources and subresources, scope), the labels of the object's
  namespace and of the object, a policy's binding, and the exemption of the
  admission objects themselves. They show on an "Admission N" tab, the last
  of an object's page and of a machine's (its Node), after YAML, only when
  at least one check applies (when the credentials may list no admission
  webhook nor policy, the cluster's Access section says that pages show
  no Admission tab); while webhooks that apply for certain have
  no ready endpoint the label adds "· N down", red when one of them fails
  closed and amber when they all fail open. Each check is a row: its kind,
  for a policy the binding it applies through (one row per binding), the
  writes it catches (`CREATE, UPDATE · scale: UPDATE`), what it does when
  its Service is down, and "May apply" when matchConditions decide (CEL is
  not evaluated) or the namespace could not be read; the row opens the
  configuration or the policy. A webhook whose Service has no ready
  endpoint is red when it fails closed (the writes it catches fail) and
  amber when it fails open (they go through unchecked). The page of a
  Deployment, StatefulSet, DaemonSet, ReplicaSet, Job or CronJob also
  matches its pods (their template's labels, CREATE): a webhook that fails closed with
  no ready endpoint and catches them for certain is listed under "On its
  pods", red, since new pods are turned away and a rollout or a restart
  stalls (the runs of a CronJob start no pod), even when no check applies
  to the workload's own writes; it counts once in the tab's label and in
  "· N down". A workload scaled to 0, a CronJob suspended, or a Job
  suspended or ended, creates no pod: nothing is told. A webhook called
  by URL, or whose Service is an ExternalName (the API server calls that
  name, which no endpoint slice tells), is not checked, nor one whose
  endpoint slices could not be read. A webhook configuration's page lists its webhooks, each opening its Service, with
  its rules and selectors as written and the namespaces it picks, then
  what it catches, each kind opening Search; a policy's page lists its
  bindings, a binding's links its policy. The checks and the endpoints of
  their Services are one shared read, every 2 min; a page shows the
  checks held and takes a newer read when it comes, its own read never
  waits for it (an admission object's page does). Now lists the
  configurations with webhooks down, and a write sheet the checks its write
  goes through. A workload, a Job or a CronJob lists its containers, init containers and
  sidecars first, one row each with the image as people write it
  (`alpine/k8s:1.33.4`, no Docker Hub prefix nor digest); a tap on a row
  unfolds the full image and ports. Over the containers, as on the page of
  a pod, **Resources** says what the pods that run use now, together, of
  what they ask for and may use: a line for CPU and for memory ("420m / 2",
  "420m, asks 1" without a limit) with a bar that ends at the limit, amber
  from 85 %, and a dashed mark where the request stands; ephemeral storage
  and extended resources (`nvidia.com/gpu`) when set. A tap opens the same
  in words with what one pod asks for, and the split by container and by
  pod, the closest to its limit first. The use comes from the metrics
  store, else from metrics-server, which stands in when the store does not
  answer; without either the lines say what is asked for ("100m–500m",
  "128Mi, no limit"). With no pod running, and for a CronJob, they say what
  one pod asks for, counted as Kubernetes does: sidecars add to the app
  containers, and the largest init container counts when it is more. A pod
  that claims devices (Dynamic Resource Allocation, `resource.k8s.io` v1 or
  v1beta2) has a line per claim: the device it got, or that it waits for
  one; open, each device with its model and memory as its driver tells them
  and the other pods that share it, a tap opening the claim. A workload has
  those of its pods. Then its pods under
  their own title, the failing ones first, then those not ready. A list of
  more than 5 rows (pods, the endpoints of a Service not ready, the entries of a kind)
  shows 5, worst first, and "See all" on its title: the pods of a workload
  or a Job open in Search (`kind:pod of:deploy/web ns:media`), the pods that
  mount a claim (`uses:pvc/data`) and the Jobs of a CronJob
  (`kind:job of:cronjob/backup`) too; the endpoints of a Service and the
  other lists unfold in the page, as Search cannot name them, and fold back
  with "Show fewer". Containers, pods, jobs, routes and endpoints are flat
  rows with a hairline between two: the name in mono, a health glyph where
  the list tells health, the line under it, and a tap that opens what the
  row names, behind a chevron pointing right; a container's chevron points
  down and unfolds it. Every kind also shows age, owner, conditions (one read for
  every kind, Argo CD apps too: a row for each that asks for a look, worst
  first, with what it means in plain words, for how long, its type and
  reason as `kubectl` takes them and its message; one line names the
  others, each with its glyph, and unfolds them; a type Lookout does not know shows as the cluster writes it; the
  card comes right under the state when a condition is news the state
  does not tell), labels and annotations; tabs for metrics, events and YAML, swiped between.
  The Events tab of a Deployment, a StatefulSet, a DaemonSet, a ReplicaSet or
  a Job has the events of its pods too, and that of a Deployment those of its
  ReplicaSets: each names its object (`pod/web-7c9f`). The pods are asked for
  by name up to 5, else found among the pod events of the namespace.
  The page reads the object again every 30 s while it is shown, and at once
  on a pull.
  The YAML tab shows the object as `kubectl get -o yaml` does, line by
  line with line numbers: a string of several lines (a file in a ConfigMap)
  is a literal block (`key: |`), a line longer than the screen wraps and
  hangs under its own start, the fields the API server set (`uid`,
  `resourceVersion`, `generation`, `creationTimestamp`) are dimmed, and a
  long `last-applied-configuration` annotation is folded under its key
  until tapped. Copy sits on the row of the find field and takes the whole
  YAML. On an object's page a tap on a line opens a sheet with what the
  schema of the kind says of the field the line stands for (`kubectl
  explain` of that path): its type, whether it is required, its
  description, path, default, values and limits, and a way to the kind's
  schema page at that field. A list item with no key, or a line of a block,
  stands for the field above it. Nothing shows until a line is tapped.
  The YAML tab has a field that finds text in it, whatever the case: every
  occurrence on screen is marked, the one in hand is outlined and counted
  among all ("3 of 14"), and the two arrows, or the Search key of the
  keyboard, step to the one before or after, round both ends, and bring it
  into view. A new search starts at the first occurrence on screen or under
  it. The text is searched off the main thread once typing pauses, and the
  marks are drawn behind the text, so a ConfigMap of thousands of lines is
  not laid out again at each letter. The folded annotation is searched once
  it is unfolded. A Node's YAML tab has the same field.
  A long press selects what was read from the cluster (the name in the
  header, a value, a message, YAML) and nothing else: not a label, a title
  or a button. That holds on every screen.
  Chips link the objects around it (its owner, its node, its Services, read
  once for every page of the namespace and again every 5 min or at a pull, and
  for a Pod, a workload, a Job or a CronJob every ConfigMap, Secret and claim
  its pod spec reads: volumes, projected volumes, env, envFrom, image pull
  secrets), never one the Overview lists: the pods of
  a workload are under "Pods", once. They stay above the tabs, so the
  YAML and the events lead to the owner too. What the object's state is
  opens the Overview: the headline, or for an object in trouble a card,
  red or amber, with its state, since when, and what is wrong (the last
  line of the log of a container that crashed, what the kubelet said of one
  that cannot start, a long message of the cluster kept whole under
  Technical details); then the critical alerts
  about it, each opening its page (a node exporter's alert is on the page of
  the machine it measured), and an "alerts N" chip that opens Alerts while
  others name it. The other tabs keep that room for themselves; a glyph
  beside the name says on each of them that the object is broken, asks for a
  look or is under way.
  A CustomResourceDefinition's page has an Instances tab after the
  Overview: the objects of the kind it defines, in every namespace or
  cluster-scoped. Its count ("Instances 12") comes from a list of one
  object read while the page shows, or from the list once read; with none
  the tab is disabled, "Instances 0". The list itself is read when the tab
  first shows, never in the background: a page of 50 objects at a time, at
  most 2,000 per list read (past that a line says how many were left out,
  or that the cluster did not say, and the tab counts "2000+"), at the
  version discovery prefers, else the stored version when it is served,
  and per namespace under credentials that may not list the whole cluster.
  Each row is the object's name, opening its page, with a glyph from its
  Ready condition (not ready while Issuing, Reconciling or Progressing is
  under way, not failing), else a condition named after a problem
  (Degraded, Stalled) or Available, else an Argo CD app's health, else its
  phase, the blue ring for one that tells
  nothing when others do, and under it why it is not as expected in the
  cluster's words. Failing ones come first, then those under way, then by
  namespace and name. The line over the list says where they are ("All in
  shop", "In 4 namespaces") and how many fail or are under way; the
  namespace is on each row only when they are in several. A kind served at
  no version, or whose definition is not established (names refused), says
  so in place of the list; a list that fails on a kind with a conversion
  webhook names the webhook over the failure. The same list is a page of
  its own for custom kinds (`KindKey`, `lookout://kind/...`) for Search to
  open later; a pull on the definition's page reads the list again only
  once its tab was shown.
- **A kind's schema**: what `kubectl explain` and doc.crds.dev tell, on the
  phone. A CustomResourceDefinition's page has a Schema tab, a chip per
  version (the stored one first; one not served or deprecated says so),
  and any object's page offers "Schema of this kind" among its actions, in the
  menu for a built-in kind, read from the cluster's `/openapi/v3` document of the
  kind's group and version when asked (`ExplainKey`,
  `lookout://explain/...`). Each field is a row: its name, its type as
  kubectl writes it (`[]Container`, `map[string]string`), "required", the
  start of its description. A tap unfolds it: the whole description, its
  path with Copy (`spec.template.spec.containers[].image`), its default,
  values, pattern, format, bounds and CEL rules, what its `x-kubernetes-*`
  extensions mean in words (fields kept that the schema does not name, an
  integer or a string, a list keyed by its items' names), and its own
  fields under it. A schema read once, or shown in a definition's Schema
  tab, is kept on the device and opens offline. Not yet: the doc of a key
  from the YAML tab.
- **Alerts**: the active alerts of Alertmanager, grouped by name with their
  count and severities, the group with the most severe alert first; a group
  shows 3 alerts until opened whole. Chips filter firing or silenced, and by
  severity, those that ask for someone with their glyph. "Firing" counts what
  Now's tile counts: alerts of severity `none`, which fire at all times by
  design, are under an "Always on N" chip of their own, with no Silence. An "Inhibited N" chip shows while Alertmanager holds alerts back
  under an inhibit rule: they are listed there, each with the alert that
  inhibits it, and count neither as firing (the Now tile, a view's line, an
  object's "alerts N" chip) nor as silenced; an alert both silenced and
  inhibited is filed under silenced. An "Other clusters N" chip shows while
  other clusters send alerts to the same Alertmanager: each is listed there
  with its cluster, links to no object, and counts nowhere else, since an
  object of the same name may be here too (`integrations/AlertClusters.kt`).
  The name of this cluster comes from the metrics store it shares, by its
  nodes or as picked on its page, and from the `externalLabels` of its
  Prometheus or VMAlert; those of the others from the same store and from the
  Watchdog alert each sends. `cluster` names a database too: an alert whose
  value is not known for a cluster stays with this one. An alert opens on a page of its own: severity and state, summary
  and description, since when (age and time), the objects it names
  (namespace, pod, workload, CronJob, Job, claim, node) as chips that open
  them, the silences that hold it back (comment, author, end, matchers),
  the alerts that inhibit it, each opening its own page (one Alertmanager no
  longer lists shows as its fingerprint), every label and annotation with
  its copy button, and the generator address. Runbook (`runbook_url`) and
  Generator open in the browser. Silence, on an alert or a group, and
  Expire, on a silence, are described under Actions.
- **Silences**: opened from the bar of Alerts. Chips choose the active
  silences (the one that ends first on top), the pending ones (the one that
  starts first) or the expired ones (the last ended first; those that ended
  more than 24 hours ago wait behind "Show N older", until Alertmanager's
  retention drops them). A card shows the comment, the matchers, the author,
  start and end, what is left, and how many of the current alerts it
  covers: for an active silence those Alertmanager says it holds back, for a
  pending one those its matchers match, counted on the device. A silence
  opens on a page of its own with each of these and its id to copy, the
  alerts it covers, each opening its page, and Expire in the bar, dimmed
  once the silence has ended or on a read-only cluster.
- **Metrics**: CPU and memory over a window for
  pods, workloads and machines (with or without Talos), from VictoriaMetrics, Mimir or Prometheus (cAdvisor
  series): the first of the three that is found and on, in that order. A
  machine is its node's root cgroup in cAdvisor, or node-exporter's
  counts where the scrape drops that cgroup (kube-prometheus-stack does),
  joined to the node by the host name `node_uname_info` reports. The
  line under the charts names the Service asked and, for Mimir, the tenant.
  A store several clusters write to (a central Mimir or VictoriaMetrics) is
  asked for one of them, by the label that tells them apart (`cluster`,
  `k8s_cluster`, `cluster_name`, `k8s_cluster_name` or `kubernetes_cluster`
  on `kube_node_info`): the only one that has nodes of this cluster by name,
  or the one picked in the store's row on the cluster page. When neither
  tells, the panel says that the figures add the clusters up.
  The window is chosen above the charts: the last 15 min, 1 h, 6 h, 24 h
  and 7 d one tap away (as many as the width holds), the rest (5 and 30
  min, and the ones the width left out) in a menu beside them with "Pick a
  window…": a day and two clock times, a "to" before "from" ending the
  next day (a night that would start later today is last night). A
  picked window that runs past now keeps its start and ends now; one that
  starts later cannot be shown yet. Sliding a finger along a chart reads
  the value at each instant on every chart of the panel (the value beside
  each title follows it, "–" where a series has no point near that
  instant); a long press, then a drag across a chart, shows every chart
  of the panel over that span, with "Back to last 6 h" under the chips. A window with an
  end is read once, after the store had two minutes to take in its last
  scrapes; a window up to now is read again with the charts.
  On windows past an hour each point's CPU rate covers its whole
  step, so a peak shows as its average over that step; on windows of
  30 min and less it covers 2 minutes, so a short window is not one
  smoothed line.
  Each chart is read on its own and says on one line why it has nothing to
  show. A store that does not answer (no answer in 8 s, no pod behind its
  Service, queries refused as overloaded) is told once for the panel, on
  one line with Retry: the first read to find out spares the others their
  own wait for 20 s, the charts with nothing to draw leave, and the ones
  already drawn stay as they were last read. The charts ask again at their
  next read, every 30 s while shown, and come back with the first answer.
  A machine's CPU and memory are drawn against its capacity (the Node's,
  else what it offers pods), and the line over each chart gives the peak
  of the window as a share of it. A ceiling (a capacity, a request, a
  limit) is drawn only within twice the peak; above, the axis keeps to the
  data so small values do not lie flat on the floor, and the legend says
  "off scale".
  For machines, besides CPU (with the time waiting on disks as a softer
  line) and memory (with the page cache): the 1 minute load against the
  CPU count, pressure stall (percent of time tasks waited on memory and on
  IO), disk throughput read and written, how full each filesystem that
  holds data is (the 4 fullest, flagged from 85 %; pod volumes under the
  kubelet's directory and network filesystems are the volume's, not the
  machine's, and left out), network throughput of the machine's own
  interfaces, pending and running pods placed on it against its max pods
  (kube-state-metrics) and the hottest temperature sensor. All of them
  come from node-exporter, joined to the Node by its host name. Such a
  chart takes no room until it has something to draw; one whose series
  the store does not have stays out, and the app remembers that for the
  cluster for the session (until a Retry, after which only a new answer
  counts), asking again every 5 min rather than with the charts, so a store with cAdvisor alone shows CPU and memory as before.
  A softer second line that fails to read (a query the store refuses)
  leaves the chart drawn with its first line.
  For pods and workloads:
  - **Requests and limits**: CPU and memory are drawn against what the pods
    shown ask for (dashed line) and may use (thin solid line), summed from
    their specs, with the amounts under the chart. "no limit" when a
    container has none, since the others' sum is then no ceiling. The peak
    is told as a share of the limit, else of the request.
  - **Restarts**: container restarts as bars over the window, with their
    total, from kube-state-metrics. Without it, one line says so and gives
    the count the pods carry since they started.
  - **Network**: bytes per second received and transmitted by the pods, two
    lines in one chart with a legend (cAdvisor's pod level counters).
  - **Volume fill**: how full each claim the pods mount is, as a percent of
    its capacity with the sizes and the points gained over the window,
    flagged from 85 % (the kubelet's volume stats). A PersistentVolumeClaim
    page has the same chart on its own Metrics tab.
  Without VictoriaMetrics, Mimir or Prometheus (none found, or turned off), the
  Metrics tab shows what metrics-server reports now, as `kubectl top` does:
  the pods of a pod or workload page summed against their requests and
  limits, then each pod. A machine's page has no Metrics tab then: what the
  machine uses now is under Resources on its Overview.
  No volume figures come from metrics-server, so a claim has no Metrics tab
  then.
- **Logs**: one view for pod logs, Talos service logs (tap a service on a
  machine) and kernel messages: newest line at the bottom, followed from the
  start, the recent lines drawn at once when the log opens (a Talos log's
  read whole beside the stream of its new lines), times on the device's clock (a kernel message of another day
  carries its date, the buffer going back to the boot). On a phone every
  control is in one bar at the foot of the screen, over the keyboard when
  it is open: the pods and containers to read, then the filter, the errors
  chip (its count of failures, an error and the lines written with it
  being one; a tap shows them alone, each whole), the Log options menu (Copy the lines shown,
  up to 250,000 characters, which is what the clipboard takes,
  Share…, Save to…, Colors from the log, Wrap long lines, Structured, Oldest
  line) and Pause, which turns to Follow with the count of the lines that
  wait ("↓ 42"). The filter finds the text as typed, in any case, and what
  it says as a regular expression when it is one, in RE2's syntax, whose
  time grows with the line and no more (`text/Expressions.kt`). A `!` in
  front hides the lines the rest matches (`!healthz`; `\!` looks for a `!`).
  An expression that does not read is looked for as typed, and when no line
  matches the log says so. Oldest line goes to the top from anywhere, pausing a
  followed log, and reads the log back to the start of what the node, the
  machine, the kernel's buffer or the store gives, 5,000 lines at most, then
  says that nothing is older or that the limit is reached; a scroll near the
  oldest line of a paused log or a previous run reads 1,000 more. A previous
  run or a history has a square to its newest line. Over the
  lines, one row says what is read, a tap each: Live, "Previous" when a
  container ran before, then the store's last 1 h, 6 h, 24 h and 7 d, or a
  window picked with the calendar; there is no row where there is nothing to choose. In a pane of a large screen the pods and containers end the title
  row; in the dock they share its header row, or two rows under it when
  the dock is narrow. Long lines wrap; with Wrap long lines off, for every log, each
  line keeps one row, the messages scroll sideways together beside a
  time and tag that stay while there is room, and a tap shows a long
  line whole. Copy, Share and
  Save to… take the lines on screen, as filtered, each with its time as
  shown, the pod of merged lines, and the level of a structured line. Share hands a plain text file
  (`<pod>-<container>-<yyyyMMdd-HHmmss>.log`, or `<machine>-<service>` for a
  Talos log) to the app picked in the share sheet, from the cache, and deletes
  it once the sheet returns; Save to… writes it where the system file picker
  says. Nothing leaves the device until a target is picked. Structured reads
  JSON and logfmt lines into level and message (the numbers pino and bunyan
  write as levels show as their words, `50` as error), the fields folded to two
  lines until tapped, and the level of a line of zap's console encoder
  (time, level, logger and message, a tab between each), whose time is the
  line's when the API's is not there. A logfmt line over 32,000 characters
  stays as written. Errors only, and the fill of an
  error line, take a line that says error, fatal, panic, exception or traceback; one that
  names what was thrown (`RuntimeException:`, `[ONNXRuntimeError]`); one that
  starts, within its first three words, with a level word of a console
  logger in capitals (zerolog `ERR`, `FTL`, `PNC`; logrus `ERRO`, `FATA`,
  `PANI`; zap `DPANIC`; `CRIT`, `CRITICAL`, `EMERGENCY`, `SEVERE`); one with
  such a level in square brackets, or nginx's `[crit]`, `[alert]` and
  `[emerg]` (Apache's `[ssl:emerg]`); a structured line of such a level; a
  kernel message from `err` up and a klog `E` or `F` line of a Talos
  service. A line written with escape codes (a colored console logger)
  shows the colors and styles of its SGR codes in the theme's sixteen
  ANSI colors (256 and 24-bit colors take the nearest), and no code: cursor
  moves, erasing, titles and a link's address are dropped (a link keeps its
  text), and so are other control characters. Of a line rewritten in place
  (a progress bar, `10%\r20%\r100%`), what follows its last `\r` shows, as a
  terminal leaves it. A code that
  lost its escape byte on the way (`[32m`) is read in a line that also
  holds a bare reset `[0m`. The filter, Errors only, Copy, Share, the times
  read in a line and the resume after a reconnect all use the text without
  codes. "Colors from the log" in the menu turns the colors off, for every
  log, and is remembered. Pods: current or previous run, and a workload's pods
  merged by time, each tagged and filterable. A workload's pods are listed
  by its label selector (a ReplicaSet's by its own pods, a Job's finished
  pods included), and at most 20 of them are read and followed, the
  failing ones first, then those that restarted or are not ready, the
  newest first within each; the pods chip says "15 of 24 pods" and opens
  the list of pods, each with its mark, then the pods not followed and why:
  a tap on one shows it alone, a tap on one not followed swaps it in for the
  last one and shows it alone. A CronJob's Logs opens its latest Job's.
  Containers: every container of the pod is a choice, init containers,
  sidecars and debug containers included, each marked by what it is (init,
  sidecar, debug): a chip each while they fit the row, else one chip that
  opens a short menu of them (always on a phone when the row holds the
  pods chip). With several, **All containers** is the first choice
  of the menu, and the chips show it by none of them being filled:
  every container streams at once, each on its own stream, interleaved by
  time, and each line is tagged with its container (and its pod in a
  workload's log, `jclkh/app`), colored by container in a pod's log and by
  pod in a workload's. Picking one container then shows its lines alone,
  and All containers all of them again. All
  containers reads the regular containers, the sidecars and the init
  containers that had run when the log was read (one that ended well is
  read, not followed: it has no more to write); debug containers stay out
  (each is one person's session in one pod), and a tap on one reads it
  alone. With All containers off, a
  tap on a chip reads that container instead. A log opens on All
  containers when the pod has several, except on the container that needs
  a look: an init container that fails (Init:CrashLoopBackOff, Init:Error),
  else any container that fails, else the init container the pod waits on;
  or on the container the pod names in `kubectl.kubernetes.io/default-container`,
  which `kubectl logs` reads and a service mesh such as Istio sets, so a
  proxy's access log does not bury the application's. At most 30 streams
  are followed, a stream being one container of one pod: 24 pods of 2
  containers follow 15 pods, and the list of pods says so ("Following 15
  of 24 pods, failing and newest first, 30 containers at most"). The pods of a
  workload are listed once and then watched for the ones that join, leave or
  restart; where the credentials may list pods and not watch them, they are
  listed again every 5 s, 15 s past 50 pods, 30 s past 200. In a rollout the
  new pods take the slots of the old ones as these go, failing and newest
  first, and the count of pods is of the ones that stream. A container the
  release adds is offered, and read with All containers; one it renames gives
  way, once in no pod, to what the log would open on. Previous reads the run before of every container read that
  restarted (the previous run of an init container reads like any other);
  the marker of a restart among the lines ("↻ jclkh/app restarted · attempt
  6 · Previous run") opens that container's previous run in one tap.
  The marker of lines skipped while the log was closed ("⋯ app · lines
  skipped · Show lines") reads them in their place in one tap, while the
  node still has them.
  History asks the log store for every container, or the one shown alone. Logs on a pod's page opens
  as above. Logs on a failing pod or workload of Now, and on the page of a
  workload with a failing pod, opens that pod on the container that needs
  a look, else on the one that restarted most, on its previous run, else
  as above. Logs on a container row opens on that container. Back from a log
  opened from Now or a link lands on what it belongs to: the pod's workload
  (a pod of none, itself). When the kubelet answers that
  it has no log for a previous run, it is asked once more 2 s later before
  the page says the log is gone: seconds after a restart it often has it by
  then.
  - **History**: with a log store (VictoriaLogs or Loki), a tap on
    a window reads what the store kept instead of what the
    kubelet still has: the last 1 h, 6 h, 24 h or 7 d,
    or a day and two clock times picked with the calendar,
    the newest 500 lines first and older ones 500 at a time as the reader
    scrolls up, to 5000 lines. Same filter, same errors chip, same structured
    reading; fields a collector already read apart (vlagent does for JSON)
    show the same way. A line of another day carries its date. A workload's
    history covers every pod it had in the window, the ones that are gone
    included, each line tagged with its pod.
  - **What is asked.** The namespace and the pod name, by the fields the
    collector sets. Loki: the labels `namespace`, `pod` and `container`
    (promtail's and Alloy's Kubernetes defaults); where they find no line,
    the pod and the container as structured metadata, then OpenTelemetry's
    `k8s_namespace_name`, `k8s_pod_name` and `k8s_container_name`. The form
    that finds lines is the only one asked until Lookout starts again.
    VictoriaLogs: any of
    `kubernetes.pod_namespace` / `kubernetes.pod_name` (vlagent, Vector),
    `kubernetes.namespace_name` (Fluent Bit), `k8s.namespace.name` /
    `k8s.pod.name` (OpenTelemetry) and the plain `namespace` / `pod`. A
    workload is asked by the pod names its controller makes
    (`name-<hash>-<5 characters>` for a Deployment, `name-<number>` for a
    StatefulSet, `name-<5 characters>` for a DaemonSet, a ReplicaSet or a
    Job, `name-<index>-<5 characters>` for an Indexed Job, each cut as the
    API server cuts a long name), not by its labels, which no two collectors keep alike.
  - **Gone pods.** A pod or a workload that is no longer in the cluster,
    opened from an event, an alert, a recent or a pin, gets a page that says
    so and a Logs action that opens its history; without a log store the page
    says its logs went with it. Logs asked for a workload with no running
    pod open on its history too.
  - **When the store does not answer**, one line says why: no running pod
    behind its Service, unreachable from the API server, overloaded, the
    query refused (with what the store said), a login Lookout does not
    have, a tenant to name on the cluster page, no answer in 20 s.
- **Events**: list then watch, paged. Warnings and Fold repeats are two
  toggles; next to them Namespace, Kind and Reason each open the values the
  listed events carry as chips, the most frequent first with its count, the
  rest behind "more". The values of one kind add up, the kinds narrow each
  other, and a text field looks for every word typed in the object's name,
  the reason and the message. All of them combine; a line says how many
  rows show and clears the chips and the text. They stay when Android ends
  the process and the app comes back. Narrowing runs off the main
  thread over rows folded once, so a keystroke does not fold again. A
  message shows 3 lines; a tap on a longer one opens it whole in place, and
  again closes it. A tap anywhere else on the card opens the object, whose
  Events tab has the same events with their text selectable. With a
  talosconfig paired, the events of the Talos machines (`talosctl events`)
  are merged in by time, and a "Talos machines" chip takes them out: the
  type of the event is its reason (ServiceState, MachineStatus, Sequence,
  Phase, Task, Address, ConfigLoadError...), the machine its object under
  the kind Machine, so the Kind and Reason chips narrow them too, and a tap
  opens the machine. A failed service, a sequence that ended with an error,
  a configuration that does not load or validate and a running machine that
  is not ready are warnings; the rest shows with Warnings off. Fold repeats
  makes one row of the events of one type about one service, task or
  sequence of one machine. They come from one `Events` stream per machine
  (the first 12 machines; a line says so beyond), open only while the tab
  shows and the chip is on: each starts with the last 200 events the machine
  kept, and one that breaks is told in Events' notice of the machines that
  do not answer and is opened again after the last event it gave. An event carries no time: it is read from its id. The
  newest 500 of each machine are held, in memory only.
- **Machines**: up to 12 machines, the machines grouped by site (zone label), a machine that is
  down first; pod counts and capacity per machine, the CPU and memory it
  uses now (from VictoriaMetrics, Mimir or Prometheus, the store that draws the
  charts of the Metrics tab, in one query for all machines; metrics-server, asked
  at the same time, shows first while the store's queries run, then stands for a
  machine the store does not answer for; on a refresh the last numbers stay until
  the new ones come; warned from 85 %; a line under the list names the source,
  and how many machines the other one read), and with Talos its
  version, unhealthy services, KubeSpan link and, when its 1 minute load is
  above its CPU count, that load: a warning above the count, a failure over
  twice the count, each with its shape. Where the store has node-exporter,
  a line says when tasks wait on memory 10 % of the time or more, and when
  a filesystem is 85 % full or more (two more queries in the usage read,
  for every machine at once), and the machine takes the amber "!" circle and
  sorts as one under kubelet pressure does, ahead of a load or failing
  pods; the machine's Metrics tab has both over time.
  A machine flagged for its load
  sorts with the ones whose pods are in trouble. The load is read with the
  version, every 5 minutes while the tab shows and on a pull. Fleet health,
  one line per finding. Under the summary, for the fleet: Talos versions
  that differ, each with how many machines run it, a warning unless a
  machine is being upgraded or has an upgrade staged. On a machine's row: a
  stage other than `running` and for how long, the conditions that keep it
  from being ready (the unmet conditions of its MachineStatus), a clock that
  is not in sync, an upgrade staged for its next reboot with its installer
  image, and a kubelet whose minor version is not the API server's: a note
  within the supported skew (three minor versions behind, two for a kubelet
  before 1.25), a warning beyond it or when the kubelet is the newer one. A
  machine that is not running, not ready or out of sync sorts with the ones
  that are down. The Talos part is three resources per machine
  (MachineStatus, TimeStatus, and the one META key, `0x07`, that holds the
  image of a staged upgrade), each admitted by `talos/TalosGate.kt` and read
  with the version; the skew needs no Talos. The tab lists machines and
  nothing else: it has no links to etcd, to Ceph or to the Talos resources
  of every machine (removed at the owner's request, 2026-12-08). etcd and
  Ceph open from their tiles on Now, and Ceph from its row on the cluster's
  page too. A Talos resource type on every machine opens from a machine:
  the screen of a type on one machine (a shortcut of its System tab, or the
  type picker behind "all types") has **On every machine** in its bar,
  where the cluster has more than one Talos machine; Search (`is:talos`) and
  the Talos page lead there as well. A tap on a machine opens its page. A machine whose kubelet reports a pressure (MemoryPressure,
  DiskPressure, PIDPressure) needs a look and says which.
- **Machines, large clusters**: up to 12 machines the tab is as above, a
  card per machine under its site, or under its value of the label chosen
  for the cluster once a worker carries it (machines without it share a "no
  pool" group, and the summary line counts the label values in place of
  the sites). Beyond 12 (`FleetLayout`,
  `kube/Fleet.kt`) a machine is one row: its glyph, its name and the one
  thing to know of it when there is one, the worst first (NotReady and for
  how long, a silent Talos API, a critical alert about the machine by its name, a pressure, cordoned, unhealthy Talos
  services, a KubeSpan link down, a finding of the fleet's health, a load
  above its CPUs, memory pressure from 10 %, a filesystem from 85 % full,
  pods failing, degraded or pending, CPU or memory from 85 %); a machine as expected is its name alone, and its page has the
  rest. Pods failing, degraded or pending are told in the second text
  color and leave the machine's glyph as expected: only what is about the
  machine itself makes it need a look (asked by the owner, 2026-12-19),
  and a DaemonSet's or a static pod that fails or is degraded there is
  (they run because of the machine: "cilium failing here"). The rows are grouped, and the tab picks by what: by pool when a
  label is chosen for the cluster and a worker carries it, or when the
  pools tell the machines apart, else by zone when the zones do, else by
  pool when there is one, else by role. The menu at the end of the summary
  line (three dots, in place of a row of chips, which took a line of the
  page) has, while the machines are rows, **Group by** with Pool, Zone, Role
  and None, the one in use checked; then **Show machines as** with
  Automatic (cards up to 12 machines, rows beyond), Cards, Rows and Grid
  (beside the page of a machine the list is rows whatever is chosen);
  and **Group nodes by label…**, which asks for the label that names the
  pools, as the cluster's page does (see Node pools). Every choice is kept
  per cluster, and the cluster's page offers the same Show machines as
  under Machines; saving another label hands the grouping back to the tab, saving the same
  one keeps it. A group's header has the glyph of its
  worst machine, its name, how many of its machines are ready and, when
  some need a look, how many by rank ("2 down · 1 with a critical alert · 1 to look at"). The control
  planes are a group of their own, always the first, whatever the grouping
  (a node with the `node-role.kubernetes.io/control-plane`, `master` or
  `controlplane` label, or tainted with one of them); a managed cluster that shows none has no
  such group. Then the groups by their worst machine, and the machines
  nothing groups last. Up to 20 machines every group is open. Beyond, a
  group as expected folds to its header, and a group in trouble shows its
  machines that need a look and one line for the others ("58 others as
  expected"), which lists them; a tap on a header folds its group, and
  a second tap shows again what it showed by itself, until the grouping
  changes or the app is closed. **Grid**, in that menu, draws each machine as a cell of 32 dp in place of a
  row, its glyph alone, every group open, and a tap on a cell opens its
  machine.
- **Node pools**: Kubernetes has no label for the pool of a node; each
  provider writes its own. `kube/NodePools.kt` holds the ones read in the
  providers' documentation or source, on the Node itself, tried in this
  order, the first a node carries naming its pool:

  | Label | Set by |
  |---|---|
  | `karpenter.sh/nodepool` | Karpenter |
  | `karpenter.sh/provisioner-name` | Karpenter before v0.32 |
  | `cloud.google.com/gke-nodepool` | GKE |
  | `eks.amazonaws.com/nodegroup` | EKS managed node groups |
  | `alpha.eksctl.io/nodegroup-name` | eksctl |
  | `kubernetes.azure.com/agentpool` | AKS |
  | `agentpool` | AKS, deprecated |
  | `doks.digitalocean.com/node-pool` | DigitalOcean |
  | `k8s.scaleway.com/pool-name` | Scaleway Kapsule |
  | `kops.k8s.io/instancegroup` | kOps |
  | `worker.gardener.cloud/pool` | Gardener |
  | `ibm-cloud.kubernetes.io/worker-pool-name` | IBM Cloud |
  | `kubernetes.civo.com/civo-node-pool` | Civo (the pool's id) |
  | `lke.linode.com/pool-id` | Linode LKE (the pool's id) |
  | `alibabacloud.com/nodepool-id` | Alibaba ACK (the pool's id) |
  | `nodepool` | OVHcloud |

  Cluster API copies no pool label from a Machine to its Node
  (`cluster.x-k8s.io/deployment-name`, `set-name` and `pool-name` stay on
  the Machine; only `node-role.kubernetes.io/*`,
  `node-restriction.kubernetes.io/*` and `node.cluster.x-k8s.io/*` are
  synced). It annotates the Node with the owner of its Machine
  (`cluster.x-k8s.io/owner-kind` and `owner-name`), which comes next: a
  MachinePool is the pool, and a MachineSet gives its MachineDeployment,
  its name without the last generated part, so the nodes of a rollout stay
  in one pool. What is built on Cluster API (Tanzu's node pools, Rancher's
  machine pools) names no pool on the Node either, as far as their
  documentation and source tell: it goes by these annotations where its
  nodes carry them, else by name. kind, k3s, RKE2 and RKE write no
  pool label: their control planes are told by role (`control-plane`,
  `master`, and RKE's `controlplane`) and their other nodes by name
  (`lookout-worker`, `lookout-worker2` and `lookout-worker3` of kind are one
  group), then by role (RKE's `etcd`, `worker`).

  A node that carries none of these is grouped by the start of its name when another
  node shares it: the name without its domain and without the numbers,
  hashes and random letters at its end (`gke-shop-batch-1a2b3c4d-x7kq` is of
  `gke-shop-batch`, `worker-3` of `worker`, `lookout-worker2` of
  `lookout-worker`; `db-primary` and `db-replica` share `db`). A name that
  is an address, as EC2 gives (`ip-10-0-1-23.ec2.internal`), names no pool.
  Then comes its role (a `node-role.kubernetes.io/<role>` label other than
  the control plane's), then its instance type
  (`node.kubernetes.io/instance-type`). OpenShift names the MachineSet on
  its Machine objects, not on the Node: its nodes are grouped by name. A cluster's page has **Group nodes by label** under
  **Machines**, and the menu of the Machines tab the same: a label key typed there, or picked among the keys its nodes
  carry that could group them ("Found by Lookout", the first of them,
  empties the field and gives the pools back to Lookout; the button is
  **Save** whatever is chosen), names the pools of this cluster alone once
  a worker carries it, or any node of a cluster without workers (a node
  without it, or with an empty value, is of no pool); a label only the
  control planes carry leaves the pools to the table.
  Search has the same pools: `pool:<name>` lists the nodes of one.
- **Machine page**: one page per machine, whether it was opened as a
  machine or as a Node: from a card of Machines, the "on" chip of a pod,
  Search (kind `node`), an item of Now, an event, a member of etcd, a
  machine of the Talos resources of every machine, a pin or a link. The
  header has its name and its address, the headline says Ready or NotReady
  as `kubectl` does (with "cordoned" when it is, and under it the reason and
  message of the kubelet when it is not ready), and a machine that runs
  Talos has its Talos version under the headline, from the machine when a
  talosconfig is paired, else from the image its Node names. Any other
  node says there how it was installed: the distribution and the kubelet's
  version, its system and its cloud ("EKS v1.36.0-eks-1a2b3c4 ·
  Bottlerocket 1.32.0", "k3s v1.33.4+k3s1 · Ubuntu 24.04.1 · Hetzner
  Cloud", "kind v1.37.0 · Debian 13"). The distribution comes from the
  Node: the kubelet's version (`+k3s`, `+rke2`, `-eks-`, `-gke.`), its
  labels and annotations (EKS, GKE, AKS, OpenShift, RKE2, k3s, DOKS, LKE,
  Kapsule, minikube, MicroK8s), its provider ID (`kind://`; the cloud from
  `aws://`, `gce://`, `azure://`, `digitalocean://`, `hcloud://`,
  `linode://`, `oci://`, `scaleway://`, `openstack://`, `vsphere://`, left
  out where a managed distribution already says it), its image
  (Bottlerocket on AWS, Container-Optimized OS on Google Cloud, Red Hat
  CoreOS), then kubeadm (its node annotation, or its `kubeadm-config`
  ConfigMap in kube-system, read by its metadata every 5 minutes while
  Machines or a machine page shows). Where
  nothing tells, the line says "Distribution unknown" with the version and
  the system. The card of Machines opens its last line with the same
  distribution and version. Tabs, each
  shown only when it has something:
  - **Overview**: **Resources**, a line each: CPU, memory, pods and what is
    counted (a GPU, an extended resource), used now of what the machine has,
    with a dashed mark where the requests of its pods stand (their specs,
    read every 5 minutes); a tap adds the share in words, what the pods may
    have where the machine keeps some for itself, which pods ask for a
    GPU, and the load. The devices a machine offers through Dynamic Resource
    Allocation have a line per driver, how many of how many are held, amber
    when its driver tainted one; open, each device with who holds it, or its
    attributes on a tap when it is free. CPU and memory come from the metrics store where
    it read the machine, so they agree with the Metrics tab, from the read
    Machines shares (never one per machine); else the Talos live numbers
    (see "Talos machine, live") when the machine is read through Talos,
    whose load is always Talos's; else what metrics-server reports, shown
    first until the store answers; the open section names the source. Then what Kubernetes knows: roles, zone, the
    addresses the header does not carry, kubelet (only for Talos: any other
    node tells it above), runtime, kernel, architecture, and ephemeral
    storage as what the machine has and what is left for pods;
    the conditions other than Ready; taints; labels and annotations.
  - **Pods**, with their count: the pods on the machine, those not running
    cleanly first (failing, pending, degraded), each opening its page, from
    the list Now and Machines share. "Search these pods" opens Search on
    `on:<machine>` to narrow them.
  - **System**, with Talos only: services (a row opens its log and has
    Restart), disks, mounts, processes, network connections and the Talos
    resources. Its reads start when the tab comes near.
  - **Metrics**, with a metrics store only: CPU and memory over time.
  - **Events** and **YAML**: the Node's.
  The bar: Kernel log, Cordon or Uncordon and Drain keep a button; Files,
  Node shell, Debug shell, Reboot and Edit are in the menu. A machine
  without Talos has Cordon, Drain and Node shell as buttons and Edit in the
  menu. A node that does not run Talos, or a cluster without a talosconfig,
  gets the same page without System and the Talos actions. A Talos machine
  with no Node (opened from a Talos screen) gets the header, "Not a
  Kubernetes node", its Talos line, Resources, System and the Talos
  actions.
- **Integrations**: found from nodes, API groups and services, reached through
  the API server proxy: Talos Linux, VictoriaMetrics, Mimir or Prometheus
  (as their operators install them, or the community chart of Prometheus and
  the charts of VictoriaMetrics; a Prometheus or an Alertmanager of an
  operator is asked under the `routePrefix` and over the TLS its object sets,
  one installed otherwise at the root and over HTTP; two of them in one
  namespace have a row each, the first one on being asked;
  a Prometheus found next to one of the other two starts off; Mimir at the
  gateway of its chart, nginx in older versions, else its query frontend,
  else the single binary on 8080 or 9009, always under `/prometheus`; its row on the cluster
  page has the tenant sent as `X-Scope-OrgID`, `anonymous` until changed,
  kept per cluster),
  VictoriaLogs or Loki (the history of logs; VictoriaLogs is asked when both
  are on; Loki at its gateway, else its query frontend, read path or querier,
  else the single binary; its row has the tenant sent as `X-Scope-OrgID`,
  none until one is named, kept per cluster),
  Alertmanager (alerts, their silences), Argo CD (apps, resources, history;
  only where its group serves Applications, as Argo Rollouts, Workflows and
  Events share it),
  Rook Ceph
  (every CephCluster: health, capacity, placement groups, OSDs, and a page
  per pool, filesystem and object store), plus
  cert-manager, CloudNativePG, Gateway API, Flux, Velero and Kopiur, whose kinds have pages
  of their own, and vmalert detection. An object of an integration opens on
  the screen that knows it, from Search, Events or a link: an Argo CD
  Application on its app, an ApplicationSet or AppProject on the apps, a
  CephCluster on the Ceph screen showing it, a Ceph pool, filesystem or
  object store on its page, an Alertmanager or VMAlertmanager on the alerts. The ones that add screens, tiles or panels (metrics,
  cert-manager, CloudNativePG, Gateway API, the Vertical Pod Autoscaler,
  Flux and Karpenter (by its group `karpenter.sh`, read at v1), whose kinds have pages of
  their own, Cluster Autoscaler (by its status ConfigMap, looked for across the cluster, else
  in kube-system; else by a Service of its chart, listed with no page), and vmalert
  detection. An Argo CD Application, an
  AppProject, a CephCluster and a Ceph pool, filesystem or object store
  open on the object page, from Search, Events or a link, like any
  object: their designed content is the Overview, with the Events and
  YAML tabs, Edit and Delete of every object. An object of an integration
  with a screen of its own opens on it: an ApplicationSet on the apps;
  an Alertmanager or a VMAlertmanager opens its own page. The ones that add screens, tiles or panels (metrics,
  log stores, Alertmanager, Argo CD, Rook Ceph, Helm) can be turned off per cluster.
  A metrics store, a log store or an Alertmanager that is not found, or is
  taken for something else, is added by hand on the cluster's page (`integrations/GivenService.kt`):
  what it is and its address as the pods use it, `https://prometheus.monitoring:9090/path`,
  where the scheme gives the port when none is typed. It is reached through
  the API server proxy like the others, so an address outside the cluster is
  refused; a Service the last discovery did not see is told, and may be saved.
  Add asks it once (`integrations/GivenCheck.kt`) and saves it when it answers as
  what it was said to be; else the sheet says what answered (a web page, HTTP 404,
  no running pod, nothing) and the button becomes Add anyway. It is asked before those found, until it is
  turned off or removed, and is kept per cluster. The last
  discovery is kept per cluster, so a failed read never shows as "nothing
  found"; one that failed is made again once the cluster's nodes and pods
  answer, so the cluster page stops saying why it could not be read, and an
  app opened again more than an hour after the last one looks again. Each
  designed page, screen, Now item and action of an
  integration knows the CRD versions it was written for, and reads the
  newest of them the cluster serves, so an operator upgrade that adds a
  version changes nothing until Lookout knows it. A kind served only at
  versions Lookout does not know opens on the generic object page, with
  one gray line: "Lookout's page for Application does not know version
  v1 yet; showing the object as it is.", and offers no action. An
  integration none of whose kinds is served at a known version is listed
  on the cluster's page as found, with "argoproj.io serves v1, a version
  Lookout does not know yet" in gray, adds no view, and Now skips it. On
  an HTTPRoute's page, a Gateway it names that cannot be read gets a row
  with why, under the route's own parents.
- **Argo CD**: the list of apps, the ones that need a look first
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
  resources it manages and those that need a look, opening its Resources
  tab, how the last sync ended under "Last sync" (its phase, when, the
  cause in Argo CD's message, Copy on the title when it failed, and "2
  objects failed" (resources and hooks), which opens the tab on them), every source with the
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
  last sync, Hooks, Orphaned, and a Kind chip for one kind (with its group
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
  and in that sheet: the commit on GitHub, GitLab and Codeberg, where the
  address of one is known, the repository on any other forge; a Helm chart
  and an OCI source have none.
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
  started, so the sync Argo CD starts then shows at once), then the
  page goes back to its poll (where the cluster refuses the watch, it is
  read every 5 s meanwhile). A sync shows its phase in words, "3 of 5
  resources synced" with a bar, the hooks that run (PreSync, PostSync) or
  the sync wave it is at when the app's resources span several, Argo CD's
  message, how long it has run, and the resources that failed, run or wait,
  each opening its object; Terminate takes the place of Sync meanwhile.
  Once it ends the block says how: synced to which revision and in how
  long, or what failed. A refresh says "Refreshing" until Argo CD has
  removed its `argocd.argoproj.io/refresh` annotation or compared the app
  again (`status.reconciledAt` later than before the request), then what it
  found ("OutOfSync at 1a2b3c4", "Still Synced at 1a2b3c4"), or that it is
  not done after 2 min; Refresh and Hard refresh turn meanwhile. The line
  above the action bar says the same in a few words.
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
- **Helm**: the releases installed with the helm CLI or library, read from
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
    headline: "Revision 2 failed", Helm's reason under it), the notes and
    the values. The objects the manifest names are on the Resources tab,
    one row each with what Lookout's search index holds of it: the problem
    it sees (a Deployment whose pods fail), or "Missing" for an object of a
    kind the index lists everywhere that is not in the cluster, in a
    namespace it holds objects of that kind in, when the index was read in
    this run after the release last changed (a Job or a Pod, which the
    cluster deletes by itself, is never missing); the
    Overview has a row counting them and those that need a look. An object
    opens its page where the cluster serves its kind, and is plain text
    where it does not. The page has the Overview, Resources and YAML tabs of
    an object page:
    the status is the headline, and the YAML tab is the manifest of the
    latest revision, with the find and copy of any YAML tab. It holds the
    Secrets the chart renders, so it is masked like the values until Show,
    and its copy is marked sensitive. A release is no Kubernetes object: no
    Events tab.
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
    shows on the cluster's page as "cannot list Secrets", without a view,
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
    does not reproduce. A release that Flux manages is reconciled from its
    HelmRelease.
- **Rook Ceph**: the Ceph view is the object page of a CephCluster, with
  its Events and YAML tabs. With several, a chip per cluster under the
  header (its namespace, a glyph when it is not healthy) chooses, and the
  one that needs a look first shows: errors, warnings, then the healthy.
  A health the operator has not checked for 10 minutes (and five of its own
  intervals) is not taken for the health of now: Now says "Ceph not checked"
  with when it last was, and so does the page.
  Now's tile reads that same cluster. A cluster shows its namespace and
  version, its health only when that is not `HEALTH_OK`, its phase and
  message while Rook is not done with it, and its health checks by what
  they threaten (data out of reach, then lost copies and daemons, slow
  operations, settings last). Capacity reads in fitting binary units (GiB,
  TiB): used, total, free.
  - **Placement groups**, with a metrics store in use that scrapes the
    Prometheus module of the ceph-mgr: how many there are, are active and
    are clean, then one line per state that is not the good one, worst
    first (inactive, down, incomplete, stale, inconsistent; then degraded,
    undersized; then peering, recovering, backfilling, remapped), the
    recovery rate in objects and bytes per second, and the objects
    degraded, misplaced and unfound. One query reads it all
    (`ceph_pg_*`, `ceph_osd_up`, `ceph_osd_in`, `ceph_pool_*`,
    `ceph_num_objects_*`); series are matched to a cluster by their
    `namespace` label, and a single cluster takes them whatever their
    labels. Without a store the section says so in a line, and the health
    checks carry what the CephCluster reports; a store without Ceph series
    says that the ceph-mgr is not scraped.
  - **OSDs**: how many are up, then one row each, the ones that are down
    first. A row names the OSD, its machine and device class, and says why
    it is down as far as Rook's pods tell: its node is not ready, its pod
    is being deleted, cannot be scheduled (with the scheduler's words),
    fails (CrashLoopBackOff), has not started or is not ready, or its
    Deployment is scaled to 0 or has no pod. The metrics add what the pods
    cannot: an OSD Ceph counts down while its pod runs, and one that is
    out. A row opens the OSD's pod, or its Deployment when it has none.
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
- **Talos** (an integration): with a talosconfig paired to the cluster,
  the Machines tab fills in through the Talos API, and etcd per member: quorum and
  failures it survives, leader, database in use, raft progress, alarms, and
  what to look at. When a control plane the context names is off, the next
  one is used. A context with no endpoint is reached on the cluster's API
  server host. Without Talos, Machines shows Kubernetes nodes only.
  When the node list cannot be read (the API server silent, or refusing the
  credentials) or the credentials may not list nodes, Machines lists the
  machines from the Talos API alone under "Kubernetes is not read"
  (`TalosRoster`, `ClusterData.talosRoster`): the cluster members the
  endpoint discovered, etcd's members and the talosconfig's nodes, each
  once, control planes first. A row has the machine's role and etcd
  membership (a control plane etcd does not list is flagged), its Talos
  version and address, its load, unhealthy services and the fleet's health
  findings, and opens the machine's page on its Talos address, which stands
  on Talos alone. Now says "Talos answers. Machines and etcd are still
  available." in a gray note under the failure while the Talos API answers,
  which opens Machines, and its etcd tile opens through the talosconfig's endpoint.
  etcd's member list answers only with a leader: without one (quorum lost)
  it fails with "no leader" after several seconds, so it is given 4 s, and
  each control plane the cluster discovered is then asked for its own
  member's status (`TalosClient.etcdViews`). The etcd screen says so above
  the cards; a member that does not answer keeps its card. Now's etcd tile
  reads the members the same way: without a leader it counts those that
  answer, amber, as "etcd members, no leader". A control plane's page links
  to etcd by name.
  **etcd snapshot.** Save snapshot on the etcd screen (from any member that
  answered, the leader first) and Save etcd snapshot in the menu of a
  control plane's page (a machine that runs etcd) take a snapshot as
  `talosctl etcd snapshot` does (`MachineService.EtcdSnapshot`,
  `ClusterData.etcdSnapshot`). The sheet (`ui/machines/EtcdSnapshotSheet.kt`)
  names the cluster and the machine, its database size, and that the
  snapshot holds every Secret of the cluster. Its button asks for the device
  unlock, every time, then the system's file picker offers
  `etcd-<machine>-<UTC time>.db`, and the snapshot is written straight into
  the picked document a chunk at a time (`EtcdSnapshots.save`): no copy in
  the app's storage, nothing kept once written. A line shows the bytes
  written and the database's size, which bounds the snapshot (free pages
  past the last one in use are not sent), over a running bar, and Cancel; the sheet
  does not close with a swipe meanwhile. The SHA-256 etcd appends is
  checked on the way, as a restore checks it: a snapshot without it or
  that does not match fails. A save that fails, is cancelled or is left
  (the page closed) deletes the document; one the provider will not delete
  is named in red for the person to delete. If the app is stopped mid-save (swiped from Recents, killed in
  the background), the document's URI, recorded in the app's no-backup
  storage while the save runs (`SnapshotLeftovers`, `SnapshotDocument`,
  with its grant kept across a restart), is deleted at the next start, and
  a dialog says so once, or names the file to delete when it could not be
  removed. The sheet says this under its first line. Once saved, the sheet tells its
  size, the machine and the time it was taken, and the file's name. The
  read-only switch does not turn it off: it changes nothing on the cluster,
  as a file's download does not, and what it carries waits for the unlock
  instead; only a phone offline turns it off. A talosconfig role without
  `os:etcd:backup` or more is told by the machine's refusal. Restoring is
  not done from the phone: the sheet's Details give the steps
  (`talosctl bootstrap --recover-from`) and open the Talos disaster
  recovery guide. The demo refuses it: it holds no etcd database.
  The page of the cluster in use has a Talos section of its own when a
  node reports Talos, the nodes cannot be read (none was ever read: the
  API down when the cluster was added, or their list refused) or a
  talosconfig is paired (none while discovery has
  not answered), right after how the cluster is reached and signed in to and
  before access, versions and integrations: one row, "Paired · lookout-demo,
  os:admin" (the context and the roles of its certificate) or "Not paired",
  which opens the Talos page. A talosconfig for a cluster that shows no
  such section is added from Settings while that cluster is in use: File,
  Paste or Scan under the clusters, and the import sheet pairs it with the
  cluster in use, which then shows the section. The "Talos resources,
  every machine" row of Browse and chip of Machines, and the Talos lines of
  Machines, show only once a talosconfig is paired. That page has three parts:
  - the state, on a plain card: "Paired" or "Not paired",
    what Kubernetes says of the nodes ("Kubernetes reports Talos v1.14.7 on
    6 of 6 nodes.", read from the OS image the kubelets report, so it holds
    with or without a talosconfig) and, not paired, what a talosconfig adds.
    Paired, chips under it open what the pairing gives, by name: Machines,
    etcd and the Talos resources of every machine;
  - "Talosconfigs on this device": one row per context, flat, each with its
    own Remove at its end. A row is a radio button, and the
    one the cluster uses is the one picked; "None" at the end leaves the
    cluster with its Kubernetes nodes only, and that choice is kept: a
    context named like the cluster is not paired in its place. A row has
    the context's name, its endpoints (or the host of the cluster's API
    server, said to be that, when the file lists none), and what its client
    certificate says, read from the file and never asked of a machine: its
    Talos roles (`os:admin`, `os:operator`, `os:reader`) and the day it
    ends, flagged as a warning in its last 30 days and as a failure once it
    is over. A context that cannot be used says why and cannot be picked.
    Remove takes that context alone off the device: its talosconfig is stored
    again without it (the contexts left, with the fields Lookout reads of
    them and no other: endpoints, nodes, ca, crt, key),
    and the file goes with its last context. It asks first, naming the
    context, the contexts that stay in its file or that the file goes too,
    and the clusters paired with it, which then use none;
  - "Add a talosconfig": File, Paste and Scan side by side, File filled
    while the device holds no talosconfig, and a link to the Talos part of
    `docs/reaching-a-cluster.md`.
- **Talos machine, live**: a machine's page reads the Talos machine API, each
  section on its own call and its own line of state (reading, the error in
  plain words, or the data). Resources, on the Overview, shows the
  CPU time spent working between the last two readings (so it appears with
  the second one), memory in use and, once open, the load averages, the
  memory's cache ("6.2Gi of cache": the page cache, buffers and reclaimable kernel memory,
  mostly given back when asked; left out beside a store's memory, read at
  another time) and swap where the machine has some, read again every 10 s while the page
  shows. A 1 minute load above the CPU count is flagged, folded too, with one
  line saying that tasks wait for a CPU or a disk. The rest is on the System tab. Mounts list what holds data, the fullest first, with size, used and
  percent; one above 85 % is flagged, and a tap opens its files. Each
  filesystem has one line, at its shortest path: the layers of containers
  and the memory volumes of pods (tokens, secrets, shared memory) are left
  out unless one is nearly full, as is the read-only root of Talos, and an
  overlay that repeats the numbers of the filesystem under it (`/opt` over
  `/var`). A volume the kubelet mounted for pods is named by its claim
  (`namespace/name`, from the claims of the cluster, read only when a mount
  is a volume), else by its volume (`pvc-...`), which its path holds; the
  path itself, with its pod UID, stays in the copied rows and is what a tap
  opens. Processes
  and Network connections open on a tap and are read only while open, every
  10 s: processes by resident memory or CPU time, the first 30 then "Show
  all", with PID, state, threads and command line; sockets of the host
  network with their process, the listening ones or all of them. Each list
  has a copy button that copies its rows as tab-separated lines. A call the
  talosconfig's role may not make says so ("the role of this talosconfig may
  not read this"), and so does a call an older Talos lacks; when the machine
  gives its own reason for not implementing a call (etcd asked of a worker),
  that reason is shown instead.
- **Talos files**: "Files" on a machine's page lists a directory and reads a
  file through the Talos API (`talosctl ls` and `read`; on Talos 1.14 an
  `os:reader` talosconfig may list, and reading a file takes `os:admin`).
  Talos files are read-only by design: the Talos API has no call that writes
  one. Each path is a page, so Back returns to the directory it came from.
  The path shows whole under the header, in mono, wrapped over as many lines
  as it takes, its last step in the brighter color; a tap on it, or Go to in
  the action bar, opens a sheet with every directory above, the nearest
  first, and a field to type any path into.
  - **What a file is** is told by its first bytes, not its name: JPEG, PNG,
    GIF and WebP by their magic numbers, text when the bytes read hold no
    NUL, bytes without a view otherwise. A text shows its first 256 KiB,
    says when it was cut, and copies. An image up to 8 MiB is read whole and
    decoded no larger than 2048 pixels on a side, with its size in pixels; a
    larger one shows its facts only. Devices, pipes and sockets are not
    shown.
  - **Rows.** A file's row carries its size and, at its end, a menu with
    Preview (for a name that promises text or an image), Download and Share.
    A tap opens the preview; a file whose name says it has none (audio,
    video, archives and the like) opens a sheet with its name, size and
    type, Download and Share. A device, raw memory or an open descriptor
    says why it is not read and has no action.
  - **Download and Share** read the file whole through the same `read`
    stream, a chunk at a time as Talos sends it, into a copy in the
    app's cache, so its size never weighs on memory; a line above the action
    bar shows the bytes received of the size the machine listed, and Cancel
    drops the call. Download asks where the file goes first (the system's
    file picker), then copies the cache copy there; Share hands it to the
    share sheet through the FileProvider. The cache copy is deleted once
    downloaded, when the transfer fails or is cancelled, when the page is
    left or the next transfer starts (a shared copy lives until then, for
    the app that reads it), and at the next start of the app if one was
    left. A document the picker made for a transfer that did not finish is
    removed. The read-only switch of a cluster does not concern them: they
    are reads, as the page that shows the file is.
  - **Credentials.** One gate (`talos/TalosFileGate.kt`) decides which files
    hold credentials: `/system/secrets`, `/system/state` (the machine
    configuration), `/var/lib/etcd`, `/var/lib/kubelet/pki`,
    `/etc/kubernetes/pki`, any `pki` directory, any path naming `secret`,
    service account token volumes, `*.key` and keystore files, kubeconfigs
    and talosconfigs, SSH keys, and under `/proc` what shows a process's
    environment, memory map or files. A symbolic link is judged by where it
    leads too. Such an entry carries a lock and "Credentials" with the
    reason under its name, in a listing and on its page, and keeps every
    action: Preview, Download and Share. Each of them first asks for the
    device unlock (fingerprint, face or screen lock), every time, with a
    prompt that says the file holds credentials; a device without a screen
    lock cannot open one at all, and its page says so. Nothing of such a
    file is read before the unlock. Opening its page asks at once; what is
    shown then is held by that page only, never by the cache of reads, is
    gone when the page is left or refreshed, and stays out of screenshots
    and of the recent apps (`FLAG_SECURE` while it shows). A copy of it to
    the clipboard is flagged sensitive.
    What a text holds is judged too, whatever the file is called: a private
    key, a machine configuration, a kubeconfig with credentials or a
    registry login. Found in the first 256 KiB, the text is dropped and the
    page shows the mark and asks for the unlock, then reads it again. Found
    further on during a download or a share, the transfer stops where it
    is, the call to the machine held open and the chunk that showed it not
    yet written, asks for the unlock, and goes on from there without
    reading anything twice; an unlock that is not given ends it and deletes
    the copy. Other bytes cannot be judged, so an image or any other binary
    file leaves the device only after the unlock as well, asked before the
    transfer when the name or the first bytes say the file is not text,
    and after it, before anything is handed over, for a file that turned
    out not to be text on the way. An image that holds no credentials
    previews without the unlock: a preview stays on the screen. Nothing
    read is logged. Only what is no file at all is refused: `/dev`,
    devices, pipes and sockets, raw memory (`/proc/kcore` and a process's
    `mem`), a process's open descriptors (`/proc/*/fd/*`), the same seen
    through a process's `root` or `cwd`, and what the Talos API itself
    refuses. The
    gate of Talos resources (`talos/TalosGate.kt`) follows the same rule
    for the types that hold secrets (see Talos resources).
  - **Limits.** A link in the middle of a typed path is resolved by the
    machine, so only the content check covers it, and application secrets
    under an unremarkable name and format are not recognised: they open
    like any other text. A directory that holds credentials lists without
    the unlock: names are shown, each file behind its own. The Talos API
    sends a file from its start to the end it has when read: a file being
    written downloads as it was at that moment, the progress line counts
    against the size listed before, and a file that shrank or grew ends
    short of or past it. There is no resume: a transfer that fails starts
    over. A talosconfig with the `os:reader` role lists and cannot read, so
    a download fails with what the role may not do. A copy needs as much
    free space in the app's cache as the file, and a download as much again
    where it goes.
- **Files of a claim**: on a cluster with a talosconfig, the page of a
  PersistentVolumeClaim has "Files". It opens the Files screen of the Talos
  machine a running pod that mounts the claim is on, at the directory the
  volume is in: the path of a hostPath or local PersistentVolume, or the
  kubelet's `pods/<pod uid>/volumes/kubernetes.io~csi/<volume>/mount` for a
  CSI one (`kube/VolumeFiles.kt`). Nothing runs in the cluster for it: no
  exec, no helper pod. Everything above applies, the gate included. The
  action is dimmed with the reason when no running pod mounts the claim,
  when its pods run on no Talos machine, and for a block volume.
- **Talos resources**: a machine's System tab ends with what `talosctl get` reads
  (COSI resources). Shortcuts open the usual ones (machine status,
  diagnostics, members, addresses, links, routes, volumes and more), and "All
  types" lists every type the cluster defines, with a filter. A type opens its
  resources on that machine, in the rows Search lists objects in: id and the
  columns `talosctl get` prints, with a health glyph in front where the spec
  says it (`ready`, `healthy`, `synced`, `nodeReady`, `status.ready`). Where
  the id is a key or a number, the row and its page are called by what the
  spec names the resource, and the id comes under it: a KubeSpan peer by its
  label, else its endpoint (its id is a WireGuard public key), an affiliate
  by its hostname, an extension by its name, and any other resource whose id
  is a number or a long key by its label, hostname, name, endpoint or
  address. A column or a field that counts bytes (`receiveBytes`, `size`)
  reads as a size, with the exact count next to it on the page. A row
  opens the page of its resource, the same page a Kubernetes object has: the
  name and "machine · type" in the header with a copy menu (id, name, type),
  then the Overview and YAML tabs (no Events or Metrics: a resource has
  neither). The Overview gives its details (namespace, the id when the page
  goes by another name, version, phase, owner, when it was created and
  updated), its labels and the top-level fields of its spec as key and value
  rows; a nested object or list shows as YAML under its key and folds, with
  its size, when it is longer than 3 lines. YAML is the whole resource,
  colored, with the same find as the YAML tab of an object. Back returns
  to the list.
  The list and the page follow the COSI `Watch` call while shown (the header
  says "Live"): events are gathered for 300 ms, as the API server's are, and
  a resource that goes away while its page shows leaves what it last held,
  marked as gone. When the watch fails, sends nothing in 10 s or the machine
  does not have the call, they are read again every 30 s instead (the header
  says so), and the watch is tried again every minute unless the machine
  lacks it or refuses it. A talosconfig is
  usually `os:admin` and the server hands over secrets to whoever asks, so
  Lookout decides itself which types hold them (`talos/TalosGate.kt`): types
  marked sensitive, the `secrets` namespace, the machine configuration, the
  control plane's manifests (they hold the bootstrap token's Secret) and
  the machine token SideroLink authenticates with. They are listed like any
  other type in the type picker, the fleet view and Search, with a lock and
  "Credentials" with the reason, so the unlock is known before the tap.
  Nothing of such a type is requested before the device unlock: not its
  list, not a resource, not a watch, not even its ids (the COSI API has no
  list of ids alone, its list sends every spec). Opening its list, its page
  or its fleet view asks for the unlock at once, each time, with a prompt
  that names the type; a device without a screen lock cannot open one, and
  the screen says so. Then it is read once (no watch, no poll, one call per
  machine in the fleet view behind one unlock), held by that screen only,
  never by the cache of reads, and gone when the screen is left; Read again
  and a pull ask the unlock again. While it shows, the window stays out of
  screenshots and of the recent apps (`FLAG_SECURE`), and every copy, by a
  button, a menu or a selection, is flagged sensitive. The machine token
  stays masked on top of that, until Show. The demo cluster holds none of
  these types and refuses a read of one; its screens say so without asking
  for the unlock.
  Ids, column values, every field of a page and the YAML each have a copy
  action. "Talos resources,
  every machine" on the Machines tab reads one type
  across the fleet: the type picker (on Browse, the same row lists
  the types in Search, as `is:talos`), then a header per machine with the same
  rows, each opening the same page, one call per machine (the first 12; a
  chip reads any other alone), read again every 5 minutes while shown and on
  a pull; the fleet view keeps to reads, a watch per machine being a
  connection each. A machine that is still
  answering or cannot be reached takes one line under its header, after the ones that
  answered. In thumb reach, chips narrow the view to one machine and a field
  filters rows by value (id, columns and YAML; the id alone for the masked
  token), with a count such as "2 of 6 machines match". For a type that
  holds secrets the view reads each machine once after one unlock, and a
  pull asks it again.
- **Settings**: clusters from a kubeconfig file, the clipboard or QR codes
  (**File**, **Paste**, **Scan**), which also take the AWS CLI's
  `~/.aws/config` and `~/.aws/credentials` (see Cloud sign-in), encrypted with an Android Keystore key
  ([reaching-a-cluster.md](reaching-a-cluster.md) has how the device reaches
  the API server, which kubeconfig fields are read and the format of the
  codes). A context stored already under the same name for the same server
  takes the credentials of an imported file and keeps its settings (name,
  color, read-only switch, pins, Talos pairing), whatever else either file
  holds; the others are added, and the sheet says which is which. A context
  whose name is stored for another server is added as a second cluster: the
  sheet names that server, and it starts read-only when the stored one is. Each context,
  on the sheet and in the first run, says in amber when the certificate of its
  server or of its OpenID Connect issuer is not checked, then the proxy it goes
  through and who it acts as. One stored already also names what is not as
  stored: that check, the proxy, the CA, the TLS server name, the identity. A stored file
  Lookout can no longer open (the Keystore key that sealed it is gone, as
  after a restore from a backup, or it no longer reads as a kubeconfig) is
  listed under the clusters with when it was stored, why, and **Remove**,
  which deletes it. Another app
  can also share a kubeconfig, a talosconfig or an AWS config with Lookout, as text or as a
  file, or open the file with it. What is picked, pasted, shared or scanned
  waits behind the app lock, then a sheet lists its contexts with where each
  leads or what keeps it from working (the field, its line, the fix; a file
  that is not YAML, or holds a character YAML does not allow, such as a
  pasted control character, is refused with its line), says when
  it replaces a stored file and which cluster a talosconfig is paired with,
  and stores it on **Add** only. A talosconfig replaces the stored contexts
  of its names, one by one, wherever they are stored: a context that comes
  in again takes the place of the stored one and the clusters paired with it
  keep it, a new one is added, and no context shows twice. Where two stored
  files hold a context of the same name, the one with the same endpoints is
  replaced, and none when no endpoints match. The scan asks for the camera when it
  opens, takes the codes of a file in any order and says which parts are
  still missing; under the camera it shows the one-line command that draws
  the codes on the computer, to copy or send there. The `tls-server-name` of a cluster is the
  name asked of the API server and checked in its certificate, and its
  `proxy-url` (`http://`, `https://`, `socks5://`, with a user and a
  password) carries every connection to that API server: lists, watches,
  logs, shells and port-forwards. Each cluster has its own page: under
  Connection, why the cluster in use cannot be read, when Now's nodes or
  pods failed for a reason of the way or the credentials (the sentence of
  Now, and the failure in its own words folded under Details; the other
  sections then keep what they had or say "Not read" in gray, and do not
  repeat it; discovery's failures are put in the same kinds), in amber that
  the server's certificate is not checked (`insecure-skip-tls-verify`), that server
  name and that proxy when the kubeconfig sets them, the proxy's password
  masked, and until when the kubeconfig's client certificate is valid,
  read from the file and never asked of the server, flagged as a warning in
  its last 14 days and as a failure once it is over (the line of the
  talosconfig certificate on the Talos page); its versions (Kubernetes, and
  Talos when a talosconfig reaches a control plane), its integrations with their
  switches and Rescan (a row whose integration adds a view, Argo CD apps,
  Ceph or Alerts, opens it), Talos, Clear cache, and Remove, which drops
  what was kept for the cluster. While Rescan runs its button is dimmed
  and turns; when it ends, the line above the actions says what changed:
  "6 integrations found · new: Argo CD · gone: Loki", "Nothing changed", or
  why it failed, in the plain words of any read and the failing color.
  Clear cache forgets what was read for the
  cluster (the saved Now and Events, every read in memory, the integrations
  found) and keeps the person's choices (pins, snoozes, recent
  objects, switches, read-only, sign-in, talosconfig). A cluster that is not in use only offers to be used,
  cleared, renamed or removed.
  Under Safety, the cluster gets a color and Read-only. The color (red,
  orange, green, blue, violet, magenta, or none, the default) fills the
  status bar and draws a thin line on the edge of the tabs while the
  cluster is in use, on every page and in the YAML editor, and shows as a
  dot or a fill beside its name wherever a cluster is picked or a change
  names it ("On ● name" under the title of each change sheet, and "On
  name" as the title of the unlock); a cluster without one shows no mark.
  Rename, in the menu of the page, gives the cluster a name of its own,
  kept on the device with its other settings and never written into the
  kubeconfig: a field opened on the name in use and selected, a clear icon, and "Use
  the kubeconfig name" to go back (an empty field does the same). The name
  shows wherever the cluster is named: Now's cluster pill and its sheet,
  the rows of Settings, the title of the cluster page, the widget, the
  headers of etcd and the Talos page, Browse's "N objects in" line, the port-forward notification, the line "On ● name" of each
  change sheet, the target of each shell and forward, and the title of
  each unlock. The cluster page keeps the context name in a line
  under its title. Links still name the context, which is what other
  devices know. Removing the kubeconfig forgets the names of its contexts.
  Act as, right after the sign-in, sets who every call to the cluster acts
  as (`kubectl --as`): a user and its groups, a UID and extra fields under
  Details, from the kubeconfig's `as` fields until changed, kept on the
  device and never written into the kubeconfig. Change opens a sheet with
  those fields (printable ASCII only, a header carries nothing else); saving
  asks for no unlock, closes the cluster's shells and port-forwards, forgets
  what was read as the identity before, as Clear cache does, and every
  screen (Now, an object's page, a live log) reads anew; "Back to the kubeconfig's" returns to
  the file's `as`. The user acted as shows wherever the cluster is named for
  a change or a switch: "as alice" on Now's pill (before the server), its
  compact line, the rail, the rows of the cluster sheet and Settings, after
  "On ● name" on each change sheet, and in the subtitle of the unlock. The
  access reviews run as that user too, so Access lists what it may read. A
  role that may not impersonate is one failure of the cluster, told as
  refused credentials are ("Act as refused", what to allow, the API
  server's words under Details), never a list refused on each page.
  A talosconfig is paired on import, by hand, or by name (`admin@lab` and
  `lab`). App lock: fingerprint or screen lock when Lookout starts and when
  it comes back after a chosen time away (right away to 15 min); turning it
  on or off asks too. The lock is a window over every other one: a sheet, a
  dialog or the YAML editor left open is under it, with what was typed kept,
  and the setup of a widget is behind it too. While it is on, Recents shows no picture of the app
  (Android 13 and later), whatever the time chosen: Android takes that
  picture when the app leaves and never again while it is away, so one kept
  for a short absence would show the last screen before the lock after a
  long one. On return the system shows an empty page in the app's own
  background until the app has drawn, the screen within the time chosen,
  the lock after it.
  Theme: Auto (the default) follows the device, Light and Dark stay put. The
  switch applies at once, logs and YAML included, and the splash screen
  already wears the chosen theme on Android 12 and later.
  About, at the bottom: the versions of Lookout (build, channel, commit),
  each copyable and all at once; Report a problem, which opens a GitHub issue
  with those versions and the Kubernetes and Talos versions of the cluster in
  use filled in, and nothing that names a cluster; credits and the open-source licenses of
  every dependency, listed at build time by the AboutLibraries plugin.
- **Screenshots**: a page that shows credentials (a value of a Secret, its form
  or YAML, the values of a Helm release, a locked file or type of Talos) is
  kept out of screenshots (`SecureWindow`). When one is refused, a toast offers
  Allow the next, for one screenshot within a minute while a credential shows,
  or Always allow, which turns on Screenshots of secrets in Settings, under
  Security, off by default. Android 14 and later tell the app of a screenshot
  taken with the buttons of the device, refused or not, and show their own
  note about it; before, there is no toast and Settings is the way. Recents
  shows no picture of such a page even when they are allowed (Android 13 and
  later).
- **Limited access**: credentials bound to one or a few namespaces work.
  When they cannot list across the cluster (the API server says so in a
  `SelfSubjectAccessReview`, or answers 403), Lookout reads the same lists
  in the namespace of the kubeconfig context and in the namespaces added on
  the cluster page, and merges them: Now, the search index, Events (a list
  and a watch per namespace) and the object pages show what those
  namespaces hold, with no failure line for the rest. A
  `SelfSubjectRulesReview` per namespace tells which kinds it lets list, so
  the others are not asked. A list refused as a whole, a kind without a
  namespace (nodes, namespaces, storage classes) or one no namespace lets
  read, is refused, never empty: its read fails as not allowed, as any
  page that reads it says. Machines says once that nodes cannot be listed.
  The cluster page lists, a row each, the namespaces read (the one of the
  kubeconfig says so, the added ones have Remove), and names, a line each,
  the lists refused across the cluster and the integrations Now cannot read.
  The page of a workload (Deployment, StatefulSet, DaemonSet, ReplicaSet,
  Job) or of a PodDisruptionBudget whose pods may not be listed shows the
  rest of what it read (the Services in front of its pods too) and the
  actions that need no pod (Edit, Delete and its sheet, Restart and Scale
  where the kind has them; Logs, Shell and port forwarding need one), and
  says under Pods (Pods covered for a budget), in a gray notice with See access, that these
  credentials may not list the pods in its namespace. So do the pages
  whose pods are a part of them: a Namespace (without its figures of pods
  ready, failing and objects), a PersistentVolumeClaim (under Mounted by,
  without its count of pods that mount it; its Files says the machine that
  holds its files is not known), a VerticalPodAutoscaler
  (whose containers then show no requests of running pods), and a
  Prometheus, PrometheusAgent, Alertmanager or ThanosRuler of the
  Prometheus operator and a VMAlertmanager. A pod list refused for the
  credentials themselves (a 401, a 403 for `system:anonymous`, a client
  certificate refused at the handshake) fails the page with that notice,
  as on a workload's, never as no pods.
  On Now a refused list's tile (nodes, pods, warnings, Argo CD apps, Ceph)
  says "Not allowed" in place of a count, and the other lists are still
  looked at. When any list Now reads was refused across the cluster (nodes,
  pods, events, Jobs, CronJobs, claims, workloads, a list of an
  integration in use), or the read Now makes of an integration in use was
  refused, an empty Now says "Nothing found in what you may read", never
  "Nothing needs you", and a gray note under it ("These credentials may not
  read everything") opens the cluster's access. Reads
  made through a service or a kubelet (alert rules, volume fill) are not
  counted. Until the access was read after the core lists and the events
  answered (a list that answers and starts their watch counts, even with
  nothing kept from before), an empty Now says "Checking…"; while the
  nodes or the pods fail (offline, say), the headline last saved stays. A read made of several lists
  (Flux, Velero, Kopiur, the scrapes of the monitoring operators, Helm's
  two storages, the workloads short of pods) keeps the lists it may read
  and fails as refused only when no kind the cluster serves answered;
  with one of them refused, what it found is not all there is, and Now
  does not call that quiet either. The widget does the same for its
  headline and its tiles, and does not call a cluster quiet while its
  access is not known. Search says in a gray line which kinds it did not
  search because these credentials may not list them, and says only that
  when the query's `kind:` is one of them. The cluster page says under
  Access that the access is limited and to which namespaces, with a field
  to add a namespace and Remove on each added one (the list is kept per
  cluster); it names every other list refused across the cluster the way
  kubectl does (`jobs.batch`), and the integrations in use whose read was
  refused, so the line Now links from always lands on what it means. The
  section does not show for credentials that may read all of it. A refusal
  is not for good: the list is asked across the cluster again with a later
  read, after 25 s at first, then twice as long each time, up to 5 min, so
  what an API server refuses while it starts, or a role given meanwhile, is
  read without anything to do. Clear cache or importing the kubeconfig
  again asks anew at once. Writes, shells and port-forwards name their
  namespace and are sent as before, behind the same gate.
- **OIDC sign-in**: a kubeconfig user that runs the kubelogin exec plugin
  (`kubectl oidc-login get-token`, `kubelogin get-token` or
  `kubectl-oidc_login get-token`) signs in from the device, which cannot run
  the plugin: Lookout reads `--oidc-issuer-url`, `--oidc-client-id`,
  `--oidc-client-secret`, `--oidc-extra-scope`, `--certificate-authority-data`,
  `--insecure-skip-tls-verify`, `--grant-type` and `--listen-address` from
  its arguments and does the flow itself. The plugins of the clouds are
  next (Cloud sign-in). Any other exec plugin, and a
  kubelogin without an issuer or a client ID, cannot be used, and its
  cluster says why: its row reads "Sign-in needed: Lookout cannot run
  <program>", and the whole sentence (a token or a client certificate
  embedded in the kubeconfig works) waits under Details. The cluster's page
  and the first run link to the recipe for an identity of the device's
  own, opened in the browser
  ([An identity for the device](reaching-a-cluster.md#an-identity-for-the-device)).
  - **Device grant** when the issuer's discovery document has a
    `device_authorization_endpoint`: the sheet shows the code and the
    address, both copyable, opens the address in a Custom Tab on request,
    and polls the token endpoint as RFC 8628 says (the issuer's interval, 5 s
    more for good on `slow_down`, until the code expires). The address can as
    well be opened on another device.
  - **Authorization code with PKCE** when the issuer has no device endpoint,
    refuses the device request, when the kubeconfig says
    `--grant-type=authcode`, or on request from the sheet. The redirect is
    the one of kubelogin, `http://localhost:8000` (then `18000`, or the ports
    of `--listen-address`), which Lookout listens on, on the loopback
    interface only, while the sign-in runs: a client registered for
    kubelogin needs no other redirect URI. The browser is then sent to
    `<application id>:/oidc` (`casa.nerds.lookout:/oidc` for Lookout),
    which only brings that app back.
  - The ID token is the bearer token. With a refresh token (most issuers
    give one for `--oidc-extra-scope=offline_access`) it is renewed a minute
    before it expires, and once when the API server answers 401. When the
    issuer refuses the renewal, or the ID token expires without a refresh
    token, the reads stop and Now and the cluster's page offer **Sign in
    again**. An issuer that cannot be reached signs nobody out.
  - The cluster's page shows the issuer, the client ID, who is signed in
    (the `email` claim, else `sub`) and when the ID token expires, with
    **Sign in again** and **Sign out**, which removes the tokens from the
    device. The claims are read without checking the signature: the API
    server checks it on every request.
  - Tokens are stored encrypted like kubeconfigs, one file per cluster, and
    are never logged or shown: not in YAML, not in a copy menu.
- **Cloud sign-in**: a kubeconfig user that runs the exec plugin of a cloud
  signs in from the device too. Lookout recognizes the plugin from the
  kubeconfigs the clouds' own tools write, asks once for credentials, checks
  them with the cloud, and makes the same token the plugin would:
  | Plugin | What Lookout asks for | The token |
  |---|---|---|
  | `aws eks get-token`, `aws-iam-authenticator token` (EKS) | An access key (with a session token for temporary keys, and the role of `--role-arn` or `-r` to assume with STS), or IAM Identity Center: start URL, its region, account and role (and the role of `--role-arn` to assume with its credentials), then a code to approve; or the AWS profile the kubeconfig names, from an imported `~/.aws/config` | A presigned STS GetCallerIdentity URL naming the cluster (`k8s-aws-v1.`), signed on the device with SigV4, made again every 14 minutes (EKS takes it for 15) |
  | `gke-gcloud-auth-plugin`, the `gcp` auth provider (GKE) | The ID and secret of an OAuth client of the Desktop type, created in a project of the person's; then Google's sign-in in the browser, for the `cloud-platform` scope | The access token, renewed with the refresh token a minute before it expires |
  | Azure's `kubelogin get-token` (AKS) | A Microsoft Entra ID account, signed in with a code (the device code flow, tenant and client of the kubeconfig), or a service principal's tenant, client ID and secret | An access token for the cluster's `--server-id`, renewed with the refresh token (Entra ID rotates it) or the client secret |
  | `doctl kubernetes cluster kubeconfig exec-credential` (DigitalOcean) | An API token | The cluster's own token, from the API as doctl gets it, made again before its `expires_at` |
  | `rancher token`, `rancher auth get-token` (Rancher) | An API key | The key itself, through Rancher's `/k8s/clusters/` address |

  The region of an EKS cluster comes from `--region`, `AWS_REGION` or
  `AWS_DEFAULT_REGION`, its endpoint or its ARN, then the profile's
  `region`. A Rancher kubeconfig that holds its token
  (Rancher's default) needs nothing of this.
  - **When it asks**: importing a kubeconfig, once past the first run, opens the sheet of each of its
    clusters that signs in at a cloud and has no credentials yet, one after
    the other. Cancel leaves it for later: the cluster's row says "AWS
    sign-in needed" (Google, Azure, DigitalOcean, Rancher) with a **Sign in**
    button, in the first run and in the cluster switcher of Now, and Now
    and the cluster's page show a card "Sign in to AWS to reach this
    cluster" with the cluster and its region. How Lookout does it, the
    program the kubeconfig runs and where the credentials are kept, is under
    Details in that card and in the sheet.
  - **What is checked**: nothing is kept before the cloud took it. STS
    answers GetCallerIdentity for the very URL of an EKS token, Google and
    Entra ID give their tokens, DigitalOcean gives the cluster's credentials,
    Rancher names the key's owner. A refusal shows in the sheet in the
    cloud's own words.
  - **Renewal**: the token lives in memory, made again a minute before it
    expires and once when the API server answers 401; requests that go out
    together share one. When the cloud refuses the credentials (a revoked
    key, a spent refresh token, the same key refused again), the reads stop
    and Now and the cluster's page offer **Sign in again**. A cloud that
    cannot be reached signs nobody out: the token is used while it lasts.
  - **The cluster's page**, signed out, starts with that card and leaves
    out what needs the connection (access, versions, integrations, Talos,
    node shell pods): the card is the one place that says why, and Rescan
    waits in the menu. Signed in, one row reads "Signed in to AWS as" the
    identity (the ARN STS gave, the account's email or username), with when
    the token renews and the kind of credentials kept (never their values),
    then the cluster's own name there (its ARN on EKS), and on EKS the role
    the token is made with (`--role-arn`, or the one entered in the sheet)
    on a row of its own, "Role assumed", whose Change opens the sheet where
    an access key's role is entered (IAM Identity Center assumes the
    kubeconfig's); only those three copy.
    The row's menu has **Sign in again** and **Sign out**, which deletes the
    credentials from the device; refused credentials are deleted from the
    page's menu. EKS, GKE, AKS and DigitalOcean clusters have no Talos row:
    their machines are the cloud's.
  - Credentials are stored encrypted like kubeconfigs, one file per cluster,
    typed into masked fields that the screen's saved state never holds, and
    never logged or shown again. Removing the kubeconfig deletes them. The
    read-only switch and the path of writes are those of any cluster.
  - **AWS profiles**: `~/.aws/config` comes in the ways a kubeconfig does
    (the QR script's AWS entries, a file, the clipboard, a share), its
    credentials file only when it is chosen too. The import sheet lists each
    profile with the way it signs in (IAM Identity Center with its role and
    account and start URL, an access key, a role assumed with either) or why
    a device cannot (`credential_process`, `credential_source`, a web
    identity token file, an MFA code, an external ID, a chain of roles), says
    how many profiles hold an access key, and the lines it skipped. Only the
    settings a sign-in uses are kept, encrypted in one file. The sheet of an
    EKS cluster whose kubeconfig names an imported profile (or none, with a
    `default` profile) starts from it: what it is and one button, **Get a
    code** or **Check and keep**, with **Enter other credentials** for the
    form. When the profile was not imported, the sheet says so with **File**,
    **Paste** and **Scan**; a scan closes the sheet and the import opens it
    again. A profile whose access key is in the credentials file left on the
    laptop gets the form, its role filled in. Settings lists the imported
    profiles, with **Remove**. [reaching-a-cluster.md](reaching-a-cluster.md#aws-profiles)
    has every shape.
- **First run**: a first start with no cluster opens on a welcome, which
  says what Lookout does and offers **Add a cluster** or **Explore a demo
  cluster**. It is not shown again: each of its choices has its own place
  in Settings.
  - **Add a cluster**: a kubeconfig from a file, the clipboard or QR codes,
    or shared from another app.
  - **Clusters found**: every cluster of the kubeconfig, ticked. What is
    unticked is not stored, credentials included. The pencil gives a name
    (a cloud's long context starts with the cluster's own) and a color. One
    that cannot open says why and cannot be ticked. **Start read-only** is
    on for all of them; each has its switch on its page afterwards.
  - **Clusters added**: Lookout tries the one in use and shows its
    Kubernetes version and nodes, or why it does not answer. Another can be
    picked to open first, and one that signs in has its **Sign in** button.
    Under "Optional": the talosconfig, once the cluster's nodes report Talos
    or could not be read, the app lock and, on a build that follows a
    release channel, automatic updates.
- **Demo cluster**: "Explore a demo cluster", on the welcome of the first
  run and in Settings under **Add a kubeconfig**, adds `lookout-demo` and
  puts it in use: a small homelab held in the app (six machines, media, home
  automation, monitoring, PostgreSQL, Argo CD, cert-manager, a Gateway, Rook
  Ceph) with its problems to find: a crash-looping pod, a pod nothing can
  schedule, a failed backup Job, two firing alerts, a photo library filling
  up and a database volume nearly full. It is the Docker Talos
  demo of `mise run dev:demo` as `dev/demo/capture.py` read it, its times
  moved at every read so it stays as old as it was then. Every screen runs
  on it as on a cluster: discovery, Now, workloads, pods with a few log
  lines per container, events, search, the integrations' pages. It is read
  only and offline: every change, shell and port-forward is refused with
  "The demo cluster is read-only", and nothing reaches the network. A
  change is refused after its dry run, which the demo answers: the sheet
  shows the request and what it would change, asks for the screen lock, and
  then says the demo took nothing. In `media`, where a webhook that fails
  closed is down, the dry run of a change it checks (a Restart, a claim) is
  refused in the API server's words, as on a cluster. What an Argo CD app manages names it, as
  on a cluster where Argo CD syncs. Its
  Secrets hold obvious fakes (`demo-fake-<key>`). Its six machines answer
  as Talos machines with their own talosconfig paired: Machines, each
  machine's page and tabs, its resources (every type that holds no secrets, all
  of them on `cp-1` and `worker-1`, the light ones on the others), etcd,
  services and their logs, events, processes, sockets, mounts, and a few
  directories and files of each (`/etc`, `/etc/hosts`, a program, of which
  the Files screen shows its size and type; no machine in Docker holds an
  image). Reboots, restarts, etcd changes and the debug shell are refused
  like any change. The kernel log is empty (in Docker it is the host's),
  and there is no metric store (its queries follow a time range a canned
  answer cannot). Its VictoriaLogs answers the history of a log from the
  lines held: those of the current run and of the run before, and of each
  earlier run of a container that restarted, so the history of the
  crash-looping pod shows its error once a run. Its kinds are explained as
  on a cluster: its CRDs carry their upstream schemas and the built-in
  groups their OpenAPI v3 documents, so a kind's Schema page, a CRD's
  Schema tab and the fields a new object starts with work in the demo. A
  "Demo" tag follows its name on Now, in the cluster sheet, in Settings and
  on its page, whose Remove takes it out of the list; importing a kubeconfig
  puts the new cluster in use in its place.
- **Updates**: off by default; a switch in Settings makes Lookout follow the
  GitHub releases of its own channel (see Releases). The card also shows the
  installed build and channel, and checks, downloads and installs on request.
  With the switch on, a release downloaded in the background waits for
  Lookout to be on screen: the next start of Lookout begins its install
  (once per release and start), or Install on its notification does.
  Android asks to confirm every install. When the phone blocks installs
  (a device policy, the "Install unknown apps" switch, Samsung's Auto
  Blocker), the card says which and opens the closest setting, with the
  release page as the other way. Android then closes Lookout; from
  Android 17 it opens it again by itself. Before, it leaves the person where
  they were before Lookout, so a heads-up notification, "Lookout updated to
  <version>", opens it again on a tap; it goes once Lookout is opened.
  Either way, the first screen of the new build is the view the person
  left: the cluster, the tab, the pages opened over it, the list width
  held and the docked log as they were, behind the app lock when it is on.
  That holds for any install over Lookout (an update from the app, a file,
  adb), within an hour of leaving the view; a later start, or one without
  an install since, opens on the tabs as before. The view keeps its pages
  up to the last one the new build still has; a page whose object is gone
  says so as it does at any other time. A shell, a Velero file (a request
  written to the cluster), a Secret and a Helm release (read from its
  Secret) never reopen without a tap: the view stops on the page under
  them. A Talos file or resource type that needs
  the device unlock reopens locked, its unlock waiting for a tap on
  Preview or Show. Views come back, not dialogs, sheets,
  filters, scroll positions or a confirmation, and nothing revealed comes
  back revealed; a YAML text typed and not sent is kept for the next Edit. A newer release also shows a toast over every screen but Settings, with
  Update and a cross; swiping it aside either way does what the cross does.
  After Update the toast stays: the share downloaded
  turns in place of Update, then a spinner while Android takes the install,
  until its prompt. A download or an install that fails gives Update back,
  with why in one line ("This device is offline: try again once it is
  back."); a check that fails is said in Settings only.

## Links

Lookout sends no notification about a cluster and, but for the
home-screen widget, reads nothing in the background. A notification from
elsewhere (Alertmanager through ntfy, a pager, a chat) can carry a
`lookout://` link that opens the right page:

- `lookout://now` and `lookout://alerts`;
- `lookout://alert/<fingerprint>`: the alert's page, or Alerts with a line
  saying that Alertmanager no longer lists it;
- `lookout://object/<kind>/<namespace>/<name>`, and
  `lookout://object/<kind>/<name>` for a cluster-scoped kind; a kind that is
  not built in carries its API group as kubectl writes it,
  `<kind>.<group>` (`Certificate.cert-manager.io`). An object of an
  integration opens on the integration's screen;
- `lookout://logs/<namespace>/<pod>`: the pod's logs, over the pod's page,
  which the page of its workload replaces once the pod is read;
- `lookout://machine/<node>`: the machine's page, the same one
  `lookout://object/Node/<node>` opens;
- `lookout://kind/<kind>[.<group>]`: every object of a custom kind, the list
  the Instances tab of its CustomResourceDefinition shows;
- `lookout://explain/<kind>[.<group>][/<version>]`: the kind's schema, field
  by field, with `?field=<path>` to unfold one.

Any link takes `?cluster=<context or server>`. It opens at once when that is
the cluster in use; another stored cluster is asked for first ("Switch to
X?"), and a cluster that is not on the device is said in one line on Now.
Without it the cluster in use is used.

A link only navigates: none writes or opens a shell. One Lookout does not
read opens Now with a line that shows it. The app lock, when on, asks before
the page opens. Back from a linked page goes to the tab it belongs to. Only
the custom scheme is taken, no `https://` link: Lookout has no domain to
verify.

"Copy link" gives the link of a page, with the cluster in use in it: in the
copy menu next to the name on an object's page and on a machine's page, and
in the copy menu of the first label of an alert's page.
[`links.md`](links.md) has the full scheme and examples for ntfy and for an
Alertmanager receiver.

## A rollout, live

While a Deployment, a StatefulSet or a DaemonSet rolls out, its Overview
starts with one block that follows it, and nothing else of the page changes
place:

- **When it shows.** The controller has not picked up the spec yet
  (`observedGeneration`), fewer pods are updated than wanted, or old pods are
  still there. For a Deployment also while an old ReplicaSet holds a pod or
  its `Progressing` condition is not `NewReplicaSetAvailable`; for a
  StatefulSet while `currentRevision` and `updateRevision` differ. A
  StatefulSet held by a partition is done once the pods at or above the
  partition are updated. A workload that rolls nothing has no block.
- **What it says.** Its state (Rolling out, Paused for a paused Deployment,
  Rollout failed, Rollout complete), how far it is in words and as a bar, and
  the new pods against the old ones:
  - Deployment: the new ReplicaSet and each old one that still has pods, with
    how many of their pods are ready; a tap opens the ReplicaSet. The bar is
    the new pods that are ready, of the replicas wanted.
  - StatefulSet: the pods on the update revision and on the current one, by
    the names of the revisions. A partition is told by its consequence ("Pods
    below ordinal 2 keep the current revision").
  - DaemonSet: pods updated, and pods available, of the number scheduled.
  - With `OnDelete`, a line says that a pod takes the new revision when it is
    deleted, and the rollout is over once every pod took it.
- **What went wrong.** A condition is shown, reason and message in the
  cluster's words, when it is not as expected: `Progressing` not True
  (`ProgressDeadlineExceeded` turns the block to Rollout failed, and the
  conditions become a notice in it: "No progress within its deadline of 10
  min", their first lines under it, the whole as its technical details),
  `Available` False, `ReplicaFailure` True.
- **Live.** While the block shows and the page is on screen, the workload is
  watched, and for a Deployment the ReplicaSets of its namespace: the block
  changes as the cluster does, events gathered for 300 ms. The rest of the
  page (pods, tiles) is read again as the rollout moves, at most every 5 s.
  A watch the API server closes or that fails starts again; a cluster that
  does not let the workload be watched leaves the block to the page's own
  read, every 30 s. A rollout started elsewhere is seen at that next read, or
  at a pull.
- **When it ends.** The block says Rollout complete for 4 s, the page is read
  once more, the block folds away and the watch stops. A DaemonSet has no
  condition for it: its rollout is followed until its pods are available
  again. Nothing is watched for a workload that rolls nothing, or behind a
  page that is not shown.

`mise run dev:rollout` starts a slow one on the fixtures of the local kind
cluster ([`development.md`](development.md)).

## Writes and the shell

Writes are few and guarded: restart, scale (Deployment, StatefulSet, and a
ReplicaSet no Deployment owns),
deleting an object of any kind (a pod is recreated by its controller, or
gone for good when nothing owns it, as its confirmation says), force
deleting a pod stuck past its grace period, what kubectl does to a node
(drain included), a
CronJob and a workload's rollout, edits shown as a diff (one field, one key
of a ConfigMap or a Secret, or the whole object as YAML, sent as a patch of
what changed), new objects created from YAML, and what each integration's
own tool does:

- Scale reads the live count of the scale subresource when the sheet checks
  it and again when it is sent, and sends a merge patch held to the
  `metadata.resourceVersion` it read. When the cluster has another count than
  the page showed (an autoscaler moved it), the sheet says so and counts from
  the live one; a count that moves between the check and the send is refused
  ("nothing was sent") and the sheet starts again from the new count. A
  conflict from the status alone (a pod got ready) is sent again on a new read.
- Scale, on a workload a HorizontalPodAutoscaler targets: the sheet says the
  autoscaler sets the replicas, between its min and max, and that a count
  set here is undone at its next sync. "Change the autoscaler's range
  instead" turns the sheet to Edit range, the same change the autoscaler's
  own page offers: its min and max stepped apart (the min at least 1, at
  most the max), dry run, the exact request (a merge patch of
  `spec.minReplicas` and `spec.maxReplicas`) and the device unlock. A scale
  sent anyway goes as any other.
- Nodes: Cordon or Uncordon, whichever applies (`spec.unschedulable`), as
  `kubectl cordon` and `kubectl uncordon`. Nothing is drained.
- Nodes: Drain, as `kubectl drain`. The sheet opens on the plan, read from
  the node, the pods bound to it and the cluster's PodDisruptionBudgets: the
  cordon, then each pod to evict with its controller; DaemonSet pods and
  static (mirror) pods are left on the node and listed with why; a pod with
  an `emptyDir` volume is flagged, its data is lost for good; a pod a
  PodDisruptionBudget allows no disruption for names that budget. When no
  other node can take the pods to evict (every one cordoned, not Ready, or
  with a NoSchedule or NoExecute taint none of them tolerates), an amber
  sentence says they will stay Pending; the drain stays possible. Pods
  without a controller are skipped unless "Also delete pods without a
  controller" is ticked (off by default): nothing starts them again. A pod
  that has finished is evicted like the others. The cordon and every
  eviction (`POST .../pods/<name>/eviction`, the dry run asked for in the
  query and in the Eviction's `deleteOptions`) pass a server-side dry run,
  which already tells which evictions a budget holds (when they do not all
  pass, a row for each answer with its count); one a busy API server
  turned away (a 429 that names no budget) is told apart and does not stop
  the drain. After one screen lock the node is cordoned and the pods are
  evicted one after the other, each with its own line: evicting, stopping,
  gone once a re-read of the node no longer finds it (every 2 s), held with
  the API server's words on a 429 that names a PodDisruptionBudget as its
  cause, turned away by a busy API server on a 429 that names none (API
  Priority and Fairness: "the API server is busy, try again", in amber,
  never told as a budget), or failed. A held, turned away or failed pod has
  Retry: during a run the run takes it up; otherwise it asks for the screen
  lock, and a lock turned down leaves the pod as it was, with what held it,
  in the drain sheet and in the sheet of a Talos reboot that drains first.
  Stop sends no further eviction. Once the node is cordoned its pods are
  read again, and a pod scheduled there since the plan was read is checked
  by a dry run, added and evicted too, as `kubectl drain` lists the pods
  after its cordon; only a pod a controller starts again and without an
  `emptyDir` is added, the ones the sheet would have warned about stay. A
  read that fails or is stopped is tried again by the next run. Each
  Eviction carries the pod's UID as a precondition, so a pod that took the
  name since the plan is never evicted in its place. The node stays cordoned
  afterwards. Once something was sent the sheet closes with its button only,
  and the page's action bar says how the drain ended: in the OK color only
  when every pod is gone; as a turn-down when every pod left is held by a
  PodDisruptionBudget (amber, "Drain held by a PodDisruptionBudget": how
  many pods could not be evicted, which budget, and to drain again once it
  allows a disruption, with Retry and the budget's page); amber when some
  left and others did not, or when every pod left was turned away by a
  budget or a busy API server, with how many are left and why (held, turned
  away by a busy API server, refused, still stopping, not evicted); red when
  none left the node for another reason or the run stopped before the
  cordon, in the API server's words then. A run the person stopped with
  Stop is no failure: amber, "Drain stopped", with how many pods are left
  and why, or, stopped before the cordon was answered, that no pod was
  evicted and the node may be cordoned. A drain before a Talos reboot that
  stopped there is told the same way, its title saying the reboot was not
  sent ("Drain not finished, reboot not sent", "Drain failed, reboot not
  sent", "Drain held, reboot not sent", "Drain stopped, reboot not sent",
  or "Stopped, reboot not sent" when Stop came after every pod was gone)
  and its body how to reboot after all: held, with the drain once the
  budget allows a disruption; otherwise again with the drain to finish
  it, or without the drain. No Retry, as draining alone would not
  reboot. A drain lives as long as its
  sheet: closing the app or turning the device ends it where it is, and
  Drain again goes on from there.
- CronJobs: Run now, as `kubectl create job --from=cronjob/x` (a Job named
  `<cronjob>-manual-<epoch seconds>`, at most 63 characters, owned by the
  CronJob and annotated `cronjob.kubernetes.io/instantiate: manual`); once it
  is created, the bar offers to open the new Job.
- CronJobs: Suspend or Resume, whichever applies (`spec.suspend`).
- Deployments, StatefulSets, DaemonSets: Roll back to an earlier revision, as
  `kubectl rollout undo --to-revision`. The sheet names the revision the
  workload is at with its images, and lists the earlier ones, newest first,
  each with its age and images: the previous one is picked, a tap picks
  another, and the dry run and the request follow the pick. A Deployment's
  revisions are the ReplicaSets it owns, by
  `deployment.kubernetes.io/revision`; the request is a JSON patch that
  replaces its pod template with that ReplicaSet's, less the
  `pod-template-hash` label, refused while the Deployment is paused, as
  kubectl does. A StatefulSet's and a DaemonSet's are their
  ControllerRevisions; the request is the strategic merge patch the revision
  holds (`.data`), which replaces the pod template. Either is refused when the
  revision moved since the page read it. A workload without an earlier
  revision has no such action. It stays in the menu of the action bar.
- Deployments: Pause rollout or Resume rollout, whichever applies
  (`spec.paused`), as `kubectl rollout pause` and `resume`, in the menu too.
  A paused Deployment keeps its running pods and holds a change to its pod
  template until it is resumed; its page says Paused in the rollout block.
- ReplicaSets: one a Deployment owns says so at the top of its page, in a
  banner that opens the Deployment, and offers no change, Edit included: the Deployment
  would put it back. One that stands alone has Scale and Edit; a Scale sent
  for an owned one is refused before it reaches the cluster.
- Any object but a Node, an Argo CD Application, a Ceph cluster or pool and
  a ReplicaSet a Deployment owns (their pages are elsewhere or offer no
  change), built-in or custom: Delete, last in the menu of the bar, in the
  error color; on a pod it is Delete pod and keeps its button. The sheet
  lists what becomes of the things around it, a group for each and a row a
  kind or an object. "Deleted with it": the objects it owns at any depth, by
  kind with their count, from the index Search follows `of:` through (read
  again when the sheet opens); for a Namespace what it holds; for a
  CustomResourceDefinition how many objects of its kind go too (listed in
  its stored version, `> 500` past that). "Not counted": custom kinds,
  which are not in the index, and the kinds the credentials may not list or
  whose read failed. For a PersistentVolumeClaim, its volume with its
  `reclaimPolicy`, under what the policy does with it (with Delete, a red
  line says that the data is lost), and "Holds it until gone", the pods
  that still mount it; credentials that may not list the pods of its
  namespace get the volume all the same, and a gray notice saying so. For
  an Argo CD Application with the `resources-finalizer.argocd.argoproj.io`
  finalizer (or its `/background` or `/foreground` form), the sheet says
  first, in red, that Argo CD also deletes what the app deployed, counts it
  by kind from its status, and asks for the app's name to be typed; without
  the finalizer those kinds are under "Stays in the cluster", with why.
  A Namespace or a CRD asks for its name to be typed too
  before the button wakes, and so does an Argo CD app until its read says
  it has no such finalizer. The request is `DELETE` on the object with
  `DeleteOptions` `propagationPolicy: Background`, as kubectl sends, and
  the UID the page read as a precondition, so an object that took the name
  since stays; the dry run is asked for in the query and in the options,
  since the API server reads a delete's options from its body. Once sent,
  the notice says whether the object is gone, still within its grace
  period, or held by finalizers (named), and its page says Deleted with
  Back once it is gone. An object being deleted says so as its headline,
  for how long and which finalizers hold it; its Delete is dimmed.
- Pods: Force delete, in place of Delete pod once the pod is being deleted,
  dimmed until its grace period is over: `gracePeriodSeconds: 0`, as
  `kubectl delete --grace-period=0 --force`. The sheet warns that the
  containers may still run on the node, out of sight, and that a
  StatefulSet may start a pod of the same name elsewhere meanwhile, and
  names the finalizers that still hold the pod: Lookout never removes
  finalizers, of any kind.
- Any object: Edit, the first change in the bar. It opens the list of the
  edits its kind takes, one line each, with Edit YAML last. A quick edit is a
  short form prefilled from the object, with a back arrow to the list: a
  refusal shows under the field it is about as it is typed, the keyboard's
  Done key sends the edit to the dry run like the button, and the button
  stays above the keyboard. Leaving the confirmation without sending comes
  back to the form as it was. The quick edits:
  - Image (Deployment, StatefulSet, DaemonSet): the image of one container
    of the pod template, init containers included.
  - Environment variable (same kinds): set, add or remove one plain `value`
    of one container. A variable that takes its value from `valueFrom` (a
    Secret, a ConfigMap, a field) is refused, and the form says where the
    value lives.
  - Requests and limits (same kinds): the CPU or memory request or limit of
    one container, set or removed.
  - Size (PersistentVolumeClaim, first in the list): the storage the claim
    asks for (`spec.resources.requests.storage`), prefilled with it. It only
    grows: a smaller or equal size is refused, compared in bytes (`22G` is
    more than `20Gi`), and so is a claim that is not bound. The claim's
    StorageClass is read with the page: when it does not set
    `allowVolumeExpansion`, or the claim was bound by hand without one, the
    line says so and stays off; a class that cannot be read leaves the dry
    run to tell. Sent as a JSON merge patch of that one field, as a label is;
    the StorageClass's driver then grows the volume, and the claim's
    conditions say while the filesystem waits for a pod to be resized.
  - Label and Annotation (every kind): add, change or remove one, on the
    object itself. Keys under `kubernetes.io/` and `k8s.io/` or a subdomain
    of either (`deployment.kubernetes.io/revision`, `kubernetes.io/hostname`)
    are refused: Kubernetes and its components own them. The recommended
    labels (`app.kubernetes.io/name`) and node roles
    (`node-role.kubernetes.io/worker`) are meant for people and stay editable.
  - Data key (ConfigMap, Secret): the value of one key of `data`, in a field
    of several lines; pick a key of the object, or type a new one to add
    it, or remove one. A Secret's value is decoded for the form and sent
    back in base64 by Lookout. It follows the rule of the Secret's page:
    what is there and what is typed show as dots until Show is tapped, a
    field of dots offers no copy or cut, the keyboard is asked for a
    password (so it keeps and suggests nothing), and the value is kept out
    of the state Android saves of the screen. The request on the
    confirmation shows `••••••••` in place of each value, and the diff
    says `<hidden>` for a value that stays and `<hidden, new value>` for
    one that changes. The copy of the manifest that `kubectl apply` keeps in
    the `kubectl.kubernetes.io/last-applied-configuration` annotation, which
    holds a Secret's values in clear, reads `<hidden>` too, in the diff and
    on the YAML tab, and the Annotation form does not offer it. A value that is not text (a Secret's bytes, a
    ConfigMap's `binaryData`) is refused, and so is any change to an
    object marked `immutable`.
  - Spec field (custom resources, and every built-in kind outside the core
    group): one plain field directly under `spec`, with the input its
    schema asks for: a switch for a boolean, a number field for an integer
    (held to the schema's `minimum` and `maximum`), the list of values of
    an `enum`, a text field for any other string (a duration such as
    `interval`, checked against the schema's `pattern`). The schema's
    description is the help under the input (its first paragraph), with
    the default when the field is not set, and a field the schema does not
    require can be removed. The schema is read when the list of edits
    opens, from the OpenAPI v3 document the API server publishes for the
    group (`/openapi/v3/apis/<group>/<version>`), which needs no right on
    CustomResourceDefinitions, or from the CRD itself where that document
    is not served; it is kept for the session. The form offers at most 16
    fields: the ones the object sets first, then switches, choices, numbers
    and text. It leaves out objects, lists and `status` (Edit YAML has
    them), fields the schema marks as set once (a `self == oldSelf` rule, a
    description saying immutable or deprecated), and what an action of the
    page already changes: `suspend` of a Flux object or a CronJob,
    `replicas` and `paused` of a workload. While the schema is read, or
    when it has no such field (a CRD that only preserves unknown fields),
    the line says so and stays off.

  Pod template edits are strategic merge patches that name one container
  and one field; labels, annotations and the size of a claim are JSON merge patches, which custom
  resources take too; a data key and a spec field are the JSON Patch of the
  YAML editor below (a `test` of the version, then one operation on the one
  path). Each body carries the `resourceVersion` the page read:
  an object that changed since is refused, by the app before it sends and by
  the API server if it changes in between, and the sheet says so in plain
  words. The page goes on reading the object while a form is open. When the
  value the form was filled with is another one on the cluster, the form
  says so over its button, which waits for Start over (the value as it is
  now) or Keep my change (the diff then shows what it undoes); a change
  elsewhere in the object is no conflict, and a form nobody typed in
  follows the cluster. Remove is for the name it was asked on: another name,
  picked or typed, turns it off. The sheet shows a diff of the object as the dry run returned it
  against the object now, as YAML: only the changed lines, three lines
  around them and the keys above them
  (`spec › template › spec › containers › name: web`), removed lines in the
  error colors and added ones in the OK colors, with a copy button.
  `generation` and `resourceVersion`, which every write moves, are left out
  of it, and a Secret's values stay hidden.
- Any object: All its fields, once the schema of its kind is
  read: the form of a new object (`kube/EditForm.kt`), filled with what the
  object sets; a field that holds its default is not shown, and Any field
  adds it. Each item of a list and each entry of a map is a card that
  can be removed, more are added as on a new object, and an optional field
  left empty is taken out. Only what was changed is checked and sent, by the
  same path as Edit YAML below; the rest stays as the cluster holds it. A
  form nobody typed in follows the cluster, and so does one with changes
  elsewhere; a change of a field being edited holds Review back until Start
  over or Keep my change. Left out: `status`, the name and namespace, the
  labels and annotations Kubernetes writes, credentials, and the fields set
  once (the `selector` of a workload, the `type` of a Secret). A list whose texts hold a comma, and
  what no control takes, are edited as YAML in their field. An object that
  sets more than 400 values has Edit YAML only.
- A Secret: All its fields and Edit YAML open after the device unlock
  (fingerprint, face or screen lock), each time. Its values show as text, under
  `stringData`, and go back to `data`; what is not text stays in base64. The
  window takes no screenshot, copies are flagged sensitive, what is typed is
  never kept on the device, and the request and the change hide the values.
- Any object: Edit YAML, the whole object in an editor over the
  full screen, custom resources included. The text is the object as read
  without what the API server owns: `status`, and in `metadata`
  `managedFields`, `resourceVersion`, `uid`, `generation`,
  `creationTimestamp`, `selfLink` and the deletion fields; pasted back in,
  they are dropped again. Strings of several lines are literal blocks (`|`),
  so a file in a ConfigMap reads as a file. The editor is monospace with
  line numbers, keys and markers in the second text color, lines do not wrap and the text scrolls sideways under fixed
  numbers, the keyboard is asked for the one it shows for a visible password
  (no suggestions, corrections or learning of what is typed, as in the
  shell), and a line break keeps the indent of the line above, to where
  its key starts under a list item (two spaces deeper under a `key:`). A long text (a CRD of
  thousands of lines) stays quick to type in and scroll: the field
  holds the lines around the screen and around the cursor, 150 each side,
  so text selection and Select all reach that far; scrolling more than 1,500
  lines away from the cursor puts the keyboard away. A row above the keyboard has outdent and indent
  (the lines of the selection), `-`, `:`, both quotes (as a pair around the
  selection), `?`, undo, redo and Review. `?`, and Describe in the text menu
  (with Copy and Paste, or under its overflow), open the same sheet as a tap in the YAML
  tab, for the line of the cursor (or the first line of the selection), in
  the schema of the kind the text names at its root. Over the row of keys,
  once that schema is read, a row of suggestions follows the cursor: on a
  line with no key yet, the fields of the object it is in that the text
  does not set yet (the required ones first, those that start with what is
  typed), and after `key: ` the values the field allows (its enum, or
  `true` and `false`). A tap puts the suggestion in place of what was typed,
  a field that holds an object or a list with its line break and indent,
  the first field of a list item with its dash, at the column of the
  list's other items. The text is parsed on the device as it
  is typed: a syntax error, a character YAML does not allow (a control
  character, pasted), a document that is not an object, or a changed
  `apiVersion`, `kind`, name or namespace is marked on its line with the
  reason, a tap on the reason goes to the line, and Review stays off until
  the text reads and differs from the object. A word or a number without
  quotes is what kubectl makes of it, here and in Create: `yes`, `no`, `on`,
  `off`, `y` and `n` are booleans, `0755` is octal (493), `0x1F` and `1_000`
  are numbers, and so are those of a key, which is their value as text. In
  quotes each is a string, and Lookout writes a string that reads as one of
  them in quotes. Find, in the header, opens the
  same search field as the YAML tab over the text being edited: the marks
  follow what is typed, a step scrolls sideways too when the line is longer
  than the screen, and the cursor and the selection stay where they were.

  Review opens the same confirmation as every write: dry run, diff, exact
  request, screen lock. The request is a `PATCH` that carries only what the
  text changed: a JSON Patch (RFC 6902) worked out on the device from the
  object as read and the object as written, one operation per field that
  differs (`replace`, `add`, `remove` at its JSON Pointer, `/` and `~` in a
  key escaped), an item of a list by its index. Its first operation is a
  `test` of `metadata.resourceVersion` against the version read right
  before, so an object that changed in between is refused whole. `status`
  and the metadata the API server owns are compared on neither side and are
  in no operation. It goes with `fieldValidation=Strict`, so a field the
  kind does not have is refused (as kubectl does) and not dropped. A JSON
  Patch was chosen over a JSON merge patch, which custom resources take
  too: a merge patch sends a list whole to change one item of it and
  cannot set a field to `null`, which it reads as a removal. A strategic
  merge patch is not an option, custom resources do not take it, and a
  server-side apply by the manager `lookout` would only release what that
  manager owned when a field is taken out of the text. The diff is the dry
  run's answer against the object now, in the YAML of the editor.

  An object whose status alone moved since the editor opened is not a
  conflict: the request takes the newer version. One whose editable part
  changed is refused before anything is sent, and by the API server if it
  changes between the read and the patch (a `test` that fails is answered
  422 without a reason, so Lookout reads the object again to tell a changed
  object from an edit the API server finds invalid). The confirmation says so and
  goes back to the editor, which keeps the text and offers Keep my text (the
  next diff then shows what the text would undo of the other change) or
  Start over from the object as it is now. An editor nobody typed in follows
  the cluster by itself. Closing an editor with unsent text asks first. A
  text typed and not sent outlives the app: it is kept encrypted on the
  device for a day after it was last typed in, and Edit (or the same Create)
  opens on it, saying when it was typed. The page of an object deleted
  meanwhile offers to copy it. A creation that stopped on the way keeps its
  text too, for the next Create from the same place. Sending it, discarding
  it or removing the cluster deletes it. One that names a kind that may hold a
  credential in clear (a Secret, a VMUser) is kept in memory only. A
  Secret is not opened as YAML: the text would show its values. Its keys are
  edited one at a time, with Data key.
- New objects: Create from YAML, one object or several in one text
  (documents separated by `---`), any kind the cluster serves and lists,
  custom resources included. It starts from three places: the Create button
  of the Browse page, the same button on a list of one kind, one namespace
  or what a name finds (`kind:deploy`, `ns:shop`, `kind:cm app`), and the
  action bar of an object's page: Create in this namespace on a Namespace,
  Duplicate on any other object but a Secret. On the page of an object that
  left the cluster while it was shown, Create again takes the place of
  Duplicate: the same text under the object's own name, which the page then
  reads in place. It is not offered for an object a controller made, which
  only that controller makes again. Where the start names no
  kind, a sheet asks for it (`CreateKindSheet`): the kind searched or those
  of the first objects found, then the kinds opened most, the usual ones
  and the others by name, only those the server takes new objects of. Its
  field finds a kind by a part of its name, a short name or its group, and
  Create from YAML under the list opens an empty text; a kind the cluster
  does not serve (`kind:cert`) opens the sheet too, with that word in its
  field; a text left there
  before opens at once. A new object of any kind whose schema can be read opens as a
  form (`kube/CreateForm.kt`), made from that schema alone: a field for each
  value its skeleton leaves to fill, under its name in the manifest
  (`image`, `backendRefs.port`), empty with its default or its type in gray,
  then the optional ones its kind puts forward, and the namespace when the
  screen names none, typed or picked from those of the cluster. Any other
  field of the schema is added to it (`kube/FormFields.kt`), by one of a few
  shortcuts or by its name under Any field. An item of a list comes with the
  fields it requires and takes more of its own, an entry of a map with its
  key; several of one kind fold under a title with their count. The type
  gives the control: two or three choices are buttons, more a menu, a list
  of texts goes on one line with commas, and what no control takes (a map of
  maps, free JSON) is typed as YAML in its own field. A tap on the name
  opens what the schema says of it.
  What a kind has beyond its schema is its `FormCustom`
  (`kube/FormCustoms.kt`), each part optional: the fields shown from the
  start (`replicas`, the `app` a Service selects, the storage class of a
  claim), its shortcuts (`env`, `ports`, `resources`, the probes, a volume
  from a claim, a ConfigMap or a Secret and `args` on a workload; any other
  kind offers its first optional fields), and another control for a field
  (the values of a ConfigMap take several lines). The schemas of built-in
  kinds leave out the values some fields take (`protocol`,
  `imagePullPolicy`): the same file lists them. The name typed is also the
  `app` label, the selector and the container's name of a workload.
  A field that names an object of the cluster lists those it may name
  (`kube/FormNames.kt`): what a pod reads (a claim, a ConfigMap, a Secret),
  its service account and classes, the Service of an Ingress, the target of
  an autoscaler, the Gateway and the Services of a route, the issuer of a
  Certificate, the project of an Argo CD Application. They are those of the
  namespace of the new object, or of any where the reference may cross:
  picking one then fills the fields beside it (`namespace`, `kind`). The
  names come from the index of Search, or are read by name when the field
  shows. Any other text can be typed, and nothing is offered when the list
  cannot be read. The port of a backend, by name or by number, is offered
  from the Service named beside it; one of the two is enough.
  Each field is checked while it is typed (`kube/FormChecks.kt`): against
  the bounds, length, pattern and format of the schema, and against the rules
  the API server keeps in code (names, labels, ports, quantities). What only
  the cluster knows (a quota, a webhook, a name taken) is left to the dry
  run. Review puts the cursor on the first field missing or wrong; then
  comes the same confirmation as for a text. Edit as YAML goes
  on in the editor with what was typed, and does not come back: the next
  Create from the same place opens on that text. What is typed in the form
  itself is not kept once it is closed, which asks first. The form of a kind
  that may hold a credential (a Secret) stays out of screenshots, and what is
  typed in it is not saved with the state of the screen. A kind whose schema
  cannot be read opens as YAML.
  A skeleton is built from the kind's OpenAPI schema, read when the
  creation opens (`/openapi/v3/apis/<group>/<version>`, the
  CustomResourceDefinition where that is not served) and kept until the
  cluster's cache is cleared: the fields the schema requires, all the way
  down. A required object holds its required fields, a required list (or
  one that must hold an item) one item built the same way, and a value its
  default, else nothing: the key is written with an empty value, and a
  hint drawn in gray after `key: ` says what goes there (`<image>`, or the
  values it may take, `Exact | ImplementationSpecific | Prefix`). A hint is
  not in the text: it is not copied, found, undone or sent. Typing a value
  hides it, deleting the value back shows it again, and a tap anywhere on
  its line puts the cursor after `key: `. Where a schema says a field is
  exactly one, or at least one, of several, the first is written and a
  comment names them all; a value with a default that may take a few
  values names them in a comment beside it. A default list or object of an
  optional field (an HTTPRoute's rule matching `/`) is written too, and a
  comment over `spec` names its optional fields. Where the API server's
  validation needs more than the schema says, Lookout adds it: a
  container's image, a workload's pod template with an `app` label its
  selector matches (one value to fill in both), `restartPolicy: Never` in a
  Job's pods, a Service's port, an Ingress rule with a path and a backend
  Service, a claim's access mode and size, an HTTPRoute's (or GRPCRoute's)
  parent Gateway and backend with its port. While a value with a hint is
  empty, a gray line names its line ("fill the values shown in gray, then
  Review"); Review stays on, and a tap on it with one left sends nothing:
  it shows that line as the problem, in red ("`image` needs a value"), and
  puts the cursor on it. A value that holds `<` is a value like any other.
  When the schema cannot be read (an API server that
  serves neither document, access refused), the skeleton
  is the kind and an empty name, and a gray line over the text says so. A
  duplicate is the object without what the API
  server and its controllers wrote: the fields Edit YAML leaves out, its
  owners, the `kubectl apply` copy and the annotations of the deployment,
  volume and binding controllers, a Service's cluster IPs and node ports, a
  claim's `volumeName`, a pod's node and the hash labels of its workload, a
  Job's generated selector and labels (unless `manualSelector`); it is
  named `<name>-copy`, or keeps its `generateName` for the API server to
  make a new name. The text opens in the YAML editor of Edit YAML, find
  included, and is read as it is typed: each document must be an object
  with `apiVersion`, `kind` and a name (or `generateName`), of a kind the
  cluster serves in that group (Lookout's own kinds, then API discovery),
  and not the same kind, namespace and name as an earlier document; the
  first that is not is pointed at by its line. A namespaced object without
  a namespace goes to the one of the screen it was started from, else
  `default`, and its body says so; a namespace written on a kind of the
  whole cluster is dropped, as kubectl does. Fields the API server owns are
  dropped, as in Edit YAML.

  Review opens one confirmation for all documents. Each is a `POST` to the
  collection of its kind, in the version its `apiVersion` names (`POST
  /apis/apps/v1/namespaces/shop/deployments`), with the object as JSON and
  `fieldValidation=Strict`, as kubectl creates. Every document is checked
  with a server-side dry run first, one after the other, each with its line
  (accepted, or refused in the API server's words) and its request (the
  body under Details when there are several); Confirm stays off until all of
  them pass. One screen lock, then the requests go in the order of the
  text, each with its result: created (with the name the API server gave,
  and Open), failed with the API server's words, or not sent. The first
  that fails stops the rest, and nothing created is deleted again: the
  sheet says how many were created and which document failed, and Back to
  the text returns to the editor, the created documents still in it. Once
  something was sent the sheet closes with its button only. Lookout
  creates, it does not apply: an object that exists already is refused
  (AlreadyExists) and left as it is. All dry runs come before any request,
  so a document that needs an earlier one to exist (a Namespace and the
  objects in it) fails its dry run: create that one first. A Secret can be
  created; the request on the confirmation shows `••••••••` in place of
  each value of `data` and `stringData`, and `<hidden>` for the
  `kubectl apply` copy. Nothing is created on Talos.
- Argo CD, on the app's page: Refresh and Hard refresh (the
  `argocd.argoproj.io/refresh` annotation), Sync (the `operation` the Argo CD
  server writes, with Prune, Dry run, Only out-of-sync and Force as options),
  Terminate while an operation runs, and Roll back to an entry of the
  history: the `operation` that `argocd app rollback` has the server write
  (that entry's revision and source, or each of them for an app with several
  sources, applied without hooks, with the app's own sync options; Prune and
  Dry run as options). It is refused with the reason while auto-sync is on
  (an `automated` block without Argo CD 3's `enabled: false`), which would
  undo it, while an operation runs, and for an entry that kept no source.
  The app's Overview shows its "auto-sync" pill on the same rule.
- Flux Kustomizations and HelmReleases: Reconcile (the
  `reconcile.fluxcd.io/requestedAt` annotation, with `forceAt` for a forced
  HelmRelease upgrade), Suspend and Resume.
- Crossplane composites and managed resources, of any kind: Pause and Resume
  (the `crossplane.io/paused` annotation).
- cert-manager Certificates: Renew, as `cmctl renew` (an `Issuing` condition
  on the status).
- Velero Schedules: Back up now, a Backup made from the schedule's
  template, labelled with `velero.io/schedule-name` and named after the
  second it was asked for, as `velero backup create --from-schedule` and a
  scheduled run make it (the schedule's next run does not move); Pause and
  Unpause (`spec.paused`, as `velero schedule pause`).
- Velero Backups: Restore, of a backup that completed or partly failed: a
  Restore of the whole backup into the namespaces it was taken from, as
  `velero restore create --from-backup` without a filter (what exists there
  already is kept as it is; another namespace needs the velero command
  line). Delete, in the menu, creates a DeleteBackupRequest labelled with
  the backup's name and uid, as `velero backup delete` does: Velero then
  removes the backup's files and snapshots with it. A plain delete of the
  object is not offered: Velero would sync it back from the storage
  location, or leave its files behind.
- Velero's files, read as the velero command line reads them (`velero
  backup logs`, `velero restore logs`, `velero backup describe --details`):
  Logs on a Backup or a Restore that ran (the first button there), Errors
  and warnings on one that reports some (Velero's own, the cluster's and
  each namespace's, from BackupResults or RestoreResults), and Contents on
  a Backup that completed or partly failed (what it holds by kind then
  namespace, with the names, a filter over kinds, namespaces and names,
  and its volumes from BackupVolumeInfos: method, result, snapshot). The
  line under a partly failed one's headline points to them. Each is a
  DownloadRequest (`<owner>-<uuid>`, as the command line names it): a
  write, so it has the dry run, the request shown and the unlock. Velero
  signs a link to the gzipped file in its storage location; the link is
  asked of the store from the device first, then, when its host is a
  Service of the cluster (`<service>.<namespace>.svc`), through the API
  server's service proxy with the signed query as it is, then over a
  port-forward to a ready pod behind that Service with the Host the link
  was signed for. A store that signs the Host header (S3's SigV4: MinIO,
  SeaweedFS, AWS) refuses the proxy, which sends another host: on a kind
  cluster with SeaweedFS it answered SignatureDoesNotMatch, and the
  port-forward read the file. A store reachable by none of them is named
  ("The backup store at minio.velero.svc:9000 is not reachable from this
  device"), with the command. A request still valid that someone else made
  (the command line's) is used as it is and left to Velero; one Lookout
  made is deleted once its file is read or failed to be, rather than left
  for Velero to delete when its link expires 10 min later. A file read is
  kept in memory for 10 min and shown again without a new request. A log
  past 16 MiB keeps its end, and says so. On a cluster set read-only the
  same buttons show the velero command that reads the file, and nothing is
  created.
- Kopiur, as its kubectl plugin changes it: Back up now on a
  SnapshotPolicy and on a SnapshotSchedule that names one policy (a
  Snapshot that names the policy, labelled as made by hand and named
  `<policy>-manual-<time>`, as `kubectl kopiur snapshot now`; the schedule
  runs as planned); Suspend and Resume on a SnapshotSchedule
  (`spec.schedule.suspend`), a SnapshotPolicy, a Repository, a
  ClusterRepository and both replications (`spec.suspend`), as `kubectl
  kopiur suspend`; Run now on a Maintenance (quick, or full with its
  switch) and on a replication, through the `run-requested` annotation
  stamped with the time of the ask (and `run-mode`), as `kubectl kopiur
  maintenance run` and `replication run`; Restore on a Snapshot that
  succeeded and saved one claim of its namespace: a Restore
  (`restore-<snapshot>-<time>`) into a new claim
  `<claim>-restored-<time>`, of the size, access modes and storage class
  of the claim it was taken from (read when the dry run is made), as
  `kubectl kopiur restore --from-snapshot --create-pvc`; nothing that
  exists is written over, and the new claim stays when the Restore is
  deleted. A restore in place or of some paths only is left to the plugin.
  Delete on a Snapshot is the plain delete, which Kopiur's finalizer turns
  into the deletion of the kopia snapshot unless its `deletionPolicy` is
  Retain or Orphan; the sheet says so. The files in a snapshot are not
  read: Kopiur serves them only through a session pod the plugin starts
  and execs into, with the repository's credentials, which is no request
  the API answers. Its logs are the mover Job's, linked from the snapshot
  or restore while the Job is kept, and the tail Kopiur keeps in its
  status after that.
- Helm releases take no write: a rollback, an uninstall or an upgrade runs
  hooks and rewrites release records in ways only Helm does safely. Use
  `helm`, or the Flux HelmRelease when there is one.
- CloudNativePG Clusters: Restart, as `kubectl cnpg restart`, and Switch
  primary to a chosen healthy replica, as `kubectl cnpg promote`, marked as
  risky.
- Alertmanager: Silence, from an alert (a matcher per label) or from a group
  (a matcher per label its alerts share). A matcher can be removed or turned
  into a regular expression, which starts as the escaped value and can then
  be typed over. It lasts 1 h, 4 h, 24 h or a typed duration (`90m`, `2h30m`,
  `3d`), needs a comment, and is created by `lookout`. Expire, on a silence
  of an alert's page or in the bar of a silence's own page, ends it. Both go through the API server's service proxy
  to Alertmanager's API v2 (`POST /api/v2/silences`,
  `DELETE /api/v2/silence/{id}`), which vmalertmanager serves too.

Each one names its target, shows the exact request, is checked with a
server-side dry run, needs the device's screen lock or a fingerprint, and
carries the field manager `lookout`. A device without a screen lock cannot
write. Every change (a write, a silence, a drain, a call to a Talos
machine), every shell and every port-forward is sent only with the proof
the unlock hands over, taken once and within a minute of the prompt: the
data layer refuses one without it, so the unlock is not left to each sheet.
A change made of several requests (a drain, a drain before a reboot, the
objects of one YAML text) takes one unlock; going on after Stop asks again. While a confirmation's
request is out, its sheet closes with its button only, not with a swipe.
A write or its dry run that cannot reach the server, or whose credentials
are refused, says so in the same plain sentence a read would; what the API
server refuses (a conflict, an invalid object, a webhook) keeps its words.
A write on an object with an Admission tab, from its page or its machine's,
says above its check line which of those checks catch it ("Through
admission"), by the request its dry run gave, else by what the action is
(a delete, a scale, a status for a renewal or a promotion, else an update;
nothing for a write that makes another object, a Job, a backup, a restore,
a copy, an autoscaler's range). While none is down they are named on one
quiet line. A webhook down is a row in a block, red when the write fails
for it, amber when it goes through unchecked, the others named under it as
"Checked by" (they answer) and "May be checked by" (their Service could not
be told, or they only may apply). A restart, a scale up (from 0 too), a
rollback, a rollout resumed or a YAML edit that raises the replicas or
changes the pod template also lists the webhooks down that turn its
new pods away, in red: none is created.
Everything else is read-only.

An object that Argo CD manages (its tracking annotation or instance label)
or that Flux manages (the `kustomize.toolkit.fluxcd.io/name` or
`helm.toolkit.fluxcd.io/name` label) says so at the top of its page, and the
confirmation sheet of a change to it warns that the change may be undone.
That banner opens the owner on a tap (a chevron at its end): the app's
page, the Flux object's page, or the list of apps while the app is not read
yet. An object only Helm installed names its release there the same way.
For Argo CD the banner follows the app's sync policy: live edits get
reverted with self-heal on, show as drift until the next sync with
auto-sync alone, and until someone syncs without auto-sync (or with
`automated.enabled: false`). For Flux it follows the spec of the
Kustomization or HelmRelease the labels name (read with the page): a
Kustomization applies its source again at each reconcile, so live edits get
reverted then, every `spec.interval`; a HelmRelease does the same only with
`spec.driftDetection.mode: enabled`, shows them as drift until the next
upgrade with `warn`, and otherwise keeps them until the next upgrade; while
either is suspended, live edits it would revert stay until it resumes. The
object's own marks, in a label or an annotation of the live object, come
first: with `helm.toolkit.fluxcd.io/driftDetection: disabled` its
HelmRelease keeps live edits until the next upgrade, and with
`kustomize.toolkit.fluxcd.io/reconcile: disabled` or
`kustomize.toolkit.fluxcd.io/ssa: Ignore` its Kustomization leaves it as it
is, so live edits stay. When the owner cannot
be read, the banner names it only.

Alertmanager has no dry run, and the silence sheet says so. In its place it
shows how many of the alerts firing now the matchers cover, counted on the
device from the alert list (regular expressions as Alertmanager reads them,
in RE2's syntax). The silence starts when
the sheet opened, so the request on screen is the request sent.

A pod or workload page also opens a shell in a running container or
sidecar, from the Shell button or a container's row, over the API server's exec
WebSocket. The connect sheet names the target, shows the exact argv, and
checks what it can without running anything: the right to `create pods/exec`
and the container's state. There is no dry run, and Argo CD neither sees nor
reverts what a command does.

The shell opens as a terminal (`sh`, `bash`, or a command of your choosing,
with a TTY): the shell keeps its state, and full-screen programs such as `vi`,
`top` and `less` work. A row of keys sits on top of the keyboard: Esc, Tab, a
sticky Ctrl, the arrows (they repeat while held), `|`, `/`, `-`, `~` (a long
press gives Shift+Tab, `&`, `\`, `_` and a backtick) and Paste, which reads
the clipboard at that tap only. A long press on the text selects it, Copy all
takes the scrollback (the last 1000 lines) and the screen, and A- and A+ set
the text size, which is kept. The terminal's size follows the keyboard and the
rotation. When a session ends or drops, the scrollback stays, a line says how
it ended, and Reconnect opens a new shell under it. Leaving the screen ends
the shell as closing a terminal window would: Ctrl-C, then Ctrl-D, then the
connection closes. A program that takes neither key, an editor for one, stays
in the container. The terminal emulator is ConnectBot's termlib, on libvterm.

Line by line is the other mode: every line typed runs as a command of its own
(`sh -c <line>`) with no terminal, so `cd` and variables do not carry over,
and Stop closes the connection without signalling the command, which may run
on in the container.

When the image has no shell (the runtime answers "executable file not found",
or the command ends at once with 126 or 127), the screen says so and offers a
debug container: an ephemeral container added to the pod through
`pods/ephemeralcontainers`, next to the container and sharing its processes.
It runs `busybox:stable` (the image can be changed on the sheet and is
remembered per cluster) as `sleep 3600`, as user 65534 with no privilege
escalation, no capabilities and the runtime's seccomp profile, which passes
the `restricted` Pod Security Standard. The sheet shows the exact request,
checks it with a server-side dry run, so a refusal by RBAC or admission shows
in the API server's words before anything is added, then asks for the screen
lock. Kubernetes cannot remove an ephemeral container: it stops after 1 hour
and stays listed until the pod is replaced. One that still runs is used again
instead of adding another, and the connect sheet offers it next to the pod's
containers ("debug wf2b1"), so its shell opens with one unlock. As it does not run as root, it sees the other
container's processes but not all of their files.

A debug container is also there when the image has a shell, from three
places: Debug container in the menu of a Pod's page (it asks next to which
running container or sidecar when the pod runs more than one), Debug
container on a running container's unfolded row, next to Open a shell, and
Add a debug container in the menu of a pod's shell screen. When one already
runs in the pod, the page's action and the rows read Open the debug
container and open it again with one unlock. Adding one is a change: a
read-only cluster and the demo cluster refuse it.

A Talos machine's page opens a debug shell on the machine, from Debug shell
in its bar, as `talosctl debug` does: a container the Talos API runs
(`machine.DebugService/ContainerRun`) in Talos's own containerd, the one that
runs before and without Kubernetes, so it needs no pod and works with
Kubernetes down. The sheet names the machine, says what the shell can reach
and shows both calls field by field as they are sent; the Talos API has no
dry run. What goes beyond one line of consequence (the namespaces a profile
runs in, where the image is kept, the role it takes) is under a folded
Details row. Two profiles, as the API names them, each a chip under its
own words:

- `PRIVILEGED` ("Privileged container"): a container with every
  capability and every device, in the machine's network, process and IPC
  namespaces, with the machine's files under `/host`. The tools are those
  of the image: `busybox:stable` running `sh` unless changed.
- `HOST_NS` ("Host root"): a shell on the machine's own root, in its
  mount namespace, so the machine's programs run at their own paths and a
  mount made there is the machine's. The tools come from `/nix` of the image only, so it has to
  be a Nix image (`docker.io/nixos/nix:latest` unless changed, unpacked
  under `/var`); with no argument it runs the bash of the image's Nix
  profile.

The image and the arguments can be changed on the sheet; the image is
remembered per cluster and profile once a machine has pulled it. After the
screen lock the machine pulls the image (`machine.ImageService/Pull`), with
the layers and bytes shown as they come, and the shell opens as a terminal
(there is no line mode, and one output stream: stderr comes with the rest).
The terminal's size follows the screen, and the session ends with the
container's exit code. Leaving the screen ends the call, on which the
machine closes the container's stdin, kills what still runs and removes the
container; nothing is left to delete. The image stays in the machine's
memory, where that containerd keeps its images, until a restart. All of it
takes a talosconfig with the `os:admin` role: a refusal says so. A machine
that cannot pull the image, or cannot run the container, answers in its own
words, which the sheet or the terminal shows. A read-only cluster refuses
the pull and the run, and the action is dimmed with the reason.

A Talos machine also takes three changes through the Talos API, each on a
sheet that names the machine, says what the call does and shows it field by
field as it is sent. The Talos API has no dry run, and the sheet says so;
the screen lock comes before every call, a read-only cluster refuses them
and dims their buttons, and a refusal for the talosconfig's role names the
roles that may ask (`os:admin`, `os:operator`).

- **Restart** on a service row of the machine's page
  (`machine.MachineService/ServiceRestart`, `talosctl service <id> restart`).
  The machine decides which services take it: Talos 1.14 restarts `kubelet`
  and answers that `etcd` and `machined` do not support a restart through
  the API, and those words are shown.
- **Reboot** in the machine's bar (`machine.MachineService/Reboot`, mode
  `DEFAULT`, `talosctl reboot`). When the machine is a Kubernetes node that
  is Ready, "Drain the node first" is offered and on: the sheet then holds
  the drain's plan and dry run, the drain runs after the screen lock as from
  Drain, and the reboot is sent only once every pod to evict is gone.
  A drain that is stopped, or left with pods held or failed, sends no
  reboot.
- **Hand off leadership** in the bar of the etcd screen
  (`machine.MachineService/EtcdForfeitLeadership`, `talosctl etcd
  forfeit-leadership`), sent to the leader's machine; the answer names the
  new leader. Dimmed, with the reason, when etcd has one voting member or no
  known leader.

Once the machine took the call, what shows it is read again at once, on
every screen: its row in Machines, its page and its System tab, and etcd
(members, alarms, the etcd screen, the tile on Now) after a restart of
`etcd`, a reboot or a leadership handed over. Then the machine is followed:
read every 3 s, with what shows it, until the restarted service runs again
without a failing health check (2 min at most), or until the rebooted
machine went away and answers again with every service settled (10 min at
most, the node and pod lists read once more at the end). The end of a debug
shell has the machine's reads made again too. On the Kubernetes side, a
cordon, an edit or a delete of a node, an eviction, a deleted pod or node
shell has the node and pod lists that Machines, a machine's page and Now
share read again a second later.

Every change goes to the machine its page names. The Talos API sends a call
that names no machine to the endpoint's own, so a machine whose Node gives no
address (`InternalIP`, else `ExternalIP`) has no Talos part on its page, which
says why. Right before a change, a debug shell and the drain ahead of a
reboot, the machine at that address is asked for its name: when it answers
with another one, nothing is sent and the sheet names both.

Before a reboot of a machine that may hold an etcd member (every machine
but a known worker), and before a restart of `etcd`, the sheet reads etcd's
members and asks each one for its status, 4 s at most per member, then
counts what would be left: a member is healthy when it answers, follows a
leader and reports no error. The call is refused, with the count and the
members to bring back first, when it would leave fewer healthy voting
members than quorum (one of two healthy of three, either of two), when
etcd cannot be read, and when none of its members can be told to be the
machine's own (by the id its etcd gives, its address or its name). It warns when quorum is kept with nothing to spare
(one of three healthy). When the machine holds etcd's only member, the
button stays off until "The whole cluster goes down until this machine is
back; do it anyway" is ticked. A member that is already unhealthy takes
nothing away and is not held back. etcd is counted again right before the
call, after a drain.

A machine's page opens a shell on the node itself, from Node shell in its bar,
as `kubectl debug node/<name>` does: a pod named
`lookout-node-<node>-<5 random characters>` (at most 63 characters) pinned to
the node with `nodeName`, in the node's process, network and IPC namespaces
(`hostPID`, `hostNetwork`, `hostIPC`), with one privileged container that
mounts the node's root at `/host` and runs `sleep 3600`. It tolerates every
taint (one toleration with `operator: Exists`), is never restarted, ends after
an hour whether or not it started (`activeDeadlineSeconds: 3600`) and carries
the label `lookout.nerds.casa/node-shell`. The sheet shows that Pod as it is
sent. The namespace (`default`) and the image (`busybox:stable`) can be
changed there and are remembered per cluster. This is full root on the
machine: every process and every file of the node, those of the other pods
included. Where the node has a shell of its own, `chroot /host` gives it;
Talos has none, so there the shell is the busybox of the pod's image, with
the node's files under `/host` (the sheet keeps this, and what becomes of
the pod, under a folded Details row). The namespace has to admit
privileged pods: Talos enforces the `baseline` Pod Security Standard
everywhere but `kube-system`.

The pod is checked with a server-side dry run, so a refusal by RBAC, Pod
Security or admission shows in the API server's words and the button stays
disabled; then comes the screen lock, the pod is created, and the sheet waits
for it to run, telling why when it does not (the node cannot pull the image,
say) and offering to delete it. The shell then opens in it like in any
container, as a terminal or line by line. A node shell pod that already runs
on the node is used again instead of creating another. Leaving the shell (its
Back, or in two panes a row, a tab, Settings or another cluster) asks
what becomes of the pod: Delete goes through the confirmation of any removal
(the request, a dry run, the screen lock), Keep leaves it running. A pod that
was kept is listed under Safety on the cluster's page, with Delete, until it
is gone. Lookout deletes a pod only after reading it and finding the label,
and deletes that very pod (a UID precondition); a read-only cluster refuses
the pod and its deletion. Pods created by older builds carry
`lookout.casa.nerds/node-shell` instead: they are listed, used again and
deleted the same way, one list per label, as a label selector cannot ask for
either of two keys.

The screen lock or a fingerprint unlocks one container's shell at a time,
until 10 min pass without a key or output, the app lock engages, or the app
spends more than 60 s in the background. Output stays on the screen and in
memory only, and nothing of a session or of a call to a Talos machine is
stored on the device. A
cluster can be set read-only: the data layer then refuses every write,
every shell and every port-forward before anything is sent, and the buttons are dimmed with the
reason.

A pod, a Service or a workload page forwards a port, from Forward port in
its bar (a button on a Service's page, in the menu elsewhere), as
`kubectl port-forward` does: a port of the device, on `127.0.0.1`
only, leads to a port of a pod through the API server's portforward
subresource. A pod offers the TCP ports its containers declare and any other
port typed in; a Service offers its ports, each led to its target port in
the first ready pod behind it (a Service that selects no pods, an
ExternalName among them, or declares no TCP port keeps the action dimmed and
says why); a workload offers the ports of its first
ready pod. The local port is the pod's own number when it is free and above
1023, else one the system picks. A port that looks like a web page (its
name, its `appProtocol`, a usual number) is marked `http` or `https`, which
the sheet lets you change; such a forward opens in a Custom Tab of the
browser, at `http://127.0.0.1:<port>`.

A forward through a Service or on a Deployment, a StatefulSet, a DaemonSet
or a ReplicaSet follows it: when its pod is gone, as after a rollout, the
connection goes to the pod that is ready there now, with nothing to do and
nothing lost of what the browser sent. For a workload, that is a pod it owns:
the labels of another can match its selector. With no ready pod, or for a
forward to a pod by its name once that pod is gone, the list, the notification
and the row on Now say that it leads nowhere. The first one looks for a ready
pod every 30 s and says so no more once one is there, or once a connection opens.

A forward passes the same gate as a shell: a read-only cluster refuses it,
and the screen lock is asked each time one starts. It then stays open when
you leave Lookout, held by a foreground service, until you stop it: the app
lock and the time away do not end it. Each forward has an ongoing
notification for as long as it runs (the local address, the pod or Service
and its port, the namespace and the cluster): a tap opens the list in the
app, Open in browser (a web page only) opens it, Copy URL (Copy address
when it is no web page) puts `http://127.0.0.1:<port>` (or
`127.0.0.1:<port>`) on the clipboard, and Stop ends that forward. Android
asks for the right to show notifications the first time; refused, the
forward still runs and shows in the list. The list of the forwards that
run, of every cluster, is one sheet, Port forwards: it opens when a forward
starts, from that notification, and from a row on Now that says how many
forwards run and where they listen, shown only while one runs. It gives each forward's address with a copy button,
the connections open and served, why the last one failed (nothing listens
on the port, the right to `pods/portforward` is missing), Open in browser
and Stop. Stopping closes the listener and every connection. Setting the
cluster read-only or removing its kubeconfig stops its forwards at once;
the service ends with the last one. Nothing of what passes through a
forward is kept. While a forward runs, any app on the device can connect to
its port.

The actions of a page sit in one bar at its bottom, above the navigation bar,
on every page that has some (objects, Argo CD apps, an alert, machines, etcd,
a cluster's settings): reads first, then changes, removals apart at the end,
and a menu for those that do not fit. The rule, and what stays out of the
bar, is in [`ui.md`](ui.md).

Each fact has one place: Now's tiles give one number each and open the screen
that owns the detail; the cluster's page, Machines and
Search link to those screens by name without repeating their numbers. The
table of which surface owns what is in [`ui.md`](ui.md), "One place per fact".
