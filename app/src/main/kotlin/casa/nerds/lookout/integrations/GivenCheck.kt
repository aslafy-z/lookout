package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import java.net.URLEncoder
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Asks a Service a person names whether it is what they say, by one small read only that kind answers. */
object GivenCheck {
  private const val TIMEOUT_MS = 10_000L

  /**
   * What is wrong with the answer of [asked], or null when it answers as its kind does. A failure
   * on the way to the API server is thrown: it says nothing of the Service.
   */
  suspend fun of(kube: KubeClient, asked: Integration, now: Instant): Txt? {
    val service = asked.service!!
    val title = asked.kind.title
    return try {
      judge(asked.kind, withTimeout(TIMEOUT_MS) { kube.text(service.proxyPath(asked.pathPrefix + path(asked.kind, now)), asked.headers) })
    } catch (e: TimeoutCancellationException) {
      txt(R.string.given_silent, title, TIMEOUT_MS / 1000)
    } catch (e: KubeApiException) {
      val said = e.message.orEmpty()
      when {
        !e.byService && (e.code == 404 || "no service port" in said) -> txt(R.string.given_absent, service.name, service.namespace, service.port)
        e.code in 300..399 -> txt(R.string.given_page, title)
        e.code == 404 -> txt(R.string.given_not_here, title)
        else -> LogQueries.explain(title, e.code, said)
      }
    }
  }

  /** What is asked of a [kind]: a query of a constant, the names of labels or of fields, or the status. */
  private fun path(kind: IntegrationKind, now: Instant): String =
    when (kind) {
      IntegrationKind.LOKI -> "/loki/api/v1/labels"
      // Every log is scanned for its fields: the last minutes are enough to answer.
      IntegrationKind.VICTORIA_LOGS -> "/select/logsql/field_names?query=*&start=" + URLEncoder.encode(now.minus(Duration.ofMinutes(5)).toString(), "UTF-8")
      IntegrationKind.ALERTMANAGER -> "/api/v2/status"
      else -> "/api/v1/query?query=1"
    }

  /** What is wrong with [body] as the answer of a [kind] to [path], or null. */
  private fun judge(kind: IntegrationKind, body: String): Txt? {
    if (body.trimStart().startsWith("<")) return txt(R.string.given_page, kind.title)
    val answer = runCatching { KubeClient.json.parseToJsonElement(body) }.getOrNull() as? JsonObject
    val right =
      when (kind) {
        IntegrationKind.VICTORIA_LOGS -> answer?.get("values") is JsonArray
        IntegrationKind.ALERTMANAGER -> answer?.get("versionInfo") is JsonObject
        else -> (answer?.get("status") as? JsonPrimitive)?.contentOrNull == "success"
      }
    return if (right) null else txt(R.string.given_other_answer, kind.title)
  }
}
