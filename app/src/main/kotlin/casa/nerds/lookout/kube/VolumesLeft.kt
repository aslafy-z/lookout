package casa.nerds.lookout.kube

import java.io.IOException
import java.net.URLEncoder
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject

/** The volumes whose storage was to go with their claim (reclaim policy Delete) and is still there: it is still paid for, or still takes room. */
object VolumesLeft {

  /**
   * Since when the claim of [volume] is gone, when its storage should have followed
   * [Attention.DELETION_GRACE] or more before [now], counted from its policy when that was
   * written later; null for any other volume, and before Kubernetes 1.28, which does not date it.
   */
  fun since(volume: JsonObject, now: Instant): Instant? {
    if (!isLeft(volume.text("status", "phase"), volume.text("spec", "persistentVolumeReclaimPolicy"))) return null
    val at = time(volume.text("status", "lastPhaseTransitionTime")) ?: return null
    val policy = time(ManagedFields.since(volume.at("metadata", "managedFields"), "spec", "persistentVolumeReclaimPolicy")) ?: at
    return at.takeIf { Duration.between(maxOf(at, policy), now) >= Attention.DELETION_GRACE }
  }

  private fun time(text: String?): Instant? = text?.let { runCatching { Instant.parse(it) }.getOrNull() }

  private fun isLeft(phase: String?, policy: String?): Boolean = policy == "Delete" && (phase == "Released" || phase == "Failed")

  /** The names of the volumes of [list], a Table or the objects whole, that lost their claim and are to be deleted: few, for a moment each, unless their storage stays. */
  fun suspected(list: JsonObject): List<String> {
    if (list.at("columnDefinitions") == null)
      return list.list("items").filter { isLeft(it.text("status", "phase"), it.text("spec", "persistentVolumeReclaimPolicy")) }.mapNotNull { it.text("metadata", "name") }
    val columns = list.list("columnDefinitions").map { it.text("name") }
    return list.list("rows").mapNotNull { row ->
      fun cell(name: String): String? = row.list("cells").getOrNull(columns.indexOf(name)).text()
      cell("Name").takeIf { isLeft(cell("Status"), cell("Reclaim Policy")) }
    }
  }

  /** Those of [volumes] left behind at [now], the first first, each with what its driver says ([warnings], by the name of the volume). */
  fun of(volumes: List<JsonObject>, warnings: Map<String, String>, now: Instant): List<AttentionItem.VolumeLeft> =
    volumes
      .mapNotNull { volume -> since(volume, now)?.let { it to volume } }
      .sortedBy { (since, _) -> since }
      .map { (since, volume) ->
        val name = volume.text("metadata", "name").orEmpty()
        val said = volume.text("status", "message")?.ifEmpty { null } ?: warnings[name]
        AttentionItem.VolumeLeft(name, volume.text("spec", "claimRef", "namespace").orEmpty(), volume.text("spec", "claimRef", "name") ?: name, since.toString(), said)
      }

  /** The volumes left behind in the cluster of [kube], of the first [MOST]; none where the credentials may not list them. */
  suspend fun read(kube: KubeClient, now: Instant = Instant.now()): List<AttentionItem.VolumeLeft> =
    try {
      val names = suspected(kube.raw("/api/v1/persistentvolumes?includeObject=None&resourceVersion=0", PodTable.ACCEPT)).take(MOST)
      val volumes = names.chunked(AT_ONCE).flatMap { some -> coroutineScope { some.map { name -> async { volume(kube, name) } }.awaitAll().filterNotNull() } }
      of(volumes, if (volumes.any { since(it, now) != null }) warnings(kube) else emptyMap(), now)
    } catch (e: KubeApiException) {
      if (e.code == 403) emptyList() else throw e
    }

  /** Null for one deleted meanwhile, as most are. */
  private suspend fun volume(kube: KubeClient, name: String): JsonObject? =
    try {
      kube.raw(ResourceTypes.forKind("PersistentVolume")!!.path(null, name))
    } catch (e: KubeApiException) {
      if (e.code == 404) null else throw e
    }

  /** The last warning about each volume, by its name: the events of an object without a namespace are in `default`. Empty when they cannot be read. */
  suspend fun warnings(kube: KubeClient): Map<String, String> =
    try {
      val about = URLEncoder.encode("involvedObject.kind=PersistentVolume,type=Warning", "UTF-8")
      val events = KubeClient.json.decodeFromJsonElement(EventList.serializer(), kube.raw("/api/v1/namespaces/default/events?fieldSelector=$about"))
      EventFold.lastVolumeWarnings(events.items)
    } catch (_: IOException) {
      emptyMap()
    }

  private const val MOST = 40
  private const val AT_ONCE = 4
}
