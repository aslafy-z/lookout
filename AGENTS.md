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
  local Docker Talos cluster (see `docs/development.md`). Reach them from the emulator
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
  the priority `FetchQueue`. Screens never create Kubernetes or Talos
  clients. Long-lived streams (logs, watch, exec) get the client from
  `ClusterData`.
- Every write goes through `ClusterData.write` and `ui/objects/ConfirmWrite.kt`:
  a server-side dry run, the exact request shown, then the device unlock. The
  per-cluster read-only gate refuses writes and shells. Alertmanager silences
  go through `ClusterData.alertWrite` and `ui/integrations/SilenceSheet.kt`,
  behind the same gate and unlock, without a dry run: Alertmanager has none.
- Talos resources pass `talos/TalosGate.kt`: sensitive types, the `secrets`
  namespace and the machine configuration are never requested. Talos files
  pass `talos/TalosFileGate.kt`: keys, secrets, credentials and the machine
  configuration are never read or shown.
- Derivation runs off the main thread (`Dispatchers.Default`); streams are
  batched (`data/Batching.kt`).
- Colors come from theme tokens only (`MaterialTheme.colorScheme`,
  `LookoutTheme.colors`); light and dark both exist, guarded by
  `ContrastTest`.
- Lists are flat: rows lie on the page with a hairline between two
  (`ui/components/Rows.kt`), and a card is for what must stand apart.
  Corners come from `Corners` (`ui/theme/Shape.kt`), one radius per role,
  never a literal radius. `docs/ui.md`, "Lists are flat, containers are
  few", has the rule.
- The actions of a page go in the shared bottom bar
  (`ui/components/ActionBar.kt`); `docs/ui.md` says what goes in it and what
  stays out.
- One place per fact: a count, a status, a list or an action shows on the
  surface that owns it, and other surfaces link to it by name. `docs/ui.md`,
  "One place per fact", says which surface owns what; check it before adding
  information to a screen.
- Every value a person reads can be copied. Only data is selectable: it
  goes in `Selectable` (`ui/components/Selectable.kt`), and labels, titles,
  buttons and the rows that open something stay out of it; `docs/ui.md`,
  "What text can be selected", has the rule.
- Every word a person reads comes from `res/values/strings.xml`. Code
  outside the UI (`kube/`, `talos/`, `integrations/`, `data/`, view models)
  returns text as data, a `Txt` (`text/Txt.kt`: a string id with its
  arguments, a plural, or `raw` for what the cluster said), and a
  composable puts it in words with `Txt.text()`. A failure Lookout words
  itself is a `TxtException`. Unit tests read a `Txt` in English with
  `en()` (`app/src/test/.../text/English.kt`). A `Txt` never goes into a
  string template, a `+`, `toString()` or the arguments of `stringResource`
  and `format`, where it prints its data: `TxtGuardTest` scans the sources
  for it, and `StringsTest` fails on a string of `strings.xml` nothing names.
- An object of an integration opens on the screen that knows it
  (`navigation/Routes.kt`); integration kinds without a screen get a page in
  `kube/IntegrationPages.kt`.

## Conventions

- Conventional commits with a scope: `type(scope): description`, one line,
  72 characters at most. One change per commit.
- Update `README.md` and the docs in the same change as the code they
  describe.
- English only. No em dashes. Comments describe the code as it is now and
  why when that is not obvious, never its history.
- Pure logic gets unit tests (`app/src/test/`); UI changes get a look on the
  emulator in light and dark.
- Every file ends with a newline. Delete dead code; no commented-out code.
