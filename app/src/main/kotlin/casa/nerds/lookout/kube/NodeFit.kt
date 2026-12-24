package casa.nerds.lookout.kube

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * The nodes an object is bound to for good, as the scheduler reads them: the node selector and the
 * required affinity of a pod, and the nodes a volume is reached from. What passes (a taint, a cordon,
 * a lack of room) is not looked at here.
 */
internal object NodeFit {

  /** Whether the node selector and the required node affinity of [pod] pick [node]. */
  fun allows(pod: JsonObject, node: JsonObject): Boolean =
    (pod.at("spec", "nodeSelector") as? JsonObject).orEmpty().all { (key, value) -> node.text("metadata", "labels", key) == value.text() } &&
      picks(pod.at("spec", "affinity", "nodeAffinity", "requiredDuringSchedulingIgnoredDuringExecution"), node)

  /** Whether [volume] is reached from [node]. */
  fun reaches(volume: JsonObject, node: JsonObject): Boolean = picks(volume.at("spec", "nodeAffinity", "required"), node)

  /** Whether one of the terms of [selector] picks [node]; every node is picked where there is none. */
  private fun picks(selector: JsonElement?, node: JsonObject): Boolean {
    val terms = selector.list("nodeSelectorTerms")
    return terms.isEmpty() || terms.any { term ->
      val labels = term.list("matchExpressions")
      val fields = term.list("matchFields")
      (labels.isNotEmpty() || fields.isNotEmpty()) &&
        labels.all { meets(it, node.text("metadata", "labels", it.text("key").orEmpty())) } &&
        fields.all { it.text("key") != NAME || meets(it, node.text("metadata", "name")) }
    }
  }

  /** Whether [value], null when the node has none, meets [rule]. One not known here is not held against the node. */
  private fun meets(rule: JsonElement, value: String?): Boolean {
    val values = rule.list("values").mapNotNull { it.text() }
    fun compared(): Int? = value?.toLongOrNull()?.let { mine -> values.firstOrNull()?.toLongOrNull()?.let { mine.compareTo(it) } }
    return when (rule.text("operator")) {
      "In" -> value in values
      "NotIn" -> value !in values
      "Exists" -> value != null
      "DoesNotExist" -> value == null
      "Gt" -> compared()?.let { it > 0 } == true
      "Lt" -> compared()?.let { it < 0 } == true
      else -> true
    }
  }

  private const val NAME = "metadata.name"
}
