package casa.nerds.lookout.demo

import casa.nerds.lookout.integrations.ArgoRolloutsModule
import casa.nerds.lookout.integrations.CertManagerModule
import casa.nerds.lookout.integrations.CrossplaneModule
import casa.nerds.lookout.integrations.Crossplane
import casa.nerds.lookout.integrations.GatewayApiModule
import casa.nerds.lookout.integrations.GatewayWord
import casa.nerds.lookout.integrations.Helm
import casa.nerds.lookout.integrations.HelmReads
import casa.nerds.lookout.integrations.Integration
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.integrations.Integrations
import casa.nerds.lookout.integrations.LogStore
import casa.nerds.lookout.integrations.LogSubject
import casa.nerds.lookout.integrations.PageObject
import casa.nerds.lookout.integrations.PolicyReportsModule
import casa.nerds.lookout.integrations.ServiceRef
import casa.nerds.lookout.kube.ApiCatalog
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.ClaimList
import casa.nerds.lookout.kube.Dra
import casa.nerds.lookout.kube.GatewayPages
import casa.nerds.lookout.kube.GatewayReads
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.PodLogs
import casa.nerds.lookout.kube.PodResources
import casa.nerds.lookout.kube.PodState
import casa.nerds.lookout.kube.ServedCertificate
import casa.nerds.lookout.kube.ServiceSelectors
import casa.nerds.lookout.kube.Severity
import casa.nerds.lookout.kube.VolumeStats
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.talos.FleetHealth
import casa.nerds.lookout.talos.GrpcException
import casa.nerds.lookout.talos.TalosCatalog
import casa.nerds.lookout.talos.TalosClient
import casa.nerds.lookout.talos.FileContent
import casa.nerds.lookout.talos.TalosPath
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import java.io.File
import java.time.Duration
import java.time.Instant
import java.util.Base64
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The data set the app ships (`assets/demo/cluster.json`) holds what the demo promises, and reads through the real client. */
class DemoDataSetTest {

  private fun asset(name: String) = listOf("src/main/assets/demo/$name", "app/src/main/assets/demo/$name").map(::File).first { it.exists() }

  private val data = asset("cluster.json").inputStream().use(DemoData::read)
  private val kube = KubeClient(DemoHttp.SERVER, DemoHttp.client(OkHttpClient()) { DemoApi(data) })
  private val talos = TalosClient(DemoHttp.talos(OkHttpClient()) { asset("talos.json").inputStream().use { DemoTalos.read(it) } })

  @Test
  fun holdsWhatTheTalosScreensReadOfEveryMachine() = runBlocking {
    val catalog = TalosCatalog.of(talos.list(TalosCatalog.DEFINITIONS_NAMESPACE, TalosCatalog.DEFINITIONS_TYPE, null))
    assertTrue(catalog.types.size > 50)
    val addresses = kube.listNodes().items.mapNotNull { it.address }
    assertEquals(6, addresses.size)
    for (address in addresses) {
      assertTrue(address, talos.node(address).version.orEmpty().startsWith("v1."))
      assertEquals(address, FleetHealth.RUNNING, (talos.get("runtime", FleetHealth.MACHINE_STATUS, FleetHealth.MACHINE_STATUS_ID, address)?.yamlSpec ?: "").lineSequence().first { it.startsWith("stage:") }.substringAfter(':').trim())
      assertTrue(address, talos.processes(address).isNotEmpty())
    }
    val control = kube.listNodes().items.first { it.isControlPlane }.address
    assertEquals(3, talos.etcdMembers(control).size)
    assertTrue(talos.open(control, "/etc/hosts") is TalosPath.File)
    assertTrue(((talos.open(control, "/usr/bin/containerd") as TalosPath.File).content) is FileContent.Binary)
    assertTrue(talos.open(control, "/etc") is TalosPath.Directory)
  }

  @Test
  fun aMachineTellsWhatFillsItsDisk() = runBlocking {
    val control = kube.listNodes().items.first { it.isControlPlane }.address
    val containers = talos.folderSize(control, "/var/lib/containerd")!!
    val all = talos.folderSize(control, "/var")!!
    assertTrue("$all of which $containers", containers in all / 2..<all)
  }

  @Test
  fun leavesOutTheTypesThatHoldKeys() = runBlocking {
    val control = kube.listNodes().items.first { it.isControlPlane }.address
    // The demo serves no type that holds secrets: a read of one is refused, not answered empty.
    assertTrue(runCatching { talos.list("controlplane", "Manifests.kubernetes.talos.dev", control) }.exceptionOrNull().let { it is GrpcException && it.code == 9 })
    val text = asset("talos.json").readText()
    val decoded = Regex("\"([A-Za-z0-9+/=]{8,})\"").findAll(text).joinToString("\n") { runCatching { String(Base64.getDecoder().decode(it.groupValues[1]), Charsets.ISO_8859_1) }.getOrDefault("") }
    for (secret in listOf("PRIVATE KEY", "token-secret")) assertTrue(secret, secret !in decoded)
  }

  @Test
  fun everyMachineTellsItsOwnFiguresNotTheHosts() {
    val cluster = kotlinx.serialization.json.Json.parseToJsonElement(asset("cluster.json").readText()).jsonObject
    for (node in cluster["lists"]!!.jsonObject["v1/nodes"]!!.jsonArray.map { it.jsonObject["status"]!!.jsonObject }) {
      assertEquals(node["allocatable"], node["capacity"])
      val info = node["nodeInfo"]!!.jsonObject
      assertTrue(info.toString(), info["kernelVersion"]!!.jsonPrimitive.content.endsWith("-talos") && "swap" !in info)
    }
    val machines = kotlinx.serialization.json.Json.parseToJsonElement(asset("talos.json").readText()).jsonObject
    assertEquals(emptyList<String>(), DemoHostFigures.leaks(machines, DemoHostFigures.shares(cluster), HostFacts(0, 0, emptySet(), "")))
  }

  @Test
  fun holdsTheMachinesAndTheWorkloadsOfAHomelab() = runBlocking {
    assertEquals(6, kube.listNodes().items.size)
    val namespaces = kube.raw("/api/v1/namespaces")["items"].let { it as kotlinx.serialization.json.JsonArray }.size
    assertTrue(namespaces >= 10)
    for (key in listOf("apps/v1/deployments", "apps/v1/statefulsets", "apps/v1/daemonsets", "batch/v1/jobs", "batch/v1/cronjobs", "v1/configmaps", "v1/persistentvolumeclaims", "v1/events")) {
      assertTrue(key, data.list(key).orEmpty().isNotEmpty())
    }
  }

  @Test
  fun linksTheServiceInFrontOfAWorkloadsPods() = runBlocking {
    val deployment = data.list("apps/v1/deployments").orEmpty().single { it["metadata"]!!.jsonObject["name"]!!.jsonPrimitive.content == "immich-server" }
    val labels = deployment["spec"]!!.jsonObject["template"]!!.jsonObject["metadata"]!!.jsonObject["labels"]!!.jsonObject.mapValues { it.value.jsonPrimitive.content }
    assertEquals(listOf("immich-server"), ServiceSelectors.matching(kube.serviceSelectors("media"), labels))
  }

  @Test
  fun whatAnArgoAppManagesNamesIt() {
    val managed = data.list("argoproj.io/v1alpha1/applications").orEmpty().sumOf { app -> (app["status"]!!.jsonObject["resources"] as? kotlinx.serialization.json.JsonArray).orEmpty().size }
    val tracked = data.listKeys.flatMap { data.list(it).orEmpty() }.mapNotNull { it["metadata"]!!.jsonObject["annotations"]?.jsonObject?.get("argocd.argoproj.io/tracking-id")?.jsonPrimitive?.content }
    assertTrue(managed > 30)
    assertEquals(managed, tracked.size)
    val workload = data.list("apps/v1/deployments").orEmpty().single { it["metadata"]!!.jsonObject["name"]!!.jsonPrimitive.content == "immich-machine-learning" }
    assertEquals("media:apps/Deployment:media/immich-machine-learning", workload["metadata"]!!.jsonObject["annotations"]!!.jsonObject["argocd.argoproj.io/tracking-id"]!!.jsonPrimitive.content)
  }

  @Test
  fun holdsTheProblemsNowShows() = runBlocking {
    val states = kube.podSummaries().groupBy { it.state }
    assertTrue(states[PodState.FAIL].orEmpty().any { it.name.startsWith("immich-machine-learning") })
    assertTrue(states[PodState.PENDING].orEmpty().any { it.name.startsWith("frigate") && it.unscheduled })
    assertTrue(data.list("v1/events").orEmpty().any { (it["type"] as? JsonPrimitive)?.content == "Warning" })
  }

  @Test
  fun holdsAVolumeFillingUpAndOneNearlyFull() = runBlocking {
    val claims = kube.get("/api/v1/persistentvolumeclaims", ClaimList.serializer()).items
    val use = VolumeStats.read(kube, kube.listNodes().items.map { it.metadata.name }, claims)
    assertEquals(emptyList<String>(), use.unread)
    val items = Attention.volumes(use).map { it as AttentionItem.VolumeFilling }
    assertEquals(listOf("pg-main-1" to Severity.FAIL, "immich-library" to Severity.WARN), items.map { it.name to it.severity })
    assertEquals(2, items.last().pods.size)
    // Every claim a running pod mounts reports its own size, not the host's disk.
    assertTrue(use.fills.values.none { it.shared })
    assertTrue(use.fills.size >= 15)
  }

  @Test
  fun servesTheKindsOfTheIntegrations() = runBlocking {
    val kinds = kube.discoverKinds().map { "${it.type.group}/${it.kind}" }.toSet()
    for (kind in listOf("argoproj.io/Application", "cert-manager.io/Certificate", "postgresql.cnpg.io/Cluster", "ceph.rook.io/CephCluster", "gateway.networking.k8s.io/HTTPRoute")) {
      assertTrue(kind, kind in kinds)
    }
    val am = Integration(IntegrationKind.ALERTMANAGER, raw(""), ServiceRef("monitoring", "alertmanager-operated", 9093))
    assertTrue(Integrations.alerts(kube, am).isNotEmpty())
  }

  @Test
  fun holdsACertificateThatIsNotRenewedAndTheChallengeThatSaysWhy() = runBlocking {
    val catalog = ApiCatalog(kube.discoverKinds())
    val read = CertManagerModule.read(kube) { group, kind -> catalog.version(group, kind) }
    // What the demo serves is moved to now.
    val said = "mqtt.lab.example.com, DNS-01: DNS record for \"mqtt.lab.example.com\" not yet propagated"
    assertEquals(listOf("mqtt" to "Renewal failed 9 times, expires in 2 d: $said"), CertManagerModule.problems(read, Instant.now()).map { it.name to it.message.en() })
  }

  @Test
  fun holdsRoutesOfEveryKindAndABackendNoGrantLetsIn() = runBlocking {
    val catalog = ApiCatalog(kube.discoverKinds())
    val versionOf: VersionOf = { group, kind -> catalog.version(group, kind) }
    suspend fun page(kind: String, namespace: String, name: String): KindPage {
      val type = catalog.find(kind, GatewayPages.GROUP)!!.type.let { it.copy(version = versionOf(it.group, kind)!!) }
      val obj = kube.raw(type.path(namespace, name))
      return GatewayPages.of(kind, obj, GatewayReads.related(kube, kind, obj, versionOf))!!
    }
    val gateway = page("Gateway", "gateway", "main")
    assertEquals("its certificate reads", listOf("*.lab.example.com" to true), gateway.lists.single { it.key == "tls" }.entries.map { it.title to it.ok })
    val routes = gateway.lists.last().entries
    assertEquals(mapOf("HTTPRoute" to 10, "GRPCRoute" to 1, "TLSRoute" to 1, "TCPRoute" to 2), routes.groupingBy { it.target!!.kind }.eachCount())
    assertTrue(page("GRPCRoute", "home", "frigate-detector").entries.single().look)
    assertTrue(page("TCPRoute", "gateway", "postgres").entries.none { it.look })
    assertEquals(listOf("postgres"), page("ReferenceGrant", "databases", "gateway-routes").lists.single().entries.map { it.title })
    val read = GatewayApiModule.read(kube, versionOf)
    assertEquals(1 to 11, read.gateways.size to read.routes.size)
    assertEquals(listOf("frigate-detector" to GatewayWord.UNRESOLVED), GatewayApiModule.problems(read, Instant.now()).map { it.name to it.trouble })
  }

  @Test
  fun holdsAppsPublishedThroughCrossplaneOneOfThemNotReady() = runBlocking {
    val catalog = ApiCatalog(kube.discoverKinds())
    val versionOf: VersionOf = { group, kind -> catalog.version(group, kind) }
    val now = Instant.now()
    val read = CrossplaneModule.read(kube, versionOf)
    val item = CrossplaneModule.problems(read, now).single()
    assertEquals(listOf("PublishedApp", "monitoring", "grafana"), listOf(item.kind, item.namespace, item.name))
    val apps = read.composites.single().second
    assertEquals(3, apps.size)
    assertEquals("the Objects of the composites are theirs to tell", listOf(Crossplane.OBJECT to 0), read.alone.map { (type, items) -> type.kind to items.size })
    for (app in apps) {
      val namespace = app["metadata"]!!.jsonObject["namespace"]!!.jsonPrimitive.content
      // What it is made of is there, and the route names the Object that applied it.
      val parts =
        Crossplane.parts(app).map { ref ->
          val type = catalog.find(ref.kind, ref.group)!!.type
          Crossplane.Part(ref, kube.raw(type.path(namespace, ref.name)))
        }
      val managed = Crossplane.managed(parts, { null }, now)
      assertEquals(setOf("Client", "HTTPRoute"), managed.owned.map { it.kind }.toSet())
      assertEquals(if (app === apps.last()) 1 else 0, managed.look)
      assertEquals(app === apps.last(), managed.told)
      val held = Crossplane.held(parts.first { it.ref.kind == Crossplane.OBJECT }.obj!!)!!
      val route = kube.raw("/apis/gateway.networking.k8s.io/v1/namespaces/$namespace/httproutes/${held.name}")
      assertEquals(parts.first { it.ref.kind == Crossplane.OBJECT }.ref.name, Crossplane.objectOf(route))
    }
  }

  @Test
  fun aPodHoldsAGpuOfItsMachineThroughAClaim() {
    fun list(plural: String) = data.list("${Dra.GROUP}/v1/$plural").orEmpty()
    val pod = data.list("v1/pods").orEmpty().single { it["metadata"]!!.jsonObject["name"]!!.jsonPrimitive.content.startsWith("jellyfin-") }
    val node = pod["spec"]!!.jsonObject["nodeName"]!!.jsonPrimitive.content
    fun of(machine: String) = list("resourceslices").filter { it["spec"]!!.jsonObject["nodeName"]!!.jsonPrimitive.content == machine }
    val held = Dra.pod(pod, list("resourceclaims"), of(node)).single()
    assertEquals(listOf("gpu-0"), held.devices.map { it.title })
    val offered = Dra.node(of(node), list("resourceclaims")).single()
    assertEquals(1 to 2, offered.held to offered.of)
    assertTrue(Dra.node(of("worker-3"), list("resourceclaims")).single().look)
  }

  @Test
  fun aWorkloadHasItsPolicyReportAndEachLineOpensAPolicy() = runBlocking {
    val catalog = ApiCatalog(kube.discoverKinds())
    val versionOf: VersionOf = { group, kind -> catalog.version(group, kind) }
    suspend fun checks(namespace: String, name: String) =
      PageObject("apps", "Deployment", namespace, name, listOf(Integration(IntegrationKind.POLICY_REPORTS, raw("")))) { kube.raw("/apis/apps/v1/namespaces/$namespace/deployments/$name") }
        .let { PolicyReportsModule.about(it, kube, versionOf)!! }
    val broken = checks("home", "frigate")
    assertEquals("Policy checks · 3 pass · checked 1 min ago", broken.title.en())
    assertEquals(listOf("require-pod-probes" to false, "require-run-as-nonroot" to null), broken.entries.map { it.title to it.ok })
    for (entry in broken.entries) entry.target!!.let { policy -> kube.raw(catalog.find(policy.kind, policy.group)!!.type.path(null, policy.name)) }
    val followed = checks("media", "immich-machine-learning")
    assertEquals(0, followed.entries.size)
    assertEquals("5 pass · checked 1 min ago", followed.empty?.en())
  }

  @Test
  fun aRolloutWaitsForAPersonBetweenItsTwoVersions() = runBlocking {
    val catalog = ApiCatalog(kube.discoverKinds())
    val versionOf: VersionOf = { group, kind -> catalog.version(group, kind) }
    val now = Instant.now()
    val rollout = ArgoRolloutsModule.read(kube, versionOf).single()
    assertEquals(listOf("home/notifier: Step 2 of 2 · 50% to the new version"), ArgoRolloutsModule.problems(listOf(rollout), now).map { "${it.namespace}/${it.name}: ${it.message.en()}" })
    suspend fun of(kind: String, name: String) = catalog.find(kind, "argoproj.io")!!.type.let { type -> PageObject(type.group, kind, "home", name) { kube.raw(type.path("home", name)) } }
    val page = ArgoRolloutsModule.page(of("Rollout", "notifier"), kube, versionOf)!!
    assertEquals("a version is a ReplicaSet, with its one pod", 2 to 2, page.entries.size to page.pods.orEmpty().size)
    val run = page.lists.single { it.key == "analyses" }.entries.single().target!!
    assertEquals("nothing of the run is hidden", emptyList<List<String>>(), ArgoRolloutsModule.credentials("argoproj.io", run.kind, of(run.kind, run.name).json()))
    assertTrue(ArgoRolloutsModule.page("argoproj.io", run.kind, of(run.kind, run.name).json(), now)!!.health != PageHealth.FAIL)
  }

  @Test
  fun theCertificateOfTheGatewayEndsWhenCertManagerSaysSo() = runBlocking {
    val secret = kube.raw("/api/v1/namespaces/gateway/secrets/lab-wildcard-tls")
    val read = ServedCertificate.of(String(Base64.getDecoder().decode(secret["data"]!!.jsonObject["tls.crt"]!!.jsonPrimitive.content)))!!
    assertEquals(listOf("lab.example.com", "*.lab.example.com"), read.names)
    val said = Instant.parse(kube.raw("/apis/cert-manager.io/v1/namespaces/gateway/certificates/lab-wildcard")["status"]!!.jsonObject["notAfter"]!!.jsonPrimitive.content)
    // Each read is moved to the second it is asked at.
    assertTrue("$said", Duration.between(Instant.ofEpochSecond(read.end.expires), said).abs() < Duration.ofMinutes(1))
    assertTrue("$said", said.isAfter(Instant.now().plus(Duration.ofDays(57))))
  }

  @Test
  fun everySecretHoldsAnObviousFake() {
    val secrets = data.list("v1/secrets").orEmpty()
    assertTrue(secrets.isNotEmpty())
    // A release Helm stores is no credential: helmReleasesReadAsTheHelmScreensReadThem checks what it keeps.
    for (secret in secrets.filter { (it["type"] as? JsonPrimitive)?.content != Helm.SECRET_TYPE }) {
      for ((key, value) in (secret["data"] as? JsonObject).orEmpty()) {
        val decoded = String(Base64.getDecoder().decode((value as JsonPrimitive).content))
        // The certificate of a TLS Secret is made for the demo, its key is a fake like the others.
        assertTrue("$key: $decoded", decoded.startsWith(if (key == "tls.crt") "-----BEGIN CERTIFICATE-----" else "demo-fake-"))
      }
    }
  }

  @Test
  fun helmReleasesReadAsTheHelmScreensReadThem() = runBlocking {
    val releases = HelmReads.releases(kube).releases.associateBy { "${it.namespace}/${it.name}" }
    assertEquals(setOf("gateway/cloudflared", "home/homepage", "monitoring/uptime-kuma"), releases.keys)
    val homepage = releases.getValue("home/homepage")
    assertEquals(listOf(4, 3, 2, 1), homepage.history.map { it.revision })
    assertEquals(Helm.DEPLOYED, homepage.latest.status)
    assertEquals(Helm.FAILED, releases.getValue("monitoring/uptime-kuma").latest.status)
    for (release in releases.values) {
      for (revision in release.history) {
        val payload = HelmReads.payload(kube, revision)
        assertEquals(revision.revision, payload.revision)
        assertTrue(revision.storedAs, payload.chart != null && payload.chartVersion != null && payload.appVersion != null && payload.values.isNotEmpty() && payload.objects.isNotEmpty())
      }
    }
    val rollback = HelmReads.payload(kube, homepage.latest)
    assertEquals("Rollback to 2", rollback.description)
    // Values under a key that names a credential are obvious fakes.
    val cloudflared = HelmReads.payload(kube, releases.getValue("gateway/cloudflared").latest)
    assertTrue(cloudflared.values, cloudflared.values.lines().filter { "token" in it.lowercase() }.all { "demo-fake-" in it })
  }

  @Test
  fun runningPodsHaveLinesAndTheCrashLoopItsRunBefore() = runBlocking {
    val running = kube.listPods().items.filter { it.status.phase == "Running" }
    // A container may write nothing, as a real one may: most do.
    val silent = running.filter { pod -> kube.logs(pod.metadata.namespace.orEmpty(), pod.metadata.name, pod.spec.containers.first().name, previous = false, tailLines = 5).isBlank() }
    assertTrue(silent.map { it.metadata.name }.toString(), running.size >= 50 && silent.size <= running.size / 10)
    val looping = kube.listPods("media").items.first { it.metadata.name.startsWith("immich-machine-learning") }
    assertTrue(kube.logs("media", looping.metadata.name, null, previous = true, tailLines = 5).isNotBlank())
  }

  @Test
  fun holdsPodsOfSeveralContainersAndTheLinesOfEach() = runBlocking {
    val pods = kube.listPods().items
    assertEquals(101, pods.size)
    suspend fun lines(pod: casa.nerds.lookout.kube.KubePod, container: String, previous: Boolean = false) = kube.logs(pod.metadata.namespace.orEmpty(), pod.metadata.name, container, previous, tailLines = 25)
    // A Deployment of two replicas with a native sidecar that ships its logs, each with its own lines.
    val shipped = pods.filter { it.metadata.name.startsWith("cloudflared-") }
    assertEquals(2, shipped.size)
    for (pod in shipped) {
      assertEquals(listOf("log-shipper"), pod.spec.sidecars)
      assertTrue(lines(pod, "log-shipper").contains("Fluent Bit"))
      assertTrue(lines(pod, "cloudflared").contains("Starting tunnel"))
      // The kubelet's default is the one regular container; the sidecar adds what it asks for.
      assertTrue(kube.logs("gateway", pod.metadata.name, null, previous = false, tailLines = 25).contains("Starting tunnel"))
      assertEquals(0.06, PodResources.cpu(listOf(pod)).request!!, 1e-9)
    }
    // Three containers, the one to read named, and the one that restarted keeps its run before.
    val grafana = pods.single { it.metadata.name.startsWith("grafana-") }
    assertEquals(listOf("grafana-sc-dashboard", "grafana-sc-datasources", "grafana"), grafana.spec.containers.map { it.name })
    for (container in grafana.spec.containers) assertTrue(container.name, lines(grafana, container.name).isNotBlank())
    assertEquals(400, (runCatching { kube.logs("monitoring", grafana.metadata.name, null, previous = false, tailLines = 5) }.exceptionOrNull() as KubeApiException).code)
    assertEquals("grafana", PodLogs.named(listOf(grafana)))
    assertEquals(setOf("grafana"), PodLogs.restarted(listOf(grafana)))
    assertTrue(lines(grafana, "grafana", previous = true).contains("Failed to connect to database"))
    assertEquals(400, (runCatching { lines(grafana, "grafana-sc-dashboard", previous = true) }.exceptionOrNull() as KubeApiException).code)
    // An init container that ran to its end and wrote lines; it holds nothing once done.
    for (pod in pods.filter { it.metadata.name.startsWith("pg-main-") }) {
      assertEquals("Completed", pod.status.initContainerStatuses.single { it.name == "bootstrap-controller" }.state.terminated?.reason)
      assertTrue(lines(pod, "bootstrap-controller").contains("Bootstrap completed"))
      assertTrue("bootstrap-controller" in PodLogs.allRead(listOf(pod)))
      assertEquals(1.0, PodResources.cpu(listOf(pod)).request!!, 1e-9)
    }
  }

  @Test
  fun theLogStoreKeptEveryRunOfTheCrashLoop() = runBlocking {
    val store = LogStore(kube, Integration(IntegrationKind.VICTORIA_LOGS, raw(""), ServiceRef("logging", "vlsingle-lookout", 9428)))
    val looping = kube.listPods("media").items.first { it.metadata.name.startsWith("immich-machine-learning") }
    val restarts = looping.status.containerStatuses.single().restartCount
    val now = Instant.now()
    val lines = store.page(LogSubject("Pod", "media", looping.metadata.name), now.minus(Duration.ofDays(1)), now)
    // One failure a run: those the kubelet no longer has and the last one.
    val failures = lines.filter { "CUDA error" in it.text }
    assertEquals(restarts + 1, failures.size)
    assertEquals(failures.size, failures.map { it.time }.distinct().size)
    // No run before the pod started, which the API server tells as it tells the lines: moved to now.
    val started = Instant.parse(looping.status.startTime!!).minusSeconds(1)
    assertTrue(lines.all { it.time.isAfter(started) && it.time.isBefore(now) })
    // The Deployment's history is its pods': this one.
    assertEquals(lines.size, store.page(LogSubject("Deployment", "media", "immich-machine-learning"), now.minus(Duration.ofDays(1)), now).size)
  }
}
