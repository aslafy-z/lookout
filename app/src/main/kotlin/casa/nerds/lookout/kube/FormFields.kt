package casa.nerds.lookout.kube

import casa.nerds.lookout.kube.CreateForm.Field
import casa.nerds.lookout.kube.CreateForm.Group
import casa.nerds.lookout.kube.SchemaSkeleton.ValueType

/**
 * The fields a person adds to the form of a new object ([CreateForm]), from the whole schema of
 * its kind: found by name ([search]), or by one of the few [shortcuts] of the kind. An item of
 * a list and an object come with the fields they require, an entry of a map with its key.
 */
object FormFields {

  /** What is added at once under [label]: the field at [path] of the schema, or a [set] of fields of a container. */
  data class Shortcut(val label: String, val path: String? = null, val set: PodSet? = null)

  /** Fields that go together in a pod, though the schema has them apart or asks for none of them. */
  enum class PodSet {
    RESOURCES,
    READINESS,
    LIVENESS,
    CLAIM,
    CONFIG_MAP,
    SECRET,
  }

  /**
   * The fields of [schema] whose path holds the words of [query] in order, those named so first,
   * then the nearest to the root; every field, nearest first, without a query. [under] keeps to
   * the fields of the object or list at that path. A field a form cannot hold (a map of objects,
   * free JSON) is left out, and so are its fields; one [held] already stays out, not its fields.
   */
  fun search(schema: KindSchema, query: String, under: String? = null, held: Set<String> = emptySet(), limit: Int = SHOWN): List<SchemaEntry> {
    val words = query.lowercase().split(' ', '.').filter { it.isNotEmpty() }
    val found = mutableListOf<SchemaEntry>()
    var level = if (under == null) KindSchemas.fields(schema).filter { it.name !in HEADER } else entryAt(schema, under)?.let { KindSchemas.children(schema, it) }.orEmpty()
    var seen = 0
    var depth = 0
    while (level.isNotEmpty() && depth++ < DEPTH && seen < MOST_READ) {
      seen += level.size
      found += level.filter { it.path !in held && offered(it) && holds(it.path.substring(under?.length ?: 0).lowercase(), words) }
      level = level.filter { it.opens && ".*" !in it.steps }.flatMap { e -> KindSchemas.children(schema, e).filter { e.path != "metadata" || it.name in METADATA } }
    }
    val last = words.lastOrNull() ?: return found.take(limit)
    return found.sortedBy { if (it.name.equals(last, ignoreCase = true)) 0 else if (it.name.startsWith(last, ignoreCase = true)) 1 else if (it.name.contains(last, ignoreCase = true)) 2 else 3 }.take(limit)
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
        if (value is SchemaSkeleton.Node.Fields && entryAt(schema, path)?.let { it.opens && it.steps.isEmpty() } == true) {
          out += path
          walk(value, "$path.")
        }
      }
    }
    walk(body, "")
    return out
  }

  /** The [shortcuts] of [type]: those of a workload's container, else the first optional fields of its `spec`. */
  fun shortcuts(type: ResourceType, schema: KindSchema, shown: List<Field>): List<Shortcut> {
    val pod = POD["${type.group}/${type.kind}"]
    if (pod != null) {
      return listOf(Shortcut("env", "$pod.containers[].env"), Shortcut("ports", "$pod.containers[].ports")) +
        listOf("resources" to PodSet.RESOURCES, "readinessProbe" to PodSet.READINESS, "livenessProbe" to PodSet.LIVENESS, "volume pvc" to PodSet.CLAIM, "volume configMap" to PodSet.CONFIG_MAP, "volume secret" to PodSet.SECRET)
          .filter { (_, set) -> set.ordinal > PodSet.LIVENESS.ordinal || shown.none { it.group?.id == set.name } }
          .map { (label, set) -> Shortcut(label, set = set) } +
        Shortcut("args", "$pod.containers[].args")
    }
    val spec = KindSchemas.fields(schema).firstOrNull { it.name == "spec" } ?: return emptyList()
    return KindSchemas.children(schema, spec).filter { e -> offered(e) && !DEPRECATED.containsMatchIn(e.description) && (repeats(e) || shown.none { it.path.take(2) == listOf("spec", e.name) }) }.take(SHORTCUTS).map { Shortcut(it.name, it.path) }
  }

  /** The fields [shortcut] adds to those [shown] over [body]; none when the schema has no such field. */
  fun add(type: ResourceType, schema: KindSchema, body: SchemaSkeleton.Node.Fields, shown: List<Field>, shortcut: Shortcut): List<Field> {
    shortcut.path?.let { path -> return entryAt(schema, path)?.let { add(schema, body, shown, it) }.orEmpty() }
    val pod = POD["${type.group}/${type.kind}"]?.split('.') ?: return emptyList()
    val container = pod + listOf("containers", "[0]")
    return when (val set = shortcut.set ?: return emptyList()) {
      PodSet.RESOURCES -> {
        val root = container + "resources"
        val group = Group(set.name, "resources")
        listOf("requests" to "cpu", "requests" to "memory", "limits" to "cpu", "limits" to "memory").map { (of, what) -> Field(root + of + what, "$of.$what", ValueType.QUANTITY, optional = true, group = group) }
      }
      PodSet.READINESS, PodSet.LIVENESS -> {
        val root = container + shortcut.label
        val group = Group(set.name, shortcut.label, root)
        listOf(
          Field(root + listOf("httpGet", "path"), "httpGet.path", ValueType.TEXT, optional = true, default = "/", group = group),
          Field(root + listOf("httpGet", "port"), "httpGet.port", ValueType.INTEGER_OR_TEXT, group = group),
        )
      }
      PodSet.CLAIM, PodSet.CONFIG_MAP, PodSet.SECRET -> {
        val volume = pod + "volumes" + "[${CreateForm.next(body, shown, pod + "volumes")}]"
        val mount = container + "volumeMounts" + "[${CreateForm.next(body, shown, container + "volumeMounts")}]"
        val group = Group(volume.joinToString("."), shortcut.label)
        val (source, key) =
          when (set) {
            PodSet.CLAIM -> "persistentVolumeClaim" to "claimName"
            PodSet.CONFIG_MAP -> "configMap" to "name"
            else -> "secret" to "secretName"
          }
        listOf(
          Field(volume + source + key, key, ValueType.TEXT, group = group, also = listOf(volume + "name", mount + "name")),
          Field(mount + "mountPath", "mountPath", ValueType.TEXT, group = group),
        )
      }
    }
  }

  /**
   * The fields the field [entry] of the schema adds to those [shown] over [body]; on the way to
   * it each list is stepped into at its first item, or at the item of [under]. Empty when the
   * form has it already.
   */
  fun add(schema: KindSchema, body: SchemaSkeleton.Node.Fields, shown: List<Field>, entry: SchemaEntry, under: List<String>? = null): List<Field> {
    val at = concrete(entry.path, under)
    val value = entry.type.removePrefix("[]").removePrefix("map[string]")
    val fields =
      when {
        entry.type.startsWith("[]") -> {
          val item = at + "[${CreateForm.next(body, shown, at)}]"
          val group = Group(item.joinToString("."), entry.name, item.takeIf { entry.opens })
          if (entry.opens) members(schema, entry, item, item, group) else listOfNotNull(valueType(value)?.let { Field(item, entry.name, it, group = group) })
        }
        entry.type.startsWith("map[string]") -> {
          val place = at + "{${CreateForm.next(body, shown, at)}}"
          val group = Group(place.joinToString("."), entry.name)
          valueType(value)?.let { listOf(Field(place + CreateForm.KEY, "key", ValueType.TEXT, group = group), Field(place, "value", it, group = group)) }.orEmpty()
        }
        entry.opens -> members(schema, entry, at, at, Group(at.joinToString("."), entry.name, at))
        else -> listOfNotNull(leaf(entry, at, entry.name, required = true, Group(at.joinToString("."), entry.name)))
      }
    val held = shown.mapTo(mutableSetOf()) { it.path }
    return fields.filter { it.path !in held }
  }

  /** Where [path] of the schema (`containers[].env`) is in the object: `containers`, `[0]`, `env`, or on from [under], the item it was asked in. */
  private fun concrete(path: String, under: List<String>?): List<String> {
    val steps = path.split('.').flatMap { s -> if (s.endsWith("[]")) listOf(s.removeSuffix("[]"), "[0]") else listOf(s) }
    return if (under == null) steps else under + steps.drop(under.size)
  }

  /** The path of the schema for [path], a place of the object. */
  fun schemaPath(path: List<String>): String = path.joinToString(".").replace(Regex("\\.\\[\\d+]"), "[]")

  /** What [entry], an object or an item of a list at [base], asks for; when it asks for nothing, the plain values it can hold. */
  private fun members(schema: KindSchema, entry: SchemaEntry, base: List<String>, root: List<String>, group: Group, depth: Int = 0): List<Field> {
    val children = KindSchemas.children(schema, entry)
    fun label(path: List<String>) = path.drop(root.size).filterNot { it.startsWith('[') }.joinToString(".")
    val extra = EXTRA[entry.type.removePrefix("[]")].orEmpty()
    val asked =
      children.filter { it.required || it.name in extra }.flatMap { c ->
        val at = base + c.name
        when {
          c.opens && depth < NESTED && ".*" !in c.steps -> members(schema, c, if (c.type.startsWith("[]")) at + "[0]" else at, root, group, depth + 1)
          c.type.startsWith("[]") -> listOfNotNull(valueType(c.type.removePrefix("[]"))?.let { Field(at + "[0]", label(at), it, group = group) })
          else -> listOfNotNull(leaf(c, at, label(at), c.required, group))
        }
      }
    if (asked.isNotEmpty() || depth > 0) return asked
    return children.mapNotNull { c -> leaf(c, base + c.name, c.name, required = false, group) }.take(VALUES)
  }

  private fun leaf(entry: SchemaEntry, at: List<String>, label: String, required: Boolean, group: Group): Field? =
    valueType(entry.type)?.let { t ->
      Field(at, label, if (entry.values.isNotEmpty()) ValueType.CHOICE else t, entry.values, optional = !required, default = entry.default?.takeIf { it.isNotEmpty() }, group = group)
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

  private fun repeats(entry: SchemaEntry) = entry.type.startsWith("[]") || entry.type.startsWith("map[string]")

  private fun offered(entry: SchemaEntry): Boolean = (entry.opens && ".*" !in entry.steps && entry.path != "spec" && entry.path != "metadata") || valueType(entry.type.removePrefix("[]").removePrefix("map[string]")) != null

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
  private val EXTRA = mapOf("EnvVar" to setOf("value"), "ContainerPort" to setOf("name"), "ServicePort" to setOf("name", "targetPort"), "HTTPGetAction" to setOf("path"))

  /** Where the pod of a workload is, by `group/Kind`. */
  private val POD =
    mapOf(
      "/Pod" to "spec",
      "apps/Deployment" to "spec.template.spec",
      "apps/StatefulSet" to "spec.template.spec",
      "apps/DaemonSet" to "spec.template.spec",
      "batch/Job" to "spec.template.spec",
      "batch/CronJob" to "spec.jobTemplate.spec.template.spec",
    )
  private val DEPRECATED = Regex("^\\s*deprecated", RegexOption.IGNORE_CASE)
  private const val DEPTH = 10

  /** Schemas can hold themselves: a search reads no more fields than this. */
  private const val MOST_READ = 6_000
  private const val SHOWN = 60
  private const val SHORTCUTS = 8
  private const val VALUES = 8
  private const val NESTED = 4
}
