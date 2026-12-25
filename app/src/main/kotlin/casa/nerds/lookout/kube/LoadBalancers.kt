package casa.nerds.lookout.kube

import java.io.IOException
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject

/** The Services of type LoadBalancer that nothing gives an address: they look well, and nothing outside the cluster reaches them. */
object LoadBalancers {
  const val TYPE = "LoadBalancer"

  /** What a cloud takes at most to make a load balancer. */
  private val GRACE: Duration = Duration.ofMinutes(10)

  /** Whether [service] asks for an address from outside and has none, nor one written in it (`externalIPs`). */
  fun lacks(service: JsonObject): Boolean =
    service.text("spec", "type") == TYPE && service.list("spec", "externalIPs").isEmpty() && service.list("status", "loadBalancer", "ingress").none { it.text("ip") != null || it.text("hostname") != null }

  /** Whether [service] still [lacks] its address at [now], when it has had the time to get one since it asks for it; not one on its way out. */
  fun isStuck(service: JsonObject, now: Instant): Boolean {
    if (!lacks(service) || service.text("metadata", "deletionTimestamp") != null) return false
    val times = listOfNotNull(service.text("metadata", "creationTimestamp"), ManagedFields.since(service.at("metadata", "managedFields"), "spec", "type"))
    val asked = times.mapNotNull { runCatching { Instant.parse(it) }.getOrNull() }.maxOrNull() ?: return false
    return Duration.between(asked, now) >= GRACE
  }

  /** What the controller that gives the addresses says of [service] in its conditions, "Reason: message"; null when it says nothing there. */
  fun said(service: JsonObject): String? = service.list("status", "conditions").lastOrNull { it.text("status") == "False" }?.let(Autoscalers::words)

  /** Why [service] has no address, by its conditions, else by the last warning about it in [events], read only then; null when neither tells. */
  suspend fun why(service: JsonObject, events: suspend () -> List<KubeEvent>): String? =
    said(service) ?: EventFold.lastServiceWarnings(events())[service.text("metadata", "namespace").orEmpty() to service.text("metadata", "name").orEmpty()]

  private suspend fun events(kube: KubeClient, service: JsonObject): List<KubeEvent> =
    try {
      kube.eventsAbout(service.text("metadata", "namespace"), "Service", service.text("metadata", "name").orEmpty()).items
    } catch (_: IOException) {
      emptyList()
    }

  /** The Services of this type in the cluster of [kube], where the credentials may list them. */
  suspend fun all(kube: KubeClient): List<JsonObject> =
    kube.access.list(Listed.SERVICES) { namespace -> kube.raw(KubeClient.collection("/api/v1", "services", namespace) + "?fieldSelector=spec.type%3D$TYPE&resourceVersion=0").list("items").mapNotNull { it as? JsonObject } }

  /** The Services without an address in the cluster of [kube], by name, the first [MOST] with why; none where the credentials may not list them, or where the server does not sort them by type. */
  suspend fun read(kube: KubeClient, now: Instant = Instant.now()): List<AttentionItem.NoAddress> =
    try {
      val stuck =
        all(kube)
          .filter { isStuck(it, now) }
          .sortedBy { it.text("metadata", "namespace") + "/" + it.text("metadata", "name") }
      val told = coroutineScope { stuck.take(MOST).map { async { why(it) { events(kube, it) } } }.awaitAll() }
      stuck.mapIndexed { i, service -> AttentionItem.NoAddress(service.text("metadata", "namespace").orEmpty(), service.text("metadata", "name").orEmpty(), told.getOrNull(i)) }
    } catch (_: ListRefusedException) {
      emptyList()
    } catch (e: KubeApiException) {
      if (e.code == 400) emptyList() else throw e
    }

  private const val MOST = 5
}
