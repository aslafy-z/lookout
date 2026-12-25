package casa.nerds.lookout.ui.integrations

import casa.nerds.lookout.integrations.AlertObjects
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.integrations.AmAlert
import casa.nerds.lookout.integrations.AmStatus
import casa.nerds.lookout.kube.KubeNode
import casa.nerds.lookout.kube.NodeAddress
import casa.nerds.lookout.kube.NodeMeta
import casa.nerds.lookout.kube.NodeStatus
import casa.nerds.lookout.kube.OwnerReference
import casa.nerds.lookout.kube.PodMeta
import casa.nerds.lookout.kube.PodSummary
import casa.nerds.lookout.navigation.LogsKey
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.page.PageCopy
import casa.nerds.lookout.ui.objects.Link
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AlertTargetsTest {

  private fun alert(vararg labels: Pair<String, String>, silenced: Boolean = false) =
    AmAlert(labels = mapOf(*labels), status = AmStatus(silencedBy = if (silenced) listOf("s") else emptyList()))

  @Test
  fun opensEveryKindAnAlertNames() {
    assertEquals(ObjectKey("Pod", "media", "plex-0"), AlertObjects.keyOf(alert("pod" to "plex-0", "namespace" to "media")))
    assertEquals(ObjectKey("Deployment", "media", "plex"), AlertObjects.keyOf(alert("deployment" to "plex", "namespace" to "media")))
    assertEquals(ObjectKey("StatefulSet", "db", "pg"), AlertObjects.keyOf(alert("statefulset" to "pg", "namespace" to "db")))
    assertEquals(ObjectKey("DaemonSet", "kube-system", "cilium"), AlertObjects.keyOf(alert("daemonset" to "cilium", "namespace" to "kube-system")))
    assertEquals(ObjectKey("PersistentVolumeClaim", "db", "data-pg-0"), AlertObjects.keyOf(alert("persistentvolumeclaim" to "data-pg-0", "namespace" to "db")))
    assertEquals(ObjectKey("Node", null, "wasabi"), AlertObjects.keyOf(alert("node" to "wasabi")))
  }

  @Test
  fun theObjectComesBeforeTheExporterThatReportsIt() {
    // kube-state-metrics reports a deployment from its own pod, the kubelet a claim from its node.
    assertEquals(ObjectKey("Deployment", "media", "plex"), AlertObjects.keyOf(alert("deployment" to "plex", "namespace" to "media", "pod" to "kube-state-metrics-0")))
    assertEquals(ObjectKey("PersistentVolumeClaim", "db", "data"), AlertObjects.keyOf(alert("persistentvolumeclaim" to "data", "namespace" to "db", "node" to "wasabi")))
    // A scrape that keeps both sides prefixes the object's labels.
    assertEquals(
      ObjectKey("Pod", "media", "plex-0"),
      AlertObjects.keyOf(alert("pod" to "kube-state-metrics-0", "namespace" to "monitoring", "exported_pod" to "plex-0", "exported_namespace" to "media")),
    )
  }

  @Test
  fun anAlertOfKubeStateMetricsIsAboutTheObjectItCounts() {
    val exporter = arrayOf("namespace" to "media", "job" to "kube-state-metrics", "pod" to "prometheus-kube-state-metrics-6d5-x", "service" to "prometheus-kube-state-metrics", "instance" to "10.0.0.9:8080")
    fun opens(label: Pair<String, String>, key: ObjectKey, word: String) {
      val alert = alert(label, *exporter)
      assertEquals(key, AlertObjects.keyOf(alert))
      // The namespace is the exporter's when the object lives in none.
      val namespace = listOf("ns" to ObjectKey("Namespace", null, "media")).filter { key.namespace != null }
      assertEquals(namespace + (word to key), AlertTargets.objects(alert).map { it.label.en() to it.target })
      assertEquals(1, AlertObjects.about(listOf(alert), key).size)
    }
    opens("job_name" to "backup-1", ObjectKey("Job", "media", "backup-1"), "job")
    opens("cronjob" to "backup", ObjectKey("CronJob", "media", "backup"), "cronjob")
    opens("horizontalpodautoscaler" to "web", ObjectKey("HorizontalPodAutoscaler", "media", "web"), "autoscaler")
    opens("poddisruptionbudget" to "web", ObjectKey("PodDisruptionBudget", "media", "web"), "disruption budget")
    opens("persistentvolume" to "pv-1", ObjectKey("PersistentVolume", null, "pv-1"), "volume")
  }

  @Test
  fun anAlertOnAMachineOrAQuotaIsNotAboutThePodThatCountsThem() {
    val pressure =
      alert("alertname" to "KubeNodePressure", "node" to "worker-1", "condition" to "DiskPressure", "job" to "kube-state-metrics", "container" to "kube-state-metrics", "namespace" to "monitoring", "pod" to "prometheus-kube-state-metrics-6d5-x")
    val node = ObjectKey("Node", null, "worker-1")
    assertEquals(node, AlertObjects.keyOf(pressure))
    assertEquals(listOf(node), AlertTargets.objects(pressure).map { it.target })
    assertEquals(1, AlertObjects.about(listOf(pressure), node).size)
    // The rule drops the scrape job.
    val quota = alert("alertname" to "KubeQuotaExceeded", "namespace" to "shop", "resourcequota" to "compute", "container" to "kube-state-metrics", "pod" to "prometheus-kube-state-metrics-6d5-x")
    val compute = ObjectKey("ResourceQuota", "shop", "compute")
    assertEquals(compute, AlertObjects.keyOf(quota))
    assertEquals(listOf(ObjectKey("Namespace", null, "shop"), compute), AlertTargets.objects(quota).map { it.target })
    // A pod told with the node it runs on is what the alert is about, even one named after its job.
    val web = alert("pod" to "cart-7f-x", "namespace" to "shop", "job" to "cart", "node" to "worker-1")
    assertEquals(ObjectKey("Pod", "shop", "cart-7f-x"), AlertObjects.keyOf(web))
    assertEquals(3, AlertTargets.objects(web).size)
    val exported = alert("exported_pod" to "cart-7f-x", "exported_namespace" to "shop", "node" to "worker-1", "pod" to "prometheus-kube-state-metrics-6d5-x", "namespace" to "monitoring")
    assertEquals(ObjectKey("Pod", "shop", "cart-7f-x"), AlertObjects.keyOf(exported))
  }

  @Test
  fun aTargetDownIsAboutTheServiceItIsScrapedBy() {
    val down = alert("alertname" to "TargetDown", "job" to "cart", "namespace" to "shop", "service" to "cart")
    assertEquals(ObjectKey("Service", "shop", "cart"), AlertObjects.keyOf(down))
    assertEquals(listOf(ObjectKey("Namespace", null, "shop"), ObjectKey("Service", "shop", "cart")), AlertTargets.objects(down).map { it.target })
    // A Service of Knative of the same name is another object.
    assertEquals(0, AlertObjects.about(listOf(down), ObjectKey("Service", "shop", "cart", "serving.knative.dev")).size)
    assertEquals(1, AlertObjects.about(listOf(down), ObjectKey("Service", "shop", "cart")).size)
  }

  @Test
  fun anAlertOfACustomResourceOpensIt() {
    val mqtt = ObjectKey("Certificate", "home", "mqtt", "cert-manager.io")
    val scraped = arrayOf("name" to "mqtt", "exported_namespace" to "home", "namespace" to "cert-manager", "pod" to "cert-manager-5f-x", "job" to "cert-manager", "instance" to "10.0.0.9:9402")
    val soon = alert("alertname" to "CertManagerCertExpirySoon", *scraped)
    assertEquals(mqtt, AlertObjects.keyOf(soon))
    assertEquals(listOf("certificate" to mqtt, "ns" to ObjectKey("Namespace", null, "home")), AlertTargets.objects(soon).map { it.label.en() to it.target })
    assertEquals(1, AlertObjects.about(listOf(soon), mqtt).size)
    assertEquals(0, AlertObjects.about(listOf(soon), mqtt.copy(group = "networking.internal.knative.dev")).size)
    // A rule of one's own is known by the metric its expression reads.
    val own = alert("alertname" to "TlsSoon", *scraped).copy(generatorURL = "http://prometheus/graph?g0.expr=certmanager_certificate_expiration_timestamp_seconds+-+time%28%29")
    assertEquals(mqtt, AlertObjects.keyOf(own))
    val state = alert("alertname" to "GitOpsStuck", "customresource_kind" to "Kustomization", "customresource_group" to "kustomize.toolkit.fluxcd.io", "name" to "apps", "exported_namespace" to "flux-system")
    assertEquals(ObjectKey("Kustomization", "flux-system", "apps", "kustomize.toolkit.fluxcd.io"), AlertObjects.keyOf(state))
    // The `name` of any other alert names no kind.
    assertNull(AlertObjects.keyOf(alert("alertname" to "NodeSystemdServiceFailed", "name" to "ssh.service", "instance" to "10.0.0.1:9100")))
  }

  @Test
  fun namesNothingToOpenWithoutAKindOrItsNamespace() {
    assertNull(AlertObjects.keyOf(alert("alertname" to "Watchdog")))
    assertNull(AlertObjects.keyOf(alert("pod" to "plex-0")))
    assertNull(AlertObjects.keyOf(alert("instance" to "10.0.0.1:9100")))
    assertEquals("10.0.0.1:9100", alert("instance" to "10.0.0.1:9100").target)
  }

  @Test
  fun theCriticalAlertsOfEachMachineAreThoseOfItsPage() {
    val critical = "severity" to "critical"
    val alerts =
      listOf(
        alert("alertname" to "KubeletDown", "node" to "w-1", critical),
        alert("alertname" to "DiskFull", "instance" to "10.7.0.21:9100", "job" to "node-exporter", "pod" to "node-exporter-x7", critical),
        alert("alertname" to "DiskFilling", "instance" to "10.7.0.21:9100", "job" to "node-exporter", "severity" to "warning"),
        alert("alertname" to "Quiet", "node" to "w-1", critical, silenced = true),
        // A pod's alert that names its node is the pod's, not the machine's.
        alert("alertname" to "PodDown", "pod" to "plex-0", "namespace" to "media", "node" to "w-1", critical),
        alert("alertname" to "KubeletDown", "node" to "w-2", critical),
      )
    val byHost = AlertObjects.criticalByHost(alerts)
    val hosts = setOf("w-1", "10.7.0.21")
    val page = AlertObjects.about(alerts, ObjectKey("Node", null, "w-1"), hosts).filter { it.critical }
    assertEquals(setOf("KubeletDown", "DiskFull"), page.map { it.name }.toSet())
    assertEquals(page.toSet(), hosts.flatMap { byHost[it].orEmpty() }.toSet())
  }

  @Test
  fun theAlertsAboutAnObjectCountAndTheCriticalOnesComeFirst() {
    val alerts =
      listOf(
        alert("pod" to "plex-0", "namespace" to "media"),
        alert("pod" to "plex-0", "namespace" to "media", "alertname" to "Other"),
        alert("pod" to "plex-0", "namespace" to "media", silenced = true),
        alert("pod" to "plex-0", "namespace" to "other"),
        alert("deployment" to "plex-0", "namespace" to "media"),
        alert("pod" to "plex-0", "namespace" to "media", "alertname" to "Always", "severity" to "none"),
        alert("pod" to "plex-0", "namespace" to "media", "alertname" to "Down", "severity" to "critical"),
      )
    val about = AlertObjects.about(alerts, ObjectKey("Pod", "media", "plex-0"))
    assertEquals(3, about.size)
    assertEquals("Down", about.first().name)
    assertEquals(1, shownCritical(about))
    assertEquals(0, AlertObjects.about(alerts, ObjectKey("Node", null, "plex-0")).size)
    assertEquals("the one a silence holds back is told apart", listOf(alerts[2]), AlertObjects.silenced(alerts, ObjectKey("Pod", "media", "plex-0")))
  }

  @Test
  fun aNodeExportersAlertIsAboutItsMachine() {
    val node = ObjectKey("Node", null, "worker-1")
    val hosts = setOf("worker-1", "10.0.0.1", "2001:db8::1")
    val full = "alertname" to "DiskFull"
    fun about(vararg labels: Pair<String, String>) = AlertObjects.about(listOf(alert(full, *labels)), node, hosts).size
    assertEquals(1, about("instance" to "10.0.0.1:9100"))
    assertEquals(1, about("instance" to "worker-1"))
    assertEquals(1, about("instance" to "[2001:db8::1]:9100"))
    assertEquals(1, about("instance" to "10.0.0.1:9100", "job" to "node-exporter", "pod" to "node-exporter-x", "namespace" to "monitoring"))
    // The same address, but the alert is about a pod; then another machine.
    assertEquals(0, about("instance" to "10.0.0.1:8080", "pod" to "plex-0", "namespace" to "media"))
    assertEquals(0, about("instance" to "10.0.0.2:9100"))
  }

  @Test
  fun theCountOfAlertsSaysHowManyAreCritical() {
    assertEquals("alerts firing", alertsLabel(4, 0).en())
    assertEquals("alert firing", alertsLabel(1, 0).en())
    assertEquals("alerts, 2 critical", alertsLabel(4, 2).en())
    assertEquals("critical alerts", alertsLabel(2, 2).en())
    assertEquals("critical alert", alertsLabel(1, 1).en())
  }

  @Test
  fun linksEveryObjectAnAlertNames() {
    val links = AlertTargets.objects(alert("alertname" to "Crash", "namespace" to "media", "pod" to "plex-0", "deployment" to "plex", "node" to "wasabi", "job_name" to "backup-1", "severity" to "warning"))
    assertEquals(
      listOf(
        Link(raw("ns"), "media", ObjectKey("Namespace", null, "media")),
        Link(raw("deployment"), "plex", ObjectKey("Deployment", "media", "plex")),
        Link(raw("job"), "backup-1", ObjectKey("Job", "media", "backup-1")),
        Link(raw("pod"), "plex-0", ObjectKey("Pod", "media", "plex-0")),
        Link(raw("node"), "wasabi", ObjectKey("Node", null, "wasabi")),
      ),
      links.map { it.copy(label = raw(it.label.en())) },
    )
  }

  @Test
  fun anAlertReadFromAMachineLinksToItFirst() {
    fun node(name: String, address: String) = KubeNode(metadata = NodeMeta(name = name), status = NodeStatus(addresses = listOf(NodeAddress("InternalIP", address))))
    val nodes = listOf(node("worker-1", "10.0.0.1"), node("worker-2", "2001:db8::2"))
    fun targets(vararg labels: Pair<String, String>) = AlertTargets.objects(alert(*labels), nodes).map { it.target }
    val worker1 = ObjectKey("Node", null, "worker-1")
    assertEquals(listOf(worker1), targets("instance" to "10.0.0.1:9100"))
    assertEquals(listOf(worker1), targets("instance" to "worker-1"))
    assertEquals(listOf(ObjectKey("Node", null, "worker-2")), targets("instance" to "[2001:db8::2]:9100"))
    // The pod of the node exporter and its namespace are not what the alert is about, once its scrape names the node.
    val exporter = arrayOf("instance" to "10.0.0.1:9100", "job" to "node-exporter", "pod" to "node-exporter-x", "namespace" to "monitoring")
    assertEquals(listOf(worker1), targets(*exporter, "node" to "worker-1"))
    assertEquals(listOf(worker1, ObjectKey("Namespace", null, "monitoring"), ObjectKey("Pod", "monitoring", "node-exporter-x")), targets(*exporter))
    // An address no node has, and the address of a pod's own metrics.
    assertEquals(emptyList<ObjectKey>(), targets("instance" to "10.0.0.9:9100"))
    assertEquals(listOf(ObjectKey("Namespace", null, "media"), ObjectKey("Pod", "media", "plex-0")), targets("instance" to "10.0.0.1:8080", "pod" to "plex-0", "namespace" to "media"))
    assertEquals(emptyList<Link>(), AlertTargets.objects(alert("instance" to "10.0.0.1:9100").copy(elsewhere = "other"), nodes))
  }

  @Test
  fun whatThePageTellsOnceIsNotAmongTheAnnotations() {
    val runbook = "https://runbooks.example.com/disk"
    val told = AmAlert(annotations = mapOf("summary" to "Disk full", "description" to "3% left", "message" to "Look", "runbook_url" to runbook, "dashboard" to "d1"), generatorURL = "http://prometheus/graph?g0")
    assertEquals("3% left", AlertTargets.description(told))
    assertEquals(mapOf("dashboard" to "d1", "message" to "Look"), AlertTargets.annotations(told))
    assertEquals(listOf("runbook address" to runbook, "generator address" to "http://prometheus/graph?g0"), AlertTargets.addresses(told).map { it.what.en() to it.text })
    // Without a description its message is told in its place; what is no web address has no button and stays.
    val message = AmAlert(annotations = mapOf("message" to "Look", "runbook_url" to "wiki/disk"), generatorURL = "graph")
    assertEquals("Look", AlertTargets.description(message))
    assertEquals(mapOf("runbook_url" to "wiki/disk"), AlertTargets.annotations(message))
    assertEquals(emptyList<PageCopy>(), AlertTargets.addresses(message))
  }

  @Test
  fun theLabelsLeaveOutWhatTheTopOfThePageSays() {
    val alert = AmAlert(labels = mapOf("severity" to "critical", "namespace" to "shop", "alertname" to "DiskFull", "device" to "sda"))
    assertEquals(listOf("device" to "sda", "namespace" to "shop"), AlertTargets.labels(alert).toList())
    assertEquals(emptyMap<String, String>(), AlertTargets.labels(AmAlert(labels = mapOf("alertname" to "Watchdog"))))
  }

  private val started = Instant.parse("2026-12-24T03:00:00Z")
  private val soon = started.plusSeconds(60)
  private val later = started.plusSeconds(3600)

  private fun pod(name: String, status: String = "Running", owner: String = name.substringBeforeLast('-')) =
    PodSummary("shop", name, "worker-1", status, 1, 1, 0, meta = PodMeta(name, "shop", labels = mapOf("pod-template-hash" to "7d9f8c6b5"), ownerReferences = listOf(OwnerReference("ReplicaSet", owner))))

  private fun log(vararg labels: Pair<String, String>, pods: List<PodSummary>? = null, now: Instant = later) =
    AlertTargets.log(alert("namespace" to "shop", *labels).copy(startsAt = started.toString()), pods, now)

  @Test
  fun theLogOfAnAlertOpensWhenItStarted() {
    val name = "cart-7d9f8c6b5-x2x9z"
    val until = started.plusSeconds(300).epochSecond
    assertEquals(LogsKey("shop", name, "app", history = true, until = until), log("pod" to name, "container" to "app", pods = listOf(pod(name))))
    assertEquals("one that just started is at the end of the live log", LogsKey("shop", name, "app"), log("pod" to name, "container" to "app", pods = listOf(pod(name)), now = soon))
    assertEquals("the run that ended says why", LogsKey("shop", name, previous = true), log("pod" to name, pods = listOf(pod(name, "CrashLoopBackOff")), now = soon))
    assertEquals("gone: its workload, whose history has its lines", LogsKey("shop", "cart", "app", kind = "Deployment", history = true, until = until), log("pod" to name, "container" to "app", pods = listOf(pod("cart-7d9f8c6b5-k9m4n"))))
    assertEquals("no pod read yet", LogsKey("shop", name, history = true, until = until), log("pod" to name))
    assertEquals("nothing tells its workload", LogsKey("shop", name, history = true, until = until), log("pod" to name, pods = emptyList()))
  }

  @Test
  fun theLogOfAnAlertIsThatOfWhatItIsAbout() {
    val exporter = arrayOf("job" to "kube-state-metrics", "pod" to "kube-state-metrics-6c5b4-z7k2p", "container" to "kube-state-metrics")
    assertEquals(LogsKey("shop", "cart", kind = "Deployment"), log("deployment" to "cart", *exporter, now = soon))
    assertEquals(LogsKey("shop", "import", kind = "Job"), log("job_name" to "import", *exporter, now = soon))
    assertNull("a claim writes no log", log("persistentvolumeclaim" to "data", *exporter))
    assertNull(log("node" to "worker-1"))
    assertNull("that of another cluster is not here", AlertTargets.log(alert("namespace" to "shop", "pod" to "cart-0").copy(elsewhere = "paris"), null, later))
    val kept = alert("namespace" to "monitoring", "container" to "kube-state-metrics", "exported_namespace" to "shop", "exported_pod" to "cart-0")
    assertNull("the container of the exporter", kept.container)
    assertEquals("app", kept.copy(labels = kept.labels + ("exported_container" to "app")).container)
    assertNull("where the exporter's labels are replaced", alert("pod" to "cart-0", "container" to "kube-state-metrics").container)
  }

  @Test
  fun aNamespacedObjectWithoutItsNamespaceHasNoLink() {
    assertEquals(listOf(Link(raw("node"), "wasabi", ObjectKey("Node", null, "wasabi"))), AlertTargets.objects(alert("pod" to "plex-0", "node" to "wasabi")).map { it.copy(label = raw(it.label.en())) })
    // The object's own labels come before the exporter's.
    assertEquals(
      listOf(Link(raw("ns"), "media", ObjectKey("Namespace", null, "media")), Link(raw("pod"), "plex-0", ObjectKey("Pod", "media", "plex-0"))),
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
