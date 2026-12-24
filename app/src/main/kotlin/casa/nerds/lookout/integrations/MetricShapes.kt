package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import java.time.Instant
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
    val WARN_PERCENT = Attention.VOLUME_WARN.toDouble()
  }
}

/** A container its CPU limit stopped for a [share] of a window, from 0 to 1. [alone] says no other of its pods has a limit, so it needs no name. */
data class CpuHeld(val container: String, val share: Double, val alone: Boolean) {
  val said: Txt
    get() = (share * 100).roundToInt().let { if (alone) txt(R.string.metrics_cpu_held, it) else txt(R.string.metrics_cpu_held_by, container, it) }
}

/** Series from the metrics backend shaped into what the charts draw. */
object MetricShapes {

  /** The container of [series] ([Prom.cpuHeld]) that was held back the most over their window, when that is [HELD] of the time or more. */
  fun cpuHeld(series: List<Series>): CpuHeld? =
    series
      .mapNotNull { s -> s.points.map { it.value }.filterNot { it.isNaN() }.takeIf { it.isNotEmpty() }?.let { CpuHeld(s.labels["container"].orEmpty(), it.average(), alone = series.size == 1) } }
      .maxByOrNull { it.share }
      ?.takeIf { it.share >= HELD }

  /** What Kubernetes' own alert on it takes (CPUThrottlingHigh): under it, a limit does what it is for. */
  const val HELD = 0.25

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
   * A restart series as [bars] counts, the last one ending at [end], each [step] seconds wide.
   * A point goes to the bar of its time, so a series that starts late or has gaps keeps its
   * place and the bars without a point stay empty. A range answers one point more than it has
   * steps: the first one counts the step before the window and is left out.
   */
  fun restartBars(points: List<Point>, bars: Int, step: Long, end: Instant): List<Double> {
    val counts = DoubleArray(bars)
    for (point in points) {
      if (point.value.isNaN()) continue
      val fromEnd = ((end.epochSecond - point.time.epochSecond).toDouble() / step).roundToInt()
      val bar = bars - 1 - fromEnd
      if (bar in 0 until bars) counts[bar] = point.value.coerceAtLeast(0.0)
    }
    return counts.toList()
  }
}
