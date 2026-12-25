package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NamespaceDefaultsTest {

  private fun pod(note: String?, more: String = "", containers: String = """{"name":"app","resources":{"limits":{"memory":"512Mi"},"requests":{"memory":"512Mi","cpu":"100m"}}}""") =
    KubeClient.json.decodeFromString(
      KubePod.serializer(),
      """{"metadata":{"name":"api-1","namespace":"shop","annotations":{${note?.let { "\"kubernetes.io/limit-ranger\":\"$it\"" } ?: "\"a\":\"b\""}$more}},"spec":{"containers":[$containers]},"status":{"phase":"Running"}}""",
    )

  @Test
  fun aPodSaysWhatItWasGiven() {
    val note = "LimitRanger plugin set: cpu, memory request for container app; memory limit for container app; cpu request for init container setup"
    assertEquals(
      listOf(
        NamespaceDefaults.Given("app", "cpu", limit = false),
        NamespaceDefaults.Given("app", "memory", limit = false),
        NamespaceDefaults.Given("app", "memory", limit = true),
        NamespaceDefaults.Given("setup", "cpu", limit = false),
      ),
      NamespaceDefaults.of(pod(note)),
    )
    assertEquals(emptyList<NamespaceDefaults.Given>(), NamespaceDefaults.of(pod(null)))
    assertEquals("another writer's note", emptyList<NamespaceDefaults.Given>(), NamespaceDefaults.read("nothing to see"))
    assertEquals("an autoscaler set them after", emptyList<NamespaceDefaults.Given>(), NamespaceDefaults.of(pod(note, ""","vpaUpdates":"Pod resources updated by api: container 0: memory request"""")))
  }

  @Test
  fun aLineSaysWhichPartIsADefault() {
    val one = pod("LimitRanger plugin set: cpu, memory request for container app; memory limit for container app")
    assertEquals("both by namespace default", NamespaceDefaults.words("memory", listOf(one, one))?.en())
    assertEquals("request by namespace default", NamespaceDefaults.words("cpu", listOf(one))?.en())
    assertNull(NamespaceDefaults.words("ephemeral-storage", listOf(one)))
    val two = pod("LimitRanger plugin set: memory limit for container proxy", containers = """{"name":"app"},{"name":"proxy"}""")
    assertEquals("proxy: limit by namespace default", NamespaceDefaults.words("memory", listOf(two))?.en())
    val memory = ResourceUse.lines(PodAsks(PodAsk(emptyMap(), false), emptyList()), listOf(one), null).first { it.resource == "memory" }
    assertEquals("both by namespace default", memory.words(0.85)?.en())
  }

  @Test
  fun aWorkloadAsksForWhatItsPodsWereGiven() {
    val template = ResourceUse.asks(KubeClient.json.parseToJsonElement("""{"spec":{"template":{"spec":{"containers":[{"name":"app"}]}}}}""").jsonObject, "Deployment")!!
    val pod = pod("LimitRanger plugin set: memory limit for container app")
    assertEquals("CPU 100m, no limit · memory 512Mi", ResourceUse.line(ResourceUse.containers(ResourceUse.asMade(template, listOf(pod, pod)), null, null).single().second).en())
    assertEquals("pods of two rollouts", template, ResourceUse.asMade(template, listOf(pod, pod(null, containers = """{"name":"app"}"""))))
    assertEquals("none runs", template, ResourceUse.asMade(template, emptyList()))
  }

  @Test
  fun aRangeGivesToAContainerThatNamesNone() {
    val ranges =
      listOf(
        """{"spec":{"limits":[{"type":"Pod","max":{"cpu":"4"}}]}}""",
        """{"spec":{"limits":[{"type":"Container","default":{"memory":"512Mi"},"defaultRequest":{"memory":"256Mi","cpu":"100m"}}]}}""",
      ).map { KubeClient.json.parseToJsonElement(it).jsonObject }
    assertEquals("512Mi", NamespaceDefaults.gives(ranges, "memory", limit = true))
    assertEquals("256Mi", NamespaceDefaults.gives(ranges, "memory", limit = false))
    assertNull(NamespaceDefaults.gives(ranges, "cpu", limit = true))
    fun instead(limit: Boolean, vararg own: Pair<String, String>) = NamespaceDefaults.instead(own.toMap(), ranges, "memory", limit)?.en()
    assertEquals("Namespace default: 256Mi", instead(limit = false))
    assertEquals("its own limit comes first", "Same as the limit: 2Gi", instead(limit = false, "limits.memory" to "2Gi"))
    assertEquals("a limit about to be removed", "Namespace default: 512Mi", instead(limit = true, "limits.memory" to "2Gi"))
  }
}
