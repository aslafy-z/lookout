package casa.nerds.lookout.kube

import java.math.BigDecimal
import java.math.RoundingMode

/** The sizes a volume is offered to grow to. */
object VolumeSizes {
  /** The sizes offered over [size], in its unit: half as much again, twice, three and five times. None for a size that does not read. */
  fun larger(size: String): List<String> {
    val (number, unit) = SIZE.matchEntire(size)?.destructured ?: return emptyList()
    val now = number.toBigDecimal()
    if (now.signum() == 0) return emptyList()
    return STEPS.map { step -> (now * step).setScale(if (now < BigDecimal.TEN) 1 else 0, RoundingMode.CEILING).stripTrailingZeros().toPlainString() + unit }
  }

  private val SIZE = Regex("""(\d+(?:\.\d+)?)([A-Za-z]*)""")

  private val STEPS = listOf("1.5", "2", "3", "5").map(::BigDecimal)
}
