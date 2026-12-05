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

  /** Whether [filter] is in [text], whatever the case. An empty filter matches everything. */
  fun matches(text: String, filter: String): Boolean = filter.isBlank() || text.contains(filter.trim(), ignoreCase = true)
}
