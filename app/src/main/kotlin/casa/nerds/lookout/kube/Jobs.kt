package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** A Job as its list tells it: the CronJob that started it, if one did, when it was made, and how it ended; [complete] and [failed] are both false while it runs, waits [suspended], or when the server does not say. */
data class JobRun(val namespace: String, val name: String, val cronJob: String?, val created: Instant?, val complete: Boolean, val failed: Boolean, val suspended: Boolean = false)

/**
 * What the Jobs of a cluster say of their pods, each Job by its namespace and name: the CronJob
 * that started it ([cronJobs]), and whether it is [over], so that a pod of it that failed is no
 * trouble any more: the Job completed on another try, or a later run of its CronJob did.
 * [failed] are the Jobs that failed and are not over: their pods may be gone, as the controller
 * removes the ones still active when it gives a Job up. [running] are those that have not ended
 * and are not suspended.
 */
data class JobHistory(val cronJobs: Map<Pair<String, String>, String> = emptyMap(), val over: Set<Pair<String, String>> = emptySet(), val failed: List<JobRun> = emptyList(), val running: List<JobRun> = emptyList()) {
  /** What [running] wants of pods, as [Attention.shortWorkloads] counts a workload: one at least. */
  val counts: List<ReplicaCount>
    get() = running.map { ReplicaCount(WorkloadRef("Job", it.namespace, it.name), desired = 1, available = 0) }

  /** With those of other namespaces: a CronJob and its Jobs share theirs. */
  operator fun plus(other: JobHistory): JobHistory = JobHistory(cronJobs + other.cronJobs, over + other.over, failed + other.failed, running + other.running)

  companion object {
    fun of(jobs: List<JobRun>): JobHistory {
      val lastComplete = jobs.filter { it.complete && it.cronJob != null && it.created != null }.groupBy { it.namespace to it.cronJob }.mapValues { (_, runs) -> runs.maxOf { it.created!! } }
      val over = jobs.filter { j -> j.complete || (j.failed && j.created != null && lastComplete[j.namespace to j.cronJob]?.let { it > j.created } == true) }
      return JobHistory(jobs.mapNotNull { j -> j.cronJob?.let { (j.namespace to j.name) to it } }.toMap(), over.mapTo(HashSet()) { it.namespace to it.name }, jobs.filter { it.failed } - over.toSet(), jobs.filter { !it.complete && !it.failed && !it.suspended })
    }
  }
}

/** Jobs, from their list and from their object. */
object Jobs {
  /**
   * The Jobs of a Table answer, each row with the metadata of its Job. Servers before the Status
   * column say how a Job ended by its completions alone (`3/3`). A server that does not serve
   * Tables answers the plain list, whose conditions tell it.
   */
  fun parse(text: String): List<JobRun> {
    val table = KubeClient.json.decodeFromString(Table.serializer(), text)
    if (table.columnDefinitions.isEmpty()) {
      return table.items.map { item ->
        fun ended(type: String) = item.status.conditions.any { it.type == type && it.status == "True" }
        run(item.metadata, ended(COMPLETE), ended(FAILED), ended(SUSPENDED))
      }
    }
    val columns = table.columnDefinitions.map { it.name.orEmpty() }
    val status = columns.indexOf("Status")
    val completions = columns.indexOf("Completions")
    return table.rows.mapNotNull { row ->
      fun cell(index: Int) = (row.cells.getOrNull(index) as? JsonPrimitive)?.contentOrNull.orEmpty()
      val meta = row.source?.metadata ?: return@mapNotNull null
      val done = DONE.matchEntire(cell(completions))?.let { it.groupValues[1].toInt() >= it.groupValues[2].toInt() } == true
      run(meta, if (status >= 0) cell(status) == COMPLETE else done, cell(status) == FAILED, cell(status) == SUSPENDED)
    }
  }

  private fun run(meta: PodMeta, complete: Boolean, failed: Boolean, suspended: Boolean) =
    JobRun(meta.namespace.orEmpty(), meta.name, meta.ownerReferences.firstOrNull { it.kind == "CronJob" }?.name, instant(meta.creationTimestamp), complete, failed, suspended)

  /** What [job] wants of pods, one at least, whatever it has; null once it ended or while it is suspended. */
  fun count(job: JsonObject): ReplicaCount? =
    if (ended(job) != null || job.text("spec", "suspend") == "true") null
    else ReplicaCount(WorkloadRef("Job", job.text("metadata", "namespace").orEmpty(), job.text("metadata", "name").orEmpty()), desired = 1, available = 0)

  /** The condition that says how [job] ended, its type `Complete` or `Failed`; null while it has not. */
  fun ended(job: JsonObject): JsonObject? =
    ((job["status"] as? JsonObject)?.get("conditions") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.firstOrNull { it.text("status") == "True" && it.text("type") in setOf(COMPLETE, FAILED) }

  /** When [job] ended: its completion, which only a Job that went well has, else since when it is Failed. */
  fun finishedAt(job: JsonObject): Instant? = instant((job["status"] as? JsonObject)?.text("completionTime")) ?: instant(ended(job)?.text("lastTransitionTime"))

  /** Why [job] failed: its time limit or its tries in words, any other reason as its controller says it. Null when it has not failed. */
  fun why(job: JsonObject): Txt? {
    val failed = ended(job)?.takeIf { it.text("type") == FAILED } ?: return null
    val limit = job.text("spec", "activeDeadlineSeconds")?.toLongOrNull()
    val pods = job.text("status", "failed")?.toIntOrNull() ?: 0
    return when {
      failed.text("reason") == "DeadlineExceeded" && limit != null -> txt(R.string.job_past_limit, ObjectFacts.age(Duration.ofSeconds(limit)))
      failed.text("reason") == "BackoffLimitExceeded" && pods > 0 -> plural(R.plurals.job_out_of_tries, pods, pods)
      failed.text("reason") in BY_INDEX && indexes(job) != null -> txt(R.string.job_failed_indexes, indexes(job).orEmpty())
      else -> failed.text("message")?.takeIf { it.isNotBlank() }?.let(::raw)
    }
  }

  /** The indexes of [job] that failed, unless [why] names them. */
  fun failedIndexes(job: JsonObject): String? = indexes(job)?.takeIf { ended(job)?.text("reason") !in BY_INDEX }

  /** The controller that runs [job] in place of Kubernetes's own, which then leaves it alone. */
  fun runBy(job: JsonObject): String? = job.text("spec", "managedBy")?.takeIf { it != "kubernetes.io/job-controller" }

  private fun indexes(job: JsonObject): String? = job.text("status", "failedIndexes")?.let(JobRules::indexes)

  /** The reasons of a Job that failed for the indexes that did. */
  private val BY_INDEX = setOf("FailedIndexes", "MaxFailedIndexesExceeded")

  /** What [job] comes to in a few words: how it ended, or what it does or waits for. It has no pod to be ready, so none is counted. */
  fun headline(job: JsonObject): Txt {
    val spec = job["spec"] as? JsonObject
    val status = job["status"] as? JsonObject
    fun count(of: JsonObject?, key: String) = of?.text(key)?.toIntOrNull() ?: 0
    val completions = count(spec, "completions")
    return when {
      ended(job)?.text("type") == COMPLETE -> txt(R.string.object_job_complete)
      ended(job) != null -> txt(R.string.state_failed)
      spec?.text("suspend") == "true" -> txt(R.string.state_suspended)
      count(status, "active") > 0 -> if (completions > 1) txt(R.string.object_job_running_of, count(status, "succeeded"), completions) else txt(R.string.object_job_running)
      count(status, "failed") > 0 -> txt(R.string.object_job_retrying)
      else -> txt(R.string.object_job_waiting)
    }
  }

  const val COMPLETE = "Complete"
  const val FAILED = "Failed"
  private const val SUSPENDED = "Suspended"
  const val REFUSED = "FailedCreate"

  /** `2/3`; a Job without a number of completions prints more (`1/1 of 4`), which does not say that it ended. */
  private val DONE = Regex("([0-9]{1,9})/([0-9]{1,9})")

  private fun instant(text: String?): Instant? = text?.let { runCatching { Instant.parse(it) }.getOrNull() }

  @Serializable private class Table(val columnDefinitions: List<Column> = emptyList(), val rows: List<Row> = emptyList(), val items: List<Item> = emptyList())

  @Serializable private class Column(val name: String? = null)

  @Serializable private class Row(val cells: List<JsonElement> = emptyList(), @SerialName("object") val source: RowObject? = null)

  @Serializable private class RowObject(val metadata: PodMeta = PodMeta())

  @Serializable private class Item(val metadata: PodMeta = PodMeta(), val status: Status = Status())

  @Serializable private class Status(val conditions: List<PodCondition> = emptyList())
}
