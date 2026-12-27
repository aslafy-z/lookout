package casa.nerds.lookout.kube

import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.clockOf
import casa.nerds.lookout.text.en
import casa.nerds.lookout.text.raw
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ObjectFactsTest {

  private fun json(s: String) = Json.parseToJsonElement(s).jsonObject

  @Test
  fun readsAService() {
    val svc =
      json(
        """{"spec":{"type":"LoadBalancer","clusterIP":"10.96.0.10","ports":[{"name":"dns","port":53,"targetPort":5353,"protocol":"UDP","nodePort":30053}],
        "selector":{"app":"coredns"}},"status":{"loadBalancer":{"ingress":[{"ip":"192.168.22.200"}]}}}"""
      )
    assertEquals(
      listOf("Type" to "LoadBalancer", "Cluster IP" to "10.96.0.10", "External" to "192.168.22.200", "Port dns" to "53 → 5353/UDP · node 30053", "Selector" to "app=coredns"),
      ObjectFacts.service(svc).en(),
    )
    fun inside(spec: String) = ObjectFacts.service(json("""{"spec":{$spec}}""")).en().toMap()["Cluster IP"]
    assertEquals("one of each IP version", "10.96.0.10, fd00:96::a", inside(""""clusterIP":"10.96.0.10","clusterIPs":["10.96.0.10","fd00:96::a"]"""))
    assertEquals("None (headless)", inside(""""clusterIP":"None","clusterIPs":["None"]"""))
    // Its first port is UDP: nothing for a browser.
    assertEquals(emptyMap<Txt, String>(), ObjectFacts.serviceUrls(svc))
  }

  @Test
  fun aMomentIsAnAgeAndTheClockOfThePhone() {
    val now = Instant.parse("2026-12-09T14:14:00Z")
    fun moment(at: Instant) = ObjectFacts.moment(at, now).en()
    val before = now.minusSeconds(3 * 3600)
    val after = now.plusSeconds(2 * 86_400)
    assertEquals("3 h ago · ${clockOf(before, now).en()}", moment(before))
    assertEquals("in 2 d · ${clockOf(after, now).en()}", moment(after))
  }

  @Test
  fun aLoadBalancerAddressOpensOnTheFirstPort() {
    fun svc(type: String, ports: String) =
      json("""{"spec":{"type":"$type","externalIPs":["10.0.0.9"],"ports":$ports},"status":{"loadBalancer":{"ingress":[{"ip":"192.168.0.241"},{"hostname":"lb.example.com"}]}}}""")
    val web = svc("LoadBalancer", """[{"port":8096},{"port":443}]""")
    assertEquals(listOf("External" to "192.168.0.241", "External" to "lb.example.com", "External" to "10.0.0.9"), ObjectFacts.service(web).en().filter { it.first == "External" })
    assertEquals(mapOf(raw("192.168.0.241") to "http://192.168.0.241:8096", raw("lb.example.com") to "http://lb.example.com:8096"), ObjectFacts.serviceUrls(web))
    assertEquals("https://192.168.0.241", ObjectFacts.serviceUrls(svc("LoadBalancer", """[{"port":443,"protocol":"TCP"}]"""))[raw("192.168.0.241")])
    assertEquals("a database", emptyMap<Txt, String>(), ObjectFacts.serviceUrls(svc("LoadBalancer", """[{"port":5432,"protocol":"TCP"}]""")))
    assertEquals(emptyMap<Txt, String>(), ObjectFacts.serviceUrls(svc("ClusterIP", """[{"port":80}]""")))
  }

  @Test
  fun readsEndpointSlices() {
    val slices =
      json(
        """{"items":[{"endpoints":[{"addresses":["10.244.1.5"],"conditions":{"ready":true},"targetRef":{"kind":"Pod","name":"coredns-1"}},
        {"addresses":["10.244.2.7"],"conditions":{"ready":false},"targetRef":{"kind":"Pod","name":"coredns-2"}}]}]}"""
      )
    assertEquals(listOf(Endpoint("10.244.1.5", true, "coredns-1"), Endpoint("10.244.2.7", false, "coredns-2")), ObjectFacts.endpoints(slices))
  }

  @Test
  fun whatAJobWritesUnderTwoNamesIsShownOnce() {
    val now = mapOf("batch.kubernetes.io/controller-uid" to "u", "batch.kubernetes.io/job-name" to "backup")
    assertEquals(now + ("app" to "backup"), ObjectFacts.shownLabels(now + mapOf("controller-uid" to "u", "job-name" to "backup", "app" to "backup")))
    val older = mapOf("controller-uid" to "u", "job-name" to "backup")
    assertEquals("a cluster before 1.27 writes the older names alone", older, ObjectFacts.shownLabels(older))
    assertEquals("one a person set to something else", now + ("job-name" to "mine"), ObjectFacts.shownLabels(now + ("job-name" to "mine")))
  }

  @Test
  fun readsWhatEveryKindHas() {
    val obj =
      json(
        """{"metadata":{"creationTimestamp":"2026-12-01T10:00:00Z","ownerReferences":[{"kind":"Deployment","name":"web"}],
        "annotations":{"kubectl.kubernetes.io/last-applied-configuration":"{}","deployment.kubernetes.io/revision":"7","team":"infra"}},
        "status":{"conditions":[{"type":"Ready","status":"False","reason":"Pending"},{"type":"DiskPressure","status":"False"}]}}"""
      )
    val facts = ObjectFacts.general(obj, Instant.parse("2026-12-04T10:00:00Z")).en()
    assertTrue(facts.first().second.startsWith("3 d ago"))
    assertEquals("Owner" to "Deployment/web", facts[1])
    assertEquals(mapOf("team" to "infra"), ObjectFacts.annotations(obj))
    val (ready, disk) = ObjectFacts.conditions(obj)
    assertEquals(false, ready.healthy)
    assertEquals(true, disk.healthy)
  }

  @Test
  fun leavesOutAPhaseThePageTellsElsewhere() {
    val at = Instant.parse("2026-12-04T10:00:00Z")
    val obj = json("""{"metadata":{"creationTimestamp":"2026-12-01T10:00:00Z"},"status":{"phase":"Active"}}""")
    fun labels(headline: Txt? = null, containerRows: Boolean = false) = ObjectFacts.general(obj, at, headline, containerRows).en().map { it.first }
    assertEquals("Phase" to "Active", ObjectFacts.general(obj, at).en().last())
    assertEquals(listOf("Created", "Phase"), labels(headline = raw("Namespace")))
    assertEquals(listOf("Created"), labels(headline = raw("Active")))
    assertEquals(listOf("Created"), labels(headline = raw("1 of 2 containers ready"), containerRows = true))
    // A headline that words the phase its own way ("Backing up" for InProgress) tells it too.
    assertEquals(listOf("Created"), ObjectFacts.general(obj, at, raw("Backing up"), phaseTold = true).en().map { it.first })
  }

  @Test
  fun problemConditionsAreGoodWhenFalse() {
    val node = json("""{"status":{"conditions":[{"type":"KernelDeadlock","status":"False"},{"type":"TalosKubeletProblem","status":"False"},{"type":"Ready","status":"True"},{"type":"ReadonlyFilesystem","status":"True"}]}}""")
    assertEquals(listOf(true, true, true, false), ObjectFacts.conditions(node).map { it.healthy })
  }

  private fun pod(phase: String) =
    json(
      """{"kind":"Pod","status":{"phase":"$phase","conditions":[
      {"type":"PodReadyToStartContainers","status":"False"},{"type":"Initialized","status":"True"},
      {"type":"Ready","status":"False","reason":"PodCompleted"},{"type":"ContainersReady","status":"False","reason":"PodCompleted"},
      {"type":"PodScheduled","status":"True"}]}}"""
    )

  @Test
  fun aPodThatSucceededIsNotReadyAsExpected() {
    val conditions = ObjectFacts.conditions(pod("Succeeded"))
    assertEquals(listOf(true, false, true, true, false), conditions.map { it.neutral })
    assertEquals(listOf(false, true, false, false, true), conditions.map { it.healthy })
  }

  @Test
  fun aRunningOrFailedPodStillWarnsOfWhatIsNotReady() {
    for (phase in listOf("Running", "Failed")) assertEquals(phase, emptyList<String>(), ObjectFacts.conditions(pod(phase)).filter { it.neutral }.map { it.type })
  }

  @Test
  fun anObjectBeingDeletedSaysWhatItWaitsFor() {
    val now = Instant.parse("2026-12-04T14:06:00Z")
    fun said(vararg finalizers: String) = ObjectFacts.deleting("2026-12-04T12:06:00Z", finalizers.toList(), now).en()
    assertEquals("Being deleted for 2 h", said())
    assertEquals("Being deleted for 2 h, goes once no pod mounts it", said("kubernetes.io/pvc-protection"))
    assertEquals("Being deleted for 2 h, goes once its claim is gone", said("external-provisioner.volume.kubernetes.io/finalizer", "kubernetes.io/pv-protection"))
    assertEquals("Being deleted for 2 h, held by the finalizer example.com/hold", said("example.com/hold"))
    assertEquals("Being deleted for 2 h, goes once no pod mounts it · also held by example.com/hold, example.com/copy", said("example.com/hold", "kubernetes.io/pvc-protection", "example.com/copy"))
    assertEquals("the driver lets it go as it deletes the volume", "Being deleted for 2 h, goes once its claim is gone", said("kubernetes.io/pv-protection", "external-attacher/rbd-csi-example-com"))
  }
}
