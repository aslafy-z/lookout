package casa.nerds.lookout.kube

import casa.nerds.lookout.kube.SchemaSkeleton.Node
import casa.nerds.lookout.kube.SchemaSkeleton.ValueType
import casa.nerds.lookout.text.Txt
import kotlinx.serialization.json.JsonPrimitive

/**
 * The form of a new object, drawn from its skeleton ([SchemaSkeleton]): one field for each value
 * left to fill, then the few of [OPTIONAL]. A value the object writes in several places (its
 * name, which is also the `app` label, the selector and the container's name) is one field.
 */
object CreateForm {

  /**
   * One value to type. [path] is where it goes, list items by their place (`[0]`); [label] is
   * the shortest end of it that no other field has (`image`, `backendRefs.port`). [default] is
   * what the API server sets when an [optional] one is left empty.
   */
  data class Field(val path: List<String>, val label: String, val type: ValueType, val choices: List<String> = emptyList(), val optional: Boolean = false, val default: String? = null) {
    val id: String get() = path.joinToString(".")

    /** The keys that lead to it in the schema of its kind. */
    val keys: List<String> get() = path.filterNot(::isIndex)
  }

  enum class Problem {
    EMPTY,
    NOT_A_NUMBER,
  }

  /** The name of the object, always the first field. */
  val NAME = Field(listOf("metadata", "name"), "name", ValueType.TEXT)

  /** Where the object goes, asked when the screen the creation started from names no namespace. */
  val NAMESPACE = Field(listOf("metadata", "namespace"), "namespace", ValueType.TEXT, optional = true, default = "default")

  /**
   * The fields of a new [type] with [body], [NAMESPACE] too with [asksNamespace]; null for one better written as YAML: a kind that may
   * hold a credential, one that asks for more than [MOST] values, or one whose schema asks for
   * nothing but a name though the object is empty without more (a ConfigMap, a Role).
   */
  fun of(type: ResourceType, body: Node.Fields, asksNamespace: Boolean = false): List<Field>? {
    if (InlineCredentials.named("kind: ${type.kind}")) return null
    val asked = mutableListOf<Pair<List<String>, Node.Value>>()
    walk(body, emptyList()) { path, value -> if (value.hint != null && !followsName(path)) asked += path to value }
    if (asked.size + 1 > MOST || (asked.isEmpty() && type.kind !in NAME_ALONE)) return null
    val fields = asked.map { (path, v) -> Field(path, "", v.type, v.choices.map { it.content }) }
    val optional = OPTIONAL["${type.group}/${type.kind}"].orEmpty().filter { o -> fields.none { it.path == o.path } }
    val all = fields + optional
    return listOfNotNull(NAME, NAMESPACE.takeIf { asksNamespace && type.namespaced }) + all.map { f -> f.copy(label = label(f, all)) }
  }

  /** What keeps [text] from being the value of [field]; null when it may be sent, or left out. */
  fun problem(field: Field, text: String): Problem? {
    val t = text.trim()
    return when {
      t.isEmpty() -> Problem.EMPTY.takeUnless { field.optional }
      field.type == ValueType.INTEGER && t.toLongOrNull() == null -> Problem.NOT_A_NUMBER
      field.type == ValueType.NUMBER && t.toBigDecimalOrNull() == null -> Problem.NOT_A_NUMBER
      else -> null
    }
  }

  /**
   * The YAML of a new [type] with [typed], the texts by [Field.id], written in its skeleton. A
   * field left empty, or that is no number where one goes, keeps its hint.
   */
  fun text(type: ResourceType, namespace: String?, body: Node.Fields, fields: List<Field>, typed: Map<String, String>, say: (Txt) -> String): SchemaSkeleton.Skeleton {
    fun of(f: Field) = typed[f.id]?.trim()?.takeIf { it.isNotEmpty() && problem(f, it) == null }
    val name = of(NAME)
    var filled = body
    if (name != null) {
      val places = mutableListOf<List<String>>()
      walk(body, emptyList()) { path, value -> if (value.hint != null && followsName(path)) places += path }
      for (p in places) filled = put(filled, p, JsonPrimitive(if (p.last() == "name") containerName(name) else labelValue(name))) as Node.Fields
    }
    for (f in fields) {
      if (f == NAME || f == NAMESPACE) continue
      of(f)?.let { filled = put(filled, f.path, primitive(f, it)) as Node.Fields }
    }
    return SchemaSkeleton.text(type, namespace ?: fields.find { it == NAMESPACE }?.let(::of), filled, name, say)
  }

  private fun primitive(field: Field, text: String): JsonPrimitive =
    when (field.type) {
      ValueType.INTEGER -> JsonPrimitive(text.toLong())
      ValueType.NUMBER -> JsonPrimitive(text.toBigDecimal())
      ValueType.BOOLEAN -> JsonPrimitive(text == "true")
      ValueType.INTEGER_OR_TEXT -> text.toLongOrNull()?.let(::JsonPrimitive) ?: JsonPrimitive(text)
      ValueType.TEXT, ValueType.QUANTITY, ValueType.CHOICE -> JsonPrimitive(text)
    }

  /** Whether the value at [path] is the object's name again: the `app` label and the selector on it, or the name of a workload's first container. */
  private fun followsName(path: List<String>): Boolean =
    path.takeLast(2).let { it == listOf("matchLabels", "app") || it == listOf("labels", "app") } || path.takeLast(3) == listOf("containers", "[0]", "name")

  /** A label's value holds 63 characters. */
  private fun labelValue(name: String) = name.take(LABEL_MOST).trimEnd('-', '.')

  /** A container's name is a label without dots, which the name of its workload may have. */
  private fun containerName(name: String) = labelValue(name.replace('.', '-'))

  private fun walk(node: Node, path: List<String>, on: (List<String>, Node.Value) -> Unit) {
    when (node) {
      is Node.Fields -> node.fields.forEach { (key, value) -> walk(value, path + key, on) }
      is Node.Items -> node.items.forEachIndexed { i, item -> walk(item, path + "[$i]", on) }
      is Node.Value -> on(path, node)
    }
  }

  /** [node] with [value] at [path], the objects and lists on the way made when they are missing. */
  private fun put(node: Node?, path: List<String>, value: JsonPrimitive): Node {
    val step = path.firstOrNull() ?: return Node.Value(value)
    val rest = path.drop(1)
    if (isIndex(step)) {
      val items = (node as? Node.Items)?.items.orEmpty()
      val at = step.substring(1, step.length - 1).toInt()
      return Node.Items(if (at < items.size) items.mapIndexed { i, item -> if (i == at) put(item, rest, value) else item } else items + put(null, rest, value))
    }
    val held = node as? Node.Fields ?: Node.Fields(emptyList())
    return if (held.fields.any { it.first == step }) held.copy(fields = held.fields.map { (k, v) -> k to if (k == step) put(v, rest, value) else v })
    else held.copy(fields = held.fields + (step to put(null, rest, value)))
  }

  private fun label(field: Field, all: List<Field>): String {
    val others = all.filter { it.path != field.path }
    val from = if (field.path.last() in VAGUE) 2 else 1
    for (n in from..field.keys.size) {
      val end = field.keys.takeLast(n)
      if (others.none { it.keys.takeLast(n) == end }) return end.joinToString(".")
    }
    // Two items of one list: only their places tell them apart.
    return field.path.joinToString(".").replace(".[", "[")
  }

  private fun isIndex(step: String) = step.startsWith('[')

  /** Keys that say nothing without the one above. */
  private val VAGUE = setOf("name", "number", "port", "key", "value", "kind", "type")

  /** Kinds that are whole with a name alone. */
  private val NAME_ALONE = setOf("Namespace", "ServiceAccount")

  private val POD = listOf("spec", "template", "spec")
  private val REPLICAS = Field(listOf("spec", "replicas"), "", ValueType.INTEGER, optional = true, default = "1")

  private fun containerPort(pod: List<String>) = Field(pod + listOf("containers", "[0]", "ports", "[0]", "containerPort"), "", ValueType.INTEGER, optional = true)

  /** The fields worth a line though the schema does not ask for them, by `group/Kind`. */
  private val OPTIONAL: Map<String, List<Field>> =
    mapOf(
      "apps/Deployment" to listOf(REPLICAS, containerPort(POD)),
      "apps/StatefulSet" to listOf(REPLICAS, containerPort(POD)),
      "apps/DaemonSet" to listOf(containerPort(POD)),
      "/Pod" to listOf(containerPort(listOf("spec"))),
      // A Service without a selector sends to nothing.
      "/Service" to listOf(Field(listOf("spec", "selector", "app"), "", ValueType.TEXT, optional = true)),
      "/PersistentVolumeClaim" to listOf(Field(listOf("spec", "storageClassName"), "", ValueType.TEXT, optional = true)),
    )

  /** The most values one page asks for. */
  private const val MOST = 12
  private const val LABEL_MOST = 63
}
