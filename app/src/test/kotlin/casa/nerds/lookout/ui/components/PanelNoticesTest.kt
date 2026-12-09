package casa.nerds.lookout.ui.components

import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.data.Freshness
import casa.nerds.lookout.data.Presentation
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.data.Scope
import casa.nerds.lookout.data.Source
import casa.nerds.lookout.data.toNotice
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.text.en
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PanelNoticesTest {
  private val prometheus = Source("prometheus|")
  private val since = Instant.parse("2026-12-09T14:02:00Z")
  private val refused = ReadFailure.of(KubeApiException(403, "services \"prometheus\" is forbidden: cannot get services/proxy"))
  private val forbidden = refused.toNotice(Scope.SECTION, source = prometheus)
  private val serverError = ReadFailure.of(KubeApiException(500, "internal error")).toNotice(Scope.SECTION, source = prometheus)

  @Test
  fun chartsThatFailAlikeAreToldOnceByThePanelInline() {
    val told = panelNotices(mapOf("cpu" to forbidden, "memory" to forbidden, "network" to forbidden))
    val shared = told.shared.single()
    assertEquals(Scope.SECTION, shared.scope)
    assertEquals(Presentation.INLINE, shared.presentation)
    assertEquals(forbidden, shared)
    assertEquals(setOf("cpu", "memory", "network"), told.covered)
  }

  @Test
  fun chartsDrawnBeforeAreOldTogetherFromTheOldestRead() {
    val told = panelNotices(mapOf("cpu" to serverError.stale(since.plusSeconds(3)), "memory" to serverError.stale(since)))
    val shared = told.shared.single()
    assertEquals(Freshness.Stale(since), shared.freshness)
    assertEquals(Presentation.INLINE, shared.presentation)
  }

  @Test
  fun drawnAndNeverDrawnChartsAreToldApart() {
    // The same 403 over two charts drawn before and two never read: what is old and what is missing are two notices.
    val told = panelNotices(mapOf("cpu" to forbidden.stale(since), "memory" to forbidden.stale(since), "network" to forbidden, "fs" to forbidden))
    assertEquals(2, told.shared.size)
    assertEquals(setOf("cpu", "memory", "network", "fs"), told.covered)
  }

  @Test
  fun aChartAloneWithItsProblemKeepsIt() {
    val told = panelNotices(mapOf("cpu" to forbidden, "memory" to serverError))
    assertEquals(emptyList<Any>(), told.shared)
    assertEquals(emptySet<String>(), told.covered)
  }

  @Test
  fun aChartIsMissingBeforeItIsDrawnAndDatedAfter() {
    val missing = chartNotice(MetricLine.FAILED, refused, 0, prometheus)!!
    assertEquals(Freshness.Missing, missing.freshness)
    assertEquals(prometheus, missing.source)
    assertEquals(FailureKind.FORBIDDEN.toNotice().title.en(), missing.title.en())
    assertEquals(Freshness.Stale(since), chartNotice(MetricLine.STALE, refused, since.toEpochMilli(), prometheus)!!.freshness)
    assertNull(chartNotice(MetricLine.READING, refused, 0, prometheus))
    assertNull(chartNotice(MetricLine.NONE, refused, 0, prometheus))
  }

  @Test
  fun aFailureOfNoKnownKindIsTitledMetricsNotRead() {
    assertEquals("Metrics not read", chartNotice(MetricLine.FAILED, ReadFailure.of(KubeApiException(409, "conflict")), 0, prometheus)!!.title.en())
  }
}
