package casa.nerds.lookout.kube

import casa.nerds.lookout.integrations.ArgoApp
import casa.nerds.lookout.integrations.ArgoProjects
import casa.nerds.lookout.integrations.ArgoSets
import casa.nerds.lookout.integrations.AutoscalingPages
import casa.nerds.lookout.integrations.CephCluster
import casa.nerds.lookout.integrations.CephPoolKind
import casa.nerds.lookout.integrations.CephPools
import casa.nerds.lookout.integrations.CertManagerPages
import casa.nerds.lookout.integrations.CloudNativePgPages
import casa.nerds.lookout.integrations.FluxPages
import casa.nerds.lookout.integrations.IntegrationModules
import casa.nerds.lookout.integrations.Karpenter
import casa.nerds.lookout.integrations.KarpenterModule
import casa.nerds.lookout.integrations.KopiurPages
import casa.nerds.lookout.integrations.Monitoring
import casa.nerds.lookout.integrations.MonitoringContext
import casa.nerds.lookout.integrations.MonitoringPages
import casa.nerds.lookout.integrations.ScrapeReport
import casa.nerds.lookout.integrations.VeleroPages
import casa.nerds.lookout.integrations.Vpas
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/**
 * A CRD that gains fields within a version Lookout knows: every designed page and model reads
 * the object as it did before. Each object gets an unknown field in every map it holds, a
 * scalar and an object, so a page that walks a map's entries would show them.
 */
class UnknownFieldsTest {

  private val now = Instant.parse("2026-12-05T12:00:00Z")

  private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

  /** Maps whose entries are data, which a page lists as they are: a new field of the CRD never lands in them. */
  private val dataMaps = setOf("labels", "annotations", "parameters", "instancesStatus", "matchLabels", "limits", "resources", "capacity", "allocatable", "requests", "tags", "namespaceMapping", "config")

  private fun withExtras(e: JsonElement): JsonElement =
    when (e) {
      is JsonObject ->
        JsonObject(e.mapValues { (k, v) -> if (k in dataMaps) v else withExtras(v) } + mapOf("lookoutNewField" to JsonPrimitive("x"), "lookoutNewBlock" to JsonObject(mapOf("a" to JsonPrimitive(1)))))
      is JsonArray -> JsonArray(e.map(::withExtras))
      else -> e
    }

  private fun extended(obj: JsonObject): JsonObject = withExtras(obj).jsonObject

  private fun samePage(group: String, kind: String, text: String) {
    val obj = json(text)
    val extra = extended(obj)
    assertNotEquals(obj, extra)
    fun page(of: JsonObject) = if (group == GatewayPages.GROUP) GatewayPages.of(kind, of) else IntegrationModules.page(group, kind, of, now)
    assertNotNull("$group $kind", page(obj))
    assertEquals("$group $kind", page(obj), page(extra))
  }

  @Test
  fun certManagerPages() {
    samePage(
      CertManagerPages.GROUP,
      "Certificate",
      """{"metadata":{"namespace":"media","name":"tv","creationTimestamp":"2026-01-01T00:00:00Z"},
      "spec":{"secretName":"tv-tls","dnsNames":["tv.lab"],"issuerRef":{"name":"le","kind":"ClusterIssuer"}},
      "status":{"notAfter":"2027-02-05T12:00:00Z","renewalTime":"2027-01-06T12:00:00Z","conditions":[{"type":"Ready","status":"True"}]}}""",
    )
    samePage(CertManagerPages.GROUP, "ClusterIssuer", """{"metadata":{"name":"le"},"spec":{"acme":{"server":"https://acme","email":"a@b"}},"status":{"conditions":[{"type":"Ready","status":"True"}]}}""")
  }

  @Test
  fun cloudNativePgPages() {
    samePage(
      CloudNativePgPages.GROUP,
      "Cluster",
      """{"metadata":{"namespace":"media","name":"pg","creationTimestamp":"2026-01-01T00:00:00Z"},"spec":{"instances":2,"storage":{"size":"20Gi"}},
      "status":{"phase":"Cluster in healthy state","instances":2,"readyInstances":2,"currentPrimary":"pg-1","targetPrimary":"pg-1","instancesStatus":{"healthy":["pg-1","pg-2"]}}}""",
    )
    samePage(CloudNativePgPages.GROUP, "Backup", """{"metadata":{"namespace":"media","name":"b1","creationTimestamp":"2026-01-01T00:00:00Z"},"spec":{"cluster":{"name":"pg"}},"status":{"phase":"completed"}}""")
  }

  @Test
  fun gatewayApiPages() {
    samePage(
      GatewayPages.GROUP,
      "Gateway",
      """{"metadata":{"namespace":"edge","name":"main"},"spec":{"gatewayClassName":"cilium","listeners":[{"name":"https","port":443,"protocol":"HTTPS","hostname":"*.lab"}]},
      "status":{"conditions":[{"type":"Programmed","status":"True"}],"listeners":[{"name":"https","attachedRoutes":2,"conditions":[{"type":"Programmed","status":"True"}]}]}}""",
    )
    samePage(
      GatewayPages.GROUP,
      "HTTPRoute",
      """{"metadata":{"namespace":"media"},"spec":{"hostnames":["tv.lab"],"parentRefs":[{"name":"main","namespace":"edge"}],"rules":[{"matches":[{"path":{"value":"/"}}],"backendRefs":[{"name":"jellyfin","port":8096}]}]},
      "status":{"parents":[{"parentRef":{"name":"main","namespace":"edge"},"conditions":[{"type":"Accepted","status":"True"}]}]}}""",
    )
    // The objects read from kind with the experimental channel v1.7.0 (GatewayPagesTest).
    for ((kind, file) in listOf("GRPCRoute" to "grpcroute", "TLSRoute" to "tlsroute", "TCPRoute" to "tcproute", "UDPRoute" to "udproute", "ReferenceGrant" to "referencegrant", "Gateway" to "gateway")) {
      samePage(GatewayPages.GROUP, kind, fixture(file))
    }
  }

  @Test
  fun endpointSlicePage() {
    val slice = ((json(fixture("endpointslices-web"))["items"] as JsonArray)[0] as JsonObject)
    assertEquals(EndpointSlices.page(slice), EndpointSlices.page(extended(slice)))
  }

  private fun fixture(name: String) = javaClass.getResource("/gateway/$name.json")!!.readText()

  @Test
  fun operatorPages() {
    samePage(Monitoring.VM, "VMSingle", """{"metadata":{"namespace":"monitoring","name":"main"},"spec":{"retentionPeriod":"6"},"status":{"updateStatus":"operational"}}""")
    samePage(Monitoring.PROMETHEUS, "PrometheusRule", """{"spec":{"groups":[{"name":"apps","rules":[{"alert":"Down","expr":"up == 0","for":"5m"}]}]}}""")
  }

  @Test
  fun fluxPages() {
    samePage(
      FluxPages.KUSTOMIZE,
      "Kustomization",
      """{"metadata":{"namespace":"flux-system"},"spec":{"path":"./apps","interval":"10m","sourceRef":{"kind":"GitRepository","name":"homelab"}},
      "status":{"lastAppliedRevision":"main@sha1:4be1a7f","conditions":[{"type":"Ready","status":"True"}]}}""",
    )
    samePage(
      FluxPages.HELM,
      "HelmRelease",
      """{"metadata":{"namespace":"media"},"spec":{"chart":{"spec":{"chart":"jellyfin","sourceRef":{"kind":"HelmRepository","name":"charts"}}}},
      "status":{"history":[{"name":"jellyfin","version":7,"chartVersion":"2.3.1"}],"conditions":[{"type":"Ready","status":"True"}]}}""",
    )
  }

  @Test
  fun argoApplication() {
    val text =
      """{"metadata":{"name":"media","namespace":"argocd"},"spec":{"project":"default","source":{"repoURL":"https://git","path":"apps"}},
      "status":{"sync":{"status":"Synced","revision":"abc"},"health":{"status":"Healthy"},"resources":[{"kind":"Deployment","name":"web","status":"Synced"}]}}"""
    val decode = { o: JsonObject -> KubeClient.json.decodeFromJsonElement(ArgoApp.serializer(), o) }
    assertEquals(decode(json(text)), decode(extended(json(text))))
  }

  @Test
  fun argoApplicationSet() {
    samePage(
      ArgoSets.GROUP,
      ArgoSets.KIND,
      """{"metadata":{"name":"tenants","namespace":"argocd"},"spec":{"generators":[{"matrix":{"generators":[{"git":{"repoURL":"https://git"}},{"clusters":{}}]}}],
      "template":{"spec":{"project":"default"}}},"status":{"conditions":[{"type":"ResourcesUpToDate","status":"True"}]}}""",
    )
  }

  @Test
  fun argoAppProject() {
    val text =
      """{"apiVersion":"argoproj.io/v1alpha1","kind":"AppProject","metadata":{"name":"tenants","namespace":"argocd"},
      "spec":{"description":"Teams","sourceRepos":["*"],"sourceNamespaces":["team-*"],"destinations":[{"server":"*","namespace":"team-*"}],
      "clusterResourceWhitelist":[{"group":"","kind":"Namespace"}],"namespaceResourceBlacklist":[{"group":"networking.k8s.io","kind":"NetworkPolicy"}],
      "roles":[{"name":"ci","policies":["p, proj:tenants:ci, applications, sync, tenants/*, allow"],"groups":["ci"],"jwtTokens":[{"iat":1765000000}]}],
      "syncWindows":[{"kind":"deny","schedule":"0 22 * * *","duration":"1h","applications":["*"],"manualSync":true}],
      "orphanedResources":{"warn":true,"ignore":[{"kind":"ConfigMap"}]},"signatureKeys":[{"keyID":"4AEE18F83AFDEB23"}]}}"""
    samePage(ArgoProjects.GROUP, ArgoProjects.KIND, text)
    assertEquals(ArgoProjects.view(json(text)), ArgoProjects.view(extended(json(text))))
  }

  @Test
  fun rookCeph() {
    val pool =
      json(
        """{"metadata":{"namespace":"rook-ceph","name":"fast"},"spec":{"failureDomain":"host","replicated":{"size":3}},
        "status":{"phase":"Ready","conditions":[{"type":"Ready","status":"True"}]}}"""
      )
    assertEquals(CephPools.page(CephPoolKind.BLOCK, pool), CephPools.page(CephPoolKind.BLOCK, extended(pool)))
    assertEquals(CephPools.row(CephPoolKind.BLOCK, pool), CephPools.row(CephPoolKind.BLOCK, extended(pool)))
    val cluster = json("""{"metadata":{"name":"rook-ceph","namespace":"rook-ceph"},"status":{"phase":"Ready","ceph":{"health":"HEALTH_OK"}}}""")
    val decode = { o: JsonObject -> KubeClient.json.decodeFromJsonElement(CephCluster.serializer(), o) }
    assertEquals(decode(cluster), decode(extended(cluster)))
  }

  @Test
  fun veleroPages() {
    fun fixture(plural: String) = (json(javaClass.getResource("/velero/$plural.json")!!.readText())["items"] as JsonArray).map { it.toString() }
    for (backup in fixture("backups")) samePage(VeleroPages.GROUP, "Backup", backup)
    for (restore in fixture("restores")) samePage(VeleroPages.GROUP, "Restore", restore)
    for (schedule in fixture("schedules")) samePage(VeleroPages.GROUP, "Schedule", schedule)
    for (location in fixture("backupstoragelocations")) samePage(VeleroPages.GROUP, "BackupStorageLocation", location)
    for (location in fixture("volumesnapshotlocations")) samePage(VeleroPages.GROUP, "VolumeSnapshotLocation", location)
    for (repository in fixture("backuprepositories")) samePage(VeleroPages.GROUP, "BackupRepository", repository)
    for (volume in fixture("podvolumebackups")) samePage(VeleroPages.GROUP, "PodVolumeBackup", volume)
    for (volume in fixture("podvolumerestores")) samePage(VeleroPages.GROUP, "PodVolumeRestore", volume)
    samePage(
      VeleroPages.GROUP,
      "DataUpload",
      """{"metadata":{"name":"b-xk2","namespace":"velero","labels":{"velero.io/backup-name":"b"}},"spec":{"sourcePVC":"library","sourceNamespace":"media","snapshotType":"CSI"},
      "status":{"phase":"InProgress","node":"worker-1","progress":{"bytesDone":1,"totalBytes":4}}}""",
    )
    samePage(
      VeleroPages.GROUP,
      "Schedule",
      """{"metadata":{"name":"s","namespace":"velero","creationTimestamp":"2026-12-01T00:00:00Z"},"spec":{"schedule":"0 2 * * *","template":{"labelSelector":{"matchLabels":{"app":"x"}},"includedNamespaces":["a"]}},"status":{"phase":"Enabled","lastBackup":"2026-12-05T02:00:00Z"}}""",
    )
  }

  @Test
  fun kopiurPages() {
    fun fixture(plural: String) = (json(javaClass.getResource("/kopiur/$plural.json")!!.readText())["items"] as JsonArray).map { it.toString() }
    val kinds =
      mapOf(
        "snapshotschedules" to "SnapshotSchedule", "snapshotpolicies" to "SnapshotPolicy", "snapshots" to "Snapshot", "restores" to "Restore", "repositories" to "Repository",
        "clusterrepositories" to "ClusterRepository", "maintenances" to "Maintenance", "repositoryreplications" to "RepositoryReplication", "snapshotreplications" to "SnapshotReplication",
      )
    for ((plural, kind) in kinds) for (obj in fixture(plural)) samePage(KopiurPages.GROUP, kind, obj)
  }

  private fun fixtures(name: String): List<JsonObject> = (json(javaClass.getResource("/autoscalers/$name")!!.readText())["items"] as JsonArray).map { it.jsonObject }

  @Test
  fun karpenterPages() {
    val claims = fixtures("nodeclaims.json")
    for (pool in fixtures("nodepools.json")) {
      val extra = extended(pool)
      assertNotEquals(pool, extra)
      assertEquals(Karpenter.nodePool(pool, claims, now), Karpenter.nodePool(extra, claims.map(::extended), now))
    }
    assertEquals(KarpenterModule.ofPools(fixtures("nodepools.json")), KarpenterModule.ofPools(fixtures("nodepools.json").map(::extended)))
    assertEquals(KarpenterModule.ofClaims(claims, now), KarpenterModule.ofClaims(claims.map(::extended), now))
    for (claim in claims) samePage(Karpenter.GROUP, "NodeClaim", claim.toString())
    for (nodeClass in fixtures("ec2nodeclasses.json")) samePage(Karpenter.AWS, "EC2NodeClass", nodeClass.toString())
    samePage(
      Karpenter.AZURE,
      "AKSNodeClass",
      """{"metadata":{"name":"default"},"spec":{"imageFamily":"Ubuntu2204","osDiskSizeGB":128,"vnetSubnetID":"/subscriptions/x/subnets/nodes"},
      "status":{"kubernetesVersion":"1.34.1","images":[{"id":"/CommunityGalleries/AKSUbuntu/images/2204gen2containerd/versions/202611.01.0"}],"conditions":[{"type":"Ready","status":"True"}]}}""",
    )
  }

  @Test
  fun clusterAutoscalerKinds() {
    samePage(AutoscalingPages.GROUP, "ProvisioningRequest", javaClass.getResource("/autoscalers/provisioningrequest.json")!!.readText())
    samePage(
      AutoscalingPages.GROUP,
      "CapacityBuffer",
      """{"metadata":{"namespace":"batch","name":"spare"},"spec":{"replicas":3,"podTemplateRef":{"name":"spare"}},
      "status":{"replicas":3,"conditions":[{"type":"ReadyForProvisioning","status":"True"}]}}""",
    )
  }

  @Test
  fun networkPolicies() {
    fun items(name: String) = (Json.parseToJsonElement(javaClass.getResource("/netpol/$name.json")!!.readText()).jsonObject["items"] as JsonArray).map { it as JsonObject }
    val pods = PodInfo.of(json(javaClass.getResource("/netpol/pods.json")!!.readText()))
    val namespaces = NetworkPolicyPages.namespaceLabels(json(javaClass.getResource("/netpol/namespaces.json")!!.readText()))
    listOf(
      Triple("kubernetes", NetworkPolicies.KUBERNETES, "NetworkPolicy"),
      Triple("cilium", NetworkPolicies.CILIUM, "CiliumNetworkPolicy"),
      Triple("cilium-clusterwide", NetworkPolicies.CILIUM, "CiliumClusterwideNetworkPolicy"),
      Triple("calico", NetworkPolicies.CALICO_CRD, "NetworkPolicy"),
      Triple("calico-global", NetworkPolicies.CALICO_CRD, "GlobalNetworkPolicy"),
    ).forEach { (file, group, kind) ->
      items(file).forEach { obj ->
        val page = { o: JsonObject -> NetworkPolicyPages.page(NetworkPolicies.read(group, kind, o)!!, Result.success(pods), namespaces) }
        assertEquals("$kind ${obj["metadata"]}", page(obj), page(extended(obj)))
      }
    }
  }

  @Test
  fun verticalPodAutoscaler() {
    fun text(name: String) = javaClass.getResource("/vpa/$name")!!.readText()
    val pods = KubeClient.json.decodeFromString(PodList.serializer(), text("pods.json")).items
    val hpas = (json(text("hpas.json"))["items"] as JsonArray).map { it.jsonObject }
    val api = json(text("vpa-api.json"))
    val apiPods = pods.filter { it.workload.name == "api" }
    assertEquals(Vpas.page(api, apiPods, hpas), Vpas.page(extended(api), apiPods, hpas))
    assertEquals(Vpas.row(api, apiPods, hpas), Vpas.row(extended(api), apiPods, hpas))
    val vpas = (json(text("vpa-list.json"))["items"] as JsonArray).map { it.jsonObject }
    val now = Instant.parse("2026-12-08T01:10:00Z")
    assertEquals(Vpas.oomKilled(vpas, pods, now), Vpas.oomKilled(vpas.map(::extended), pods, now))
  }

  /** The monitoring pages, on objects read from kind (see MonitoringPagesTest), each with what was read around it unchanged. */
  @Test
  fun monitoringPages() {
    fun fixture(name: String) = json(javaClass.getResource("/monitoring/$name.json")!!.readText())
    val ctx = MonitoringContext(picked = emptyList(), report = ScrapeReport(emptyList(), emptyList()))
    for ((group, name) in
      listOf(
        Monitoring.PROMETHEUS to "servicemonitor-web", Monitoring.PROMETHEUS to "podmonitor-shop-pods", Monitoring.PROMETHEUS to "probe-homepage", Monitoring.PROMETHEUS to "scrapeconfig-static-nodes",
        Monitoring.PROMETHEUS to "prometheus-main", Monitoring.PROMETHEUS to "prometheusagent-edge", Monitoring.PROMETHEUS to "alertmanager-main", Monitoring.PROMETHEUS to "thanosruler-main",
        Monitoring.PROMETHEUS to "alertmanagerconfig-team-web", Monitoring.VM to "vmservicescrape-vm-web", Monitoring.VM to "vmpodscrape-vm-shop-pods", Monitoring.VM to "vmnodescrape-kubelet",
        Monitoring.VM to "vmprobe-vm-homepage", Monitoring.VM to "vmscrapeconfig-vm-static-nodes", Monitoring.VM to "vmalertmanagerconfig-vm-team-web", Monitoring.VM to "vmauth-main", Monitoring.VM to "vmuser-grafana", Monitoring.VM to "vmalertmanager-main",
      )) {
      val obj = fixture(name)
      val kind = (obj["kind"] as JsonPrimitive).content
      val extra = extended(obj)
      assertNotEquals(obj, extra)
      assertEquals("$group $kind", MonitoringPages.of(group, kind, obj, ctx, now), MonitoringPages.of(group, kind, extra, ctx, now))
    }
  }
}
