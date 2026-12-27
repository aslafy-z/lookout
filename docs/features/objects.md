# Objects and search

Finding an object, its page by kind, and its rollout.

## Search

Indexes object names of the common kinds with metadata-only
lists (pods whole, for their machine and problem; the first time, a list that
has not answered after 10 s is named under the field and the others are
searched without it), then matches as you type
(`ns:`, `on:machine`, `pool:name`, `is:failing`, `deploy/name`, `app=x`, a
pasted `kubectl` line). An address finds the pod, the machine or the
Service that answers on it (its cluster address and its external ones; of a pod
and of a Service that have one of each IP version, the first alone),
with or without the port a log writes after it, however an IPv6 one is
shortened, and as a server of both IP versions logs an IPv4 client
(`::ffff:10.0.0.7`, `IpRange.plain`): both are listed by the
columns `kubectl` prints of them, which tell the first. Of a kubectl line, the kind, the name, `-n`, `-l`
with its labels and `kind/name` count; its verb, its other flags with
their values and what follows `--` or a pipe do not (the pattern of a
`grep` over a list of names does). A line pasted into the field is
rewritten in these words (`kind:pod ns:media app=web`); what asks another
cluster or fewer objects (`--context prod`, `env!=dev`) stays at its end,
and Back gives the pasted line again. In the field the filters read take
the primary color and what the search leaves out the tertiary text color;
the words of a name, a filter without its value yet and a word that may be
a kind or a part of a name keep the color of the text. Among other words a verb is a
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
are read while such a search shows). A host or a URL
(`https://shop.example.com/cart`, read as its host) lists the Ingresses
and the HTTPRoutes, GRPCRoutes and TLSRoutes that take it, by name, then by
a wildcard, then those that hold it as a part (`example.com`); an image
(`web:1.25`, `library/web`, a word with `:` or `/` in it) lists the
Deployments, StatefulSets, DaemonSets and CronJobs that run it, their init
containers aside, the Jobs under way, and the pods none of these tells of:
those of an operator (a database), static and bare ones, and those a
rollout has not replaced yet, still on the image of before (`ImagePods`,
which reads a pod of each, 100 at a time every 2 minutes; the search says
how many are left). The magnifier next to the image of
a container, on its page, opens that search. The row says which host or image. The index holds
neither: they are read while such a search shows (`Carriers`), whole for
the hosts, from the Table view for the images. The name of a Service
inside the cluster (`redis.cache.svc.cluster.local:6379`) finds it in the
index, and the pod it names before it. An owner or an object the cluster
does not have lists nothing and says so. ReplicaSets are indexed for
`of:` and show only where a search asks for them (`of:`, `kind:rs`, or
`is:failing` for a ReplicaSet of its own that fails). `ns:`, `on:`,
`pool:`, `kind:`, `of:` and `uses:` complete from the cluster, in a bar above the
keyboard. For `ns:`, `on:` and `pool:` the page itself lists the values to
pick instead of the bar, those that start with what is typed first, each
with the count of what the rest of the query finds in it; a whole name lists
what it finds. A tap in a filter already written lists its other values the same
way (`ns:`, `on:`, `pool:`, `kind:`, a label), under a row that takes it out:
"Any namespace", or "Without is:failing" for a filter without other values
to list (`is:failing`, `of:`, `uses:`). At the end of the query a tap is there
to type more, and lists nothing. What the person opened at least twice of late comes before the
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
API server, so a row names a type, never one resource: "talos" where an
object has its kind, the type, its group, and it opens that type on every
machine. What names a type stands over the objects, under a "Types" header:
the Kubernetes kind the word names with how many objects it has (a tap
lists them alone), then the Talos type it names as `talosctl` reads it
(`machinestatus`, `members`, an alias), then, from three letters, the Talos
types it starts or that hold it. They are five Talos types at most, three
over objects, then "N more Talos types". A type is a kind like the others:
`kind:service` lists the Talos type of that name, then the Services.
`is:talos` keeps the types, the ones worth a shortcut first, and
`is:kubernetes` the objects; the bar above the keyboard offers both where a
search finds some of each. In an `is:talos` search the `kind:` or the first
word names the type, and the words left (`is:talos kind:links eth0`) go to
the view it opens as its value filter, which is how a resource is found by
its id. `talos:links` is read as `is:talos kind:links`. Typing `kind:` with
some letters lists the Talos types after the kinds. Search asks the Talos API for the types
(one call to the endpoint, kept and shared with the other Talos screens)
only while the text may name one: a single word with no filter, a `kind:`
or `is:talos`. A row ends with how many resources the view it opens
lists, all machines together: once it has stood for half a second, a type
in sight is read on each machine, in the read that view shows. There is no
count while a machine has not answered, past 12 machines, nor for a type
that holds secrets, which is read only after the device unlock. The types Lookout never reads are never listed; an `is:talos`
search that finds nothing counts them. A search that a filter empties
says which: a row per filter whose absence finds something ("Without
ns:shop", with how many objects), and over it the closest values when the
one written (`ns:shpo`) is none of this cluster. The closest are listed
while a filter is typed too. A search that finds nothing says
that Talos resources are found by type and links to them. Any kind opens, with a generic page
where Lookout has no page of its own: its Ready condition or phase, the
fields of its spec (its own fields for a kind without one, such as a
PriorityClass), its conditions, labels, events and YAML. A field is a row,
as on the page of a Talos resource: what is nested folds and says how much
it holds, and one named as a credential (`password`, `apiToken`) is hidden
until Show. Under what folds, and in a text it holds, the word `<hidden>` stands for
such a value, as it does in the YAML of a kind without a page. In a sentence, a condition or an event of any object, the login of an
address reads `<hidden>`: `https://<hidden>@git.example.com/web`. It does in the
YAML too until Show, and a value that holds one (of a ConfigMap, a label, an
annotation) is hidden until Show. So is, in the YAML of an object of any kind, the
value of an item whose name says a credential: a variable of a container, a parameter of
a chart, a header of a route or a probe. The values of a chart typed in an object, as fields or
as a text (`values`, `valuesObject`, `valuesContent`, `set`), are read whole but for the fields
named as a credential, whose value alone is hidden: so are the items of a list named so
(`passwords`), each field right under `passwords`, `tokens` or `apiKeys` but the name of a
Secret, or its `value`, all that is under `stringData` or the `data` of a Secret, and a private key
under any name. A file that is one of the values (YAML, JSON, lines of `NAME=value`) is read the
same way, and so are comments. A line may set several: the arguments of a command, a connection
string, the query of an address. Each value named as a credential is hidden alone. What names where
it is, `${DB_PASSWORD}` or `{{ .Values.password }}`, stays. The command of a container, its arguments,
those of its probes and hooks, and the values of its variables follow one rule on the page and in the
YAML: `--password=x`, `--password x` on a line or as two items of the list, `-e API_TOKEN=x`, a field of a
JSON text, the password of an SQL statement and an `Authorization` header read `<hidden>`, and
`$DB_PASSWORD` or `$(cat /run/password)` stays. A message that repeats such a command, that of a probe or
a hook in an event or a status, reads the same.
The variables a Flux Kustomization puts in its manifests (`substitute`) and the options an operator adds
to a command (`extraArgs`) are hidden by their names too. The rest of its status is in the YAML. When its status tells an
earlier generation than its spec (`observedGeneration`) five minutes after the
last change, its operator is down or stuck: the page asks for a look and says
that the state is from before the change. Nothing is said of an object that is
suspended or paused, nor when its status was written since the change or a
condition is of that generation: some controllers (Flux) write the generation
of the status only when they succeed. Recent and pinned objects per cluster. Pins also show on
Now, under the tiles, with the kind in short and a state each: red or
amber as the worst item Now lists about the object (for a namespace, about
anything in it), a gray dot when there is none, no mark for a kind Now does
not watch, such as a Secret. One the cluster no longer has says "Gone",
whatever its kind: each is asked for by its name, every 2 min while Now
shows, and a read that is refused or fails says nothing. They take two lines at most; a last chip
counts the others, with the worst of their states, and opens Browse.

## Objects

A page per kind, with its numbers as tiles and its own list
(what the headline says is not a tile too: how many pods of a workload
are ready, a claim's "Bound"; during a surge the headline says no more
ready than wanted, "4 of 4 ready", and the rollout block tells the new
pods from the old):
workloads (the revision, when it came and the program that made it, "14 ·
11 min ago · by kubectl-edit", as the API server noted who wrote the pod
template: left out once a program that owns some of it wrote the object again; for a day, and while its rollout
does not end, what it changed of the one before, "image 1.4 → 1.5 · env
LOG_LEVEL", names and never a value; containers with images and
resources, and their rollout, see [A rollout, live](#a-rollout-live);
the strategy, with how long a pod must stay ready to count, is under Details, and comes first with how many pods are
updated while a partition or OnDelete holds some back; the nodes its pods
ask for, by a node selector or a required affinity, "Only on
disktype=ssd", are there too, as on a ReplicaSet, a Job and a CronJob, and
so are the rules its pods keep to among themselves and by others, "Placement
One per node (app=web)", from their required affinity and the spread they
insist on, never what they only prefer; what they share with their machine
(its network, processes or IPC), whom they ask for names when it is not the
DNS of the cluster alone, "the machine's, not the cluster's"
with `hostNetwork` unless `dnsPolicy` is `ClusterFirstWithHostNet`, and what
they add to their hosts file, as on a pod (`PodNetwork`), which also has its
address, one of each IP version, unless it is that of its machine; and how long they
have to stop when it is not the usual 30 s; on how many
machines and zones its copies run, from two of them on, is under Details
too, and moves up when a single machine or zone holds them all, "Runs on
only n1", as its loss stops the workload), ReplicaSets (the
Deployment revision they hold, containers; no strategy, they roll nothing
out), Pods
(containers ready in the headline, its sidecars counted with them as
Kubernetes counts them, "2 of 2 containers ready", and plain init
containers left out; under it what is wrong: the reason a
container fails, or for a pod that does not start or is not ready why no
node takes it ("0 of 6 nodes fit: 3 lack cpu, 3 are cordoned",
`kube/Scheduling.kt`, and when some are not among those it asks for, which
those are, "It asks for disktype=ssd"; when some run a pod it keeps from,
lack the one it stays by or would break its spread, that rule, "One per node
(app=web)"; the scheduler's message is whole in its conditions), or past 2 min that the scheduler it asks for wrote nothing
on it ("Its scheduler, volcano, has written nothing on it yet": it is
down, none has that name, or a volume is being made), or the readiness
gate that keeps it out of its Services ("Readiness gate
target-health.example.com/web: Health checks failed"), and the node Kubernetes plans to run it on (one
that waits for room lists the machines the closest to have it, those short
of the same on one row, with what it asks and what is left there, "cpu:
asks 2, 1.5 left", or what they
have in all when none is large enough, or that none has the device it asks
for, and whether a device plugin offers it; `kube/PodRooms.kt`, for a pod open
to 10 machines at most, as the pods of each are read; one that waits for a
port of its machine says which, "Takes port 80 of its machine", and lists the
pods that hold it, by workload and machine, its own pod of another version (which
`maxSurge: 0` stops first) or another copy of it told as such; `kube/HostPorts.kt`; the
page of its workload has the same lists, for the first of its pods that waits, and what a
node autoscaler said of that pod), the
scheduling gates that hold it before that ("Held before
scheduling by example.com/queue", under way however long, as a queue may
take its time) or its last warning event, "FailedMount: ..."; a pod
being deleted says in its headline for how long, counted from the
request as on Now, and, once its grace period is over, which finalizers
hold it, with the amber glyph once Now lists it as stuck, and no line
under it; one a ReplicaSet replaced (its node shut down or evicted it, its
phase is Failed) says why it ended and is no trouble of its workload, of
Now or of a machine: its row comes last on the workload's page, in gray,
"Stopped by a node shutdown · Fri 21:00", with no glyph (from the third
pod evicted in a day, the page of the workload and Now say so in amber,
the page with why the last one was, from the kubelet's sentence: "The
machine was short of disk space · app used 12Gi and asks for none",
and that machine among its links, `kube/Evictions.kt`); one that no object owns and that its node evicted, or
stopped as it shut down, is failing instead, on Now too ("Evicted, nothing
brings it back", then what the node was short of; "Stopped by a node
shutdown, nothing brings it back"), and its page tells how to make it again
(the line of the pod table reads "Completed" when its containers ended with
0: the phase of such pods is asked for, and those that failed are read
whole); an init
container or a sidecar that fails is the pod's problem as a regular
container is, here and on every list of pods; an init container that runs for
over 10 min without ending is named on the page of the pod and of its workload,
with for how long, as nothing after it starts (`PodTrouble.atInit`); its containers, init containers and sidecars
first, one row each with its state, its restarts once it ran, and how and when its last
run ended ("cut off" when its machine or its container runtime went down with it, which the
runtime tells as `Unknown`, exit code 255; a container that ended in error because its pod was asked to go reads
Stopped, in gray: the deletion stopped it, whatever its exit code; one of
a pod that never restarts its containers counts only when it ended within
a minute of the deletion; a device of it that is unhealthy, a GPU say, has a line with the
device, its driver and what the driver tells, from Kubernetes 1.36 on, and nothing is said of one that is Unknown),
a tap unfolding the full image, its ports, its user (with "own user namespace" when its
users are nobody on the machine), its privileges, its
mounts and its probes, Logs on any
container that ran (the run that ended when it waits to start again),
init containers included, and Open a
shell on a running container or sidecar, never on a plain init container;
the phase under Details only while no container has a state),
Services (how many endpoints are ready, or its type and why they were not
read, or the name an ExternalName one points to, with a chip to the Service of
the cluster that name stands for, or that there is none, or that it is an
address, for which the cluster's DNS answers nothing; the pods it picks, or why
they were not read, its EndpointSlices one row each, an endpoint not ready that is none of
these pods; ports, with "no container declares it" on one whose number is
none of those its pods declare, where each of their containers declares some; the workloads of
its pods as chips, two when they share its requests; traffic kept to the
pods of one machine, `externalTrafficPolicy` or `internalTrafficPolicy` Local, or
sent to those of the same zone or machine first, `trafficDistribution`; that its
pods get traffic before they are ready, `publishNotReadyAddresses`, as all its
endpoints then count as ready; the only addresses that may reach a
LoadBalancer, `loadBalancerSourceRanges`.
With no ready endpoint it says why: "No pod has app=web" with the workload that
is to make such pods (`ServiceMakers`: it is scaled to 0, or it writes a label
otherwise; none is named when several are as close, when all it has right is a
label the whole release shares, or when a kind of workload could not be read), or a named port that no pod
has, whose slices Kubernetes writes as ready and without the port; a load balancer that still has no
address after 10 minutes says so, with why when its conditions or the
last warning about it tell; under "Routed by" the Ingresses of its namespace and
the routes of the Gateway API that send it traffic, from other namespaces too
where a ReferenceGrant lets them in, each with the addresses it takes for it, a
weight of 0, or why its gateway does not serve it: each integration lists its
own there, `IntegrationModule.routes`; under them the kinds that could not be
read),
EndpointSlices (discovery.k8s.io/v1: its Service, address type and ports,
each endpoint with its pod, node, zone and hints, and its state in words
when it is not ready: "not ready", "terminating", "terminating, still
serving"; a legacy Endpoints object opens on the plain page with a chip
to its Service, whose slices hold the same addresses), PVCs (chips to
their StorageClass and to their volume; without a volume, why: its
StorageClass is not found, or it names none and the cluster has no default
one, else the last warning event about the claim, "ProvisioningFailed: ...",
else that it waits for its first pod or for that pod to get a node, for a
class that binds then; "Change class" on one that no volume will come to
deletes it, never bound so without data, then opens the form to make it
again (not on the claims of a StatefulSet or an operator, which come back
with the class set there: the page names it); who mounts them, and how
full the volume is: a bar of what is used of its filesystem, amber from
85 %, with the bytes, the inodes where the filesystem counts them, the
bar red with "Nearly full" from 95 % of the bytes or the inodes, and the node and the pod it was measured through,
with "Give it more room" under the bar of one that fills, which opens the
form of its size, or the object to change when an operator made the claim
(a database), or says why its class lets none grow; a claim that asks for
more than its volume has says "Growing from 20Gi to 40Gi", why it does not
get there, and that it waits for a pod, offers "Ask for another size"
under its bar, is read every 10 s meanwhile, and its fill anew once it has
grown, its VolumeAttributesClass as a chip and, while another is asked, how
that goes ("changing to gold", "gold refused by its driver"),
from the kubelets' `stats/summary`, the read Now makes, every 5 min while
shown and again on a pull. A volume on the node's own disk says the fill
is the disk's. Without access to `nodes/proxy`, or from a kubelet that did
not answer, the fill is the last one in the metrics store, which the line
under the bar names; with neither, one gray line says so, as it does of a
volume type without stats. A metrics store, when there is one, keeps the
fill over time on the Metrics tab; the backups that cover it, below),
ConfigMaps (keys and values, each
copyable; a value longer than 3 lines folds to its size and lines until
tapped; a compressed value says how it is packed, a gzip one (as the
Prometheus operator writes its configuration) unpacks to the text it
holds, and a very long one shows its start), Secrets (keys and sizes; a value shows on Show and copies
as sensitive content, a selection of it included; while one shows, here,
in a YAML, in a field or among a chart's values, the system takes no
screenshot and Recents shows no picture; one that keeps a kubeconfig has
**Add to Lookout** under its key, which opens the import without showing the
value; one with a `tls.crt` says the names
that certificate holds for and when it ends, amber in its last 14 days (7 for one that cert-manager renews, whose
Certificate says when it is late), or
the last quarter of a shorter life, and red once over), Ingresses (each
route to its Service, the default backend last; a line per TLS host, which
opens its Secret and says when its certificate ends, or in red that it is
over, missing or made for other names: of the Secrets read for it, only the
names and the end of `tls.crt` are kept; a chip to its class, or "No class
nginx in this cluster" while it has no address, or a Class row that says then
that it names none, which some controllers leave alone; and an Address row that
says when no controller gave it one) and
HTTPRoutes (each route to its Service), CronJobs (when it runs next, in
red while its last run failed, with the line of the log that says why while
its pod is there, its schedule, in words before it when it has a common shape
("Every day at 03:00 UTC · 0 3 * * *"), its last runs, jobs, each by how it ended,
when it began and how long it took; once no pod of the run that failed is
left, its Job says why, "Stopped at its time limit, 10 min")
and Jobs (headed by how they ended or what they do, "Running ·
2 of 5 done", "Waiting to try again", never by pods ready; its time limit,
and when the cluster removes it on its own; the indexes that failed; what it
does when a pod fails, "Fails at once: exit code 42 of app", the controller
that runs it when Kubernetes leaves it to another, `managedBy`, and what is
enough for it to succeed, "2 of indexes 1-4", by its `podFailurePolicy` and
`successPolicy`),
HorizontalPodAutoscalers (min and max replicas as tiles,
each metric of any type, resource, pods, object or external, its current
value against its target, whether it is held at an end of its range, the
last scale, "Back and forth: 18 times in 55 min, 3 to 9 pods" when its
events tell of six scales or more, four an hour at least, that set each count
more than twice (a load that rises then falls does not), and how its behavior lets the count move, "at once" for a scale
down set to wait for nothing; the headline says what
matters, that it cannot scale (a tile then says how many there are), that its
metrics are not read, "Scaling 4 → 6", its count, or "At its maximum", with
the amber glyph there and on the metrics that ask for more when the
controller does, its workload as a link; why it sets nothing is said in
plain words, "Container app has no CPU request, which the target is a
percentage of", the sentence of the controller under its details, with a
link to what else it takes: the other autoscalers of the same pods, or the
API that does not answer, `kube/AutoscalerWords.kt`),
PodDisruptionBudgets (disruptions allowed, healthy pods of how many it
keeps and pods covered as tiles, its min available or max unavailable,
its selector, and the pods it covers, the failing first; when it lets
none go the headline says a drain waits, amber, and a row says why: too
few pods healthy, or a budget that keeps every pod it covers, and whether
more replicas would let one go or only a looser budget) and
Namespaces (Active, or Terminating with the amber glyph, for how long and
what holds it (`kube/NamespaceHold.kt`): the finalizers, the API that does not
answer, whose APIService is among its links, or its conditions in their own words,
and what it holds is then what its controller says is left, a kind Lookout does not
know by its resource, "widgets.example.com"; pods ready of how many
and failing as tiles, the failing pods, the level of Pod Security its labels
enforce, "baseline · warns of restricted", the limits of its LimitRanges,
its ResourceQuotas, each resource a gray bar of what is used of the cap,
in the unit of the cap ("13.5Gi used of 14Gi", `ContainerResources.inUnitOf`),
amber from 85 %, red with "Nearly full" from 95 %, a tap unfolding the five
workloads whose pods take the most of it, each opening its page
(`QuotaShares`: counted from the pod specs as the API server counts them,
pods that ended left out; a cap on storage, of one class or of all, names
the five claims that ask for the most, each with how many pods use it, and a
cap on how many claims there are, those that no pod uses; none for the
counts of other objects, nor for a quota with scopes, which counts some of
the pods alone), and what it holds by
kind in the grid of Browse, with how many of a kind have a problem in
red, counted from Search's index, each kind opening Search on
`ns:<name> kind:<kind>`, See all on `ns:<name>`; while the index lacks a
kind, not read yet, failed or refused, a "Not counted" row names it and
the count of objects ends with "+"). The page of a claim, of a namespace and
of an object that is gone lists the backups that cover it, the newest first,
each opening its page (`integrations/Covers.kt`): the Velero Backups that
ended with their files written and have not expired, whose namespaces,
kinds and labels take the object (`VeleroScope`), and the Kopiur Snapshots
that took the claim. It says "cover" because the contents of a backup
alone prove that it holds the object. A row says what the backup may lack:
partly failed, part of the namespace, no volume snapshot for a claim, taken
before the object was created. They are what the integrations hold from
their last read: the page asks for nothing, and lists none before that
read. A Pod and the other kinds made again by their owner list none. The page of
an object the cluster does not have, as reached from a pod that waits for it, says
that it was deleted, replaced or never made; that of a Secret links what is to
make it, as the integrations hold it: the Certificate with its `secretName`,
the ExternalSecret whose target it is, the SealedSecret of its name, or the CloudNativePG Cluster that writes it (`<cluster>-app`), unless its spec
names another in its place. A
workload names its
autoscalers and the disruption budgets that cover its pods under
"Autoscalers and budgets", one row each opening their page, in the words
of that page: the autoscaler's headline with the amber glyph when it
cannot scale or its metrics are not read, then why, "At max 2 of 2, CPU 92 % of 70 %"
when it asks for more than its maximum, else what it sets and its range
("sets 2 replicas, 1 to 2");
a budget's headline, amber when it lets no pod go, or, in amber, that no
eviction passes when several cover the pods. A StatefulSet lists the
claims its templates made under Volumes, one row each with its size (or from
what to what it grows) and how full it is, amber from 85 % and red from 95 %;
a claim left by a scale down says that no replica uses it, and a template of
another size than its claims says what a new replica starts with. A
DaemonSet lists the machines it leaves out, which its count does not tell
("5 of 5 ready" of a cluster of 6), each with the label it lacks or the taint
nothing tolerates; one that is only down or cordoned is not among them.
A published host opens in the browser from a control on its row: each host
and path of an Ingress (https when a TLS section of the Ingress covers the
host, else http; a path written as a pattern is left out), each hostname
of an HTTPRoute (on the scheme and port of the Gateway listener it
attaches to, an HTTPS one first; https when the Gateway cannot be read or
no listener serves the name), and each address of a LoadBalancer Service
on its first port when that port is TCP and may be a page: by its name, its
`appProtocol` or its number, https for 443 and 8443, nothing for a database
or a queue (`ForwardPorts.opened`). A
Service of type NodePort, or a LoadBalancer one still without an address,
gives a machine and the port it opens there ("Through a machine
192.168.0.11:30080", `kube/NodePorts.kt`): a ready machine, one that runs
its pods first, and none other when its traffic stays on the machine it
comes to. A wildcard host (`*.example.com`) and an Ingress rule without a
host have no such control. The host stays text to select and copy.
A Node has no object page: it opens on the page of its machine (see
"Machine page").
`ClusterPages` holds the kinds that set what a cluster allows: a
CustomResourceDefinition (its kind, its short names, where its objects
live and, when it once stored them in another version, the versions they may
still be kept in, as a definition that drops one is refused), a
ResourceQuota (the bars of its namespace's page, with their workloads from
one read of the namespace's pods, and of its claims when it caps them, and what it applies to when it has scopes), a LimitRange (its defaults and bounds, one line per kind), a
StorageClass (provisioner, reclaim policy and volume binding with what each
does, whether its volumes can grow, whether it is the default class, a field left out as the
API server takes it), an IngressClass (its controller, its parameters, whether
it is the default class), a PriorityClass (its number, whether its pods evict
those of a lower one, whether it is the default class), a PersistentVolume (its capacity, its claim and its
class, what becomes of its files when the claim is deleted, where it is: the
driver and its handle, the server and path, or the path on a node, and the
nodes that can mount it when not all can; a released one says that its claim
is deleted and, when its files are kept, what lets a new claim take it), a Role or ClusterRole (one row per rule: its resources
or paths, its verbs, its API groups unless it is of the core one alone, the
only names it holds for; the rules that hold a `*` first, as a long list is
cut after a few; the labels of the roles an aggregated one is made of, any
when its selector is empty; then who has it and in which namespaces, those
of every namespace first) and their bindings (a chip to the role, then who
it is given to, a ServiceAccount opening its page). A ServiceAccount lists
its roles and where it has them, its own before those every account is given
(what anyone signed in may do is left out), in red one the cluster does not
have, then what they allow, rule by rule, for its first ten roles, the pods
that run as it, its image pull secrets as chips, and says when its pods get
no token. Both read
the bindings of the cluster with the page; credentials that may not list
those of every namespace get those of the account's, and the page says some
are missing.

When the kubelet or the scheduler says that a pod waits for a Secret, a
ConfigMap or a claim the cluster does not have, its chip comes first on the
page of the pod and says so ("missing secret"), unless it was made since.

A claim no pod mounts, and a ConfigMap or a Secret no pod reads, list
the workloads whose template names it under "Named by" (`NamedBy`): a Deployment
scaled to 0, a CronJob between two runs or suspended, a StatefulSet for the
claims it made. One that runs says how many pods it has without it ("2 replicas,
none uses it"). "No Deployment, StatefulSet, DaemonSet or CronJob names it. A
custom resource may." is said once those four kinds could be read, and not of a
claim that has an owner (the volume of a database that is hibernated).

A ConfigMap or a Secret lists the workloads that read it ("Read by"), each
with how: environment, single file (a `subPath` mount), volume or image pull.
The kubelet writes a change in the volumes of a pod that runs and nowhere
else, so a workload with containers that read it as they started, before its
last change, comes first in amber with how many of its pods did; it opens on
the page that restarts it, and "Restart readers" restarts them all, or the
ones picked. From the other side, the pages of a pod and of a
workload put the chip of such a ConfigMap or Secret first and say so ("changed
since start", `ConfigChanges`: their metadata only, each read once a minute at
most, eight at most). The last change is the time its managed fields
give, so one that wrote only a label with the same tool counts too. Pods that
ended are left out, and a Secret of another type than `Opaque` that no pod
reads (a certificate of an Ingress, a release of Helm) has no such list: a
certificate or a login lists what names it when a workload does. A Secret lists
under "Used by" what else needs it (`ServedWith`): the Ingresses of its
namespace that serve with its certificate, with their hosts, and what each
integration has, `IntegrationModule.needing`: the Gateways of any namespace,
the IngressRoutes, middlewares, TLSOptions, TLSStores and ServersTransports
of Traefik. A kind that could not be read is named under the list ("Not read:
Ingress"), also when nothing else is in it. When
the pods cannot be read, the section says why, as on the pages of a claim, a
ServiceAccount, a namespace, a VPA and a monitoring operator's object.

A VolumeSnapshot and its VolumeSnapshotContent (`VolumeSnapshots`) have no
condition nor phase: they are Ready or Not ready by `readyToUse`, with the
last error of the driver, on their page and in the list of their kind. The
page of a snapshot adds its size, when it was taken, and chips to its
claim, its content and its class, and once it is ready it offers a new
claim filled from it, read from the claim it was taken from; the page of a content adds its driver,
its handle and what becomes of the data when the VolumeSnapshot is deleted,
which the sheet of a delete says too.
A CertificateSigningRequest (`SigningRequests`) says where it stands, from
waiting for an approval to issued, denied or failed, who asks, and what the
request itself holds: its common name, its groups, its names and addresses;
then its signer, its usages and its duration, with a chip to the node when a
kubelet asks. One nobody approved nor denied for 10 minutes is amber, in the
words of Now, and lists the other requests of the same user that wait.

An APIService (`ApiServices`) says whether it answers, with a chip to the Service
behind it and the other APIs of that Service. One that does not answer has the
words of the API server, is amber then red after 5 minutes, and says that no
namespace can be deleted until it does. An API of the server itself says so.

A VolumeAttachment (`VolumeAttachments`) is Attached, Attaching, Not attached
or Not detached, the last two with the error of the driver, on its page and
in the list of its kind, also while it is being deleted; chips lead to its
volume and its node.

A pod asked to go says for how long, and how long it is given when that is
more than the usual 30 seconds; past that time, what the kubelet could not do
to stop it (its last `FailedKillPod` event). A pod past that time, or one that
stopped being ready, also says that its machine has not answered, or has not
been ready, and for how long (`PodMachine`): its node is read only then. The
way out goes with a machine that does not answer: the pod goes once it does,
and a force delete is only for one that is off.

A pod that waits for a volume that does not attach (`FailedAttachVolume`,
whose event names neither) says which machine holds it and for how long that
one has not been ready, with chips to the machine and to the pods there that
still mount it (`VolumeHolds`); the event itself is under Technical details.
For a machine that is not ready it adds the way out: Kubernetes detaches the
volume 6 min after the pod there is deleted, and a force delete is only for a
machine that is off, as two writers destroy a volume. The VolumeAttachments,
the volume, that node and the pods of the claim's namespace are read only in
that case. A volume several machines may mount at once, or one attached where
the pod runs, says nothing: it waits for something else. The page of a
PersistentVolume of a storage driver says the same of each machine it is
attached to.

A CSINode (`CsiNodes`) lists the storage drivers of its node, each with how
many volumes it holds there of how many it can attach, from one list of the
VolumeAttachments; one at its limit needs a look, as a pod with a volume more
does not start there. Without the right to list them, only the limit shows.

A Lease (`Leases`) says who holds it, since when, how long ago it was renewed
and how often it changed hands, with a chip to the pod that holds it when one
of its namespace goes by that name (one or two reads of a pod). It needs a look
once it was not renewed for its own duration and a minute more, by the clock of the
API server (`ClusterClock.now`), as that of the device may differ. The late lease of the scheduler or of the controllers says
what it means for the cluster, as Now does, in red. The list of leases names the holder of each. On the page
of a workload with several pods, the row of the one that holds a lease of the
namespace ends with "leader" (`Leases.leader`, one list of leases): its log is
the one to read. Nothing is said when several hold one, as they share the work.

A custom kind named as a built-in one (a Service of
`serving.knative.dev`, a StatefulSet of `apps.kruise.io`) has the page
and the actions of a custom kind: Restart, Scale, the pods and the
endpoints belong to the built-in kind of the built-in API group.
The page of an object of a custom kind has a Resources tab when it owns
objects in its namespace through ownerReferences, at any depth: what its
operator made for it (a CloudNativePG Cluster's pods, claims, Services
and Secrets), one row each, a pod with the state its own page gives and
what it is at (red when it fails, a ring while it starts, terminates or
is not ready, amber once Now lists it), a claim 85 % full or more with
its fill (the kubelets' read Now shares), and a row on the Overview
when some need a look. Each of them names its owner
in a chip. The pods come from the pod list Now shows, read as often, one
that is not ready also read whole, once, for since when. The names and
owners of the Services, claims, Secrets, ConfigMaps, ServiceAccounts,
Deployments, StatefulSets, ReplicaSets, Jobs and disruption budgets of
the namespace are read once for the pages of the namespace, every 5
minutes while one shows; a kind the credentials may not list there is
left out. A pull reads again all that a Resources tab lists, that of a
Kustomization or a composite too. A kind of Kubernetes' own has no such
tab: a workload's page lists its pods, ReplicaSets or runs itself.
Kinds of integrations that have no screen get one too, told apart by API
group: cert-manager Certificates (time to expiry and renewal, names,
issuer and secret; while one is issued or fails, its last request and the
challenge of each name), Issuers, CertificateRequests and ACME Challenges
(whether it passed, why not, where the authority looks for the proof); the
TLS Secret cert-manager fills and the Ingress that asks for it link to the
Certificate; SealedSecrets of Sealed Secrets (whether their Secret was made from
their last change, else why, with the keys that do not open and when it is tried
again, where the seal opens, and the keys of the Secret, never a value), which a
Secret they fill without owning it links to; ExternalSecrets of External Secrets (whether their Secret is made
and up to date, when it was refreshed and will be again, and each value with its
key in the store, the one that fails marked, with the cause its last event
gives), its PushSecrets (when they pushed and will again, each place of the store
they wrote with the key it is from, what they could not write, and whether they
erase it when they go), SecretStores and ClusterSecretStores (what is behind them, how they sign
in, the namespaces served, the ExternalSecrets that read from them, the
PushSecrets that write to them, and why
their last check gave no answer; a URL without its login and its query, where a
credential may be), ClusterExternalSecrets and ClusterPushSecrets (what they
make, the namespaces they pick, and each namespace with the object made there
or why it was not); a
Secret filled by an ExternalSecret that does not own it links to it, and lists
the PushSecrets that copy it and the TriggerAuthentications of KEDA that read it under "Used by";
Traefik's routes, IngressRoute, IngressRouteTCP and IngressRouteUDP (each rule
to its Services with how they fare, the address a browser opens, the
middlewares it goes through, its certificates), its Middlewares (type,
settings, Secrets), TraefikServices (what part goes where) and TLSOptions, each
with what uses it. None has a status: a route Traefik leaves out for a
middleware, a Service, a port, a TraefikService or a TLSOption that is missing
is told from the objects themselves. A name of another provider (`auth@file`)
is shown and never judged, and a Service or a middleware in another namespace
says which option of Traefik it needs;
the pools of load balancer addresses, CiliumLoadBalancerIPPool and MetalLB's
IPAddressPool (how many addresses are given and left, its ranges, which
Services may have one, and those that do; a Cilium pool that overlaps another
says which, as it gives no address), and on a LoadBalancer Service the pool its
address is from and the machine that announces it on the network, by the lease
of Cilium's L2 announcements or MetalLB's ServiceL2Status; that none does is told
at the head of the page, in red, when Now tells it;
Longhorn's Volumes (how the data is, how many copies are up to date, where each
is, how far one that is rebuilt is, why a restore is tried again, the last backup, the recurring jobs that take it, the claim and the machine it
is used on), RecurringJobs (what they do, when, what they keep, and the volumes they take,
those never backed up or backed up the longest ago first; their runs are on the page of their CronJob), Nodes (what each disk has left, how many copies it holds, why it
takes none or cannot be used), BackupTargets (whether the store answers) and Backups
(whether it is complete, or the error); a PersistentVolumeClaim or a PersistentVolume
of its driver says how the volume under it is, or that it could not be read;
Kueue's ClusterQueues (what is reserved of each quota, borrowed included, who
may use it, the LocalQueues that feed it), LocalQueues (what waits or runs in
it, those that wait first with why) and Workloads (where it is in the queue, why,
what its pods ask for, how often it was put back); a Job that asks for a queue
says there whether it waits, and why, or how long it waited, and that it can
never be let in when it asks for more than the queue has in all;
CloudNativePG Clusters
(primary, instances with the fenced ones and those that diverged, with the
command that rebuilds them while the primary runs, WAL archiving, what plans their
backups, the last one that succeeded and those kept, and how far each healthy
replica is behind, amber from 16 MiB or 10 s, or when it does not stream; this
is asked of the primary's status port through the API server, so it needs
`pods/proxy` and is left out without it), Backups, ScheduledBackups (when
they run, next and last, how, and the Backups each made), and what is declared
inside a database (Database, Publication, Subscription, DatabaseRole: applied
or not as it is written now, the operator's reason, the extensions, schemas
and foreign servers it refused, why the password or the client certificate of
a role is not made, then its fields); Gateways
(listeners with their state, the certificate of each host as an Ingress
tells it, "ends in 40 d", "ended 2 d ago" or "made for old.example.com",
with its names where the listener takes any host, and the routes of every
kind that attach, each with what the Gateway said of it), GatewayClasses; HTTPRoutes,
GRPCRoutes, TLSRoutes, TCPRoutes and UDPRoutes (hostnames, what each
gateway said, accepted and backends resolved in plain words, in the headline
alone when there is one gateway, the reason
of a refusal once, in the card under the headline, each rule to
its backends with their weights, a gRPC rule by service and method, a rule
with no backend by where it redirects or what it answers; a parent that
never answered is named, "publlic has not answered", and one that cannot
be read has a row with why; a
backend in another namespace that no ReferenceGrant there allows is
amber on its row, "Refused: no ReferenceGrant in media allows GRPCRoutes
of home", with RefNotPermitted when the gateway said it); ReferenceGrants
(what each lets in, "HTTPRoutes of apps may point at Services here", and
the routes and Gateways that point into its namespace through it). Where
Envoy Gateway runs, the page of a route or of a Gateway ends with the policies
that apply to it, by name or by label: what each asks for ("SecurityPolicy ·
API key", "BackendTrafficPolicy · no request timeout"), for a route those of
its Gateways too ("from Gateway main"), "Not applied: this route has its own"
when the route's replaces it for all its rules (one with a `mergeType` adds to
it instead), "Not applied on https, replaced there" when a listener has its
own, and why a refused one is, in red, by the Gateways of that route alone.
Policies that may not be read are named, as what they ask for is not known.
The page of a policy says whether each Gateway took it, the listeners and the
routes that have their own in its place, and its fields. Each line of an Ingress or a route says what the page of its Service says
("0 of 2 endpoints ready", "Service not found", "the Service has no port
8080"), green or red, amber when only some ports of the Service answer, and
the worst one leads the page ("api: 0 of 2 endpoints ready"), red when no
Service behind it answers and amber when others do. A rule of an HTTPRoute
is titled by all it matches (method, path, headers, query, "(exact)" or
"(regex)" for a path that does not stand for all under it, "…" for the value
of a header or parameter that may be a shared secret, by its name), and says what the
gateway does with its requests: "sent as /v2…", "copied to shadow:80", "let in
by authelia:9091", "10s at most", "3 retries on 502, 503", the filter of the implementation it names
(`RouteRules`). One whose host, path, method, headers and query an older route of the same
listeners matches too says which one gets its requests ("Its requests go to
shop/web, an older route that matches the same"): the Gateway API has the
oldest answer (`RouteOrder`). With no rule left, the page leads with "Gets no
request". What a gateway refuses comes first, and a backend of weight 0 is no
trouble (`Backends`: each Service read once with its slices, left out when it
cannot be read). The Gateway API pages know the versions of its experimental channel v1.7.0:
v1 and v1beta1 for Gateway, GatewayClass and HTTPRoute, v1 for GRPCRoute,
v1, v1alpha3 and v1alpha2 for TLSRoute, v1 and v1alpha2 for TCPRoute and
UDPRoute, v1 and v1beta1 for ReferenceGrant. Such a page reads its object
in a version it knows even when a newer one is served, and a kind served
only in a version it does not know opens on the plain page, with one gray
line that says so; VMSingle, VMCluster, VMAgent, VMAlert, and the
groups of a VMRule or PrometheusRule; Flux Kustomizations and HelmReleases
(Ready, revision, source; a Kustomization's inventory on a Resources tab,
one row per object it applied with the problem Lookout's search index
sees on it, or "Missing", and a row on the Overview when some need a
look; the applied revision whole when the changes below do not have it; one
that failed lists the objects its message names, each opening its page, and a revision opens its commit in the
browser where the forge is one Lookout knows; with Flux 2.7 or later, "Last
changes" lists the last sets of manifests it applied, up to 5, each with
its revision, when it came and how it ended when not well, and opens what
differs from the one before on that forge), and what they are made from
(GitRepository, OCIRepository, Bucket, HelmRepository, HelmChart: the
address without a password in it, the branch, tag or range followed, the
revision held and since when, and the Kustomizations and HelmReleases of
any namespace made from it, those that fail first), and what brings a new
image to Git (`integrations/FluxImages.kt`): an ImageRepository with its tags
and its last scan, an ImagePolicy with the image it picked, the one before
and its rule, an ImageUpdateAutomation with its last push and the images it
updates; the kinds of Velero: a Backup (its phase in
words, items backed up of the total, errors and warnings, how long it
took, when it expires, the namespaces, resources and labels it takes, its
storage and snapshot locations, snapshots, plugin operations and hooks,
the schedule that made it, why Velero refused or failed it, and its
volumes: the PodVolumeBackups and DataUploads of the backup, failed first,
each with its progress), a Restore (from which backup, progress, the
namespaces it put things in as links once it ended, that what exists is
kept when it has warnings; one asked from a Backup is followed there,
"Restoring, 40 of 120", then how it ended; the namespace mapping, its PodVolumeRestores and DataDownloads), a Schedule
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
restored, why it failed, retries, log tail; one asked from a Snapshot is
followed there, "Restoring, 1Gi written", then how it ended; once it completed, what uses the
claim it wrote, or "No pod yet: Deployment photos still uses photos-data"
with a link to that workload), a Repository or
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
biggest gap said as "memory request below its target", and
folded under it the uncapped target, the allowed range and what it
controls; an HPA on the same workload and resource while the VPA applies
its targets to running pods is said to fight it, amber).
A VPA served only in a version the page was not written for (any but
`v1`) opens on the generic page with one gray line saying so;
VerticalPodAutoscalerCheckpoints stay on the generic page. The page of a
Deployment, StatefulSet, DaemonSet or ReplicaSet sized by a VPA has its
row under "Autoscalers and budgets", after the HPA's: that it is a
vertical autoscaler, its mode and its biggest gap, amber when an HPA fights it, opening the VPA.
A ScaledObject of KEDA says in a word how it scales (active, cooling down, no
trigger active, paused and at how many replicas, on its fallback, a trigger that
cannot be read), its minimum and maximum, what it goes down to with no work and
after how long, its fallback, the directions held by an annotation, and links its
workload, its HPA and its authentications. A row per trigger: what it looks at,
its target, whether it is active or how many reads failed in a row (which KEDA
counts only for an object with a fallback), the hours of a cron trigger in words;
its query folds under it. Of the fields of a trigger only those that name what it
looks at and its target are shown, as the others may hold a credential: the YAML
tab and the editor show one that may as `<hidden>` (a password, an address with a
user in it, any field Lookout does not know). In what KEDA says of a request that
failed, an address stops at its host, and the YAML tab hides a text of the status
that names one with a user or a query. A
ScaledJob has the same with the Jobs it started; a TriggerAuthentication and a
ClusterTriggerAuthentication say where each parameter is read, never its value,
and who uses them. A Deployment, StatefulSet or ReplicaSet scaled by a
ScaledObject has its row under "Autoscalers and budgets": how that one scales and what the
HPA it made sets there ("Active · sets 3 replicas, 1 to 12"), or why that HPA stops. That HPA has
no row of its own: the page of the ScaledObject links to it. The row stays while the ScaledObject
is paused and KEDA took its HPA away.
A Rollout of Argo Rollouts says where its update is (rolling out, paused and until
when, waiting to be promoted, aborted, failed) and, during an update, its step and
what the new version gets of the traffic. A row per version that runs: whether it
is the new, the stable or an old one, its revision, its ready pods and its images,
opening its ReplicaSet. Then its steps as the spec names them, the analyses its
status tells of, its containers and its pods, with links to its Services and to the
workload it takes its pods from. A restart it is asked for (`spec.restartAt`) has a
row until it is over or while it is planned, and the last one is in its details. It
can be promoted, aborted, retried, restarted, paused and resumed from its page
([writes.md](writes.md)). An AnalysisRun lists its metrics with how many measures
went well, the last value, the conditions and the query; an AnalysisTemplate and a
ClusterAnalysisTemplate the same without results. Arguments are told by name, and
the address and the headers of a web metric are not shown, as they may hold a
credential: an address in a message stops at its host, be it in the problem, in a
metric, in a condition or in an event. The YAML tab and the editor show as `<hidden>` what a metric sends that may be
one (a header that is not known to be harmless, an address with a user or a key in
it, a body or a plugin's setting that names one), the arguments named as one or
used for one, those a Rollout or an Experiment passes on by their name, and a text of
the status that names an address with a user or a query.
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
that pick it. A scrape, a rule, an alert route or a VMUser that an operator
refused says which server does without it, and the error. Prometheus, PrometheusAgent, Alertmanager and ThanosRuler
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
restricted"), or, for a policy Cilium refused (its condition Valid is False),
"Refused by Cilium: not applied as written" with why, there and wherever the
policy is listed; tiles count the pods it selects and its rules (and Calico's
order). Its pods are listed, each opening its page, with "See all" opening
Search when the selector is one namespace and plain labels; then its
incoming and outgoing rules, one line per peer, the ports as title and
under it with whom, and what the rule does when that is not to let it
through: "From pods app=web in namespace shop",
"Denied from 192.0.2.0/24, on any port", Cilium entities ("anywhere outside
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
when any policy selects it: what incoming and outgoing traffic become when
several do ("All denied", "Denied unless one of these policies allows it"; one
row when it is the same in both directions), then one line
per policy, opening its page. Of a pod on the network of its machine it says that
they are often not applied. **Can it reach…**, in the menu of a pod or of
an app that has pods, asks for another app (their pods come from the
shared list) and says what the policies make of the traffic between the
two, each way: one row per answer with the ports the other pod declares,
"Let in by db", "Not let out: no rule for it in default-deny" or "Denied
on its way in by no-web", opening the policy when it is only one
(`kube/PolicyPaths.kt`). An address outside the cluster can be typed or pasted
in its place, a name, an IP address or a link, with its port ("api.example.com",
"192.0.2.7:5432"; TCP 443 without one): one row for the way out, and for a name
let out by a Cilium rule (`toFQDNs`), whether a DNS rule has Cilium read its
address and lets the app ask for it. The address of a pod stands for its app; one
of a Service opens it, and a name that an Ingress or a route of the cluster serves
opens that one: the connection may never leave the cluster. An app that no rule lets ask the DNS of the
cluster says so in a row of its own. Kubernetes and Cilium policies add
up, a Cilium denial wins; a Calico policy, a policy Cilium refused (its agents
keep the version they took before), a rule by address or by
Service and a pod on the network of its machine cannot be told, and say
so. Nothing is sent, and one pod stands for each app. Nothing goes to Now: a policy that selects
no pod is no fault. Admission webhooks and policies (MutatingWebhookConfiguration and
ValidatingWebhookConfiguration at admissionregistration.k8s.io/v1,
ValidatingAdmissionPolicy and MutatingAdmissionPolicy with their
bindings, v1 down to their beta and alpha versions; the page of a policy
lists its expressions the API server found a fault in, `typeChecking`) are matched to every
object as the API server matches them: rules (operations, groups,
versions, resources and subresources, scope), the labels of the object's
namespace and of the object, a policy's binding, and the exemption of the
admission objects themselves. They show on an "Admission N" tab, the last
of an object's page and of a machine's (its Node), after YAML, only when
at least one check applies (when the credentials may list no admission
webhook nor policy, the cluster's Access section says that pages show
no Admission tab); while webhooks that apply for certain have
no ready endpoint a glyph stands before the label, red when one of them fails
closed and amber when they all fail open. Each check is a row: its kind,
for a policy the binding it applies through (one row per binding), the
writes it catches (`CREATE, UPDATE · scale: UPDATE`), what it does when
its Service is down, and "May apply" when matchConditions decide (CEL is
not evaluated) or the namespace could not be read; the row opens the
configuration or the policy. A webhook whose Service has no ready
endpoint is red when it fails closed (the writes it catches fail) and
amber when it fails open (they go through unchecked); so is one whose
`caBundle` holds only CA certificates that have expired, whatever its
endpoints. The page of a Deployment, StatefulSet, DaemonSet, ReplicaSet, Job or CronJob also
matches its pods (their template's labels, CREATE): a webhook that fails closed with
no ready endpoint and catches them for certain is listed under "On its
pods", red, since new pods are turned away and a rollout or a restart
stalls (the runs of a CronJob start no pod), even when no check applies
to the workload's own writes; it counts once in the tab's label and
gives it the glyph. When the card of a workload short of pods names the
webhook or the ValidatingAdmissionPolicy that turned them away ("admission
webhook … denied the request", "failed calling webhook …"), its page links
that configuration or policy, whether it answers or not; so does that of a
Deployment past its progress deadline, whose rollout block says it. A workload scaled to 0, a CronJob suspended, or a Job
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
unfolds the full image, the ports, its command, its environment
(`ContainerStart`: a variable a line, "LOG_LEVEL=info", or where it comes from,
"DB_HOST: cm/web · host", the objects read whole first; a value whose name says
password, token or key, and the user and password of an address, stay hidden,
here and in the command), what the spec sets of its user ("user 1000
· group 2000", the pod's when the container sets none), its privileges
("adds NET_ADMIN", "no capabilities", "privileged"), its mounts, each with
what it holds ("/data: pvc/data-db-0", eight at most and without the token
every pod has), and the probes: what is asked, how often,
how long it waits for an answer and after how many failures it acts, without
the headers of a request. Then its hooks, `postStart` and `preStop`, with a
`preStop` that only waits marked when it takes all the time the pod has to
stop, its stop signal, and a restart policy of its own with the exit codes it
makes an exception for (`ContainerHooks`). When the pods of a workload run several builds of
one image reference, as a tag was pushed again between two pulls, the row
says how many and lists the start of each digest with its pods; machines
with different processors are not compared. Over the containers, as on the page of
a pod, **Resources** says what the pods that run use now, together, of
what they ask for and may use: a line for CPU and for memory ("420m / 2",
"420m, asks 1" without a limit) with a bar that ends at the limit, amber
from 85 %, and a dashed mark where the request stands; ephemeral storage
and extended resources (`nvidia.com/gpu`) when set. A tap opens the same
in words with what one pod asks for, and the split by container and by
pod, the closest to its limit first. What one pod asks for is read from the
pods that run when they all ask for the same, else from the template. A
request or a limit that a LimitRange of the namespace set says so ("limit by
namespace default"), as the workload does not hold it: the API server notes it
on the pod (`kube/NamespaceDefaults.kt`). The use comes from the metrics
store, else from metrics-server, which stands in when the store does not
answer; without either the lines say what is asked for ("100m–500m",
"128Mi, no limit"). **Waits** tells what slows a pod down when it uses little: the
share of the last 5 minutes in which some process of it stood still for its disk,
for memory or for CPU time ("disk 51 %"), of the pod of a workload that waits the
most. It comes from the kubelets' `stats/summary` Now reads, while it is under
5 min old, and has a line from 10 %; else the kubelet of a lone pod is asked once
the section is open, as its answer holds every pod of the machine. With no pod running, and for a CronJob, they say what
one pod asks for, counted as Kubernetes does: sidecars add to the app
containers, and the largest init container counts when it is more. A pod
that claims devices (Dynamic Resource Allocation, `resource.k8s.io` v1 or
v1beta2) has a line per claim: the device it got, or that it waits for
one; open, each device with its model and memory as its driver tells them
and the other pods that share it, a tap opening the claim. A workload has
those of its pods. The page of a ResourceClaim says whether it is
allocated, what it asks for, the devices it got, their node and the pods
that use it; that of a ResourceSlice, the devices it offers. A workload that a
ResourceQuota keeps short of pods ("exceeded quota: small, …" in its card)
links that quota and shows under "Quotas" the caps that refuse, as on the
page of the quota: the bar, and a tap for the workloads that take the most
(`QuotaRefusal`: two reads, made only then). Then its pods under
their own title, the failing ones first, then those not ready. A list of
more than 5 rows (pods, the endpoints of a Service not ready, the entries of a kind)
shows 5, worst first, and "See all" on its title: the pods of a workload
or a Job open in Search (`kind:pod of:deploy/web ns:media`), the pods that
mount a claim (`uses:pvc/data`), those a Service picks
(`kind:pod ns:media app=web`) and the Jobs of a CronJob
(`kind:job of:cronjob/backup`) too; the endpoints of a Service and the
other lists unfold in the page, as Search cannot name them, and fold back
with "Show fewer". Containers, pods, jobs, routes and endpoints are flat
rows with a hairline between two: the name in mono, a health glyph where
the list tells health, the line under it, and a tap that opens what the
row names, behind a chevron pointing right; a container's chevron points
down and unfolds it. The line of a pod ends with its machine after its state
("CrashLoopBackOff · worker-2"), so that failing pods that share one show it.
Every kind also shows age, owner, conditions (one read for
every kind, Argo CD apps too: a row for each that asks for a look, worst
first, with what it means in plain words, for how long, its type and
reason as `kubectl` takes them and its message; one line names the
others, each with its glyph, and unfolds them; a type Lookout does not know shows as the cluster writes it;
what an object at rest writes, such as an autoscaler of KEDA with no load
(Active=False) or a Longhorn volume that restores nothing, asks for no look; the
card comes right under the state when a condition is news the state
does not tell), labels and annotations (without the revision, which has its row, and the older names a Job writes beside `batch.kubernetes.io/`); tabs for metrics, events and YAML, swiped between.
The Events tab of a Deployment, a StatefulSet, a DaemonSet, a ReplicaSet or
a Job has the events of its pods too, and that of a Deployment those of its
ReplicaSets: each names its object (`pod/web-7c9f`) and opens it on a tap. The
same words said of 3 pods or more within minutes are one row, how many and
over how long, which unfolds to the pods. The pods are asked for
by name up to 5, else found among the pod events of the namespace.
They also have why a pod that is gone was put out (`kube/PodEnds.kt`): it
made room for one of a higher priority, whose name replaces the UID the
scheduler writes, its machine got a taint, or lacked memory or disk. Nothing
else tells it, as the events of a pod are otherwise found by the pods that are
there. They are asked for by their reason when a pod of the workload is less
than an hour old, as long as the API server keeps events. The page of a pod
that is gone says the same in words, with how long ago and a chip to the pod
it made room for. The cluster writes nothing of the kind about a pod that a
person, a drain or its own workload deleted.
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
secrets, the account its pods run as unless it is the default one, and the classes of their priority and of their runtime),
never one the Overview lists: the pods of
a workload are under "Pods", once. They stay above the tabs, so the
YAML and the events lead to the owner too. What the object's state is
opens the Overview: the headline, or for an object in trouble a card,
red or amber, with its state, since when, and what is wrong (that a
container was killed for memory, with its limit, that its liveness or
startup probe stopped it, with what the probe got, or that its `postStart` hook
failed, which stops it with a code and a log that do not tell (`KubeletStops`), the line of the log that
says why one crashed (after what "exec format error" means; a refusal of the API server in a few words, "Its account web may not
list pods in shop", `ApiRefusal`), what the kubelet said of one that cannot start, in words for an image it
cannot pull, with the login it lacks when its registry refuses the pull: the pod names
no pull secret (nor has its machine a login with the right to it, for a
registry of ECR, Google or Azure), the one it names is not there, is of a
type the kubelet does not read or has a login for other registries, or the
registry refuses that login (of the Secrets read for it, only the names of
the registries are kept, and none is read on a page shown at rest beside a
list or reopened after an update), a long message of the cluster kept whole under
Technical details). An app that crashes now and then and runs in between has an amber
card with how often, how its last run ended, and the line of the log of that run that
says why; "Log of the crash" opens that run, as Logs opens the one that goes on
(`RepeatedFailures.crashed`). A pod that is ready again after its readiness probe
failed says so for an hour, in amber, on its page and on that of its workload
("web-1 was not ready until 4 min ago", with what the probe got): it left its
Services and came back with no restart (`ReadyAgain`); one that turned ready
within 10 min of its start was starting. Then come the critical alerts
about it, each opening its page (a node exporter's alert is on the page of
the machine it measured), an "alerts N" chip that opens Alerts while
others name it, and a chip for those a silence holds back ("silenced until
06:00 KubePodCrashLooping"), which say why a quiet object is not well. The other tabs keep that room for themselves; a glyph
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
Each row is the object's name, opening its page, with the glyph and the
line that page has where Lookout designed one (an HTTPRoute its Gateway
refused, a Velero backup that left volumes out), amber for one that asks for
a look. The list reads the objects alone, so a page with nothing wrong to
tell gives its word and no health (a route "Accepted", whatever its Services
have), never clears a failure the status tells, and one stopped on purpose
says so ("Suspended", "Paused", "Hibernated") in place of its last health.
For any other kind the glyph comes from its
Ready condition (not ready while Issuing, Reconciling or Progressing is
under way, not failing), else a condition named after a problem
(Degraded, Stalled) or Available, else an Argo CD app's health, else its
phase, under that name or as `state` or `updateStatus`, else the worst of its
conditions (a CiliumNetworkPolicy with Valid=False is amber), which heads its
page too; the blue ring is for one that tells nothing when others do, and under it why it is not as expected in the
cluster's words. Failing ones come first, then those to look at, then those
under way, then by namespace and name. The line over the list says where they are ("All in
shop", "In 4 namespaces") and how many fail, ask for a look or are under way; the
namespace is on each row only when they are in several. A kind served at
no version, or whose definition is not established (names refused), says
so in place of the list; a list that fails on a kind with a conversion
webhook names the webhook over the failure. The same list is a page of
its own for custom kinds (`KindKey`, `lookout://kind/...`) for Search to
open later; a pull on the definition's page reads the list again only
once its tab was shown.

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
    the new pods that are ready, of the replicas wanted. While every pod is a
    new one the headline of the page counts them, and the block says no
    count: a new ReplicaSet alone, at its full size, has none either.
  - Pods that are ready and wait out `minReadySeconds` are told, for each kind:
    "A pod counts once it stayed ready for 1 min".
  - StatefulSet: the pods on the update revision and on the current one, by
    the names of the revisions. A partition is told by its consequence ("Pods
    below ordinal 2 keep the current revision"). With its pods in order
    (`OrderedReady`, the default) the controller stops at the first pod that
    is not ready before it compares revisions, so a set rolled back or mended
    keeps the pod that never started, for good: the block then names it
    ("Waits for db-2, not ready", a tap opens it) and says to delete it, once
    that pod is in trouble as Now counts it, and never when it would come
    back on its old revision (`kube/RolloutPods.kt`).
  - DaemonSet: pods updated, and pods available, of the number scheduled.
  - With `OnDelete`, a line says that a pod takes the new revision when it is
    deleted, and the rollout is over once every pod took it.
- **Why the new pods are not ready.** The last warning of the kubelet about
  one of them, in gray ("Readiness probe failed: HTTP probe failed
  with statuscode: 500"), from its first minute: Now waits 10 min, whoever
  watches a rollout does not. Of a pod that starts it is what keeps it from
  starting; one that fails says so in the headline instead.
- **What went wrong.** A condition is shown, reason and message in the
  cluster's words, when it is not as expected: `Progressing` not True
  (`ProgressDeadlineExceeded` turns the block to Rollout failed, and the
  conditions become a notice in it: "No progress within its deadline of 10
  min", why no pod is made under it when a quota or a webhook refuses them,
  the whole as its technical details),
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
cluster ([`development.md`](../development.md)).

## A kind's schema

What `kubectl explain` and doc.crds.dev tell, on the
phone. A CustomResourceDefinition's page has a Schema tab, a chip per
version (the stored one first; one not served or deprecated says so),
and any object's page offers "Schema of this kind" among its actions, in the
menu for a kind with a page of its own, read from the cluster's `/openapi/v3` document of the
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

## Policy checks

Where Kyverno or Kubewarden writes policy reports, the page of a built-in
object, of a route or of a Gateway ends with "Policy checks · 8 pass · checked 40 min ago"
(the engines go round at intervals: what was put right since is still told), then a line for each
policy the object does not follow (`PolicyReports`): its name, its severity and
what the engine said, the failed ones first in red, then those the engine
could not evaluate and the warnings in amber, the most severe of each first. The
rule is named when the message does not name it. A tap opens the policy.
An object that follows them all says "8 pass · checked 40 min ago" alone, and one no engine
reported on has no such section. It is one read by the uid of the object, which
is the name of its report, in each of the two API groups the cluster serves. A
report that may not be read is named. Now lists none of it: an audit is no
incident. The page of a report opens the object it is about and lists the
same lines; one on several objects names them on each line.

## Made by Crossplane

An object a composition made names its composite
in its owner banner ("Owned by PostgresInstance shop-db. Live edits get
reverted."), which opens it, whatever kinds the cluster composes. One the
composition made itself says so by its label and its controller. One made
through an Object of provider-kubernetes carries no owner: its field
manager (`provider-kubernetes/<Object>`) names that Object, read once when
the page opens, and its controller is the composite; an Object nobody
composed is named itself. An Argo CD or Flux mark on the object comes
first.

## Crossplane

The page of a composite of any kind, told by its shape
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
