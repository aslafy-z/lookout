package casa.nerds.lookout.ui.integrations

import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.integrations.AmAlert
import casa.nerds.lookout.integrations.AmStatus
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.ui.objects.Link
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

  @Test
  fun linksEveryObjectAnAlertNames() {
    val links = AlertTargets.objects(alert("alertname" to "Crash", "namespace" to "media", "pod" to "plex-0", "deployment" to "plex", "node" to "wasabi", "job_name" to "backup-1", "severity" to "warning"))
    assertEquals(
      listOf(
        Link(raw("namespace"), "media", ObjectKey("Namespace", null, "media")),
        Link(raw("deployment"), "plex", ObjectKey("Deployment", "media", "plex")),
        Link(raw("job"), "backup-1", ObjectKey("Job", "media", "backup-1")),
        Link(raw("pod"), "plex-0", ObjectKey("Pod", "media", "plex-0")),
        Link(raw("node"), "wasabi", ObjectKey("Node", null, "wasabi")),
      ),
      links.map { it.copy(label = raw(it.label.en())) },
    )
  }

  @Test
  fun aNamespacedObjectWithoutItsNamespaceHasNoLink() {
    assertEquals(listOf(Link(raw("node"), "wasabi", ObjectKey("Node", null, "wasabi"))), AlertTargets.objects(alert("pod" to "plex-0", "node" to "wasabi")).map { it.copy(label = raw(it.label.en())) })
    // The object's own labels come before the exporter's.
    assertEquals(
      listOf(Link(raw("namespace"), "media", ObjectKey("Namespace", null, "media")), Link(raw("pod"), "plex-0", ObjectKey("Pod", "media", "plex-0"))),
      AlertTargets.objects(alert("pod" to "kube-state-metrics-0", "namespace" to "monitoring", "exported_pod" to "plex-0", "exported_namespace" to "media")).map { it.copy(label = raw(it.label.en())) },
    )
  }

  @Test
  fun opensOnlyWebAddresses() {
    assertEquals("https://runbooks.example.com/crash#fix", AlertTargets.webUrl(" https://runbooks.example.com/crash#fix "))
    assertEquals("http://vmalert:8080/vmalert/alert?id=1", AlertTargets.webUrl("http://vmalert:8080/vmalert/alert?id=1"))
    assertNull(AlertTargets.webUrl("intent://scan/#Intent;scheme=zxing;end"))
    assertNull(AlertTargets.webUrl("file:///sdcard/x"))
    assertNull(AlertTargets.webUrl("see https://example.com"))
    assertNull(AlertTargets.webUrl("https://"))
    assertNull(AlertTargets.webUrl(null))
  }
}
