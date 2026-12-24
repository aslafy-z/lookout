package casa.nerds.lookout.ui.components

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import java.math.BigDecimal
import kotlin.math.floor
import kotlin.math.log10

/** A size a chart's axis can count in, and how a number of it reads. */
class AxisSize(val size: BigDecimal, val label: (BigDecimal) -> Txt)

/** What the values of a chart count: its axis steps in one of [sizes] and names it on each label. */
enum class ChartUnit(val sizes: List<AxisSize>, val whole: Boolean = false) {
  CORES(
    listOf(
      AxisSize(BigDecimal("0.001")) { raw("${it.plain()} m") },
      // A fraction of a core takes the plural form, as "0.5 cores" does in English.
      AxisSize(BigDecimal.ONE) { plural(R.plurals.metrics_axis_cores, if (it.compareTo(BigDecimal.ONE) == 0) 1 else 2, it.plain()) },
    )
  ),
  BYTES(listOf("KiB", "MiB", "GiB", "TiB").mapIndexed { i, name -> AxisSize(BigDecimal(1024).pow(i + 1)) { raw("${it.plain()} $name") } }),
  BYTES_PER_SECOND(listOf("B/s", "kB/s", "MB/s").mapIndexed { i, name -> AxisSize(BigDecimal(1000).pow(i)) { raw("${it.plain()} $name") } }),
  PERCENT(listOf(AxisSize(BigDecimal.ONE) { raw("${it.plain()} %") })),
  COUNT(listOf(AxisSize(BigDecimal.ONE) { raw(it.plain()) }), whole = true),
  /** A load average: a count that takes fractions. */
  LOAD(listOf(AxisSize(BigDecimal.ONE) { raw(it.plain()) })),
  CELSIUS(listOf(AxisSize(BigDecimal.ONE) { raw("${it.plain()} °C") })),
  /** What a rule of the cluster measures, in no unit Lookout knows. */
  NUMBER(listOf("", " k", " M", " G").mapIndexed { i, name -> AxisSize(BigDecimal(1000).pow(i)) { raw("${it.plain()}$name") } }),
  SECONDS(listOf(1 to "s", 60 to "min", 3600 to "h", 86_400 to "d").map { (size, name) -> AxisSize(BigDecimal(size)) { raw("${it.plain()} $name") } }),
}

/** A gridline of a value axis: where it sits, in the unit of the data, and what its label says. */
data class AxisTick(val value: Double, val label: Txt)

/**
 * The gridlines of a value axis from zero to just past [top]: one to [intervals] equal steps of a
 * nice number of [unit] (1, 2, 2.5, 3, 4, 5, 6 or 8 times a power of ten), whichever ends closest
 * above [top], the more steps on a tie. The size of the unit is the one [top] reads in, or the next
 * one up when the axis ends as close and on one of it at least: 0.95 cores read 0, 0.5 and 1 core,
 * not 0 to 1000 m, while 0.42 cores read 0, 250 and 500 m.
 */
fun valueAxis(top: Double, unit: ChartUnit, intervals: Int): List<AxisTick> {
  val reach = if (top.isFinite() && top > 0) top else 0.0
  val at = unit.sizes.indexOfLast { it.size.toDouble() <= reach }.coerceAtLeast(0)
  val (size, steps) =
    unit.sizes
      .drop(at)
      .take(2)
      .map { size -> size to niceSteps(reach / size.size.toDouble(), intervals, unit.whole) }
      .filterIndexed { i, (_, steps) -> i == 0 || steps.first * BigDecimal(steps.second) >= BigDecimal.ONE }
      .minWith(compareBy<Pair<AxisSize, Pair<BigDecimal, Int>>> { (size, steps) -> steps.first * BigDecimal(steps.second) * size.size }.thenByDescending { it.first.size })
  val (step, count) = steps
  return (0..count).map { i ->
    val number = step * BigDecimal(i)
    AxisTick((number * size.size).toDouble(), if (i == 0) raw("0") else size.label(number))
  }
}

/** The nice step and the count of steps, at most [intervals], whose end comes closest above [top]. */
internal fun niceSteps(top: Double, intervals: Int, whole: Boolean): Pair<BigDecimal, Int> =
  (1..intervals.coerceAtLeast(1)).map { n -> niceStep(top / n, whole) to n }.minWith(compareBy<Pair<BigDecimal, Int>> { (step, n) -> step * BigDecimal(n) }.thenByDescending { it.second })

/** The smallest nice number at least [target]; a whole one when [whole]. */
internal fun niceStep(target: Double, whole: Boolean): BigDecimal {
  if (target <= 0 || (whole && target <= 1)) return BigDecimal.ONE
  val power = floor(log10(target)).toInt()
  return (power..power + 1)
    .flatMap { e -> MANTISSAS.map { it.scaleByPowerOfTen(e) } }
    .first { step -> step.toDouble() >= target * (1 - 1e-9) && (!whole || step.stripTrailingZeros().scale() <= 0) }
}

private val MANTISSAS = listOf("1", "2", "2.5", "3", "4", "5", "6", "8").map(::BigDecimal)

/** The number without trailing zeros or an exponent: 0.5, 4, 250. */
private fun BigDecimal.plain(): String = stripTrailingZeros().toPlainString()
