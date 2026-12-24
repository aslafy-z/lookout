package casa.nerds.lookout.kube

import java.time.Instant
import kotlinx.serialization.json.JsonObject

/** The namespaces whose deletion does not end. */
object StuckNamespaces {
  @Suppress("UNUSED_PARAMETER")
  fun of(namespaces: List<JsonObject>, now: Instant): List<AttentionItem.StuckNamespace> = emptyList()

  @Suppress("UNUSED_PARAMETER", "RedundantSuspendModifier")
  suspend fun read(kube: KubeClient, now: Instant = Instant.now()): List<AttentionItem.StuckNamespace> = emptyList()
}
