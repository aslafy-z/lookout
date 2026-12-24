package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MemoryFullTest {
  private fun pod(ready: Boolean = false, limit: String? = "512Mi", more: String = "", state: String = "running", last: String = "OOMKilled"): KubePod =
    KubeClient.json.decodeFromString(
      KubePod.serializer(),
      """{"metadata":{"name":"traces-1","namespace":"shop"},"spec":{"containers":[{"name":"traces","resources":{"limits":{${limit?.let { "\"memory\":\"$it\"" }.orEmpty()}}}}$more]},"status":{"phase":"Running","conditions":[{"type":"Ready","status":"${if (ready) "True" else "False"}","lastTransitionTime":"2026-12-24T22:23:00Z"}],"containerStatuses":[{"name":"traces","ready":$ready,"state":{"$state":{}},"lastState":{"terminated":{"reason":"$last","exitCode":137}}}]}}""",
    )

  private fun use(mebibytes: Int) = PodsUse(mapOf("traces-1" to mapOf("traces" to NodeUsage(0.5, mebibytes * 1024.0 * 1024.0))))

  private fun said(pod: KubePod, mebibytes: Int = 511): String? = ResourceUse.full(listOf(pod), use(mebibytes))?.said?.en()

  @Test
  fun aContainerNotReadyAtItsLimitSaysSo() {
    assertEquals("Memory at its limit: 511Mi of 512Mi", said(pod()))
    assertEquals("which of its containers", "traces: Memory at its limit: 511Mi of 512Mi", said(pod(more = """,{"name":"proxy"}""")))
  }

  @Test
  fun nothingIsSaidOfOneThatMayBeWell() {
    assertNull("it is ready", said(pod(ready = true)))
    assertNull("room left", said(pod(), 480))
    assertNull("never killed for it: it may read files", said(pod(last = "Error")))
    assertNull("no limit", said(pod(limit = null)))
    assertNull("it does not run", said(pod(state = "terminated")))
    assertNull("not measured", ResourceUse.full(listOf(pod()), PodsUse(emptyMap())))
  }
}
