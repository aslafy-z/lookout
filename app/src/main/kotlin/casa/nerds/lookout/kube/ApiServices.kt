package casa.nerds.lookout.kube

import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonObject

/** The APIs a Service of the cluster answers beside the API server (metrics, for one), each registered by an APIService. */
object ApiServices {
  const val GROUP = "apiregistration.k8s.io"
  const val KIND = "APIService"

  /** An API that answers nothing for less than this may be restarting. */
  val DOWN_GRACE: Duration = Duration.ofMinutes(5)

  /**
   * Of the APIServices [services], those the API server gets no answer from since [DOWN_GRACE] or
   * more at [now], one item per Service behind them: the APIs of one adapter fail together.
   */
  fun down(services: List<JsonObject>, now: Instant): List<AttentionItem.ApiDown> =
    services
      .mapNotNull { api ->
        // An API of the server itself names no Service.
        val behind = api.text("spec", "service", "name") ?: return@mapNotNull null
        val name = api.text("metadata", "name") ?: return@mapNotNull null
        val available = api.list("status", "conditions").firstOrNull { it.text("type") == "Available" }?.takeIf { it.text("status") == "False" } ?: return@mapNotNull null
        val since = available.text("lastTransitionTime")?.let { runCatching { Instant.parse(it) }.getOrNull() }
        if (since != null && Duration.between(since, now) < DOWN_GRACE) null
        else AttentionItem.ApiDown(name, emptyList(), "${api.text("spec", "service", "namespace")}/$behind", available.text("message") ?: available.text("reason"))
      }
      .sortedBy { it.name }
      .groupBy { it.service }
      .values
      .map { same -> same.first().copy(others = same.drop(1).map { it.name }) }

  /** The APIs [down] in the cluster of [kube]; none where the credentials may not list the APIServices. */
  suspend fun read(kube: KubeClient, now: Instant = Instant.now()): List<AttentionItem.ApiDown> =
    try {
      down(kube.raw("/apis/$GROUP/v1/apiservices").list("items").mapNotNull { it as? JsonObject }, now)
    } catch (e: KubeApiException) {
      if (e.code == 403 || e.code == 404) emptyList() else throw e
    }
}
