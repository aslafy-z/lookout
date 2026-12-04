package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.KubeClient
import org.junit.Assert.assertEquals
import org.junit.Test

class PromTest {

  @Test
  fun parsesAMatrix() {
    val json =
      """{"status":"success","data":{"resultType":"matrix","result":[{"metric":{"pod":"p"},"values":[[1796405700,"0.25"],[1796405760.5,"0.5"],[1796405820,"NaN"]]}]}}"""
    val series = Prom.parse(KubeClient.json.decodeFromString(RangeResponse.serializer(), json)).single()
    assertEquals(mapOf("pod" to "p"), series.labels)
    assertEquals(listOf(0.25, 0.5), series.points.map { it.value }.filter { !it.isNaN() })
    assertEquals(1796405760500, series.points[1].time.toEpochMilli())
  }

  @Test
  fun escapesPodNamesInMatchers() {
    assertEquals("""pod=~"a|b\\.c"""", Prom.podMatcher(listOf("a", "b.c")))
  }

  @Test(expected = IllegalStateException::class)
  fun surfacesQueryErrors() {
    Prom.parse(RangeResponse(status = "error", error = "bad query"))
  }
}
