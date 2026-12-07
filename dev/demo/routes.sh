#!/usr/bin/env bash
# Prints one HTTPRoute per line of the table at the end, attached to the Gateway of
# homelab/network.yaml with the status its controller would write: namespace, name, the host
# under lab.example.com, the Service and its port.
set -euo pipefail

while read -r ns name host service port; do
  case $ns in "" | "#"*) continue ;; esac
  cat <<YAML
---
apiVersion: gateway.networking.k8s.io/v1
kind: HTTPRoute
metadata: {name: $name, namespace: $ns}
spec:
  hostnames: [$host.lab.example.com]
  parentRefs:
  - {name: main, namespace: gateway, sectionName: https}
  rules:
  - matches: [{path: {type: PathPrefix, value: /}}]
    backendRefs: [{name: $service, port: $port}]
status:
  parents:
  - parentRef: {name: main, namespace: gateway, sectionName: https}
    controllerName: gateway.envoyproxy.io/gatewayclass-controller
    conditions:
    - {type: Accepted, status: "True", reason: Accepted, message: Route is accepted}
    - {type: ResolvedRefs, status: "True", reason: ResolvedRefs, message: Resolved all the Object references for the Route}
YAML
done <<'EOF'
media      jellyfin       tv      jellyfin         8096
media      photos         photos  immich-server    2283
media      sonarr         sonarr  sonarr           8989
media      radarr         radarr  radarr           7878
media      prowlarr       indexer prowlarr         9696
home       home-assistant home    home-assistant   8123
monitoring grafana        grafana grafana          3000
argocd     argocd         argocd  argocd-server    8080
home       homepage       dash    homepage         3000
monitoring uptime-kuma    status  uptime-kuma      3001
EOF
