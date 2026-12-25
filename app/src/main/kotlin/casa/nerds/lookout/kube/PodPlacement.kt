package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Where a pod may run by the pods that run there already: those it shares no node or zone with, those it needs beside
 * it, and how evenly it spreads. Only what binds the scheduler is told, not what it merely prefers.
 */
internal object PodPlacement {

  /** What the pods of a [template] keep to, each rule in a few words. */
  fun rules(template: JsonElement?): List<Txt> {
    val affinity = template?.at("spec", "affinity")
    val labels = (template?.at("metadata", "labels") as? JsonObject).orEmpty().mapValues { (_, value) -> value.text().orEmpty() }
    return apart(affinity, labels) + beside(affinity) + spread(template.list("spec", "topologySpreadConstraints"))
  }

  /** The pods one with these [labels] shares no node or zone with: "One per node (app=web)" when it is one of them itself. */
  fun apart(affinity: JsonElement?, labels: Map<String, String>): List<Txt> =
    terms(affinity, "podAntiAffinity") { term, place, pods ->
      val own = LabelSelectors.matches(term.at("labelSelector"), labels) && picksOwnNamespace(term)
      txt(if (own) R.string.placed_one_per else R.string.placed_apart, place, pods)
    }

  /** The pods it runs beside only: "On a node with app=cache". */
  fun beside(affinity: JsonElement?): List<Txt> = terms(affinity, "podAffinity") { _, place, pods -> txt(R.string.placed_beside, place, pods) }

  /** How evenly it spreads by its [constraints]: "Spread by zone, max skew 1". */
  fun spread(constraints: List<JsonElement>): List<Txt> =
    constraints.filter { it.text("whenUnsatisfiable") != "ScheduleAnyway" }.map { c ->
      val skew = c.text("maxSkew") ?: "1"
      // With fewer zones than that, the scheduler counts one more, empty: a pod then waits though the others are even.
      c.text("minDomains")?.let { txt(R.string.placed_spread_over, place(c), skew, it) } ?: txt(R.string.placed_spread, place(c), skew)
    }

  /** Whether [term] is about the pods of the namespace of its own pod, for sure: a selector of some namespaces may leave it out. */
  private fun picksOwnNamespace(term: JsonElement): Boolean =
    when (val selector = term.at("namespaceSelector") as? JsonObject) {
      null -> term.list("namespaces").isEmpty()
      else -> selector.isEmpty()
    }

  /** The names of the [nodes] closed to [pod] by one of the [running] pods, which it shares no node or zone with. */
  fun closed(pod: JsonObject, running: List<PodSummary>, nodes: List<JsonObject>): Set<String> {
    val terms = required(pod.at("spec", "affinity"), "podAntiAffinity")
    if (terms.isEmpty()) return emptySet()
    val labels = nodes.associate { it.text("metadata", "name").orEmpty() to (it.at("metadata", "labels") as? JsonObject).orEmpty() }
    return terms.flatMapTo(HashSet()) { term ->
      val key = term.text("topologyKey").orEmpty()
      val selector = term.at("labelSelector")
      val taken =
        running
          .filter { it.node != null && !it.ended && it.state != PodState.DONE && picks(term, pod.text("metadata", "namespace"), it.namespace) && LabelSelectors.matches(selector, it.meta.labels) }
          .mapNotNullTo(HashSet()) { labels[it.node]?.get(key)?.text() }
      labels.filterValues { it[key]?.text() in taken }.keys
    }
  }

  /** Whether [term], of a pod of the namespace [own], is about the pods of [namespace], for sure: one that is picked by its labels is not known here. */
  private fun picks(term: JsonElement, own: String?, namespace: String): Boolean =
    (namespace == own && picksOwnNamespace(term)) || (term.at("namespaceSelector") as? JsonObject)?.isEmpty() == true || term.list("namespaces").any { it.text() == namespace }

  /** The rules of [kind] that bind the scheduler. One without a selector picks no pod. */
  private fun required(affinity: JsonElement?, kind: String): List<JsonElement> =
    affinity.list(kind, "requiredDuringSchedulingIgnoredDuringExecution").filter { it.at("labelSelector") is JsonObject }

  private fun terms(affinity: JsonElement?, kind: String, said: (JsonElement, Txt, Txt) -> Txt): List<Txt> =
    required(affinity, kind)
      .map { said(it, place(it), LabelSelectors.text(it.at("labelSelector"))?.let(::raw) ?: txt(R.string.placed_any_pod)) }
      .distinct()

  private fun place(term: JsonElement): Txt =
    when (val key = term.text("topologyKey").orEmpty()) {
      "kubernetes.io/hostname" -> txt(R.string.placed_node)
      "topology.kubernetes.io/zone" -> txt(R.string.placed_zone)
      "topology.kubernetes.io/region" -> txt(R.string.placed_region)
      else -> raw(key)
    }
}
