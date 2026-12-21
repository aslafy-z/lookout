package casa.nerds.lookout.demo

import casa.nerds.lookout.integrations.HelmReads
import casa.nerds.lookout.integrations.Integration
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.integrations.Integrations
import casa.nerds.lookout.integrations.LogStore
import casa.nerds.lookout.integrations.LogSubject
import casa.nerds.lookout.integrations.ServiceRef
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.PodState
import casa.nerds.lookout.kube.ResourceTypes
import casa.nerds.lookout.kube.StatsSummary
import casa.nerds.lookout.kube.VolumeStats
import casa.nerds.lookout.kube.WriteAction
import casa.nerds.lookout.text.Words
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The canned source answers as an API server would, through the real [KubeClient], and never leaves the phone. */
class DemoApiTest {

  private val captured = Instant.parse("2026-12-07T10:00:00Z")
  private var now = captured

  /** What reached the network: a lookup or a connection attempt of any call made through the demo client. */
  private val network = mutableListOf<String>()

  private val base =
    OkHttpClient.Builder()
      .eventListener(
        object : EventListener() {
          override fun dnsStart(call: Call, domainName: String) {
            network += "dns $domainName"
          }

          override fun connectStart(call: Call, inetSocketAddress: InetSocketAddress, proxy: Proxy) {
            network += "connect $inetSocketAddress"
          }
        }
      )
      .build()

  private val api = DemoApi(DemoData.parse(DATA), clock = { now })
  private val http = DemoHttp.client(base) { api }
  private val kube = KubeClient(DemoHttp.SERVER, http)

  @Test
  fun listsObjectsOfTheWholeClusterOrOfANamespace() = runBlocking {
    assertEquals(listOf("jellyfin-1", "frigate-1"), kube.listPods().items.map { it.metadata.name })
    assertEquals(listOf("jellyfin-1"), kube.listPods("media").items.map { it.metadata.name })
    assertEquals(listOf("frigate-1"), kube.listPods(labelSelector = "app in (frigate,esphome),tier!=web").items.map { it.metadata.name })
    assertEquals(listOf("worker-1"), kube.listNodes().items.map { it.metadata.name })
    assertTrue(network.isEmpty())
  }

  @Test
  fun answersThePodTableWithTheStatesNowShows() = runBlocking {
    val pods = kube.podSummaries().associateBy { it.name }
    assertEquals(PodState.OK, pods.getValue("jellyfin-1").state)
    assertEquals(PodState.PENDING, pods.getValue("frigate-1").state)
    assertTrue(pods.getValue("frigate-1").unscheduled)
    assertEquals("jellyfin", pods.getValue("jellyfin-1").meta.labels["app"])
    assertEquals(listOf("jellyfin-1"), kube.podSummaries(fieldSelector = "spec.nodeName=worker-1").map { it.name })
    assertEquals(listOf("frigate-1"), kube.podSummaries(namespace = "home").map { it.name })
  }

  @Test
  fun answersMetadataListsForSearch() = runBlocking {
    val deployments = kube.listMetadata(ResourceTypes.forKind("Deployment")!!)
    assertEquals(listOf("media/jellyfin"), deployments.map { "${it.namespace}/${it.name}" })
  }

  @Test
  fun readsOneObjectAndSaysNotFoundLikeTheApiServer() = runBlocking {
    assertEquals("worker-1", kube.getPod("media", "jellyfin-1").spec.nodeName)
    assertEquals("Opaque", kube.raw("/api/v1/namespaces/media/secrets/api-keys")["type"].string())
    val missing = runCatching { kube.getPod("media", "sonarr-1") }.exceptionOrNull()
    assertEquals(404, (missing as KubeApiException).code)
    assertEquals("pods \"sonarr-1\" not found", missing.message)
    assertEquals(404, (runCatching { kube.raw("/apis/example.com/v1/widgets") }.exceptionOrNull() as KubeApiException).code)
  }

  @Test
  fun answersAKubeletsSummaryThroughTheNodeProxy() = runBlocking {
    now = captured.plus(Duration.ofDays(1))
    val summary = kube.get(VolumeStats.path("worker-1"), StatsSummary.serializer())
    assertEquals("jellyfin-config", summary.pods.single().volume.single().pvcRef?.name)
    val volume = (kube.raw(VolumeStats.path("worker-1"))["pods"] as kotlinx.serialization.json.JsonArray)[0].jsonObject["volume"] as kotlinx.serialization.json.JsonArray
    assertEquals("2026-12-08T09:59:00Z", volume[0].jsonObject["time"].string())
    assertEquals(404, (runCatching { kube.raw(VolumeStats.path("worker-9")) }.exceptionOrNull() as KubeApiException).code)
    assertEquals(404, (runCatching { kube.raw("/api/v1/nodes/worker-1/proxy/metrics") }.exceptionOrNull() as KubeApiException).code)
    assertTrue(network.isEmpty())
  }

  @Test
  fun answersDiscoveryAndTheVersion() = runBlocking {
    val kinds = kube.discoverKinds().map { it.kind }
    assertTrue("Pod" in kinds && "Deployment" in kinds)
    assertEquals("v1.35.0", kube.raw("/version")["gitVersion"].string())
    assertEquals(listOf("apps"), (kube.raw("/apis")["groups"] as kotlinx.serialization.json.JsonArray).map { it.jsonObject["name"].string() })
  }

  @Test
  fun movesEveryTimeSoTheClusterIsAsOldAsWhenCaptured() = runBlocking {
    now = captured.plus(Duration.ofDays(3)).plusSeconds(7)
    assertEquals("2026-12-10T09:55:07Z", kube.listPods("media").items.single().metadata.creationTimestamp)
    assertEquals("2026-12-10T09:59:37.123456789Z jellyfin is ready", kube.logs("media", "jellyfin-1", null, previous = false, tailLines = 1).trim())
  }

  @Test
  fun movesTheTimesOfAHelmReleaseInItsLabelsAndItsPayload() = runBlocking {
    now = captured.plus(Duration.ofDays(3))
    val release = HelmReads.releases(kube).releases.single()
    assertEquals(Instant.parse("2026-12-10T09:50:00Z"), release.latest.modifiedAt)
    val payload = HelmReads.payload(kube, release.latest)
    assertEquals(Instant.parse("2026-12-10T09:40:00Z"), payload.firstDeployed)
    assertEquals(Instant.parse("2026-12-10T09:50:00Z"), payload.lastDeployed)
    assertEquals(listOf("homepage", "2.1.0", "v1.3.2"), listOf(payload.chart, payload.chartVersion, payload.appVersion))
    assertTrue(payload.values.contains("homepage:v1.3.2"))
  }

  @Test
  fun keepsTheLastLinesOfAContainerAndTheRunBefore() = runBlocking {
    assertEquals(2, kube.logs("media", "jellyfin-1", "jellyfin", previous = false, tailLines = 10).trim().lines().size)
    assertTrue(kube.logs("media", "jellyfin-1", "jellyfin", previous = true, tailLines = 10).contains("killed"))
    assertEquals(400, (runCatching { kube.logs("home", "frigate-1", null, previous = true, tailLines = 10) }.exceptionOrNull() as KubeApiException).code)
  }

  @Test
  fun aFollowedLogGivesItsLinesThenStaysOpenUntilLeft() = runBlocking {
    assertEquals(2, withTimeout(5_000) { kube.followLogs("media", "jellyfin-1", "jellyfin", tailLines = 10).take(2).toList() }.size)
    // Nothing comes after the canned lines, and the stream does not end either: a quiet container.
    assertNull(withTimeoutOrNull(600) { kube.followLogs("media", "jellyfin-1", "jellyfin", tailLines = 0, since = now).first() })
  }

  @Test
  fun aWatchStaysOpenAndQuiet() = runBlocking {
    assertNull(withTimeoutOrNull(600) { kube.watchEvents(null).first() })
  }

  @Test
  fun everyListIsAllowedToTheDemo() = runBlocking {
    val access = kube.access.view()
    assertTrue(access.everyNamespace)
    assertTrue(access.nodes)
  }

  @Test
  fun answersForTheAlertmanagerBehindTheProxy() = runBlocking {
    now = captured.plus(Duration.ofHours(2))
    val am = Integration(IntegrationKind.ALERTMANAGER, casa.nerds.lookout.text.raw(""), ServiceRef("monitoring", "alertmanager", 9093))
    val alert = Integrations.alerts(kube, am).single()
    assertEquals("KubePodCrashLooping", alert.labels["alertname"])
    assertEquals("2026-12-07T09:00:00.000Z", alert.startsAt)
    assertEquals(404, (runCatching { kube.raw("/api/v1/namespaces/monitoring/services/grafana:3000/proxy/api/health") }.exceptionOrNull() as KubeApiException).code)
  }

  @Test
  fun answersTheHistoryOfALogAsVictoriaLogsDoes() = runBlocking {
    now = captured.plus(Duration.ofHours(2))
    val store = LogStore(kube, Integration(IntegrationKind.VICTORIA_LOGS, casa.nerds.lookout.text.raw(""), ServiceRef("logging", "vlsingle-lookout", 9428)))
    val day = now.minus(Duration.ofDays(1))
    // The runs the kubelet no longer has, the run before and the current one, newest first, as old as when captured.
    val lines = store.page(LogSubject("Pod", "media", "jellyfin-1"), day, now)
    assertEquals(listOf("jellyfin is ready", "jellyfin is starting", "jellyfin was killed", "jellyfin was killed"), lines.map { it.text })
    assertEquals(listOf("2026-12-07T11:59:30.123456789Z", "2026-12-07T11:50:00.000000001Z"), listOf(lines.first(), lines.last()).map { it.time.toString() })
    assertEquals(setOf("jellyfin-1" to "jellyfin"), lines.map { it.pod to it.container }.toSet())
    // A workload is asked for by the names its pods take, a page for what was written before its end, the newest lines of it.
    assertEquals(4, store.page(LogSubject("StatefulSet", "media", "jellyfin"), day, now).size)
    assertTrue(store.page(LogSubject("StatefulSet", "media", "jelly"), day, now).isEmpty())
    assertEquals(listOf("jellyfin was killed"), store.page(LogSubject("Pod", "media", "jellyfin-1", "jellyfin"), day, Instant.parse("2026-12-07T11:59:00Z"), limit = 1).map { it.text })
    assertTrue(store.page(LogSubject("Pod", "media", "jellyfin-1", "sidecar"), day, now).isEmpty())
    // A Service the cluster does not hold is no log store.
    val none = LogStore(kube, Integration(IntegrationKind.VICTORIA_LOGS, casa.nerds.lookout.text.raw(""), ServiceRef("logging", "vlselect", 9471)))
    assertTrue(runCatching { none.page(LogSubject("Pod", "media", "jellyfin-1"), day, now) }.isFailure)
  }

  @Test
  fun answersADryRunAndRefusesEveryOtherWriteWithAPlainSentence() = runBlocking {
    // A dry run is answered as the API server answers one, and leaves the object as it was.
    val before = kube.raw("/apis/apps/v1/namespaces/media/deployments/jellyfin").toString()
    assertEquals("PATCH", kube.writes.apply(WriteAction.Restart("Deployment", "media", "jellyfin"), dryRun = true).method)
    assertEquals(before, kube.raw("/apis/apps/v1/namespaces/media/deployments/jellyfin").toString())
    assertEquals(404, (runCatching { kube.writes.apply(WriteAction.Restart("Deployment", "media", "sonarr"), dryRun = true) }.exceptionOrNull() as KubeApiException).code)
    val refused = runCatching { kube.writes.apply(WriteAction.Restart("Deployment", "media", "jellyfin"), dryRun = false) }.exceptionOrNull() as KubeApiException
    assertEquals(403, refused.code)
    // Worded in the app's language, as the gate words it: the gate refuses first, this stands behind it.
    assertEquals(Words.say(DemoApi.READ_ONLY), refused.message)
    for (method in listOf("POST", "PUT", "PATCH", "DELETE")) {
      val body = if (method == "DELETE") null else "{}".toRequestBody()
      http.newCall(Request.Builder().url(DemoHttp.SERVER + "/api/v1/namespaces/media/pods/jellyfin-1").method(method, body).build()).execute().use { assertEquals(method, 403, it.code) }
    }
    assertTrue(network.isEmpty())
  }

  @Test
  fun aDownWebhookThatFailsClosedTurnsTheDryRunDown() = runBlocking {
    // With the demo's admission objects: the volume guard of `media` fails closed and its Service has no ready endpoint.
    val guarded = KubeClient(DemoHttp.SERVER, DemoHttp.client(base) { DemoApi(DemoData.parse(DATA.replace("\"lists\": {", ADMISSION_LISTS)), clock = { now }) })
    val turned = runCatching { guarded.writes.apply(WriteAction.Restart("Deployment", "media", "jellyfin"), dryRun = true) }.exceptionOrNull() as KubeApiException
    assertEquals(500, turned.code)
    assertTrue(turned.message, turned.message.orEmpty().contains("failed calling webhook \"validate.volume-guard.lookout.dev\""))
    assertTrue(turned.message, turned.message.orEmpty().contains("no endpoints available for service \"volume-guard\""))
    // Its rules leave the scale out, and an object that is not there is not found first.
    assertEquals("PATCH", guarded.writes.apply(WriteAction.Scale("Deployment", "media", "jellyfin", from = 0, to = 1), dryRun = true).method)
    assertEquals(404, (runCatching { guarded.writes.apply(WriteAction.Restart("Deployment", "media", "sonarr"), dryRun = true) }.exceptionOrNull() as KubeApiException).code)
    assertTrue(network.isEmpty())
  }

  @Test
  fun servesTheScaleOfAWorkloadAndItsDryRun() = runBlocking {
    val scale = kube.raw("/apis/apps/v1/namespaces/media/deployments/jellyfin/scale")
    assertEquals("Scale", scale["kind"].string())
    assertEquals("jellyfin", scale["metadata"]?.jsonObject?.get("name").string())
    val sent = kube.writes.apply(WriteAction.Scale("Deployment", "media", "jellyfin", from = 0, to = 2), dryRun = true)
    assertEquals("/apis/apps/v1/namespaces/media/deployments/jellyfin/scale", sent.path.substringBefore('?'))
    assertEquals(404, (runCatching { kube.raw("/apis/apps/v1/namespaces/media/deployments/sonarr/scale") }.exceptionOrNull() as KubeApiException).code)
    assertTrue(network.isEmpty())
  }

  @Test
  fun aShellGetsNoConnection() = runBlocking {
    val run = withTimeout(5_000) { runCatching { kube.exec.run("media", "jellyfin-1", "jellyfin", listOf("sh")).toList() } }
    assertTrue(run.isFailure)
    assertTrue(network.isEmpty())
  }

  @Test
  fun neverReachesTheNetworkWhateverIsAsked() = runBlocking {
    val _ = runCatching { kube.raw("/api/v1/namespaces/default/services/kubernetes:443/proxy/") }
    val _ = runCatching { kube.text("/healthz") }
    val _ = runCatching { kube.discoverKinds() }
    val _ = runCatching { kube.listEvents() }
    assertTrue(network.toString(), network.isEmpty())
    // Even a client that forgot the canned answers has no way out: no name resolves, no socket opens.
    val bare = DemoHttp.client(base) { error("no data") }
    assertFalse(runCatching { bare.newCall(Request.Builder().url("https://example.com/").build()).execute().close() }.isSuccess)
    assertTrue(runCatching { DemoHttp.NO_DNS.lookup("example.com") }.isFailure)
    assertTrue(runCatching { DemoHttp.NO_SOCKETS.createSocket(InetAddress.getLoopbackAddress(), 443) }.isFailure)
    assertTrue(network.toString(), network.isEmpty())
  }

  private fun kotlinx.serialization.json.JsonElement?.string(): String? = (this as? JsonPrimitive)?.contentOrNull

  private companion object {
    /** A release as Helm stores it in a Secret, and as the API server serves its data: gzip under base64 twice. */
    val RELEASE: String =
      """{"name":"homepage","namespace":"home","version":2,"info":{"status":"deployed","first_deployed":"2026-12-07T09:40:00Z","last_deployed":"2026-12-07T09:50:00Z"},"chart":{"metadata":{"name":"homepage","version":"2.1.0","appVersion":"v1.3.2"}},"config":{"image":"ghcr.io/gethomepage/homepage:v1.3.2"},"manifest":""}"""
        .let { json ->
          val zipped = java.io.ByteArrayOutputStream().also { out -> java.util.zip.GZIPOutputStream(out).use { it.write(json.encodeToByteArray()) } }.toByteArray()
          java.util.Base64.getEncoder().encodeToString(java.util.Base64.getEncoder().encode(zipped))
        }

    /** The opening of the lists with the lists the demo adds its admission objects to. */
    const val ADMISSION_LISTS =
      """
      "lists": {
          "admissionregistration.k8s.io/v1/mutatingwebhookconfigurations": [],
          "admissionregistration.k8s.io/v1/validatingwebhookconfigurations": [],
          "discovery.k8s.io/v1/endpointslices": [],
      """

    val DATA =
      """
      {
        "capturedAt": "2026-12-07T10:00:00Z",
        "version": {"gitVersion": "v1.35.0"},
        "aggregated": {
          "/api": {"kind": "APIGroupDiscoveryList", "items": [{"metadata": {"name": ""}, "versions": [{"version": "v1", "resources": [
            {"resource": "pods", "responseKind": {"kind": "Pod"}, "scope": "Namespaced", "verbs": ["get", "list", "watch"], "singularResource": "pod"},
            {"resource": "nodes", "responseKind": {"kind": "Node"}, "scope": "Cluster", "verbs": ["get", "list", "watch"], "singularResource": "node"}
          ]}]}]},
          "/apis": {"kind": "APIGroupDiscoveryList", "items": [{"metadata": {"name": "apps"}, "versions": [{"version": "v1", "resources": [
            {"resource": "deployments", "responseKind": {"kind": "Deployment"}, "scope": "Namespaced", "verbs": ["get", "list", "watch"], "singularResource": "deployment"}
          ]}]}]}
        },
        "documents": {"/apis": {"kind": "APIGroupList", "groups": [{"name": "apps", "preferredVersion": {"groupVersion": "apps/v1", "version": "v1"}}]}},
        "lists": {
          "v1/pods": [
            {"apiVersion": "v1", "kind": "Pod", "metadata": {"name": "jellyfin-1", "namespace": "media", "labels": {"app": "jellyfin", "tier": "web"}, "creationTimestamp": "2026-12-07T09:55:00Z"},
             "spec": {"nodeName": "worker-1", "containers": [{"name": "jellyfin", "image": "jellyfin/jellyfin:10.11.4"}]},
             "status": {"phase": "Running", "containerStatuses": [{"name": "jellyfin", "ready": true, "restartCount": 1, "lastState": {"terminated": {"reason": "OOMKilled"}}}]}},
            {"apiVersion": "v1", "kind": "Pod", "metadata": {"name": "frigate-1", "namespace": "home", "labels": {"app": "frigate"}, "creationTimestamp": "2026-12-07T09:55:00Z"},
             "spec": {"containers": [{"name": "frigate", "image": "ghcr.io/blakeblackshear/frigate:0.16.2"}]},
             "status": {"phase": "Pending"}}
          ],
          "v1/nodes": [{"apiVersion": "v1", "kind": "Node", "metadata": {"name": "worker-1"}}],
          "v1/secrets": [
            {"apiVersion": "v1", "kind": "Secret", "metadata": {"name": "api-keys", "namespace": "media"}, "type": "Opaque", "data": {"sonarr": "ZGVtby1mYWtlLXNvbmFycg=="}},
            {"apiVersion": "v1", "kind": "Secret", "type": "helm.sh/release.v1", "data": {"release": "$RELEASE"},
             "metadata": {"name": "sh.helm.release.v1.homepage.v2", "namespace": "home", "creationTimestamp": "2026-12-07T09:49:58Z",
               "labels": {"name": "homepage", "owner": "helm", "status": "deployed", "version": "2", "createdAt": "1796636998", "modifiedAt": "1796637000"}}}
          ],
          "v1/events": [],
          "v1/services": [{"apiVersion": "v1", "kind": "Service", "metadata": {"name": "alertmanager", "namespace": "monitoring"}, "spec": {"ports": [{"port": 9093}]}},
            {"apiVersion": "v1", "kind": "Service", "metadata": {"name": "vlsingle-lookout", "namespace": "logging"}, "spec": {"ports": [{"port": 9428}]}}],
          "apps/v1/deployments": [{"apiVersion": "apps/v1", "kind": "Deployment", "metadata": {"name": "jellyfin", "namespace": "media"}}]
        },
        "podTable": {
          "columnDefinitions": [{"name": "Name"}, {"name": "Ready"}, {"name": "Status"}, {"name": "Restarts"}, {"name": "Age"}, {"name": "IP"}, {"name": "Node"}],
          "rows": [
            {"namespace": "media", "name": "jellyfin-1", "cells": ["jellyfin-1", "1/1", "Running", "1 (4m ago)", "5m", "10.244.1.5", "worker-1"]},
            {"namespace": "home", "name": "frigate-1", "cells": ["frigate-1", "0/1", "Pending", 0, "5m", "<none>", "<none>"]}
          ]
        },
        "logs": {
          "media/jellyfin-1/jellyfin": "2026-12-07T09:59:00.123456789Z jellyfin is starting\n2026-12-07T09:59:30.123456789Z jellyfin is ready\n",
          "media/jellyfin-1/jellyfin/previous": "2026-12-07T09:54:00.000000001Z jellyfin was killed\n"
        },
        "history": {"media/jellyfin-1/jellyfin": "2026-12-07T09:50:00.000000001Z jellyfin was killed\n"},
        "kubelets": {"worker-1": {"/stats/summary": {"node": {"nodeName": "worker-1"}, "pods": [{"podRef": {"name": "jellyfin-1", "namespace": "media"}, "volume": [{"time": "2026-12-07T09:59:00Z", "usedBytes": 9, "capacityBytes": 10, "name": "config", "pvcRef": {"name": "jellyfin-config", "namespace": "media"}}]}]}}},
        "services": {"monitoring/alertmanager:9093": {"/api/v2/alerts": [{"labels": {"alertname": "KubePodCrashLooping"}, "startsAt": "2026-12-07T07:00:00.000Z", "fingerprint": "f1", "status": {"state": "active"}}]}}
      }
      """
  }
}
