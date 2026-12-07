# UI rules

## Where actions go

One rule, so an action is at the same place on every page: **the actions of a
page sit in one bar at its bottom**, right above the navigation bar, where the
thumb is. The bar is `ActionBar` in `ui/components/ActionBar.kt`; a page hands
it a list of `PageAction` and never lays out action buttons itself.

- **Order.** Reads first (Logs, Shell, Forward port, Open Job, Kernel log, Files, Runbook,
  Silences, Refresh, Rescan), then changes (Restart, Scale, Roll back,
  Cordon, Drain, Node shell, Run now, Sync, Reconcile, Suspend, Renew,
  Switch primary, Silence, Debug shell, Reboot, Hand off leadership,
  Use this cluster, Unpair), then removals (Delete pod, Remove kubeconfig).
  Forward port is a read, like Shell: it changes no object. It is seldom
  needed, so it stays in the menu (`PageAction.menu`) and leaves its button to Edit.
  On an object's page Edit is the first change, so it keeps a button where
  the row is short and the other changes go to the menu.
  Node shell is a change, unlike Shell: it creates a pod. So is Debug shell
  on a Talos machine: it has the machine pull an image and run a privileged
  container. Reboot is a change, not a removal: the machine comes back. The
  bar sorts by `ActionRole`, so a page cannot get it wrong.
  A machine's page has up to eight actions: Kernel log, Cordon and Drain
  keep a button, and Files, Node shell, Debug shell, Reboot and Edit stay
  in the menu (`PageAction.menu`). Without Talos, Node shell has a button
  too.
- **One Edit.** The quick edits (image, environment variable, requests
  and limits, label, annotation) and Edit YAML share one action, Edit, the
  first change of an object's page. Its sheet (`EditSheet`) lists the ones
  the kind takes, one line each; they never get a button each. A form goes
  back to that list with the arrow next to its title.
- **Look.**
  - Filled: the one action the page is most opened for (Logs on an object,
    Sync on an Argo CD app, Reconcile on a Flux object without pods, Use
    this cluster). At most one per page, and a page may have none.
  - Tonal: every other read and change.
  - Outlined in the error color, apart at the end of the row: removals.
- **Overflow.** Each action has a button as long as the row has room, in
  order. The others go in the "More actions" menu at the end of the row,
  removals last and in the error color.
- **Dimmed, never hidden.** An action that cannot run now (read-only cluster,
  no running container) keeps its place, disabled, and one line above the
  buttons says why. What the last action did shows there too. That line is
  the one place a page says its cluster is read-only: cards do not repeat it.
- **Size.** Buttons are 48 dp high, labels stay on one line.
- **No bar** on a page without actions (Ceph, the silence list). Every object
  page has at least Edit: labels and annotations apply to any kind.

What stays out of the bar:

- **Confirmation and connect sheets** (`ConfirmWrite`, `EditSheet`,
  `SilenceSheet`, `ShellConnect`, `ForwardSheet`, `NodeShellSheet`,
  `TalosDebugSheet`, `DrainSheet`, `TalosOpSheet`) keep their own 56 dp full-width button at
  the bottom of the sheet, Cancel under it. On the sheets that show a
  request or a plan (`ConfirmWrite`, `NodeShellSheet`, `TalosDebugSheet`,
  `DrainSheet`, `TalosOpSheet`) the buttons stay in view under the part
  that scrolls, so neither the confirmation nor Stop is under a long
  request or plan. The form of a quick edit (`EditSheet`) does the same,
  on top of the keyboard, and what refuses an edit shows under the field it
  is about. On the two that run for a while (a drain, a reboot
  after a drain), once something was sent the sheet closes with its
  button, not with a swipe.
  A sheet says what its action does in one line, with what a person has
  to know before confirming (what changes, what it reaches, whether it
  can be undone). The rest goes under a "Details" row (`Details` in
  `ui/components/Details.kt`), folded until tapped, so the button is in
  reach without scrolling.
- **Cards and rows in lists** keep their shortcuts in them (Logs and Open on
  a failing workload and Snooze on every item of Now, Machine on a member
  of etcd, File and Paste where a config is added, Silence
  on a group of alerts, Expire on a silence of an alert's page, Delete on a
  node shell pod of a cluster's Safety section, Open in browser and Stop on a
  port-forward of the Port forwards sheet). They act on that card or row, not on the page.
- **Row controls** stay in their row: a switch, a radio button, Show or Hide
  on a masked value, Remove on one stored file, Restart on a Talos service,
  Retry on a pod a drain could not evict, and every copy button, which sits
  next to what it copies.
- **Filters and choices** (chips, tabs, the search field, the shell input)
  stay with the content they change.
- **The header** holds Back and markers of the page's state (the pin),
  never an action. On the Talos resource pages a hairline (`ScrollEdge`)
  shows under it once the list has left its top, so rows cut there read as
  scrolled away.
- **Shell screens** are the exception to the header rule: their bottom is the
  input (line mode) or the keys row glued to the keyboard (terminal mode), so
  text size (A-, A+) and Copy all sit in the header, next to the pod or
  machine name. The line that says where the shell runs (namespace,
  container, cluster, command, or the profile and image of a Talos debug
  shell) has the width of the screen to itself under them, on two lines at
  most.
- **The YAML editor** (`YamlEditor`) covers the page, Close in its header.
  Its bottom is one row glued to the keyboard: the keys a phone keyboard
  hides, then Review, the editor's one action, at the end of that row where
  the thumb is. What is wrong with the text shows in one line above the row.

## What text can be selected

One rule: **only data is selectable**. A long press on data selects it, and
the selection copies; a long press on anything else selects nothing. Data
goes in `Selectable` (`ui/components/Selectable.kt`), the one place that
turns selection on; there is no app-wide selection.

- **Data**: what was read from the cluster or a machine. The name and
  namespace a page is about (its header), the value of a field, a message,
  a condition, an event's reason and message, label and annotation keys and
  values, addresses, versions, image names, revisions, YAML (the text of
  the YAML editor has the selection of a text field), a diff, log
  lines, shell output and the request a sheet is about to send, alert
  labels and annotations, the fields of a Talos resource, the text of a
  file, what Argo CD or Ceph reports.
- **Not data**: buttons, chips, tabs, the navigation bar, a screen's own
  title, section titles, field labels (the "Image" over an image name),
  status pills, hints and explanations, empty states, the chrome of dialogs
  and sheets, the action bar and its notice.
- **Rows and cards that open something** (Now items, Search rows, list rows,
  event cards on Events, alert rows, a pod of a workload) are tap targets
  and select nothing: their data is selectable on the page they open.
- **A labelled value** wraps the value alone, so a long press on the label
  does nothing. A block that is data throughout (a log, YAML, a label with
  its value, a condition with its message) shares one `Selectable`, and a
  selection runs across it.
- **One selection at a time.** Selecting elsewhere drops it, and so does a
  tap anywhere outside it (`dropsSelectionOnTapOutside`, on the app's root
  and on each sheet); a scroll leaves it.
- **Copy buttons stay** next to what they copy: they take the whole value,
  the selection takes a part of it.
- **The terminal** has its own selection, from its emulator: a long press
  on the grid selects, and nothing in its header or its keys row does.

## One place per fact

A fact (a count, a status, a list, an action) is shown where it belongs.
Another surface links to that place by name, or leaves the fact out. Before
adding something to a surface, find where it already shows.

Now's tiles are the one overview of a cluster: one number each, and a tap
opens the screen that owns the detail. No third surface repeats a tile.

| Fact | Owner | Elsewhere |
|---|---|---|
| What needs a person, and how many | Now (headline and items) | Nowhere |
| Machines ready | Machines (summary line, rows) | Now tile, opens Machines |
| One machine: whether it is ready and why not, its Talos version, what it uses now, what Kubernetes knows of it, its services, disks and mounts | The machine's page, one for the Node and the Talos machine. Each is told once on it: Ready in the headline (the conditions list leaves it out), the Talos version under the headline (the OS row leaves a Talos image out), CPU and memory in use in "Right now" (from Talos, else metrics-server, never both; the Metrics tab holds charts over time only) | A card of Machines carries what sorts and flags the fleet and opens the page on a tap; a Node opens the same page from Search, a pod's chip, Now, Events and links |
| The pods on a machine | The Pods tab of the machine's page, troubled first | Machines counts them per machine; Search narrows them with `on:<machine>`, opened from that tab |
| Pods running, of how many | Now tile, opens Search on the failing ones | Machines counts pods per machine only |
| Alerts firing | Alerts | Now tile; on an object, a chip counting the alerts about that object |
| Argo CD apps synced | Argo CD apps | Now tile, which warns when an app has an item on Now |
| Ceph health and fill | Ceph | Now tile; a chip on Machines and in Search, by name |
| The phase of a Ceph pool, filesystem or object store | Its page (a pill and what Rook says, only when it is not Ready) | Its row on Ceph carries the pill, not the reason |
| What a Ceph pool stores and its placement groups | The page of the pool, filesystem or object store | Its row on Ceph says what it stores; Ceph counts the placement groups of the whole cluster |
| etcd members and quorum | etcd | Now tile; a chip on Machines and in Search, by name |
| Talos resources of every machine | Its screen | A chip on Machines and in Search, by name |
| The health of the Talos fleet: versions that differ, a machine's stage and what keeps it from being ready, its clock, a staged upgrade, the kubelet's skew | Machines (a line per finding, under the summary and on each row) | Now: an item only for what needs a person (a clock out of sync, a stage that lasts, versions that differ outside an upgrade), which opens the machine or the Version resource of every machine |
| The events of the Talos machines | Events, merged with the cluster's, behind the "Talos machines" chip | Nowhere |
| Warnings of the last hour | Events | Now: their count on a tile when no Alertmanager is in use, which opens Events. Now lists no event: one that needs a person is an item there (a pod that does not start carries its last warning) |
| Clusters on the phone: add one, open the page of one (use, sign in, clear, remove) | Settings | The cluster sheet of Now opens Settings by name |
| Which cluster is in use, and switching | Now: the pill names it, its sheet switches | The cluster's page says "In use" under its own name and offers "Use this cluster"; Settings marks none |
| Integrations found, their switches, Talos pairing, safety | The cluster's page | A row of an integration opens the view it adds |
| Views of the cluster in use, by name | Now tiles | Machines chips and integration rows on the cluster page open them too; Search does not list them (the user found them out of place there) |
| The pods of a workload, the pods that mount a claim | The Overview of the object's page (its "Pods" list, "Mounted by") | No chip in the links row, which names the other objects around it |
| The state of an object in a word (a claim's "Bound", a Flux object's "Ready") | The headline of its page | No tile repeats it; the other tiles carry other numbers |
| The state of a pod | Its page: how many containers are ready in the headline, what is wrong under it (for how long it has been terminating and the finalizers that hold it; else a failing container's reason; for a pod that does not start or is not ready, the scheduler's message or its last warning event), each container's state on its card | Details leaves the phase out once the cards are there, as on any page whose headline is its phase; a card leaves out the reason the page gives under its headline, and says nothing of a shell it cannot open: the action bar says why |
| Port-forwards that run, of every cluster: address, connections, last failure, Open in browser, Stop | The Port forwards sheet (`ui/forward/PortForwardsSheet.kt`) | A row on Now, shown while one runs, gives their number and addresses and opens it; each forward's notification names it, opens it on a tap and has Open in browser, Copy and Stop |
| Pinned objects | Now (chips) and Search (list, kept at the user's request) | The pin in the header of the object's page |
| Objects opened lately | Search (empty search) | Nowhere |
| Kinds and namespaces with their counts | Search (empty search) | Nowhere |

A list of links (the chips on Machines, the integration rows) carries names
only, from the one list in `ui/integrations/Views.kt`.
A status next to a link is a second copy of what the screen behind it says.

## Lists are flat, containers are few

A list of rows is one surface: each row lies on the page, a hairline
(`Hairline`, `FlatRows` in `ui/components/Rows.kt`) between two of them, and
no card around a row. That holds for the sections of Settings, a cluster's
page (versions, sign-in, integrations, Talos, safety), the Argo CD apps and
the items of Now.

A container is for what must stand apart from its page:

- On Now, the stat tiles and the failing card: a failing workload, or the
  group of them. Every other item, every other group and the items of an
  open group are flat rows; a failing workload inside its group keeps Logs
  on its row.
- Elsewhere, a block that is one thing with its own content (a container of
  a pod, an alert's labels, a request about to be sent, a machine).

Corners come from `Corners` in `ui/theme/Shape.kt`, one radius per role:
`card` (20 dp), `tile` (16 dp), `inset` for a block inside a card or a row
and for the pressed shape of a row (12 dp), `pill`. A screen names the role
and never a radius.

## A healthy screen says nothing

A pill, a badge or a status word is for the exception. What is as expected
gets none:

- An Argo CD app shows a sync pill only when it is not Synced and a health
  pill only when it is not Healthy; a row without a pill is fine. The pills
  sit under the name, never beside it, and an Unknown one names its state
  ("Sync Unknown", "Health Unknown").
- A Ceph cluster shows its health only when it is not `HEALTH_OK`, a pool
  its phase only when it is not Ready, and an OSD a glyph and a reason only
  when it is down or out.
- The Events header names the cluster and the count; a third part shows only
  while the stream does not follow the cluster ("reconnecting", "updating",
  "as of 14:02, updating").
- The cluster in use says so in the subtitle of its page, as text.
- An integration row carries its name, where it was found, and a switch
  when it has one. Being listed is what says it was found.
