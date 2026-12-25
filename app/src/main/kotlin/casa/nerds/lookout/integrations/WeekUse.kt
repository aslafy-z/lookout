package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.ContainerResources
import java.time.Duration

/**
 * What one container of the pods of a workload used of a resource over the last 7 days, as the
 * metrics store holds it, in cores or bytes: the [average] of its pods, and the [most] one of them
 * used. [over] is how long the store has something of them, less for a workload made since.
 */
data class WeekUse(val average: Double, val most: Double, val over: Duration) {
  /** What it is asked for: [average] and [most] answer a point for each hour. */
  data class Queries(val average: String, val most: String)

  companion object {
    /** The hours of the window, a point for each. */
    const val HOURS = 168

    /** The letters and digits Kubernetes makes the end of a name from: no word is spelled with them, so "web-worker" is no pod of "web". */
    private const val MADE = "[bcdfghjklmnpqrstvwxz2456789]"

    /** A Deployment with a longer name has the hash of its ReplicaSets cut in the names of its pods: these keep 58 characters before their own 5. */
    private const val WHOLE = 46

    /** The pods the workload [name] of [kind] has and had, as a pattern of their names: a rollout gives them others. Null for a kind whose pods are not named after it. */
    fun podsOf(kind: String, name: String): String? {
      val own = name.replace(".", "\\\\.")
      return when (kind) {
        "Pod" -> own
        "Deployment" -> if (name.length <= WHOLE) "$own-$MADE{1,10}-$MADE{5}" else "$own-$MADE{0,10}-?$MADE{5}"
        "StatefulSet" -> "$own-[0-9]+"
        "DaemonSet" -> "$own-$MADE{5}"
        else -> null
      }
    }

    /** How the store is asked what [container] of the [pods] of [namespace] used of [resource]. A CPU is at its most over 5 minutes; null for a resource it has nothing of. */
    fun queries(resource: String, namespace: String, pods: String, container: String): Queries? {
      val series = "{namespace=\"$namespace\",pod=~\"$pods\",container=\"$container\"}"
      return when (resource) {
        ContainerResources.CPU -> "container_cpu_usage_seconds_total$series".let { Queries("avg(rate($it[1h]))", "max(max_over_time(rate($it[5m])[1h:5m]))") }
        ContainerResources.MEMORY -> "container_memory_working_set_bytes$series".let { Queries("avg(avg_over_time($it[1h]))", "max(max_over_time($it[1h]))") }
        else -> null
      }
    }

    /** What the answers to [Queries] say; null when the store has nothing. */
    fun of(average: List<Point>, most: List<Point>): WeekUse? {
      if (average.isEmpty() || most.isEmpty()) return null
      val hours = Duration.between(average.first().time, average.last().time).toHours() + 1
      return WeekUse(average.sumOf { it.value } / average.size, most.maxOf { it.value }, if (hours >= 48) Duration.ofDays(hours / 24) else Duration.ofHours(hours))
    }
  }
}
