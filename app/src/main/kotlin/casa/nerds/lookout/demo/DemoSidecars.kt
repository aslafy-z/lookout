package casa.nerds.lookout.demo

import java.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Containers the captured homelab lacks, for the log selector variants of issue #129: an
 * oauth2-proxy sidecar in each pod of `media/immich-server` (a Deployment of two pods), with its
 * access log, and the log of flannel's init container `install-config`.
 */
internal object DemoSidecars {
  private const val SIDECAR = "oauth2-proxy"
  private const val IMAGE = "quay.io/oauth2-proxy/oauth2-proxy:v7.7.1"

  fun add(root: JsonObject): JsonObject {
    val at = Instant.parse((root["capturedAt"] as JsonPrimitive).content)
    val lists = root["lists"] as JsonObject
    val pods = (lists["v1/pods"] as JsonArray).map { it as JsonObject }
    val sidecarPods = pods.filter { meta(it, "namespace") == "media" && meta(it, "name")?.startsWith("immich-server-") == true }.mapNotNull { meta(it, "name") }.toSet()
    val logs = (root["logs"] as JsonObject).toMutableMap()
    sidecarPods.forEachIndexed { i, pod -> logs["media/$pod/$SIDECAR"] = JsonPrimitive(proxyLog(at, i)) }
    for (pod in pods.filter { meta(it, "namespace") == "kube-system" && meta(it, "name")?.startsWith("kube-flannel-") == true }) {
      val ended = ((((pod["status"] as JsonObject)["initContainerStatuses"] as? JsonArray)?.firstOrNull() as? JsonObject)?.let { it["state"] as? JsonObject }?.get("terminated") as? JsonObject)?.get("finishedAt")?.let { (it as JsonPrimitive).content }
      val t = ended?.let(Instant::parse) ?: at.minusSeconds(600)
      logs["kube-system/${meta(pod, "name")}/install-config"] = JsonPrimitive("${t.minusMillis(400)} copying /flannel/cni-conf.json to /etc/cni/net.d/10-flannel.conflist\n${t.minusMillis(200)} copying /etc/kube-flannel/net-conf.json to /run/flannel/net-conf.json\n")
    }
    val newLists = lists.toMutableMap()
    newLists["v1/pods"] = JsonArray(pods.map { if (meta(it, "name") in sidecarPods) withSidecarPod(it) else it })
    for (key in listOf("apps/v1/deployments", "apps/v1/replicasets")) {
      val items = (lists[key] as? JsonArray)?.map { it as JsonObject } ?: continue
      newLists[key] = JsonArray(items.map { o -> if (meta(o, "namespace") == "media" && meta(o, "name")?.startsWith("immich-server") == true) withSidecarTemplate(o) else o })
    }
    val table = root["podTable"] as JsonObject
    val rows = (table["rows"] as JsonArray).map { r ->
      val row = r as JsonObject
      if ((row["name"] as? JsonPrimitive)?.content in sidecarPods) JsonObject(row + ("cells" to JsonArray((row["cells"] as JsonArray).mapIndexed { i, c -> if (i == 1) JsonPrimitive("2/2") else c }))) else row
    }
    return JsonObject(root + mapOf("lists" to JsonObject(newLists), "logs" to JsonObject(logs), "podTable" to JsonObject(table + ("rows" to JsonArray(rows)))))
  }

  private fun meta(o: JsonObject, field: String): String? = ((o["metadata"] as? JsonObject)?.get(field) as? JsonPrimitive)?.contentOrNull

  private val container: JsonObject =
    JsonObject(mapOf("name" to JsonPrimitive(SIDECAR), "image" to JsonPrimitive(IMAGE), "args" to JsonArray(listOf(JsonPrimitive("--upstream=http://127.0.0.1:2283"), JsonPrimitive("--http-address=0.0.0.0:4180"))), "ports" to JsonArray(listOf(JsonObject(mapOf("containerPort" to JsonPrimitive(4180), "protocol" to JsonPrimitive("TCP")))))))

  private fun withContainer(spec: JsonObject): JsonObject = JsonObject(spec + ("containers" to JsonArray((spec["containers"] as JsonArray) + container)))

  private fun withSidecarPod(pod: JsonObject): JsonObject {
    val status = pod["status"] as JsonObject
    val statuses = (status["containerStatuses"] as JsonArray).map { it as JsonObject }
    val main = statuses.first()
    val sidecar = JsonObject(main + mapOf("name" to JsonPrimitive(SIDECAR), "image" to JsonPrimitive(IMAGE), "containerID" to JsonPrimitive("containerd://" + "0".repeat(64))))
    return JsonObject(pod + mapOf("spec" to withContainer(pod["spec"] as JsonObject), "status" to JsonObject(status + ("containerStatuses" to JsonArray(statuses + sidecar)))))
  }

  private fun withSidecarTemplate(o: JsonObject): JsonObject {
    val spec = o["spec"] as JsonObject
    val template = spec["template"] as JsonObject
    return JsonObject(o + ("spec" to JsonObject(spec + ("template" to JsonObject(template + ("spec" to withContainer(template["spec"] as JsonObject)))))))
  }

  /** An access log of oauth2-proxy in front of Immich, a line every 9 s up to [at]. */
  private fun proxyLog(at: Instant, seed: Int): String {
    val paths = listOf("GET /api/server/ping" to 200, "GET /api/assets?page=2" to 200, "GET /api/timeline/buckets" to 200, "POST /api/assets" to 201, "GET /api/users/me" to 200, "GET /oauth2/auth" to 202, "GET /api/albums" to 200, "GET /api/search/metadata" to 499)
    val start = at.minusSeconds(9L * 70 + seed * 4L)
    return (0 until 70).joinToString("") { i ->
      val t = start.plusSeconds(9L * i).plusMillis(137L * ((i + seed) % 7))
      val (path, code) = paths[(i * 3 + seed) % paths.size]
      val ms = 3 + (i * 17 + seed * 5) % 140
      "$t 10.244.${3 + seed}.1:${40000 + i} - - immich.home.lan $path HTTP/1.1 \"Lookout\" $code ${ms}ms\n"
    }
  }
}
