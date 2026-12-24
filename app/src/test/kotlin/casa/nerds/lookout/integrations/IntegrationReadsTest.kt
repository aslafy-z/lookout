package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.KnownVersions
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.ListRefusedException
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.testing.FakeServer
import casa.nerds.lookout.ui.now.NowRefusals
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The reads of integration kinds at the versions Lookout knows, against an API server that answers [answers] by path and 404 to the rest. */
class IntegrationReadsTest {

  private val server = FakeServer()

  private val asked = CopyOnWriteArrayList<String>()

  private val answers = mutableMapOf<String, String>()

  /** The paths the API server refuses (403). */
  private val refused = mutableSetOf<String>()

  /** The paths it fails on (500). */
  private val broken = mutableSetOf<String>()

  init {
    server.dispatcher = { request ->
      val target = request.target
      if (target.startsWith("/apis/authorization.k8s.io/")) MockResponse(body = """{"status":{"allowed":true}}""")
      else {
        asked += target
        if (target.substringBefore('?') in broken) MockResponse(code = 500, body = """{"kind":"Status","code":500,"message":"etcdserver: request timed out"}""")
        else if (target.substringBefore('?') in refused) MockResponse(code = 403, body = """{"kind":"Status","code":403,"message":"forbidden"}""")
        else answers[target]?.let { MockResponse(body = it) } ?: MockResponse(code = 404, body = """{"kind":"Status","code":404,"message":"the server could not find the requested resource"}""")
      }
    }
  }

  private fun kube() = KubeClient(server.url("").toString().trimEnd('/'), server.client)

  private fun versions(vararg served: Pair<String, String>): VersionOf = { group, kind -> KnownVersions.pick(group, kind, served.filter { it.first == "$group/$kind" }.map { it.second }) }

  private fun list(vararg names: String) = """{"items":[${names.joinToString(",") { """{"metadata":{"name":"$it","namespace":"apps"}}""" }}]}"""

  @Test
  fun aKindServedAtNoKnownVersionIsSkippedWithoutACall() = runTest {
    val served = versions("cert-manager.io/Certificate" to "v2")
    assertEquals(emptyList<Any>(), IntegrationReads.listed(kube(), served, "cert-manager.io", "Certificate", "certificates"))
    assertTrue(asked.isEmpty())
  }

  @Test
  fun helmReleasesAreReadAtTheNewestKnownVersionServed() = runTest {
    answers["/apis/helm.toolkit.fluxcd.io/v2beta2/helmreleases"] = list("web")
    answers["/apis/kustomize.toolkit.fluxcd.io/v1/kustomizations"] = list("apps")
    val (kustomizations, releases) = FluxModule.read(kube(), versions("helm.toolkit.fluxcd.io/HelmRelease" to "v2beta1", "helm.toolkit.fluxcd.io/HelmRelease" to "v2beta2", "kustomize.toolkit.fluxcd.io/Kustomization" to "v1"))
    assertEquals(1, kustomizations.size)
    assertEquals(1, releases.size)
  }

  @Test
  fun aKustomizationReadThatFindsNothingKeepsTheHelmReleases() = runTest {
    // The catalog still says v1, but the API server lost the kind since: 404.
    answers["/apis/helm.toolkit.fluxcd.io/v2/helmreleases"] = list("web", "db")
    val (kustomizations, releases) = FluxModule.read(kube(), versions("helm.toolkit.fluxcd.io/HelmRelease" to "v2", "kustomize.toolkit.fluxcd.io/Kustomization" to "v1"))
    assertEquals(0, kustomizations.size)
    assertEquals(2, releases.size)
    assertTrue("/apis/kustomize.toolkit.fluxcd.io/v1/kustomizations" in asked)
  }

  @Test
  fun theSourcesOfFluxAreReadToo() = runTest {
    answers["/apis/source.toolkit.fluxcd.io/v1/gitrepositories"] = list("homelab")
    answers["/apis/source.toolkit.fluxcd.io/v1beta2/buckets"] = list("a", "b")
    val lists = FluxModule.read(kube(), versions("source.toolkit.fluxcd.io/GitRepository" to "v1", "source.toolkit.fluxcd.io/GitRepository" to "v1beta2", "source.toolkit.fluxcd.io/Bucket" to "v1beta2"))
    assertEquals(mapOf("GitRepository" to 1, "Bucket" to 2), lists.sources.associate { (kind, items) -> kind to items.size }.filterValues { it > 0 })
  }

  @Test
  fun theAppsOfArgoCdAreReadWhenItsSetsAreNot() = runTest {
    val served = versions("argoproj.io/Application" to "v1alpha1", "argoproj.io/ApplicationSet" to "v1alpha1")
    answers["/apis/argoproj.io/v1alpha1/applications"] = list("web")
    answers["/apis/argoproj.io/v1alpha1/applicationsets"] = list("tenants")
    broken += "/apis/argoproj.io/v1alpha1/applicationsets"
    val read = ArgoModule.read(kube(), served)
    assertEquals(listOf("web"), read.apps.map { it.metadata.name })
    assertNull(read.sets)
    broken.clear()
    assertEquals(1, ArgoModule.read(kube(), served).sets?.size)
    broken += "/apis/argoproj.io/v1alpha1/applications"
    assertEquals(500, (runCatching { ArgoModule.read(kube(), served) }.exceptionOrNull() as KubeApiException).code)
  }

  @Test
  fun theImageKindsOfFluxAreReadToo() = runTest {
    answers["/apis/image.toolkit.fluxcd.io/v1beta2/imagerepositories"] = list("shop")
    val lists = FluxModule.read(kube(), versions("image.toolkit.fluxcd.io/ImageRepository" to "v1beta2"))
    assertEquals(mapOf("ImageRepository" to 1, "ImagePolicy" to 0, "ImageUpdateAutomation" to 0), lists.images.associate { (kind, items) -> kind to items.size })
  }

  @Test
  fun aFluxKindAtAnUnknownVersionLeavesTheOther() = runTest {
    answers["/apis/kustomize.toolkit.fluxcd.io/v1/kustomizations"] = list("apps")
    val (kustomizations, releases) = FluxModule.read(kube(), versions("helm.toolkit.fluxcd.io/HelmRelease" to "v3", "kustomize.toolkit.fluxcd.io/Kustomization" to "v1"))
    assertEquals(1, kustomizations.size)
    assertEquals(0, releases.size)
    assertTrue(asked.none { "helmreleases" in it })
  }

  @Test
  fun cephPoolsNotFoundIsAFailureNotAnEmptyList() = runTest {
    answers["/apis/ceph.rook.io/v1/namespaces/rook-ceph/cephblockpools"] = """{"items":[]}"""
    answers["/apis/ceph.rook.io/v1/namespaces/rook-ceph/cephfilesystems"] = """{"items":[]}"""
    val served = versions(*CephPoolKind.entries.map { "ceph.rook.io/${it.kind}" to "v1" }.toTypedArray())
    val failure = runCatching { CephReads.pools(kube(), served, "rook-ceph") }.exceptionOrNull()
    assertEquals(404, (failure as KubeApiException).code)
  }

  @Test
  fun theToolboxOfCephIsThePodThatStays() = runTest {
    answers["/api/v1/namespaces/rook-ceph/pods?labelSelector=app%3Drook-ceph-tools"] =
      """{"items":[{"metadata":{"name":"rook-ceph-tools-old","namespace":"rook-ceph","deletionTimestamp":"2026-12-24T10:00:00Z"},"spec":{},"status":{"phase":"Running"}},
        {"metadata":{"name":"rook-ceph-tools-new","namespace":"rook-ceph"},"spec":{},"status":{"phase":"Running"}}]}"""
    assertEquals(listOf("rook-ceph-tools-new"), CephReads.tools(kube(), "rook-ceph").map { it.metadata.name })
  }

  @Test
  fun cephPoolKindsAtNoKnownVersionAreLeftOut() = runTest {
    answers["/apis/ceph.rook.io/v1/namespaces/rook-ceph/cephblockpools"] = """{"items":[{"metadata":{"name":"fast","namespace":"rook-ceph"},"spec":{"replicated":{"size":3}}}]}"""
    val served = versions("ceph.rook.io/CephBlockPool" to "v1", "ceph.rook.io/CephFilesystem" to "v2", "ceph.rook.io/CephObjectStore" to "v2")
    assertEquals(listOf("fast"), CephReads.pools(kube(), served, "rook-ceph").map { it.name })
  }

  @Test
  fun aReadOfSeveralKindsIsRefusedWhenNoKindTheClusterServesAnswered() = runTest {
    refused += "/apis/kustomize.toolkit.fluxcd.io/v1/kustomizations"
    // The helm-controller is not there: only the refused kind is served.
    val error = runCatching { FluxModule.read(kube(), versions("kustomize.toolkit.fluxcd.io/Kustomization" to "v1")) }.exceptionOrNull()
    assertTrue(error is ListRefusedException)
  }

  @Test
  fun aReadOfSeveralKindsKeepsTheKindsThatAnswer() = runTest {
    refused += "/apis/kustomize.toolkit.fluxcd.io/v1/kustomizations"
    answers["/apis/helm.toolkit.fluxcd.io/v2/helmreleases"] = list("web")
    val (kustomizations, releases) = FluxModule.read(kube(), versions("helm.toolkit.fluxcd.io/HelmRelease" to "v2", "kustomize.toolkit.fluxcd.io/Kustomization" to "v1"))
    assertEquals(emptyList<String>(), kustomizations.map { it.toString() })
    assertEquals(1, releases.size)
  }

  @Test
  fun aVeleroReadWithItsBackupsRefusedKeepsTheSchedulesAndCountsAsReadInPart() = runTest {
    refused += "/apis/velero.io/v1/backups"
    answers["/apis/velero.io/v1/schedules"] = list("daily")
    val kube = kube()
    val read = VeleroModule.read(kube, versions("velero.io/Schedule" to "v1", "velero.io/Backup" to "v1"))
    assertEquals(1, read.schedules.size)
    assertEquals(0, read.backups.size)
    // A failed backup is never read: Now may not say nothing needs a person.
    val access = kube.access.view()
    assertTrue(NowRefusals.partly(access, setOf(IntegrationKind.VELERO)))
    assertFalse("an integration not in use", NowRefusals.partly(access, setOf(IntegrationKind.FLUX)))
  }

  @Test
  fun aKopiurPolicyIsGoneOnlyWhenTheApiServerSaysSo() = runTest {
    val api = "/apis/${KopiurPages.GROUP}/v1alpha1"
    fun schedule(name: String) = """{"metadata":{"name":"$name","namespace":"apps"},"spec":{"policyRef":{"name":"$name"}}}"""
    answers["$api/snapshotschedules"] = """{"items":[${listOf("kept", "lost", "unread").joinToString(",", transform = ::schedule)}]}"""
    answers["$api/snapshotpolicies"] = list("kept")
    broken += "$api/namespaces/apps/snapshotpolicies/unread"
    val served = versions("${KopiurPages.GROUP}/SnapshotSchedule" to "v1alpha1", "${KopiurPages.GROUP}/SnapshotPolicy" to "v1alpha1")
    assertEquals(listOf("lost"), KopiurModule.read(kube(), served).gone.map { it.name })
    assertFalse("$api/namespaces/apps/snapshotpolicies/kept" in asked)
    // Policies that may not be listed are not looked for one by one.
    asked.clear()
    refused += "$api/snapshotpolicies"
    assertEquals(emptySet<Any>(), KopiurModule.read(kube(), served).gone)
    assertFalse("$api/namespaces/apps/snapshotpolicies/lost" in asked)
  }

  @Test
  fun aKopiurClusterRepositoryListRefusedCountsAsReadInPart() = runTest {
    refused += "/apis/${KopiurPages.GROUP}/v1alpha1/clusterrepositories"
    val kube = kube()
    val served = versions(*KopiurModule.watched.getValue(KopiurPages.GROUP).map { "${KopiurPages.GROUP}/$it" to "v1alpha1" }.toTypedArray(), "${KopiurPages.GROUP}/ClusterRepository" to "v1alpha1")
    KopiurModule.read(kube, served)
    assertTrue(NowRefusals.partly(kube.access.view(), setOf(IntegrationKind.KOPIUR)))
  }
}

