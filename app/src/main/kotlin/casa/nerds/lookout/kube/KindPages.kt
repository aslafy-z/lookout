package casa.nerds.lookout.kube

import java.time.Duration
import java.time.Instant
import java.util.Base64
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** A big number of a kind page, like the tiles of Now. */
data class Stat(val value: String, val label: String, val warn: Boolean = false)

/** An object another one points at, to open it. */
data class Ref(val kind: String, val namespace: String?, val name: String)

/**
 * One line of a kind's own list: a container, a key, a rule, a job. [value] is shown under it
 * (a ConfigMap value), or kept hidden until asked for when [hidden] (a Secret value).
 */
data class Entry(val title: String, val detail: String? = null, val ok: Boolean? = null, val target: Ref? = null, val value: String? = null, val hidden: Boolean = false)

/** The designed top of an object's overview: what matters for its kind, read from its JSON. */
data class KindPage(val stats: List<Stat> = emptyList(), val rows: List<Pair<String, String>> = emptyList(), val listTitle: String? = null, val entries: List<Entry> = emptyList())

object KindPages {

  /** Deployment, StatefulSet, DaemonSet: replicas, how a rollout goes, and the containers. */
  fun workload(obj: JsonObject, kind: String): KindPage {
    val status = obj.at("status")
    val spec = obj.at("spec")
    val stats =
      if (kind == "DaemonSet") {
        val want = status.int("desiredNumberScheduled")
        listOf(
          Stat("${status.int("numberReady")}/$want", "ready", status.int("numberReady") < want),
          Stat("${status.int("updatedNumberScheduled")}", "up to date", status.int("updatedNumberScheduled") < want),
          Stat("${status.int("numberAvailable")}", "available", status.int("numberAvailable") < want),
        )
      } else {
        val want = spec.int("replicas", 1)
        listOf(
          Stat("${status.int("readyReplicas")}/$want", "ready", status.int("readyReplicas") < want),
          Stat("${status.int("updatedReplicas")}", "up to date", status.int("updatedReplicas") < want),
          Stat("${if (kind == "StatefulSet") status.int("currentReplicas") else status.int("availableReplicas")}", if (kind == "StatefulSet") "current" else "available"),
        )
      }
    val strategy = (spec?.at(if (kind == "Deployment") "strategy" else "updateStrategy")) as? JsonObject
    val type = strategy?.at("type")?.text() ?: "RollingUpdate"
    val rolling = strategy?.at("rollingUpdate")
    val how =
      listOfNotNull(
        type,
        rolling?.at("maxSurge")?.text()?.let { "max surge $it" },
        rolling?.at("maxUnavailable")?.text()?.let { "max unavailable $it" },
        rolling?.at("partition")?.text()?.takeIf { it != "0" }?.let { "partition $it" },
      ).joinToString(" · ")
    val rows =
      listOfNotNull(
        "Strategy" to how,
        obj.at("metadata", "annotations", "deployment.kubernetes.io/revision")?.text()?.let { "Revision" to it },
        spec?.at("serviceName")?.text()?.let { "Service" to it },
        status?.at("observedGeneration")?.text()?.takeIf { it != obj.at("metadata", "generation")?.text() }?.let { "Rollout" to "a new spec is not picked up yet" },
      )
    return KindPage(stats, rows, "Containers", containers(spec?.at("template", "spec")))
  }

  /** A Node: its capacity, what it runs on and where. [pods] is how many pods it runs, [failing] how many fail. */
  fun node(obj: JsonObject, pods: Int?, failing: Int?): KindPage {
    val alloc = obj.at("status", "allocatable")
    val info = obj.at("status", "nodeInfo")
    val ready = (obj.at("status", "conditions") as? JsonArray).orEmpty().any { it.at("type")?.text() == "Ready" && it.at("status")?.text() == "True" }
    val maxPods = alloc?.at("pods")?.text()
    val stats =
      listOfNotNull(
        Stat(if (ready) "Ready" else "NotReady", "kubelet", !ready),
        pods?.let { Stat(if (maxPods != null) "$it/$maxPods" else "$it", if ((failing ?: 0) > 0) "pods · $failing failing" else "pods", (failing ?: 0) > 0) },
        alloc?.at("cpu")?.text()?.let { Stat(cores(it), "CPU") },
        alloc?.at("memory")?.text()?.let { Stat(bytes(it), "memory") },
      )
    val labels = (obj.at("metadata", "labels") as? JsonObject).orEmpty()
    val roles = labels.keys.filter { it.startsWith("node-role.kubernetes.io/") }.map { it.substringAfter('/') }.ifEmpty { listOf("worker") }
    val addresses = (obj.at("status", "addresses") as? JsonArray).orEmpty().mapNotNull { a -> a.at("type")?.text()?.let { it to a.at("address")?.text().orEmpty() } }
    val taints = (obj.at("spec", "taints") as? JsonArray).orEmpty().map { t -> "${t.at("key")?.text()}${t.at("value")?.text()?.let { "=$it" }.orEmpty()}:${t.at("effect")?.text()}" }
    val rows =
      listOfNotNull(
        "Roles" to roles.joinToString(),
        labels["topology.kubernetes.io/zone"]?.text()?.let { "Zone" to it },
      ) + addresses.map { (type, address) -> type to address } +
        listOfNotNull(
          info?.at("osImage")?.text()?.let { "OS" to it },
          info?.at("kernelVersion")?.text()?.let { "Kernel" to it },
          info?.at("kubeletVersion")?.text()?.let { "Kubelet" to it },
          info?.at("containerRuntimeVersion")?.text()?.let { "Runtime" to it },
          taints.takeIf { it.isNotEmpty() }?.let { "Taints" to it.joinToString("\n") },
          (obj.at("spec", "unschedulable")?.text() == "true").takeIf { it }?.let { "Scheduling" to "cordoned" },
        )
    return KindPage(stats, rows)
  }

  /** A PersistentVolumeClaim, and the pods of its namespace that mount it. */
  fun pvc(obj: JsonObject, mountedBy: List<String>): KindPage {
    val phase = obj.at("status", "phase")?.text() ?: "Unknown"
    val stats =
      listOfNotNull(
        Stat(phase, "status", phase != "Bound"),
        obj.at("status", "capacity", "storage")?.text()?.let { Stat(it, "capacity") },
        Stat("${mountedBy.size}", if (mountedBy.size == 1) "pod mounts it" else "pods mount it"),
      )
    val rows =
      listOfNotNull(
        obj.at("spec", "resources", "requests", "storage")?.text()?.let { "Requested" to it },
        (obj.at("spec", "storageClassName")?.text()).let { "Storage class" to (it ?: "default") },
        (obj.at("spec", "accessModes") as? JsonArray)?.mapNotNull { it.text() }?.let { "Access" to it.joinToString() },
        obj.at("spec", "volumeMode")?.text()?.let { "Volume mode" to it },
        obj.at("spec", "volumeName")?.text()?.let { "Volume" to it },
      )
    val ns = obj.at("metadata", "namespace")?.text()
    return KindPage(stats, rows, "Mounted by", mountedBy.map { Entry(it, target = Ref("Pod", ns, it)) })
  }

  /** A ConfigMap: its keys, each unfolding to its value. */
  fun configMap(obj: JsonObject): KindPage {
    val data = (obj.at("data") as? JsonObject).orEmpty().mapValues { it.value.text().orEmpty() }
    val binary = (obj.at("binaryData") as? JsonObject).orEmpty().mapValues { decodedSize(it.value.text().orEmpty()) }
    val size = data.values.sumOf { it.toByteArray().size } + binary.values.sum()
    val entries =
      data.map { (k, v) -> Entry(k, "${v.toByteArray().size} B · ${v.lines().size} lines", value = v) } + binary.map { (k, n) -> Entry(k, "binary · $n B") }
    return KindPage(listOf(Stat("${entries.size}", "keys"), Stat(bytes(size.toString()), "size")), listTitle = "Keys", entries = entries)
  }

  /** A Secret: type and keys with their sizes; each value hidden until asked for. */
  fun secret(obj: JsonObject): KindPage {
    val data = (obj.at("data") as? JsonObject).orEmpty().mapValues { decode(it.value.text().orEmpty()) }
    val type = obj.at("type")?.text() ?: "Opaque"
    return KindPage(
      listOf(Stat("${data.size}", "keys"), Stat(type.substringAfterLast('/'), "type")),
      listTitle = "Keys",
      entries = data.map { (k, bytes) -> Entry(k, "${bytes.size} B", value = text(bytes), hidden = true) },
    )
  }

  private fun decode(base64: String): ByteArray = runCatching { Base64.getDecoder().decode(base64) }.getOrDefault(ByteArray(0))

  /** Bytes as text when they are text; binary values (a keystore) are given back as base64. */
  private fun text(bytes: ByteArray): String {
    val s = bytes.decodeToString()
    return if (s.any { it == '\uFFFD' || (it.isISOControl() && it !in "\n\r\t") }) Base64.getEncoder().encodeToString(bytes) else s
  }

  /** An Ingress: class, address, TLS hosts, and each host and path to its Service. */
  fun ingress(obj: JsonObject): KindPage {
    val ns = obj.at("metadata", "namespace")?.text()
    val address = (obj.at("status", "loadBalancer", "ingress") as? JsonArray).orEmpty().mapNotNull { it.at("ip")?.text() ?: it.at("hostname")?.text() }
    val tls = (obj.at("spec", "tls") as? JsonArray).orEmpty().flatMap { (it.at("hosts") as? JsonArray).orEmpty().mapNotNull { h -> h.text() } }
    val rows =
      listOfNotNull(
        (obj.at("spec", "ingressClassName")?.text() ?: obj.at("metadata", "annotations", "kubernetes.io/ingress.class")?.text())?.let { "Class" to it },
        address.takeIf { it.isNotEmpty() }?.let { "Address" to it.joinToString() },
        tls.takeIf { it.isNotEmpty() }?.let { "TLS" to it.joinToString() },
      )
    val entries =
      (obj.at("spec", "rules") as? JsonArray).orEmpty().flatMap { rule ->
        val host = rule.at("host")?.text() ?: "*"
        (rule.at("http", "paths") as? JsonArray).orEmpty().mapNotNull { p ->
          val svc = p.at("backend", "service") ?: return@mapNotNull null
          val name = svc.at("name")?.text() ?: return@mapNotNull null
          val port = svc.at("port", "number")?.text() ?: svc.at("port", "name")?.text()
          Entry("$host${p.at("path")?.text() ?: "/"}", "→ $name${port?.let { ":$it" }.orEmpty()}", target = Ref("Service", ns, name))
        }
      }
    return KindPage(listOf(Stat("${entries.size}", "routes"), Stat(if (tls.isEmpty()) "no" else "yes", "TLS")), rows, "Routes", entries)
  }

  /** A Gateway API HTTPRoute: hostnames, the gateways that took it, and each rule to its backends. */
  fun httpRoute(obj: JsonObject): KindPage {
    val ns = obj.at("metadata", "namespace")?.text()
    val hostnames = (obj.at("spec", "hostnames") as? JsonArray).orEmpty().mapNotNull { it.text() }
    val parents =
      (obj.at("status", "parents") as? JsonArray).orEmpty().map { p ->
        val name = p.at("parentRef", "name")?.text().orEmpty()
        val accepted = (p.at("conditions") as? JsonArray).orEmpty().firstOrNull { it.at("type")?.text() == "Accepted" }?.at("status")?.text()
        "$name: ${if (accepted == "True") "accepted" else "not accepted"}" to (accepted == "True")
      }
    val entries =
      (obj.at("spec", "rules") as? JsonArray).orEmpty().flatMap { rule ->
        val match = (rule.at("matches") as? JsonArray).orEmpty().joinToString(", ") { m -> listOfNotNull(m.at("method")?.text(), m.at("path", "value")?.text()).joinToString(" ") }.ifEmpty { "/" }
        (rule.at("backendRefs") as? JsonArray).orEmpty().mapNotNull { b ->
          val name = b.at("name")?.text() ?: return@mapNotNull null
          val kind = b.at("kind")?.text() ?: "Service"
          val weight = b.at("weight")?.text()?.let { " · weight $it" }.orEmpty()
          Entry(match, "→ $name${b.at("port")?.text()?.let { ":$it" }.orEmpty()}$weight", target = Ref(kind, b.at("namespace")?.text() ?: ns, name))
        }
      }
    return KindPage(
      listOf(Stat("${entries.size}", "backends"), Stat("${parents.count { it.second }}/${parents.size}", "gateways accepted", parents.any { !it.second })),
      listOfNotNull(hostnames.takeIf { it.isNotEmpty() }?.let { "Hostnames" to it.joinToString() }) + parents.map { "Gateway" to it.first },
      "Rules",
      entries,
    )
  }

  /** A CronJob: schedule, last runs, and its jobs (from [jobs], the Jobs it owns, newest first). */
  fun cronJob(obj: JsonObject, jobs: List<JsonObject>, now: Instant = Instant.now()): KindPage {
    val last = obj.at("status", "lastScheduleTime")?.text()?.let { runCatching { Instant.parse(it) }.getOrNull() }
    val ok = obj.at("status", "lastSuccessfulTime")?.text()?.let { runCatching { Instant.parse(it) }.getOrNull() }
    val suspended = obj.at("spec", "suspend")?.text() == "true"
    val stats =
      listOfNotNull(
        Stat(obj.at("spec", "schedule")?.text().orEmpty(), if (suspended) "suspended" else "schedule", suspended),
        Stat("${(obj.at("status", "active") as? JsonArray)?.size ?: 0}", "running"),
        last?.let { Stat("${ObjectFacts.age(Duration.between(it, now))} ago", "last run", ok == null || ok.isBefore(it)) },
      )
    val rows =
      listOfNotNull(
        ok?.let { "Last success" to "${ObjectFacts.age(Duration.between(it, now))} ago · $it" },
        obj.at("spec", "timeZone")?.text()?.let { "Time zone" to it },
        obj.at("spec", "concurrencyPolicy")?.text()?.let { "Concurrency" to it },
      )
    val ns = obj.at("metadata", "namespace")?.text()
    return KindPage(stats, rows, "Jobs", jobs.map { j -> jobEntry(j, ns) })
  }

  /** A Job: how its runs went and how long it took. */
  fun job(obj: JsonObject, now: Instant = Instant.now()): KindPage {
    val s = obj.at("status")
    val start = s?.at("startTime")?.text()?.let { runCatching { Instant.parse(it) }.getOrNull() }
    val end = s?.at("completionTime")?.text()?.let { runCatching { Instant.parse(it) }.getOrNull() }
    val stats =
      listOfNotNull(
        Stat("${s.int("succeeded")}/${obj.at("spec").int("completions", 1)}", "succeeded"),
        Stat("${s.int("failed")}", "failed", s.int("failed") > 0),
        Stat("${s.int("active")}", "running"),
        start?.let { Stat(ObjectFacts.age(Duration.between(it, end ?: now)), if (end != null) "took" else "running for") },
      )
    val rows =
      listOfNotNull(
        obj.at("spec", "parallelism")?.text()?.let { "Parallelism" to it },
        obj.at("spec", "backoffLimit")?.text()?.let { "Retries allowed" to it },
        start?.let { "Started" to it.toString() },
        end?.let { "Finished" to it.toString() },
      )
    return KindPage(stats, rows, "Containers", containers(obj.at("spec", "template", "spec")))
  }

  private fun jobEntry(j: JsonObject, ns: String?): Entry {
    val name = j.at("metadata", "name")?.text().orEmpty()
    val s = j.at("status")
    val state =
      when {
        s.int("active") > 0 -> "running"
        s.int("succeeded") > 0 -> "succeeded"
        s.int("failed") > 0 -> "failed"
        else -> "pending"
      }
    return Entry(name, state, ok = if (state == "running" || state == "pending") null else state == "succeeded", target = Ref("Job", ns, name))
  }

  private fun containers(podSpec: JsonElement?): List<Entry> =
    (podSpec?.at("containers") as? JsonArray).orEmpty().map { c ->
      val req = c.at("resources", "requests")
      val lim = c.at("resources", "limits")
      fun res(k: String) = listOfNotNull(req?.at(k)?.text(), lim?.at(k)?.text()?.let { "≤ $it" }).joinToString(" ").ifEmpty { null }
      val ports = (c.at("ports") as? JsonArray).orEmpty().mapNotNull { it.at("containerPort")?.text() }
      Entry(
        c.at("name")?.text().orEmpty(),
        listOfNotNull(
          c.at("image")?.text(),
          res("cpu")?.let { "cpu $it" },
          res("memory")?.let { "memory $it" },
          ports.takeIf { it.isNotEmpty() }?.let { "ports ${it.joinToString()}" },
        ).joinToString("\n"),
      )
    }

  /** Kubernetes quantities like 16323848Ki shown as GiB, MiB; anything else (500m) as it is. */
  fun bytes(q: String): String {
    val unit = UNITS.firstOrNull { q.endsWith(it.first) }
    val n = (if (unit != null) q.removeSuffix(unit.first) else q).toDoubleOrNull()?.times(unit?.second ?: 1L) ?: return q
    return when {
      n >= GIB -> "%.1f GiB".format(java.util.Locale.ROOT, n / GIB)
      n >= MIB -> "%.0f MiB".format(java.util.Locale.ROOT, n / MIB)
      n >= KIB -> "%.0f KiB".format(java.util.Locale.ROOT, n / KIB)
      else -> "${n.toLong()} B"
    }
  }

  /** A CPU quantity (11950m, 12) as cores. */
  fun cores(q: String): String {
    val n = if (q.endsWith("m")) q.removeSuffix("m").toDoubleOrNull()?.div(1000) else q.toDoubleOrNull()
    // Rounded to a tenth, written the same in every locale ("12 cores", "0.5 cores").
    return n?.let { Math.round(it * 10) / 10.0 }?.let { if (it % 1.0 == 0.0) "${it.toLong()} cores" else "%.1f cores".format(java.util.Locale.ROOT, it) } ?: q
  }

  private const val KIB = 1024L
  private const val MIB = KIB * 1024
  private const val GIB = MIB * 1024
  private val UNITS = listOf("Ki" to KIB, "Mi" to MIB, "Gi" to GIB, "Ti" to GIB * 1024)

  private fun decodedSize(base64: String): Int = runCatching { Base64.getDecoder().decode(base64).size }.getOrDefault(base64.length * 3 / 4)

  private fun JsonElement?.int(key: String, default: Int = 0): Int = (this?.at(key) as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: default

  private fun JsonElement.at(vararg keys: String): JsonElement? {
    var current: JsonElement = this
    for (k in keys) current = (current as? JsonObject)?.get(k) ?: return null
    return current
  }

  private fun JsonElement.text(): String? = (this as? JsonPrimitive)?.contentOrNull
}
