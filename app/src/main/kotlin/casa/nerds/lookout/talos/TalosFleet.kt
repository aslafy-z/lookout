package casa.nerds.lookout.talos

/** The value filter of one resource type read on every machine. */
object TalosFleet {
  /**
   * What the filter reads of [resource]: its id, its print columns and its YAML, as its row
   * shows them. Of a type [TalosGate] masks, the id alone: typing a guess never tells whether a
   * hidden value holds it.
   */
  fun searchText(type: TalosType, resource: CosiResource): String =
    if (TalosGate.masked(type)) resource.id else listOf(resource.id, type.summary(resource), resource.metadataYaml() + resource.specYaml()).joinToString("\n")

  /**
   * How many resources of [type] the view on every machine lists under [filter], from what each
   * machine answered; null while one of [answers] is missing, since a part is not the count.
   */
  fun count(type: TalosType, answers: List<List<CosiResource>?>, filter: String): Int? {
    if (answers.isEmpty() || answers.any { it == null }) return null
    return answers.sumOf { list -> if (filter.isBlank()) list.orEmpty().size else list.orEmpty().count { matches(searchText(type, it), filter) } }
  }

  /** Whether [filter] is in [text], whatever the case. An empty filter matches everything. */
  fun matches(text: String, filter: String): Boolean = filter.isBlank() || text.contains(filter.trim(), ignoreCase = true)
}
