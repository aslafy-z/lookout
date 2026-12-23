package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.ui.integrations.AlertTargets
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class AlertClustersTest {
  private fun alert(name: String, vararg labels: Pair<String, String>) = AmAlert(labels = mapOf("alertname" to name, "severity" to "critical", *labels), fingerprint = name + labels.toList())

  private val lab = StoreCluster("cluster", "lab", own = true)
  private val prod = StoreCluster("cluster", "prod")

  private fun operated(labels: String) = checkNotNull(Operated.of(IntegrationKind.PROMETHEUS, Json.parseToJsonElement("""{"metadata":{"namespace":"m","name":"k8s"},"spec":{"externalLabels":$labels}}""").jsonObject))

  private val mine = alert("CrashLoop", "cluster" to "lab", "namespace" to "shop", "pod" to "web-0")
  private val theirs = alert("CrashLoop", "cluster" to "prod", "namespace" to "shop", "pod" to "web-0")
  private val unnamed = alert("CrashLoop", "namespace" to "shop", "pod" to "web-1")

  /** `cluster` is a database here, as CloudNativePG names one. */
  private val database = alert("BackupLate", "cluster" to "pg-main")
  private val all = listOf(mine, theirs, unnamed, database)

  @Test
  fun theStoreTheClustersShareTellsTheirAlertsApart() {
    val clusters = checkNotNull(AlertClusters.of(listOf(lab, prod), lab, emptyList()))
    assertEquals(listOf(null, "prod", null, null), clusters.mark(all).map { it.elsewhere })
    // Read whole on purpose, the store still says which cluster this one is.
    assertEquals(clusters, AlertClusters.of(listOf(lab, prod), null, emptyList()))
  }

  @Test
  fun theWatchdogOfEachClusterNamesIt() {
    val clusters = checkNotNull(AlertClusters.of(emptyList(), null, listOf(operated("""{"cluster":"lab","region":"eu"}"""))))
    assertEquals("no other cluster is known: none is left out", listOf(null, null, null, null), clusters.mark(all).map { it.elsewhere })
    val dogs = listOf(alert("Watchdog", "cluster" to "lab"), alert("Watchdog", "cluster" to "prod"))
    assertEquals(listOf(null, "prod", null, null, null, "prod"), clusters.mark(all + dogs).map { it.elsewhere })
  }

  @Test
  fun aClusterThatChangedItsNameLeavesNoneOut() {
    val clusters = checkNotNull(AlertClusters.of(emptyList(), null, listOf(operated("""{"cluster":"lab"}"""))))
    val renamed = listOf(alert("Watchdog", "cluster" to "lab-eu"), alert("CrashLoop", "cluster" to "lab-eu"))
    assertEquals(listOf(null, null), clusters.mark(renamed).map { it.elsewhere })
  }

  @Test
  fun theClusterPickedForTheChartsIsNotThisOne() {
    assertEquals(mapOf("cluster" to setOf("lab")), checkNotNull(AlertClusters.of(listOf(lab, prod), prod, emptyList())).own)
    assertEquals("the only word there is", mapOf("cluster" to setOf("prod")), checkNotNull(AlertClusters.of(listOf(lab.copy(own = false), prod), prod, emptyList())).own)
  }

  @Test
  fun aClusterThatHasNoNameLeavesNoneOut() {
    assertNull(AlertClusters.of(listOf(prod, StoreCluster("cluster", "edge")), null, emptyList()))
    assertNull(AlertClusters.of(emptyList(), null, listOf(operated("""{"region":"eu"}"""), operated("""{"cluster":"$(CLUSTER)"}"""))))
    val alone = checkNotNull(AlertClusters.of(emptyList(), null, listOf(operated("""{"cluster":"lab"}"""))))
    assertSame(all, alone.mark(all))
  }

  @Test
  fun anAlertOfAnotherClusterCountsForNothingHere() {
    val marked = checkNotNull(AlertClusters.of(listOf(lab, prod), lab, emptyList())).mark(listOf(mine, theirs))
    assertEquals(1, marked.count { it.counted })
    assertEquals(1, marked.count { it.critical })
    assertEquals(listOf(1), Attention.alerts(marked).map { it.instances.size })
    assertEquals(mapOf(AlertState.FIRING to 1, AlertState.ELSEWHERE to 1), AlertGroups.counts(marked))
    assertEquals("the pod of the same name here is not the one it is about", listOf(mine), AlertObjects.about(marked, ObjectKey("Pod", "shop", "web-0")))
    assertEquals(0, AlertTargets.objects(marked[1]).size)
  }
}
