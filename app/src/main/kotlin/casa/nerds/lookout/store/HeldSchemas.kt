package casa.nerds.lookout.store

import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.data.Saved
import casa.nerds.lookout.kube.KindSchema
import casa.nerds.lookout.kube.KindSchemas
import casa.nerds.lookout.kube.SchemaVersion
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable

/** A kind's schema as read at [readAt]. */
@Serializable data class HeldSchema(val schema: KindSchema, val readAt: Long)

/**
 * The schemas of kinds a cluster was asked to explain, by `group/version/kind`, so the page that
 * explains one opens on it offline. The [KEPT] read last are kept: a built-in kind's schema
 * with the shared ones it reaches weighs up to a few hundred kB.
 */
@Serializable
data class SchemaShelf(val schemas: Map<String, HeldSchema> = emptyMap()) {

  /** This shelf with [schema] put under [key], the oldest dropped past [KEPT]. */
  fun put(key: String, schema: HeldSchema): SchemaShelf =
    SchemaShelf((schemas - key + (key to schema)).entries.sortedByDescending { it.value.readAt }.take(KEPT).associate { it.key to it.value })

  /**
   * This shelf with the schema of each version of [kind] of [group] its CustomResourceDefinition
   * serves ([versions], read at [readAt]), the one its Schema tab shows first ahead of the others,
   * the oldest dropped past [KEPT]. A version kept from a later read stays. When every version is
   * kept already as it reads, the shelf is this one: nothing to write.
   */
  fun putVersions(group: String, kind: String, versions: List<SchemaVersion>, readAt: Long): SchemaShelf {
    val first = KindSchemas.shownFirst(versions)
    val added =
      versions
        .sortedByDescending { it === first }
        .filter { it.served }
        .mapNotNull { v -> v.schema?.let { key(group, v.name, kind) to HeldSchema(it, readAt) } }
        .filter { (key, _) -> (schemas[key]?.readAt ?: Long.MIN_VALUE) <= readAt }
    if (added.all { (key, held) -> schemas[key]?.schema == held.schema }) return this
    // Sorted without reordering ties: the versions read at once keep the order above.
    return SchemaShelf((schemas - added.map { it.first }.toSet() + added).entries.sortedByDescending { it.value.readAt }.take(KEPT).associate { it.key to it.value })
  }

  /** The group and version of each schema kept of [kind], of [group] when it is given, read last first. */
  fun versions(group: String?, kind: String): List<Pair<String, String>> =
    schemas.entries
      .sortedByDescending { it.value.readAt }
      .mapNotNull { (key, _) -> key.split('/').takeIf { it.size == 3 && it[2] == kind && (group == null || it[0] == group) }?.let { it[0] to it[1] } }

  companion object {
    const val KEPT = 24

    fun key(group: String, version: String, kind: String) = "$group/$version/$kind"
  }
}

/** Every write of a shelf reads it and writes it whole: one at a time. */
private val shelving = Mutex()

/** The schema kept under [key] for [cluster], as a read keeps it ([Saved]); a read that found no schema keeps nothing. */
fun Snapshots<SchemaShelf>.savedSchema(cluster: String, key: String): Saved<KindSchema?> {
  val shelf = this
  return object : Saved<KindSchema?> {
    override suspend fun read(): Loaded<KindSchema?>? = shelf.read(cluster)?.schemas?.get(key)?.let { Loaded(it.schema, it.readAt) }

    override fun epoch(): Int = shelf.epoch(cluster)

    override suspend fun write(value: KindSchema?, readAt: Long, epoch: Int) {
      value ?: return
      shelving.withLock { shelf.write(cluster, (shelf.read(cluster) ?: SchemaShelf()).put(key, HeldSchema(value, readAt)), epoch) }
    }
  }
}

/**
 * Puts the schemas of the served [versions] of [kind] of [group], read at [readAt] from its
 * CustomResourceDefinition, on the shelf of [cluster] ([SchemaShelf.putVersions]). [epoch] is the
 * shelf's when the definition was read: once the shelf was forgotten since (a cleared cache, an
 * Act as change), nothing is written.
 */
suspend fun Snapshots<SchemaShelf>.holdVersions(cluster: String, group: String, kind: String, versions: List<SchemaVersion>, readAt: Long, epoch: Int) =
  holdVersions({ read(cluster) }, { shelf, at -> write(cluster, shelf, at) }, group, kind, versions, readAt, epoch)

/** [holdVersions] on a shelf [read] and [write] with an epoch. */
internal suspend fun holdVersions(read: suspend () -> SchemaShelf?, write: suspend (SchemaShelf, Int) -> Unit, group: String, kind: String, versions: List<SchemaVersion>, readAt: Long, epoch: Int) =
  shelving.withLock {
    val shelf = read() ?: SchemaShelf()
    val next = shelf.putVersions(group, kind, versions, readAt)
    if (next !== shelf) write(next, epoch)
  }
