#!/usr/bin/env bash
# Prints the workloads of the demo homelab, one per line of the table at the end: a
# Deployment, StatefulSet or DaemonSet running the stand-in under the image named, its
# Service and its claims. The columns:
#   kind       deploy, sts, ds (every machine) or ds-workers
#   namespace, name, replicas (- for a DaemonSet), image
#   ports      comma separated, the first is the one of the Service; - for none, and a
#              leading : for ports without a Service
#   cpu, mem   requests; the memory limit is twice the request
#   mounts     comma separated name=what, mounted on /name: a size (a new claim, a volume
#              claim template in a StatefulSet), @claim (a claim of homelab/), cm:name or
#              secret:name; - for none
#   env        comma separated cm:name or secret:name the container takes its environment
#              from; - for none
#   labels     comma separated key=value added to the workload and its pods; - for none
#   node       the machine it is pinned to; - to spread over the zones
set -euo pipefail

workload() {
  local kind=$1 ns=$2 name=$3 replicas=$4 image=$5 ports=$6 cpu=$7 mem=$8 mounts=$9 env=${10} labels=${11} node=${12}
  local item what value extra="" container_ports="" volume_mounts="" volumes="" templates="" env_from="" claims=""
  local service=yes
  case $ports in -) service="" ;; :*) service="" ports=${ports#:} ;; esac

  [ "$labels" = - ] || for item in ${labels//,/ }; do extra+=", ${item%%=*}: \"${item#*=}\""; done
  local pod_labels="{app.kubernetes.io/name: $name, app.kubernetes.io/instance: $name$extra}"
  [ "$ports" = - ] || for item in ${ports//,/ }; do container_ports+="{containerPort: $item}, "; done
  [ "$env" = - ] || for item in ${env//,/ }; do
    case $item in
      cm:*) env_from+="{configMapRef: {name: ${item#cm:}}}, " ;;
      secret:*) env_from+="{secretRef: {name: ${item#secret:}}}, " ;;
    esac
  done
  [ "$mounts" = - ] || for item in ${mounts//,/ }; do
    what=${item%%=*} value=${item#*=}
    volume_mounts+="{name: $what, mountPath: /$what}, "
    case $value in
      @*) volumes+="{name: $what, persistentVolumeClaim: {claimName: ${value#@}}}, " ;;
      cm:*) volumes+="{name: $what, configMap: {name: ${value#cm:}}}, " ;;
      secret:*) volumes+="{name: $what, secret: {secretName: ${value#secret:}}}, " ;;
      *)
        if [ "$kind" = sts ]; then
          templates+="{metadata: {name: $what}, spec: {accessModes: [ReadWriteOnce], resources: {requests: {storage: $value}}}}, "
        else
          volumes+="{name: $what, persistentVolumeClaim: {claimName: $name-$what}}, "
          claims+="---
apiVersion: v1
kind: PersistentVolumeClaim
metadata: {name: $name-$what, namespace: $ns, labels: {app.kubernetes.io/name: $name}}
spec: {accessModes: [ReadWriteOnce], resources: {requests: {storage: $value}}}
"
        fi
        ;;
    esac
  done

  local api_kind head placement="" probe=""
  case $kind in
    deploy) api_kind=Deployment head="replicas: $replicas" ;;
    sts) api_kind=StatefulSet head="replicas: $replicas
  serviceName: $name
  volumeClaimTemplates: [${templates%, }]" ;;
    ds) api_kind=DaemonSet head="updateStrategy: {type: RollingUpdate}" placement="tolerations: [{operator: Exists}]" ;;
    ds-workers) api_kind=DaemonSet head="updateStrategy: {type: RollingUpdate}" ;;
  esac
  if [ "$node" != - ]; then
    placement="nodeSelector: {kubernetes.io/hostname: $node}"
  elif [ "$kind" = deploy ] || [ "$kind" = sts ]; then
    placement="topologySpreadConstraints: [{maxSkew: 1, topologyKey: topology.kubernetes.io/zone, whenUnsatisfiable: ScheduleAnyway, labelSelector: {matchLabels: {app.kubernetes.io/name: $name}}}]"
  fi
  [ "$ports" = - ] || probe="readinessProbe: {tcpSocket: {port: ${ports%%,*}}, periodSeconds: 10}"

  cat <<YAML
---
apiVersion: apps/v1
kind: $api_kind
metadata: {name: $name, namespace: $ns, labels: $pod_labels}
spec:
  $head
  selector: {matchLabels: {app.kubernetes.io/name: $name}}
  template:
    metadata: {labels: $pod_labels}
    spec:
      terminationGracePeriodSeconds: 5
      $placement
      containers:
      - name: $name
        image: $image
        ports: [${container_ports%, }]
        envFrom: [${env_from%, }]
        resources: {requests: {cpu: $cpu, memory: $mem}, limits: {memory: $((${mem%Mi} * 2))Mi}}
        $probe
        volumeMounts: [${volume_mounts%, }]
      volumes: [${volumes%, }]
$claims
YAML
  [ -z "$service" ] || cat <<YAML
---
apiVersion: v1
kind: Service
metadata: {name: $name, namespace: $ns, labels: {app.kubernetes.io/name: $name}}
spec:
  selector: {app.kubernetes.io/name: $name}
  ports: [{name: main, port: ${ports%%,*}, targetPort: ${ports%%,*}}]
YAML
}

while read -r line; do
  case $line in "" | "#"*) continue ;; esac
  # shellcheck disable=SC2086
  workload $line
done <<'EOF'
# kind     namespace    name                              n image                                                      ports       cpu   mem     mounts                                    env                                        labels                                                     node
deploy     media        jellyfin                          1 ghcr.io/jellyfin/jellyfin:10.11.4                          8096        1000m 2048Mi  config=10Gi,media=@media-library          -                                          -                                                          -
deploy     media        immich-server                     2 ghcr.io/immich-app/immich-server:v2.3.1                    2283        500m  1024Mi  upload=@immich-library                    cm:immich-config,secret:immich-db          -                                                          -
deploy     media        immich-machine-learning           1 ghcr.io/immich-app/immich-machine-learning:v2.3.1-cuda     3003        500m  2048Mi  cache=10Gi                                cm:immich-config                           -                                                          -
sts        media        immich-valkey                     1 docker.io/valkey/valkey:8.1.4                              6379        50m   128Mi   data=1Gi                                  -                                          -                                                          -
deploy     media        sonarr                            1 ghcr.io/home-operations/sonarr:4.0.16                      8989        100m  256Mi   config=2Gi,media=@media-library           secret:arr-api-keys                        -                                                          -
deploy     media        radarr                            1 ghcr.io/home-operations/radarr:6.0.4                       7878        100m  256Mi   config=2Gi,media=@media-library           secret:arr-api-keys                        -                                                          -
deploy     media        prowlarr                          1 ghcr.io/home-operations/prowlarr:2.2.3                     9696        50m   128Mi   config=1Gi                                secret:arr-api-keys                        -                                                          -
sts        home         home-assistant                    1 ghcr.io/home-assistant/home-assistant:2026.11.3            8123        500m  1024Mi  config=5Gi                                secret:home-assistant-secrets              -                                                          -
sts        home         mosquitto                         1 docker.io/library/eclipse-mosquitto:2.0.22                 1883        25m   64Mi    data=1Gi,conf=cm:mosquitto-config         -                                          -                                                          -
deploy     home         zigbee2mqtt                       1 ghcr.io/koenkk/zigbee2mqtt:2.6.3                           8080        100m  256Mi   data=1Gi                                  secret:zigbee2mqtt-mqtt                    -                                                          -
deploy     home         esphome                           1 ghcr.io/esphome/esphome:2026.11.2                          6052        50m   128Mi   config=1Gi                                -                                          -                                                          -
deploy     monitoring   grafana                           1 docker.io/grafana/grafana:12.3.0                           3000        250m  512Mi   datasources=cm:grafana-datasources        secret:grafana-admin                       -                                                          -
deploy     monitoring   vmagent-homelab                   1 docker.io/victoriametrics/vmagent:v1.139.0                 8429        250m  512Mi   -                                         -                                          -                                                          -
ds         monitoring   node-exporter                     - quay.io/prometheus/node-exporter:v1.10.2                   9100        50m   64Mi    -                                         -                                          -                                                          -
deploy     cnpg-system  cnpg-controller-manager           1 ghcr.io/cloudnative-pg/cloudnative-pg:1.27.1               8080        100m  128Mi   -                                         -                                          -                                                          -
sts        argocd       argocd-application-controller     1 quay.io/argoproj/argocd:v3.2.1                             8082        500m  1024Mi  -                                         cm:argocd-cmd-params-cm                    -                                                          -
deploy     argocd       argocd-server                     1 quay.io/argoproj/argocd:v3.2.1                             8080        100m  256Mi   -                                         cm:argocd-cmd-params-cm                    -                                                          -
deploy     argocd       argocd-repo-server                1 quay.io/argoproj/argocd:v3.2.1                             8081        250m  512Mi   -                                         cm:argocd-cmd-params-cm                    -                                                          -
deploy     argocd       argocd-applicationset-controller  1 quay.io/argoproj/argocd:v3.2.1                             8080        50m   128Mi   -                                         cm:argocd-cmd-params-cm                    -                                                          -
deploy     argocd       argocd-redis                      1 docker.io/library/redis:8.2.2-alpine                       6379        50m   128Mi   -                                         -                                          -                                                          -
deploy     cert-manager cert-manager                      1 quay.io/jetstack/cert-manager-controller:v1.19.1           9402        50m   128Mi   -                                         -                                          -                                                          -
deploy     cert-manager cert-manager-cainjector           1 quay.io/jetstack/cert-manager-cainjector:v1.19.1           9402        50m   128Mi   -                                         -                                          -                                                          -
deploy     cert-manager cert-manager-webhook              1 quay.io/jetstack/cert-manager-webhook:v1.19.1              10250       50m   64Mi    -                                         -                                          -                                                          -
deploy     gateway      envoy-gateway                     1 docker.io/envoyproxy/gateway:v1.6.0                        18000       100m  256Mi   -                                         -                                          -                                                          -
deploy     gateway      envoy-main                        2 docker.io/envoyproxy/envoy:distroless-v1.36.2              8443,8080   250m  256Mi   -                                         -                                          gateway.envoyproxy.io/owning-gateway-name=main             -
deploy     rook-ceph    rook-ceph-operator                1 docker.io/rook/ceph:v1.19.0                                -           200m  256Mi   -                                         -                                          app=rook-ceph-operator                                     -
deploy     rook-ceph    rook-ceph-mon-a                   1 quay.io/ceph/ceph:v20.2.5                                  6789,3300   500m  1024Mi  -                                         -                                          app=rook-ceph-mon,mon=a                                    worker-1
deploy     rook-ceph    rook-ceph-mon-b                   1 quay.io/ceph/ceph:v20.2.5                                  6789,3300   500m  1024Mi  -                                         -                                          app=rook-ceph-mon,mon=b                                    worker-2
deploy     rook-ceph    rook-ceph-mon-c                   1 quay.io/ceph/ceph:v20.2.5                                  6789,3300   500m  1024Mi  -                                         -                                          app=rook-ceph-mon,mon=c                                    worker-3
deploy     rook-ceph    rook-ceph-osd-0                   1 quay.io/ceph/ceph:v20.2.5                                  :6800       500m  2048Mi  -                                         -                                          app=rook-ceph-osd,ceph-osd-id=0,device-class=ssd           worker-1
deploy     rook-ceph    rook-ceph-osd-1                   1 quay.io/ceph/ceph:v20.2.5                                  :6800       500m  2048Mi  -                                         -                                          app=rook-ceph-osd,ceph-osd-id=1,device-class=hdd           worker-1
deploy     rook-ceph    rook-ceph-osd-2                   1 quay.io/ceph/ceph:v20.2.5                                  :6800       500m  2048Mi  -                                         -                                          app=rook-ceph-osd,ceph-osd-id=2,device-class=ssd           worker-2
deploy     rook-ceph    rook-ceph-osd-3                   1 quay.io/ceph/ceph:v20.2.5                                  :6800       500m  2048Mi  -                                         -                                          app=rook-ceph-osd,ceph-osd-id=3,device-class=hdd           worker-2
deploy     rook-ceph    rook-ceph-osd-4                   1 quay.io/ceph/ceph:v20.2.5                                  :6800       500m  2048Mi  -                                         -                                          app=rook-ceph-osd,ceph-osd-id=4,device-class=ssd           worker-3
deploy     rook-ceph    rook-ceph-osd-5                   1 quay.io/ceph/ceph:v20.2.5                                  :6800       500m  2048Mi  -                                         -                                          app=rook-ceph-osd,ceph-osd-id=5,device-class=hdd           worker-3
deploy     rook-ceph    rook-ceph-mds-shared-a            1 quay.io/ceph/ceph:v20.2.5                                  :6800       250m  512Mi   -                                         -                                          app=rook-ceph-mds,rook_file_system=shared                  -
deploy     rook-ceph    rook-ceph-mds-shared-b            1 quay.io/ceph/ceph:v20.2.5                                  :6800       250m  512Mi   -                                         -                                          app=rook-ceph-mds,rook_file_system=shared                  -
ds-workers rook-ceph    csi-rbdplugin                     - quay.io/cephcsi/cephcsi:v3.15.0                            -           50m   128Mi   -                                         -                                          app=csi-rbdplugin                                          -
EOF
