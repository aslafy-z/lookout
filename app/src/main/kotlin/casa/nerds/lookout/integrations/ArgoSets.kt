package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.R
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.Trouble
import casa.nerds.lookout.kube.row
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** What Argo CD says of an ApplicationSet: whether it could make its apps, from what, and which ones it made. */
object ArgoSets {
  const val GROUP = Argo.GROUP
  const val KIND = "ApplicationSet"
  const val PLURAL = "applicationsets"

  /** The generators of an ApplicationSet; a matrix or a merge holds others. */
  private val GENERATORS = listOf("list", "clusters", "git", "scmProvider", "pullRequest", "clusterDecisionResource", "plugin", "matrix", "merge")

  /**
   * The error Argo CD reports on [obj]: it could not work out its apps, or not create, update or
   * delete one. The apps it made before run on, so it asks for a look.
   */
  fun trouble(obj: JsonObject): Trouble? {
    val error = error(obj) ?: return null
    return Trouble(raw(listOfNotNull(error.first, error.second).joinToString(": ").ifEmpty { ERROR }), failing = false)
  }

  /** The reason and the message of that error. */
  private fun error(obj: JsonObject): Pair<String?, String?>? {
    val condition = condition(obj, ERROR)?.takeIf { it.text("status") == "True" } ?: return null
    return condition.text("reason")?.ifBlank { null } to condition.text("message")?.trim()?.ifEmpty { null }?.let(ArgoConditions::cause)
  }

  /** The step [steps] is at, of how many; null when none is under way. */
  internal fun step(steps: ArgoSteps): Txt? = steps.current?.let { txt(R.string.argo_set_step_of, it, maxOf(it, steps.total)) }

  /** Since when the ApplicationSet [obj] syncs its apps step by step, null when it is done or does not say. */
  internal fun steppingSince(obj: JsonObject): String? = condition(obj, "RolloutProgressing")?.takeIf { it.text("status") == "True" }.text("lastTransitionTime")

  /**
   * The page of an ApplicationSet: its error first, what generates its apps, and the apps it made as
   * its status lists them, in the order of their steps when it syncs them so ([ArgoSteps]): the step
   * it is at, and what the next one waits for.
   */
  fun page(obj: JsonObject): KindPage {
    val error = error(obj)
    val spec = obj.at("spec")
    val generators = spec.list("generators").mapNotNull(::generator)
    val status = obj.at("status")
    val apps = status.list("resources").filter { it.text("kind") == APP }
    val steps = ArgoSteps.of(obj)
    val reached = steps?.let { step(it) }
    val broken = apps.filter { it.at("health", "status").text() in BROKEN }.mapNotNullTo(HashSet()) { it.text("name") }
    // Argo CD lists the first resources only of a very large set, and says how many there are.
    val count = status.text("resourcesCount")?.toIntOrNull() ?: apps.size
    val namespace = obj.at("metadata", "namespace").text()
    return KindPage(
      rows =
        listOfNotNull(
          generators.takeIf { it.isNotEmpty() }?.let { row(R.string.argo_set_generators, it.joinToString("\n")) },
          spec.at("template", "spec", "project").text()?.let { row(R.string.argo_app_project, it) },
          spec.at("strategy", "type").text()?.ifEmpty { null }?.let { row(R.string.label_strategy, it) },
          // Steps Argo CD finds fault with, which may only be one without an app yet.
          condition(obj, "InvalidRolloutConfig")?.takeIf { it.text("status") == "True" }.text("message")?.ifBlank { null }?.let { row(R.string.argo_set_steps, it) },
          steps?.takeIf { it.more }?.let { row(R.string.argo_set_next, names(it.ahead.map { a -> a.name })) },
        ),
      listTitle = txt(R.string.argo_project_apps, count).takeIf { apps.isNotEmpty() },
      entries = apps.sortedBy { steps?.get(it.text("name").orEmpty())?.step ?: Int.MAX_VALUE }.mapNotNull { app(it, namespace, steps) },
      headline =
        when {
          error != null -> raw(error.first ?: ERROR)
          reached != null -> reached
          condition(obj, "ResourcesUpToDate").text("status") == "True" -> txt(R.string.argo_set_up_to_date)
          else -> null
        },
      problem = error?.second?.let(::raw),
      health =
        when {
          error != null || steps?.ahead.orEmpty().any { it.name in broken } -> PageHealth.WARN
          reached != null -> PageHealth.PENDING
          else -> null
        },
    )
  }

  /** The name of [generator], with those it combines. */
  private fun generator(generator: JsonElement): String? {
    val name = GENERATORS.firstOrNull { generator.at(it) is JsonObject } ?: return null
    val inner = generator.at(name).list("generators").mapNotNull(::generator)
    return if (inner.isEmpty()) name else "$name (${inner.joinToString(", ")})"
  }

  private fun names(names: List<String>): Txt = names.take(NAMED).joinToString().let { told -> if (names.size > NAMED) txt(R.string.now_argo_objects, told, names.size - NAMED) else raw(told) }

  /** An app the set made, with its step in [steps]: one that waits for its turn is out of sync as expected. */
  private fun app(app: JsonElement, namespace: String?, steps: ArgoSteps?): Entry? {
    val name = app.text("name") ?: return null
    val place = steps?.get(name)?.let { it.step?.let { n -> txt(R.string.argo_set_step, n) } ?: txt(R.string.argo_set_no_step) }
    val waits = steps?.holding(name).orEmpty().isNotEmpty()
    val sync = app.text("status")?.ifEmpty { null }
    val health = app.at("health", "status").text()?.ifEmpty { null }
    val off = listOfNotNull(health?.takeIf { it !in WELL }, sync?.takeIf { it != "Synced" && !waits })
    return Entry(
      name,
      detail = (listOfNotNull(place, txt(R.string.argo_set_waits).takeIf { waits }) + off.map(::raw)).takeIf { it.isNotEmpty() }?.joined(" · "),
      ok = if (off.isEmpty() && (waits || (sync == null && health == null))) null else off.isEmpty(),
      target = Ref(APP, app.text("namespace")?.ifEmpty { null } ?: namespace, name, GROUP),
      look = off.isNotEmpty() && health !in BROKEN,
    )
  }

  private const val APP = "Application"
  private const val ERROR = "ErrorOccurred"

  /** How many apps the next step waits for are named. */
  private const val NAMED = 3
  private val WELL = setOf("Healthy", "Suspended")
  private val BROKEN = setOf("Degraded", "Missing")

  private fun condition(obj: JsonObject, type: String): JsonElement? = obj.at("status").list("conditions").firstOrNull { it.text("type") == type }
}
