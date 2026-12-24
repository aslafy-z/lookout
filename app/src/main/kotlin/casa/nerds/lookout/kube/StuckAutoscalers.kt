package casa.nerds.lookout.kube

import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonObject

/** The HorizontalPodAutoscalers that no longer set the replicas of their workload. */
object StuckAutoscalers {
  private val AUTOSCALERS = Listed("autoscaling", "horizontalpodautoscalers")

  /** Of [hpas], those stopped [Attention.AUTOSCALER_GRACE] or more before [now], the oldest first. */
  fun of(hpas: List<JsonObject>, now: Instant): List<AttentionItem.StuckAutoscaler> =
    hpas
      .mapNotNull { hpa ->
        val stop = Autoscalers.stop(hpa) ?: return@mapNotNull null
        val since = stop.condition.text("lastTransitionTime") ?: return@mapNotNull null
        val at = runCatching { Instant.parse(since) }.getOrNull() ?: return@mapNotNull null
        if (Duration.between(at, now) < Attention.AUTOSCALER_GRACE) null
        else at to AttentionItem.StuckAutoscaler(hpa.text("metadata", "namespace").orEmpty(), hpa.text("metadata", "name").orEmpty(), stop.unread, since, Autoscalers.words(stop.condition))
      }
      .sortedBy { (at, _) -> at }
      .map { (_, item) -> item }

  /** The autoscalers stopped in the cluster of [kube]; none where the credentials may not list them, or before Kubernetes 1.23, which has not this version of them. */
  suspend fun read(kube: KubeClient, now: Instant = Instant.now()): List<AttentionItem.StuckAutoscaler> =
    try {
      of(kube.access.list(AUTOSCALERS) { namespace -> kube.raw(KubeClient.collection("/apis/autoscaling/v2", AUTOSCALERS.resource, namespace) + "?resourceVersion=0").list("items").mapNotNull { it as? JsonObject } }, now)
    } catch (_: ListRefusedException) {
      emptyList()
    } catch (e: KubeApiException) {
      if (e.code == 404) emptyList() else throw e
    }
}
