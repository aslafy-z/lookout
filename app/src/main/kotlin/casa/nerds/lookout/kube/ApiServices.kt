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

  @Suppress("UNUSED_PARAMETER")
  fun down(services: List<JsonObject>, now: Instant): List<AttentionItem.ApiDown> = emptyList()

  @Suppress("UNUSED_PARAMETER", "RedundantSuspendModifier")
  suspend fun read(kube: KubeClient, now: Instant = Instant.now()): List<AttentionItem.ApiDown> = emptyList()
}
