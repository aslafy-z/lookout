package casa.nerds.lookout.integrations

import kotlin.math.roundToInt

/** Restarts per bar of a window; [bars] is null when kube-state-metrics, which counts them, is not scraped. */
data class RestartHistory(val bars: List<Double>?) {
  /** A whole number: Prometheus extrapolates an increase to a fraction. */
  val total: Int
    get() = bars.orEmpty().sum().roundToInt()
}

/** Series from the metrics backend shaped into what the charts draw. */
object MetricShapes {

  /**
   * The last [bars] counts of a restart series. A range answers one point more than it has
   * steps, and the first one counts the step before the window.
   */
  fun restartBars(points: List<Point>, bars: Int): List<Double> = points.map { it.value }.filter { !it.isNaN() }.takeLast(bars).map { it.coerceAtLeast(0.0) }
}
