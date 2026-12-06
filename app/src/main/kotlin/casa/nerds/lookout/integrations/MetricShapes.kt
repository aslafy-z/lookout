package casa.nerds.lookout.integrations

import kotlin.math.roundToInt

/** Restarts per bar of a window; [bars] is null when kube-state-metrics, which counts them, is not scraped. */
data class RestartHistory(val bars: List<Double>?) {
  /** A whole number: Prometheus extrapolates an increase to a fraction. */
  val total: Int
    get() = bars.orEmpty().sum().roundToInt()
}

/** How full one claim is over time: [percent] of its capacity, and its latest sizes in bytes. */
data class VolumeFill(val claim: String, val percent: List<Point>, val used: Double?, val capacity: Double?) {
  val now: Double?
    get() = percent.lastOrNull()?.value

  val warn: Boolean
    get() = (now ?: 0.0) >= WARN_PERCENT

  /** Points of percent gained (or lost, negative) between the first and the last point. */
  val trend: Double?
    get() = if (percent.size < 2) null else percent.last().value - percent.first().value

  companion object {
    const val WARN_PERCENT = 85.0
  }
}

/** Series from the metrics backend shaped into what the charts draw. */
object MetricShapes {

  /**
   * One fill per claim of [claims], in that order, from the per-claim series of
   * [Prom.volumeUsed] and [Prom.volumeCapacity] joined by time. A claim the kubelet reports
   * nothing about (not mounted, or a volume type without stats) gets an empty fill.
   */
  fun volumeFills(claims: List<String>, used: List<Series>, capacity: List<Series>): List<VolumeFill> {
    fun of(series: List<Series>, claim: String) = series.firstOrNull { it.labels["persistentvolumeclaim"] == claim }?.points.orEmpty().filter { !it.value.isNaN() }
    return claims.map { claim ->
      val capacityAt = of(capacity, claim).associate { it.time to it.value }
      val measured = of(used, claim).filter { (capacityAt[it.time] ?: 0.0) > 0 }
      val last = measured.lastOrNull()
      VolumeFill(claim, measured.map { Point(it.time, it.value * 100 / capacityAt.getValue(it.time)) }, last?.value, last?.let { capacityAt[it.time] })
    }
  }

  /**
   * The last [bars] counts of a restart series. A range answers one point more than it has
   * steps, and the first one counts the step before the window.
   */
  fun restartBars(points: List<Point>, bars: Int): List<Double> = points.map { it.value }.filter { !it.isNaN() }.takeLast(bars).map { it.coerceAtLeast(0.0) }
}
