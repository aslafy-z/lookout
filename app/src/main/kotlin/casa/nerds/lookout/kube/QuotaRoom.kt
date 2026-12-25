package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.txt
import kotlin.math.ceil
import kotlin.math.floor
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * What the ResourceQuotas of a namespace leave for the pods a change makes. The API server looks
 * at a quota when a controller asks for its pods, so the dry run of their workload passes.
 */
object QuotaRoom {
  /** The quota that refuses first: it takes [fits] new pods before what [use] tells is full. */
  private class Stop(val use: QuotaUse, val fits: Int)

  /** How many of [pods] new pods of [podSpec] the [quotas] have room for; null when they have for all. */
  fun added(quotas: List<JsonObject>, podSpec: JsonElement?, pods: Int): Txt? {
    val stop = stop(quotas, podSpec)?.takeIf { it.fits < pods } ?: return null
    val use = stop.use
    return if (stop.fits == 0) txt(R.string.write_quota_none, use.quota, use.resource, use.used, use.hard)
    else plural(R.plurals.write_quota_room, stop.fits, use.quota, stop.fits, pods, use.resource, use.used, use.hard)
  }

  /** The pods a Job of [spec] starts at once: as many as may run together, and no more than it has to complete. */
  fun atOnce(spec: JsonElement?): Int {
    val together = spec.text("parallelism")?.toIntOrNull() ?: 1
    return minOf(together, spec.text("completions")?.toIntOrNull() ?: together)
  }

  /** That a rollout to pods of [podSpec], which [startsFirst], waits for room in the [quotas]; null when they have some. */
  fun rollout(quotas: List<JsonObject>, podSpec: JsonElement?): Txt? = added(quotas, podSpec, 1)?.let { joined(" ", it, txt(R.string.write_quota_waits)) }

  /**
   * Whether a rollout of [deployment] starts a new pod before it may stop an old one, as its
   * controller counts them: a share of the replicas is rounded down for the pods that may be
   * missing and up for those on top, and with none of either one may be missing.
   */
  fun startsFirst(deployment: JsonObject): Boolean {
    if (deployment.text("spec", "paused") == "true" || deployment.text("spec", "strategy", "type") == "Recreate") return false
    val replicas = replicas(deployment)
    val rolling = deployment.at("spec", "strategy", "rollingUpdate")
    val missing = share(rolling.text("maxUnavailable") ?: SHARE, replicas, ::floor)
    val onTop = share(rolling.text("maxSurge") ?: SHARE, replicas, ::ceil)
    return replicas > 0 && missing == 0 && onTop != 0
  }

  /** How many pods [workload] wants: one when it does not say. */
  fun replicas(workload: JsonObject): Int = workload.text("spec", "replicas")?.toIntOrNull() ?: 1

  /** [value], a number of pods or a percentage of [of], as a number that [round] makes whole; null when it is neither. */
  internal fun share(value: String, of: Int, round: (Double) -> Double): Int? =
    if (value.endsWith('%')) value.dropLast(1).toDoubleOrNull()?.let { round(of * it / 100).toInt() } else value.toIntOrNull()

  /** Which of [quotas] stops the pods of [podSpec] first. What their spec does not ask for is not counted: a LimitRange may set it. */
  private fun stop(quotas: List<JsonObject>, podSpec: JsonElement?): Stop? {
    val asks = ContainerResources.pod(podSpec).asks
    return quotas
      .filterNot(Namespaces::scoped)
      .flatMap { q ->
        Namespaces.caps(q).mapNotNull { (resource, used, hard) ->
          val one = each(resource, asks)?.takeIf { it > 0 } ?: return@mapNotNull null
          val left = (quantity(hard) ?: return@mapNotNull null) - (quantity(used) ?: return@mapNotNull null)
          Stop(QuotaUse.of(q.text("metadata", "name").orEmpty(), resource, used, hard), floor(left / one + EPS).toInt().coerceAtLeast(0))
        }
      }
      .minByOrNull { it.fits }
  }

  /** What one pod that asks for [asks] takes of [resource]; null when it takes none of it, or when its spec does not say. */
  private fun each(resource: String, asks: Map<String, Ask>): Double? =
    if (resource in PODS) 1.0 else QuotaShares.capped(resource)?.let { c -> asks[c.resource]?.let { if (c.limit) it.limit else it.request } }

  /** The names under which a quota counts pods. */
  private val PODS = setOf("pods", "count/pods")

  /** The share a Deployment that sets none may add, and miss, during its update; a Rollout too. */
  internal const val SHARE = "25%"

  /** Keeps a pod that fits exactly from being lost to a rounding. */
  private const val EPS = 1e-9
}
