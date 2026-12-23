package casa.nerds.lookout.kube

import casa.nerds.lookout.kube.SchemaSkeleton.Node
import casa.nerds.lookout.kube.SchemaSkeleton.ValueType
import casa.nerds.lookout.text.Txt
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

/**
 * The form of a new object, drawn from its skeleton ([SchemaSkeleton]): one field for each value
 * left to fill, then the few optional ones of [FormCustom], then those the person adds from the schema of the
 * kind ([FormFields]). A value the object writes in several places (its name, which is also the
 * `app` label, the selector and the container's name) is one field.
 */
object CreateForm {

  /**
   * One value to type. [path] is where it goes, list items by their place (`[0]`); [label] is
   * the shortest end of it that no other field has (`image`, `backendRefs.port`). [default] is
   * what the API server sets when an [optional] one is left empty. An entry of a map is two
   * fields: its key, which ends with [KEY], and its value, on the same place (`{0}`). [group] is
   * what was added with it and goes with it; [also] are places that hold the value too, written
   * as a name. [long] is a text of several lines.
   */
  @Serializable
  data class Field(
    val path: List<String>,
    val label: String,
    val type: ValueType,
    val choices: List<String> = emptyList(),
    val optional: Boolean = false,
    val default: String? = null,
    val group: Group? = null,
    val also: List<List<String>> = emptyList(),
    val long: Boolean = false,
  ) {
    val id: String get() = path.joinToString(".")
    val isKey: Boolean get() = path.last() == KEY

    /** The keys that lead to it in the schema of its kind. */
    val keys: List<String> get() = path.filterNot { isIndex(it) || it == KEY }
  }

  /** Fields added together, under [title]; [root] is the object or the list item they are of, null when they are of several. */
  @Serializable data class Group(val id: String, val title: String, val root: List<String>? = null)

  /** What keeps a text from being the value of its field; [detail] is the bound, the pattern or the format it breaks. */
  data class Problem(val what: What, val detail: String = "") {
    enum class What {
      EMPTY,
      NOT_A_NUMBER,
      /** A key of a map that another of its entries has. */
      TWICE,
      NOT_YAML,
      RANGE,
      LENGTH,
      PATTERN,
      FORMAT,
      QUANTITY,
      /** The name of an object: small letters, digits, `-` and `.`. */
      NAME,
      /** The same without dots. */
      SHORT_NAME,
      /** A label's key or value, or a key of a ConfigMap. */
      LABEL,
      SPACE,
    }

    companion object {
      val EMPTY = Problem(What.EMPTY)
      val NOT_A_NUMBER = Problem(What.NOT_A_NUMBER)
      val TWICE = Problem(What.TWICE)
      val NOT_YAML = Problem(What.NOT_YAML)
    }
  }

  /** The name of the object, always the first field. */
  val NAME = Field(listOf("metadata", "name"), "name", ValueType.TEXT)

  /** Where the object goes, asked when the screen the creation started from names no namespace. */
  val NAMESPACE = Field(listOf("metadata", "namespace"), "namespace", ValueType.TEXT, optional = true, default = "default")

  /**
   * The fields of a new [type] with [body], for any kind whose schema was read; [NAMESPACE] too
   * with [asksNamespace]. A kind that asks for nothing but a name (a ConfigMap, a Role) has that
   * one, and takes the rest from [FormFields].
   */
  fun of(type: ResourceType, body: Node.Fields, asksNamespace: Boolean = false): List<Field> {
    val asked = mutableListOf<Pair<List<String>, Node.Value>>()
    walk(body, emptyList()) { path, value -> if (value.hint != null && !followsName(path)) asked += path to value }
    val fields = asked.map { (path, v) -> Field(path, "", v.type, v.choices.map { it.content }) }
    val optional = FormCustoms.of(type).optional.filter { o -> fields.none { it.path == o.path } }
    val all = fields + optional
    return listOfNotNull(NAME, NAMESPACE.takeIf { asksNamespace && type.namespaced }) + all.map { f -> FormCustoms.fit(type, f.copy(label = label(f, all))) }
  }

  /** Whether what is typed for a [type] may be a credential: kept off the disk and out of screenshots. */
  fun secret(type: ResourceType): Boolean = InlineCredentials.named("kind: ${type.kind}")

  /** A form in the order it is read: [first] is what the object is and needs, with what completes it; [rest] is what can be left alone. */
  class Order(val first: List<Field>, val rest: List<Field>)

  /**
   * [fields] and those [added] one by one, in the order they show. An optional one that
   * completes another stands right under it: the namespace under the name, the namespace of a
   * reference under the name it holds.
   */
  fun ordered(fields: List<Field>, added: List<Field>): Order {
    val (optional, required) = fields.partition { it.optional }
    val first = required.toMutableList()
    val rest = mutableListOf<Field>()
    for (f in optional + added) {
      val on = listOf(first, rest).firstOrNull { shown -> shown.any { completes(f, it) } }
      if (on != null) on.add(on.indexOfLast { completes(f, it) } + 1, f) else rest += f
    }
    return Order(first, rest)
  }

  /** Whether [field] says more of what [other] is about: both are in one object, smaller than the whole one or its `spec`. */
  private fun completes(field: Field, other: Field): Boolean = field.path.dropLast(1).let { it.isNotEmpty() && it != listOf("spec") && it == other.path.dropLast(1) }

  /** What keeps [text] from being the value of [field]; null when it may be sent, or left out. */
  fun problem(field: Field, text: String): Problem? {
    val t = text.trim()
    return when {
      t.isEmpty() -> Problem.EMPTY.takeUnless { field.optional }
      field.type == ValueType.INTEGER && t.toLongOrNull() == null -> Problem.NOT_A_NUMBER
      field.type == ValueType.NUMBER && t.toBigDecimalOrNull() == null -> Problem.NOT_A_NUMBER
      field.type == ValueType.YAML && yaml(text) == null -> Problem.NOT_YAML
      else -> null
    }
  }

  /** What [text], the YAML under a key, holds; null when it does not parse. */
  private fun yaml(text: String): JsonElement? = YamlEdit.parse("value:\n" + text.trimEnd().lines().joinToString("\n") { "  $it" } + "\n", { null }) { obj, _ -> obj["value"] }

  /** The same among all [fields] with what was [typed] in them: two entries of a map cannot have one key. */
  fun problem(field: Field, fields: List<Field>, typed: Map<String, String>): Problem? {
    val text = typed[field.id].orEmpty()
    problem(field, text)?.let { return it }
    val twin = field.isKey && fields.any { it.isKey && it.path != field.path && it.path.dropLast(2) == field.path.dropLast(2) && typed[it.id].orEmpty().trim() == text.trim() }
    return Problem.TWICE.takeIf { twin }
  }

  /** The place of a new item in the list, or of a new entry in the map, at [path]: after those of [body] and of [fields]. */
  fun next(body: Node.Fields, fields: List<Field>, path: List<String>): Int {
    val held = (at(body, path) as? Node.Items)?.items?.size ?: 0
    val taken = fields.flatMap { listOf(it.path) + it.also }.filter { it.size > path.size && it.subList(0, path.size) == path }.maxOfOrNull { placeOf(it[path.size]) + 1 } ?: 0
    return maxOf(held, taken)
  }

  private fun at(node: Node?, path: List<String>): Node? =
    path.fold(node) { n, step -> if (isIndex(step)) (n as? Node.Items)?.items?.getOrNull(placeOf(step)) else (n as? Node.Fields)?.fields?.firstOrNull { it.first == step }?.second }

  private fun placeOf(step: String): Int = step.trim('[', ']', '{', '}').toIntOrNull() ?: -1

  /**
   * The YAML of a new [type] with [typed], the texts by [Field.id], written in its skeleton. A
   * field left empty, or that is no number where one goes, keeps its hint.
   */
  fun text(type: ResourceType, namespace: String?, body: Node.Fields, fields: List<Field>, typed: Map<String, String>, say: (Txt) -> String): SchemaSkeleton.Skeleton {
    fun of(f: Field) = typed[f.id]?.let { if (f.long || f.type == ValueType.YAML) it.trimEnd(' ') else it.trim() }?.takeIf { it.isNotBlank() && problem(f, it) == null }
    val name = of(NAME)
    var filled = body
    if (name != null) {
      val places = mutableListOf<List<String>>()
      walk(body, emptyList()) { path, value -> if (value.hint != null && followsName(path)) places += path }
      for (p in places) filled = put(filled, p, Node.Value(JsonPrimitive(if (p.last() == "name") containerName(name) else labelValue(name)))) as Node.Fields
    }
    // Items added then removed leave holes: each item gets the next free place as it is met.
    val places = mutableMapOf<List<String>, Int>()
    fun placed(path: List<String>): List<String>? {
      val to = mutableListOf<String>()
      for ((i, step) in path.withIndex()) {
        val before = path.subList(0, i)
        to +=
          when {
            step.startsWith('{') -> typed[(before + step + KEY).joinToString(".")]?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            isIndex(step) && placeOf(step) >= ((at(body, before) as? Node.Items)?.items?.size ?: 0) -> "[${places.getOrPut(before + step) { (at(filled, to) as? Node.Items)?.items?.size ?: 0 }}]"
            else -> step
          }
      }
      return to
    }
    for (f in fields) {
      if (f == NAME || f == NAMESPACE || f.isKey) continue
      val value = of(f) ?: continue
      placed(f.path)?.let { filled = put(filled, it, node(f, value)) as Node.Fields }
      for (place in f.also) placed(place)?.let { filled = put(filled, it, Node.Value(JsonPrimitive(containerName(value)))) as Node.Fields }
    }
    return SchemaSkeleton.text(type, namespace ?: fields.find { it == NAMESPACE }?.let(::of), filled, name, say)
  }

  private fun node(field: Field, text: String): Node =
    when (field.type) {
      ValueType.YAML -> SchemaSkeleton.nodeOf(yaml(text) ?: JsonNull)
      ValueType.LIST -> Node.Items(text.split(',').map { it.trim() }.filter { it.isNotEmpty() }.map { Node.Value(JsonPrimitive(it)) })
      else -> Node.Value(primitive(field, text))
    }

  /** What [text] typed in [field] is in the object. */
  internal fun value(field: Field, text: String): JsonElement =
    when (field.type) {
      ValueType.YAML -> yaml(text) ?: JsonNull
      ValueType.LIST -> JsonArray(text.split(',').map { it.trim() }.filter { it.isNotEmpty() }.map(::JsonPrimitive))
      else -> primitive(field, if (field.long) text else text.trim())
    }

  private fun primitive(field: Field, text: String): JsonPrimitive =
    when (field.type) {
      ValueType.INTEGER -> JsonPrimitive(text.toLong())
      ValueType.NUMBER -> JsonPrimitive(text.toBigDecimal())
      ValueType.BOOLEAN -> JsonPrimitive(text == "true")
      ValueType.INTEGER_OR_TEXT -> text.toLongOrNull()?.let(::JsonPrimitive) ?: JsonPrimitive(text)
      ValueType.TEXT, ValueType.QUANTITY, ValueType.CHOICE, ValueType.LIST, ValueType.YAML -> JsonPrimitive(text)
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
  private fun put(node: Node?, path: List<String>, value: Node): Node {
    val step = path.firstOrNull() ?: return value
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

  internal fun label(field: Field, all: List<Field>): String {
    val others = all.filter { it.path != field.path }
    // `spec` says nothing of a `type` that `type` alone does not.
    val from = if (field.path.last() in VAGUE && (field.keys.size > 2 || field.path.last() == "name")) 2 else 1
    for (n in from..field.keys.size) {
      val end = field.keys.takeLast(n)
      if (others.none { it.keys.takeLast(n) == end }) return end.joinToString(".")
    }
    // Two items of one list: only their places tell them apart.
    return field.path.joinToString(".").replace(".[", "[")
  }

  private fun isIndex(step: String) = step.startsWith('[')

  /** The last step of the field that holds the key of a map's entry. */
  const val KEY = "{key}"

  /** Keys that say nothing without the one above. */
  private val VAGUE = setOf("name", "number", "port", "key", "value", "kind", "type")

  private const val LABEL_MOST = 63
}
