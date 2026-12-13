package casa.nerds.lookout.store

import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.data.Saved
import casa.nerds.lookout.kube.KindSchema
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
