# Logs, metrics, events and alerts

What the cluster says over time.

## Logs

One view for pod logs, Talos service logs (tap a service on a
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
matches the log says so. Another filter keeps the line in the middle of the
screen where it was. While the filter or the errors chip hides lines, a tap on
a line offers **Lines around it**: the log without the filters, paused, with
that line marked in the middle, and "Back to the filtered lines" over the bar,
which puts the filters and the place back. Oldest line goes to the top from anywhere, pausing a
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
A Job that ended and has no pod left opens what the log store kept of it, up to
the minute after its end; without a store it has no Logs.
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
read, not followed: it has no more to write), and each init container
that starts while the log is open; debug containers stay out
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
node still has them. Once it no longer does, the marker offers the log store
("Show from VictoriaLogs", or Loki): its lines come in at their place, under a
marker that says how many there are and which store they come from.
History asks the log store for every container, or the one shown alone. Logs on a pod's page opens
as above. Logs on the page of a workload, and on a workload of Now, opens
the workload's log, with one pod as with many: the pods that come after
join it. With a failing pod it opens on the container of that pod that
needs a look, else on the one that restarted most, and on the previous run
of that pod alone; Live then follows every pod. A pod of no workload, and
a static pod of a node, opens its own log the same way. Logs on a container row opens on that container. Back from a log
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
  A marker says where the store stops for a pod that runs ("⋯ web-0 · not in
  Loki from here on"), when the pod's own log has a line past the newest one
  kept and older than 5 minutes: its collector is stopped or late, or leaves
  those lines out. The node is asked only for a container the store has
  nothing recent of, 6 at most, in a window that ends now (`StoreLag`).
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
  says its logs went with it. The backups that cover it are listed under it
  ([objects](objects.md)). Logs asked for a workload with no running
  pod open on its history too.
- **When the store does not answer**, one line says why: no running pod
  behind its Service, unreachable from the API server, overloaded, the
  query refused (with what the store said), a login Lookout does not
  have, a tenant to name on the cluster page, no answer in 20 s.

## Events

List then watch, paged; credentials that may list events and not watch them
get the list again every 30 s, every 2 min past 1,000 events. A message leaves out the name and UID the kubelet
repeats of the pod it is about. A run of a CronJob started by hand is no
warning, though its controller sends one (`UnexpectedJob`) until it ends. Warnings and Fold repeats are two
toggles; next to them Namespace, Kind and Reason each open the values the
listed events carry as chips, the most frequent first with its count, the
rest behind "more". The values of one kind add up, the kinds narrow each
other, and a text field looks for every word typed in the object's name,
the reason and the message. All of them combine; a line says how many
rows show and clears the chips and the text; when no warning matches and
other events do, it says how many and offers to show them. They stay when Android ends
the process and the app comes back, but for the namespaces, which go with their cluster. Narrowing runs off the main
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
sequence of one machine. It also makes one row of what is said in the same
words of three objects of a kind or more, each at most 5 minutes from the
next (`EventBursts`): every pod of a machine that went, every route a
controller read again. The row says the kind, how many, and how long it
took past 5 minutes, and a tap
unfolds the objects under it, each opening its page; the same words later
are a row of their own. They come from one `Events` stream per machine
(the first 12 machines; a line says so beyond), open only while the tab
shows and the chip is on: each starts with the last 200 events the machine
kept, and one that breaks is told in Events' notice of the machines that
do not answer and is opened again after the last event it gave. An event carries no time: it is read from its id. The
newest 500 of each machine are held, in memory only.

## Metrics

CPU and memory over a window for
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
tells, the panel says that the figures add the clusters up. A store that
never answered that question (3 s, at each discovery) may hold several:
the panel says so too, with Retry, until it tells.
The window is chosen above the charts: the last 15 min, 1 h, 6 h, 24 h
and 7 d one tap away (as many as the width holds), the rest (5 and 30
min, and the ones the width left out) in a menu beside them with "Pick a
window…": a day and two clock times, a "to" before "from" ending the
next day (a night that would start later today is last night). A
picked window that runs past now keeps its start and ends now; one that
starts later cannot be shown yet. Sliding a finger along a chart reads
the value at each instant on every chart of the panel (the value beside
each title follows it, "–" where a series has no point near that
instant). Data that stopped over 5 minutes and two points of the chart before
it was read (a scraper down, a pod gone) is told: "No data since 14:02"
over the chart, "–" for the current value, and the chart runs on, empty, to
the time of the read (`MetricWindow.stopped`). The chart of an alert does not
tell it: what a rule measures may have gaps while all is well. A long press, then a drag across a chart, shows every chart
of the panel over that span, with "Back to last 6 h" under the chips. A window with an
end is read once, after the store had two minutes to take in its last
scrapes; a window up to now is read again with the charts.
On windows past an hour each point's CPU rate covers its whole
step, so a peak shows as its average over that step; on windows of
30 min and less it covers 2 minutes, so a short window is not one
smoothed line. A CPU limit stops a container many times a second, which
no such average shows: under the CPU chart of a pod or a workload with a
CPU limit, "Held back by its CPU limit 38 % of the time" says it from
25 % of the window on, the threshold of Kubernetes' own alert
(`Prom.cpuHeld`, one more query while the tab shows), naming the
container held the most when several have a limit.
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
CPU count, Waits (percent of the time some process waited for a disk, and for
memory: the pressure stall), disk throughput read and written, how full each filesystem that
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

- **Waits**: the same share for the pod that waits the most, from cAdvisor
  (Kubernetes 1.34 on). It takes no room in a store without these series.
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

## Alerts

The active alerts of Alertmanager, grouped by name with their
count and severities, the group with the most severe alert first; a group
shows 3 alerts until opened whole. While rules fail to evaluate, their engine
does not answer or no alert is sent, what Now says of it stands over the list
in a card, with the Service of what is at fault, and an empty list does not
say "Nothing here." (`AlertRulesCard`). Chips filter firing or silenced, and by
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
value is not known for a cluster stays with this one. An "Ended N" chip lists
those that fired in the last 24 h and are over, with when each fired
("03:12–03:40 · 28 min") and, when it stopped and came back, how long in
all (`integrations/EndedAlerts.kt`). Alertmanager forgets them; they come from
the series `ALERTS` that Prometheus and vmalert write, so the chip shows only
with a metrics store in use that holds this cluster alone or is asked for it
by name, and they have labels but no summary. Those that stopped at the same
time as an alert that always fires (Watchdog) are left out: the rules were not
evaluated then. They are read when the page
opens, then every 5 min, and count nowhere. The page of one takes its text
and its runbook from its rule, with its labels in their places and "…" for
what was measured (`AlertRules.annotations`), and has its chart, from two hours
before it to an hour after, and its logs. An alert opens on a page of its own: severity and state, summary
and description, since when (age and time), the objects it names
(namespace, pod, workload, CronJob, Job, claim, volume, autoscaler,
disruption budget, quota, node, the Service of a target that is down) as chips
that open them, first the machine an alert of a node exporter names only by
its `instance`, or the custom resource it is about: the Certificate of the
alerts of cert-manager, and what kube-state-metrics is set to read of a kind
(`customresource_kind`). The pod of the exporter that measured another
object is not among them. Then a chart of what its rule measures (see "The
chart of an alert"), the silences that hold it back (comment, author, end, matchers),
the alerts that inhibit it, each opening its own page (one Alertmanager no
longer lists shows as its fingerprint), every label with its copies, and
the annotations not told above. Logs, for an alert about a pod or a workload,
opens on its container: what the log store kept in the hour up to 5 minutes
after the alert started, or the live log without a store or while that is
still to come. A pod that is gone gives way to its workload, whose history
has its lines. Runbook (`runbook_url`) and
Generator open in the browser; the copy menu of `alertname` has both
addresses. Silence, on an alert or a group, and Longer and
Expire, on a silence, are described under Actions.

### The chart of an alert

With a metrics store in use, the page of an alert charts the left side of
the comparison that makes it fire, from two hours before it started (or a
quarter of the time since, when that is more) until now: a rule that waits
an hour (`for: 1h`) was crossed that long before, with a line where
it started. What it is compared with is a level across the chart when it is
a number, "fires when > 0.9", else a second line ("fires when != 3" for the
replicas of a workload). The left side alone has a history: the whole
expression answers only while the alert fires. What `and` and `unless` hold
back is drawn without them; a rule that compares nothing (`absent`) or
several things (`or`) has no chart.

The expression comes from the address of the alert (`g0.expr`, as
Prometheus and the ruler of Mimir write it), else from the rules that
vmalert, a Prometheus or a Mimir say they evaluate (`/api/v1/rules`), by the
name of the alert and the labels of the rule. The store is asked for the
labels of every series first, on one point each, then for the one the alert
is about: none of its labels contradicts the alert's
(`integrations/AlertExpr.kt`). The names in the expression tell bytes and
seconds from plain numbers (`Measure`).

## Silences

Opened from the bar of Alerts. Chips choose the active
silences (the one that ends first on top), the pending ones (the one that
starts first) or the expired ones (the last ended first; those that ended
more than 24 hours ago wait behind "Show N older", until Alertmanager's
retention drops them). A card shows the comment, the matchers, the author,
start and end, what is left, and how many of the current alerts it
covers: for an active silence those Alertmanager says it holds back, for a
pending one those its matchers match, counted on the device. A silence
opens on a page of its own with each of these and its id to copy, the
alerts it covers, each opening its page, and Longer and Expire in the bar,
or Silence again once it has ended.
