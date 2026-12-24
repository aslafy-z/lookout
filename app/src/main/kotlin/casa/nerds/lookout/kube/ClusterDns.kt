package casa.nerds.lookout.kube

import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** The DNS the pods of a cluster ask: the Service `kube-dns` of `kube-system`, whatever runs behind it. */
object ClusterDns {
  const val NAMESPACE = "kube-system"
  const val SERVICE = "kube-dns"

  /** A DNS with nothing behind it for less than this may be restarting. */
  val DOWN_GRACE: Duration = Duration.ofMinutes(2)

  /** When the last change of what is behind a Service reached its slice: the time a pod stopped being ready, for one. Not there when it is not known. */
  private const val CHANGED = "endpoints.kubernetes.io/last-change-trigger-time"

  /**
   * The item of a DNS that has had nothing to answer behind it for [DOWN_GRACE] or more at [now],
   * from the [slices] of its Service; null when it has. Without a slice there is no such Service:
   * the DNS of that cluster goes by another name, and nothing is told of it.
   */
  fun down(slices: List<JsonObject>, now: Instant): AttentionItem.NoDns? {
    if (slices.isEmpty() || slices.any { slice -> slice.list("endpoints").any(::answers) }) return null
    val since = slices.mapNotNull { slice -> slice.text("metadata", "annotations", CHANGED)?.let { runCatching { Instant.parse(it) }.getOrNull() } }.maxOrNull()
    return if (since != null && Duration.between(since, now) < DOWN_GRACE) null else AttentionItem.NoDns(since?.toString())
  }

  /** Whether names are still asked of an endpoint: it is ready, or stops and serves until then. */
  private fun answers(endpoint: JsonElement): Boolean = ObjectFacts.ready(endpoint) || endpoint.text("conditions", "serving") == "true"

  /** What [down] tells of the cluster of [kube]; nothing where the credentials may not read the slices, or the cluster has none. */
  suspend fun read(kube: KubeClient, now: Instant = Instant.now()): List<AttentionItem.NoDns> =
    try {
      listOfNotNull(down(kube.raw(EndpointSlices.listPath("v1", NAMESPACE, SERVICE)).list("items").mapNotNull { it as? JsonObject }, now))
    } catch (e: KubeApiException) {
      if (e.code == 403 || e.code == 404) emptyList() else throw e
    }
}
