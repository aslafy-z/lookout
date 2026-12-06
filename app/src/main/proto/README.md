Talos API definitions, copied unchanged so the Talos API can be called over gRPC.

- `machine/machine.proto`, `machine/debug.proto`, `machine/image.proto`, `common/common.proto`: siderolabs/talos `api/` at v1.14.7
- `google/rpc/status.proto`: googleapis, imported by `common.proto`
- `v1alpha1/resource.proto`, `v1alpha1/state.proto`: cosi-project/specification, the COSI State API Talos serves (`talosctl get`)

Update them by copying the files of the Talos release the app targets.
