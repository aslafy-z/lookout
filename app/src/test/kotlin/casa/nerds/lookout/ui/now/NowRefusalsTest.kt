package casa.nerds.lookout.ui.now

import casa.nerds.lookout.R
import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.integrations.IntegrationKind
import casa.nerds.lookout.kube.AccessView
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KubeNode
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.PodSummary
import casa.nerds.lookout.store.NowSummary
import casa.nerds.lookout.store.NowTile
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NowRefusalsTest {
  private val forbidden = ReadFailure(FailureKind.FORBIDDEN, txt(R.string.read_forbidden), raw("nodes is forbidden"))
  private val offline = ReadFailure(FailureKind.OFFLINE, txt(R.string.read_offline), raw("no network"))
  private val pods = Loaded<List<PodSummary>>(value = emptyList(), fetchedAt = 1)

  @Test
  fun nodesTheCredentialsMayNotListAreNoneForTheItemsRefusedOnTheTileAndNoProblem() {
    val nodes = Loaded<List<KubeNode>>(error = forbidden)
    assertEquals(emptyList<KubeNode>(), NowRefusals.listed(nodes))
    assertTrue(NowRefusals.refused(nodes))
    assertNull(NowRefusals.problem(nodes, pods))
  }

  @Test
  fun aNodeReadThatFailedOtherwiseIsStillAProblem() {
    val nodes = Loaded<List<KubeNode>>(error = offline)
    assertNull(NowRefusals.listed(nodes))
    assertFalse(NowRefusals.refused(nodes))
    assertEquals(offline, NowRefusals.problem(nodes, pods))
  }

  @Test
  fun podsRefusedInEveryNamespaceAreNoneAndNoProblemButAFailedPodReadIs() {
    val refused = Loaded<List<PodSummary>>(error = forbidden)
    assertEquals(emptyList<PodSummary>(), NowRefusals.listed(refused))
    assertNull(NowRefusals.problem(Loaded(value = emptyList<KubeNode>(), fetchedAt = 1), refused))
    assertEquals(offline, NowRefusals.problem(Loaded(value = emptyList<KubeNode>(), fetchedAt = 1), Loaded<List<PodSummary>>(error = offline)))
  }

  @Test
  fun aListNowReadsRefusedAcrossTheClusterLimitsWhatNowKnows() {
    assertFalse(NowRefusals.limited(AccessView(everyNamespace = true, namespaces = emptyList(), nodes = true)))
    assertTrue(NowRefusals.limited(AccessView(everyNamespace = true, namespaces = emptyList(), nodes = true, refused = setOf(Listed.JOBS))))
    assertTrue(NowRefusals.limited(AccessView(everyNamespace = true, namespaces = emptyList(), nodes = true, refused = setOf(Listed("apps", "daemonsets")))))
    assertFalse("a list Now does not read", NowRefusals.limited(AccessView(everyNamespace = true, namespaces = emptyList(), nodes = true, refused = setOf(Listed("", "secrets")))))
  }

  @Test
  fun whatNowCallsLimitedTheClusterPageExplains() {
    // Pods and nodes listed across the cluster, Jobs refused: Now links to the cluster page, whose Access section must show.
    val access = AccessView(everyNamespace = true, namespaces = emptyList(), nodes = true, refused = setOf(Listed.JOBS))
    assertTrue(NowRefusals.limited(access))
    assertTrue(access.limited)
  }

  @Test
  fun aServiceRefusingThroughTheProxyDoesNotLimitNow() {
    // An Alertmanager behind an auth proxy answers 403 itself: the credentials may read it, the service said no.
    val service = ReadFailure.of(KubeApiException(403, "HTTP 403: Forbidden", proxied = true))
    assertFalse(NowRefusals.refused(null, service))
  }

  @Test
  fun aListOfAnIntegrationInUseRefusedAcrossTheClusterCountsItAsReadInPart() {
    fun refusing(vararg lists: Listed) = AccessView(everyNamespace = true, namespaces = emptyList(), nodes = true, refused = lists.toSet())
    assertTrue(NowRefusals.partly(refusing(Listed("", "secrets")), setOf(IntegrationKind.HELM)))
    assertTrue(NowRefusals.partly(refusing(Listed("monitoring.coreos.com", "servicemonitors")), setOf(IntegrationKind.VM_OPERATOR)))
    assertTrue(NowRefusals.partly(refusing(Listed("kustomize.toolkit.fluxcd.io", "kustomizations")), setOf(IntegrationKind.FLUX)))
    assertFalse("no integration in use reads it", NowRefusals.partly(refusing(Listed("", "secrets")), setOf(IntegrationKind.VELERO)))
    assertFalse(NowRefusals.partly(refusing(), IntegrationKind.entries.toSet()))
  }

  @Test
  fun aListOnceReadIsNotRefusedByALaterFailure() {
    assertFalse(NowRefusals.refused(Loaded(value = emptyList<KubeNode>(), fetchedAt = 1, error = forbidden)))
  }

  @Test
  fun nothingToShowIsQuietOnlyWhenEverythingWasRead() {
    assertEquals(R.string.now_quiet, NowRefusals.quiet(NowSummary(limited = false)))
    assertEquals("not known before the access was read after the lists", R.string.now_checking, NowRefusals.quiet(NowSummary()))
    assertEquals(R.string.now_quiet_limited, NowRefusals.quiet(NowSummary(limited = false, refused = setOf(NowTile.INTEGRATIONS))))
    assertEquals(R.string.now_quiet_limited, NowRefusals.quiet(NowSummary(limited = true)))
    assertEquals(R.string.now_quiet_limited, NowRefusals.quiet(NowSummary(refused = setOf(NowTile.NODES))))
  }

  @Test
  fun whoReadsSomeNamespacesOnlyIsToldTheyAreQuietWhenEachGaveEveryList() {
    val refused = setOf(Listed.PODS, Listed.NODES, Listed.JOBS, Listed("cert-manager.io", "certificates"), Listed("cert-manager.io", "clusterissuers", namespaced = false))
    val shop = AccessView(everyNamespace = false, namespaces = listOf("shop"), nodes = false, refused = refused)
    assertEquals(listOf("shop"), NowRefusals.within(shop))
    assertEquals("the namespace of the context gives nothing, and shop is read", listOf("shop"), NowRefusals.within(shop.copy(namespaces = listOf("default", "shop"), closed = setOf("default"), aside = "default")))
    assertEquals("a namespace refuses the Jobs", emptyList<String>(), NowRefusals.within(shop.copy(inPart = setOf(Listed.JOBS))))
    assertEquals("the pods are read in the whole cluster, the Jobs in shop alone", emptyList<String>(), NowRefusals.within(shop.copy(everyNamespace = true)))
    assertEquals(emptyList<String>(), NowRefusals.within(shop.copy(namespaces = emptyList())))
    assertFalse(NowRefusals.partly(shop, setOf(IntegrationKind.CERT_MANAGER)))
    assertTrue(NowRefusals.partly(shop.copy(inPart = setOf(Listed("cert-manager.io", "certificates"))), setOf(IntegrationKind.CERT_MANAGER)))
  }

  @Test
  fun aQuietNamespaceIsNamed() {
    fun said(vararg within: String, refused: Set<NowTile> = setOf(NowTile.NODES)) = NowRefusals.quietLine(NowSummary(limited = true, within = within.toList(), refused = refused)).en()
    assertEquals("Nothing needs you in shop", said("shop"))
    assertEquals("Nothing needs you in shop, billing", said("shop", "billing"))
    assertEquals("Nothing needs you in 3 namespaces", said("a", "b", "c"))
    assertEquals("Nothing found in what you may read", said("shop", refused = setOf(NowTile.NODES, NowTile.INTEGRATIONS)))
    assertEquals("Nothing needs you", NowRefusals.quietLine(NowSummary(limited = false)).en())
  }

  @Test
  fun aProblemIsDatedByTheListThatFailed() {
    assertEquals(500L, NowRefusals.problemSince(Loaded<List<KubeNode>>(value = emptyList(), fetchedAt = 500, error = offline), pods))
    assertEquals(1L, NowRefusals.problemSince(Loaded<List<KubeNode>>(value = emptyList(), fetchedAt = 500), Loaded<List<PodSummary>>(value = emptyList(), fetchedAt = 1, error = offline)))
    assertNull(NowRefusals.problemSince(Loaded<List<KubeNode>>(error = offline), pods))
  }
}
