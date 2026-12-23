package casa.nerds.lookout.kube

/** Completes the labels of a query, `key=value`, from those the objects of the cluster carry. */
object LabelCompletion {

  /** How many keys are offered for a word that may as well be a name, and for one written as a key (`app.kube`). */
  private const val FEW = 3
  private const val MANY = 12

  private const val VALUES = 30

  /** The fewest letters that find a key by the part after its domain (`inst` for `app.kubernetes.io/instance`), and by its start. */
  private const val NAME_PREFIX = 3
  private const val KEY_PREFIX = 2

  /** The fewest objects a key is on before one value each tells that it is an identity. */
  private const val IDENTITY = 5

  /** Keys that name one object or one revision, or that another key replaced: a search by them is a search by name. */
  private val NOT_ASKED = Regex("(^|.*[-./])(hash|uid|generation|pod-name|pod-index|metadata\\.name)|beta\\.kubernetes\\.io/.*", RegexOption.IGNORE_CASE)

  /** Whether [word] is a label being given its value. */
  fun hasKey(word: String): Boolean = word.indexOf('=') > 0 && !word.startsWith("-") && ':' !in word.substringBefore('=')

  /**
   * The keys [word] may start, as `key=`, those on the most objects of [among] first. A key is
   * left out when no one would search by it: by its name ([NOT_ASKED]), or because each object of
   * [index] that has it has a value of its own. [held] are the keys the query has already.
   */
  fun keys(word: String, among: List<IndexedObject>, index: List<IndexedObject>, held: Set<String>): List<String> {
    if (word.length < KEY_PREFIX || word.startsWith("-") || word.any { it == ':' || it == '=' }) return emptyList()
    fun starts(key: String) = key.startsWith(word, ignoreCase = true) || (word.length >= NAME_PREFIX && '/' in key && key.substringAfter('/').startsWith(word, ignoreCase = true))
    val counts = HashMap<String, Int>()
    among.forEach { o -> o.labels.keys.forEach { if (it !in held && starts(it) && !NOT_ASKED.matches(it)) counts.merge(it, 1, Int::plus) } }
    if (counts.isEmpty()) return emptyList()
    val own = index.flatMap { o -> o.labels.entries.filter { it.key in counts } }.groupBy({ it.key }, { it.value }).filterValues { it.size >= IDENTITY && it.toSet().size == it.size }.keys
    return counts.entries.filter { it.key !in own }.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).take(if ('.' in word || '/' in word) MANY else FEW).map { it.key + "=" }
  }

  /** The values [among] has for the key of [word] (`app=we`) that start as typed, as `key=value`, the most common first. */
  fun values(word: String, among: List<IndexedObject>): List<String> {
    val key = word.substringBefore('=')
    val typed = word.substringAfter('=')
    return among
      .flatMap { o -> o.labels.entries.filter { it.key.equals(key, ignoreCase = true) && it.value.isNotEmpty() && it.value.startsWith(typed, ignoreCase = true) } }
      .groupingBy { it.key + "=" + it.value }
      .eachCount()
      .entries
      .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
      .take(VALUES)
      .map { it.key }
  }
}
