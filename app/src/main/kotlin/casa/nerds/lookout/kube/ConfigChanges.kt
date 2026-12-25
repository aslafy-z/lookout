package casa.nerds.lookout.kube

import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject

/**
 * The ConfigMaps and Secrets of an app that changed since its containers read them, for those a container reads only as
 * it starts ([Readers.atStart]): it runs on the values of before until it starts again. Kept with its page, as each is
 * asked for once in [KEPT] at most.
 */
class ConfigChanges(private val patience: Long = PATIENCE, private val now: () -> Instant = Instant::now) {
  private class Held(val readAt: Instant, val changed: Instant?)

  private val held = ConcurrentHashMap<Ref, Held>()

  /**
   * Those that [spec], a pod spec of [namespace], names and that changed after a container of [pods] that runs read them.
   * The page waits [patience] milliseconds for them: one the cluster has not told by then counts as it was last known, and
   * is asked for again after [KEPT] only, or each read of the page would wait as long.
   */
  suspend fun since(client: KubeClient, spec: JsonObject?, namespace: String, pods: List<KubePod>): Set<Ref> {
    if (spec == null) return emptySet()
    val started =
      pods
        .flatMap { it.status.initContainerStatuses + it.status.containerStatuses }
        .mapNotNull { c -> Readers.instant(c.state.running?.startedAt)?.let { c.name to it } }
        .groupBy({ it.first }, { it.second })
        .mapValues { (_, times) -> times.min() }
    val read =
      TemplateRefs.of(spec, namespace)
        .filter { it.kind == "ConfigMap" || it.kind == "Secret" }
        .mapNotNull { ref -> Readers.atStart(spec, ref).mapNotNull(started::get).minOrNull()?.let { ref to it } }
        .take(MOST)
    withTimeoutOrNull(patience) { read.map { (ref, _) -> launch { ask(client, ref) } }.joinAll() }
    for ((ref, _) in read) {
      val known = held[ref]
      if (!fresh(known)) held[ref] = Held(now(), known?.changed)
    }
    return read.filter { (ref, first) -> held[ref]?.changed?.isAfter(first) == true }.map { it.first }.toSet()
  }

  private fun fresh(kept: Held?): Boolean = kept != null && Duration.between(kept.readAt, now()) < KEPT

  /** Holds when [ref] last changed, by its metadata alone; what was known of it when that cannot be read. */
  private suspend fun ask(client: KubeClient, ref: Ref) {
    if (fresh(held[ref])) return
    val changed =
      try {
        Readers.changed(client.metadataOf(KubeClient.collection("/api/v1", ref.kind.lowercase() + "s", ref.namespace) + "/" + ApiPath.segment(ref.name)), ref.kind)
      } catch (_: IOException) {
        held[ref]?.changed
      }
    held[ref] = Held(now(), changed)
  }

  private companion object {
    val KEPT: Duration = Duration.ofMinutes(1)

    /** In milliseconds. */
    const val PATIENCE = 1_500L

    /** An app that reads more has its first ones looked at. */
    const val MOST = 8
  }
}
