package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.KindCount
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.ModuleDelete
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * What goes with an Application or an ApplicationSet. Argo CD deletes what an app deployed when
 * the app has its resources finalizer, and leaves it otherwise; a set owns the apps it made,
 * which go with it.
 */
internal object ArgoDeletes {
  private const val APP = "Application"

  /** The finalizer with which Argo CD deletes what an Application deployed before the Application goes. */
  const val FINALIZER = "resources-finalizer.argocd.argoproj.io"

  /** What is said of the delete of [kind] of [group] until it is read. A null group (an event names no group) may be Argo CD's. */
  fun unread(kind: String, group: String?): ModuleDelete? =
    when {
      group != null && group != Argo.GROUP -> null
      kind == APP -> ModuleDelete(typed = true)
      kind == ArgoSets.KIND -> ModuleDelete(typed = true, unread = listOf(APP))
      else -> null
    }

  /** The same read now, of the object of [uid] at [path]; null for an Application that is not Argo CD's. */
  suspend fun read(kube: KubeClient, kind: String, uid: String, path: String): ModuleDelete? =
    if (kind == ArgoSets.KIND) appsOf(path)?.let { set(kube.raw(it), uid) } ?: unread(kind, null)
    else kube.raw(path).takeIf { (it["apiVersion"] as? JsonPrimitive)?.contentOrNull?.startsWith(Argo.GROUP + "/") == true }?.let(::app)

  /** What goes with [app], from its finalizers and its status. */
  fun app(app: JsonObject): ModuleDelete {
    val deployed = summed(deployed(app))
    val cascade = cascades(app)
    return ModuleDelete(
      goes = if (cascade) deployed else emptyList(),
      stays = if (cascade) emptyList() else deployed,
      warning = txt(R.string.delete_argo_cascade).takeIf { cascade && deployed.isNotEmpty() },
      note =
        when {
          !cascade -> txt(R.string.delete_argo_keeps).takeIf { deployed.isNotEmpty() }
          asks(app) -> txt(R.string.delete_argo_asks)
          else -> null
        },
      typed = cascade,
    )
  }

  /** What goes with the ApplicationSet of [uid], of the Applications in [list]: each app it owns, with what it deployed when it has the finalizer. */
  fun set(list: JsonObject, uid: String): ModuleDelete {
    val apps =
      (list["items"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.filter { app ->
        ((app["metadata"] as? JsonObject)?.get("ownerReferences") as? JsonArray).orEmpty().any { ((it as? JsonObject)?.get("uid") as? JsonPrimitive)?.contentOrNull == uid }
      }
    val (cascading, keeping) = apps.partition(::cascades)
    val goes = summed(cascading.flatMap(::deployed))
    val stays = summed(keeping.flatMap(::deployed))
    return ModuleDelete(
      goes = listOfNotNull(KindCount(APP, apps.size).takeIf { apps.isNotEmpty() }) + goes,
      stays = stays,
      warning = txt(R.string.delete_argo_set_cascade).takeIf { goes.isNotEmpty() },
      note = txt(R.string.delete_argo_set_keeps).takeIf { stays.isNotEmpty() },
      typed = cascading.isNotEmpty(),
    )
  }

  /** Whether [app] takes with it something it deployed outside of [namespace], anything at all when that is null. */
  fun reaches(app: JsonObject, namespace: String?): Boolean {
    val here = Argo.isHere(app.text("spec", "destination", "server"), app.text("spec", "destination", "name"))
    return cascades(app) && app.list("status", "resources").any { !here || Reaching.outside(Ref(it.text("kind").orEmpty(), it.text("namespace"), it.text("name").orEmpty()), namespace) }
  }

  /** How many of the ApplicationSets [sets] made an app that takes what it deployed with it: those apps go with their set. */
  suspend fun reachingSets(kube: KubeClient, sets: List<JsonObject>): Int {
    val api = sets.firstNotNullOfOrNull { it.text("apiVersion") } ?: return sets.size
    val apps = kube.raw("/apis/$api/applications").list("items").mapNotNull { it as? JsonObject }.filter { reaches(it, null) }
    val owners = apps.flatMap { app -> app.list("metadata", "ownerReferences").mapNotNull { it.text("uid") } }.toSet()
    return sets.count { it.text("metadata", "uid") in owners }
  }

  /** Where the Applications an ApplicationSet at [path] made are listed: they are in its namespace. */
  fun appsOf(path: String): String? =
    path.takeIf { it.startsWith("/apis/${Argo.GROUP}/") && "/applicationsets/" in it }?.let { it.substringBeforeLast("/applicationsets/") + "/applications" }

  private fun cascades(app: JsonObject): Boolean = takesAll(((app["metadata"] as? JsonObject)?.get("finalizers") as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull })

  /** Whether an app of these [finalizers] takes what it deployed with it. */
  fun takesAll(finalizers: List<String>): Boolean = finalizers.any { it == FINALIZER || it.startsWith("$FINALIZER/") }

  /** Whether an object [app] deployed is to be deleted only once a person approved it ([ArgoApprovals]). */
  private fun asks(app: JsonObject): Boolean =
    ((app["status"] as? JsonObject)?.get("resources") as? JsonArray).orEmpty().any { r -> ((r as? JsonObject)?.get("requiresDeletionConfirmation") as? JsonPrimitive)?.contentOrNull == "true" }

  /** The kind of each resource [app] deployed. */
  private fun deployed(app: JsonObject): List<String> =
    ((app["status"] as? JsonObject)?.get("resources") as? JsonArray).orEmpty().mapNotNull { r -> ((r as? JsonObject)?.get("kind") as? JsonPrimitive)?.contentOrNull }

  private fun summed(kinds: List<String>): List<KindCount> =
    kinds.groupingBy { it }.eachCount().map { KindCount(it.key, it.value) }.sortedWith(compareByDescending<KindCount> { it.count }.thenBy { it.kind })
}
