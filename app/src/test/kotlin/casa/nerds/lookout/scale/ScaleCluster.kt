package casa.nerds.lookout.scale

import casa.nerds.lookout.kube.ApiCatalog
import casa.nerds.lookout.kube.ApiKind
import casa.nerds.lookout.kube.IndexedObject
import casa.nerds.lookout.kube.KubeEvent
import casa.nerds.lookout.kube.KubeNode
import casa.nerds.lookout.kube.NodeAddress
import casa.nerds.lookout.kube.NodeCondition
import casa.nerds.lookout.kube.NodeMeta
import casa.nerds.lookout.kube.NodeSpec
import casa.nerds.lookout.kube.NodeStatus
import casa.nerds.lookout.kube.NodeSystemInfo
import casa.nerds.lookout.kube.ObjectMeta
import casa.nerds.lookout.kube.ObjectReference
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.kube.ResourceTypes
import java.time.Instant
import kotlin.random.Random

/** How big the synthetic cluster is. [LARGE] is the size the app has to stay smooth at. */
data class ScaleSize(
  val pods: Int,
  val nodes: Int,
  val namespaces: Int,
  val deployments: Int,
  val events: Int,
  val crdKinds: Int,
  val customObjects: Int,
  val logLines: Int,
) {
  companion object {
    val LARGE = ScaleSize(pods = 3000, nodes = 60, namespaces = 80, deployments = 400, events = 15_000, crdKinds = 300, customObjects = 2000, logLines = 10_000)

    /** Enough of everything to run every derivation once, in a few milliseconds. */
    val SMALL = ScaleSize(pods = 60, nodes = 4, namespaces = 6, deployments = 10, events = 200, crdKinds = 12, customObjects = 40, logLines = 200)
  }
}

/**
 * A made-up cluster of a given size, as the API server would send it: the pod Table as JSON text,
 * the node list, the metadata of the other indexed kinds, events, the discovered kinds and the
 * objects of one custom kind, plus a container log. The same size always gives the same cluster.
 */
class ScaleCluster(val size: ScaleSize) {
  private val random = Random(7)

  val now: Instant = Instant.parse("2026-12-06T12:00:00Z")

  val namespaces: List<String> = (listOf("kube-system", "media", "monitoring", "argocd", "cert-manager", "rook-ceph") + List(size.namespaces) { "team-${it / 4}-${ENVS[it % 4]}" }).take(size.namespaces)

  val nodeNames: List<String> = List(size.nodes) { if (it < 3) "cp-${it + 1}" else "worker-${ZONES[it % ZONES.size]}-${it.toString().padStart(2, '0')}" }

  val nodes: List<KubeNode> =
    nodeNames.mapIndexed { i, name ->
      val ready = i % 29 != 7
      KubeNode(
        NodeMeta(name, buildMap { put("topology.kubernetes.io/zone", ZONES[i % ZONES.size]); put("kubernetes.io/hostname", name); if (i < 3) put("node-role.kubernetes.io/control-plane", "") }),
        NodeSpec(unschedulable = i % 31 == 11),
        NodeStatus(
          addresses = listOf(NodeAddress("InternalIP", "10.0.${i / 250}.${i % 250 + 1}"), NodeAddress("Hostname", name)),
          conditions =
            listOf(
              NodeCondition("MemoryPressure", "False", "2026-11-20T08:00:00Z"),
              NodeCondition("DiskPressure", "False", "2026-11-20T08:00:00Z"),
              NodeCondition("Ready", if (ready) "True" else "False", "2026-12-06T10:30:00Z"),
            ),
          nodeInfo = NodeSystemInfo("Talos (v1.14.7)", "v1.36.4"),
          allocatable = mapOf("cpu" to "15950m", "memory" to "64231524Ki", "pods" to "110"),
        ),
      )
    }

  /** How many Argo CD Applications [argoAppsJson] lists. */
  val argoApps: Int = size.pods / 10

  /** The list of Argo CD Applications as the API server sends it: each with the 40 resources it manages, ten past syncs, the result of the last one and who wrote each field. */
  val argoAppsJson: String by lazy {
    val resources = (1..40).joinToString(",") { """{"group":"apps","version":"v1","kind":"Deployment","namespace":"team-${it % 9}","name":"component-$it","status":"Synced","health":{"status":"Healthy"}}""" }
    val results = (1..40).joinToString(",") { """{"group":"apps","version":"v1","kind":"Deployment","namespace":"team-${it % 9}","name":"component-$it","status":"Synced","message":"deployment.apps/component-$it configured","hookPhase":"Running","syncPhase":"Sync"}""" }
    val fields = (1..120).joinToString(",") { """"f:field$it":{"f:nested":{},"f:other":{}}""" }
    val source = """{"repoURL":"https://git.example.com/platform/apps.git","path":"apps/x","targetRevision":"main"}"""
    val history = (1..10).joinToString(",") { """{"id":$it,"revision":"${"%040x".format(it)}","deployedAt":"2026-12-0${it % 6 + 1}T10:00:00Z","source":$source}""" }
    (0 until argoApps).joinToString(",", """{"apiVersion":"argoproj.io/v1alpha1","kind":"ApplicationList","metadata":{"resourceVersion":"1"},"items":[""", "]}") { i ->
      """{"apiVersion":"argoproj.io/v1alpha1","kind":"Application","metadata":{"name":"app-$i","namespace":"argocd","uid":"a-$i","managedFields":[{"manager":"argocd-controller","operation":"Update","fieldsType":"FieldsV1","fieldsV1":{$fields}}]},""" +
        """"spec":{"project":"default","source":$source,"destination":{"server":"https://kubernetes.default.svc","namespace":"team-${i % 9}"}},""" +
        """"status":{"sync":{"status":"Synced","revision":"${"%040x".format(i)}"},"health":{"status":"Healthy"},"reconciledAt":"2026-12-06T11:58:00Z","resources":[$resources],"history":[$history],""" +
        """"operationState":{"phase":"Succeeded","startedAt":"2026-12-06T10:00:00Z","finishedAt":"2026-12-06T10:00:09Z","syncResult":{"revision":"${"%040x".format(i)}","resources":[$results]}}}}"""
    }
  }

  /** A workload and the kind of ReplicaSet-like owner its pods name. */
  private class Workload(val kind: String, val namespace: String, val name: String) {
    val uid = "w-$kind-$namespace-$name"

    /** The pod template hash of a Deployment's two ReplicaSets, the current one and the one before. */
    fun hash(revision: Int) = "%08x".format(name.hashCode() + revision).take(8 + revision)
  }

  private val workloads: List<Workload> = buildList {
    repeat(this@ScaleCluster.size.deployments) { i -> add(Workload("Deployment", namespaces[i % namespaces.size], "${APPS[i % APPS.size]}-${SUFFIXES[(i / APPS.size) % SUFFIXES.size]}${if (i >= APPS.size * SUFFIXES.size) "-$i" else ""}")) }
    repeat((this@ScaleCluster.size.deployments / 7).coerceAtLeast(1)) { i -> add(Workload("StatefulSet", namespaces[(i * 3) % namespaces.size], "${STATEFUL[i % STATEFUL.size]}-$i")) }
    repeat((this@ScaleCluster.size.deployments / 27).coerceAtLeast(1)) { i -> add(Workload("DaemonSet", namespaces[i % 3], DAEMONS[i % DAEMONS.size] + if (i >= DAEMONS.size) "-$i" else "")) }
    repeat((this@ScaleCluster.size.deployments * 3 / 4).coerceAtLeast(1)) { i -> add(Workload("Job", namespaces[(i * 5) % namespaces.size], "backup-${i / 5}-29${(400000 + i).toString()}")) }
  }

  /** The CronJob of each Job, as `ClusterData.jobRuns` reads it. */
  val cronJobs: Map<Pair<String, String>, String> = workloads.filter { it.kind == "Job" }.associate { (it.namespace to it.name) to it.name.substringBeforeLast('-') }

  private class PodLine(val namespace: String, val name: String, val node: String?, val status: String, val ready: String, val restarts: String, val ip: String?, val uid: String, val owner: Workload, val hash: String?)

  private val podLines: List<PodLine> =
    List(size.pods) { i ->
      val w = workloads[if (i % 10 == 9) workloads.size - 1 - (i / 10) % (workloads.size / 3 + 1) else i % (size.deployments + size.deployments / 7)]
      val hash = if (w.kind == "Deployment") w.hash(i % 2) else null
      val name =
        when (w.kind) {
          "Deployment" -> "${w.name}-$hash-${word(5)}"
          "StatefulSet" -> "${w.name}-${i % 5}"
          else -> "${w.name}-${word(5)}"
        }
      // A failing workload fails with all its pods, as a bad image or a bad config does.
      val roll = (w.name.hashCode() and 0x7fffffff) % 100
      val status =
        when {
          w.kind == "Job" -> if (roll < 20) "Error" else "Completed"
          roll < 3 -> "CrashLoopBackOff"
          roll < 4 -> "ImagePullBackOff"
          roll < 5 -> "CreateContainerConfigError"
          roll < 6 -> "Pending"
          roll < 7 -> "Init:0/1"
          else -> "Running"
        }
      val containers = 1 + i % 3
      val ready = if (status == "Running" && i % 97 != 0) containers else 0
      val restarts = if (status == "CrashLoopBackOff") "${5 + i % 400} (${1 + i % 5}m${i % 60}s ago)" else if (i % 23 == 0) "${1 + i % 4} (${1 + i % 9}d${i % 24}h ago)" else "0"
      val scheduled = status != "Pending"
      PodLine(w.namespace, name, nodeNames[i % nodeNames.size].takeIf { scheduled }, status, "$ready/$containers", restarts, "10.42.${i / 250}.${i % 250 + 1}".takeIf { scheduled }, uid(), w, hash)
    }

  /** The pod list as `GET /api/v1/pods?includeObject=Metadata` answers with a Table. */
  val podTableJson: String = buildString {
    append("""{"kind":"Table","apiVersion":"meta.k8s.io/v1","metadata":{"resourceVersion":"88123456"},"columnDefinitions":[""")
    append(
      listOf("Name", "Ready", "Status", "Restarts", "Age", "IP", "Node", "Nominated Node", "Readiness Gates").joinToString(",") {
        """{"name":"$it","type":"string","format":"${if (it == "Name") "name" else ""}","description":"${it} of the pod, as kubectl prints it in its column.","priority":${if (it.length > 8) 1 else 0}}"""
      }
    )
    append("""],"rows":[""")
    podLines.forEachIndexed { i, p ->
      if (i > 0) append(',')
      val owner =
        when (p.owner.kind) {
          "Deployment" -> """{"apiVersion":"apps/v1","kind":"ReplicaSet","name":"${p.owner.name}-${p.hash}","uid":"rs-${p.owner.uid}-${p.hash}","controller":true,"blockOwnerDeletion":true}"""
          else -> """{"apiVersion":"${if (p.owner.kind == "Job") "batch/v1" else "apps/v1"}","kind":"${p.owner.kind}","name":"${p.owner.name}","uid":"${p.owner.uid}","controller":true,"blockOwnerDeletion":true}"""
        }
      val labels = buildString {
        append(""""app.kubernetes.io/name":"${p.owner.name}","app.kubernetes.io/instance":"${p.owner.name}","app.kubernetes.io/managed-by":"Helm","helm.sh/chart":"${p.owner.name}-1.${i % 20}.${i % 7}"""")
        if (p.hash != null) append(""","pod-template-hash":"${p.hash}"""")
      }
      append("""{"cells":["${p.name}","${p.ready}","${p.status}","${p.restarts}","${1 + i % 90}d","${p.ip ?: "<none>"}","${p.node ?: "<none>"}","<none>","<none>"],"object":{"kind":"PartialObjectMetadata","apiVersion":"meta.k8s.io/v1","metadata":{""")
      append(""""name":"${p.name}","generateName":"${p.name.substringBeforeLast('-')}-","namespace":"${p.namespace}","uid":"${p.uid}","resourceVersion":"${80000000 + i}","creationTimestamp":"2026-11-${(1 + i % 28).toString().padStart(2, '0')}T08:${(i % 60).toString().padStart(2, '0')}:00Z",""")
      append(""""labels":{$labels},"annotations":{"checksum/config":"${hex(64)}","kubectl.kubernetes.io/default-container":"app","prometheus.io/scrape":"true","prometheus.io/port":"8080"},""")
      append(""""ownerReferences":[$owner],""")
      // What makes the real answer heavy: the fields each manager set, which Lookout never reads.
      append(""""managedFields":[{"manager":"kube-controller-manager","operation":"Update","apiVersion":"v1","time":"2026-11-20T08:00:00Z","fieldsType":"FieldsV1","fieldsV1":{"f:metadata":{"f:annotations":{".":{},"f:checksum/config":{},"f:prometheus.io/port":{},"f:prometheus.io/scrape":{}},"f:generateName":{},"f:labels":{".":{},"f:app.kubernetes.io/instance":{},"f:app.kubernetes.io/name":{},"f:pod-template-hash":{}},"f:ownerReferences":{".":{},"k:{\"uid\":\"${p.uid}\"}":{}}},"f:spec":{"f:containers":{"k:{\"name\":\"app\"}":{".":{},"f:image":{},"f:imagePullPolicy":{},"f:name":{},"f:ports":{".":{},"k:{\"containerPort\":8080,\"protocol\":\"TCP\"}":{".":{},"f:containerPort":{},"f:name":{},"f:protocol":{}}},"f:resources":{".":{},"f:limits":{".":{},"f:memory":{}},"f:requests":{".":{},"f:cpu":{},"f:memory":{}}},"f:terminationMessagePath":{},"f:terminationMessagePolicy":{}}},"f:dnsPolicy":{},"f:enableServiceLinks":{},"f:restartPolicy":{},"f:schedulerName":{},"f:securityContext":{},"f:terminationGracePeriodSeconds":{}}}},""")
      append("""{"manager":"kubelet","operation":"Update","apiVersion":"v1","time":"2026-11-20T08:00:09Z","fieldsType":"FieldsV1","fieldsV1":{"f:status":{"f:conditions":{"k:{\"type\":\"ContainersReady\"}":{".":{},"f:lastProbeTime":{},"f:lastTransitionTime":{},"f:status":{},"f:type":{}},"k:{\"type\":\"Initialized\"}":{".":{},"f:lastProbeTime":{},"f:lastTransitionTime":{},"f:status":{},"f:type":{}},"k:{\"type\":\"Ready\"}":{".":{},"f:lastProbeTime":{},"f:lastTransitionTime":{},"f:status":{},"f:type":{}}},"f:containerStatuses":{},"f:hostIP":{},"f:phase":{},"f:podIP":{},"f:podIPs":{".":{},"k:{\"ip\":\"${p.ip ?: "10.42.0.1"}\"}":{".":{},"f:ip":{}}},"f:startTime":{}}},"subresource":"status"}]}}}""")
    }
    append("]}")
  }

  /** The metadata of every indexed kind but pods, as `ClusterData.metadata` holds it. */
  val others: List<IndexedObject> = buildList {
    fun labels(app: String) = mapOf("app.kubernetes.io/name" to app, "app.kubernetes.io/instance" to app, "app.kubernetes.io/managed-by" to "Helm")
    namespaces.forEach { add(IndexedObject("Namespace", null, it, mapOf("kubernetes.io/metadata.name" to it))) }
    nodeNames.forEach { add(IndexedObject("Node", null, it, mapOf("kubernetes.io/hostname" to it))) }
    workloads.forEach { w ->
      val cron = if (w.kind == "Job") listOf("cron-${w.name.substringBeforeLast('-')}") else emptyList()
      add(IndexedObject(w.kind, w.namespace, w.name, labels(w.name), uid = w.uid, owners = cron))
      // What `of:` follows from a Deployment to its pods.
      if (w.kind == "Deployment") repeat(2) { add(IndexedObject("ReplicaSet", w.namespace, "${w.name}-${w.hash(it)}", labels(w.name), uid = "rs-${w.uid}-${w.hash(it)}", owners = listOf(w.uid))) }
      if (w.kind == "Deployment" || w.kind == "StatefulSet") {
        add(IndexedObject("Service", w.namespace, w.name, labels(w.name)))
        add(IndexedObject("ConfigMap", w.namespace, "${w.name}-config", labels(w.name)))
        add(IndexedObject("ConfigMap", w.namespace, "${w.name}-env", labels(w.name)))
        add(IndexedObject("Secret", w.namespace, "${w.name}-secrets", labels(w.name)))
        add(IndexedObject("Secret", w.namespace, "sh.helm.release.v1.${w.name}.v${1 + w.name.length % 9}", mapOf("owner" to "helm", "name" to w.name)))
      }
      if (w.kind == "StatefulSet") repeat(3) { add(IndexedObject("PersistentVolumeClaim", w.namespace, "data-${w.name}-$it", labels(w.name))) }
      if (w.kind == "Deployment" && w.name.length % 2 == 0) add(IndexedObject("Ingress", w.namespace, w.name, labels(w.name)))
      if (w.kind == "Deployment" && w.name.length % 8 == 1) add(IndexedObject("HTTPRoute", w.namespace, w.name, labels(w.name)))
    }
    cronJobs.values.distinct().forEach { add(IndexedObject("CronJob", namespaces[it.length % namespaces.size], it, uid = "cron-$it")) }
    namespaces.forEach { ns ->
      add(IndexedObject("ConfigMap", ns, "kube-root-ca.crt"))
      add(IndexedObject("Secret", ns, "registry-credentials"))
    }
  }

  val nodeAddresses: Map<String, List<String>> = nodes.associate { n -> n.metadata.name to n.status.addresses.map { it.address } }

  /** Events of the last day: a third are warnings, and most say again what an earlier one said. */
  val events: List<KubeEvent> =
    List(size.events) { i ->
      val pod = podLines[(i * 7) % (podLines.size / 3 + 1)]
      val warning = i % 3 == 0
      val reason = if (warning) WARNINGS[(i / 3) % WARNINGS.size] else NORMALS[i % NORMALS.size]
      // Spread over 24 hours, newest last as the API lists them.
      val last = now.minusSeconds(86_400L - i * 86_400L / size.events)
      KubeEvent(
        metadata = ObjectMeta("${pod.name}.${hex(16)}", pod.namespace, uid(), (70000000 + i).toString(), last.minusSeconds(3600).toString()),
        involvedObject = ObjectReference("Pod", pod.name, pod.namespace, pod.uid),
        reason = reason,
        message = "$reason: container app in pod ${pod.name} on ${pod.node ?: "no node"} (attempt ${i % 40})",
        type = if (warning) "Warning" else "Normal",
        count = 1 + i % 12,
        firstTimestamp = last.minusSeconds(3600).toString(),
        lastTimestamp = last.toString(),
      )
    }

  /** Every kind the cluster serves: the built-in ones and [ScaleSize.crdKinds] custom ones. */
  val catalog: ApiCatalog =
    ApiCatalog(
      (ResourceTypes.searchable + ResourceTypes.forKind("ReplicaSet")!!).map { ApiKind(it, it.kind.lowercase(), emptyList()) } +
        List(size.crdKinds) { i ->
          val group = GROUPS[i % GROUPS.size]
          val kind = if (i == 0) "Certificate" else CRD_WORDS[i % CRD_WORDS.size] + CRD_NOUNS[(i / CRD_WORDS.size) % CRD_NOUNS.size] + if (i >= CRD_WORDS.size * CRD_NOUNS.size) "V$i" else ""
          ApiKind(ResourceType(kind, group, "v1", kind.lowercase() + "s", namespaced = i % 6 != 0), kind.lowercase(), if (i % 4 == 0) listOf(kind.take(2).lowercase() + i) else emptyList())
        }
    )

  /** The custom kind a query names, and its objects as `ClusterData.objectsOf` reads them. */
  val customKind: ApiKind = catalog.kinds.first { it.kind == "Certificate" }

  val customObjects: List<IndexedObject> =
    List(size.customObjects) { i -> IndexedObject("Certificate", namespaces[i % namespaces.size], "${APPS[i % APPS.size]}-${SUFFIXES[(i / APPS.size) % SUFFIXES.size]}-tls-$i", mapOf("app.kubernetes.io/name" to APPS[i % APPS.size]), group = "cert-manager.io") }

  /** A container log as the API sends it with timestamps: mostly JSON lines, some plain text. */
  val logLines: List<String> =
    List(size.logLines) { i ->
      val stamp = now.minusMillis((size.logLines - i) * 20L).toString()
      val level = if (i % 41 == 0) "error" else if (i % 13 == 0) "warn" else "info"
      when (i % 10) {
        0 -> "$stamp starting worker ${i % 16} for queue ${APPS[i % APPS.size]}"
        1 -> "$stamp level=$level msg=\"reconciled object\" controller=${APPS[i % APPS.size]} name=${word(8)} duration=${i % 900}ms"
        else -> """$stamp {"level":"$level","ts":"$stamp","logger":"controller.${APPS[i % APPS.size]}","msg":"${if (level == "error") "failed to sync" else "synced"} object ${word(10)}","namespace":"${namespaces[i % namespaces.size]}","attempt":${i % 7},"duration_ms":${i % 1500},"trace_id":"${hex(32)}"}"""
      }
    }

  private fun hex(n: Int) = buildString { repeat(n) { append("0123456789abcdef"[random.nextInt(16)]) } }

  private fun word(n: Int) = buildString { repeat(n) { append("bcdfghjklmnpqrstvwxz2456789"[random.nextInt(27)]) } }

  private fun uid() = "${hex(8)}-${hex(4)}-${hex(4)}-${hex(4)}-${hex(12)}"

  private companion object {
    val ENVS = listOf("prod", "staging", "dev", "preview")
    val ZONES = listOf("par-1", "par-2", "ams-1", "waw-1", "fra-1")
    val APPS =
      listOf(
        "kube-api-gateway", "kube-state-metrics", "kubelet-csr-approver", "checkout", "catalog", "payments", "search-api", "media-server", "transcoder", "thumbnailer",
        "auth", "accounts", "billing", "notifications", "mailer", "scheduler", "ingest", "exporter", "grafana", "loki", "tempo", "vmagent", "vmselect", "vminsert",
        "argocd-server", "argocd-repo-server", "cert-manager", "external-dns", "ingress-nginx", "redis", "kafka-ui", "frontend", "backoffice", "reports", "recommender",
        "pricing", "inventory", "shipping", "webhooks", "kured",
      )
    val SUFFIXES = listOf("api", "worker", "web", "cron", "canary", "internal", "public", "v2", "blue", "green")
    val STATEFUL = listOf("postgres", "redis", "kafka", "zookeeper", "elasticsearch", "minio", "vmstorage", "etcd-backup")
    val DAEMONS = listOf("cilium", "kube-proxy", "node-exporter", "promtail", "csi-rbdplugin")
    val WARNINGS = listOf("BackOff", "Failed", "Unhealthy", "FailedScheduling", "FailedMount", "ProbeWarning")
    val NORMALS = listOf("Pulled", "Created", "Started", "Scheduled", "Killing", "SuccessfulCreate", "ScalingReplicaSet")
    val GROUPS =
      List(40) { listOf("cert-manager.io", "argoproj.io", "ceph.rook.io", "postgresql.cnpg.io", "gateway.networking.k8s.io", "operator.victoriametrics.com", "monitoring.coreos.com", "cilium.io")[it % 8].let { g -> if (it < 8) g else "x${it / 8}.$g" } }
    val CRD_WORDS = listOf("Cluster", "Backup", "Scheduled", "Object", "Network", "Volume", "Alert", "Service", "Gateway", "Bucket", "Pool", "Policy", "Issuer", "Route", "Config", "Kube")
    val CRD_NOUNS = listOf("Policy", "Rule", "Store", "Claim", "Request", "Set", "Monitor", "Binding", "Template", "Snapshot", "Replica", "Group", "Scrape", "Class", "Export", "Import", "Peer", "Pool", "Tunnel", "Endpoint")
  }
}
