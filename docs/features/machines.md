# Machines and Talos

The nodes, their pools, and what the Talos API adds to them.

## Machines

Up to 12 machines, the machines grouped by site (zone label), a machine that is
down first; pod counts and capacity per machine, the CPU and memory it
uses now (from VictoriaMetrics, Mimir or Prometheus, the store that draws the
charts of the Metrics tab, in one query for all machines; metrics-server, asked
at the same time, shows first while the store's queries run, then stands for a
machine the store does not answer for; on a refresh the last numbers stay until
the new ones come; warned from 85 %; a line under the list names the source,
and how many machines the other one read), and with Talos its
version, unhealthy services, KubeSpan link and, when its 1 minute load is
above its CPU count, that load: a warning above the count, a failure over
twice the count, each with its shape. A line says that its disk is nearly full
when Now does, in the same words, from the last answer of its kubelet to Now
(`NodeDisks.toldAt`); while a line tells one, the kubelet of that machine
alone is asked again, every 5 minutes and on a pull, by the read its page
shows. Where the store has node-exporter,
a line says when tasks wait on memory 10 % of the time or more, and when
another filesystem is 85 % full or more (two more queries in the usage read,
for every machine at once). With one of them the machine takes the amber "!" circle and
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
is not in sync, a disk that fails its own check and why, an upgrade staged
for its next reboot with its installer image, a restart of the last day
("Restarted 3 h ago", `kube/MachineStart.kt`: whoever asked for it, since a machine that restarts by itself leaves no other trace once it
is back; not for a machine that just joined), and a kubelet whose minor version is not the API server's: a note
within the supported skew (three minor versions behind, two for a kubelet
before 1.25), a warning beyond it or when the kubelet is the newer one. The start
is told by the machine's Talos API, or by its kubelet (`node.startTime` of its
`stats/summary`) in the answers Now read last: the list asks no kubelet itself. A
machine that is not running, not ready, out of sync or with a failing disk
sorts with the ones that are down. The Talos part is three resources per
machine (MachineStatus, TimeStatus, and the one META key, `0x07`, that holds
the image of a staged upgrade, read as it is though Talos 1.15 marks the META
keys sensitive) and one list, the SMARTStatus of its disks, each admitted by `talos/TalosGate.kt` and read
with the version; the skew needs no Talos. The tab lists machines and
nothing else: it has no links to etcd, to Ceph or to the Talos resources
of every machine (removed at the owner's request, 2026-12-08). etcd and
Ceph open from their tiles on Now, and Ceph from its row on the cluster's
page too. A Talos resource type on every machine opens from a machine:
the screen of a type on one machine (a shortcut of its System tab, or the
type picker behind "all types") has **On every machine** in its bar,
where the cluster has more than one Talos machine; Search (`is:talos`) and
the Talos page lead there as well. A tap on a machine opens its page. A machine whose node reports a pressure (MemoryPressure,
DiskPressure, PIDPressure) or, for 5 min, another problem (KernelDeadlock,
StorageReady=False) needs a look and says which. A machine rebooted
from the app takes the blue ring and says "Rebooting for 1 min, asked here"
in place of NotReady, a silent Talos API and its services, for as long as it
is followed (10 min at most). A machine whose Node was made less than 5 min
ago and has not been ready yet takes it too and says "Joining the cluster for
2 min": its kubelet registers it before its network has started.

The Resources of a machine's page have a **Disk** line, in use of what it
holds, and an **Image disk** line where the images have a disk of their own.
Each turns amber from the share at which Now tells it: 80 % for the disk that
holds the images, 85 % for a main disk without them.
Its kubelet measures them (one `stats/summary` through the API server, every
5 min while the page is open); credentials without `nodes/proxy` do not see
the lines.

## Machines, large clusters

Up to 12 machines the tab is as above, a
card per machine under its site, or under its value of the label chosen
for the cluster once a worker carries it (machines without it share a "no
pool" group, and the summary line counts the label values in place of
the sites). Beyond 12 (`FleetLayout`,
`kube/Fleet.kt`) a machine is one row: its glyph, its name and the one
thing to know of it when there is one, the worst first (NotReady and for
how long, a silent Talos API, a critical alert about the machine by its name, a pressure or another problem its node reports, cordoned, unhealthy Talos
services, a KubeSpan link down, a disk nearly full, a finding of the fleet's health, a load
above its CPUs, memory pressure from 10 %, another filesystem from 85 % full,
a startup taint that still closes it to new pods, pods failing, degraded or pending, CPU or memory from 85 %); a machine as expected is its name alone, and its page has the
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
(beside the page of a machine there are no cards: the menu offers Rows and
Grid alone, the one shown checked; a window of one pane has all four, and
draws what was chosen);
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
machine; the cell of the machine whose page is open is marked, as its row is.

## Node pools

Kubernetes has no label for the pool of a node; each
provider writes its own. `kube/NodePools.kt` holds the ones read in the
providers' documentation or source, on the Node itself, after those of a
node autoscaler, which its module gives (`poolLabels`). They are tried in
this order, the first a node carries naming its pool:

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

## Machine page

One page per machine, whether it was opened as a
machine or as a Node: from a card of Machines, the "on" chip of a pod,
Search (kind `node`), an item of Now, an event, a member of etcd, a
machine of the Talos resources of every machine, a pin or a link. The
header has its name and its address, the headline says Ready or NotReady
as `kubectl` does (with "joining the cluster" while it is not ready yet in its
first 5 min, with "cordoned" when it is, with "closed to new pods" once a
startup taint outstays its 10 min on a ready machine, and under it the reason and
message of the kubelet when it is not ready, that taint and what fails of the machine's own pods, or how many pods are left to
drain on a cordoned one: static pods and those of DaemonSets stay, and with
credentials held to some namespaces the count is a least), and a machine that runs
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

- **Overview**: the state of the machine, worst first (a critical alert about
  it comes before a load that only asks for a look). What Talos tells of the
  machine itself is there as on Now and the Machines tab, a line each under the
  card or the headline: its unhealthy services by name with what the first to
  look at waits for or how it failed, a stage that is not
  running, what keeps it from being ready, a clock out of sync, a disk that
  fails, a volume that Talos cannot bring up and why, an upgrade staged. A disk
  nearly full is told there in the words of the list. When the API server reads but neither the kubelet nor the Talos API
  answers, the endpoint is asked too: when it answers, the card says that the
  machine is off, or cut from the network, else that the way from this device
  may be. When the Talos API alone is silent, or refuses the read, it says that. Then **Resources**, a line each: CPU, memory, pods and what is
  counted (a GPU, an extended resource), used now of what the machine has,
  with a dashed mark where the requests of its pods stand (their specs,
  read every 5 minutes); a tap adds the share in words, what the pods may
  have where the machine keeps some for itself, which pods ask for a
  GPU, and the load. **Waits** is the share of the last 5 minutes in which some
  process of the machine stood still for its disk, for memory or for CPU time
  ("disk 56 %"), from its kubelet (Kubernetes 1.34 on): from 10 % it has its line,
  never amber, and the open section always says it. The devices a machine offers through Dynamic Resource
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
  storage as what the machine has and what is left for pods, and when it
  last started, unless the top of the page says that it restarted lately;
  the conditions other than Ready; taints; labels and annotations.
- **Pods**, with their count: the pods on the machine, those not running
  cleanly first (failing, pending, degraded), each opening its page, from
  the list Now and Machines share. Each says the memory it uses (its
  working set), and State, Memory, CPU, Disk, Waits and Unused order them, the largest
  use, or the longest wait, first: a machine under MemoryPressure opens on Memory, one under
  DiskPressure on Disk (the ephemeral storage). Ordered by a use, each says
  under it what it asks for ("2Gi", "asks 128Mi"), from the requests Resources
  reads. Unused puts first the pods that keep the most without using it: what
  each asks for less what it uses now, of the memory or the CPU, whichever the
  pods have asked for more of the machine. Its sum is over the list ("Memory
  asked for and not used now: 41Gi of 58Gi"): the room a pod that finds no
  machine could have. While the machine is under the pressure of that resource, the pods
  are in the order the kubelet evicts them, and "First to be evicted on top"
  says so: those that use more than they ask for, in amber, then the lowest
  priority, then the most over. Under Disk, what fills the disk comes first,
  the largest part on top, each with its bar: images, pods (the layers their
  containers write included), and "Volumes, logs, system", which the kubelet
  does not split. That one names the claims
  kept on the disk (a local path) and, with Talos, opens the files of `/var`.
  The images are not in it where they have a disk of their own. The uses are one read of the
  kubelet's `stats/summary` through the API server, every 5 min while the
  tab is open; credentials without `nodes/proxy` see the list without it.
  "Search these pods" opens Search on
  `on:<machine>` to narrow them.
- **System**, with Talos only: services (a row opens its log and has
  Restart; one that is not up says what it waits for or how it failed, in the
  words of its last event, and how long ago Talos wrote it), disks, mounts, processes, network connections and the Talos
  resources. Its reads start when the tab comes near. From Talos 1.15, a disk
  says what its SMART check does (`talos/DiskHealth.kt`): in amber why it
  fails (the critical warnings of an NVMe disk, the attributes of a SATA one
  that reached their limit), then its wear, sectors lost first, then the part
  of its life used, its temperature and its time powered on. A tap opens its
  SMARTStatus. Talos collects it only when the machine configuration has a
  `DiskSMARTConfig`, which the ones made before 1.15 do not: such a disk says
  its model alone, as a virtual one does, and as one that failed and stopped
  answering: Talos drops what it knew of its health.
- **Metrics**, with a metrics store only: CPU and memory over time.
- **Events** and **YAML**: the Node's.
The bar: Kernel log, Cordon or Uncordon and Drain keep a button; Files,
Node shell, Debug shell, Reboot and Edit are in the menu. While the kubelet
does not answer (the Ready condition is Unknown) and Talos does, Restart
kubelet then Reboot lead the changes and Cordon and Drain go in the menu:
Kubernetes can ask the machine nothing until its kubelet is back. They go
back to the menu while the last read of the Talos API failed. A machine
without Talos has Cordon, Drain and Node shell as buttons and Edit in the
menu. A node that does not run Talos, or a cluster without a talosconfig,
gets the same page without System and the Talos actions. A Talos machine
with no Node (opened from a Talos screen) gets the header, "Not a
Kubernetes node", its Talos line, Resources, System and the Talos
actions.

## Talos

With a talosconfig paired to the cluster,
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
on Talos alone. A page opened by the machine's name alone (a link, a pin, a
line of Now) finds that address in the same list, by hostname. While the
nodes are read, the page of a machine, its Talos logs, files and resources
use the address its Node has now, so a page left open follows a machine the
network gave another address. Now says "Talos answers. Machines and etcd are still
available." in a gray note under the failure while the Talos API answers,
which opens Machines, and its etcd tile opens through the talosconfig's endpoint.
etcd's member list answers only with a leader: without one (quorum lost)
it fails with "no leader" after several seconds, so it is given 4 s, and
each control plane the cluster discovered is then asked for its own
member's status (`TalosClient.etcdViews`). The etcd screen says so above
the cards; a member that does not answer keeps its card. Now's etcd tile
reads the members the same way: without a leader it counts those that
answer, amber, as "etcd members, no leader". The list is asked of a control
plane whose Node is ready when there is one, and of another once that one no
longer is. A page of etcd left open asks another one too once no Node has the
address it was opened with (`Views.etcdNow`). A control plane's page links to etcd by name.
etcd keeps one list of alarms, which every member tells whole: each alarm is
shown on the member that raised it, and one of a member that is not listed
in a line of its own. Each member repeats them among its errors, which are
left out, and still counts toward quorum. Under `NOSPACE` (a database over its quota: etcd takes
no write) the screen says in which order it is cleared: defragment, disarm,
and only then delete objects, as the API server cannot compact etcd while
the alarm is on (its compaction starts with a write). Each card offers
**Defragment** and the bar **Disarm alarm**
([writes.md](writes.md)). A card offers it too without an alarm, when half
of its database and 100 MiB or more are free pages.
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

## Talos machine, live

A machine's page reads the Talos machine API, each
section on its own call and its own line of state (reading, the error in
plain words, or the data). Resources, on the Overview, shows the
CPU time spent working between the last two readings (so it appears with
the second one), memory in use and, once open, the load averages, the
memory's cache ("6.2Gi of cache": the page cache, buffers and reclaimable kernel memory,
mostly given back when asked; left out beside a store's memory, read at
another time) and swap where the machine has some, read again every 10 s while the page
shows. A 1 minute load above the CPU count is flagged, folded too: "Load above
its CPUs", or over twice. The rest is on the System tab. Mounts list what holds data, the fullest first, with size, used and
percent; one above 85 % is flagged, and a tap opens its files. Those in
memory (tmpfs) are folded under "In memory" while they have room. Each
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
all", with PID, state, threads and command line, whose credentials read
`<hidden>` as on the page of a pod; sockets of the host
network with their process, the listening ones or all of them. Each list
has a copy button that copies its rows as tab-separated lines. A call the
talosconfig's role may not make says so ("the role of this talosconfig may
not read this"), and so does a call an older Talos lacks; when the machine
gives its own reason for not implementing a call (etcd asked of a worker),
that reason is shown instead.

## Talos files

"Files" on a machine's page lists a directory and reads a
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
- **Sizes.** On a directory, a tap on Sizes counts the bytes under each of
  its folders (`talosctl usage`), one after the other, and then puts the
  largest first; the rows keep their place while it counts. The machine
  walks each folder whole, so nothing is counted without that tap, Stop
  ends it (the folders counted keep their size) and so does leaving the
  page. What was counted is there again on the way back from a folder,
  until Refresh; it is kept in memory only. Where the kubelet mounts
  volumes (`/var/lib/kubelet/plugins`, and in the folder of each pod) is
  left out, as other disks and shares across the network would count, but
  for the emptyDir volumes, which are on a disk of the machine. So are
  `/proc`, `/sys`, `/dev` and `/run`, which are on no disk. This holds for
  every folder above and under them; their rows say why
  (`talos/FolderSizes.kt`). A size is the one the files give, so a sparse
  file counts whole, and one of a folder reads "≥": Talos drops from its
  total each folder whose name starts the name after it (`lib` before
  `libexec`, `1` before `10`), up to its 1.13 at least.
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

## Files of a claim

On a cluster with a talosconfig, the page of a
PersistentVolumeClaim has "Files". It opens the Files screen of the Talos
machine a running pod that mounts the claim is on, at the directory the
volume is in: the path of a hostPath or local PersistentVolume, or the
kubelet's `pods/<pod uid>/volumes/kubernetes.io~csi/<volume>/mount` for a
CSI one (`kube/VolumeFiles.kt`). Nothing runs in the cluster for it: no
exec, no helper pod. Everything above applies, the gate included. The
action is dimmed with the reason when no running pod mounts the claim,
when its pods run on no Talos machine, and for a block volume.

## Talos resources

A machine's System tab ends with what `talosctl get` reads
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
stays masked on top of that, until Show. From Talos 1.15 a talosconfig
below `os:admin` opens these types too, with the secret values replaced by
`REDACTED` by the machine, and a line at the top of the page says so; the
certificates and keys stay refused. The demo cluster holds none of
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
