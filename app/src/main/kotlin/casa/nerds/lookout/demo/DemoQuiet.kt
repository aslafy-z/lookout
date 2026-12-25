package casa.nerds.lookout.demo

import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The demo cluster on a day when nothing needs a person, for the pictures of a quiet Now: what
 * [DemoApi] answers once the app is started with the `demo_quiet` extra. The data set
 * itself stays as captured. The workloads that fail are gone with their pods and their events,
 * the Argo CD apps are synced and healthy, what Crossplane makes is ready, the failed Helm revision was never tried, no alert
 * fires, and what was close to its end has some time left: the certificate [CERTIFICATE] ends in
 * [CERTIFICATE_ENDS] and the volumes of [FILLS] are as full as it says. The CronJob [HOURLY]
 * runs every hour, so one run is always coming up.
 */
internal object DemoQuiet {
  /** The workloads that fail in the demo or wait for a person, by the start of the names of their objects. */
  private val FAILING = listOf("frigate", "immich-machine-learning", "library-backup-", "notifier")

  /** The lists that hold objects of [FAILING]. */
  private val WORKLOADS = setOf("v1/pods", "apps/v1/deployments", "apps/v1/replicasets", "batch/v1/jobs", "gateway.networking.k8s.io/v1/grpcroutes", "argoproj.io/v1alpha1/rollouts", "argoproj.io/v1alpha1/analysisruns")

  /** The composites of Crossplane and what they are made of. */
  private val COMPOSED = setOf("platform.example.com/v1alpha1/publishedapps", "openidclient.keycloak.m.crossplane.io/v1alpha1/clients")

  private const val FAILED_REVISION = "sh.helm.release.v1.uptime-kuma.v2"
  private const val CERTIFICATE = "mqtt"
  private val CERTIFICATE_ENDS: Duration = Duration.ofDays(21)
  private val CERTIFICATE_RENEWS: Duration = Duration.ofDays(6)

  /** What cert-manager writes of the renewals of [CERTIFICATE] that failed: on this day none was due yet. */
  private val TRIED = setOf("failedIssuanceAttempts", "lastFailureTime")

  private const val HOURLY = "recyclarr"
  private const val HOURLY_SCHEDULE = "15 * * * *"

  /** How full the volumes that are items of Now in the demo are here, in percent, by claim. */
  private val FILLS = mapOf("pg-main-1" to 78, "immich-library" to 64)

  /** The objects of the list [key] (`group/version/plural`) on the quiet day, the times it writes being as of [capturedAt]. */
  fun list(key: String, objects: List<JsonObject>, capturedAt: Instant): List<JsonObject> =
    when (key) {
      in WORKLOADS -> objects.filterNot { failing(name(it)) }
      "v1/events" -> objects.filterNot { failing((it["involvedObject"] as? JsonObject)?.str("name")) }
      "v1/secrets" -> objects.filterNot { name(it) == FAILED_REVISION }
      "argoproj.io/v1alpha1/applications" -> objects.map { it.with("status") { status -> status.with("sync") { s -> s + ("status" to JsonPrimitive("Synced")) }.with("health") { h -> h + ("status" to JsonPrimitive("Healthy")) } } }
      "cert-manager.io/v1/certificates" ->
        objects.map { c ->
          if (name(c) != CERTIFICATE) c
          else c.with("status") { untried(it) + ("notAfter" to JsonPrimitive(capturedAt.plus(CERTIFICATE_ENDS).toString())) + ("renewalTime" to JsonPrimitive(capturedAt.plus(CERTIFICATE_RENEWS).toString())) }
        }
      in COMPOSED -> objects.map { it.with("status") { status -> status + ("conditions" to JsonArray((status["conditions"] as? JsonArray).orEmpty().map(::holding))) } }
      "batch/v1/cronjobs" -> objects.map { c -> if (name(c) != HOURLY) c else c.with("spec") { it + ("schedule" to JsonPrimitive(HOURLY_SCHEDULE)) } }
      else -> objects
    }

  /** What a service behind the proxy answers at [path]: Alertmanager has no alert. */
  fun service(path: String, answer: JsonElement): JsonElement = if (path == "/api/v2/alerts") JsonArray(emptyList()) else answer

  /** A kubelet's summary with the volumes of [FILLS] as full as it says. */
  fun kubelet(summary: JsonElement): JsonElement =
    when (summary) {
      is JsonObject -> {
        val fill = (summary["pvcRef"] as? JsonObject)?.str("name")?.let(FILLS::get)
        val capacity = (summary["capacityBytes"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()
        val moved = JsonObject(summary.mapValues { kubelet(it.value) })
        if (fill == null || capacity == null) moved else JsonObject(moved + ("usedBytes" to JsonPrimitive((capacity * fill + 99) / 100)))
      }
      is JsonArray -> JsonArray(summary.map(::kubelet))
      else -> summary
    }

  /** Whether [name] is an object of one of [FAILING], which the quiet day never had. */
  fun failing(name: String?): Boolean = name != null && FAILING.any { name.startsWith(it) }

  /** [condition] of an object of Crossplane, holding. */
  private fun holding(condition: JsonElement): JsonElement {
    if (condition !is JsonObject || condition.str("status") == "True") return condition
    val reason = if (condition.str("type") == "Ready") "Available" else "ReconcileSuccess"
    return JsonObject(condition - "message") + ("status" to JsonPrimitive("True")) + ("reason" to JsonPrimitive(reason))
  }

  /** The [status] of a Certificate without what its renewals left. */
  private fun untried(status: JsonObject): JsonObject = JsonObject(status - TRIED) + ("conditions" to JsonArray((status["conditions"] as? JsonArray).orEmpty().filterNot { (it as? JsonObject)?.str("type") == "Issuing" }))

  private fun name(obj: JsonObject): String? = (obj["metadata"] as? JsonObject)?.str("name")

  private fun JsonObject.str(field: String): String? = (this[field] as? JsonPrimitive)?.contentOrNull

  private operator fun JsonObject.plus(field: Pair<String, JsonElement>): JsonObject = JsonObject(toMap() + field)

  /** This object with its object [field] changed by [change]; unchanged when it has none. */
  private fun JsonObject.with(field: String, change: (JsonObject) -> JsonObject): JsonObject = (this[field] as? JsonObject)?.let { this + (field to change(it)) } ?: this
}
