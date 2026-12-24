package casa.nerds.lookout.kube

import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * The pods that run an image no list of workloads tells ([Carried.IMAGE]): those of an operator (a
 * database), static and bare ones, those of a Job, and those a rollout has not replaced yet, on
 * the image of before. The line of a pod has no image, so these are read whole, each once.
 */
object ImagePods {

  /** The [pods] to read, by the template they were made from: the first of each tells the images of all. [listed] says whether the image of a workload is read with its kind. */
  fun templates(pods: List<PodSummary>, listed: (WorkloadRef) -> Boolean): List<List<PodSummary>> =
    running(pods)
      .flatMap { (owner, its) ->
        when (owner.kind) {
          "Job" -> emptyList<List<PodSummary>>()
          "Deployment",
          "StatefulSet",
          "DaemonSet" -> its.groupBy { pod -> REVISIONS.firstNotNullOfOrNull { pod.meta.labels[it] } }.values.toList().takeIf { it.size > 1 || !listed(owner) }.orEmpty()
          "ReplicaSet" -> listOf(its)
          else -> its.map(::listOf)
        }
      }
      // The static pods come last: they are alike from one machine to the next.
      .sortedBy { alike -> alike.first().meta.ownerReferences.any { it.kind == "Node" } }

  /** The Jobs that run a pod of [pods]. */
  fun jobs(pods: List<PodSummary>): Set<WorkloadRef> = running(pods).keys.filterTo(HashSet()) { it.kind == "Job" }

  private fun running(pods: List<PodSummary>): Map<WorkloadRef, List<PodSummary>> =
    pods.filter { it.state != PodState.DONE }.groupBy { KubePod(it.meta.copy(name = it.name, namespace = it.namespace)).workload }

  /**
   * Those of [pods] that [templates] gives and the Jobs that run, with their images, init
   * containers included for the pods. [known] keeps what was read of a pod until it is gone or
   * restarts, and [MOST] templates it does not hold are read at a time: the others wait for the
   * next read. One that cannot be read is left out.
   */
  suspend fun read(kube: KubeClient, pods: List<PodSummary>, known: ConcurrentHashMap<String, List<String>>, listed: (WorkloadRef) -> Boolean): CarriedList = coroutineScope {
    val made = templates(pods, listed)
    val _ = known.keys.retainAll(made.mapTo(HashSet()) { runOf(it.first()) })
    val gate = Semaphore(PARALLEL)
    val running = jobs(pods)
    val jobs = async { if (running.isEmpty()) emptyList() else jobImages(kube).filter { WorkloadRef("Job", it.obj.namespace.orEmpty(), it.obj.name) in running } }
    val unknown = made.filterNot { known.containsKey(runOf(it.first())) }
    unknown
      .take(MOST)
      .map { alike ->
        launch {
          val held = gate.withPermit { images(kube, alike.first()) }
          if (held != null) known[runOf(alike.first())] = held
        }
      }
      .joinAll()
    val read =
      made.flatMap { alike ->
        val held = known[runOf(alike.first())].orEmpty()
        if (held.isEmpty()) emptyList() else alike.map { Carrier(IndexedObject("Pod", it.namespace, it.name, it.meta.labels, node = it.node), held) }
      }
    CarriedList(read + jobs.await(), unread = unknown.drop(MOST).sumOf { it.size })
  }

  /** What [pod] runs now: an image changed in place starts its container again. */
  private fun runOf(pod: PodSummary): String = "${pod.namespace}/${pod.name}/${pod.meta.uid}/${pod.restarts}"

  /** The images of [pod], none when it is gone or refused, null when nothing answered: it is then asked again. */
  private suspend fun images(kube: KubeClient, pod: PodSummary): List<String>? =
    try {
      val spec = kube.raw(ResourceTypes.forKind("Pod")!!.path(pod.namespace, pod.name)).at("spec")
      (spec.list("containers") + spec.list("initContainers")).mapNotNull { it.text("image") }.distinct()
    } catch (e: KubeApiException) {
      if (e.code == 403 || e.code == 404) emptyList() else null
    } catch (_: IOException) {
      null
    }

  private suspend fun jobImages(kube: KubeClient): List<Carrier> =
    try {
      kube.access.list(Listed.JOBS) { Carriers.printed(ResourceTypes.forKind("Job")!!, kube, it) }
    } catch (_: IOException) {
      emptyList()
    }

  /** The labels that tell the pods of one template of a workload from those of another. */
  private val REVISIONS = listOf("pod-template-hash", "controller-revision-hash")

  private const val PARALLEL = 4

  /** The templates one read adds at most, a pod each. */
  private const val MOST = 100
}
