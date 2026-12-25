package casa.nerds.lookout.kube

import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The Jobs a CronJob started. No label names a CronJob on its Jobs (`batch.kubernetes.io/controller-uid`
 * is each Job's own uid): its runs are found by their owner, in the metadata of every Job, and
 * read one by one.
 */
object CronJobRuns {
  /**
   * The names of the Jobs of the CronJob [name] in [namespace]: those [owners] (a Job's namespace
   * and name to the CronJob that started it) gives it, and the ones its status [cronJob] says
   * run now, which an owner list read before they started does not hold.
   */
  fun names(owners: Map<Pair<String, String>, String>, namespace: String, name: String, cronJob: JsonObject): List<String> {
    val listed = owners.filter { (job, owner) -> job.first == namespace && owner == name }.keys.map { it.second }
    val active =
      ((cronJob["status"] as? JsonObject)?.get("active") as? JsonArray).orEmpty().mapNotNull { ref ->
        (ref as? JsonObject)?.get("name")?.let { (it as? JsonPrimitive)?.contentOrNull }
      }
    return (listed + active).distinct().sorted()
  }

  /** The Jobs of a CronJob as they were read, and why when some, or their names, were not. */
  class Read(val jobs: List<JsonObject>, val failure: Throwable? = null)

  /**
   * The Jobs [names], each as [get] reads it. One that is not found was removed by the CronJob
   * since its owners were listed: it is left out, and is no failure.
   */
  suspend fun read(names: List<String>, get: suspend (String) -> JsonObject): Read = coroutineScope {
    val reads = names.map { name -> async { runCatching { get(name) } } }.awaitAll()
    val failures = reads.mapNotNull { it.exceptionOrNull() }.filterNot { (it as? KubeApiException)?.code == 404 }
    failures.firstOrNull { it is CancellationException }?.let { throw it }
    Read(reads.mapNotNull { it.getOrNull() }, failures.firstOrNull())
  }

  /**
   * Whether [owners], read at [readAt] (epoch ms), still hold every Job of the CronJob
   * [cronJob]: a run is added only at a schedule, so owners read [SETTLE] ms after its last
   * one, and holding each run its status says is active, need no new read. A run that ended is
   * removed by the CronJob and is simply not found when read.
   */
  fun holdsEveryRun(owners: Map<Pair<String, String>, String>, readAt: Long, namespace: String, name: String, cronJob: JsonObject): Boolean {
    val status = cronJob["status"] as? JsonObject
    val scheduled = (status?.get("lastScheduleTime") as? JsonPrimitive)?.contentOrNull?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }
    if (scheduled != null && readAt < scheduled + SETTLE) return false
    val active = (status?.get("active") as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.get("name")?.let { n -> (n as? JsonPrimitive)?.contentOrNull } }
    return active.all { owners[namespace to it] == name }
  }

  /** How long after a schedule its Job is surely made: the controller makes it within seconds. */
  const val SETTLE = 15_000L
}
