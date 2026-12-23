package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.KnownVersions
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.Trouble
import casa.nerds.lookout.kube.row
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** What Argo CD says of an ApplicationSet: whether it could make its apps, from what, and which ones it made. */
object ArgoSets {
  const val GROUP = KnownVersions.ARGO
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

  /** The page of an ApplicationSet: its error first, what generates its apps, and the apps it made as its status lists them. */
  fun page(obj: JsonObject): KindPage {
    val error = error(obj)
    val spec = obj.at("spec")
    val generators = spec.list("generators").mapNotNull(::generator)
    val status = obj.at("status")
    val apps = status.list("resources").filter { it.text("kind") == APP }
    // Argo CD lists the first resources only of a very large set, and says how many there are.
    val count = status.text("resourcesCount")?.toIntOrNull() ?: apps.size
    val namespace = obj.at("metadata", "namespace").text()
    return KindPage(
      rows =
        listOfNotNull(
          generators.takeIf { it.isNotEmpty() }?.let { row(R.string.argo_set_generators, it.joinToString("\n")) },
          spec.at("template", "spec", "project").text()?.let { row(R.string.argo_app_project, it) },
          spec.at("strategy", "type").text()?.ifEmpty { null }?.let { row(R.string.label_strategy, it) },
        ),
      listTitle = txt(R.string.argo_project_apps, count).takeIf { apps.isNotEmpty() },
      entries = apps.mapNotNull { app(it, namespace) },
      headline =
        when {
          error != null -> raw(error.first ?: ERROR)
          condition(obj, "ResourcesUpToDate").text("status") == "True" -> txt(R.string.argo_set_up_to_date)
          else -> null
        },
      problem = error?.second?.let(::raw),
      health = PageHealth.WARN.takeIf { error != null },
    )
  }

  /** The name of [generator], with those it combines. */
  private fun generator(generator: JsonElement): String? {
    val name = GENERATORS.firstOrNull { generator.at(it) is JsonObject } ?: return null
    val inner = generator.at(name).list("generators").mapNotNull(::generator)
    return if (inner.isEmpty()) name else "$name (${inner.joinToString(", ")})"
  }

  private fun app(app: JsonElement, namespace: String?): Entry? {
    val name = app.text("name") ?: return null
    val sync = app.text("status")?.ifEmpty { null }
    val health = app.at("health", "status").text()?.ifEmpty { null }
    val off = listOfNotNull(health?.takeIf { it !in WELL }, sync?.takeIf { it != "Synced" })
    return Entry(
      name,
      detail = off.takeIf { it.isNotEmpty() }?.let { raw(it.joinToString(" · ")) },
      ok = if (sync == null && health == null) null else off.isEmpty(),
      target = Ref(APP, app.text("namespace")?.ifEmpty { null } ?: namespace, name, GROUP),
      look = off.isNotEmpty() && health !in BROKEN,
    )
  }

  private const val APP = "Application"
  private const val ERROR = "ErrorOccurred"
  private val WELL = setOf("Healthy", "Suspended")
  private val BROKEN = setOf("Degraded", "Missing")

  private fun condition(obj: JsonObject, type: String): JsonElement? = obj.at("status").list("conditions").firstOrNull { it.text("type") == type }

  private fun JsonElement?.at(vararg keys: String): JsonElement? = keys.fold(this) { e, key -> (e as? JsonObject)?.get(key) }

  private fun JsonElement?.list(key: String): List<JsonElement> = (at(key) as? JsonArray).orEmpty()

  private fun JsonElement?.text(): String? = (this as? JsonPrimitive)?.contentOrNull

  private fun JsonElement?.text(key: String): String? = at(key).text()
}
