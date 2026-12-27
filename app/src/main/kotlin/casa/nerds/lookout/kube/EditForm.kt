package casa.nerds.lookout.kube

import casa.nerds.lookout.kube.CreateForm.Field
import casa.nerds.lookout.kube.CreateForm.Group
import casa.nerds.lookout.kube.SchemaSkeleton.ValueType
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The fields of [CreateForm] on an object that exists: what it sets, each value in its field, and
 * what was changed put back in it. What was not touched stays as the cluster holds it, and a
 * credential is neither shown nor written. A field that holds its default is left out, as on a
 * new object: it can be added like any other.
 */
object EditForm {

  /**
   * The form an object opens on: its own [fields], those of the items of its lists and maps ([added]), and the text each starts with.
   * [once] are the fields it sets for good, by their path in the schema: not shown, and not to be added either.
   */
  class Start(val obj: JsonObject, val fields: List<Field>, val added: List<Field>, val typed: Map<String, String>, val once: Set<String> = emptySet()) {
    internal val all = fields + added

    /** The sections closed at first: with many fields, all but the one that holds an image, or the first. */
    val folded: Set<String> by lazy {
      val titles = added.mapNotNull { it.group?.title }.distinct()
      if (all.size <= FEW) emptySet() else titles.toSet() - added.filter { it.path.last() == "image" }.mapNotNull { it.group?.title }.distinct().ifEmpty { titles.take(1) }.toSet()
    }

    /** Whether [other] has the same fields for the same items, whatever their values. */
    fun fits(other: Start): Boolean = all.map { it.id } == other.all.map { it.id } && all.all { (!it.isKey && it.path.last() != "name") || typed[it.id] == other.typed[it.id] }
  }

  /**
   * The form of [obj], without what the API server owns ([YamlEdit.clean]); null when it sets nothing a field can hold, or more
   * than a form can show. An object that sets nothing but what is set once has a form without fields, to add others to.
   */
  fun of(type: ResourceType, schema: KindSchema, obj: JsonObject): Start? {
    val reader = Reader(type, schema, InlineCredentials.held(obj) + ChartValues.textPaths(obj) + LoginWords.paths(obj))
    // What the object is comes before its labels.
    for ((key, value) in obj.entries.sortedBy { it.key == "metadata" }) {
      if (key == "metadata") for (map in METADATA) ((value as? JsonObject)?.get(map) as? JsonObject)?.let { reader.texts(it, listOf(key, map)) }
      else if (key !in HEADER) reader.read(value, listOf(key), listOf(key), null)
    }
    if (reader.found.isEmpty() && (reader.once.isEmpty() || reader.credentials.isNotEmpty()) || reader.found.size > MOST) return null
    val (items, own) = reader.found.partition { it.group != null }
    // An item is read by its name, and labels come after what the object runs.
    val added = items.groupBy { it.group }.values.flatMap { held -> held.sortedByDescending { it.isKey || it.label == "name" } }.sortedBy { f -> f.keys.any { it in METADATA } }
    val titles = titles(added.mapNotNull { it.group?.id }.distinct(), reader.typed)
    return Start(
      obj,
      own.map { FormCustoms.fit(type, it.copy(label = CreateForm.label(it, own))) },
      added.map { f -> FormCustoms.fit(type, f.copy(group = f.group?.let { it.copy(title = titles.getValue(it.id)) })) },
      reader.typed,
      reader.once,
    )
  }

  /** The [fields] one object of the manifest holds, named from it; [under] is its path in `spec`, null for `spec` itself. */
  class Part(val under: String?, val fields: List<Field>)

  /**
   * [fields] under the objects that hold them, in the order of the manifest: `duration` says
   * nothing without `syncPolicy.retry.backoff` over it. An object with one field gives it to the
   * one that holds it, with its name in front (`retry.limit`). Those of `spec` itself come first.
   */
  fun parts(fields: List<Field>): List<Part> {
    val paths = fields.map { f -> if (f.path.size > 1 && f.path.first() == "spec") f.path.drop(1) else f.path }
    val under = paths.mapTo(mutableListOf()) { it.dropLast(1) }
    for (depth in (under.maxOfOrNull { it.size } ?: 0) downTo 1) {
      under.withIndex().filter { it.value.size == depth }.groupBy { it.value }.values.filter { it.size == 1 }.forEach { (one) -> under[one.index] = one.value.dropLast(1) }
    }
    return fields.indices
      .groupBy { under[it] }
      .entries
      // An object comes before those it holds.
      .sortedWith(compareBy({ (holder, _) -> if (holder.isEmpty()) -1 else paths.indexOfFirst { it.take(holder.size) == holder } }, { (holder, _) -> holder.size }))
      .map { (holder, held) -> Part(holder.takeIf { it.isNotEmpty() }?.let(::pathText), held.map { fields[it].copy(label = pathText(paths[it].drop(holder.size))) }) }
  }

  private fun pathText(path: List<String>) = path.joinToString(".").replace(".[", "[")

  /**
   * The title of the section each of the [groups] goes in: the shortest end of its path that no
   * other list or map has (`metadata.labels`, `template.metadata.labels`), and the name of the
   * item it is in when that one is not alone (`env · web`).
   */
  private fun titles(groups: List<String>, typed: Map<String, String>): Map<String, String> {
    val keys = groups.associateWith { id -> id.split('.').filterNot { it.startsWith('[') || it.startsWith('{') } }
    val paths = keys.values.distinct()
    return groups.associateWith { id ->
      val own = keys.getValue(id)
      val title = (1..own.size).map { own.takeLast(it) }.first { end -> end == own || paths.none { it != own && it.takeLast(end.size) == end } }.joinToString(".")
      val steps = id.split('.')
      val holder = steps.dropLast(1).indexOfLast { it.startsWith('[') }.takeIf { it > 0 }
      val list = holder?.let { steps.take(it).joinToString(".") }
      val name = holder?.let { typed[(steps.take(it + 1) + "name").joinToString(".")] }
      if (name != null && groups.count { it.startsWith("$list.[") && it.count { c -> c == '.' } == holder } > 1) "$title · $name" else title
    }
  }

  private class Reader(val type: ResourceType, val schema: KindSchema, val credentials: List<List<String>>) {
    val found = mutableListOf<Field>()
    val typed = mutableMapOf<String, String>()
    val once = mutableSetOf<String>()

    /** [at] is the place in the form, [raw] the same with the keys of maps as the object has them, and the index of an item. */
    fun read(value: JsonElement, at: List<String>, raw: List<String>, group: Group?) {
      if (value is JsonNull) return
      val entry = KindSchemas.at(schema, at.filterNot { it.startsWith('[') })
      if (at.joinToString(".") in SET_ONCE[type.kind to type.group].orEmpty() || entry?.rules.orEmpty().any { it.rule.replace(" ", "") == "self==oldSelf" }) {
        once += FormFields.schemaPath(at)
        return
      }
      when {
        entry == null -> leaf(null, value, at, raw, group)
        value is JsonObject && entry.type.startsWith(MAP) ->
          value.entries.forEachIndexed { i, (key, held) ->
            if (credentials.any { it == raw + key }) return@forEachIndexed
            val place = at + "{$i}"
            val item = Group(place.joinToString("."), entry.name, place.takeIf { entry.opens })
            key(place, key, item)
            if (entry.opens && held is JsonObject) children(held, place, raw + key, item) else leaf(KindSchemas.item(schema, entry), held, place, raw + key, item)
          }
        value is JsonObject && entry.opens && entry.steps.isEmpty() -> children(value, at, raw, group)
        value is JsonArray && entry.opens && entry.steps == "[]" && value.all { it is JsonObject } ->
          value.forEachIndexed { i, held ->
            val place = at + "[$i]"
            children(held as JsonObject, place, raw + "$i", Group(place.joinToString("."), entry.name, place))
          }
        else -> leaf(entry, value, at, raw, group)
      }
    }

    /** The labels or the annotations, but those Kubernetes sets itself. */
    fun texts(map: JsonObject, at: List<String>) {
      map.entries.forEachIndexed { i, (key, held) ->
        if (key == YamlView.LAST_APPLIED || ObjectEdits.systemOwned(key) || held !is JsonPrimitive || credentials.any { it == at + key }) return@forEachIndexed
        val place = at + "{$i}"
        val item = Group(place.joinToString("."), at.last())
        key(place, key, item)
        put(Field(place, "value", ValueType.TEXT, optional = true, group = item, long = '\n' in held.content), held.content)
      }
    }

    private fun children(obj: JsonObject, at: List<String>, raw: List<String>, group: Group?) = obj.forEach { (key, value) -> read(value, at + key, raw + key, group) }

    private fun key(place: List<String>, key: String, item: Group) = put(Field(place + CreateForm.KEY, "key", ValueType.TEXT, group = item), key)

    private fun leaf(entry: SchemaEntry?, value: JsonElement, at: List<String>, raw: List<String>, group: Group?) {
      if (credentials.any { it.take(raw.size) == raw }) return
      val root = group?.root?.size ?: 0
      val label = if (at.last().startsWith('{')) "value" else at.drop(root).filterNot { it.startsWith('[') }.joinToString(".")
      val field = entry?.let { FormFields.leaf(it, at, label, required = it.required && !at.last().startsWith('{'), group) }
      val fitting = field?.let { fit(it, value) }
      if (fitting != null && fitting.optional && value is JsonPrimitive && isDefault(entry, at, value.content)) return
      if (fitting != null) put(fitting, if (value is JsonArray) value.joinToString(", ") { (it as JsonPrimitive).content } else (value as JsonPrimitive).content)
      else put(Field(at, label, ValueType.YAML, optional = field?.optional ?: true, group = group), yaml(value))
    }

    private fun isDefault(entry: SchemaEntry?, at: List<String>, text: String): Boolean {
      if (at.last().startsWith('{')) return false
      if (entry?.default == text) return true
      val keys = at.filterNot { it.startsWith('[') || it.startsWith('{') }
      if (keys.dropLast(1).lastOrNull()?.endsWith("Probe") == true && PROBE[keys.last()] == text) return true
      return type.group in WORKLOADS && DEFAULTS[keys.last()] == text
    }

    /** [field] when its control gives [value] back as it is; null when only YAML does. */
    private fun fit(field: Field, value: JsonElement): Field? =
      when {
        field.type == ValueType.LIST -> field.takeIf { value is JsonArray && value.isNotEmpty() && value.all { it is JsonPrimitive && it.isString && ',' !in it.content && it.content == it.content.trim() && it.content.isNotEmpty() } }
        value !is JsonPrimitive || field.type == ValueType.YAML -> null
        field.type == ValueType.CHOICE -> if (value.content in field.choices) field else field.copy(type = ValueType.TEXT, choices = emptyList())
        else -> field.copy(long = '\n' in value.content).takeIf { CreateForm.problem(it.copy(optional = true), value.content) == null && (value.content.isEmpty() || CreateForm.value(it, value.content) == value) }
      }

    private fun put(field: Field, text: String) {
      found += field
      typed[field.id] = text
    }

    private fun yaml(value: JsonElement) = YamlWrite.text(JsonObject(mapOf("value" to value))).removePrefix("value:").removePrefix("\n").trimIndent().trim('\n')
  }

  /**
   * The object of [start] with the form as it is now: the fields [shown], and the texts [typed]
   * in them. An optional field left empty is taken out, and so is an item that is not shown any
   * more. A new item comes after those the list has. What is no value of its field goes as it is typed.
   */
  fun edited(start: Start, shown: List<Field>, typed: Map<String, String>): JsonObject {
    val groups = shown.mapNotNullTo(mutableSetOf()) { it.group?.id }
    val gone = start.added.filter { it.group?.id !in groups }.map(::placeOf).distinct().let { all -> all.filter { p -> all.none { it.size < p.size && p.take(it.size) == it } } }
    val live = shown.filter { f -> gone.none { f.path.take(it.size) == it } }
    val before = start.all.associateBy { it.id }
    fun text(f: Field) = typed[f.id].orEmpty()
    fun changed(f: Field) = f.id !in before || text(f) != start.typed[f.id].orEmpty()
    fun keyBefore(place: List<String>) = start.typed[(place + CreateForm.KEY).joinToString(".")]
    fun keyNow(place: List<String>) = CreateForm.keyAt(place, typed)
    fun resolved(path: List<String>, key: (List<String>) -> String?) = path.mapIndexed { i, step -> if (step.startsWith('{')) key(path.take(i + 1)) ?: step else step }

    var out: JsonElement = start.obj
    for (place in gone.filter { it.last().startsWith('{') }) out = without(out, resolved(place, ::keyBefore))
    for (f in live) {
      if (f.isKey || f.id !in before || !changed(f)) continue
      val at = resolved(f.path, ::keyBefore)
      out = if (text(f).isBlank() && f.optional && !at.isItem(f)) without(out, at) else put(out, at, CreateForm.value(f, text(f)))
    }
    // The group of a subject goes with its kind: without one, the API server writes that of the new kind.
    for (kind in live.filter { it.keys == SUBJECT_KIND && it.id in before && changed(it) }) {
      val group = kind.path.dropLast(1) + "apiGroup"
      if (group.joinToString(".").let { typed[it] == start.typed[it] } && at(out, group) != null) out = without(out, group)
    }
    val renamed = live.filter { it.isKey && it.id in before && changed(it) }.groupBy { it.path.dropLast(2) }
    for ((map, keys) in renamed.entries.sortedByDescending { it.key.size }) {
      val names = keys.associate { start.typed.getValue(it.id) to keyNow(it.path.dropLast(1)) }
      out = change(out, resolved(map, ::keyBefore)) { held -> JsonObject((held as? JsonObject).orEmpty().entries.associate { (k, v) -> (names[k] ?: k) to v }) }
    }
    // Items added then removed leave holes: a new one takes the end of its list.
    val places = mutableMapOf<List<String>, String>()
    fun placed(path: List<String>): List<String> {
      val to = mutableListOf<String>()
      for ((i, step) in path.withIndex()) {
        val here = path.take(i + 1)
        val known = before.values.any { it.path.take(i + 1) == here }
        to += if (step.startsWith('{')) keyNow(here) else if (step.startsWith('[') && !known) places.getOrPut(here) { "[${(at(out, to) as? JsonArray)?.size ?: 0}]" } else step
      }
      return to
    }
    for (f in live) {
      if (f.isKey || f.id in before || (text(f).isBlank() && !f.path.last().startsWith('{'))) continue
      out = put(out, placed(f.path), CreateForm.value(f, text(f)))
      if (f.also.isEmpty()) continue
      // A volume is named after what it reads, apart from those the pod has.
      val names = f.also.map(::placed)
      val taken = (at(out, names.first().dropLast(2)) as? JsonArray).orEmpty().mapNotNullTo(mutableSetOf()) { ((it as? JsonObject)?.get(names.first().last()) as? JsonPrimitive)?.content }
      val name = JsonPrimitive(CreateForm.nameOf(text(f), taken))
      for (place in names) out = put(out, place, name)
    }
    for (place in gone.filter { it.last().startsWith('[') }.sortedWith(compareByDescending<List<String>> { it.size }.thenByDescending { index(it.last()) })) out = without(out, resolved(place, ::keyNow))
    return out as JsonObject
  }

  /** The value of a map's entry stays, empty, when its text is taken out: its key says it is there. */
  private fun List<String>.isItem(field: Field) = isNotEmpty() && field.path.last().startsWith('{')

  /** The list item or the map's entry [field] came with. */
  private fun placeOf(field: Field): List<String> = field.path.indices.map { field.path.take(it + 1) }.first { it.joinToString(".") == field.group?.id }

  private fun index(step: String) = step.trim('[', ']').toInt()

  private fun at(value: JsonElement?, path: List<String>): JsonElement? =
    path.fold(value) { v, step -> if (v is JsonArray) v.getOrNull(index(step)) else (v as? JsonObject)?.get(step) }

  private fun put(value: JsonElement?, path: List<String>, new: JsonElement): JsonElement = change(value, path) { new }

  /** [value] with what is at [path] made [to] something else, the objects and lists on the way made when they are missing. */
  private fun change(value: JsonElement?, path: List<String>, to: (JsonElement?) -> JsonElement): JsonElement {
    val step = path.firstOrNull() ?: return to(value)
    val rest = path.drop(1)
    if (value is JsonArray || (value !is JsonObject && step.startsWith('['))) {
      val items = (value as? JsonArray).orEmpty()
      val i = index(step)
      return JsonArray(if (i < items.size) items.mapIndexed { n, item -> if (n == i) change(item, rest, to) else item } else items + change(null, rest, to))
    }
    val held = (value as? JsonObject).orEmpty()
    return JsonObject(held + (step to change(held[step], rest, to)))
  }

  private fun without(value: JsonElement, path: List<String>): JsonElement {
    if (at(value, path) == null) return value
    return change(value, path.dropLast(1)) { held -> if (held is JsonArray) JsonArray(held.filterIndexed { i, _ -> i != index(path.last()) }) else JsonObject((held as JsonObject) - path.last()) }
  }

  private val HEADER = setOf("apiVersion", "kind", "status")
  private val METADATA = listOf("labels", "annotations")
  private const val MAP = "map[string]"
  private val SUBJECT_KIND = listOf("subjects", "kind")

  /** What the API server refuses to change once the object is made, and whose schema does not say so. */
  private val SET_ONCE =
    mapOf(
      ("Deployment" to "apps") to setOf("spec.selector"),
      ("ReplicaSet" to "apps") to setOf("spec.selector"),
      ("DaemonSet" to "apps") to setOf("spec.selector"),
      ("StatefulSet" to "apps") to setOf("spec.selector", "spec.serviceName", "spec.podManagementPolicy", "spec.volumeClaimTemplates"),
      ("Secret" to "") to setOf("type"),
      ("Service" to "") to setOf("spec.clusterIP", "spec.clusterIPs", "spec.healthCheckNodePort", "spec.loadBalancerClass"),
      // Only the size of a claim and its VolumeAttributesClass change once it exists.
      ("PersistentVolumeClaim" to "") to setOf("accessModes", "dataSource", "dataSourceRef", "selector", "storageClassName", "volumeMode", "volumeName").map { "spec.$it" }.toSet(),
      // What a volume is made of, for the sources people write by hand too.
      ("PersistentVolume" to "") to setOf("csi", "fc", "hostPath", "iscsi", "local", "nfs", "volumeMode").map { "spec.$it" }.toSet(),
      ("ResourceQuota" to "") to setOf("spec.scopes"),
      ("Job" to "batch") to setOf("backoffLimitPerIndex", "completionMode", "managedBy", "podFailurePolicy", "selector", "successPolicy", "template").map { "spec.$it" }.toSet(),
      ("StorageClass" to "storage.k8s.io") to setOf("parameters", "provisioner", "reclaimPolicy", "volumeBindingMode"),
      ("VolumeAttributesClass" to "storage.k8s.io") to setOf("driverName", "parameters"),
      ("IngressClass" to "networking.k8s.io") to setOf("spec.controller"),
      ("PriorityClass" to "scheduling.k8s.io") to setOf("preemptionPolicy", "value"),
      ("RuntimeClass" to "node.k8s.io") to setOf("handler"),
      ("RoleBinding" to "rbac.authorization.k8s.io") to setOf("roleRef"),
      ("ClusterRoleBinding" to "rbac.authorization.k8s.io") to setOf("roleRef"),
    )

  private val WORKLOADS = setOf("", "apps", "batch")

  /** What the API server writes in a workload or a Service that leaves them out; its schema does not say so. */
  private val DEFAULTS =
    mapOf(
      "progressDeadlineSeconds" to "600",
      "revisionHistoryLimit" to "10",
      "maxSurge" to "25%",
      "maxUnavailable" to "25%",
      "dnsPolicy" to "ClusterFirst",
      "restartPolicy" to "Always",
      "schedulerName" to "default-scheduler",
      "terminationGracePeriodSeconds" to "30",
      "terminationMessagePath" to "/dev/termination-log",
      "terminationMessagePolicy" to "File",
      "protocol" to "TCP",
      "externalTrafficPolicy" to "Cluster",
      "internalTrafficPolicy" to "Cluster",
      "ipFamilyPolicy" to "SingleStack",
      "sessionAffinity" to "None",
    )
  private val PROBE = mapOf("failureThreshold" to "3", "periodSeconds" to "10", "successThreshold" to "1", "timeoutSeconds" to "1")

  /** Up to this many fields every section is open. */
  private const val FEW = 16

  /** More fields than this are easier to read as YAML. */
  private const val MOST = 400
}
