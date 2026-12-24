package casa.nerds.lookout.kube

import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject

/**
 * The ConfigMaps and Secrets of an app that changed since its containers read them, for those a container reads only as
 * it starts ([Readers.atStart]): it runs on the values of before until it starts again. Kept with its page, as each is
 * asked for once in [KEPT] at most.
 */
class ConfigChanges(private val now: () -> Instant = Instant::now) {
  private class Held(val readAt: Instant, val changed: Instant?)

  private val held = ConcurrentHashMap<Ref, Held>()

  /**
   * Those that [spec], a pod spec of [namespace], names and that changed after a container of [pods] that runs read them;
   * none when the cluster does not say within [PATIENCE], as the page waits for them.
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
    val late = withTimeoutOrNull(PATIENCE) { read.map { (ref, first) -> async { ref.takeIf { changed(client, ref)?.isAfter(first) == true } } }.awaitAll() }
    return late.orEmpty().filterNotNull().toSet()
  }

  /** When [ref] last changed, by its metadata alone; null when that cannot be read. */
  private suspend fun changed(client: KubeClient, ref: Ref): Instant? {
    held[ref]?.takeIf { Duration.between(it.readAt, now()) < KEPT }?.let { return it.changed }
    val changed =
      try {
        Readers.changed(client.metadataOf(KubeClient.collection("/api/v1", ref.kind.lowercase() + "s", ref.namespace) + "/" + ApiPath.segment(ref.name)), ref.kind)
      } catch (_: IOException) {
        null
      }
    held[ref] = Held(now(), changed)
    return changed
  }

  private companion object {
    val KEPT: Duration = Duration.ofMinutes(1)

    /** In milliseconds. */
    const val PATIENCE = 1_500L

    /** An app that reads more has its first ones looked at. */
    const val MOST = 8
  }
}
