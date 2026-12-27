# AGENTS.md

Guidance for AI coding agents working on Lookout, an Android client for
Kubernetes with first-class Talos support (Kotlin, Jetpack Compose, Material
3, Navigation 3; package `casa.nerds.lookout`).

## Build and test

- Tasks live in `mise.toml` (`mise tasks` lists them): `mise run test` for the
  JVM unit tests, `mise run build` for a debug APK, `./gradlew
  assembleRelease` for the release build (R8, baseline profiles).
- A change is done when `mise run test` and `./gradlew assembleRelease` both
  pass. Check the real exit code, not a filtered log.
- Device checks run on an emulator (`mise run emulator`, AVD
  `medium_phone`). Pin `ANDROID_SERIAL` when more than one device is
  attached. Run several agents in parallel with one read-only instance each:
  `emulator -avd medium_phone -read-only -port <even port> -no-snapshot-save`.
- Clusters for testing are local: a kind cluster with `mise run dev:fixtures`
  (sample objects for every integration, test alerts, shell targets) and a
  local Docker Talos cluster of six machines with a demo homelab (`mise run
  dev:talos`, `mise run dev:demo`; see `docs/development.md`). Reach them from the emulator
  with `adb reverse tcp:<port> tcp:<port>`, push the kubeconfig to
  `/sdcard/Download/` and import it in the app. Never test writes against a
  cluster you do not own; turn a cluster to read-only in the app first.
- Measure before changing anything for speed: `docs/development.md`,
  "Measuring performance", has the method (release and `profile` builds,
  `mise run bench:scale` for what grows with the size of a cluster,
  `dev/perf/`) and the last numbers.

## Architecture rules

- Every cluster read goes through `data/ClusterData.kt`: shared `Resource`s
  (polled only while a screen collects them), keyed reads (`read(key)`), and
  the priority `FetchQueue` of its cluster. Screens never create Kubernetes
  or Talos clients. Long-lived streams (logs, watch, exec) get the client
  from `ClusterData`.
- A page's progress line comes from the reads it collects
  (`data/PageReads.kt`), never from a flag of the screen: a view model takes
  the page's `PageReads` in its scope (`ViewModel(pageScope(page))`, `page`
  from `LocalPageReads`), and a composable collects a `Resource` with
  `collectOnPage()`. Pull to refresh is `PullToRead`; it lets go at once.
- Every write goes through `ClusterData.write` and `ui/objects/ConfirmWrite.kt`:
  a server-side dry run, the exact request shown, then the device unlock. The
  per-cluster read-only gate refuses writes and shells. Alertmanager silences
  go through `ClusterData.silences.write` and `ui/integrations/SilenceSheet.kt`,
  behind the same gate and unlock, without a dry run: Alertmanager has none.
  Each sheet that changes a cluster names it ("On ● name", `OnCluster`) and
  passes it to `requireUnlock`, whose title names it: the cluster its write
  goes to, never another (`rememberSheetCluster`, `ui/components/ClusterMark.kt`).
- A change to a Talos machine goes through `data/TalosTarget.kt`: the machine
  that answers must be the one its page names. YAML is parsed in
  `kube/YamlTree.kt` only.
- Talos resources pass `talos/TalosGate.kt`, through `talos/TalosReads.kt`:
  types marked sensitive, the `secrets` namespace, the machine
  configuration, the control plane's manifests and the machine token hold
  secrets. They are listed with the lock mark, never read by the kept
  reads (list, get, watch), and read once per screen after the device
  unlock (`ClusterData.talosReveal`, `ui/machines/LockedTypes.kt`), shown
  behind `SecureWindow` with copies flagged sensitive. Talos files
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
- A Secret opens whole in an editor (`EditFlow`) only after the device unlock,
  each time, as `kube/SecretText.kt` gives it; its text is never saved.
- Derivation runs off the main thread (`Dispatchers.Default`); streams are
  batched (`data/Batching.kt`).
- The interface follows `docs/ui.md`, the one rulebook: identity (colors
  from theme tokens only, guarded by `ContrastTest`; two type families and
  the slots of `MaterialTheme.typography`; the spacing scale; `Corners`
  roles, 12 dp for a container, 8 dp for a control, a pill for a state;
  buttons from `ui/components/Buttons.kt`), layout (page anatomy,
  `SectionTitle`, flat rows in `ui/components/Rows.kt` and when a card is
  allowed, sheets, `Details`, the shared `ActionBar`) and content (one
  place per fact, pills only for exceptions, only data selectable in
  `Selectable`, names and values that can be scanned, the copy rules). Read it before adding or changing a
  screen, and never write a color, a radius, a font or a size in one:
  `UiGuardTest` scans the sources for what of it a scan can check.
- Every word a person reads comes from `res/values/strings.xml`. Code
  outside the UI (`kube/`, `talos/`, `integrations/`, `data/`, view models)
  returns text as data, a `Txt` (`text/Txt.kt`: a string id with its
  arguments, a plural, or `raw` for what the cluster said), and a
  composable puts it in words with `Txt.text()`. A failure Lookout words
  itself is a `TxtException`. Unit tests read a `Txt` in English with
  `en()` (`app/src/test/.../text/English.kt`). A `Txt` never goes into a
  string template, a `+`, `toString()` or the arguments of `stringResource`
  and `format`, where it takes the language of that moment and stays in it:
  `TxtGuardTest` scans the sources
  for it, and `StringsTest` fails on a string of `strings.xml` nothing names.
- An object of an integration opens on the screen that knows it
  (`navigation/Routes.kt`); integration kinds without a screen get a page
  through their module (`page`, with what it reads beside the object, from
  `integrations/CertManagerPages.kt` and its neighbours), and a richer designed
  Overview on the object page through `integrations/DesignedObjects.kt` and
  `ui/integrations/DesignedOverview.kt` (Argo CD apps, Ceph). An object that
  names what it is made of (a Kustomization, a Crossplane composite) fills
  its Resources tab through `ui/integrations/ModuleResources.kt`.
- What Now, the widget, the snapshot and the pins need of an integration
  comes from its module (`integrations/IntegrationModule.kt`: its lists, its
  read, its problems, its tile, its screens, what it runs soon, the titles
  of its cards), as does what a person can do to its objects (`actions`, a
  list of `kube/ModuleWrite.kt` written in `integrations/*Writes.kt`), what
  their marks link an object to (`marked`), what changes the pods of a
  workload (`guard`), what a node autoscaler says of pods and marks on nodes
  (`scaleUp`, `removalTaint`, `poolLabels`), what they have about a built-in
  object (`about`), the fields of theirs that may hold a credential in clear
  (`credentials`), what the form of a new object of theirs adds (`form`),
  the versions of its kinds that its code knows (`known`) and what Search
  knows of them (`searched`, `words`, `indexed`, `states`). Shared code
  names no module: `IntegrationModulesTest` checks it. Argo CD, Argo Rollouts,
  Rook Ceph, Longhorn,
  Velero, Kopiur, Crossplane, Karpenter, Cluster Autoscaler, Flux,
  cert-manager, External Secrets, Sealed Secrets, the policy reports, CloudNativePG, Traefik, the Vertical Pod
  Autoscaler, KEDA, Helm, Alertmanager, the address pools of Cilium and MetalLB,
  Kueue, and the scrapes of the monitoring operators have theirs.

## Conventions

- Conventional commits with a scope: `type(scope): description`, one line,
  72 characters at most. One change per commit. The title of a pull request is
  one too, and the app shows it to who updates an edge build: a `feat`, `fix`
  or `perf` says what the person gets.
- Update `README.md` and the docs in the same change as the code they
  describe.
- English only. No em dashes. Comments describe the code as it is now and
  why when that is not obvious, never its history.
- Pure logic gets unit tests (`app/src/test/`); UI changes get a look on the
  emulator in light and dark.
- Every file ends with a newline. Delete dead code; no commented-out code.
