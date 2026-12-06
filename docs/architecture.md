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
- Every write goes through `ClusterData.write` and
  `ui/objects/ConfirmWrite.kt`: a server-side dry run, the exact request on
  screen, then the device unlock. `data/WriteGate.kt` refuses every write and
  every shell on a cluster set read-only, before anything is sent. A change
  to an Alertmanager (a silence, its expiry) goes through
  `ClusterData.alertWrite`, behind the same gate and the same unlock;
  Alertmanager has no dry run, so its request is only built to be shown.
  A debug shell on a Talos machine (`ClusterData.talosDebug`, an image pull
  and a container run through the Talos API) passes the same gate and the
  same unlock; the Talos API has no dry run either, so its two calls are
  shown field by field before the unlock. The same holds for the changes
  asked of a Talos machine (`ClusterData.talosWrites`: a service restart, a
  reboot, etcd leadership handed over), each also recorded in the cluster's
  encrypted journal next to the shell sessions. A drain (`ClusterData.drain`,
  `data/NodeDrain.kt`) is a cordon and one Eviction per pod, every one of
  them a `WriteAction` through `ClusterData.write`, dry run first, under one
  unlock for the whole drain.
- Talos resources pass `talos/TalosGate.kt`: sensitive types, the `secrets`
  namespace and the machine configuration are never requested. Talos files
  pass `talos/TalosFileGate.kt`: keys, secrets, credentials and the machine
  configuration are never read or shown.
- Derivation runs off the main thread, and streams (logs, watch events) are
  batched (`data/Batching.kt`).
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
  builds. Units and number formats (`GiB`, `d`, `min`) stay in code.

## Layout

- `app/src/main/kotlin/casa/nerds/lookout/LookoutApp.kt`: navigation suite and
  the tab back stack (Navigation 3).
- `navigation/Destinations.kt`: tab keys, labels and icons.
- `navigation/Links.kt`: the `lookout://` links, parsed and routed to the
  screens of `Destinations.kt`. `LinkActivity` receives them and hands them
  to `MainActivity`; `LookoutApp` opens them once the app is unlocked.
- `kube/`: kubeconfig parsing, TLS from embedded certificates, a read-only API
  client with watches, the few writes, the plan of a drain (`Drain.kt`: what
  is evicted, left or lost, and which PodDisruptionBudgets hold), exec over
  WebSocket, debug containers, node shell pods, and event folding.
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
  every write and shell passes.
- `talos/`: talosconfig parsing and the Talos API client. Talos client keys are
  Ed25519, which Android's TLS stack cannot sign with, so this connection uses
  Bouncy Castle's TLS provider, and gRPC calls are plain HTTP/2 requests through
  OkHttp: unary, server-streaming, and one bidirectional call (a duplex
  request body whose frames are written and flushed as they come) for the
  debug shell, which a terminal session drives through the same `Tty`
  interface as an exec WebSocket. Message classes are generated from the
  protos in `app/src/main/proto/`. `TalosOps.kt` holds the three calls that
  change a machine and `Quorum.kt` the arithmetic that refuses the ones that
  would cost etcd its quorum.
- `text/`: `Txt`, the text that code outside the UI hands to the screens as
  data, and `TxtException`.
- `store/`: encrypted storage of imported configs and of OIDC tokens.
- `update/`: self-update from GitHub releases: channel and `version.json`
  rules, the download with its hash check, the install session and the daily
  job.
- `ui/`: screens per tab, shared components and the theme (a light and a
  dark palette, their Material color schemes, bundled fonts; a unit test holds
  both palettes to WCAG contrast). Font licences are in `app/src/main/assets/licenses/`,
  with the licence of libvterm, which the shell's terminal library carries in native code.
  `ui/components/ActionBar.kt` is the bottom action bar every page uses; its
  rule is in [`ui.md`](ui.md).
