package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonObject

/** The workload that is to make the pods of a Service that has none. */
object ServiceMakers {
  /** The [workload], and what keeps its pods from the Service: [off] when it is scaled to 0, which says it all. */
  data class Maker(val workload: Ref, val said: Txt, val off: Boolean = false)

  /** A workload with the labels it writes on its pods, and which of those the Service asks for it has. */
  private class Candidate(val ref: Ref, val obj: JsonObject, val labels: Map<String, String>, val matched: Set<String>)

  /** The labels every workload of a release may share: having them right does not tell one from another. */
  private val SHARED =
    listOf("instance", "part-of", "managed-by", "version", "component").map { "app.kubernetes.io/$it" }.toSet() + setOf("helm.sh/chart", "chart", "release", "heritage")

  /**
   * The one of [workloads], those of the namespace with the kind of each, that is to stand behind
   * [service]: it writes the labels the selector asks for, else all but some of them, one label of
   * its own it has right or the name of the Service telling it. Null when several are as close.
   */
  fun of(service: JsonObject, workloads: List<Pair<String, JsonObject>>): Maker? {
    val selector = Services.selector(service).ifEmpty { return null }
    val name = service.text("metadata", "name")
    val near =
      workloads
        .filter { (kind, _) -> kind != "CronJob" }
        .map { (kind, obj) ->
          val labels = TemplateRefs.podLabels(obj, kind)
          Candidate(Ref(kind, obj.text("metadata", "namespace"), obj.text("metadata", "name").orEmpty()), obj, labels, selector.filter { (key, value) -> labels[key] == value }.keys)
        }
        .filter { it.matched.size == selector.size || it.matched.any { key -> key !in SHARED } || it.ref.name == name }
    val most = near.maxOfOrNull { it.matched.size } ?: return null
    val closest = near.filter { it.matched.size == most }
    val found = closest.singleOrNull() ?: closest.singleOrNull { it.ref.name == name } ?: return null
    if (found.matched.size < selector.size) return Maker(found.ref, differs(found, selector))
    val off = found.ref.kind != "DaemonSet" && !TemplateRefs.createsPods(found.obj, found.ref.kind)
    return Maker(found.ref, txt(if (off) R.string.object_service_off else R.string.object_service_makes_none, found.ref.kind, found.ref.name), off)
  }

  /** The first label of [selector] the pods of [found] have otherwise, else the first they lack. */
  private fun differs(found: Candidate, selector: Map<String, String>): Txt {
    val wrong = selector.filter { (key, value) -> found.labels[key] != value }.keys
    val other = wrong.firstOrNull { it in found.labels }
    return if (other != null) txt(R.string.object_service_label_differs, found.ref.kind, found.ref.name, "$other=${found.labels[other]}")
    else txt(R.string.object_service_label_missing, found.ref.kind, found.ref.name, wrong.first())
  }
}
