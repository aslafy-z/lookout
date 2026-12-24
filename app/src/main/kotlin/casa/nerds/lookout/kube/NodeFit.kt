package casa.nerds.lookout.kube

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * The nodes an object is bound to for good, as the scheduler reads them: the node selector and the
 * required affinity of a pod, the taints it tolerates, and the nodes a volume is reached from. What
 * passes (a cordon, a lack of room) is not looked at here.
 */
internal object NodeFit {

  /** Whether the node selector and the required node affinity of [pod] pick [node]. */
  fun allows(pod: JsonObject, node: JsonObject): Boolean {
    val label = labels(node)
    return missing(pod, label) == null && wanted(pod, node.text("metadata", "name"), label)
  }

  /** The first label the node selector of [pod] asks for that a node, by its [label] of a key, does not have: "disktype=ssd". */
  fun missing(pod: JsonObject, label: (String) -> String?): String? =
    (pod.at("spec", "nodeSelector") as? JsonObject).orEmpty().entries.firstOrNull { (key, value) -> label(key) != value.text() }?.let { (key, value) -> "$key=${value.text().orEmpty()}" }

  /** Whether the required node affinity of [pod] picks the node [name], by its [label] of a key. */
  fun wanted(pod: JsonObject, name: String?, label: (String) -> String?): Boolean =
    picks(pod.at("spec", "affinity", "nodeAffinity", "requiredDuringSchedulingIgnoredDuringExecution"), name, label)

  /** Whether a toleration of [pod] matches a taint, as the scheduler matches them. */
  fun tolerates(pod: JsonObject, taint: NodeTaint): Boolean =
    pod.list("spec", "tolerations").any { t ->
      val key = t.text("key").orEmpty()
      val exists = t.text("operator") == "Exists"
      val effect = t.text("effect").orEmpty()
      (effect.isEmpty() || effect == taint.effect) && if (key.isEmpty()) exists else key == taint.key && (exists || t.text("value").orEmpty() == taint.value)
    }

  /** Whether [volume] is reached from [node]. */
  fun reaches(volume: JsonObject, node: JsonObject): Boolean = picks(volume.at("spec", "nodeAffinity", "required"), node.text("metadata", "name"), labels(node))

  private fun labels(node: JsonObject): (String) -> String? = { node.text("metadata", "labels", it) }

  /** Whether one of the terms of [selector] picks the node [name]; every node is picked where there is none. */
  private fun picks(selector: JsonElement?, name: String?, label: (String) -> String?): Boolean {
    val terms = selector.list("nodeSelectorTerms")
    return terms.isEmpty() || terms.any { term ->
      val labels = term.list("matchExpressions")
      val fields = term.list("matchFields")
      (labels.isNotEmpty() || fields.isNotEmpty()) &&
        labels.all { meets(it, label(it.text("key").orEmpty())) } &&
        fields.all { it.text("key") != NAME || meets(it, name) }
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
