package casa.nerds.lookout.kube

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** What a drain does with a pod of the node. */
enum class DrainFate {
  /** Evicted: its controller starts another one elsewhere, or it has finished. */
  EVICT,

  /** No controller owns it: evicted only on request, and then nothing brings it back. */
  BARE,

  /** A DaemonSet's pod: left alone, its controller would put it right back. */
  DAEMON_SET,

  /** A static pod of the kubelet, mirrored in the API: the API server cannot remove it. */
  MIRROR,
}

/**
 * One pod of a node being drained. [owner] is the controller that owns it ("ReplicaSet web-5d9"),
 * [emptyDirs] the volumes whose data goes with the pod, [blockedBy] the PodDisruptionBudgets that
 * select it and allow no disruption now, [budgets] every one that selects it (one that allows a
 * disruption may hold it once another pod took it).
 */
data class DrainPod(
  val namespace: String,
  val name: String,
  val uid: String,
  val owner: String?,
  val fate: DrainFate,
  val emptyDirs: List<String> = emptyList(),
  val blockedBy: List<String> = emptyList(),
  val budgets: List<String> = blockedBy,
)

/** A PodDisruptionBudget as a drain reads it: the pods it selects and the evictions it allows now. */
data class DisruptionBudget(val namespace: String, val name: String, val matchLabels: Map<String, String>, val expressions: List<LabelExpression>, val selectsNone: Boolean, val allowed: Int) {

  fun selects(namespace: String, labels: Map<String, String>): Boolean =
    !selectsNone && namespace == this.namespace && matchLabels.all { (k, v) -> labels[k] == v } && expressions.all { it.matches(labels) }
}

/** One `matchExpressions` entry of a label selector. */
data class LabelExpression(val key: String, val operator: String, val values: List<String>) {

  fun matches(labels: Map<String, String>): Boolean =
    when (operator) {
      "In" -> labels[key] in values
      "NotIn" -> labels[key] !in values
      "Exists" -> key in labels
      "DoesNotExist" -> key !in labels
      // An operator this code does not know selects nothing, so it never hides a pod from a warning by accident of naming.
      else -> false
    }
}

/** What draining [node] comes to: whether it is cordoned already, and every pod on it with its fate. */
data class DrainPlan(
  val node: String,
  val cordoned: Boolean,
  val pods: List<DrainPod>,
  /** Other nodes that can take what is evicted (Ready, not cordoned, no taint it does not tolerate); null when they could not be read. */
  val otherNodes: Int? = null,
) {

  /** The pods a drain evicts, in order; the ones without a controller only when [withBare]. */
  fun targets(withBare: Boolean): List<DrainPod> = pods.filter { it.fate == DrainFate.EVICT || (withBare && it.fate == DrainFate.BARE) }
}

/**
 * What `kubectl drain` works out before it evicts anything, from the node, the pods on it and the
 * PodDisruptionBudgets of the cluster, and the Eviction it then posts for each pod.
 */
object Drain {

  /** The annotation the kubelet puts on the mirror of a static pod. */
  const val MIRROR = "kubernetes.io/config.mirror"

  /** The path of the Eviction subresource of a pod. */
  fun evictionPath(namespace: String, name: String) = "/api/v1/namespaces/$namespace/pods/$name/eviction"

  /**
   * The Eviction of the pod [uid]: refused if another pod took the name since the plan was read.
   * A [dryRun] is asked for in the delete options too, where the API server reads it.
   */
  fun eviction(namespace: String, name: String, uid: String, dryRun: Boolean = false): String =
    buildJsonObject {
      put("apiVersion", "policy/v1")
      put("kind", "Eviction")
      putJsonObject("metadata") {
        put("name", name)
        put("namespace", namespace)
      }
      putJsonObject("deleteOptions") {
        putJsonObject("preconditions") { put("uid", uid) }
        if (dryRun) putJsonArray("dryRun") { add(JsonPrimitive("All")) }
      }
    }.toString()

  /** The budgets among the PodDisruptionBudget objects [items]. */
  fun budgets(items: List<JsonObject>): List<DisruptionBudget> =
    items.mapNotNull { pdb ->
      val name = pdb.text("metadata", "name") ?: return@mapNotNull null
      val namespace = pdb.text("metadata", "namespace") ?: return@mapNotNull null
      val selector = pdb.at("spec", "selector") as? JsonObject
      DisruptionBudget(
        namespace,
        name,
        matchLabels = (selector?.get("matchLabels") as? JsonObject).orEmpty().mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }.toMap(),
        expressions =
          (selector?.get("matchExpressions") as? JsonArray).orEmpty().mapNotNull { e ->
            val key = e.text("key") ?: return@mapNotNull null
            LabelExpression(key, e.text("operator").orEmpty(), (e.at("values") as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull })
          },
        // A budget without a selector selects no pod; an empty one selects every pod of its namespace.
        selectsNone = selector == null,
        // A budget its controller has not counted yet allows nothing.
        allowed = pdb.text("status", "disruptionsAllowed")?.toIntOrNull() ?: 0,
      )
    }

  /**
   * How many nodes other than [node] in [nodes] can take one of [pods] at least: Ready, not
   * cordoned, and each of their NoSchedule and NoExecute taints tolerated by that pod.
   */
  private fun otherSchedulable(node: String, nodes: List<JsonObject>, pods: List<JsonObject>): Int =
    nodes.count { n ->
      val taints = (n.at("spec", "taints") as? JsonArray).orEmpty().filter { it.text("effect") in HARD_TAINTS }
      n.text("metadata", "name") != node &&
        n.text("spec", "unschedulable") != "true" &&
        (n.at("status", "conditions") as? JsonArray).orEmpty().any { it.text("type") == "Ready" && it.text("status") == "True" } &&
        (taints.isEmpty() || pods.any { pod -> taints.all { tolerates(pod, it) } })
    }

  /** Whether a toleration of [pod] matches [taint], as the scheduler matches them. */
  private fun tolerates(pod: JsonElement, taint: JsonElement): Boolean =
    (pod.at("spec", "tolerations") as? JsonArray).orEmpty().any { t ->
      val key = t.text("key").orEmpty()
      val exists = t.text("operator") == "Exists"
      val effect = t.text("effect").orEmpty()
      (effect.isEmpty() || effect == taint.text("effect")) &&
        if (key.isEmpty()) exists else key == taint.text("key") && (exists || t.text("value").orEmpty() == taint.text("value").orEmpty())
    }

  /** The plan for [node], cordoned or not as [cordoned] says, from the pod objects [pods] bound to it and the cluster's [nodes]. */
  fun plan(node: String, cordoned: Boolean, pods: List<JsonObject>, budgets: List<DisruptionBudget>, nodes: List<JsonObject>? = null): DrainPlan {
    val planned =
      pods
        .mapNotNull { pod ->
          val name = pod.text("metadata", "name") ?: return@mapNotNull null
          val namespace = pod.text("metadata", "namespace") ?: return@mapNotNull null
          val labels = (pod.at("metadata", "labels") as? JsonObject).orEmpty().mapNotNull { (k, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { k to it } }.toMap()
          val controller = (pod.at("metadata", "ownerReferences") as? JsonArray).orEmpty().firstOrNull { it.text("controller") == "true" }
          val phase = pod.text("status", "phase")
          val finished = phase in FINISHED
          // The API server lets a pod go whatever its budgets say once it has finished, before it runs, and while it is being deleted.
          val exempt = finished || phase == "Pending" || pod.text("metadata", "deletionTimestamp") != null
          val fate =
            when {
              (pod.at("metadata", "annotations") as? JsonObject)?.containsKey(MIRROR) == true -> DrainFate.MIRROR
              controller?.text("kind") == "DaemonSet" -> DrainFate.DAEMON_SET
              // A pod that has run to its end loses nothing by going.
              controller == null && !finished -> DrainFate.BARE
              else -> DrainFate.EVICT
            }
          DrainPod(
            namespace,
            name,
            uid = pod.text("metadata", "uid").orEmpty(),
            owner = controller?.let { "${it.text("kind").orEmpty()} ${it.text("name").orEmpty()}" },
            fate = fate,
            emptyDirs = (pod.at("spec", "volumes") as? JsonArray).orEmpty().filter { it.at("emptyDir") != null }.mapNotNull { it.text("name") },
            blockedBy = if (exempt) emptyList() else budgets.filter { it.allowed <= 0 && it.selects(namespace, labels) }.map { it.name },
            budgets = if (exempt) emptyList() else budgets.filter { it.selects(namespace, labels) }.map { it.name },
          )
        }
        .sortedWith(compareBy({ it.fate }, { it.namespace }, { it.name }))
    // Only the pods a controller starts again need a node: what a DaemonSet's pod tolerates says nothing of them.
    val moving = planned.filter { it.fate == DrainFate.EVICT }.map { it.uid }.toSet()
    val evicted = pods.filter { it.text("metadata", "uid") in moving }
    return DrainPlan(node, cordoned, planned, otherNodes = nodes?.let { otherSchedulable(node, it, evicted) })
  }

  private val FINISHED = setOf("Succeeded", "Failed")
  private val HARD_TAINTS = setOf("NoSchedule", "NoExecute")

  private fun JsonElement.at(vararg keys: String): JsonElement? {
    var current: JsonElement = this
    for (k in keys) current = (current as? JsonObject)?.get(k) ?: return null
    return current
  }

  private fun JsonElement.text(vararg keys: String): String? = (at(*keys) as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
}
