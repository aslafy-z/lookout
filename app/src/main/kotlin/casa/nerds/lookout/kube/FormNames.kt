package casa.nerds.lookout.kube

import casa.nerds.lookout.kube.CreateForm.Field
import casa.nerds.lookout.kube.CreateForm.Group
import casa.nerds.lookout.kube.SchemaSkeleton.ValueType
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * The kind of the objects a field names. [reach] says where they may be, for a namespaced one.
 * [sets] are the fields beside it that go with the choice (`kind` of an `issuerRef`).
 */
data class Named(val kind: String, val group: String = "", val reach: Reach = Reach.SAME, val sets: Map<String, String> = emptyMap()) {
  enum class Reach {
    /** In the namespace of the new object. */
    SAME,
    /** In any, which the `namespace` beside the name says when it is another. */
    ACROSS,
    /** In any, which the `namespace` beside the name always says. */
    STATED,
    /** In the one its controller reads, whatever the namespace of the new object. */
    ANY,
  }
}

/** One value a field may take: [text], with what tells it from another of the same name ([about]) and the fields beside it to fill ([sets], empty to leave out). */
data class Offer(val text: String, val about: String = "", val sets: Map<String, String> = emptyMap())

/** A port of the Service [service], of [namespace] when it is not that of the new object, said [byName] or by number. */
data class PortOf(val service: String, val namespace: String?, val byName: Boolean)

/** A port a Service listens on; one alone may have no [name]. */
data class NamedPort(val number: Int, val name: String?)

/** The objects of the cluster a field of a form may name, for the fields every kind shares and those a [FormCustom] knows. */
object FormNames {

  /** What [field] of a new [type] names; empty when it is not the name of an object. */
  fun of(type: ResourceType, field: Field): List<Named> = if (field.isKey || field.type != ValueType.TEXT) emptyList() else FormCustoms.of(type).names(field).ifEmpty { shared(type, field) }

  /** What to offer for [field] of a [type] when it is a list of words, by the [kinds] the cluster serves. */
  fun words(type: ResourceType, field: Field, kinds: List<ApiKind>): List<Offer> = if (field.type == ValueType.LIST) FormCustoms.of(type).words(field, kinds) else emptyList()

  private fun shared(type: ResourceType, field: Field): List<Named> {
    val key = field.keys.last()
    if (key == "namespace") return NAMESPACES
    // Only Kubernetes' own words: a custom kind may mean anything by them.
    if (type.group.isNotEmpty() && ResourceTypes.forKind(type.kind)?.group != type.group) return emptyList()
    return listOfNotNull(BY_KEY[key] ?: BY_PARENT[field.keys.dropLast(1).lastOrNull()]?.takeIf { key == "name" })
  }

  /** What to offer of the [found] objects of a kind [named], for a new object in [namespace], by name. */
  fun offers(named: Named, found: List<IndexedObject>, namespace: String): List<Offer> =
    found
      .filter { it.namespace == null || named.reach != Named.Reach.SAME || it.namespace == namespace }
      // The roles of the control plane are many, and seldom the one to give.
      .sortedWith(compareBy({ it.namespace != null && it.namespace != namespace }, { it.name.startsWith("system:") }, { it.name }, { it.namespace }))
      .map { o ->
        val elsewhere = o.namespace?.takeIf { it != namespace }
        val across =
          when (named.reach) {
            Named.Reach.ACROSS -> mapOf("namespace" to elsewhere.orEmpty())
            Named.Reach.STATED -> mapOf("namespace" to o.namespace.orEmpty())
            Named.Reach.SAME, Named.Reach.ANY -> emptyMap()
          }
        Offer(o.name, elsewhere ?: named.sets["kind"].orEmpty(), named.sets + across)
      }

  /** The namespaces to offer: those of the cluster among [found], or without their list those of its objects and those [access] is held to, which may hold nothing yet. */
  fun namespaces(found: List<IndexedObject>, access: AccessView?): List<Offer> =
    (found.mapNotNull { if (it.kind == "Namespace") it.name else it.namespace } + access?.takeIf { it.missing(Listed.NAMESPACES) }?.namespaces.orEmpty()).distinct().sorted().map { Offer(it) }

  /** Those of [offered] that hold [typed], the ones that start with it first; none once it is one of them whole, unless picking it would fill more than the name. */
  fun matching(offered: List<Offer>, typed: String): List<Offer> =
    offered.filter { typed in it.text }.sortedByDescending { it.text.startsWith(typed) }.let { found -> if (found.any { it.text == typed } && found.none { it.text == typed && it.sets.isNotEmpty() }) emptyList() else found }

  /**
   * What picking [offer] in [field] types, by [Field.id], and the fields it adds: one beside
   * it that the form does not show among [shown] is added when it has a value.
   */
  fun picked(field: Field, offer: Offer, shown: List<Field>): Pair<Map<String, String>, List<Field>> {
    val beside = offer.sets.mapKeys { (key, _) -> field.path.dropLast(1) + key }
    val held = shown.mapTo(HashSet()) { it.path }
    val kept = beside.filter { (path, text) -> path in held || text.isNotEmpty() }
    val new =
      kept.keys.filter { it !in held }.map { path ->
        val label = (field.label.substringBeforeLast('.', "") + "." + path.last()).trimStart('.')
        Field(path, label, if (field.type == ValueType.LIST) ValueType.LIST else ValueType.TEXT, optional = true, group = field.group ?: Group(path.joinToString("."), label))
      }
    return kept.mapKeys { it.key.joinToString(".") } + (field.id to offer.text) to new
  }

  /**
   * The port of a Service [field] of a new [type] says, by the texts [typed] by [Field.id]; null
   * for another field, and while no Service is named.
   */
  fun port(type: ResourceType, field: Field, typed: (String) -> String): PortOf? {
    val at = field.path.dropLast(1)
    val last = field.path.last()
    fun beside(path: List<String>, key: String) = typed((path + key).joinToString(".")).trim()
    val found =
      when {
        type.group == "networking.k8s.io" && at.takeLast(2) == listOf("service", "port") && (last == "name" || last == "number") -> PortOf(beside(at.dropLast(1), "name"), null, byName = last == "name")
        type.group == "gateway.networking.k8s.io" && last == "port" && at.dropLast(1).lastOrNull() == "backendRefs" && beside(at, "kind").let { it.isEmpty() || it == "Service" } ->
          PortOf(beside(at, "name"), beside(at, "namespace").ifEmpty { null }, byName = false)
        else -> null
      }
    return found?.takeIf { it.service.isNotEmpty() }
  }

  /** The [ports] of a Service, as names or as numbers, each with the other beside it. */
  fun ports(ports: List<NamedPort>, byName: Boolean): List<Offer> =
    if (byName) ports.mapNotNull { p -> p.name?.let { Offer(it, p.number.toString()) } } else ports.distinctBy { it.number }.map { Offer(it.number.toString(), it.name.orEmpty()) }

  /** The ports [service], a Service as JSON, listens on. */
  fun portsOf(service: JsonObject): List<NamedPort> =
    ((service["spec"] as? JsonObject)?.get("ports") as? JsonArray).orEmpty().mapNotNull { p ->
      val port = p as? JsonObject ?: return@mapNotNull null
      (port["port"] as? JsonPrimitive)?.intOrNull?.let { NamedPort(it, (port["name"] as? JsonPrimitive)?.contentOrNull) }
    }

  private val NAMESPACES = listOf(Named("Namespace"))
  private val CONFIG = Named("ConfigMap")
  private val SECRET = Named("Secret")

  /** Fields whose own name says the kind. */
  private val BY_KEY =
    mapOf(
      "claimName" to Named("PersistentVolumeClaim"),
      "secretName" to SECRET,
      "storageClassName" to Named("StorageClass", "storage.k8s.io"),
      "serviceAccountName" to Named("ServiceAccount"),
      "priorityClassName" to Named("PriorityClass", "scheduling.k8s.io"),
      "runtimeClassName" to Named("RuntimeClass", "node.k8s.io"),
      "ingressClassName" to Named("IngressClass", "networking.k8s.io"),
      "nodeName" to Named("Node"),
    )

  /** Fields called `name`, by the one that holds them. */
  private val BY_PARENT =
    mapOf(
      "configMap" to CONFIG,
      "configMapRef" to CONFIG,
      "configMapKeyRef" to CONFIG,
      "secretRef" to SECRET,
      "secretKeyRef" to SECRET,
      "imagePullSecrets" to SECRET,
      "service" to Named("Service"),
    )
}
