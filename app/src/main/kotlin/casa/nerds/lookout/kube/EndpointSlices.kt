package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * EndpointSlices, at the versions of [KnownVersions]: the page of one, which holds the table of
 * its endpoints, and the rows of a Service's slices on its page, which counts them.
 */
object EndpointSlices {
  const val GROUP = "discovery.k8s.io"
  const val SERVICE_LABEL = "kubernetes.io/service-name"
  private const val MANAGED_BY = "endpointslice.kubernetes.io/managed-by"

  /** Where the slices of the Service [service] of [namespace] are listed, at [version]. */
  fun listPath(version: String, namespace: String, service: String): String =
    KubeClient.collection("/apis/$GROUP/$version", "endpointslices", namespace) + "?labelSelector=" + java.net.URLEncoder.encode("$SERVICE_LABEL=$service", "UTF-8")

  /** One endpoint of a slice as the API defines its conditions: a missing ready or serving means true, a missing terminating false. */
  private data class Point(val json: JsonElement, val ready: Boolean, val serving: Boolean, val terminating: Boolean)

  private fun points(slice: JsonElement): List<Point> =
    slice.list("endpoints").map { e ->
      val ready = e.at("conditions", "ready")?.text() != "false"
      Point(e, ready, e.at("conditions", "serving")?.text()?.let { it != "false" } ?: ready, e.at("conditions", "terminating")?.text() == "true")
    }

  /**
   * An EndpointSlice: how many of its endpoints are ready, its Service, address type and ports,
   * and each endpoint with its state in words, its pod, node, zone and hints. A ready endpoint
   * says nothing of its state; one that is not ready, or terminating, needs a look.
   */
  fun page(obj: JsonObject): KindPage {
    val ns = obj.at("metadata", "namespace")?.text()
    val service = obj.at("metadata", "labels", SERVICE_LABEL)?.text()
    val points = points(obj)
    val ready = points.count { it.ready }
    val terminating = points.count { it.terminating }
    val entries =
      points.map { p ->
        val e = p.json
        val addresses = e.list("addresses").mapNotNull { it.text() }
        val pod = e.at("targetRef")?.takeIf { it.at("kind")?.text() == "Pod" }?.at("name")?.text()
        val state =
          when {
            p.terminating && p.serving -> txt(R.string.endpoint_terminating_serving)
            p.terminating -> txt(R.string.endpoint_terminating)
            !p.ready -> txt(R.string.endpoint_not_ready)
            else -> null
          }
        val hints =
          (e.list("hints", "forZones").mapNotNull { it.at("name")?.text() }.map { txt(R.string.endpoint_hint_zone, it) } +
            e.list("hints", "forNodes").mapNotNull { it.at("name")?.text() }.map { txt(R.string.endpoint_hint_node, it) })
        Entry(
          pod ?: addresses.firstOrNull().orEmpty(),
          listOfNotNull(raw(addresses.joinToString()).takeIf { pod != null && addresses.isNotEmpty() }, state).takeIf { it.isNotEmpty() }?.joined(" · "),
          ok = p.ready.takeIf { it },
          target = pod?.let { Ref("Pod", e.at("targetRef", "namespace")?.text() ?: ns, it) },
          facts =
            listOfNotNull(
              e.at("nodeName")?.text()?.let { row(R.string.label_node, it) },
              e.at("zone")?.text()?.let { row(R.string.label_zone, it) },
              hints.takeIf { it.isNotEmpty() }?.let { row(R.string.label_hints, it.joined(", ")) },
            ),
          warn = !p.ready,
        )
      }
    val ports =
      obj.list("ports").map { p ->
        val on = listOfNotNull(p.at("port")?.text() ?: "*", p.at("protocol")?.text() ?: "TCP").joinToString("/") + p.at("appProtocol")?.text()?.let { " · $it" }.orEmpty()
        (p.at("name")?.text()?.takeIf { it.isNotEmpty() }?.let { txt(R.string.label_port_named, it) } ?: txt(R.string.label_port)) to raw(on)
      }
    return KindPage(
      listOfNotNull(stat("$ready/${points.size}", R.string.stat_ready, ready < points.size), terminating.takeIf { it > 0 }?.let { stat("$it", R.string.stat_terminating, true) }),
      listOfNotNull(obj.at("addressType")?.text()?.let { row(R.string.label_address_type, it) }) + ports + listOfNotNull(obj.at("metadata", "labels", MANAGED_BY)?.text()?.let { row(R.string.label_managed_by, it) }),
      txt(R.string.object_endpoints),
      entries,
      headline = if (points.isEmpty()) txt(R.string.object_no_endpoint) else txt(R.string.object_endpoints_ready, ready, points.size),
      links = listOfNotNull(service?.let { txt(R.string.link_svc) to Ref("Service", ns, it) }),
    )
  }

  /** The rows of the slices of a Service, from their list: one per slice, with its address type and how many of its endpoints are ready. */
  fun rows(list: JsonObject): List<Entry> =
    list.list("items").map { s ->
      val points = points(s)
      val ready = points.count { it.ready }
      val name = s.at("metadata", "name")?.text().orEmpty()
      val detail: Txt = listOfNotNull(s.at("addressType")?.text()?.let(::raw), plural(R.plurals.endpoint_slice_ready, points.size, ready, points.size)).joined(" · ")
      Entry(name, detail, ok = (ready == points.size).takeIf { it }, target = Ref("EndpointSlice", s.at("metadata", "namespace")?.text(), name, GROUP), warn = ready < points.size)
    }

  private fun JsonElement?.list(vararg keys: String): List<JsonElement> = (this?.at(*keys) as? JsonArray).orEmpty()

  private fun JsonElement.at(vararg keys: String): JsonElement? {
    var current: JsonElement = this
    for (k in keys) current = (current as? JsonObject)?.get(k) ?: return null
    return current
  }

  private fun JsonElement.text(): String? = (this as? JsonPrimitive)?.contentOrNull
}
