package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.io.IOException
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonElement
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
        val behind = service(api) ?: return@mapNotNull null
        val name = api.text("metadata", "name") ?: return@mapNotNull null
        val available = available(api)?.takeIf { it.text("status") == "False" } ?: return@mapNotNull null
        if (restarting(available, now)) null
        else AttentionItem.ApiDown(name, emptyList(), "${behind.namespace}/${behind.name}", available.text("message") ?: available.text("reason"))
      }
      .sortedBy { it.name }
      .groupBy { it.service }
      .values
      .map { same -> same.first().copy(others = same.drop(1).map { it.name }) }

  /** The APIs [down] in the cluster of [kube]; none where the credentials may not list the APIServices. */
  suspend fun read(kube: KubeClient, now: Instant = Instant.now()): List<AttentionItem.ApiDown> =
    try {
      down(registered(kube), now)
    } catch (e: KubeApiException) {
      if (e.code == 403 || e.code == 404) emptyList() else throw e
    }

  /** The page of the APIService [obj]: whether its Service answers, and the other APIs of that Service among [all]; null when they could not be read. */
  fun page(obj: JsonObject, all: List<JsonObject>?, now: Instant): KindPage {
    val behind = service(obj)
    val available = available(obj)
    val out = available?.takeIf { it.text("status") == "False" }
    val said = out?.let { it.text("message") ?: it.text("reason") }
    val same = all?.filter { behind != null && service(it) == behind && it.text("metadata", "name") != obj.text("metadata", "name") }
    return KindPage(
      rows = if (behind == null) listOf(row(R.string.label_answered_by, txt(R.string.api_of_server))) else emptyList(),
      headline = if (out != null) txt(R.string.state_no_answer) else txt(R.string.state_answers).takeIf { available?.text("status") == "True" },
      problem = said?.let(::raw),
      found = if (out != null && behind != null) txt(R.string.api_down_holds) else null,
      health = if (out == null) null else if (restarting(out, now)) PageHealth.WARN else PageHealth.FAIL,
      links = listOfNotNull(behind?.let { txt(R.string.link_svc) to it }),
      lists =
        when {
          behind == null || same?.isEmpty() == true -> emptyList()
          same == null -> listOf(EntryList("same", txt(R.string.list_api_same_service), emptyList(), unread = listOf(KIND)))
          else -> listOf(EntryList("same", txt(R.string.list_api_same_service), same.mapNotNull(::entry).sortedBy { it.title }))
        },
      details = listOfNotNull(obj.text("spec", "service", "port")?.let { row(R.string.label_port, it) }),
    )
  }

  /** The [page] of [obj], with the APIServices of the cluster of [client] when a Service answers it. */
  suspend fun page(client: KubeClient, obj: JsonObject, now: Instant): KindPage {
    val all =
      try {
        if (service(obj) == null) emptyList() else registered(client)
      } catch (_: IOException) {
        null
      }
    return page(obj, all, now)
  }

  private suspend fun registered(client: KubeClient): List<JsonObject> = client.raw("/apis/$GROUP/v1/apiservices").list("items").mapNotNull { it as? JsonObject }

  private fun entry(api: JsonObject): Entry? {
    val name = api.text("metadata", "name") ?: return null
    val answers = available(api)?.text("status")?.let { it == "True" }
    return Entry(name, if (answers == false) txt(R.string.state_no_answer) else null, ok = answers, target = Ref(KIND, null, name, GROUP))
  }

  /** The Service that answers [api]; null for an API of the server itself, which names none. */
  private fun service(api: JsonObject): Ref? = api.text("spec", "service", "name")?.let { Ref("Service", api.text("spec", "service", "namespace"), it) }

  private fun available(api: JsonObject): JsonElement? = api.list("status", "conditions").firstOrNull { it.text("type") == "Available" }

  /** Whether an API whose condition is [available] has been silent for less than [DOWN_GRACE]. */
  private fun restarting(available: JsonElement, now: Instant): Boolean {
    val since = available.text("lastTransitionTime")?.let { runCatching { Instant.parse(it) }.getOrNull() }
    return since != null && Duration.between(since, now) < DOWN_GRACE
  }
}
