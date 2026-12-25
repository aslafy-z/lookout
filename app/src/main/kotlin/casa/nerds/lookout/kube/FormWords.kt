package casa.nerds.lookout.kube

/** A list of words typed on one line, a comma between them, with words to pick one after the other. */
object FormWords {
  /** What Kubernetes calls a request on a list of objects or on one; the others (`bind`, `impersonate`, `*`) are typed. */
  val VERBS = listOf("get", "list", "watch", "create", "update", "patch", "delete", "deletecollection")

  /** The core group in a list, as in YAML. */
  const val CORE = "\"\""

  /** What a role may be asked for besides whole objects, by the resource it is of. */
  private val PARTS = mapOf("pods" to listOf("pods/log", "pods/exec", "pods/portforward"), "deployments.apps" to listOf("deployments/scale"), "statefulsets.apps" to listOf("statefulsets/scale"))

  /** The API groups of [kinds]. */
  fun groups(kinds: List<ApiKind>): List<Offer> = kinds.map { it.type.group }.distinct().sorted().map { if (it.isEmpty()) Offer(CORE, "core") else Offer(it) }

  /** The resources of [kinds], those of Kubernetes first; picking one adds its API group beside it. */
  fun resources(kinds: List<ApiKind>): List<Offer> =
    kinds.sortedWith(compareBy({ !it.builtIn }, { it.type.plural }, { it.type.group })).flatMap { k ->
      (listOf(k.type.plural) + PARTS[k.fullName].orEmpty()).map { Offer(it, k.type.group, mapOf("apiGroups" to k.type.group.ifEmpty { CORE })) }
    }

  /** Those of [offered] that [text] does not list yet and that hold the word being typed at its end, the ones that start with it first. */
  fun matching(offered: List<Offer>, text: String): List<Offer> {
    val listed = listed(text, offered)
    val last = last(text)
    val typed = last.takeIf { it !in listed }.orEmpty()
    return offered.filter { it.text !in listed && typed in it.text }.sortedByDescending { it.text.startsWith(last) }
  }

  /**
   * [offer] of [offered] as it goes in a list that holds [text]: after the words listed there, in
   * place of the one being typed. What it sets beside it is added to the lists there, as [beside] gives them by their key.
   */
  fun added(offer: Offer, offered: List<Offer>, text: String, beside: (String) -> String): Offer =
    Offer(
      (listed(text, offered) + offer.text).joinToString(", "),
      offer.about,
      offer.sets.mapValues { (key, word) -> (words(beside(key)) + word).distinct().joinToString(", ") },
    )

  private fun words(text: String) = text.split(',').map { it.trim() }.filter { it.isNotEmpty() }

  /** What is typed after the last comma of [text]. */
  private fun last(text: String) = text.substringAfterLast(',').trim()

  /** The words of [text] but the one being typed at its end; one that is [offered] is whole. */
  private fun listed(text: String, offered: List<Offer>): List<String> = words(text).let { all -> if (last(text).isEmpty() || offered.any { it.text == last(text) }) all else all.dropLast(1) }
}
