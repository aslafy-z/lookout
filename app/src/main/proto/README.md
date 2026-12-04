Talos API definitions, copied unchanged so the Talos API can be called over gRPC.

- `machine/machine.proto`, `common/common.proto`: siderolabs/talos `api/` at v1.14.7
- `google/rpc/status.proto`: googleapis, imported by `common.proto`

Update them by copying the files of the Talos release the app targets.
