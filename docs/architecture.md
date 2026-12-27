# Architecture

Kotlin, Jetpack Compose, Material 3 and Navigation 3, in one module (`app`,
package `casa.nerds.lookout`).

## Rules

- Every cluster read goes through `data/ClusterData.kt`: shared `Resource`s
  (value, fetch time, error, refreshing), polled only while a screen collects
  them, keyed reads for single screens, and a priority `FetchQueue`. A
  `Resource` may be given a live stream (the Talos resource watches): it is
  collected in place of the polling while a screen collects the read, and
  the polling takes over when it fails. Screens
  never create Kubernetes or Talos clients; logs, watches and exec get theirs
  from `ClusterData`.
- What was read is held for a page opened again, in memory for the life of
  the process, and a read that fails never replaces it. A shared `Resource`
  keeps its last value. A keyed read dropped after `KeyedReads.IDLE` keeps
  its last value among the last `KeyedReads.HELD`, and opens on it when it
  is made again (`Resource.hold`). A page that reads outside a `Resource`
  (an object's or a machine's page, never a Secret's) leaves its last read
  in `ClusterData.pages` (`data/Held.kt`, the last `ClusterData.PAGES`),
  and opens on it, dated by that read, while it reads again; a live log
  leaves its newest `HELD_LOG_LINES` in `ClusterData.logs` (the last
  `ClusterData.HELD_LOGS`), shown when it cannot be opened again. A Helm
  release's payload is never held, nor the page of a kind holding a
  credential in clear (`InlineCredentials`). Short of memory the process
  drops the held logs and keyed reads, then the pages (`onTrimMemory`,
  `onLowMemory`); merely going to the background drops nothing. A read that the
  way or the server failed (`FailureKind.passes`) is tried again within
  `Resource.POLL` whatever its own poll, so a page that says it is offline
  reads again soon after the network is back; a connection cut on the way
  (a phone that changes networks) is such a failure. A read that the API
  server turns away for now, as it does while it starts (429 with
  `Retry-After`), is asked again when it says to, for up to 10 s in all
  (`kube/BusyServer.kt`); a probe of whether it answers takes that for an
  answer. The page of an object
  or a machine come back to after more than a poll is read at once
  (`ui/objects/PollWhileShown.kt`). A watch that ends is opened again as
  `data/StreamRetry.kt` says: at once when the server closed one that ran,
  else after a wait that doubles until one stays open, and Events says it
  follows the cluster only once the watch has answered. Clearing the cache forgets
  all of it. Three shared lists are also kept on disk, encrypted as every
  snapshot is (`store/HeldLists.kt`, `Resource.saved`): the nodes, the
  pods and Search's index, written whole (a file moved over the last) at
  most every `Resource.SAVE_EVERY`, and every `Resource.SAVE_SAME_EVERY`
  when unchanged, so
  Machines and Search open on them after a cold start, dated by their read
  (`Loaded.held` until a read of this run answers). Now opens on its own
  snapshot and takes those lists only once this run read them.
- Whether a cluster can be reached is known at once, in `data/Reach.kt`:
  the phone's network from a `ConnectivityManager` callback kept for the
  life of the process (`LookoutApplication.deviceOnline`), and the last
  call to the API server, which an interceptor on the cluster's client
  reports (any answer is the server reached; a failure to connect,
  `Reach.connectFailed`, is not). A call of the API server itself (not a
  proxied service, a watch, a followed log or a probe) still waiting after
  `Reach.SLOW_MS`, or timed out, with no answer of the server since it
  started, asks for one look on a fresh connection (`Reach.suspects`), at
  most every 10 s and not while the server is told unreachable:
  `KubeClient.probe`, one client of its own that keeps no connection,
  whose failure to connect, or to answer in 3 s while no other call is
  answered, decides. A server gone behind a kept HTTP/2 connection is told
  within seconds of a read. It decides the actions a page offers
  (`actionsOff`). A network found again, or another one (a VPN turned on,
  Wi-Fi left for mobile data; `networksFound`), reads at once what failed on
  the way (`ClusterData.networkBack`: `ResourceRegistry.retryFailed`, an
  object's page, a log not opened) and, for the cluster a started screen
  shows (`LookoutApplication.foreground` and the selection), listens to
  the events again and asks the API server once with 3 s waits
  (`KubeClient.probe`). While that cluster's server does not answer it is
  asked again after 5 s, each wait twice the last up to 1 min
  (`probeWhileUnreachable`); a cluster no started screen shows is never
  asked in the background.
- A call that waits for an answer holds nothing another cluster needs:
  each cluster has its own `FetchQueue` (three list calls at once,
  `FetchQueues`), its Kubernetes connection its own OkHttp `Dispatcher`
  (`KubeTls.client`), and its Talos client its own view of
  `Dispatchers.IO` for the calls that block a thread (`Grpc.blocking`), as
  its Kubernetes streams do (`KubeClient.streams`). An API server that
  takes calls and never answers holds its own cluster's turns until the
  read timeout (60 s), and another cluster reads meanwhile.
- A change makes stale what it touched (`Resource.stale`: read again now
  where shown, else by the next screen that shows it), in `ClusterData`, so
  every screen that shows it gets it, not only the one that sent it.
  `data/AfterWrite.kt` names the shared lists a Kubernetes change touches
  (nodes, pods, the workloads short of pods, the CronJobs and their runs, the
  claims without a volume, the admission webhooks), the `ClusterWatch` that
  lists its kind, and the integration whose read it touches, which a
  `ModuleWrite` names itself;
  `data/TalosAfter.kt` the keyed reads a Talos change touches (its
  machine's, etcd's), and follows the machine until it settled.
- A page knows whether it shows what is current from the data layer, not
  from flags of its own (`data/PageReads.kt`). Each read says why a page
  would wait for it (`Wait`): a person asked (`Priority.USER`), a change was
  sent and the read that shows it is not in (`Resource.expect` and
  `Resource.stale` with `Wait.WRITE`, the next read of an object page after
  its write), or a poll replaces a value older than its poll. A page's
  coroutines carry its `PageReads`: the scope of its view models
  (`pageScope`), the collections of its composables (`collectOnPage`), and
  `ClusterData.call` under `Waiting`. A `Resource` or the events feed
  collected there counts as the page's while it is collected, and
  `PageReads.waiting` is the strongest wait among them. Every entry of the
  back stack, and every tab, is a `PageFrame` (`ui/components/PageFrame.kt`),
  which draws the line of `docs/ui.md`, "Updating".
- A shared list is read as far as the credentials allow (`kube/Access.kt`,
  `KubeClient.access`). When a connection opens, one
  `SelfSubjectAccessReview` each asks whether pods, events, nodes and
  namespaces can be listed across the cluster; any other list learns it from
  its first 403. What is learned is kept with the connection (the
  `KubeClient`), so a kubeconfig imported again or a cleared cache asks
  anew. A list refused across the cluster is read once per namespace
  instead: the namespace of the kubeconfig context, then those the person
  added on the cluster page (`ClusterStore.namespaces`). A context that names
  none reads `default` first, as kubectl does, while its rules let a list the
  cluster refuses be read there (or, when they are not all told, while a review
  lets its pods be listed). One
  `SelfSubjectRulesReview` per namespace tells which lists it allows, so the
  others are not sent; a namespace that still answers 403 is left out. The one
  the context names counts as no part missing when it lets nothing of this be
  read and another does (`AccessView.aside`). A
  list without namespaces (nodes) is then empty. None of this is a failure:
  the `Resource` holds what could be read, and `ClusterData.access` tells
  the cluster page and Machines what is missing. The events feed lists and
  watches per namespace the same way. Reads of one object, writes and
  shells name their namespace already and are not narrowed.
- Who a cluster acts as (`kube/Impersonation.kt`) is the kubeconfig user's
  `as` fields, or the Act as setting the person gave the cluster in their
  place (`ClusterStore.actAs`, `LookoutApplication.setActAs`, which clears
  what was read as the identity before). The cluster's Kubernetes client
  (`KubeTls.client`) adds the `Impersonate-*` headers to every call to its
  API server, the one place, so reads, writes, streams, WebSockets and the
  access reviews of `Access` all run as that user; a network interceptor
  takes them off a hop to any other host. A 403 whose Status says the
  credentials "cannot impersonate" is turned there into
  `ImpersonationRefusedException`, `FailureKind.IMPERSONATION`: a failure
  of the connection, as refused credentials are, told once per page, and
  never learned by `Access` as a list refused. A value no header can carry
  (`Impersonation.unsendable`) fails every call there as
  `ImpersonationInvalidException`, an IOException, never OkHttp's own
  exception on a dispatcher thread. No call of a cluster's client follows
  a redirect (`KubeTls.client`): a Service behind the API server's proxy
  could send it, a DELETE included, to any path of the API.
  Such a value is its own kind, `FailureKind.ACT_AS_INVALID` ("Act as
  cannot be used", turned down before it left). A change of Act as bumps
  `ClusterData.generation` (as any cleared cache does, before the snapshots
  on disk are forgotten), which Now, Machines, an object's page and a live
  log follow to drop what they hold and read anew; a Now snapshot whose
  reads began in an older generation (Now's own, the widget's) is not
  written. Then the cluster's shells and port-forwards close.
- Every write goes through `ClusterData.write` and
  `ui/objects/ConfirmWrite.kt`: a server-side dry run, the exact request on
  screen, then the device unlock. `data/WriteGate.kt` refuses every write and
  every shell on a cluster set read-only, before anything is sent. The unlock
  is a requirement of the data layer, not a step of the sheets:
  `requireUnlock` (`ui/components/Unlock.kt`, the only maker, held by
  `UnlockSourceTest`) hands over an `Unlocked` proof, and every door that
  changes a cluster or runs something in it takes one (`ClusterData.write`,
  `silences.write`, `confirmed`, `unlockShell`, `drain(..).run`,
  `nodeShells.create`, `debug.add`, `forwards.start`, `talosDebug.pull`,
  `talosWrites.send`). `WriteGate.confirmed` checks the read-only switch,
  then takes the proof once, within 60 s of the prompt, and runs one
  operation with a `Confirmed` that lets its requests through until it
  returns: a drain's cordon and evictions, or a drain then a reboot, take
  one proof; the next attempt takes a new one (`ui/machines/TalosOpSteps.kt`
  keeps the order of a drain, a last count of etcd and a reboot). Dry runs need none. A shell
  runs only in a container whose shell window (`data/ShellWindow.kt`) a
  confirmed operation opened: unlocking it, creating a node shell pod,
  adding a debug container or pulling a Talos debug image.
  `WriteDoorsTest` lists every door and fails on a new one without a proof,
  or on a screen that calls a sending client itself. An edit
  of an object is one more `WriteAction` on that path, from
  `ui/objects/EditFlow.kt`: `Edit`, a patch of one field
  (`kube/ObjectEdits.kt`), or `EditYaml`, the whole object written as YAML
  (`kube/YamlEdit.kt`: the text without server-owned fields, its parsing
  with the line of an error, the diff) and sent as a JSON Patch of the
  fields that differ (`kube/JsonPatch.kt`), held to the `resourceVersion`
  read by a `test` operation. A key of the data of a ConfigMap or a Secret
  and a plain field of `spec` (`kube/SchemaFields.kt`, from the schema read
  by `ClusterData.schemaFields`) are `Edit`s sent as that same JSON Patch.
  What an integration can do is a `ModuleWrite` (`kube/ModuleWrite.kt`),
  one more `WriteAction` on that path, written beside its module
  (`integrations/*Writes.kt`): it brings its words, its switches, its
  request, and the object it creates (`Made`) or the file it only asks for
  (`Fetch`), which the page then opens, and sends with the `WriteApi` it is handed by `KubeWrites.apply`
  only, whose every request is a dry run until the proof is taken.
  The address of a request to an API server is built by `ApiPath.url`
  (`kube/ApiPath.kt`; `ApiPathTest` finds one built elsewhere), which
  refuses a path that does not lead where it reads: a name an object holds
  goes in as one segment (`ApiPath.segment`).
  A change
  to an Alertmanager (a silence, its expiry) goes through
  `ClusterData.silences.write`, behind the same gate and the same proof;
  Alertmanager has no dry run, so its request is only built to be shown.
  A debug shell on a Talos machine (`ClusterData.talosDebug`, an image pull
  and a container run through the Talos API) passes the same gate and the
  same unlock; the Talos API has no dry run either, so its two calls are
  shown field by field before the unlock. The same holds for the changes
  asked of a Talos machine (`ClusterData.talosWrites`: a service restart, a
  reboot, etcd leadership handed over, its database defragmented, its alarm
  disarmed). A drain (`ClusterData.drain`,
  `data/NodeDrain.kt`) is a cordon and one Eviction per pod, every one of
  them a `WriteAction` through `ClusterData.write`, dry run first, under one
  proof for each run of the drain. A port-forward (`ClusterData.forwards`,
  `data/PortForwards.kt`) reaches inside the cluster as a shell does, so it
  starts only with a proof and passes the read-only gate when it starts and
  at every connection made to it; a cluster set read-only loses its
  forwards at once. One that follows a Service or a workload finds another
  ready pod of it (`data/ForwardReads.kt`) under the same proof: it is the
  place the owner confirmed. Reading a file of Velero (a log, a resource list,
  results) is a `VeleroWrites.Download`: its dry run is the
  DownloadRequest's, and its send, in `ClusterData.write`, is one operation
  under one proof that creates the request, waits for Velero's link, reads
  the file (from the device, through the service proxy, or over a
  port-forward to the store's pod) and deletes the request; what it read
  stays in `VeleroDownloads.files` for the screen that shows it
  (`ui/integrations/VeleroFileScreen.kt`).
- Nothing reads a cluster in the background, with one exception the owner
  chose: the home-screen widget. Placing a widget is the opt-in; its setup
  can turn the reads off. While at least one widget is on the home screen,
  `widget/NowRefreshJob` (a JobScheduler periodic job, persisted across
  reboots, every 30 min by default or 15 min, 1 h or 2 h, on any network or
  on Wi-Fi only, never while the battery is low; Doze and the app standby
  buckets defer it further) runs `NowRefresh` once per period; it is
  cancelled when the last widget is removed. Each run reads, through
  `ClusterData` at background priority and once each, the clusters the
  widgets report on: nodes, pods as table lines and at most 20 troubled
  pods whole, Jobs, PersistentVolumeClaims, every warning event, and
  the lists of the integrations Now lists items of that were found and are
  on (Alertmanager's alerts, Argo CD Applications, CephClusters,
  Certificates, CloudNativePG clusters, Flux objects, Karpenter's NodePools
  and NodeClaims, Cluster Autoscaler's status, Helm release names, Velero's Schedules,
  Backups, BackupStorageLocations and Restores, Kopiur's SnapshotSchedules,
  Snapshots, Repositories, ClusterRepositories, Restores and Maintenances),
  and the admission webhooks and policies with the endpoint slices of the
  webhooks' Services (a webhook down is listed after 5 minutes, counted
  from the snapshot's last admission read), and the lists of
  `ClusterWatch` (the APIServices, the namespaces being deleted, the
  autoscalers, the certificate requests, the CronJobs, the certificate and
  the clock of the server, the kinds no module tells of), which Now follows too: a list to
  watch is one entry there.
  No watch, no log, no metric, no Talos or etcd call, no kubelet's volume
  stats (a call per node), no alerting rules, no discovery: what those gave
  Now stays from the last snapshot, which holds Now's nearly full volumes and
  failing rules too, so the widget counts the items Now counts. A cluster that fails is
  read less often (its wait doubles after each failure, up to 4 h), and
  one whose sign-in has lapsed is not asked at all. The clusters are read
  at once and the widgets drawn as each read ends (`NowRefresh.readEach`),
  so one that does not answer for its 60 s holds back no other's row; a
  drawing made meanwhile shows it as being read (`NowRefresh.reading`). Runs that overlap
  (the periodic job and the one after a setup) leave a cluster one is
  reading to it, and a run stopped on the way draws once more. The job does
  not run at all without a network, so the widget also asks Android for a
  drawing every 3 h (`updatePeriodMillis`, no request to any cluster), which
  marks content that missed its reads (`RefreshSchedule.old`).
- A change to a Talos machine is held to the machine its page names
  (`data/TalosTarget.kt`): the one that answers at the address is asked for
  its name before anything is sent. The Talos API sends a call that names no
  machine to the endpoint's own.
- The control planes a talosconfig names are tried in turn
  (`talos/TalosEndpoints.kt`): only a call of which nothing was sent moves
  to the next one, so no change is asked twice.
- `kube/YamlTree.kt` alone parses YAML, for kubeconfigs, talosconfigs, edits
  and Talos resources, and refuses anchors and aliases.
- Talos resources pass `talos/TalosGate.kt`, through `talos/TalosReads.kt`:
  types marked sensitive, the `secrets` namespace, the machine
  configuration, the control plane's manifests (the bootstrap token's
  Secret) and the machine token hold secrets. They are listed with the lock
  mark and never read by the reads that are kept (list, get, watch); a
  screen reads one once, only after the device unlock it asks each time it
  opens (`ClusterData.talosReveal`, `ui/machines/LockedTypes.kt`), holds it
  in its own state and shows it behind `SecureWindow`, every copy flagged
  sensitive (`SensitiveCopies`). The demo serves none. Talos files
  pass `talos/TalosFileGate.kt`: keys, secrets, credentials and the machine
  configuration are marked as credentials, and such a file is read, shown,
  downloaded or shared only after the device unlock, each time
  (`unlockFile`); only devices, raw memory (`/proc/kcore`, `/proc/*/mem`)
  and open descriptors (`/proc/*/fd/*`) are refused. The reads that are kept
  (`ClusterData.talosPath`) never hold what such a file says: a page reads
  it once after the unlock (`ClusterData.talosReveal`) and shows it behind
  `SecureWindow`. A file leaves the device through
  `ClusterData.talosDownload` and `TalosTransfer.receive` only: a text is
  judged whole on the way and waits for the unlock where credentials show,
  and bytes that cannot be judged wait for it too
  (`ui/machines/FileSteps.kt` keeps that order, `FileStepsTest` its proof).
- Derivation runs off the main thread, and streams (logs, watch events) are
  batched (`data/Batching.kt`).
- Designed code for an integration kind is scoped to the CRD versions it was
  written against. `KnownVersions.all` is the one list: per group and kind,
  the versions that code knows, newest first. An integration tells its own
  in its module (`IntegrationModule.known`); `kube/KnownVersions.kt` holds
  the others. The API catalog (`ApiCatalog`, from discovery) keeps every
  version each kind is served at, the group's preferred one first; the
  generic page reads the preferred one. `Clients.versionOf(group, kind)`
  (`ClusterData`) gives the newest known version the cluster serves, or
  null; it takes no turn of the queue, so a read may ask it. Every designed
  read (Now's lists, the Argo CD and Ceph screens), write
  (`KubeWrites.apply`) and page (`ObjectViewModel`, `navigation/Routes.kt`)
  asks it instead of writing a version in a path. Null means: the object
  opens on the generic page with a line that says Lookout's page does not
  know that version, no action is offered, Now's read of the kind is skipped
  (an empty list, not a failure), and discovery lists an integration whose
  groups serve none of its kinds at a known version as found but unread. A
  new designed kind adds its line in one of the two with its page; a new
  version of a CRD is added there once the page has been checked against it
  (`UnknownFieldsTest` holds the pages to objects with fields they do not
  know).
- Colors come from theme tokens only (`MaterialTheme.colorScheme`,
  `LookoutTheme.colors`). Light and dark both exist, and `ContrastTest` holds
  both palettes to WCAG contrast.
- Every value a person reads can be copied. Only data is selectable, through
  `Selectable` (`ui/components/Selectable.kt`); see [ui.md](ui.md).
- Every word a person reads comes from `res/values/strings.xml`, so the app
  can be translated. Code outside the UI does not build English: it returns
  a `Txt` (`text/Txt.kt`), which names a string or a plural with its
  arguments (themselves `Txt` when they are words), joins parts, or carries
  as `raw` what the cluster said (a reason, a kind, a name, a quantity). A
  composable resolves it with `Txt.text()`. A failure Lookout words itself
  is a `TxtException`: its `message` is its `Txt` in the app's language,
  through the resources the application gives `Words` when it starts, so
  the many places that show an exception's message need no change. The
  same resources word a `Txt` written to disk (the Now snapshot, the
  journal), which is read back as `raw`: resource ids change between
  builds. Units and number formats (`GiB`, `d`, `min`) stay in code, and so
  do the names of products (`VictoriaMetrics`, `Talos`). Two unit tests hold
  the rule: `TxtGuardTest` reads the sources for a `Txt` put straight into a
  string (a template, a `+`, `toString()`, an argument of `stringResource`,
  `getString` or `format`), which compiles and keeps the language of
  that moment, and
  `StringsTest` checks that every string named exists and every string of
  `strings.xml` is named.

## Layout

- `app/src/main/kotlin/casa/nerds/lookout/LookoutApp.kt`: navigation suite and
  the tab back stack (Navigation 3). The root of the stack is the tabs, side
  by side in a pager; every other screen is a key pushed over them. A tab
  from the bar or the rail clears the stack down to the tabs; a link
  (`follow`) does the same, then pushes the screens of its route.
- `navigation/LargeScreen.kt`: how a window lays out, as one pure
  function of its size and its fold (`LargeScreen.of`): where the tabs are,
  whether two panes fit, where a log goes (alone, beside the list, docked),
  the widths the list rests at. `rememberLargeScreen`
  (`navigation/LargeScreenShell.kt`) feeds it the window and the
  `FoldingFeature` of `WindowInfoTracker`, and `Navigation` draws the bar
  or the rail. The activity handles size changes itself, so a resize, a
  turn or a fold recomposes instead of restarting it.
- `navigation/Panes.kt` and `navigation/LargeScreenScene.kt`: one back
  stack serves every layout. A Navigation 3 `SceneStrategy` shows its top
  beside the nearest list under it and, in a tall window, a log at the top
  docked under both (`largePanes`); with one pane `NavDisplay` falls back
  to its single-pane scene. Each key has a pane (`paneOf`): a list holds
  the left pane, a screen that needs the width (logs, a shell, a Talos
  log) narrows the list beside it, every other screen is a detail. Each
  screen opens and closes from its own pane (`openInPanes`, `openFrom`,
  `closeFrom`), under the docked log when there is one (`underDock`). What the person
  did to the panes (`PaneState`: the list width held beside a page, the
  dock's height and state, what each list offers at rest) is saved with
  the activity. A page reads its pane from `LocalPane`
  (`navigation/PaneInfo.kt`); the page a list shows at rest keeps its view
  models in `RestStore`, outside the back stack, and its own `PageFrame`.
  What a list offers at rest is kept per cluster; a switch of cluster in
  two panes closes the pages of the old one (`closeClusterPages`).
- `navigation/BackPreview.kt` and `navigation/BackFrames.kt`: the back
  gesture's preview. `LookoutApp` hoists the `NavigationEventState` of
  `NavDisplay` so `BackGesture` reads the gesture (progress, edge, finger),
  and a `SceneDecoratorStrategy` (`BackPreviewScenes`) draws every scene
  under the finger while the gesture seeks NavDisplay's transition
  (`previewPop` keeps both scenes as they are); let go, the scenes settle
  over what is left of that transition. Back that leaves the list of two
  panes where it is (`panePop`) changes no scene, so `LargeScene` registers
  its own handler before NavDisplay's (`rememberPaneBack`): the right pane
  or the dock previews it, and the back stack changes once the pane
  settled. The geometry is pure (`BackFrames`), the values are in
  `ui/theme/Motion.kt`.
- `navigation/LastView.kt`: the view on screen (cluster, tab, back stack,
  `PaneState`) written to `last-view.json` in `noBackupFilesDir` a second
  after it changes and on every pause. Android ends the process to
  replace the app and drops the activity's saved state, so the first
  composition of a new build (`PackageInfo.lastUpdateTime` differs from
  the one in the file) opens on it, once per process and at most an hour
  after it was written. Keys are written by their serial names, which R8
  leaves alone, under a discriminator of their own (`screen`); the stack
  stops at the first key the build cannot read, and before a shell, a
  Secret, or a screen of an integration that reads one or does more than
  read (`ViewFile.restorable`). Pages it reopened read
  `LocalReopened`: a locked Talos file or type asks for the unlock on a tap
  only, never as it opens.
- `navigation/Destinations.kt`: tab keys, labels and icons.
- `navigation/Shortcuts.kt`: what the keys of a hardware keyboard ask.
  `MainActivity` hears the keys no view took and gives each to the page that
  answers it (`OnShortcut`), else to the app (`LookoutApp`), which hears none
  behind the lock.
- `navigation/IntegrationScreen.kt`: the screens of the integrations. Each
  key says its pane, whether it docks as a log, whether it reads a Secret
  and what it reopens as; `ui/integrations/IntegrationPage.kt` draws them.
- `navigation/Routes.kt`: the screen an object opens on when it is not its
  object page: an integration's screen, and for a Node the page of its
  machine (`ui/machines/MachineScreen.kt`). That page is the one place a
  Node and a Talos machine show: it reads the Node through
  `ObjectViewModel`, like an object page, and the machine through the
  Talos reads of `ClusterData`, each on its own, and `MachineTabs.kt` holds
  its Overview, Pods and System tabs. `MachineKey` carries the Talos
  address when the screen that opens it has it; without one the page takes
  it from the Node, when a talosconfig is paired and the Node says it runs
  Talos.
- `navigation/Links.kt`: the `lookout://` links, parsed and routed to the
  screens of `Destinations.kt`. `LinkActivity` receives them and hands them
  to `MainActivity`; `LookoutApp` opens them once the app is unlocked.
- `kube/`: kubeconfig parsing, TLS from embedded certificates, a read-only API
  client with watches, the few writes, the edits of an object (one field,
  or its YAML, with what the editor's keys do to a text in `YamlTyping.kt`),
  the plan of a drain (`Drain.kt`: what
  is evicted, left or lost, and which PodDisruptionBudgets hold), exec over
  WebSocket, debug containers, node shell pods, and event folding.
  `kube/KubePortForward.kt` and `PortForwardChannel.kt` are the port-forward
  over the API server's `pods/portforward` WebSocket (`v4.channel.k8s.io`):
  the request names the port, the node answers on two channels, data on 0
  and errors on 1, each opened by the port number in two bytes, low byte
  first. One WebSocket is one connection to the pod's port, so every
  connection relayed gets a WebSocket of its own.
- `demo/`: the demo cluster. Its seam is the HTTP layer: `DemoHttp` gives
  the `KubeClient` of the demo an OkHttp client whose one interceptor
  answers every call from `DemoApi` and never hands it on, with a `Dns` and
  a `SocketFactory` that refuse, so nothing reaches the network even by
  mistake. All of `KubeClient` and what reads through it runs unchanged on
  the canned answers: discovery, `Access` and its reviews (every list is
  allowed), the pod table, metadata lists, label and field selectors,
  logs, watches (open and quiet until left), the Alertmanager behind the
  proxy, the LogsQL query of a log history (answered from the lines held,
  as VictoriaLogs writes them), and every screen, Now and the integrations. A fake `KubeClient`
  would have skipped that code. `DemoData` holds what `dev/demo/capture.py`
  read of lookout-demo (`assets/demo/cluster.json`, one line of JSON) and
  moves every time in an answer by the time since the capture. The dry run
  of a change is answered as an API server answers one: `DemoApi` gives the
  object as the change would leave it (`DemoPatch` applies the three patch
  types as far as Lookout writes them) and keeps nothing. Every change
  itself is refused twice: by `WriteGate`, which a `ClusterData` made for
  the demo shuts whatever the read-only switch says, and by `DemoApi`,
  which answers 403 to anything but a GET, an access review or a dry run.
  The one exception is the day of a `DemoStory` (the `demo_story` extra,
  for the film of a README journey): the gate then lets a confirmed
  operation through, and `DemoApi` plays the one change of the story (it
  answers it as sent and its day moves on) and refuses every other. The
  day of a `DemoDown` (the `demo_down` extra) is the same exception on the
  Talos side: `DemoApi` answers nothing, as a server that is not there,
  `DemoTalos` answers as machines whose etcd has no quorum, and plays one
  restart of etcd, after which both answer whole. The demo's
  machines use the same seam one layer down: `TalosClient` runs over any
  `Grpc` channel, and `DemoHttp.talos` gives it one whose interceptor
  answers each gRPC call from `DemoTalos` (status in the headers, frames in
  the body, a follow held open), so the `Grpc` framing, `TalosClient`,
  `TalosGate`, the catalog, `FleetHealth`, the watches and the file gate
  all run. `DemoTalos` holds what `DemoTalosCapture` (a test that runs only
  for `mise run dev:demo:capture`) recorded of each machine, as protobuf
  messages (`assets/demo/talos.json`), and moves the times of resources,
  events and the boot time too; it refuses every call that changes a
  machine, and a call that sends as it receives without reading it.
  `ClusterData` takes the Talos client to make (`makeTalos`), and the demo
  has a talosconfig context of its own whose endpoint never resolves.
  The app started with the `demo_now` extra holds the demo's clock on that
  instant, for screenshots; with the `demo_machines` extra it lists that
  many made-up nodes after the demo's own (`DemoFleet`, 2000 at most), for
  the Machines tab of a large cluster. Only the demo cluster reads them. `ClusterStore` lists
  it (`StoredCluster.demo`, file id `demo`) while a preference says so; no
  file holds it.
- `oidc/`: OpenID Connect sign-in for kubeconfig users that run kubelogin.
  Plain Kotlin: the exec arguments (`KubeloginExec`), the device grant's
  polling rules (`DeviceFlow`), the authorization code request with PKCE and
  its loopback redirect (`AuthCode`, `LoopbackRedirect`), the claims of an
  ID token (`Jwt`), when a token is used, renewed or given up (`TokenPlan`),
  the calls to the issuer (`OidcIssuer`) and the session of one cluster
  (`OidcSession`), which `kube/KubeTls.kt` asks for the bearer token of
  every request and for another one after a 401. `SignIns` holds the
  sessions and runs the one sign-in at a time on the application's scope,
  so it goes on behind the browser.
- `data/`: what the screens read of a cluster, shared and queued, and the gate
  every write, shell and port-forward passes. `PortForwards.kt` holds every
  forward that runs, for the whole app: a listener bound to `127.0.0.1`
  only, and one tunnel per connection it accepts. A local side done sending
  leaves its tunnel open until the pod is done too (or silent for 30 s):
  closing the WebSocket earlier cuts the answer short.
- `forward/PortForwardService.kt`: the foreground service that keeps the
  process alive while a forward runs, with one ongoing notification per
  forward. Its type is `specialUse` (`FOREGROUND_SERVICE_SPECIAL_USE`, with
  the subtype property that says what it does): `dataSync` is for transfers
  that end and is capped at six hours a day, and `connectedDevice` is for
  an external device and asks for a Bluetooth, USB, NFC or network-change
  permission. It
  ends with the last forward, and the forwards end with it.
- `drain/DrainService.kt`: the foreground service, of the same type, that
  keeps the process and the processor awake while a drain runs. The drain
  runs in its sheet, which lists it in `data/Drains.kt` for as long as it
  does: an activity that is destroyed ends it. The sheet also counts itself
  as open there (`Drains.sheet`): the notification of an ended drain goes
  through `LinkActivity`, which comes back to that sheet, or follows the
  link to the node when it is gone. A reboot is held the same way from the
  moment the machine took it (`Drains.reboot`), but runs in the app's scope,
  as nothing on screen has to last until the machine is back.
- `shell/ShellService.kt`: the foreground service, of the same type, that
  keeps the process running while a shell session of `data/OpenShells.kt` is
  open. Android freezes a cached app after ten seconds and closes its TCP
  sockets, which would end every shell left for another app. It holds no
  shell longer than `data/ShellWindow.kt` allows.
- `talos/`: talosconfig parsing and the Talos API client. Talos client keys are
  Ed25519 up to Talos 1.14, which Android's TLS stack cannot sign with, and
  EC on a cluster made with 1.15, so this connection uses
  Bouncy Castle's TLS provider, and gRPC calls are plain HTTP/2 requests through
  OkHttp: unary, server-streaming, and one bidirectional call (a duplex
  request body whose frames are written and flushed as they come) for the
  debug shell, which a terminal session drives through the same `Tty`
  interface as an exec WebSocket. Message classes are generated from the
  protos in `app/src/main/proto/`. `TalosOps.kt` holds the three calls that
  change a machine and `Quorum.kt` the arithmetic that refuses the ones that
  would cost etcd its quorum. `FleetHealth.kt` holds the rules of the fleet's
  health (what Machines lists and what Now takes from it) and
  `TalosEvents.kt` the decoding of the `Events` stream, which
  `data/TalosEventsFeed.kt` keeps open per machine while Events shows.
- `widget/`: the home-screen widget of Now, in `RemoteViews` (no Glance:
  it would bring WorkManager and its database, and none of the Compose
  theme carries over). `NowWidgetModel.kt` turns the saved snapshots of
  one or several clusters into what a widget shows, names left out while
  the app lock is on; `NowWidgets.follow` draws every widget again when a
  snapshot is saved or what they show changes. `NowRefresh.kt` is the
  background read (see Rules, above), `NowReads.kt` the snapshot it derives with
  Now's own functions, `WidgetPlan.kt` the schedule and its back-off. A
  process started for a widget or its job runs no discovery: that waits
  for a screen of the app (`LookoutApplication.screenShown`).
- `kube/CustomKinds.kt`: the kind a CustomResourceDefinition defines (the
  version listed, why it is not served, its conversion webhook), the health
  of one object from its status, and the paged read of a kind's objects,
  kept as rows only. `ClusterData.instances` reads them as a keyed read,
  first made when the Instances tab of the definition is shown or the page
  of the kind (`KindKey`, `ui/objects/Instances.kt`) opens, and polled while
  one of them stays composed; `instanceCount` reads a list of one for the
  tab's count while the definition's page shows.
- `kube/KindSchema.kt`: a kind's schema field by field, as `kubectl explain`
  tells it: the versions of a CustomResourceDefinition with their
  `openAPIV3Schema`, or a built-in kind's schema cut out of its group's
  OpenAPI v3 document, with the shared schemas its `$ref`s reach and no
  other (`KindSchemas.fromOpenApi`). A field's type, bounds and the meaning
  of its `x-kubernetes-*` extensions; its children, read one level at a
  time as a row unfolds; the fields a path names (`locate`); and the field
  a line of YAML stands for (`at`, from the keys `kube/YamlPath.kt` reads
  down to that line, list items stepped through), which the sheet of a
  field shows (`ui/objects/FieldSheet.kt`: a tap on a line of the YAML tab,
  `?` or Describe in the YAML editor) in the schema of the kind the text
  names at its root (`YamlPath.root`), read as the kind's page reads it,
  and the suggestions over the YAML editor's keys (`kube/YamlComplete.kt`:
  the fields a line can add, the values a field allows). That
  document weighs up to 1.6 MB (the core group): `kube/OpenApiIndex.kt`
  steps over its text once to find where each schema starts and ends, and
  parses only the ones asked for, off the main thread.
  `ClusterData.kindSchema` reads it from the definition, else that
  document, when the page of a kind opens (`ExplainKey`,
  `ui/objects/Explain.kt`), and keeps it on the device
  (`store/HeldSchemas.kt`, the last `SchemaShelf.KEPT` per cluster), so the
  page opens on it offline. The kinds of one group and version share the
  indexed document for a few minutes (`data/OpenApiIndexes.kt`, the last
  three per cluster, dropped with the cluster's cache and on an Act as
  change), so pages read in a row and their polls fetch it once. A
  definition's Schema tab reads nothing: it draws the definition its page
  read, and puts its served versions on the same shelf
  (`ClusterData.holdCrdSchemas`), so the kind's page opens offline even
  when it was never opened.
- `text/`: `Txt`, the text that code outside the UI hands to the screens as
  data, and `TxtException`.
- `page/`: `PageModel`, what the page of one object shows, whatever it was
  read from. `ObjectViewModel` reads a Kubernetes object and
  `ui/objects/ObjectPageModel.kt` turns it into one; `talos/TalosPage.kt`
  builds one from a COSI resource, with `TalosGate`'s masking. Both are
  drawn by `PageHeader` and `PageBody` in `ui/objects/ObjectPage.kt`.
- `store/`: encrypted storage of imported configs and of OIDC tokens.
  `DraftStore` holds the YAML texts typed and not sent (`YamlDrafts`), one
  encrypted file each in `drafts` of `noBackupFilesDir`.
- `update/`: self-update from GitHub releases: channel and `version.json`
  rules, the download with its hash check, the install session, when an open
  of the app starts it (`InstallOnOpen`), the daily job, and the notice
  once Android replaced the app (`UpdatedReceiver`). `UpdateTestSource` reads, from a file only adb can write, a URL that
  stands for GitHub's releases in a test on an emulator; Android's signature
  check still refuses any APK the installed build's key did not sign.
- `ui/`: screens per tab, shared components and the theme (a light and a
  dark palette, their Material color schemes, bundled fonts; a unit test holds
  both palettes to WCAG contrast). The licences of the fonts and of the Talos API's definitions are in `app/src/main/assets/licenses/`,
  with the licence of libvterm, which the shell's terminal library carries in native code.
  `ui/components/ActionBar.kt` is the bottom action bar every page uses; its
  rule is in [`ui.md`](ui.md).
