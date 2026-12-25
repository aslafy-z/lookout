package casa.nerds.lookout.kube

import androidx.annotation.StringRes
import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.txt
import java.time.Duration
import kotlinx.serialization.json.JsonArray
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

/** How budgets keep every pod they cover, whatever their health: no eviction of them passes, now or later. */
enum class BudgetKeeps(@StringRes val words: Int) {
  /** It wants as many pods as there are: with more of them, one may go. */
  UNTIL_MORE(R.string.pdb_keeps_until_more),

  /** It wants them all, however many there are. */
  ALWAYS(R.string.pdb_keeps_always),

  /** Several cover the pod: the API server then refuses its eviction, whatever each of them allows. */
  SEVERAL(R.string.pdb_keeps_several),
}

/** Why no other node takes a pod a drain evicts: it stays Pending until this one takes pods again. */
enum class Nowhere(@StringRes val words: Int) {
  /** A volume of its claims is not reached from the others that could run it. */
  VOLUME(R.string.drain_nowhere_volume),

  /** Its node selector or its required affinity picks none of the others. */
  RULES(R.string.drain_nowhere_rules),

  /** The others that could run it take no pod now: cordoned, not Ready, or tainted against it. */
  CLOSED(R.string.drain_nowhere_closed),

  /** The others that could run it, or their zones, each have a pod it shares none with: a copy of its own, most often. */
  APART(R.string.drain_nowhere_apart),
}

/** What the eviction of a pod costs its Job, which counts it as a failed pod. [ends]: the whole Job fails. */
enum class JobCost(@StringRes val words: Int, val ends: Boolean = false) {
  /** Another pod starts the work again, while the Job has tries left. */
  TRY(R.string.drain_job_try),

  /** The index of the pod fails, the others go on. */
  INDEX(R.string.drain_job_index),

  /** The Job has fewer tries left than pods on the node. */
  LAST(R.string.drain_job_last, ends = true),

  /** Its `podFailurePolicy` ends it at the first pod put out. */
  POLICY(R.string.drain_job_policy, ends = true),
}

/**
 * One pod of a node being drained. [owner] is the controller that owns it ("ReplicaSet web-5d9"),
 * [emptyDirs] the volumes whose data goes with the pod, [blockedBy] the PodDisruptionBudgets that
 * select it and allow no disruption now, or all of them when they are several, [budgets] every one that selects it (one
 * that allows a disruption may hold it once another pod took it), [kept] how they never let it go.
 * [nowhere] is why no other node takes it once evicted, null when one does or when that is not known,
 * [grace] how long it has to stop before it is ended, [only] its workload when no other node runs a copy of it ([Drain.withOnlyCopies]),
 * [cost] what its Job loses with it ([Drain.withJobs]).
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
  val kept: BudgetKeeps? = null,
  val nowhere: Nowhere? = null,
  val grace: Duration? = null,
  val only: WorkloadRef? = null,
  val cost: JobCost? = null,
)

/**
 * A PodDisruptionBudget as a drain reads it: the pods its [selector] picks, none without one, the evictions it allows
 * now, and, when it allows none ever, how it [keeps] them.
 */
data class DisruptionBudget(val namespace: String, val name: String, val selector: JsonObject?, val allowed: Int, val keeps: BudgetKeeps? = null) {

  fun selects(namespace: String, labels: Map<String, String>): Boolean = namespace == this.namespace && LabelSelectors.matches(selector, labels)
}

/** What draining [node] comes to: whether it is cordoned already, and every pod on it with its fate. */
data class DrainPlan(
  val node: String,
  val cordoned: Boolean,
  val pods: List<DrainPod>,
  /** Other nodes that can take what is evicted (Ready, not cordoned, no taint it does not tolerate); null when they could not be read. */
  val otherNodes: Int? = null,
  /** The kubelet of the node does not answer: what is evicted stays Terminating until it does. */
  val silent: Boolean = false,
  /** The pods to evict that other nodes can take, and what those nodes have for their pods, by name and resource. */
  val toPlace: List<ToPlace> = emptyList(),
  val rooms: Map<String, Map<String, Double>> = emptyMap(),
) {

  /** What the pods to evict are up against, before they are listed: no other node for them; null when each has one. */
  val stranded: Txt?
    get() {
      if (otherNodes == 0 && pods.any { it.fate == DrainFate.EVICT }) return txt(R.string.drain_nowhere)
      val stuck = pods.count { it.nowhere != null }
      return if (stuck > 0) plural(R.plurals.drain_stranded, stuck, stuck) else null
    }

  /** How many workloads are down while their pods move, as no other node runs a copy of them. */
  val interrupted: Int
    get() = pods.mapNotNull { it.only }.distinct().size

  /** How many Jobs fail as a whole once their pods are evicted. */
  val failingJobs: Int
    get() = pods.filter { it.cost?.ends == true }.distinctBy { it.namespace to it.owner }.size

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
      DisruptionBudget(
        namespace,
        name,
        selector = pdb.at("spec", "selector") as? JsonObject,
        // A budget its controller has not counted yet allows nothing.
        allowed = pdb.text("status", "disruptionsAllowed")?.toIntOrNull() ?: 0,
        keeps = Budgets.keeps(pdb),
      )
    }

  /**
   * How many nodes other than [node] in [nodes] can take one of [pods] at least: Ready, not
   * cordoned, and each of their NoSchedule and NoExecute taints tolerated by that pod.
   */
  private fun otherSchedulable(node: String, nodes: List<JsonObject>, pods: List<JsonObject>): Int =
    nodes.count { n -> n.text("metadata", "name") != node && isOpen(n) && (hardTaints(n).isEmpty() || pods.any { takes(n, it) }) }

  /** Whether [node] takes pods now, its taints aside: Ready and not cordoned. */
  private fun isOpen(node: JsonObject): Boolean =
    node.text("spec", "unschedulable") != "true" && node.list("status", "conditions").any { it.text("type") == "Ready" && it.text("status") == "True" }

  private fun hardTaints(node: JsonObject): List<NodeTaint> =
    node.list("spec", "taints").map { NodeTaint(it.text("key").orEmpty(), it.text("effect").orEmpty(), value = it.text("value").orEmpty()) }.filter { it.keepsOff }

  /** Whether [pod] tolerates every taint of [node] that would keep it off. */
  private fun takes(node: JsonObject, pod: JsonObject): Boolean = hardTaints(node).all { NodeFit.tolerates(pod, it) }

  /** Why none of the [others], where the pods [elsewhere] run, takes [pod] once it left its node; null when one does. */
  private fun nowhere(pod: JsonObject, others: List<JsonObject>, volumes: List<JsonObject>, elsewhere: List<PodSummary>): Nowhere? {
    val mounted = volumes.filter { mounts(pod, it) }
    val allowed = others.filter { NodeFit.allows(pod, it) }
    val reached = allowed.filter { n -> mounted.all { NodeFit.reaches(it, n) } }
    return when {
      others.isEmpty() -> Nowhere.CLOSED
      allowed.isEmpty() -> Nowhere.RULES
      reached.isEmpty() -> Nowhere.VOLUME
      reached.none { isOpen(it) && takes(it, pod) } -> Nowhere.CLOSED
      takers(pod, others, volumes, elsewhere).isEmpty() -> Nowhere.APART
      else -> null
    }
  }

  /** The names of the [others] that take [pod] now, their room aside: none that a pod [elsewhere] closes to it. */
  fun takers(pod: JsonObject, others: List<JsonObject>, volumes: List<JsonObject>, elsewhere: List<PodSummary> = emptyList()): List<String> {
    val mounted = volumes.filter { mounts(pod, it) }
    val open = others.filter { n -> isOpen(n) && takes(n, pod) && NodeFit.allows(pod, n) && mounted.all { NodeFit.reaches(it, n) } }.mapNotNull { it.text("metadata", "name") }
    return open - PodPlacement.closed(pod, elsewhere, others)
  }

  /** Whether one of the volumes of [pod] is a claim. */
  fun claims(pod: JsonObject): Boolean = pod.list("spec", "volumes").any { it.at("persistentVolumeClaim") != null || it.at("ephemeral") != null }

  /** Whether [volume] is bound to a claim [pod] mounts, one it names or the one made for it from an `ephemeral` volume. */
  private fun mounts(pod: JsonObject, volume: JsonObject): Boolean {
    val (namespace, claim) = PersistentVolumes.claimOf(volume) ?: return false
    return namespace == pod.text("metadata", "namespace") &&
      pod.list("spec", "volumes").any { v -> claim == v.text("persistentVolumeClaim", "claimName") || (v.at("ephemeral") != null && claim == "${pod.text("metadata", "name")}-${v.text("name")}") }
  }

  /** Whether the kubelet of the Node object [node] went silent: the node controller then sets its Ready condition to Unknown. */
  private fun silent(node: JsonObject): Boolean = (node.at("status", "conditions") as? JsonArray).orEmpty().any { it.text("type") == "Ready" && it.text("status") == KubeNode.SILENT }

  /**
   * The plan for the node [name], read as [node], from the pod objects [pods] bound to it, the cluster's [nodes], its
   * persistent [volumes] and the lines of its pods, [everywhere].
   */
  fun plan(
    name: String,
    node: JsonObject,
    pods: List<JsonObject>,
    budgets: List<DisruptionBudget>,
    nodes: List<JsonObject>? = null,
    volumes: List<JsonObject> = emptyList(),
    everywhere: List<PodSummary> = emptyList(),
  ): DrainPlan = plan(name, node.text("spec", "unschedulable") == "true", pods, budgets, nodes, volumes, everywhere).copy(silent = silent(node))

  /** The same for a node that answers, cordoned or not as [cordoned] says. */
  fun plan(
    node: String,
    cordoned: Boolean,
    pods: List<JsonObject>,
    budgets: List<DisruptionBudget>,
    nodes: List<JsonObject>? = null,
    volumes: List<JsonObject> = emptyList(),
    everywhere: List<PodSummary> = emptyList(),
  ): DrainPlan {
    val others = nodes?.filter { it.text("metadata", "name") != node }
    // Those of the node leave it with the pod.
    val elsewhere = everywhere.filter { it.node != node }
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
          val selecting = if (exempt) emptyList() else budgets.filter { it.selects(namespace, labels) }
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
            blockedBy = selecting.filter { it.allowed <= 0 || selecting.size > 1 }.map { it.name },
            budgets = selecting.map { it.name },
            kept = if (selecting.size > 1) BudgetKeeps.SEVERAL else selecting.singleOrNull()?.keeps,
            grace = pod.text("spec", "terminationGracePeriodSeconds")?.toLongOrNull()?.let(Duration::ofSeconds),
            // One that has run to its end starts nowhere again.
            nowhere = if (fate == DrainFate.EVICT && !finished) others?.let { nowhere(pod, it, volumes, elsewhere) } else null,
          )
        }
        .sortedWith(compareBy({ it.fate }, { it.namespace }, { it.name }))
    // Only the pods a controller starts again need a node: what a DaemonSet's pod tolerates says nothing of them.
    val moving = planned.filter { it.fate == DrainFate.EVICT }.map { it.uid }.toSet()
    val evicted = pods.filter { it.text("metadata", "uid") in moving }
    val placed =
      evicted.filter { it.text("status", "phase") !in FINISHED }.map { pod -> ToPlace(NodeResources.requests(pod).of + (NodeResources.PODS to 1.0), takers(pod, others.orEmpty(), volumes, elsewhere)) }.filter { it.nodes.isNotEmpty() }
    val open = placed.flatMap { it.nodes }.toSet()
    val rooms = others.orEmpty().filter { it.text("metadata", "name") in open }.associate { it.text("metadata", "name").orEmpty() to NodeResources.room(it).allocatable }
    return DrainPlan(node, cordoned, planned, otherNodes = nodes?.let { otherSchedulable(node, it, evicted) }, toPlace = placed, rooms = rooms)
  }

  /**
   * [plan] with the pods marked that are ready and whose workload has no ready copy on another
   * node, by the [pods] of the cluster. One that has nowhere to go says that already, and the pod
   * of a Job serves nobody: it starts its work again.
   */
  fun withOnlyCopies(plan: DrainPlan, pods: List<PodSummary>): DrainPlan {
    val (here, elsewhere) = pods.filter { it.node != null && it.state == PodState.OK }.partition { it.node == plan.node }
    val served = elsewhere.mapTo(HashSet()) { it.asPod().workload }
    val only = here.associate { (it.namespace to it.name) to it.asPod().workload }.filterValues { it.kind != "Job" && it !in served }
    return plan.copy(pods = plan.pods.map { p -> if (p.fate == DrainFate.EVICT && p.nowhere == null) p.copy(only = only[p.namespace to p.name]) else p })
  }

  /** The Job whose work [pod] does, by namespace and name; null when it has none, has run to its end, or is on its way out already. */
  private fun jobOf(pod: JsonObject): Pair<String, String>? =
    ObjectFacts.controller(pod)
      ?.takeIf { it.kind == "Job" && it.group == "batch" && pod.text("status", "phase") !in FINISHED && pod.text("metadata", "deletionTimestamp") == null }
      ?.let { pod.text("metadata", "namespace").orEmpty() to it.name }

  /** The Jobs that [pods] work for, by namespace and name: [withJobs] reads what each loses. */
  fun jobs(pods: List<JsonObject>): Set<Pair<String, String>> = pods.mapNotNull { jobOf(it) }.toSet()

  /** [plan] with what the eviction of each of the [pods] of the node costs its Job, by the [jobs] that could be read. */
  fun withJobs(plan: DrainPlan, pods: List<JsonObject>, jobs: List<JsonObject>): DrainPlan {
    val named = jobs.associateBy { it.text("metadata", "namespace").orEmpty() to it.text("metadata", "name").orEmpty() }
    val evicted = plan.pods.filter { it.fate == DrainFate.EVICT }.mapTo(HashSet()) { it.uid }
    val working = pods.filter { it.text("metadata", "uid") in evicted }.mapNotNull { pod -> jobOf(pod)?.let { pod to it } }
    val together = working.groupingBy { it.second }.eachCount()
    val costs = working.associate { (pod, job) -> pod.text("metadata", "uid") to named[job]?.let { JobRules.evicted(it, pod, together.getValue(job)) } }
    return plan.copy(pods = plan.pods.map { if (it.uid in evicted) it.copy(cost = costs[it.uid]) else it })
  }

  private val FINISHED = setOf("Succeeded", "Failed")
}
