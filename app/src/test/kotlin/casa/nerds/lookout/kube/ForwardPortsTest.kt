package casa.nerds.lookout.kube

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import casa.nerds.lookout.text.en

class ForwardPortsTest {

  private fun json(text: String): JsonObject = Json.decodeFromString(JsonObject.serializer(), text)

  private fun pod(name: String, ready: Boolean = true, ports: String = """{"name":"http","containerPort":8080}""", phase: String = "Running", extra: String = "") =
    json(
      """{"metadata":{"name":"$name"$extra},"spec":{"containers":[{"name":"app","ports":[$ports]}]},
        "status":{"phase":"$phase","conditions":[{"type":"Ready","status":"${if (ready) "True" else "False"}"}]}}"""
    )

  @Test
  fun aPodOffersItsTcpPortsOnce() {
    val pod =
      json(
        """{"metadata":{"name":"web-1"},"spec":{
          "initContainers":[{"name":"proxy","ports":[{"name":"admin","containerPort":15000}]}],
          "containers":[{"name":"app","ports":[{"name":"http","containerPort":8080},{"containerPort":9102},{"containerPort":53,"protocol":"UDP"}]},
                        {"name":"twin","ports":[{"containerPort":8080}]}]}}"""
      )
    assertEquals(
      listOf(ForwardPort("web-1", 8080, "http", scheme = "http"), ForwardPort("web-1", 9102), ForwardPort("web-1", 15000, "admin")),
      ForwardPorts.ofPod(pod),
    )
  }

  @Test
  fun aPodWithoutDeclaredPortsOffersNone() {
    assertEquals(emptyList<ForwardPort>(), ForwardPorts.ofPod(json("""{"metadata":{"name":"web-1"},"spec":{"containers":[{"name":"app"}]}}""")))
  }

  @Test
  fun aServicePortLeadsToItsTargetInTheFirstReadyPod() {
    val service = json("""{"spec":{"selector":{"app":"web"},"ports":[{"name":"web","port":80,"targetPort":"http"},{"port":9102,"targetPort":9102},{"port":53,"protocol":"UDP"},{"port":7000}]}}""")
    val pods = listOf(pod("web-c"), pod("web-a", ready = false), pod("web-b"))
    assertEquals(
      listOf(ForwardPort("web-b", 8080, "web", 80, "http"), ForwardPort("web-b", 9102, null, 9102), ForwardPort("web-b", 7000, null, 7000)),
      ForwardPorts.ofService(service, pods),
    )
  }

  @Test
  fun aNamedTargetNoContainerDeclaresIsLeftOut() {
    val service = json("""{"spec":{"ports":[{"port":80,"targetPort":"metrics"}]}}""")
    assertEquals(emptyList<ForwardPort>(), ForwardPorts.ofService(service, listOf(pod("web-a"))))
  }

  @Test
  fun aServiceWithoutAReadyPodOffersNothing() {
    val service = json("""{"spec":{"ports":[{"port":80,"targetPort":8080}]}}""")
    assertEquals(emptyList<ForwardPort>(), ForwardPorts.ofService(service, listOf(pod("web-a", ready = false), pod("web-b", phase = "Pending"))))
    assertEquals(emptyList<ForwardPort>(), ForwardPorts.ofService(service, emptyList()))
  }

  @Test
  fun aPodAskedToGoIsNotReady() {
    assertTrue(ForwardPorts.ready(pod("web-a")))
    assertFalse(ForwardPorts.ready(pod("web-a", extra = ""","deletionTimestamp":"2026-01-01T00:00:00Z"""")))
  }

  @Test
  fun aWorkloadForwardsToAReadyPodElseToOneThatRuns() {
    fun pod(name: String, ready: Boolean, state: String = "running", phase: String = "Running", going: Boolean = false) =
      KubeClient.json.decodeFromString(
        KubePod.serializer(),
        """{"metadata":{"name":"$name"${if (going) ""","deletionTimestamp":"2026-01-01T00:00:00Z"""" else ""}},"spec":{"containers":[{"name":"app"}]},
          "status":{"phase":"$phase","conditions":[{"type":"Ready","status":"${if (ready) "True" else "False"}"}],"containerStatuses":[{"name":"app","state":{"$state":{}}}]}}""",
      )
    assertEquals("web-c", ForwardPorts.taken(listOf(pod("web-a", ready = false), pod("web-d", ready = true), pod("web-c", ready = true)))?.metadata?.name)
    // As kubectl takes a pod that fails its probe: its ports are what one wants to see then.
    assertEquals("web-b", ForwardPorts.taken(listOf(pod("web-c", ready = false), pod("web-b", ready = false), pod("web-a", ready = false, state = "waiting")))?.metadata?.name)
    assertNull(ForwardPorts.taken(listOf(pod("web-a", ready = false, going = true), pod("web-b", ready = false, phase = "Pending"))))
  }

  @Test
  fun theSelectorIsWrittenAsAQueryValue() {
    assertEquals("app=web,tier=front", ForwardPorts.selector(json("""{"spec":{"selector":{"app":"web","tier":"front"}}}""")))
    assertNull(ForwardPorts.selector(json("""{"spec":{"type":"ExternalName"}}""")))
    assertNull(ForwardPorts.selector(json("""{"spec":{"selector":{}}}""")))
  }

  @Test
  fun theSchemeIsGuessedFromNameProtocolAndNumber() {
    assertEquals("http", ForwardPorts.scheme("http", 12345))
    assertEquals("http", ForwardPorts.scheme(null, 8080))
    assertEquals("http", ForwardPorts.scheme("web", 1))
    assertEquals("https", ForwardPorts.scheme("https", 12345))
    assertEquals("https", ForwardPorts.scheme(null, 8443))
    assertEquals("https", ForwardPorts.scheme("api", 6000, "HTTPS"))
    assertNull(ForwardPorts.scheme("postgres", 5432))
    assertNull(ForwardPorts.scheme(null, 6379))
  }

  @Test
  fun aServiceWithASelectorAndATcpPortCanBeForwarded() {
    // Named, by-number and absent target ports, and every type that selects pods.
    listOf(
      """{"spec":{"selector":{"app":"web"},"ports":[{"name":"web","port":9090,"targetPort":"http"}]}}""",
      """{"spec":{"type":"NodePort","selector":{"app":"web"},"ports":[{"port":80,"targetPort":80}]}}""",
      """{"spec":{"type":"LoadBalancer","selector":{"app":"web"},"ports":[{"port":80}]}}""",
      """{"spec":{"clusterIP":"None","selector":{"app":"web"},"ports":[{"port":80}]}}""",
    ).forEach { assertNull(it, ForwardPorts.serviceBlock(json(it))) }
  }

  @Test
  fun aServiceWithoutAPodOrATcpPortSaysWhy() {
    assertEquals("No pod to forward to: this Service selects no pods.", ForwardPorts.serviceBlock(json("""{"spec":{"type":"ExternalName","externalName":"example.com"}}"""))?.en())
    assertEquals("No pod to forward to: this Service selects no pods.", ForwardPorts.serviceBlock(json("""{"spec":{"ports":[{"port":80}]}}"""))?.en())
    assertEquals("No port to forward: this Service declares no TCP port.", ForwardPorts.serviceBlock(json("""{"spec":{"clusterIP":"None","selector":{"app":"web"}}}"""))?.en())
    assertEquals("No port to forward: this Service declares no TCP port.", ForwardPorts.serviceBlock(json("""{"spec":{"selector":{"app":"dns"},"ports":[{"port":53,"protocol":"UDP"}]}}"""))?.en())
  }
}
