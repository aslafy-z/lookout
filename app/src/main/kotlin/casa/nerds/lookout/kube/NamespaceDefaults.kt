package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.few
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plus
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonObject

/**
 * The requests and limits the LimitRanges of a namespace give to a container that names none. The
 * workload that made the pod does not hold them, so the pod alone tells where they come from.
 */
object NamespaceDefaults {

  /** The API server notes on a pod what it gave it: "LimitRanger plugin set: cpu request for container app; cpu, memory limit for container app". */
  const val NOTE = "kubernetes.io/limit-ranger"

  /** A vertical autoscaler notes that it set the resources of a pod, after the defaults: they may be its own. */
  const val AUTOSCALED = "vpaUpdates"

  /** What a container was given of one resource: its [limit], or its request. */
  data class Given(val container: String, val resource: String, val limit: Boolean)

  /** What [pod] was given; empty when an autoscaler went over it. */
  fun of(pod: KubePod): List<Given> = pod.metadata.annotations.let { notes -> notes[NOTE]?.takeIf { AUTOSCALED !in notes }?.let(::read).orEmpty() }

  fun read(note: String): List<Given> =
    note.substringAfter(": ", "").split("; ").flatMap { part ->
      val (resources, what, container) = PART.matchEntire(part)?.destructured ?: return@flatMap emptyList<Given>()
      resources.split(", ").map { Given(container, it, limit = what == "limit") }
    }

  private val PART = Regex("""([^;]+) (request|limit) for (?:init )?container (\S+)""")

  /** What of [resource] the [pods] were given, by name of container when they have others that set their own; null when nothing. */
  fun words(resource: String, pods: List<KubePod>): Txt? {
    val given = pods.flatMap(::of).filter { it.resource == resource }.ifEmpty { return null }
    val containers = pods.flatMap { p -> (p.spec.containers + p.spec.initContainers).map { it.name } }.distinct()
    return given
      .groupBy({ it.container }, { it.limit })
      .entries
      .groupBy({ it.value.toSet() }, { it.key })
      .map { (parts, names) ->
        val said = txt(if (parts.size > 1) R.string.res_given_both else if (true in parts) R.string.res_given_limit else R.string.res_given_request)
        if (names.containsAll(containers)) said else raw(few(names, NAMED) + ": ") + said
      }
      .joined(" · ")
  }

  /** What [ranges] give of [resource] to a container that names no limit, or no request, of its own: "512Mi". */
  fun gives(ranges: List<JsonObject>, resource: String, limit: Boolean): String? =
    ranges.firstNotNullOfOrNull { range ->
      range.list("spec", "limits").filter { it.text("type") == "Container" }.firstNotNullOfOrNull { it.text(if (limit) "default" else "defaultRequest", resource) }
    }

  /**
   * What takes the place of a limit of [resource], or of a request, on a container that has only its [own] resources
   * ("limits.memory" to "2Gi"): a request is the container's limit when it has one, before the [ranges] of the namespace are looked at.
   */
  fun instead(own: Map<String, String>, ranges: List<JsonObject>, resource: String, limit: Boolean): Txt? =
    own["limits.$resource"]?.takeIf { !limit }?.let { txt(R.string.edit_resource_as_limit, it) } ?: gives(ranges, resource, limit)?.let { txt(R.string.edit_resource_default, it) }

  private const val NAMED = 2
}
