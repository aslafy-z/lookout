package casa.nerds.lookout.ui.integrations

import casa.nerds.lookout.integrations.AmAlert
import casa.nerds.lookout.integrations.AmStatus
import casa.nerds.lookout.navigation.ObjectKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AlertTargetsTest {

  private fun alert(vararg labels: Pair<String, String>, silenced: Boolean = false) =
    AmAlert(labels = mapOf(*labels), status = AmStatus(silencedBy = if (silenced) listOf("s") else emptyList()))

  @Test
  fun opensEveryKindAnAlertNames() {
    assertEquals(ObjectKey("Pod", "media", "plex-0"), AlertTargets.keyOf(alert("pod" to "plex-0", "namespace" to "media")))
    assertEquals(ObjectKey("Deployment", "media", "plex"), AlertTargets.keyOf(alert("deployment" to "plex", "namespace" to "media")))
    assertEquals(ObjectKey("StatefulSet", "db", "pg"), AlertTargets.keyOf(alert("statefulset" to "pg", "namespace" to "db")))
    assertEquals(ObjectKey("DaemonSet", "kube-system", "cilium"), AlertTargets.keyOf(alert("daemonset" to "cilium", "namespace" to "kube-system")))
    assertEquals(ObjectKey("PersistentVolumeClaim", "db", "data-pg-0"), AlertTargets.keyOf(alert("persistentvolumeclaim" to "data-pg-0", "namespace" to "db")))
    assertEquals(ObjectKey("Node", null, "wasabi"), AlertTargets.keyOf(alert("node" to "wasabi")))
  }

  @Test
  fun theObjectComesBeforeTheExporterThatReportsIt() {
    // kube-state-metrics reports a deployment from its own pod, the kubelet a claim from its node.
    assertEquals(ObjectKey("Deployment", "media", "plex"), AlertTargets.keyOf(alert("deployment" to "plex", "namespace" to "media", "pod" to "kube-state-metrics-0")))
    assertEquals(ObjectKey("PersistentVolumeClaim", "db", "data"), AlertTargets.keyOf(alert("persistentvolumeclaim" to "data", "namespace" to "db", "node" to "wasabi")))
    // A scrape that keeps both sides prefixes the object's labels.
    assertEquals(
      ObjectKey("Pod", "media", "plex-0"),
      AlertTargets.keyOf(alert("pod" to "kube-state-metrics-0", "namespace" to "monitoring", "exported_pod" to "plex-0", "exported_namespace" to "media")),
    )
  }

  @Test
  fun namesNothingToOpenWithoutAKindOrItsNamespace() {
    assertNull(AlertTargets.keyOf(alert("alertname" to "Watchdog")))
    assertNull(AlertTargets.keyOf(alert("pod" to "plex-0")))
    assertNull(AlertTargets.keyOf(alert("instance" to "10.0.0.1:9100")))
    assertEquals("10.0.0.1:9100", alert("instance" to "10.0.0.1:9100").target)
  }

  @Test
  fun countsTheFiringAlertsAboutAnObject() {
    val alerts =
      listOf(
        alert("pod" to "plex-0", "namespace" to "media"),
        alert("pod" to "plex-0", "namespace" to "media", "alertname" to "Other"),
        alert("pod" to "plex-0", "namespace" to "media", silenced = true),
        alert("pod" to "plex-0", "namespace" to "other"),
        alert("deployment" to "plex-0", "namespace" to "media"),
      )
    assertEquals(2, AlertTargets.firingFor(alerts, ObjectKey("Pod", "media", "plex-0")))
    assertEquals(0, AlertTargets.firingFor(alerts, ObjectKey("Node", null, "plex-0")))
  }
}
