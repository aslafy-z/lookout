package casa.nerds.lookout.kube

import java.math.BigInteger

/** Addresses and the ranges a policy writes ("10.0.0.0/8", "2001:db8::/32"), read without asking any resolver. */
object IpRange {
  /** Whether [ip] is in [range]; null when either is not an address as written, false across IPv4 and IPv6. */
  fun holds(range: String, ip: String): Boolean? {
    val base = bytes(range.substringBefore('/')) ?: return null
    val address = bytes(ip) ?: return null
    if (base.size != address.size) return false
    val size = base.size * 8
    val prefix = if ('/' in range) range.substringAfter('/').toIntOrNull()?.takeIf { it in 0..size } ?: return null else size
    return BigInteger(1, base).shiftRight(size - prefix) == BigInteger(1, address).shiftRight(size - prefix)
  }

  /** Whether [ip] is from [first] to [last], both in it; null when one of them is not an address as written, false across IPv4 and IPv6. */
  fun between(first: String, last: String, ip: String): Boolean? {
    val (from, to, address) = listOf(first, last, ip).map { bytes(it) ?: return null }
    if (from.size != address.size || to.size != address.size) return false
    return BigInteger(1, address) in BigInteger(1, from)..BigInteger(1, to)
  }

  /** Whether [a] and [b] are one address, however each is written: `2001:db8:0:0::5` is `2001:db8::5`. */
  fun same(a: String, b: String): Boolean = a == b || (':' in a && ':' in b && '/' !in a && '/' !in b && holds(a, b) == true)

  /**
   * [text] with the IPv4 address it holds written as such: a server that listens on both families
   * logs a client of the first as `::ffff:10.0.0.7`.
   */
  fun plain(text: String): String = MAPPED.replace(text, "")

  private val MAPPED = Regex("""(?<![0-9a-f:])::ffff:(?=\d{1,3}\.\d)""")

  private fun bytes(text: String): ByteArray? = if (':' in text) v6(text) else v4(text)

  private fun v4(text: String): ByteArray? {
    val parts = text.split('.').map { p -> p.toIntOrNull()?.takeIf { it in 0..255 } ?: return null }
    return if (parts.size == 4) ByteArray(4) { parts[it].toByte() } else null
  }

  private fun v6(text: String): ByteArray? {
    val halves = text.split("::")
    if (halves.size > 2) return null
    fun groups(half: String): List<Int>? = if (half.isEmpty()) emptyList() else half.split(':').map { g -> g.toIntOrNull(16)?.takeIf { it in 0..0xffff } ?: return null }
    val head = groups(halves[0]) ?: return null
    val tail = if (halves.size == 2) groups(halves[1]) ?: return null else emptyList()
    val missing = 8 - head.size - tail.size
    if (if (halves.size == 2) missing < 1 else missing != 0) return null
    val all = head + List(missing) { 0 } + tail
    return ByteArray(16) { i -> (all[i / 2] shr (if (i % 2 == 0) 8 else 0)).toByte() }
  }
}
