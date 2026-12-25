# Contributing to Lookout

Lookout is experimental and moves fast. Small, focused changes are the
easiest to review.

## Reporting a problem

Open a [GitHub issue](https://github.com/aslafy-z/lookout/issues). In the
app, Settings, About, **Report a problem** opens one with the versions
filled in (Lookout, channel, commit, Kubernetes and Talos) and nothing that
names a cluster. Remove cluster names, addresses and secrets from logs and
screenshots before posting them.

A security problem is reported in private: see [SECURITY.md](SECURITY.md).

## Build and test

The toolchain (a JDK, the Android SDK, the emulator) is described in
[docs/development.md](docs/development.md). Tasks run through
[mise](https://mise.jdx.dev); `mise tasks` lists them.

```bash
mise run test              # JVM unit tests
./gradlew assembleRelease  # release build (R8, baseline profiles)
mise run emulator          # start the medium_phone emulator
mise run run               # build, install and launch
```

A Kotlin warning stops the build. A change is ready when `mise run test` and
`./gradlew assembleRelease` both pass, and UI changes have been looked at on the emulator in light and dark. The
CI workflow runs both on every pull request.

Test against local clusters only: a `kind` cluster filled with
`mise run dev:fixtures` (sample objects for every integration, test alerts,
shell targets), and a local Talos cluster in Docker (`mise run dev:talos`,
then `mise run dev:demo` for a homelab on it). Never test writes against a
cluster you care about.

## What a change is expected to respect

- **One data layer.** Every cluster read goes through `ClusterData`; screens
  never create Kubernetes or Talos clients.
- **Guarded writes.** Every write goes through `ClusterData.write` and the
  confirm sheet: the exact request, a server-side dry run, then the
  fingerprint or screen lock. The per-cluster read-only gate must refuse it,
  shells included.
- **Theme tokens.** Colors come from `MaterialTheme.colorScheme` and
  `LookoutTheme.colors` only, in light and dark. `ContrastTest` guards the
  palettes.
- **Everything copyable.** Every value a person reads can be copied.
- **Tests and docs.** Pure logic gets unit tests in `app/src/test/`. Update
  the README and `docs/` in the same change as the code they describe.

[docs/architecture.md](docs/architecture.md) has the code layout and the
full rules.

## Commits and pull requests

- Conventional commits with a scope: `type(scope): description`, one line,
  72 characters at most, for example `fix(search): keep the query on rotate`.
  The title of a pull request is one too: the app shows those of the types
  `feat`, `fix` and `perf` to who updates an edge build.
- One change per commit.
- English only, in code, comments, docs and commit messages.

Using an AI coding agent? Point it at [AGENTS.md](AGENTS.md).

## License

By contributing, you agree that your contributions are licensed under the
[Apache License 2.0](LICENSE).
