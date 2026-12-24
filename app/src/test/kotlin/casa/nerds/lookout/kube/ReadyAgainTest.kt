package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

/** What the events of a pod tell of a time it was not ready, once it is again. */
class ReadyAgainTest {
  private val now = Instant.parse("2026-12-24T12:00:00Z")

  private fun pod(name: String, readySince: String, started: String = "2026-12-24T08:00:00Z", ready: String = "True") =
    KubeClient.json.decodeFromString(
      KubePod.serializer(),
      """{"metadata":{"name":"$name","namespace":"shop","uid":"uid-$name"},"spec":{"containers":[{"name":"web"}]},
        "status":{"phase":"Running","conditions":[{"type":"Ready","status":"$ready","lastTransitionTime":"$readySince"}],
          "containerStatuses":[{"name":"web","ready":${ready == "True"},"state":{"running":{"startedAt":"$started"}}}]}}""",
    )

  private fun failed(name: String, at: String, message: String = "Readiness probe failed: HTTP probe failed with statuscode: 503") =
    KubeEvent(ObjectMeta(name = "$name-$at", namespace = "shop", uid = "$name-$at"), ObjectReference(kind = "Pod", name = name, namespace = "shop", uid = "uid-$name"), "Unhealthy", message, "Warning", lastTimestamp = at)

  private fun said(pods: List<KubePod>, vararg events: KubeEvent, named: Boolean = false): String? = ReadyAgain.of(pods, events.toList(), named, now)?.en()

  private val back = pod("web-1", readySince = "2026-12-24T11:56:00Z")
  private val probe = failed("web-1", "2026-12-24T11:55:50Z")

  @Test
  fun aPodBackInItsServicesSaysUntilWhenItWasOut() {
    assertEquals("Was not ready until 4 min ago\nReadiness probe failed: HTTP probe failed with statuscode: 503", said(listOf(back), probe))
    val lines = failed("web-1", "2026-12-24T11:55:50Z", "Readiness probe failed: no route to the database\nat Pool.get\n")
    assertEquals("the first line of a script", "Was not ready until 4 min ago\nReadiness probe failed: no route to the database", said(listOf(back), lines))
  }

  @Test
  fun aWorkloadNamesTheLastOfItsPodsToComeBack() {
    val before = pod("web-2", readySince = "2026-12-24T11:20:00Z")
    val well = pod("web-3", readySince = "2026-12-24T08:00:10Z")
    val events = arrayOf(probe, failed("web-2", "2026-12-24T11:19:55Z"))
    assertEquals("web-1 was not ready until 4 min ago · 1 more in the last hour\nReadiness probe failed: HTTP probe failed with statuscode: 503", said(listOf(before, back, well), *events, named = true))
    assertEquals("web-2 was not ready until 40 min ago\nReadiness probe failed: HTTP probe failed with statuscode: 503", said(listOf(before, well), *events, named = true))
  }

  @Test
  fun aPodThatNeverLeftSaysNothing() {
    assertEquals("still out", null, said(listOf(pod("web-1", readySince = "2026-12-24T11:56:00Z", ready = "False")), probe))
    assertEquals("it was starting", null, said(listOf(pod("web-1", readySince = "2026-12-24T11:56:00Z", started = "2026-12-24T11:52:00Z")), probe))
    assertEquals("over an hour ago", null, said(listOf(pod("web-1", readySince = "2026-12-24T10:56:00Z")), failed("web-1", "2026-12-24T10:55:50Z")))
    assertEquals("its machine was gone, its probe had failed long before", null, said(listOf(back), failed("web-1", "2026-12-24T11:20:00Z")))
    assertEquals("another probe", null, said(listOf(back), failed("web-1", "2026-12-24T11:55:50Z", "Liveness probe failed: connection refused")))
    assertEquals("an earlier pod of that name", null, said(listOf(back), probe.copy(involvedObject = probe.involvedObject.copy(uid = "old"))))
  }
}
