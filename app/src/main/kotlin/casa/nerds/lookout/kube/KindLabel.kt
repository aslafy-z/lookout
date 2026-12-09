package casa.nerds.lookout.kube

/**
 * The label of a kind in the kind column of a row: at most [LINES] lines of [LETTERS] letters,
 * the same rule for every kind, built in or custom.
 *
 * 1. The short name Lookout types it as (`deploy`, `svc`, `pvc`, `hpa`).
 * 2. Else the kind in lowercase when it fits a line (`pod`, `restore`, `nodepool`).
 * 3. Else, for three words or more, their initials, as kubectl short names go
 *    (VerticalPodAutoscaler is `vpa`, CustomResourceDefinition `crd`).
 * 4. Else its words, one a line, a word too long for a line cut after a consonant and marked with
 *    a period (Application is `applic.`, ClusterRepository `cluster` over `repos.`).
 */
object KindLabel {

  /** The letters of a line, which the kind column holds at any font scale. */
  const val LETTERS = 8

  const val LINES = 2

  /** A cut word keeps at most this many letters, and its period. */
  private const val KEPT = 6

  // A run of capitals is one word (HTTP, EC2), up to the capital that starts the next one.
  private val WORD = Regex("[A-Z0-9]+(?![a-z])|[A-Z][a-z0-9]*|[a-z0-9]+")

  private const val VOWELS = "aeiouy"

  /** The lines of [kind]'s label, joined by a line break. */
  fun of(kind: String): String {
    val lower = kind.lowercase()
    val short = Search.short(kind)
    if (short != lower) return short
    if (lower.length <= LETTERS) return lower
    val words = WORD.findAll(kind).map { it.value.lowercase() }.toList()
    if (words.size > LINES) return words.joinToString("") { it.take(1) }
    return words.joinToString("\n") { cut(it) }
  }

  /** [word] when it fits a line, else its first letters up to a consonant before a vowel, and a period. */
  private fun cut(word: String): String {
    if (word.length <= LETTERS) return word
    val at = (KEPT downTo 2).firstOrNull { word[it - 1] !in VOWELS && word[it] in VOWELS } ?: KEPT
    return word.take(at) + "."
  }
}
