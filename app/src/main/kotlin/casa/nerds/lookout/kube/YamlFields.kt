package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.page.KeyValue
import casa.nerds.lookout.text.plural

/**
 * One top-level field of a YAML text. A plain value, or a list of plain values, is in
 * [value]. Anything deeper is in [nested], as the YAML it was read from, with how many fields
 * or items ([size], [list]) it holds, to be shown folded.
 */
data class YamlField(val key: String, val value: String? = null, val nested: String? = null, val size: Int = 0, val list: Boolean = false) {
  /** The row of what is [nested], which says how much it holds until it is tapped; null for a plain value. */
  val folded: KeyValue?
    get() = nested?.let { KeyValue(key, it, detail = plural(if (list) R.plurals.object_items else R.plurals.object_fields, size, size), yaml = true) }
}

/** The fields of a Talos resource or a Kubernetes object as rows, without knowing its type. */
object YamlFields {
  /** The top-level fields of [yaml] in its order; none when it is not a mapping or does not parse. */
  fun of(yaml: String): List<YamlField> {
    val root = runCatching { YamlTree.parse(yaml) }.getOrNull() as? YamlTree.Mapping ?: return emptyList()
    val lines = yaml.lines()
    val entries = root.entries.sortedBy { it.first.line }
    return entries.mapIndexed { i, (key, node) ->
      val from = (key.line - 1).coerceIn(0, lines.size - 1)
      val to = (entries.getOrNull(i + 1)?.first?.line?.minus(1) ?: lines.size).coerceIn(from + 1, lines.size)
      row(key.content, plain(node), lines.subList(from, to))
    }
  }

  private fun plain(node: YamlTree): YamlTree = if (node is YamlTree.Tagged) plain(node.inner) else node

  private fun row(key: String, node: YamlTree, block: List<String>): YamlField =
    when (node) {
      is YamlTree.Scalar -> YamlField(key, node.content)
      is YamlTree.Null -> YamlField(key, "null")
      is YamlTree.Sequence ->
        when {
          node.items.isEmpty() -> YamlField(key, "[]")
          node.items.all { plain(it) is YamlTree.Scalar } -> YamlField(key, node.items.joinToString(", ") { (plain(it) as YamlTree.Scalar).content })
          else -> YamlField(key, nested = under(block), size = node.items.size, list = true)
        }
      is YamlTree.Mapping -> if (node.entries.isEmpty()) YamlField(key, "{}") else YamlField(key, nested = under(block), size = node.entries.size)
      is YamlTree.Tagged -> YamlField(key, nested = under(block))
    }

  /** What [block] holds under its key line, moved to the left edge; a value written on the key line itself is kept. */
  private fun under(block: List<String>): String {
    val inline = block.first().substringAfter(":", "").trim()
    val rest = block.drop(1).filter { it.isNotBlank() }
    val indent = rest.minOfOrNull { line -> line.indexOfFirst { it != ' ' } } ?: 0
    return (listOfNotNull(inline.takeIf { it.isNotEmpty() }) + rest.map { it.drop(indent) }).joinToString("\n")
  }
}
