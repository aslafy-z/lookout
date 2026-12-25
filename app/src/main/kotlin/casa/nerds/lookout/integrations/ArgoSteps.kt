package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.text
import java.time.Instant
import kotlinx.serialization.json.JsonObject

/**
 * How far an ApplicationSet that syncs its apps by steps (`RollingSync`) is, as its status says of
 * each app: Argo CD keeps their auto-sync off, and syncs those of a step once every app of the
 * steps before it is healthy. [total] is how many steps the set has.
 */
internal class ArgoSteps private constructor(val total: Int, private val apps: Map<String, App>) {
  /** An app in its [step], null when it is in none: a person syncs it. [since] is when it took its [state]. */
  data class App(val name: String, val step: Int?, val state: String, val since: Instant?)

  /** The step under way: the first with an app that is not healthy at its new revision yet. Null when there is none. */
  val current: Int? = apps.values.filter { it.state != HEALTHY }.mapNotNull { it.step }.minOrNull()

  private val left: List<App> = apps.values.filter { it.step != null && it.step == current && it.state != HEALTHY }

  /** The apps of that step Argo CD has synced, or is about to. */
  val moving: List<App> = left.filter { it.state != WAITING }

  /** What the steps after it wait for: [moving], or the apps left to a person when it is none (a `maxUpdate` of 0). */
  val ahead: List<App> = moving.ifEmpty { left }

  /** Whether a step comes after the one under way. */
  val more: Boolean = current != null && apps.values.any { (it.step ?: 0) > current }

  operator fun get(app: String): App? = apps[app]

  /** The apps that [app] waits for: those of an earlier step, or of its own when that one syncs a few at a time. Empty when none holds it. */
  fun holding(app: String): List<App> {
    val waits = apps[app]?.takeIf { it.state == WAITING && it.step != null } ?: return emptyList()
    return if (waits.step == current) moving else ahead
  }

  /** Each app that waits for others, with those. */
  fun held(): Map<String, List<App>> = apps.keys.associateWith(::holding).filterValues { it.isNotEmpty() }

  companion object {
    private const val WAITING = "Waiting"
    private const val HEALTHY = "Healthy"

    /** The steps of the ApplicationSet [set]; null when it syncs all its apps at once, or its status says nothing of them. */
    fun of(set: JsonObject): ArgoSteps? {
      val strategy = set.at("spec", "strategy")
      if (strategy.text("type") != "RollingSync") return null
      val apps =
        set.at("status").list("applicationStatus").mapNotNull { a ->
          val name = a.text("application") ?: return@mapNotNull null
          App(name, a.text("step")?.toIntOrNull()?.takeIf { it > 0 }, a.text("status").orEmpty(), a.text("lastTransitionTime")?.let { runCatching { Instant.parse(it) }.getOrNull() })
        }
      return if (apps.isEmpty()) null else ArgoSteps(strategy.at("rollingSync").list("steps").size, apps.associateBy { it.name })
    }
  }
}
