# Now and the widget

What needs a person, on Now and on the home screen, and the links that open a page of the app.

## Tabs and large screens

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
cluster was last in use. The rules are in [ui.md](../ui.md), "Large
screens". A phone, also on its side, keeps one page at a time; a cluster
put in use from the sheet of an import closes it the same way.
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

## Now

What needs a person in the selected cluster, polled every 30 s
(the pods every minute from 2000 of them and every 2 min from 5000, the
Argo CD apps the same from 100 and 250; an app that syncs is followed
all the while):
failing workloads (the one that broke last comes first, told in full: what is wrong, when the
kubelet tries again, the liveness or startup probe or the `postStart` hook the kubelet stopped
it for, as the events tell (`KubeletStops`), else the line of its log that says why or, for a container that cannot
start, what the kubelet says (of an image it cannot pull, in words: not in
its registry, credentials refused, a limit reached, no build for the
processor, a registry that does not answer), how the last run ended and after how long
(an exit code with a common meaning in words too, `kube/ExitCode.kt`: "Exit 139
(segmentation fault)"),
and the Argo CD app that lists the workload among its resources as a line
that opens the app; a pod that runs reads as a crash loop for 10 min after
its third restart and each one that follows, unless its machine restarted:
at least 3 pods of 2 namespaces on it did in that time, and none ran on),
CronJobs with failed runs (one
item per CronJob, with the count of failed runs, how the last one failed in
the words of its page and when, not one per Job; a failed pod is no item once its Job completed on another
try, or once a later run of its CronJob completed, nor is it failing in
Search or counted by the pods tile), NotReady nodes (since when, and since when one is cordoned: a machine
set aside, then switched off, reads apart from one that fell; one made less
than 5 min ago that has not been ready yet is no item), pods the scheduler cannot place, with how many nodes each reason rules out, or that the scheduler they ask for has written nothing on (it is down, or none has that name), Argo CD
apps that are degraded, missing or out of sync, or that Argo CD reports an
error on (a ComparisonError, SyncError or InvalidSpecError condition,
with its message; such an app may be neither out of sync nor unhealthy,
and fails only when it is also degraded or missing). Without such an
error, a degraded or missing app names the first object that broke it and
how many more did, and an app out of sync says why its last sync failed,
with the object it failed on. Then Argo CD apps whose
health is Unknown (not in the first 2 min of an app that dates its
creation), ApplicationSets on which Argo CD reports an error (`ErrorOccurred`:
their apps run on but no longer follow them; one listed stays while they
cannot be read; an app that is only out of sync because its set, which syncs
step by step (`RollingSync`), has not come to it is not listed: the app that
holds the step says how many wait for it, and while the step goes on, under
30 min, the set is under way, "Step 2 of 4"), Ceph health (an item per CephCluster, named when the cluster
has several) and a CephCluster that Rook cannot configure, in its words,
amber even while Ceph is healthy: what was asked of it is not applied,
cert-manager Issuers and ClusterIssuers that are not Ready, each with the
count of the certificates that wait for it and have no item of their own,
Certificates that are not Ready, expired, or not renewed (two failures in
a row, a renewal a day late, or one overdue within 7 days of the end), each
with why: the ACME Challenge of the name that does not pass, read only
while a certificate has a trouble, else what cert-manager wrote of its last
try,
SecretStores and ClusterSecretStores of External Secrets that are not Ready,
each with the count of the ExternalSecrets that read from it and of the
PushSecrets that write to it, those that got no value from it or did not reach
it having no item of their own, PushSecrets that never pushed (red), that could
not push again, whose refresh is late, or whose Secret is gone with what they
had pushed (amber), ClusterExternalSecrets and ClusterPushSecrets that could not
make their object in a namespace (amber), with the namespaces and why,
ExternalSecrets that never made
their Secret (red), and those whose Secret keeps older values as it cannot
be refreshed, or whose refresh is late by a whole interval and at least
15 min (amber), each with the key of the store that fails and why, from its
last event, read only while one has a trouble: its conditions do not say it,
SealedSecrets of Sealed Secrets whose controller could not make their Secret
(red), or whose Secret is there from before (amber), with the keys that do not
open; the Secrets there are, without what they hold, are read only while one has
a trouble, and one its controller made since is no trouble,
LoadBalancer Services whose address no machine announces while a
CiliumL2AnnouncementPolicy asks for it (red): no lease of it is held for over
5 min, or its machine has not renewed it for as long, named with how long ago;
when no lease of Cilium's announcements was renewed lately, one item for each
policy with the count of its Services if Cilium's settings (`cilium-config`)
still have it announce, as no machine matches it any more, else nothing, as in a
cluster that went to MetalLB; the leases tell the time, not the device; not one
that keeps its traffic to the machines of its pods, nor before Kubernetes 1.31,
which does not pick Services by type; and the Cilium pools that overlap another
and so give no address (amber),
Longhorn volumes, named by their claim: one whose data cannot be read (red, at
once), and one with fewer copies than asked for, for over 30 min, as Longhorn
gives a machine 10 min to come back before it makes another copy, or as soon as no
disk takes a new copy, with why; the disks Longhorn cannot use on a
machine that is fine, and a backup store that does not answer, after 5 min
(amber); failed backups are told on their own page only,
Kueue's ClusterQueues and LocalQueues that let nothing in though nobody stopped
them (a flavor or a ClusterQueue that does not exist), after 5 min, in amber, with
how many Workloads wait in them; a Workload that waits in a queue that works is
told on its own page and its Job's only,
Gateways that no controller took or programmed for over 5 min, or with a
listener whose conditions are not met (no certificate, a port in conflict),
each with the count of the routes that go through nothing else, HTTPRoutes
and GRPCRoutes that a Gateway refuses or that none answers (red when none
takes them), or with a backend that is not resolved (amber), in the words of
their page; a route refused or unanswered because of a Gateway listed is told
by that Gateway alone, and the other kinds of route by their page,
policies of Envoy Gateway that a Gateway refuses for over 5 min, in its
words (red for a SecurityPolicy, as who may enter is not checked as asked,
amber for the others and for one in conflict with another), or that no
Gateway has answered (amber: its target may be misspelt or gone),
the routes Traefik leaves out for over 5 min after they were made, as it only
logs it: they name a Service, a middleware, a TraefikService, a TLSOption or a
parent the cluster lacks, or a port in quotes (red when no rule is left, amber
when another still serves, as for a TCP route short of one of its Services),
TraefikServices left out for the same, each with the count of its routes; what
they name in a namespace the credentials cannot read is not judged, and
CloudNativePG clusters without a primary or short of ready instances
(instances a person fenced are named as such, amber, red when the primary is
one: no failover follows; replicas that diverged from the primary, which the
operator puts aside until they are rebuilt, are named too, and a lost primary
none of them can replace), those their operator stopped working on for over
2 min though the instances run (a plugin it cannot reach, an image catalog it
cannot read), in its words, amber, red when it says the cluster cannot be
recovered, those whose update waits for a person to switch the primary,
whose WAL has not been archived for over 10 min, or whose last backup
failed (as the condition `LastBackupSucceeded` tells it of every method, and
the dates of the status without it), or whose backups stopped: every
ScheduledBackup of the cluster is suspended or has missed two runs, for over
a day. A cluster nothing plans a backup for is no item, nor is a failure in
the past of one set for no backup: its page says so. A Database, a
Publication, a Subscription or a DatabaseRole the operator could not apply for over 5 min
after it was created is an item too, with the reason of its status.
With the Vertical Pod Autoscaler found, a workload with a container
OOMKilled in the last hour whose memory limit, or else request, is below
the target of the VPA that sizes it: one item per workload, naming the
container, what it had and the target, opening the VPA (a workload
without a VPA has no such item).
With KEDA found, over 5 min after it was created: a ScaledJob that cannot create
its Jobs (red); a ScaledObject or a ScaledJob KEDA cannot scale, or with a
trigger that cannot be read while none asks for replicas, and a ScaledObject on
its fallback, with the triggers that fail (amber). A trigger its autoscaler
cannot read either is told by the item of that autoscaler only, and a paused
object is no item.
With Argo Rollouts found, over 5 min after it was created: a Rollout whose
update waits for a person to promote it, with its step and what the new version
gets (amber); one whose update was aborted, whose new version made no progress
within its deadline, or whose spec the controller refuses, with the reason, red
when none of its pods serves, else amber, as the version before goes on serving.
An update that goes on by itself is under way, and one that ended is in "Changed
lately". One paused in its spec is no item.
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
the failure may be the drain. The page of such a pod says it too (`kube/PodMachine.kt`).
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
With them, the rules (PrometheusRule, VMRule), the scrapes and the alert
routes (AlertmanagerConfig, VMAlertmanagerConfig) that an operator refused
for every server that picks them, with its error: none of their alerts can
fire, and nothing else in the cluster says it. One refused by a single
server of several says so on its page only.
It lists an API that a Service of the cluster answers (metrics, for one)
once the API server has had no answer from it for 5 minutes: one item per
Service, failing, as no namespace can be deleted meanwhile, with the other
APIs down with it and the words of the API server, opening the APIService.
It lists the scheduler and the controllers of the cluster, before anything
else, once nobody has renewed their lease in `kube-system` for 2 minutes:
what runs goes on and looks well, but no new pod gets a machine, or nothing is
created, replaced or cleaned up. The time is that of the API servers, from
their own leases. A lease left behind by a part that asks for none
(`--leader-elect=false`) is told from a part that stopped by the pods made or
placed since (`kube/ControlPlane.kt`). It opens the Lease.
It lists the DNS of the cluster, next, once the Service
`kube-dns` of `kube-system` has had no endpoint that answers for 2 minutes:
workloads that ask for a name fail after it, and the newest trouble comes
first, so they would stand above their cause. It opens that Service. A
cluster whose DNS goes by another name has no such item.
It lists a namespace still there 10 minutes after its deletion was asked,
in amber, the longest first, with how long it has lasted, what holds it (a
finalizer, an API that does not answer) and what is left in it, as on its own page.
It lists a Service of type LoadBalancer that has no address 10 minutes
after it asks for one, in amber, with what its conditions or the last
warning about it say; not one with `externalIPs`, nor before Kubernetes
1.31, which does not pick Services by type.
It lists an object of a kind Lookout has no page for (a tunnel, an identity
realm, a cluster of machines) once its own `Ready` condition, or the one that
stands for it, has been false for 10 minutes, in amber, with how long and
what the condition says (`kube/OtherKinds.kt`); not one that is suspended,
stopped or done, that waits for its first user (a KubeVirt disk), whose
image was never imported (a DataSource) or that matches nothing (an nmstate
policy), nor one that another object made, whose maker says it. The objects are
read every 5 minutes, 80 kinds at most, those whose controller writes a
status; a kind with more than 500 objects is left out, and so are the
resources of Crossplane's providers. A kind whose list fails keeps what it
told: the operator that converts its objects may be what is down.
It lists an autoscaler that has not read its metrics, or could not scale,
for 10 minutes, in amber, the oldest first, with why, in the words of its
page; not one that is off while its workload is at 0 replicas. One that has
been at its maximum for 15 minutes and asks for more is listed too, with
the metric that asks ("CPU 92 % / 70 %"): the controller says so
(`ScalingLimited`, `TooManyReplicas`), so not one whose metric is a little
past its target, which the controller lets be.
It lists a CronJob that started no run when one was due, 10 minutes later,
in amber, the first missed first: since when it has not run and when the
first missed run was due, or the run that has not ended and lets no other
start (`Forbid`), once that run has lasted 6 hours. Nothing is said of a
suspended one, of the runs due before its last edit, of a schedule Lookout
does not read (`@every`), nor of one whose last run is at none of its times,
as its controller is then in a zone the cluster does not tell. One that never
ran is listed after two missed runs. The page of the CronJob says the same.
It lists a CronJob whose runs start and do not end, in amber: three at once
or more, the first for over 6 hours, where each starts beside the others
(`Allow`); and three runs in a row that the next one replaced, without one
that completed (`Replace`), which leaves no failed Job
(`kube/EndlessRuns.kt`). Runs may overlap by design: while some complete,
those still there are told when four times as many were due since the first
of them, or when none of the last three completed for 6 hours; while none
has completed since the first started, after 12 hours. A CronJob does not
say how long its runs last, so one with a few very long runs among short
ones on purpose (most take a minute, one an hour takes 7 h) is told too.
Runs missed while
the controllers were away were not replaced: back, they start the last one
due, late, which the CronJob shows.
It lists the certificate requests nobody approved nor denied for 10
minutes, in amber, one item per user that asks: how many, since when, and
under the name of the machine when its kubelet asks (without that
certificate it gives neither logs nor metrics).
It lists each admission webhook configuration with webhooks whose
Service has no ready endpoint for 5 minutes or more (a one-replica
webhook restarting is not listed), or whose `caBundle` holds only CA
certificates that have expired (the API server then refuses what the
webhook serves, and its Service looks healthy), from the same read as the Admission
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
per alert name with the count of its instances and for how long the oldest
has been firing, opening the alert's page
(the alert list when several fire). An alert that names an object already
listed (a pod or its workload, a node, a claim, a Certificate) is not an item of its own:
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
count of zero alerts is not read as all clear. When the rules are evaluated,
the item is "Alerts not sent", in red, once Alertmanager lists for this
cluster none of the alerts that fire for 10 minutes in the vmalert or the
Prometheus in use, silenced and inhibited ones included, or does not answer
over two reads (`AlertDelivery`; the ruler of Mimir may send to an
Alertmanager of its own). The Watchdog of kube-prometheus-stack always
fires, so a cut between the two is seen on a quiet cluster too. Before it
says so, it asks the engine where it sends: one that sends to another
Alertmanager, or that was never given one, tells nothing, nor does a
vmalert too old to say it. It asks
each replica, as they do not share their alerts, and leaves out one that
started less than 10 minutes ago. An alert that `alert_relabel_configs`
drops is told as not sent when nothing else fires.
It also lists what is wrong without failing yet, each only past a delay so
that work under way stays out:

- nodes under MemoryPressure, DiskPressure or PIDPressure, one item per
  node with every pressure it reports, how full its disk is, and how many
  pods without a node wait for it to end. Another problem it reports is on
  the line of the pressures, "· reports KernelDeadlock". Under DiskPressure with no disk
  nearly full any more, it says that the space is back: the kubelet keeps
  the condition 5 min more;
- nodes that are ready and have reported another problem of their own for
  5 min: the conditions of the node problem detector (KernelDeadlock,
  ReadonlyFilesystem, FrequentKubeletRestart), of the network
  (NetworkUnavailable), of a cloud's agent (StorageReady=False) and of K3s
  (EtcdIsVoter=False), by the rule of the machine's page. The item is that of
  the pressures, with their names and what the first one says. A condition that
  is Unknown, maintenance under way and a node its autoscaler takes away are
  not listed; a node that is NotReady says on its own item what it reports,
  after the workloads that wait for a person;
- nodes whose disk is nearly full before any pressure, with what is left.
  The disk that holds the images, which is the only one of most machines:
  from 80 % once it stays there for over 4 min, as the kubelet removes
  unused images on its own, at once from 85 %, where it puts pods out when
  that is not enough. A main disk without the images: 85 % and 90 %.
  Inodes: at once from 90 %. It is what the kubelets measure
  (`stats/summary`, every 5 min, with the volumes), the disk of the images
  apart where they have their own. The marks are the defaults of the
  kubelet, its own configuration is not read;
- nodes cordoned for over 1 h, dated by the unschedulable taint or, without
  a time on it, by when `spec.unschedulable` was written (managed fields).
  A cordon the cluster does not date is not listed, nor is a node already
  listed as NotReady or under pressure;
- nodes ready for over 10 min that a startup taint still closes to new pods:
  the cloud provider, the network, a storage driver
  (`node.cilium.io/agent-not-ready`), a cluster autoscaler or a readiness
  rule (`readiness.k8s.io/`) is to take it away once started. It is dated by
  the taint or, without a time on it, by when the taints were last written;
- pods on a node for over 10 min whose containers have not started
  (ContainerCreating, Init), one item per workload, with the last warning
  event of one of them (FailedAttachVolume, FailedMount);
- pods running but not ready for over 10 min (since their Ready condition
  turned false), one item per workload, with the last warning event of one
  of them (a failed readiness probe, say), or the readiness gate that keeps
  one out though its containers are ready and what its condition says (a
  cloud load balancer that does not find it healthy). The table line of a pod
  counts the gates that are met, so no other read finds them;
- pods still there 10 min after the end of their grace period (stuck
  Terminating, a finalizer), one item per workload. These, the pods that do
  not start and the ones not ready have no item of their own when every
  machine they are on is silent (its kubelet stopped answering): the item of
  the machine names their workloads ("Holds pods of api, web +4",
  DaemonSets last), and takes the alerts about them. A StatefulSet whose pod
  does not go comes first ("db waits for its pod to be deleted"), as it makes
  no other one until a person deletes it. On a machine that is NotReady while
  its kubelet answers, only the pods that do not start are told that way;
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
  short Deployment from the Deployment itself. A claim that a StatefulSet
  may not make (a full storage quota) leads the reason with its name:
  "data-db-0: exceeded quota: …". A refusal by Pod Security, a line per
  reason and container, keeps its level and its reasons
  (`kube/PodSecurity.kt`): "PodSecurity restricted: runAsNonRoot != true,
  seccompProfile". A Job that has not ended
  and whose pods are refused (its FailedCreate events) is told the same
  way, in red, unless a pod of it runs; the runs of one CronJob are one
  item, the oldest;
- workloads with 3 pods or more made in the last 24 h and evicted by their
  machines, in amber, with how many, even while a pod of them runs: a
  ReplicaSet runs another in place of each, which goes the same way; the
  item opens the workload;
- workloads with a container that fails again and again and runs in between,
  in amber (`kube/RepeatedFailures.kt`): 3 restarts or more, the last run ended
  in failure after 10 min to 12 h, and the container has not run for twice as
  long since. The kubelet counts restarts over the whole life of the pod and
  keeps one run: a pod that lived less than two such runs, or restarted less
  than once in 12 h on average, is left out, so an old pod that starts to
  fail is told late. So is a run its machine stopped as it went down. The item says how many restarts, when the last one was and how
  the run before ended ("Killed for memory · limit 512Mi · Ran 40 min"). A
  shorter run is a crash loop, listed in red as such. Only pods whose line in
  the pod table counts that many restarts, the last within 12 h, are read
  whole for it;
- PersistentVolumeClaims whose volume no longer exists (phase Lost), at
  once and in red;
- PersistentVolumeClaims being deleted for over 1 h, in amber: a claim
  deleted while a pod mounts it goes with its last pod, and until then its
  data can still be saved. The item says what it waits for and, from the
  reclaim policy of its volume, whether its data is deleted with it;
- PersistentVolumes whose claim was deleted over 10 min ago and whose storage
  was to go with it (reclaim policy Delete), in amber, under the name of the
  claim, with the last warning about them ("VolumeFailedDelete: ..."): the
  storage is still paid for, or still takes room. The 10 min count from the
  policy when it was set to Delete later. Not one that is kept on
  purpose (Retain), nor before Kubernetes 1.28, which does not date it;
- PersistentVolumeClaims Pending for over 5 min, with the StorageClass
  they ask for and whether the cluster has it, and with the last warning
  event about the claim ("ProvisioningFailed: ..."). A claim of a class that
  binds at the first consumer is listed only once a pod that mounts it
  has a node: until then it waits as planned;
- claims whose volume is 85 % full or more (amber), 95 % or more of its
  bytes or of its inodes (red), as the kubelets measure them: one item per
  claim with its namespace, the fill, used of capacity, and the pods that
  mount it, opening the claim. The fill is read from each ready node's
  `stats/summary` through the API server (`nodes/proxy`, get; an admin
  kubeconfig has it), the same read as the claim's page, every 5 min
  while Now shows and not on a pull, and not at all while no claim is
  bound. Where that access is refused, or a kubelet does not answer, the
  metrics store in use is asked for the rest in one query
  (`kubelet_volume_stats_*`, the last 5 min), as long as its series are known
  to be of this cluster (`SharedStore.own`); with neither, a Now with nothing
  to list says "Volumes not measured" in one gray line. A
  volume whose filesystem is over twice its claim (a local path or a host
  path, which lives on the node's disk) is left out: its fill is the
  node's disk, which the node tells as DiskPressure. The home-screen
  widget does not count these items: it does not read the kubelets;
- Argo CD apps Progressing for over 30 min, since when their health
  changed (`status.health.lastTransitionTime`, Argo CD 2.14 and later).
  Without it only a sync that still runs dates the app, by its start
  (`status.operationState.startedAt`): a sync that ended says nothing of
  an app that turned Progressing later, so such an app is not listed;
- Argo CD apps whose auto-sync a person turned off over 24 h ago, from
  Lookout or from the Argo CD UI, and forgot: nothing is deployed any more.
  Who did is read in the managed fields, so one Git keeps off is not
  listed. Since when is what Lookout wrote down as it turned it off (the
  `lookout.nerds.casa/auto-sync-off-at` annotation), else "at least" since
  the last change of who did: any sync asked for later moves the time of the
  managed fields. An app OutOfSync meanwhile says it as its reason, from the start;
- Argo CD apps whose sync has run for over 30 min, whatever their
  health ("Sync running for 2 h"): it waits on something that does not
  come, a hook that hangs or a resource that never turns healthy. Within
  those 30 min, an app out of sync or missing what its sync has not
  created yet is no item: it is under way;
- Argo CD apps that wait for a person's approval, at once: a sync stopped
  before it prunes an object with `Prune=confirm` ("The sync waits for
  approval to delete pvc/data +1"), or a deleted app with an object
  that has `Delete=confirm` or `Prune=confirm`;
- with Flux found: Kustomizations and HelmReleases whose reconciliation
  failed (Ready is False, not in their first 5 min), and which stay
  listed while the controller tries again after a failure ("Last attempt
  failed (HealthCheckFailed), trying again"): it says Reconciling at the
  start of every try, for as long as the health checks take. So are the
  sources (GitRepository, OCIRepository, Bucket, HelmRepository,
  HelmChart) that fail, one item each: what they feed stays Ready at the
  old revision. A HelmChart is not listed beside its HelmRelease or the
  source it is read from. So are the image kinds (ImageRepository,
  ImagePolicy, ImageUpdateAutomation) that fail: what runs stays as it is
  and no new image reaches Git. A policy is not listed beside its
  ImageRepository, nor an automation beside its Git repository. It is one
  item by cause: it says how many objects
  wait for it ("12 objects wait for it"), through `dependsOn`, or for a
  source through what is made from it, and a Kustomization or HelmRelease
  that stopped at a failing source has no item of its own. Those that wait
  for each other in a loop are each listed, after 30 min. And the ones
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
  Kopiur stalled, schedules whose SnapshotPolicy does not exist (Kopiur
  keeps them Ready), and schedules whose next run, as Kopiur wrote it, is
  over 30 min past (not while suspended); restores that failed in the
  last day, that wait on something for over 15 min, or that run for over
  6 h; Maintenances whose quick or full pass failed on its last runs;
- with Crossplane found: composites of any kind that are not synced or not
  ready for over 5 min, with what Crossplane says, the ones paused for
  over 24 h, and providers, functions and configurations that are not
  installed or healthy. The definitions name the kinds that are listed. The
  Objects of provider-kubernetes and the Releases of provider-helm that no
  composite made are told the same way; the managed resources of other
  providers are not, as they bring hundreds of kinds to list;
- with Helm found: releases whose latest revision failed, and the ones in
  a pending status (install, upgrade, rollback) or uninstalling for over 10 min, dated by
  the `modifiedAt` label of the revision: Helm was interrupted. An item
  opens the release. A release with the namespace and name of a Flux
  HelmRelease already listed is told by that item alone;
- with a talosconfig paired: Talos machines with a service that is not
  healthy, with what the first to look at waits for or how it failed (one
  that waits for another service only follows it; the read per machine that Machines makes, shared with it,
  every 5 min while shown and not on a pull), and etcd when it raises an
  alarm (NOSPACE, CORRUPT, as its members tell them) or when its voting
  members leave no margin: two, or one where the cluster has several
  control planes. A cluster built on one control plane is not listed for
  it;
- with a talosconfig paired, from the health each machine reports (the
  reads Machines makes, shared with it, every 5 min while shown and not on
  a pull): a machine whose clock is not in sync for over 5 min (a machine
  told not to sync, a container, is left out), a machine with a disk that
  fails its own check (amber, red once an NVMe disk is read-only; Talos 1.15
  with a `DiskSMARTConfig`), a machine with a volume that Talos has not
  brought up for over 10 min, with its reason (no disk matches, a key that
  does not unlock it), a machine out of the
  `running` stage for over 10 min, dated by when its MachineStatus last
  changed, and Talos versions that differ while nothing is being upgraded:
  every machine runs, none has an upgrade staged, and none changed state in
  the last 30 min. The versions item opens the Version resource of every
  machine; three machines stuck in the same stage, with a clock out of sync,
  or whose disk of the same name fails for the same cause, show as one entry;
- the client certificate of the kubeconfig in its last 14 days (amber),
  or once it has ended (red: the API server answers 401 to it), or its
  token when it is a JWT that tells its end, in the last quarter of its
  life (14 days at most), read from
  the stored kubeconfig and not from the cluster, so it shows whatever the
  reads answer. It opens the cluster page;
- the certificate the server shows, in its last 14 days or the last
  quarter of its life when that is shorter: once it has ended, Lookout and
  kubectl no longer connect. It is read from the connection every 2 min,
  and is the one of a proxy where one answers before the API server. A
  kubeconfig that asks not to check the certificate has no such item;
- the clocks of the device and of the API server, when they are 2 min apart
  or more ("Clocks differ", and which of the two is ahead): the ages Lookout
  shows are counted from one to the other. Both stand under Connection on the
  cluster page they open, the clocks with a way to the date settings of the device. Read every 5 min from the date of
  the server's answer to `/version`, or of a proxy's before it.
When the nodes or the pods cannot be read and nothing was read before,
the headline says "Cluster not read" (not "Checking…") and a notice under
it says why: a short title ("Connection timed out", "Credentials
refused"), one plain sentence with the next step, the server's own words
under Technical details, and what helps (Retry while the way or the
server fails, Cluster settings or Sign in when a person has to mend the
credentials). The words are the same wherever a read fails (Machines,
Events, Search, an object's page, logs, a machine's page, the widget):
the device is offline, the server's
name does not resolve, nothing answers at its address, no answer in time
(each of the three says when Lookout goes through no VPN and the address is
a private one or the name does not resolve, and opens the VPN settings of
the device), the server's certificate is not trusted, is
for another name or has expired, the server refused the client
certificate, the kubeconfig's client certificate has ended, the cluster
refused the sign-in (OpenID Connect, a cloud) or the credentials of the
kubeconfig, Talos refused the talosconfig, the credentials may connect
but not read this (403), the API server answers 5xx, or it does not reach
the kubelet that a log, a shell, a forward or the use of a machine goes
through (`KubeletWay`: the machine is off or its port 10250 closed, or its
kubelet has no certificate yet or one that is not trusted). A failure of no
such kind keeps its own words. When the cluster page shows beside the list
it says why, and Now keeps the headline alone. Talos calls are put in
the same kinds (UNAUTHENTICATED, PERMISSION_DENIED, UNAVAILABLE,
DEADLINE_EXCEEDED, and the network failures under them); a machine row
on Machines says "Talos API not answering" when it is silent, and the
sentence of its kind when it answered and refused.
Three or more items in the same trouble (workloads that keep crashing,
that cannot pull their image, CronJobs with failed runs, NotReady nodes,
apps out of sync, ...) show as one entry with their count and namespaces,
as bad as the worst of them; a tap opens it in place on each item. The nodes
of a zone that are all silent, while a node of another zone is ready, are one
entry from two on, which names the zone ("Zone eu-west-1a is down · 3 nodes"). When all
the pods of its workloads are on one machine while another machine is open,
it names that machine ("all on worker-2"), which may be what fails. An
Argo CD app has one item, told by its worst trouble: degraded or missing,
then waiting for approval, then out of sync, then the type of the error
Argo CD reports (apps with a ComparisonError go together, apart from those
with a SyncError), then health Unknown, then Progressing for long. The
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
starts on it brings the item back, whatever it was snoozed for, and so does
a StatefulSet that starts to wait on a machine down. Tiles for nodes, pods and firing alerts (red when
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
apps with an operation under way or Progressing. A machine rebooted from
the app is told the same way for as long as it is followed (10 min at
most): "Rebooting for 1 min 05 s, asked here" stands for its NotReady node,
its Talos services, its clock and its stage, with the critical alerts about
it; past that, what is wrong with it is an item again. While nothing needs a person ("Nothing needs you"), the room under
the tiles tells what comes next, from the lists Now reads, in two
sections of at most five lines, six for both, each line opening the page of what it
names: "Coming up" (the soonest first; cert-manager Certificates that end within 30 days and
are not an item, with when cert-manager plans to renew them; the
kubeconfig's client certificate from 30 days before its end, until it is
an item at 14, and its token for twice as long as it is one; claims whose volume is 70 % full or more, until they are
an item at 85 %; the CronJobs that run within the hour, suspended ones
aside, with in how long and at what time, from their schedule (five
fields or a macro such as `@hourly`) and their time zone, UTC when they
name none; the next backup of each Velero Schedule within the hour, by
Velero's own rule: the first time of its cron after its last backup,
`@every` counted from that backup, paused ones aside); the next snapshot
of each Kopiur SnapshotSchedule within the hour, at the time Kopiur wrote
in its status (jitter included), suspended ones aside; the next backup of
each CloudNativePG ScheduledBackup within the hour, as its operator wrote
it) and "Changed lately" (the last sync of each Argo CD app, the last
manifests each Flux Kustomization applied, from the history Flux 2.7 and
later keep, dated by the start of the reconciliation that brought them, and the latest deployed revision of each Helm release, within 7 days, and the
machines that restarted within a day, the newest first; those that restarted within an hour of one another
are one line, "3 machines restarted", which opens Machines). A section with nothing to tell is not shown, and both go
as soon as an item is listed.

While a workload fails, is not ready, is short of replicas or does not
start, or the DNS or a part of the control plane is down, a section under
the items, "Changed just before" (`kube/JustBefore.kt`), lists what Argo CD,
Flux and Helm changed, and which machines restarted, from an hour before it began to 10 min after, three lines
at most and one for each app: first the app, the
Kustomization or the release that manages what fails, then the closest before it. It says when, not that it is the cause.
What has failed for over a day has none.

## Home-screen widget

What needs you in one or several clusters, with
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
no watch, no log, no metric, and no Talos call: what only the app reads
(Talos, etcd, the volumes and disks that fill, the alerting rules) stays as
Now last saw it, but for a machine that is not a node any more. Past 6 h
its row says so ("Machine · seen Mon 14:02"). A cluster that Now saved
less than a third of the interval ago is not read. A read saves the same encrypted snapshot Now saves, so
the app opens on it. The widget is also drawn again whenever Now saves,
a snooze changes, a cluster is put in use or removed, or the app lock
turns. Removing the last widget stops the reads.
A cluster that does not answer keeps its last state with its age, Now's
stale icon in the tone of the cause, and the title Now gives the failure
("As of Mon 14:02 · Connection timed out", "· Signed out", "· Credentials
refused", "· Access denied"); one never read says "Cluster not read" and
the title under it, with where to go ("Credentials refused. Open Lookout
to see why."), also when the background reads are off. It is asked less often after each failure (up
to every 4 h); a lapsed sign-in and refused credentials are asked at the
longest wait, as only the person can end them, in the app. Once the app
read the cluster itself, that failure is over: the widget says no more of
it, and the next run asks as usual. A list that fails (events, claims,
Jobs, the workloads short of pods, an integration) does not fail the
read: it keeps what the last one said. So does one that is late: a read
ends after 60 s with the lists that answered, and only the nodes and the
pods must be among them.
Without a network, or with a low battery, no read runs and none fails:
content older than 6 h then says so with the same icon in amber ("As of
Mon 14:02 · not read since"), unless the background reads are off. Android
draws the widget again every 3 h from what is stored, whatever the network.
A widget whose chosen clusters were all removed says "Cluster removed",
and how to choose another.
Each cluster is drawn as soon as its own read ends; one that is slow to
answer (up to 60 s), when the widget is drawn meanwhile
for another, is told as Now tells a read under way: "As of Mon 14:02 ·
refreshing…", "prod 3, refreshing…" on the line of several, or
"Checking…" for one never read. A run stopped on the
way (Android stops it when the network goes) draws once more.
Several clusters (all of them, or a chosen few, in the setup) make one
report: the headline counts every item, a line gives each cluster's
count (or why it was not read; the headline then says "Not all read"
where it would say that nothing needs you), and the items are mixed worst first,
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
Without it the cluster in use is used. `&server=<address>` beside it tells
two clusters of the same context name apart, as the widget does.

A link only navigates: none writes or opens a shell. One Lookout does not
read opens Now with a line that shows it. A link closes the pages open; a
shell that can still run among them is asked about first, and Cancel leaves
the link. The app lock, when on, asks before the page opens. Back from a linked page goes to the tab it belongs to. Only
the custom scheme is taken, no `https://` link: Lookout has no domain to
verify.

"Copy link" gives the link of a page, with the cluster in use in it, and
"Copy summary" what the page says in a few lines for a chat: in the copy menu
next to the name on an object's, a machine's and an alert's page.
[`links.md`](../links.md) has the full scheme and examples for ntfy and for an
Alertmanager receiver.
