package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.Known
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.ModuleDelete
import casa.nerds.lookout.kube.ModuleEvent
import casa.nerds.lookout.kube.ModuleTile
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.navigation.CephKey
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Instant
import kotlinx.serialization.json.JsonObject

/** The CephClusters that do not report HEALTH_OK, or whose health nobody checks any more. */
object RookCephModule : IntegrationModule<List<CephCluster>> {
  private const val CLUSTER = "CephCluster"
  private const val OK = "HEALTH_OK"
  private const val ERROR = "HEALTH_ERR"

  /** What the tile says of a health that was fine and that nobody checks any more. */
  private const val OLD = "OLD"

  override val kind = IntegrationKind.ROOK_CEPH

  override val known = Known.each(Ceph.GROUP, listOf("v1"), CLUSTER, "CephBlockPool", "CephFilesystem", "CephObjectStore")

  override val searched =
    listOf(
      ResourceType("CephCluster", Ceph.GROUP, "v1", "cephclusters", namespaced = true),
      ResourceType("CephBlockPool", Ceph.GROUP, "v1", "cephblockpools", namespaced = true),
      ResourceType("CephFilesystem", Ceph.GROUP, "v1", "cephfilesystems", namespaced = true),
      ResourceType("CephObjectStore", Ceph.GROUP, "v1", "cephobjectstores", namespaced = true),
    )

  override val lists = setOf(Listed(Ceph.GROUP, "cephclusters"))

  override val watched = mapOf(Ceph.GROUP to setOf(CLUSTER))

  /** Its screen shows the same read. */
  override val pace = ReadPace.PODS

  override val reasonClass = "storage"

  override suspend fun read(kube: KubeClient, versionOf: VersionOf): List<CephCluster> {
    val version = versionOf(Ceph.GROUP, CLUSTER) ?: return emptyList()
    return kube.access.list(Listed(Ceph.GROUP, "cephclusters")) { Integrations.cephClusters(kube, version, it) }
  }

  /** Each with the check that threatens the most, what its operator fails on, and which cluster it is when there are several. */
  override fun problems(read: List<CephCluster>, now: Instant): List<AttentionItem.OfModule> =
    read.mapNotNull { c ->
      val unchecked = Ceph.uncheckedSince(c, now)
      // An operator that no longer runs wrote its error long ago.
      val failure = if (unchecked == null) Ceph.failure(c.status) else null
      val health = c.status.ceph.health ?: if (failure != null) OK else return@mapNotNull null
      if (health == OK && unchecked == null && failure == null) return@mapNotNull null
      val check = Ceph.checks(c.status.ceph.details).firstOrNull()?.second?.message
      val which = "${c.metadata.namespace}/${c.metadata.name}".takeIf { read.size > 1 }
      val failsAlone = failure?.takeIf { health == OK }
      val said = listOfNotNull(which, failsAlone ?: check).joinToString(": ").ifEmpty { null }
      AttentionItem.OfModule(
        kind,
        CLUSTER,
        Ceph.GROUP,
        c.metadata.namespace,
        c.metadata.name,
        message =
          listOfNotNull(unchecked?.let { txt(R.string.now_ceph_operator) }, said?.let(::raw), if (failsAlone == null) failure?.let { txt(R.string.ceph_not_configured, it) } else null)
            .ifEmpty { listOf(raw("")) }
            .joined("\n"),
        failing = health == ERROR,
        trouble =
          when {
            unchecked != null -> "$health unchecked"
            failsAlone != null -> "$health not configured"
            else -> health
          },
        event = unchecked?.let { ModuleEvent(txt(R.string.now_ceph_last_checked), it) },
        title =
          when {
            failsAlone != null -> txt(R.string.now_ceph_not_configured_title)
            unchecked != null && health == OK -> txt(R.string.now_ceph_unchecked_title)
            else -> txt(R.string.now_ceph_title, health)
          },
      )
    }

  /** A pool links to the CephCluster of its namespace, where Rook keeps one: by name once the list is read, else the Ceph screen. */
  override fun marked(obj: MarkedObject, group: String, on: (IntegrationKind) -> Boolean, read: List<CephCluster>?): List<ModuleLink> {
    val namespace = obj.namespace ?: return emptyList()
    if (group != Ceph.GROUP || CephPoolKind.of(obj.kind) == null) return emptyList()
    val cluster = read?.firstOrNull { it.metadata.namespace == namespace }
    return listOf(ModuleLink(txt(R.string.ceph_pool_cluster), namespace, cluster?.let { ObjectKey(CLUSTER, namespace, it.metadata.name, Ceph.GROUP) } ?: CephKey))
  }

  /** The health of the cluster that needs a look first, the one the Ceph screen opens on, and how full it is. */
  override fun tile(read: List<CephCluster>?): ModuleTile = tile(read, Instant.now())

  internal fun tile(read: List<CephCluster>?, now: Instant): ModuleTile {
    val first = read?.let { Ceph.byTrouble(it, now) }?.firstOrNull()
    val health = first?.status?.ceph?.health ?: return ModuleTile(null, txt(R.string.now_tile_ceph))
    val capacity = first.status.ceph.capacity
    val old = health == OK && Ceph.uncheckedSince(first, now) != null
    val label = if (capacity.bytesTotal > 0) txt(R.string.now_tile_ceph_fill, (capacity.bytesUsed * 100 / capacity.bytesTotal).toInt()) else txt(R.string.now_tile_ceph)
    return ModuleTile(raw(if (old) OLD else health.removePrefix("HEALTH_")), label)
  }

  override val screen = CephKey

  override fun target(item: AttentionItem.OfModule) = CephKey

  override fun page(group: String, kind: String, obj: JsonObject, now: Instant): KindPage? = if (group == Ceph.GROUP) CephPoolKind.of(kind)?.let { CephPools.page(it, obj) } else null

  /** Rook also makes the buckets that are claimed from its object stores. */
  override fun deletes(kind: String, group: String?): ModuleDelete? = CephDeletes.unread(kind, group) ?: BucketDeletes.unread(kind, group)

  override suspend fun deleted(kube: KubeClient, kind: String, group: String?, uid: String, path: String): ModuleDelete? =
    if (CephDeletes.unread(kind, group) != null) CephDeletes.read(kube, kind, path) else BucketDeletes.read(kube, path)

  override val reaching: List<Reaching> =
    (CephPoolKind.entries.map { it.kind to it.plural } + ("CephCluster" to "cephclusters")).map { (kind, plural) -> Reaching.each(Ceph.GROUP, kind, plural) { obj, _ -> CephDeletes.of(kind, obj).warning != null } } +
      Reaching(BucketDeletes.GROUP, BucketDeletes.CLAIM, "objectbucketclaims") { kube, claims, _ -> BucketDeletes.losing(kube, claims) }

  /** Each cluster has its own checks. */
  override fun groupTitle(trouble: String): Int? = null
}
