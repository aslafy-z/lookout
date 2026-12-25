package casa.nerds.lookout.kube

import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.en
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ServicesTest {
  private fun json(text: String) = Json.parseToJsonElement(text).jsonObject

  private fun service(spec: String) = json("""{"spec":$spec}""")

  private fun slices(vararg slices: String) = json("""{"items":[${slices.joinToString(",")}]}""")

  private fun slice(ports: String, vararg ready: Boolean) =
    """{"ports":[$ports],"endpoints":[${ready.mapIndexed { i, r -> """{"addresses":["10.0.${ports.length}.$i"],"conditions":{"ready":$r}}""" }.joinToString(",")}]}"""

  private val pod = KubePod(PodMeta(name = "web-1", namespace = "media"), PodSpec(), PodStatus(phase = "Running"))

  private fun told(service: JsonObject, slices: JsonObject?, pods: List<KubePod>? = listOf(pod)) = Services.state(service, slices, pods).let { Triple(it.headline?.en(), it.problem?.en(), it.health) }

  @Test
  fun aServiceSaysItHasNoEndpointOnlyWhenThatWasRead() {
    val balancer = service("""{"type":"LoadBalancer"}""")
    assertEquals(Triple("LoadBalancer", null, null), told(balancer, null))
    // Endpoints kept by hand: what writes them knows why there is none.
    assertEquals(Triple("No endpoint", null, null), told(balancer, slices()))
    assertEquals(Triple("1 of 2 endpoints ready", null, null), told(balancer, slices(slice("", true, false))))
    assertEquals(Triple("ClusterIP", null, null), told(service("{}"), null))
    // It points to a name: it never has an endpoint of its own.
    assertEquals(Triple("db.example.com", null, null), told(service("""{"type":"ExternalName","externalName":"db.example.com"}"""), slices()))
  }

  private val web = service("""{"selector":{"app":"web","tier":"front"},"ports":[{"name":"http","port":80,"targetPort":"web"},{"name":"metrics","port":9090,"targetPort":"metrics"},{"name":"admin","port":81,"targetPort":8081}]}""")
  private val http = """{"name":"http","port":8080}"""
  private val metrics = """{"name":"metrics","port":9090}"""
  private val admin = """{"name":"admin","port":8081}"""

  /** A pod of the ReplicaSet or the StatefulSet [owner], whose container declares [ports]. */
  private fun podOf(kind: String, owner: String, vararg ports: ContainerPort) =
    KubePod(PodMeta(name = "$owner-1", namespace = "media", labels = mapOf("pod-template-hash" to "5d9c"), ownerReferences = listOf(OwnerReference(kind = kind, name = owner, controller = true))), PodSpec(containers = listOf(ContainerSpec("app", ports = ports.toList()))))

  @Test
  fun theWorkloadsBehindAServiceComeByTheirPods() {
    val pods = listOf(podOf("StatefulSet", "cache"), podOf("ReplicaSet", "web-5d9c"), podOf("ReplicaSet", "web-5d9c"), pod)
    assertEquals(listOf(WorkloadRef("Deployment", "media", "web"), WorkloadRef("StatefulSet", "media", "cache")), Services.workloads(pods))
    assertEquals(emptyList<WorkloadRef>(), Services.workloads(listOf(pod)))
  }

  @Test
  fun aPortNoContainerDeclaresSaysSo() {
    fun ports(spec: String, vararg pods: KubePod) = ObjectFacts.service(service(spec), pods.toList()).en().filter { it.first.startsWith("Port") }.map { it.second }
    val port = """{"ports":[{"port":80,"targetPort":8080,"nodePort":30080}]}"""
    val web = podOf("ReplicaSet", "web-5d9c", ContainerPort(3000), ContainerPort(8080, "UDP"))
    assertEquals(listOf("80 → 8080/TCP · node 30080 · no container declares it"), ports(port, web))
    assertEquals(listOf("80/TCP · no container declares it"), ports("""{"ports":[{"port":80}]}""", web))
    val said = listOf("80 → 8080/TCP · node 30080")
    assertEquals("one of them does", said, ports(port, web, podOf("ReplicaSet", "web-5d9c", ContainerPort(8080))))
    assertEquals("they declare none", said, ports(port, web, pod))
    val meshed = web.copy(spec = web.spec.copy(containers = web.spec.containers + ContainerSpec("quiet")))
    assertEquals("one of its containers declares none", said, ports(port, meshed))
    assertEquals("no pod", said, ports(port))
    assertEquals("headless", listOf("80 → 8080/TCP"), ports("""{"clusterIP":"None","ports":[{"port":80,"targetPort":8080}]}""", web))
  }

  @Test
  fun trafficKeptToTheMachineIsSaid() {
    val rows = ObjectFacts.service(service("""{"type":"NodePort","externalTrafficPolicy":"Local","internalTrafficPolicy":"Local"}""")).en()
    assertEquals(listOf("Type" to "NodePort", "From outside" to "only to pods of the machine it reaches", "From inside" to "only to pods of the same machine"), rows)
    assertEquals(listOf("Type" to "NodePort"), ObjectFacts.service(service("""{"type":"NodePort","externalTrafficPolicy":"Cluster","internalTrafficPolicy":"Cluster"}""")).en())
  }

  @Test
  fun aLoadBalancerSaysWhichAddressesMayReachIt() {
    fun from(spec: String) = ObjectFacts.service(service("{$spec}")).en().toMap()["Only from"]
    assertEquals("10.0.0.0/8, 192.0.2.0/24", from(""""type":"LoadBalancer","loadBalancerSourceRanges":["10.0.0.0/8","192.0.2.0/24"]"""))
    assertNull("every address", from(""""type":"LoadBalancer","loadBalancerSourceRanges":["0.0.0.0/0"]"""))
    assertNull("every address of both families", from(""""type":"LoadBalancer","loadBalancerSourceRanges":["0.0.0.0/0","::/0"]"""))
    assertEquals("IPv4 is limited", "10.0.0.0/8, ::/0", from(""""type":"LoadBalancer","loadBalancerSourceRanges":["10.0.0.0/8","::/0"]"""))
    assertNull("a field left from when it had one", from(""""type":"ClusterIP","loadBalancerSourceRanges":["10.0.0.0/8"]"""))
  }

  @Test
  fun thePodsTrafficGoesToFirstAreSaidWhereItIsNotKeptToAMachine() {
    fun traffic(spec: String) = ObjectFacts.service(service("{$spec}")).en().toMap()["Traffic"]
    assertEquals("to pods of the same zone first", traffic(""""trafficDistribution":"PreferSameZone""""))
    assertEquals("its first name", "to pods of the same zone first", traffic(""""trafficDistribution":"PreferClose""""))
    assertEquals("to pods of the same machine first", traffic(""""trafficDistribution":"PreferSameNode","internalTrafficPolicy":"Cluster""""))
    assertNull(traffic(""""trafficDistribution":"PreferSameZone","internalTrafficPolicy":"Local""""))
    assertNull(traffic(""""trafficDistribution":"PreferSameZone","internalTrafficPolicy":"Local","externalTrafficPolicy":"Local""""))
    assertEquals("from outside", "to pods of the same zone first", traffic(""""trafficDistribution":"PreferSameZone","internalTrafficPolicy":"Local","externalTrafficPolicy":"Cluster""""))
    assertNull(traffic(""""trafficDistribution":"PreferNext""""))
  }

  @Test
  fun aServiceThatSendsTrafficToPodsNotReadySaysSo() {
    fun row(value: String) = ObjectFacts.service(service("""{"clusterIP":"None","publishNotReadyAddresses":$value}""")).en().toMap()["Pods not ready"]
    assertEquals("get traffic too", row("true"))
    assertNull(row("false"))
  }

  @Test
  fun aSelectorThatPicksNoPodIsNamed() {
    val no = "No pod has app=web, tier=front: connections to this Service fail."
    assertEquals(Triple("No endpoint", no, PageHealth.FAIL), told(web, slices(), emptyList()))
    val notReady = "No ready pod behind this Service: connections to it fail."
    assertEquals(Triple("0 of 1 endpoints ready", notReady, PageHealth.FAIL), told(web, slices(slice("$http,$metrics,$admin", false))))
    assertEquals("pods that may not be listed", Triple("No endpoint", notReady, PageHealth.FAIL), told(web, slices(), null))
  }

  @Test
  fun aNamedPortThatNoPodHasIsNamed() {
    assertEquals(Triple("2 of 2 endpoints ready", null, null), told(web, slices(slice("$http,$metrics,$admin", true, true))))
    // The other ports answer: it asks for a look.
    assertEquals(Triple("2 of 2 endpoints ready", "No pod has a port named metrics: connections to port 9090 fail.", PageHealth.WARN), told(web, slices(slice("$http,$admin", true, true))))
    // The only port of a Service has no name, there nor in its slices.
    val single = service("""{"selector":{"app":"web"},"ports":[{"port":80,"targetPort":"web"}]}""")
    assertEquals(Triple("0 of 2 endpoints ready", "No pod has a port named web: connections to port 80 fail.", PageHealth.FAIL), told(single, slices(slice("", true, true))))
    assertEquals(Triple("1 of 1 endpoints ready", null, null), told(single, slices(slice("""{"name":"","port":8080}""", true))))
    // Some pods of a rollout have it: those answer.
    assertEquals(Triple("1 of 3 endpoints ready", null, null), told(single, slices(slice("", true, true), slice("""{"name":"","port":8080}""", true))))
  }

  @Test
  fun aHeadlessServiceMayDeclareNoPort() {
    assertEquals(Triple("1 of 1 endpoints ready", null, null), told(service("""{"clusterIP":"None","selector":{"app":"db"}}"""), slices(slice("", true))))
  }
}
