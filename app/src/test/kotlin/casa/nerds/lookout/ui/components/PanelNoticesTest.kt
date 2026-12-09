package casa.nerds.lookout.ui.components

import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.data.Scope
import casa.nerds.lookout.data.Source
import casa.nerds.lookout.data.toNotice
import casa.nerds.lookout.kube.KubeApiException
import java.net.SocketTimeoutException
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class PanelNoticesTest {
  private val prometheus = Source("prometheus|")
  private val since = Instant.parse("2026-12-09T14:02:00Z")
  private val forbidden = ReadFailure.of(KubeApiException(403, "services \"prometheus\" is forbidden: cannot get services/proxy")).toNotice(Scope.SECTION, source = prometheus)

  @Test
  fun chartsThatFailAlikeAreToldOnceByThePanel() {
    val told = panelNotices(mapOf("cpu" to forbidden, "memory" to forbidden, "network" to forbidden))
    assertEquals(listOf(forbidden.copy(scope = Scope.PAGE)), told.shared.map { it.copy(scope = Scope.PAGE) })
    assertEquals(setOf("cpu", "memory", "network"), told.covered)
  }

  @Test
  fun chartsDrawnBeforeAreOldTogetherFromTheOldestRead() {
    val timeout = ReadFailure.of(SocketTimeoutException("timeout")).toNotice(Scope.SECTION, source = prometheus)
    val told = panelNotices(mapOf("cpu" to timeout.stale(since.plusSeconds(3)), "memory" to timeout.stale(since)))
    assertEquals(1, told.shared.size)
    assertEquals(since, (told.shared.single().freshness as casa.nerds.lookout.data.Freshness.Stale).since)
  }

  @Test
  fun aChartAloneWithItsProblemKeepsIt() {
    val timeout = ReadFailure.of(SocketTimeoutException("timeout")).toNotice(Scope.SECTION, source = prometheus)
    val told = panelNotices(mapOf("cpu" to forbidden, "memory" to timeout))
    assertEquals(emptyList<Any>(), told.shared)
    assertEquals(emptySet<String>(), told.covered)
  }
}
