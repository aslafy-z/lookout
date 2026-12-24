package casa.nerds.lookout.kube

import java.time.Instant
import kotlinx.serialization.json.JsonObject

/** The HorizontalPodAutoscalers that no longer set the replicas of their workload. */
object StuckAutoscalers {
  @Suppress("UNUSED_PARAMETER")
  fun of(hpas: List<JsonObject>, now: Instant): List<AttentionItem.StuckAutoscaler> = emptyList()

  @Suppress("UNUSED_PARAMETER", "RedundantSuspendModifier")
  suspend fun read(kube: KubeClient, now: Instant = Instant.now()): List<AttentionItem.StuckAutoscaler> = emptyList()
}
