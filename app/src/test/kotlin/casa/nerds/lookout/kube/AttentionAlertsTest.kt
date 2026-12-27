package casa.nerds.lookout.kube

import casa.nerds.lookout.integrations.AmAlert
import casa.nerds.lookout.integrations.AmStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class AttentionAlertsTest {

  private fun alert(name: String, severity: String? = "critical", fingerprint: String = name, startsAt: String = "2026-12-04T13:00:00Z", status: AmStatus = AmStatus("active"), vararg labels: Pair<String, String>) =
    AmAlert(
      labels = listOfNotNull("alertname" to name, severity?.let { "severity" to it }).toMap() + labels,
      annotations = mapOf("summary" to "$name is firing"),
      startsAt = startsAt,
      fingerprint = fingerprint,
      status = status,
    )

  private fun crashing(name: String, vararg pods: String) =
    AttentionItem.FailingWorkload(WorkloadRef("Deployment", "media", name), "CrashLoopBackOff", 4, pods.map { KubePod(PodMeta(name = it, namespace = "media")) })

  @Test
  fun onlyCriticalAndPagingAlertsThatAreNeitherSilencedNorInhibited() {
    val items =
      Attention.alerts(
        listOf(
          alert("DiskFull"),
          alert("Pager", severity = "page"),
          alert("Loud", severity = "Critical"),
          alert("Slow", severity = "warning"),
          alert("Unlabelled", severity = null),
          alert("Quiet", status = AmStatus("suppressed", silencedBy = listOf("s1"))),
          alert("Covered", status = AmStatus("suppressed", inhibitedBy = listOf("f9"))),
        )
      )
    assertEquals(listOf("DiskFull", "Loud", "Pager"), items.map { it.name })
    assertEquals(Severity.FAIL, items.first().severity)
    assertEquals(AlertInstance("DiskFull", "DiskFull is firing", since = "2026-12-04T13:00:00Z"), items.first().instances.single())
  }

  @Test
  fun oneItemPerAlertNameWithItsInstancesOldestFirst() {
    val items = Attention.alerts(listOf(alert("TargetDown", fingerprint = "b", startsAt = "2026-12-04T13:30:00Z"), alert("TargetDown", fingerprint = "a", startsAt = "2026-12-04T12:00:00Z"), alert("TargetDown", fingerprint = "c", startsAt = "2026-12-04T13:30:00Z")))
    assertEquals(listOf("a", "b", "c"), items.single().instances.map { it.fingerprint })
    assertEquals("Alert||TargetDown|alert", items.single().id.key)
    assertEquals(Reason.FIRING, items.single().trouble)
  }

  @Test
  fun anAlertNamesAPodAWorkloadANodeOrAClaim() {
    fun target(vararg labels: Pair<String, String>) = Attention.alerts(listOf(alert("A", labels = labels))).single().instances.single().target
    assertEquals(Subject("Pod", "media", "api-1"), target("namespace" to "media", "pod" to "api-1"))
    // The exporter's own pod and node give way to the workload the alert is about.
    assertEquals(Subject("Deployment", "media", "api"), target("namespace" to "media", "deployment" to "api", "pod" to "kube-state-metrics-0", "node" to "n1"))
    assertEquals(Subject("Pod", "media", "api-1"), target("exported_namespace" to "media", "exported_pod" to "api-1", "namespace" to "monitoring", "pod" to "kube-state-metrics-0"))
    assertEquals(Subject("Node", "", "n1"), target("node" to "n1"))
    assertEquals(Subject("PersistentVolumeClaim", "media", "data"), target("namespace" to "media", "persistentvolumeclaim" to "data"))
    assertEquals(null, target("pod" to "api-1"))
    assertEquals(null, target("instance" to "10.0.0.1:9100"))
  }

  @Test
  fun anAlertAboutAListedObjectIsToldOnItsItem() {
    val workload = crashing("api", "api-1", "api-2")
    val node = AttentionItem.NodePressure("n1", listOf("DiskPressure"))
    val alerts =
      Attention.alerts(
        listOf(
          alert("PodCrashLooping", fingerprint = "p1", labels = arrayOf("namespace" to "media", "pod" to "api-1")),
          alert("PodCrashLooping", fingerprint = "p2", labels = arrayOf("namespace" to "media", "pod" to "api-2")),
          alert("ReplicasMismatch", labels = arrayOf("namespace" to "media", "deployment" to "api")),
          alert("NodeDiskFull", labels = arrayOf("node" to "n1")),
          alert("EtcdDown"),
        )
      )
    val folded = Attention.foldAlerts(listOf(workload) + alerts + node)
    assertEquals(listOf(workload, alerts.single { it.name == "EtcdDown" }, node), folded.items)
    assertEquals(mapOf(workload.id.key to listOf("PodCrashLooping", "ReplicasMismatch"), node.id.key to listOf("NodeDiskFull")), folded.alerts)
  }

  @Test
  fun anAlertKeepsTheInstancesThatNameNoListedObject() {
    val workload = crashing("api", "api-1")
    val alerts =
      Attention.alerts(
        listOf(
          alert("PodCrashLooping", fingerprint = "p1", labels = arrayOf("namespace" to "media", "pod" to "api-1")),
          alert("PodCrashLooping", fingerprint = "p2", labels = arrayOf("namespace" to "batch", "pod" to "api-1")),
        )
      )
    val folded = Attention.foldAlerts(alerts + workload)
    assertEquals(listOf("p2"), (folded.items.first() as AttentionItem.Alert).instances.map { it.fingerprint })
    assertEquals(mapOf(workload.id.key to listOf("PodCrashLooping")), folded.alerts)
  }

  @Test
  fun stuckPodsNodesAndClaimsTakeTheirAlerts() {
    val stuck = AttentionItem.StuckDeletion(WorkloadRef("StatefulSet", "media", "db"), listOf("db-0"), "2026-12-04T13:00:00Z")
    val cordoned = AttentionItem.NodeCordoned("n2", "2026-12-04T10:00:00Z")
    val claim = AttentionItem.PendingClaim("media", "data", "2026-12-04T13:00:00Z", "fast", false)
    val machine = TalosItem.Services("n3", "10.0.0.3", listOf("kubelet"))
    val alerts =
      Attention.alerts(
        listOf(
          alert("A", labels = arrayOf("namespace" to "media", "statefulset" to "db")),
          alert("B", labels = arrayOf("node" to "n2")),
          alert("C", labels = arrayOf("namespace" to "media", "persistentvolumeclaim" to "data")),
          alert("D", labels = arrayOf("node" to "n3")),
        )
      )
    val folded = Attention.foldAlerts(listOf(stuck, cordoned, claim, machine) + alerts)
    assertEquals(listOf(stuck, cordoned, claim, machine), folded.items)
    assertEquals(listOf(listOf("A"), listOf("B"), listOf("C"), listOf("D")), listOf(stuck, cordoned, claim, machine).map { folded.alerts[it.id.key] })
  }

  @Test
  fun withoutAlertsNothingChanges() {
    val items = listOf(crashing("api", "api-1"))
    assertEquals(Folded(items, emptyMap()), Attention.foldAlerts(items))
  }

  @Test
  fun aSnoozedObjectTakesItsAlertsAsideAndAnAlertIsSnoozedByName() {
    val workload = crashing("api", "api-1")
    val alerts = Attention.alerts(listOf(alert("PodCrashLooping", labels = arrayOf("namespace" to "media", "pod" to "api-1")), alert("EtcdDown", fingerprint = "e1"), alert("EtcdDown", fingerprint = "e2")))
    val folded = Attention.foldAlerts(listOf(workload) + alerts)
    val list = Snoozes.arrange(folded.items, Snoozes.of(listOf(workload, alerts.single { it.name == "EtcdDown" }), 0, null), 1)
    assertEquals(0, list.count)
    assertEquals(listOf(workload.id.key, "Alert||EtcdDown|alert"), list.snoozed.map { it.first.id.key })
  }

  @Test
  fun threeAlertNamesMakeOneGroup() {
    val entries = AttentionGroups.entries(Attention.alerts(listOf(alert("A"), alert("B"), alert("C"))))
    assertEquals(listOf("alert|firing"), entries.map { (it as AttentionEntry.Group).key })
  }
}
