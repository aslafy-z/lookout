package casa.nerds.lookout.kube

import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonObject

/** The namespaces whose deletion does not end. */
object StuckNamespaces {
  /** Of [namespaces], those asked to go [Attention.DELETION_GRACE] or more before [now], the longest first. */
  fun of(namespaces: List<JsonObject>, now: Instant): List<AttentionItem.StuckNamespace> =
    namespaces
      .mapNotNull { ns ->
        val since = ns.text("metadata", "deletionTimestamp") ?: return@mapNotNull null
        val asked = runCatching { Instant.parse(since) }.getOrNull() ?: return@mapNotNull null
        if (Duration.between(asked, now) < Attention.DELETION_GRACE) null
        else asked to AttentionItem.StuckNamespace(ns.text("metadata", "name").orEmpty(), since, Namespaces.holding(ns))
      }
      .sortedBy { (asked, _) -> asked }
      .map { (_, item) -> item }

  /** The namespaces stuck in the cluster of [kube]; none where the credentials may not list them. */
  suspend fun read(kube: KubeClient, now: Instant = Instant.now()): List<AttentionItem.StuckNamespace> =
    try {
      of(kube.raw("/api/v1/namespaces?fieldSelector=status.phase%3DTerminating").list("items").mapNotNull { it as? JsonObject }, now)
    } catch (e: KubeApiException) {
      if (e.code == 403) emptyList() else throw e
    }
}
