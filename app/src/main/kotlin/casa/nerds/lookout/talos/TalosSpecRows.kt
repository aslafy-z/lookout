package casa.nerds.lookout.talos

import casa.nerds.lookout.kube.YamlTree

/**
 * One top-level field of a resource's spec. A plain value, or a list of plain values, is in
 * [value]. Anything deeper is in [nested], as the YAML the server wrote, with how many fields
 * or items ([size], [list]) it holds, to be shown folded.
 */
data class SpecRow(val key: String, val value: String? = null, val nested: String? = null, val size: Int = 0, val list: Boolean = false)

/** The spec of any resource as rows, without knowing its type. */
object TalosSpecRows {
  /** The top-level fields of [yamlSpec] in the server's order; none when the spec is not a mapping or does not parse. */
  fun of(yamlSpec: String): List<SpecRow> {
    val root = runCatching { YamlTree.parse(yamlSpec) }.getOrNull() as? YamlTree.Mapping ?: return emptyList()
    val lines = yamlSpec.lines()
    val entries = root.entries.sortedBy { it.first.line }
    return entries.mapIndexed { i, (key, node) ->
      val from = (key.line - 1).coerceIn(0, lines.size - 1)
      val to = (entries.getOrNull(i + 1)?.first?.line?.minus(1) ?: lines.size).coerceIn(from + 1, lines.size)
      row(key.content, plain(node), lines.subList(from, to))
    }
  }

  private fun plain(node: YamlTree): YamlTree = if (node is YamlTree.Tagged) plain(node.inner) else node

  private fun row(key: String, node: YamlTree, block: List<String>): SpecRow =
    when (node) {
      is YamlTree.Scalar -> SpecRow(key, node.content)
      is YamlTree.Null -> SpecRow(key, "null")
      is YamlTree.Sequence ->
        when {
          node.items.isEmpty() -> SpecRow(key, "[]")
          node.items.all { plain(it) is YamlTree.Scalar } -> SpecRow(key, node.items.joinToString(", ") { (plain(it) as YamlTree.Scalar).content })
          else -> SpecRow(key, nested = under(block), size = node.items.size, list = true)
        }
      is YamlTree.Mapping -> if (node.entries.isEmpty()) SpecRow(key, "{}") else SpecRow(key, nested = under(block), size = node.entries.size)
      is YamlTree.Tagged -> SpecRow(key, nested = under(block))
    }

  /** What [block] holds under its key line, moved to the left edge; a value written on the key line itself is kept. */
  private fun under(block: List<String>): String {
    val inline = block.first().substringAfter(":", "").trim()
    val rest = block.drop(1).filter { it.isNotBlank() }
    val indent = rest.minOfOrNull { line -> line.indexOfFirst { it != ' ' } } ?: 0
    return (listOfNotNull(inline.takeIf { it.isNotEmpty() }) + rest.map { it.drop(indent) }).joinToString("\n")
  }
}
