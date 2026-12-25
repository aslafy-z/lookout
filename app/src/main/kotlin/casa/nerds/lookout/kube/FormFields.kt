package casa.nerds.lookout.kube

import casa.nerds.lookout.kube.CreateForm.Field
import casa.nerds.lookout.kube.CreateForm.Group
import casa.nerds.lookout.kube.SchemaSkeleton.ValueType

/**
 * The fields a person adds to the form of a new object ([CreateForm]), from the whole schema of
 * its kind, whatever it is: found by name ([search]), or by one of the few [shortcuts]. An item of
 * a list and an object come with the fields they require, an entry of a map with its key.
 */
object FormFields {

  /**
   * The fields of [schema] whose path holds the words of [query] in order, those named so first,
   * then those of an object the form fills already, then the nearest to the root; every field,
   * nearest first, without a query. [under] keeps to
   * the fields of the object or list at that path. One [held] already stays out, not its fields;
   * those of a map's values are asked with its entry. One set [once] stays out with all its fields.
   */
  fun search(schema: KindSchema, query: String, under: String? = null, held: Set<String> = emptySet(), once: Set<String> = emptySet(), limit: Int = SHOWN): List<SchemaEntry> {
    val words = query.lowercase().split(' ', '.').filter { it.isNotEmpty() }
    val found = mutableListOf<SchemaEntry>()
    var level = if (under == null) KindSchemas.fields(schema).filter { it.name !in HEADER } else entryAt(schema, under)?.let { KindSchemas.children(schema, it) }.orEmpty()
    var seen = 0
    var depth = 0
    while (level.isNotEmpty() && depth++ < DEPTH && seen < MOST_READ) {
      seen += level.size
      level = level.filter { it.path !in once }
      found += level.filter { it.path !in held && offered(it) && holds(it.path.substring(under?.length ?: 0).lowercase(), words) }
      level = level.filter { it.opens && (it.steps.isEmpty() || it.steps == "[]") }.flatMap { e -> KindSchemas.children(schema, e).filter { e.path != "metadata" || it.name in METADATA } }
    }
    val last = words.lastOrNull() ?: return found.take(limit)
    val filled = held.mapTo(mutableSetOf()) { it.substringBeforeLast('.', "") } - setOf("", "spec", "metadata")
    val named = compareBy<SchemaEntry> { if (it.name.equals(last, ignoreCase = true)) 0 else if (it.name.startsWith(last, ignoreCase = true)) 1 else if (it.name.contains(last, ignoreCase = true)) 2 else 3 }
    return found.sortedWith(named.thenBy { it.path.substringBeforeLast('.', "") !in filled }).take(limit)
  }

  /**
   * The paths of the schema [search] leaves out: the plain values among [shown], and the objects
   * [body] holds already. A list or a map takes more, so it stays. With [root], the item being
   * added to, only what that item holds counts.
   */
  fun held(schema: KindSchema, body: SchemaSkeleton.Node.Fields, shown: List<Field>, root: List<String>? = null): Set<String> {
    val out = mutableSetOf<String>()
    for (f in shown) {
      if (root != null && f.path.take(root.size) != root) continue
      if (!f.isKey && !f.path.last().startsWith('[') && !f.path.last().startsWith('{')) out += schemaPath(f.path)
    }
    fun walk(node: SchemaSkeleton.Node.Fields, prefix: String) {
      for ((key, value) in node.fields) {
        val path = prefix + key
        // A field of a list is added to its first item.
        ((value as? SchemaSkeleton.Node.Items)?.items?.firstOrNull() as? SchemaSkeleton.Node.Fields)?.let { walk(it, "$path[].") }
        if (value is SchemaSkeleton.Node.Fields && entryAt(schema, path)?.let { it.opens && it.steps.isEmpty() } == true) {
          out += path
          walk(value, "$path.")
        }
      }
    }
    walk(body, "")
    return out
  }

  /** Whether the item of a list, or the object, at [root] can take a field more than those [shown]. */
  fun takesMore(schema: KindSchema, body: SchemaSkeleton.Node.Fields, shown: List<Field>, root: List<String>): Boolean {
    val held = held(schema, body, shown, root)
    fun left(entry: SchemaEntry): Boolean = KindSchemas.children(schema, entry).any { it.path !in held || (it.opens && it.steps.isEmpty() && left(it)) }
    return entryAt(schema, schemaPath(root))?.let(::left) ?: true
  }

  /** What Add offers on [draft]: what its kind has of its own, else the first optional fields of the `spec`, or of the object for a kind without one. */
  fun shortcuts(draft: FormDraft): List<Shortcut> {
    FormCustoms.of(draft.type).shortcuts(draft)?.let { return it }
    val roots = KindSchemas.fields(draft.schema).filter { it.name !in HEADER && it.name != "metadata" }
    val from = roots.firstOrNull { it.name == "spec" && it.opens }?.let { KindSchemas.children(draft.schema, it) } ?: roots
    val shown = draft.shown.map { schemaPath(it.path) }
    return from.filter { e -> e.path !in draft.once && !DEPRECATED.containsMatchIn(e.description) && (repeats(e) || shown.none { it == e.path || it.startsWith(e.path + ".") }) }.take(SHORTCUTS).map { shortcut(it.name, it.path) }
  }

  /** A [Shortcut] that adds the field at [path] of the schema; nothing when the schema has none. */
  fun shortcut(label: String, path: String) = Shortcut(label) { draft -> entryAt(draft.schema, path)?.let { add(draft, it) }.orEmpty() }

  /**
   * The fields the field [entry] of the schema adds to those [shown] over [body]; on the way to
   * it each list is stepped into at the first item of [draft], or at the item of [under]. Empty when the
   * form has it already.
   */
  fun add(draft: FormDraft, entry: SchemaEntry, under: List<String>? = null): List<Field> {
    val schema = draft.schema
    val at = concrete(entry.path, under, draft)
    val item = KindSchemas.item(schema, entry)
    val fields =
      when {
        item != null && entry.type.startsWith("[]") && (entry.steps == "[]" || valueType(item.type) != null) -> {
          val place = at + "[${CreateForm.next(draft.body, draft.shown, at)}]"
          val group = Group(place.joinToString("."), entry.name, place.takeIf { entry.opens })
          if (entry.opens) members(schema, entry, place, place, group) else listOf(leaf(item, place, entry.name, required = true, group))
        }
        item != null && entry.type.startsWith("map[string]") && (entry.steps == ".*" || valueType(item.type) != null) -> {
          val place = at + "{${CreateForm.next(draft.body, draft.shown, at)}}"
          val group = Group(place.joinToString("."), entry.name, place.takeIf { entry.opens })
          val values = if (entry.opens) members(schema, entry, place, place, group) else listOf(leaf(item, place, "value", required = true, group))
          listOf(Field(place + CreateForm.KEY, "key", ValueType.TEXT, group = group)) + values
        }
        entry.opens && entry.steps.isEmpty() -> members(schema, entry, at, at, Group(at.joinToString("."), entry.name, at))
        else -> listOf(leaf(entry, at, entry.name, required = true, Group(at.joinToString("."), entry.name)).let { it.copy(label = CreateForm.labelAdded(it, draft.shown)) })
      }
    val held = draft.shown.mapTo(mutableSetOf()) { it.path }
    return fields.filter { it.path !in held }.map { FormCustoms.fit(draft.type, it) }
  }

  /** Where [path] of the schema (`containers[].env`) is in the object: `containers`, `[0]`, `env`, or on from [under], the item it was asked in. */
  private fun concrete(path: String, under: List<String>?, draft: FormDraft): List<String> {
    val steps = path.split('.').flatMap { s -> if (s.endsWith("[]")) listOf(s.removeSuffix("[]"), ITEM) else listOf(s) }
    return (if (under == null) steps else under + steps.drop(under.size)).fold(emptyList<String>()) { at, step -> if (step == ITEM) draft.item(at) else at + step }
  }

  /** The path of the schema for [path], a place of the object. */
  fun schemaPath(path: List<String>): String = path.joinToString(".").replace(Regex("\\.\\[\\d+]"), "[]").replace(Regex("\\{\\d+\\}"), "*")

  /** What [entry], an object or an item at [base], asks for; when it asks for nothing, the plain values it can hold. */
  private fun members(schema: KindSchema, entry: SchemaEntry, base: List<String>, root: List<String>, group: Group, depth: Int = 0): List<Field> {
    val children = KindSchemas.children(schema, entry)
    fun label(path: List<String>) = path.drop(root.size).filterNot { it.startsWith('[') }.joinToString(".")
    val extra = EXTRA[entry.type.removePrefix("[]").removePrefix("map[string]")].orEmpty()
    val asked =
      children.filter { it.required || it.name in extra }.flatMap { c ->
        val at = base + c.name
        when {
          c.opens && depth < NESTED && c.steps.isEmpty() -> members(schema, c, at, root, group, depth + 1)
          c.opens && depth < NESTED && c.steps == "[]" -> members(schema, c, at + "[0]", root, group, depth + 1)
          else -> listOf(leaf(c, at, label(at), c.required, group))
        }
      }
    if (asked.isNotEmpty() || depth > 0) return asked
    val plain = children.filter { valueType(it.type) != null || it.type == TEXTS }.take(VALUES).map { leaf(it, base + it.name, it.name, required = false, group) }
    return plain.ifEmpty { listOf(Field(base, group.title, ValueType.YAML, group = group)) }
  }

  /** One field for [entry]: by its type, a list of texts on one line, and what no control takes as YAML. The schemas of built-in kinds give `0` to a number that has no default. */
  internal fun leaf(entry: SchemaEntry, at: List<String>, label: String, required: Boolean, group: Group?): Field {
    val type = valueType(entry.type) ?: if (entry.type == TEXTS) ValueType.LIST else ValueType.YAML
    val choices = entry.values.takeIf { type == ValueType.TEXT && it.isNotEmpty() }
    return Field(at, label, if (choices != null) ValueType.CHOICE else type, choices.orEmpty(), optional = !required, default = entry.default?.takeIf { it.isNotEmpty() && !(required && it == "0") && type != ValueType.YAML && type != ValueType.LIST }, group = group)
  }

  private fun valueType(type: String): ValueType? =
    when (type) {
      "string", "Time", "MicroTime", "Duration" -> ValueType.TEXT
      "integer" -> ValueType.INTEGER
      "number" -> ValueType.NUMBER
      "boolean" -> ValueType.BOOLEAN
      "int-or-string", "IntOrString" -> ValueType.INTEGER_OR_TEXT
      "Quantity" -> ValueType.QUANTITY
      else -> null
    }

  /** What the schema says of the value [field] takes; null for the key of a map's entry, and where the schema says nothing. */
  fun entryOf(schema: KindSchema, field: Field): SchemaEntry? {
    if (field.isKey) return null
    val entry = KindSchemas.at(schema, field.keys) ?: return null
    return if (field.path.last().let { it.startsWith('[') || it.startsWith('{') }) KindSchemas.item(schema, entry) else entry
  }

  private fun repeats(entry: SchemaEntry) = entry.type.startsWith("[]") || entry.type.startsWith("map[string]")

  private fun offered(entry: SchemaEntry): Boolean = entry.path != "metadata" && !(entry.opens && entry.path == "spec")

  private fun entryAt(schema: KindSchema, path: String): SchemaEntry? = KindSchemas.at(schema, path.removeSuffix("[]").replace("[]", "").split('.'))

  private fun holds(path: String, words: List<String>): Boolean {
    var from = 0
    for (w in words) {
      val at = path.indexOf(w, from)
      if (at < 0) return false
      from = at + w.length
    }
    return true
  }

  /** Written by the form itself, or by the API server. */
  private val HEADER = setOf("apiVersion", "kind", "status")
  private val METADATA = setOf("labels", "annotations")

  /** Fields the schema does not require of an object, but that it says little without. */
  private val EXTRA = mapOf(
      "EnvVar" to setOf("value"),
      "ContainerPort" to setOf("name", "protocol"),
      "ServicePort" to setOf("name", "targetPort", "protocol"),
      "HTTPGetAction" to setOf("path"),
      "PolicyRule" to setOf("apiGroups", "resources"),
    )

  private val DEPRECATED = Regex("^\\s*deprecated", RegexOption.IGNORE_CASE)
  private const val TEXTS = "[]string"

  /** The step into an item of a list, before it is known which. */
  private const val ITEM = "[]"
  private const val DEPTH = 10

  /** Schemas can hold themselves: a search reads no more fields than this. */
  private const val MOST_READ = 6_000
  private const val SHOWN = 60
  private const val SHORTCUTS = 8
  private const val VALUES = 8
  private const val NESTED = 4
}
