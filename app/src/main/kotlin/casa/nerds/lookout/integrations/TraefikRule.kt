package casa.nerds.lookout.integrations

/** The rule of a route of Traefik (``Host(`shop.example.com`) && PathPrefix(`/cart`)``), as far as it tells which addresses the route takes. */
object TraefikRule {
  /** A host and a path, null for any. */
  data class Address(val host: String? = null, val path: String? = null)

  /** The most addresses read from one rule. */
  private const val MOST = 20

  /** The most groups and negations read from one rule: more than a person writes, and few enough for any stack. */
  private const val GROUPS = 100

  private val ANY = listOf(Address())
  private val HOSTS = setOf("host", "hostsni")
  private val PATHS = setOf("path", "pathprefix")

  /** The addresses [rule] takes. What names no address in full, such as a header or a pattern, leaves any; none for a rule that does not read. */
  fun addresses(rule: String): List<Address> = Reader(rule).read().orEmpty().distinct()

  /** Reads a rule from its start; each step is null where the rule is not one. */
  private class Reader(private val text: String) {
    private var at = 0
    private var groups = 0

    fun read(): List<Address>? {
      val all = either() ?: return null
      skip()
      return all.takeIf { at == text.length }
    }

    private fun skip() {
      while (at < text.length && text[at].isWhitespace()) at++
    }

    private fun took(token: String): Boolean {
      skip()
      if (!text.startsWith(token, at)) return false
      at += token.length
      return true
    }

    private fun either(): List<Address>? {
      var all = both() ?: return null
      while (took("||")) all = (all + (both() ?: return null)).take(MOST)
      return all
    }

    private fun both(): List<Address>? {
      var all = one() ?: return null
      while (took("&&")) {
        val next = one() ?: return null
        all = all.flatMap { a -> next.map { b -> Address(a.host ?: b.host, a.path ?: b.path) } }.take(MOST)
      }
      return all
    }

    private fun one(): List<Address>? {
      if (groups++ > GROUPS) return null
      if (took("!")) return one()?.let { ANY }
      if (took("(")) return either()?.takeIf { took(")") }
      skip()
      val name = text.substring(at).takeWhile { it.isLetterOrDigit() }
      at += name.length
      val values = if (name.isNotEmpty() && took("(")) values() else null
      return when {
        values == null -> null
        name.lowercase() in HOSTS -> values.map { Address(host = it.takeIf { host -> host != "*" }) }
        name.lowercase() in PATHS -> values.map { Address(path = it) }
        else -> ANY
      }
    }

    /** The values of a matcher after its parenthesis, each between backquotes or quotes. */
    private fun values(): List<String>? {
      val all = mutableListOf<String>()
      while (!took(")")) {
        if (all.isNotEmpty() && !took(",")) return null
        skip()
        val quote = text.getOrNull(at)?.takeIf { it == '`' || it == '"' } ?: return null
        val end = text.indexOf(quote, at + 1).takeIf { it > 0 } ?: return null
        all += text.substring(at + 1, end)
        at = end + 1
      }
      return all.takeIf { it.isNotEmpty() }
    }
  }
}
