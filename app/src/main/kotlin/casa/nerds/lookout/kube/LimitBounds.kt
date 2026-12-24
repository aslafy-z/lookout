package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.ContainerResources.name
import casa.nerds.lookout.kube.ContainerResources.show
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * What the LimitRanges of a namespace refuse of the pods a change makes. The API server looks at
 * them when a controller asks for its pods, so the dry run of their workload passes. Only what the
 * pod spec says itself is compared: a range gives its defaults to a container that says nothing.
 */
object LimitBounds {
  /** [has], what a container or a pod has of [resource], is out of its [bound]: over the most it may have, or under the [least]. */
  private class Out(val resource: String, val bound: Double, val has: Double, val least: Boolean)

  /** Why one of [ranges] refuses the pods of [podSpec]; null when what it says is within their bounds. */
  fun refusal(ranges: List<JsonObject>, podSpec: JsonElement?): Txt? =
    ranges.firstNotNullOfOrNull { range ->
      val named = range.text("metadata", "name").orEmpty()
      range.list("spec", "limits").firstNotNullOfOrNull { item ->
        when (item.text("type")) {
          "Container" ->
            ContainerResources.containers(podSpec).firstNotNullOfOrNull { (container, asks) ->
              out(item, asks)?.let {
                txt(if (it.least) R.string.write_limit_least else R.string.write_limit_most, named, show(it.resource, it.bound), name(it.resource), container, show(it.resource, it.has))
              }
            }
          "Pod" ->
            // A pod has a limit only when every container has one: without it, defaults are still to be added to what it asks for.
            out(item, ContainerResources.pod(podSpec).asks) { it.limit != null }?.let {
              txt(if (it.least) R.string.write_limit_pod_least else R.string.write_limit_pod_most, named, show(it.resource, it.bound), name(it.resource), show(it.resource, it.has))
            }
          else -> null
        }
      }
    }

  /** The first of [asks] out of the bounds of [item]; under the least only where it is [whole]. */
  private fun out(item: JsonElement, asks: Map<String, Ask>, whole: (Ask) -> Boolean = { true }): Out? =
    asks.firstNotNullOfOrNull { (resource, ask) ->
      val said = listOfNotNull(ask.limit, ask.request)
      val most = item.text("max", resource)?.let(::quantity)
      val least = item.text("min", resource)?.let(::quantity)?.takeIf { whole(ask) }
      val over = most?.let { m -> said.firstOrNull { it > m * (1 + EPS) } }
      val under = least?.let { m -> said.lastOrNull { it < m * (1 - EPS) } }
      if (most != null && over != null) Out(resource, most, over, least = false)
      else if (least != null && under != null) Out(resource, least, under, least = true)
      else null
    }

  /** Keeps a value at its bound from being out of it by a rounding. */
  private const val EPS = 1e-9
}
