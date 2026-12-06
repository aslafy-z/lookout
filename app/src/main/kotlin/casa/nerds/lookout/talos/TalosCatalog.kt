package casa.nerds.lookout.talos

import com.charleskorn.kaml.Yaml
import com.charleskorn.kaml.YamlConfiguration
import com.charleskorn.kaml.YamlList
import com.charleskorn.kaml.YamlMap
import com.charleskorn.kaml.YamlNode
import com.charleskorn.kaml.YamlScalar
import kotlinx.serialization.Serializable

/** A column `talosctl get` prints for a type: a title and where its value sits in the spec. */
data class TalosColumn(val name: String, val jsonPath: String) {
  /** The keys of a plain dotted path such as `{.status.ready}`; null for any other JSONPath. */
  val path: List<String>? = PLAIN.matchEntire(jsonPath)?.let { it.groupValues[1].split('.').drop(1) }

  private companion object {
    val PLAIN = Regex("""\{((?:\.[A-Za-z0-9_-]+)+)\}""")
  }
}

/** One resource type of a Talos machine, as its resource definition describes it. */
data class TalosType(
  /** `MachineStatuses.runtime.talos.dev`. */
  val type: String,
  val displayType: String,
  val defaultNamespace: String,
  val aliases: List<String>,
  val allAliases: List<String>,
  val columns: List<TalosColumn>,
  val sensitive: Boolean,
) {
  /** `MachineStatuses`: the type without its group. */
  val name: String
    get() = type.substringBefore('.')

  /**
   * The print columns of [resource] on one line, `Stage: running · Ready: true`. A column that
   * counts bytes reads as a size, and the one that holds [titled], what the row is already
   * called by, is left out.
   */
  fun summary(resource: CosiResource, titled: String? = null): String {
    val spec = resource.specTree()
    return columns
      .mapNotNull { c ->
        val path = c.path ?: return@mapNotNull null
        val value = spec.valueAt(path)?.takeIf { it.isNotEmpty() && it != titled } ?: return@mapNotNull null
        "${c.name}: ${TalosValues.size(path.last(), value) ?: value}"
      }
      .joinToString(" · ")
  }
}

/** The plain value at [path] under this node, a list of plain values joined; null for anything deeper or absent. */
internal fun YamlNode?.valueAt(path: List<String>): String? {
  var node = this
  for (key in path) node = (node as? YamlMap)?.get<YamlNode>(key) ?: return null
  return when (node) {
    is YamlScalar -> node.content
    is YamlList -> node.items.mapNotNull { (it as? YamlScalar)?.content }.joinToString(", ")
    else -> null
  }
}

/**
 * The resource types of a cluster's machines, from its resource definitions (`talosctl get rd`).
 * Only the types [TalosGate] allows are kept: a sensitive type cannot be found, resolved or
 * completed, and [hidden] says how many were left out.
 */
class TalosCatalog(all: List<TalosType>) {
  /** Every type that may be read, by name. */
  val types: List<TalosType> = all.filter(TalosGate::allows).sortedWith(compareBy({ it.name.lowercase() }, { it.type }))

  /** How many types the cluster defines that Lookout leaves alone. */
  val hidden: Int = all.size - types.size

  private val byId: Map<String, TalosType> = types.associateBy { it.type }

  private val byWord: Map<String, List<TalosType>> =
    types.flatMap { t -> (t.allAliases.map { it.lowercase() } + t.type.lowercase()).distinct().map { it to t } }.groupBy({ it.first }, { it.second })

  /** The types worth a shortcut that this cluster defines, in the order they are worth reading. */
  val curated: List<TalosType> = CURATED.mapNotNull { byId[it] }

  /** The type with exactly this id. */
  fun find(type: String): TalosType? = byId[type]

  /**
   * The type a word names, as talosctl reads it: its id or any of its aliases, whatever the
   * case. A word that names several types names none.
   */
  fun resolve(word: String): TalosType? = byWord[word.lowercase()]?.singleOrNull()

  /** Types a typed word could become, for completion: the curated ones first, then by name. */
  fun matching(typed: String): List<TalosType> {
    val t = typed.trim().lowercase()
    val found = types.filter { type -> t.isEmpty() || t in type.type.lowercase() || type.allAliases.any { it.lowercase().startsWith(t) } }
    return found.filter { it in curated }.sortedBy { curated.indexOf(it) } + found.filter { it !in curated }
  }

  /** What to type to get [type] back from [resolve]: its shortest alias no other type shares. */
  fun token(type: TalosType): String =
    type.allAliases.map { it.lowercase() }.filter { resolve(it) == type }.minWithOrNull(compareBy({ it.length }, { it })) ?: type.type.lowercase()

  companion object {
    /** Where every machine keeps its resource definitions. */
    const val DEFINITIONS_NAMESPACE = "meta"
    const val DEFINITIONS_TYPE = "ResourceDefinitions.meta.cosi.dev"

    private val CURATED =
      listOf(
        "MachineStatuses.runtime.talos.dev",
        "Diagnostics.runtime.talos.dev",
        "StaticPodStatuses.kubernetes.talos.dev",
        "NodeStatuses.kubernetes.talos.dev",
        "Members.cluster.talos.dev",
        "EtcdMembers.etcd.talos.dev",
        "AddressStatuses.net.talos.dev",
        "LinkStatuses.net.talos.dev",
        "RouteStatuses.net.talos.dev",
        "ResolverStatuses.net.talos.dev",
        "TimeStatuses.v1alpha1.talos.dev",
        "VolumeStatuses.block.talos.dev",
        "MountStatuses.block.talos.dev",
        "KubeSpanPeerStatuses.kubespan.talos.dev",
        "ExtensionStatuses.runtime.talos.dev",
      )

    private val yaml = Yaml(configuration = YamlConfiguration(strictMode = false))

    /** The catalog of the resource definitions a machine listed; one that does not parse is skipped. */
    fun of(definitions: List<CosiResource>): TalosCatalog = TalosCatalog(definitions.mapNotNull { parse(it.yamlSpec) })

    /** One type from the spec of its resource definition, or null when it names no type. */
    fun parse(yamlSpec: String): TalosType? {
      val d = runCatching { yaml.decodeFromString(Definition.serializer(), yamlSpec) }.getOrNull() ?: return null
      if (d.type.isEmpty()) return null
      return TalosType(
        type = d.type,
        displayType = d.displayType,
        defaultNamespace = d.defaultNamespace,
        aliases = d.aliases.orEmpty(),
        allAliases = d.allAliases.orEmpty(),
        columns = d.printColumns.orEmpty().map { TalosColumn(it.name, it.jsonPath) },
        // Any marking counts: a value this version does not know is not read as "public".
        sensitive = d.sensitivity.isNotEmpty(),
      )
    }
  }
}

@Serializable
private data class Definition(
  val type: String = "",
  val displayType: String = "",
  val defaultNamespace: String = "",
  val aliases: List<String>? = null,
  val allAliases: List<String>? = null,
  val printColumns: List<DefinitionColumn>? = null,
  val sensitivity: String = "",
)

@Serializable private data class DefinitionColumn(val name: String = "", val jsonPath: String = "")
