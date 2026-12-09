package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.KnownVersions
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.ListRefusedException
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.ui.now.NowRefusals
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.test.runTest
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** The reads of integration kinds at the versions Lookout knows, against an API server that answers [answers] by path and 404 to the rest. */
class IntegrationReadsTest {

  private val server = MockWebServer()

  private val asked = CopyOnWriteArrayList<String>()

  private val answers = mutableMapOf<String, String>()

  /** The paths the API server refuses (403). */
  private val refused = mutableSetOf<String>()

  @Before
  fun start() {
    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          val target = request.target
          if (target.startsWith("/apis/authorization.k8s.io/")) return MockResponse(body = """{"status":{"allowed":true}}""")
          asked += target
          if (target.substringBefore('?') in refused) return MockResponse(code = 403, body = """{"kind":"Status","code":403,"message":"forbidden"}""")
          return answers[target]?.let { MockResponse(body = it) } ?: MockResponse(code = 404, body = """{"kind":"Status","code":404,"message":"the server could not find the requested resource"}""")
        }
      }
    server.start()
  }

  @After fun stop() = server.close()

  private fun kube() = KubeClient(server.url("").toString().trimEnd('/'), OkHttpClient())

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
    val (kustomizations, releases) = IntegrationReads.flux(kube(), versions("helm.toolkit.fluxcd.io/HelmRelease" to "v2beta1", "helm.toolkit.fluxcd.io/HelmRelease" to "v2beta2", "kustomize.toolkit.fluxcd.io/Kustomization" to "v1"))
    assertEquals(1, kustomizations.size)
    assertEquals(1, releases.size)
  }

  @Test
  fun aKustomizationReadThatFindsNothingKeepsTheHelmReleases() = runTest {
    // The catalog still says v1, but the API server lost the kind since: 404.
    answers["/apis/helm.toolkit.fluxcd.io/v2/helmreleases"] = list("web", "db")
    val (kustomizations, releases) = IntegrationReads.flux(kube(), versions("helm.toolkit.fluxcd.io/HelmRelease" to "v2", "kustomize.toolkit.fluxcd.io/Kustomization" to "v1"))
    assertEquals(0, kustomizations.size)
    assertEquals(2, releases.size)
    assertTrue("/apis/kustomize.toolkit.fluxcd.io/v1/kustomizations" in asked)
  }

  @Test
  fun aFluxKindAtAnUnknownVersionLeavesTheOther() = runTest {
    answers["/apis/kustomize.toolkit.fluxcd.io/v1/kustomizations"] = list("apps")
    val (kustomizations, releases) = IntegrationReads.flux(kube(), versions("helm.toolkit.fluxcd.io/HelmRelease" to "v3", "kustomize.toolkit.fluxcd.io/Kustomization" to "v1"))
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
  fun cephPoolKindsAtNoKnownVersionAreLeftOut() = runTest {
    answers["/apis/ceph.rook.io/v1/namespaces/rook-ceph/cephblockpools"] = """{"items":[{"metadata":{"name":"fast","namespace":"rook-ceph"},"spec":{"replicated":{"size":3}}}]}"""
    val served = versions("ceph.rook.io/CephBlockPool" to "v1", "ceph.rook.io/CephFilesystem" to "v2", "ceph.rook.io/CephObjectStore" to "v2")
    assertEquals(listOf("fast"), CephReads.pools(kube(), served, "rook-ceph").map { it.name })
  }

  @Test
  fun aReadOfSeveralKindsIsRefusedWhenNoKindTheClusterServesAnswered() = runTest {
    refused += "/apis/kustomize.toolkit.fluxcd.io/v1/kustomizations"
    // The helm-controller is not there: only the refused kind is served.
    val error = runCatching { IntegrationReads.flux(kube(), versions("kustomize.toolkit.fluxcd.io/Kustomization" to "v1")) }.exceptionOrNull()
    assertTrue(error is ListRefusedException)
  }

  @Test
  fun aReadOfSeveralKindsKeepsTheKindsThatAnswer() = runTest {
    refused += "/apis/kustomize.toolkit.fluxcd.io/v1/kustomizations"
    answers["/apis/helm.toolkit.fluxcd.io/v2/helmreleases"] = list("web")
    val (kustomizations, releases) = IntegrationReads.flux(kube(), versions("helm.toolkit.fluxcd.io/HelmRelease" to "v2", "kustomize.toolkit.fluxcd.io/Kustomization" to "v1"))
    assertEquals(emptyList<String>(), kustomizations.map { it.toString() })
    assertEquals(1, releases.size)
  }

  @Test
  fun aVeleroReadWithItsBackupsRefusedKeepsTheSchedulesAndCountsAsReadInPart() = runTest {
    refused += "/apis/velero.io/v1/backups"
    answers["/apis/velero.io/v1/schedules"] = list("daily")
    val kube = kube()
    val read = IntegrationReads.velero(kube, versions("velero.io/Schedule" to "v1", "velero.io/Backup" to "v1"))
    assertEquals(1, read.schedules.size)
    assertEquals(0, read.backups.size)
    // A failed backup is never read: Now may not say nothing needs a person.
    val access = kube.access.view()
    assertTrue(NowRefusals.partly(access, setOf(IntegrationKind.VELERO)))
    assertFalse("an integration not in use", NowRefusals.partly(access, setOf(IntegrationKind.FLUX)))
  }

  @Test
  fun aKopiurClusterRepositoryListRefusedCountsAsReadInPart() = runTest {
    refused += "/apis/${casa.nerds.lookout.kube.KopiurPages.GROUP}/v1alpha1/clusterrepositories"
    val kube = kube()
    val served = versions(*IntegrationReads.KOPIUR.map { "${casa.nerds.lookout.kube.KopiurPages.GROUP}/${it.first}" to "v1alpha1" }.toTypedArray(), "${casa.nerds.lookout.kube.KopiurPages.GROUP}/ClusterRepository" to "v1alpha1")
    IntegrationReads.kopiur(kube, served)
    assertTrue(NowRefusals.partly(kube.access.view(), setOf(IntegrationKind.KOPIUR)))
  }
}

