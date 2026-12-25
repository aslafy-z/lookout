package casa.nerds.lookout.kube

import casa.nerds.lookout.text.en
import org.junit.Assert.assertEquals
import org.junit.Test

/** What the events of a pod tell of a container its kubelet stopped for a probe. */
class ProbeStopsTest {
  private val pod =
    KubeClient.json.decodeFromString(
      KubePod.serializer(),
      """{"metadata":{"name":"web-1","namespace":"shop","uid":"p1"},"spec":{"containers":[{"name":"web"},{"name":"proxy"}]},
        "status":{"phase":"Running","containerStatuses":[
          {"name":"web","restartCount":4,"state":{"waiting":{"reason":"CrashLoopBackOff"}},
           "lastState":{"terminated":{"exitCode":137,"reason":"Error","startedAt":"2026-12-24T10:00:00Z","finishedAt":"2026-12-24T10:02:30Z"}}},
          {"name":"proxy","restartCount":0,"state":{"running":{"startedAt":"2026-12-24T09:00:00Z"}}}]}}""",
    )

  private fun event(reason: String, message: String, at: String, uid: String = "p1") =
    KubeEvent(
      ObjectMeta(name = "$reason-$at", namespace = "shop", uid = "$reason-$at"),
      ObjectReference(kind = "Pod", name = "web-1", namespace = "shop", uid = uid),
      reason,
      message,
      if (reason == "Unhealthy") "Warning" else "Normal",
      lastTimestamp = "2026-12-24T$at",
    )

  private val stopped = event("Killing", "Container web failed liveness probe, will be restarted", "10:02:00Z")

  private fun said(vararg events: KubeEvent): String? = ProbeStops.of(listOf(pod), events.toList())["web-1"]?.en()

  @Test
  fun theProbeThatStoppedTheLastRunIsNamedWithItsAnswer() {
    val answer = event("Unhealthy", "Liveness probe failed: HTTP probe failed with statuscode: 500", "10:02:00Z")
    val ready = event("Unhealthy", "Readiness probe failed: connection refused", "10:02:20Z")
    assertEquals("Stopped by its liveness probe: HTTP probe failed with statuscode: 500", said(ready, answer, stopped))
    assertEquals("without its answer", "Stopped by its liveness probe", said(ready, stopped))
    assertEquals("Stopped by its startup probe", said(event("Killing", "Container web failed startup probe, will be restarted", "10:02:00Z")))
  }

  @Test
  fun aRunThatEndedByItselfNamesNoProbe() {
    assertEquals("of a run before", null, said(stopped.copy(lastTimestamp = "2026-12-24T09:58:00Z")))
    assertEquals("of the run after, which it stops now", null, said(stopped.copy(lastTimestamp = "2026-12-24T10:06:00Z")))
    assertEquals("of the other container", null, said(event("Killing", "Container proxy failed liveness probe, will be restarted", "10:02:00Z")))
    assertEquals("of an earlier pod of that name", null, said(event("Killing", "Container web failed liveness probe, will be restarted", "10:02:00Z", uid = "p0")))
    assertEquals("a pod asked to go", null, said(event("Killing", "Stopping container web", "10:02:00Z")))
  }
}
