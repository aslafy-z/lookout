package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.plus
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import com.charleskorn.kaml.Yaml
import com.charleskorn.kaml.YamlList
import com.charleskorn.kaml.YamlMap
import com.charleskorn.kaml.YamlNode
import com.charleskorn.kaml.YamlScalar
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** How many nodes of a group (or of the cluster) are in each state, as Cluster Autoscaler counts them. */
data class CaCounts(
  val ready: Int = 0,
  val unready: Int = 0,
  val resourceUnready: Int = 0,
  val notStarted: Int = 0,
  val registered: Int = 0,
  val longUnregistered: Int = 0,
  val unregistered: Int = 0,
  val beingDeleted: Int = 0,
)

/**
 * The state of the cluster or of one node group: its [health] (Healthy, Unhealthy), what scale-up
 * is doing ([scaleUp]: NoActivity, InProgress, Backoff...) with the cloud's error when it backs
 * off, what scale-down is doing with its [candidates], and for a group its target and its size
 * range. Times are when each state began; null where the status does not say.
 */
data class CaGroup(
  val name: String,
  val health: String?,
  val healthSince: Instant?,
  val counts: CaCounts,
  val scaleUp: String?,
  val scaleUpSince: Instant?,
  val scaleDown: String?,
  val scaleDownSince: Instant?,
  val candidates: Int,
  val target: Int? = null,
  val min: Int? = null,
  val max: Int? = null,
  val backoffCode: String? = null,
  val backoffMessage: String? = null,
  val probed: Instant? = null,
) {
  val backoff: Boolean
    get() = scaleUp == "Backoff"
}

/** What Cluster Autoscaler wrote in its status ConfigMap, whichever of its two formats. [state] is Running or Initializing; null in the older format, which does not say. */
data class CaStatus(val written: Instant?, val state: String?, val message: String?, val cluster: CaGroup, val groups: List<CaGroup>)

/**
 * Cluster Autoscaler: the status it publishes in the ConfigMap `cluster-autoscaler-status`
 * (a readable text up to 1.29, YAML since 1.30), the page Lookout draws of it, what Now takes
 * from it, and what it says on the pods it could or could not make room for.
 */
object ClusterAutoscaler {
  const val STATUS = "cluster-autoscaler-status"

  /** The annotation Cluster Autoscaler writes the time of every update of its status to. */
  const val UPDATED = "cluster-autoscaler.kubernetes.io/last-updated"

  /** It writes its status every loop (10 s by default): silent this long, it does not run. */
  val SILENT: Duration = Duration.ofMinutes(10)

  /** How Go writes a time: `2024-03-01 10:00:05.123456789 +0000 UTC`, with a monotonic reading after it at times. */
  private val GO_TIME = Regex("""(\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2})(\.\d+)? ([+-]\d{4})""")

  /** A time as Go or the API server writes it; null when it reads as neither. */
  fun time(text: String?): Instant? {
    if (text.isNullOrBlank()) return null
    runCatching { Instant.parse(text.trim()) }.getOrNull()?.let { return it }
    val m = GO_TIME.find(text) ?: return null
    val local = LocalDateTime.parse(m.groupValues[1], DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"))
    val nanos = m.groupValues[2].takeIf { it.isNotEmpty() }?.drop(1)?.padEnd(9, '0')?.take(9)?.toLong() ?: 0
    // The zero time Go writes for a probe never made.
    if (local.year <= 1) return null
    return local.toInstant(ZoneOffset.of(m.groupValues[3])).plusNanos(nanos)
  }

  /** The status held by the ConfigMap [cm], in either format; null when it holds none Lookout reads. */
  fun status(cm: JsonObject): CaStatus? {
    val text = (cm.at("data", "status") as? JsonPrimitive)?.contentOrNull ?: return null
    return if (text.trimStart().startsWith("Cluster-autoscaler status at")) readable(text) else structured(text)
  }

  /** When [cm] was last written: its annotation, else what its status says. */
  fun written(cm: JsonObject, status: CaStatus?): Instant? = time((cm.at("metadata", "annotations", UPDATED) as? JsonPrimitive)?.contentOrNull) ?: status?.written

  // The YAML of 1.30 and later

  private fun structured(text: String): CaStatus? {
    val root = runCatching { Yaml.default.parseToYamlNode(text) }.getOrNull() as? YamlMap ?: return null
    val doc = root.json() as? JsonObject ?: return null
    val wide = doc.at("clusterWide") ?: return null
    return CaStatus(
      time(doc.at("time").str()),
      doc.at("autoscalerStatus").str(),
      doc.at("message").str()?.ifEmpty { null },
      group("", wide),
      (doc.at("nodeGroups") as? kotlinx.serialization.json.JsonArray).orEmpty().map { group(it.at("name").str().orEmpty(), it) },
    )
  }

  private fun group(name: String, g: JsonElement): CaGroup {
    val health = g.at("health")
    val counts = health?.at("nodeCounts")
    val registered = counts?.at("registered")
    return CaGroup(
      name = name,
      health = health?.at("status").str(),
      healthSince = time(health?.at("lastTransitionTime").str()),
      counts =
        CaCounts(
          ready = registered?.at("ready").int(),
          unready = registered?.at("unready")?.at("total").int(),
          resourceUnready = registered?.at("unready")?.at("resourceUnready").int(),
          notStarted = registered?.at("notStarted").int(),
          registered = registered?.at("total").int(),
          longUnregistered = counts?.at("longUnregistered").int(),
          unregistered = counts?.at("unregistered").int(),
          beingDeleted = registered?.at("beingDeleted").int(),
        ),
      scaleUp = g.at("scaleUp")?.at("status").str(),
      scaleUpSince = time(g.at("scaleUp")?.at("lastTransitionTime").str()),
      scaleDown = g.at("scaleDown")?.at("status").str(),
      scaleDownSince = time(g.at("scaleDown")?.at("lastTransitionTime").str()),
      candidates = g.at("scaleDown")?.at("candidates").int(),
      target = health?.at("cloudProviderTarget")?.str()?.toIntOrNull(),
      min = health?.at("minSize")?.str()?.toIntOrNull(),
      max = health?.at("maxSize")?.str()?.toIntOrNull(),
      backoffCode = g.at("scaleUp")?.at("backoffInfo")?.at("errorCode").str()?.ifEmpty { null },
      backoffMessage = g.at("scaleUp")?.at("backoffInfo")?.at("errorMessage").str()?.ifEmpty { null },
      probed = time(health?.at("lastProbeTime").str()),
    )
  }

  // The readable text of 1.29 and earlier

  private val CONDITION = Regex("""^\s*(Health|ScaleUp|ScaleDown):\s+(\S+)(?: \((.*)\))?\s*$""")
  private val TRANSITION = Regex("""^\s*LastTransitionTime:\s*(.*)$""")
  private val PROBE = Regex("""^\s*LastProbeTime:\s*(.*)$""")
  private val NAME = Regex("""^\s*Name:\s+(.*)$""")
  private val COUNT = Regex("""(\w+)=(\d+)""")

  /**
   * The text Cluster Autoscaler wrote up to 1.29: a header with the time, `Cluster-wide:` and
   * `NodeGroups:`, each with a Health, ScaleUp and ScaleDown line (`Health: Healthy (ready=3
   * unready=0 ...)`) followed by its probe and transition times.
   */
  private fun readable(text: String): CaStatus? {
    val lines = text.lines()
    val written = time(lines.firstOrNull()?.substringAfter("status at", ""))
    class Building(val name: String) {
      val fields = HashMap<String, Triple<String, String, Instant?>>()
      var probed: Instant? = null
      var last: String? = null
    }
    val groups = mutableListOf<Building>()
    var current: Building? = null
    var cluster: Building? = null
    for (line in lines.drop(1)) {
      when {
        line.startsWith("Cluster-wide:") -> current = Building("").also { cluster = it }
        line.startsWith("NodeGroups:") -> current = null
        NAME.matches(line) -> current = Building(NAME.find(line)!!.groupValues[1].trim()).also { groups += it }
        CONDITION.matches(line) -> {
          val m = CONDITION.find(line)!!
          current?.let { b ->
            b.fields[m.groupValues[1]] = Triple(m.groupValues[2], m.groupValues[3], null)
            b.last = m.groupValues[1]
          }
        }
        TRANSITION.matches(line) ->
          current?.let { b -> b.last?.let { k -> b.fields[k]?.let { f -> b.fields[k] = f.copy(third = time(TRANSITION.find(line)!!.groupValues[1])) } } }
        PROBE.matches(line) -> current?.let { b -> if (b.last == "Health") b.probed = time(PROBE.find(line)!!.groupValues[1]) }
      }
    }
    fun built(b: Building): CaGroup {
      val health = b.fields["Health"]
      val n = health?.second.orEmpty().let { COUNT.findAll(it).associate { m -> m.groupValues[1] to m.groupValues[2].toInt() } }
      val down = b.fields["ScaleDown"]
      return CaGroup(
        name = b.name,
        health = health?.first?.takeIf { it != "<unknown>" },
        healthSince = health?.third,
        counts = CaCounts(n["ready"] ?: 0, n["unready"] ?: 0, n["resourceUnready"] ?: 0, n["notStarted"] ?: 0, n["registered"] ?: 0, n["longUnregistered"] ?: 0),
        scaleUp = b.fields["ScaleUp"]?.first,
        scaleUpSince = b.fields["ScaleUp"]?.third,
        scaleDown = down?.first,
        scaleDownSince = down?.third,
        candidates = down?.second?.let { COUNT.find(it)?.groupValues?.get(2)?.toIntOrNull() } ?: 0,
        target = n["cloudProviderTarget"],
        min = n["minSize"],
        max = n["maxSize"],
        probed = b.probed,
      )
    }
    return CaStatus(written, null, null, built(cluster ?: return null), groups.map(::built))
  }

  // The page

  /**
   * The page of the status ConfigMap: whether Cluster Autoscaler is healthy and still writes,
   * its nodes in each state, what scale-up and scale-down are doing and since when, and each node
   * group against its size range, a group in backoff with the cloud's error. [deployment] is the
   * Deployment that runs it, found in the same namespace; null where it runs outside the cluster
   * (a managed control plane).
   */
  fun page(cm: JsonObject, status: CaStatus, deployment: String?, now: Instant = Instant.now()): KindPage {
    val ns = cm.at("metadata", "namespace").str()
    val written = written(cm, status)
    val silent = written != null && Duration.between(written, now) > SILENT
    val wide = status.cluster
    val c = wide.counts
    val backoff = status.groups.filter { it.backoff }
    val stats =
      listOfNotNull(
        stat("${c.ready}/${c.registered}", R.string.stat_nodes_ready, c.ready < c.registered),
        stat("${status.groups.size}", R.string.stat_node_groups),
        wide.scaleUp?.let { stat(it, R.string.stat_scale_up, it != "NoActivity" && it != "InProgress") },
        stat("${wide.candidates}", R.string.stat_scale_down_candidates),
      )
    val rows =
      listOfNotNull(
        written?.let { row(R.string.label_last_update, ObjectFacts.ago(it, now)) },
        status.state?.let { row(R.string.label_autoscaler, it) },
        wide.health?.let { row(R.string.label_health, state(it, wide.healthSince, now)) },
        row(R.string.label_nodes, nodes(c)),
        capacity(status.groups)?.let { (nodes, max) -> row(R.string.label_capacity, txt(R.string.ca_capacity, nodes, max)) },
        wide.scaleUp?.let { row(R.string.label_scale_up, state(it, wide.scaleUpSince, now)) },
        wide.scaleDown?.let { row(R.string.label_scale_down, listOfNotNull(state(it, wide.scaleDownSince, now), plural(R.plurals.ca_candidates, wide.candidates, wide.candidates).takeIf { wide.candidates > 0 }).joined(" · ")) },
        status.message?.let { row(R.string.label_message, it) },
      )
    val entries = status.groups.map { g -> groupEntry(g, now) }
    val headline =
      when {
        silent -> txt(R.string.ca_state_silent)
        status.state == "Initializing" -> txt(R.string.ca_state_initializing)
        wide.health == "Unhealthy" -> txt(R.string.ca_state_unhealthy)
        wide.health == "Healthy" -> txt(R.string.state_healthy)
        else -> txt(R.string.state_unknown)
      }
    val problem =
      when {
        silent -> txt(R.string.ca_silent, ObjectFacts.age(Duration.between(written, now)))
        wide.health == "Unhealthy" -> txt(R.string.ca_unhealthy, nodes(c))
        backoff.isNotEmpty() -> backoff.map { g -> raw(g.name + ": ") + backoffSaid(g) }.joined("\n")
        else -> null
      }
    return KindPage(
      stats,
      rows,
      txt(R.string.list_node_groups),
      entries,
      headline = headline,
      problem = problem,
      links = listOfNotNull(deployment?.takeIf { ns != null }?.let { txt(R.string.link_deployment) to Ref("Deployment", ns, it) }),
      health = PageHealth.WARN.takeIf { !silent && wide.health != "Unhealthy" && backoff.isNotEmpty() },
    )
  }

  /** A state and since when it holds. */
  private fun state(state: String, since: Instant?, now: Instant): Txt = listOfNotNull(raw(state), since?.let { txt(R.string.intg_since, ObjectFacts.ago(it, now)) }).joined(" · ")

  /** The nodes of [c] in words, the ready first and the other states only when there are some. */
  private fun nodes(c: CaCounts): Txt {
    if (c == CaCounts()) return txt(R.string.ca_no_node)
    return listOfNotNull(
      txt(R.string.ca_ready_of, c.ready, c.registered),
      c.unready.takeIf { it > 0 }?.let { txt(R.string.ca_unready, it) },
      c.resourceUnready.takeIf { it > 0 }?.let { txt(R.string.ca_resource_unready, it) },
      c.notStarted.takeIf { it > 0 }?.let { txt(R.string.ca_not_started, it) },
      c.longUnregistered.takeIf { it > 0 }?.let { txt(R.string.ca_long_unregistered, it) },
      c.beingDeleted.takeIf { it > 0 }?.let { txt(R.string.ca_being_deleted, it) },
    ).joined(" · ")
  }

  private fun backoffSaid(g: CaGroup): Txt =
    listOfNotNull(txt(R.string.ca_backoff), listOfNotNull(g.backoffCode, g.backoffMessage).joinToString(": ").ifEmpty { null }?.let(::raw)).joined(": ")

  /** A node group as a row: its nodes against its size range, a glyph for its health, amber while it backs off. */
  private fun groupEntry(g: CaGroup, now: Instant): Entry {
    val healthy = g.health != "Unhealthy"
    val size = if (g.min != null && g.max != null) txt(R.string.ca_size_range, g.target ?: g.counts.registered, g.min, g.max) else null
    val atMax = g.max != null && (g.target ?: g.counts.registered) >= g.max
    val lines = listOfNotNull(backoffSaid(g).takeIf { g.backoff }, g.scaleUp?.takeIf { it == "InProgress" }?.let { txt(R.string.ca_scaling_up) }, if (g.candidates > 0) plural(R.plurals.ca_candidates, g.candidates, g.candidates) else null)
    return Entry(
      g.name,
      (listOfNotNull(nodes(g.counts), size, txt(R.string.ca_at_max).takeIf { atMax }) + lines).joined(" · "),
      ok = if (!healthy) false else true,
      look = healthy && g.backoff,
      more =
        listOfNotNull(
          g.health?.let { row(R.string.label_health, state(it, g.healthSince, now)) },
          g.scaleUp?.let { row(R.string.label_scale_up, state(it, g.scaleUpSince, now)) },
          g.scaleDown?.let { row(R.string.label_scale_down, state(it, g.scaleDownSince, now)) },
        ),
    )
  }

  // What Now reads

  /**
   * What Now reads of Cluster Autoscaler: its [items], and for its tile its [state] in a word
   * (Healthy, Unhealthy, Initializing, Silent; null when the status does not say) and its node
   * [groups], of which [groupsOk] are healthy and not in backoff.
   */
  data class Read(val items: List<AttentionItem>, val state: String?, val groups: Int, val groupsOk: Int)

  /** The [Read] of the status [status] of [namespace], written at [written]. */
  fun read(namespace: String, status: CaStatus?, written: Instant?, now: Instant): Read {
    val silent = written != null && Duration.between(written, now) > SILENT
    val groups = status?.groups.orEmpty()
    val state =
      when {
        silent -> SILENT_STATE
        status == null -> null
        status.state == "Initializing" -> "Initializing"
        else -> status.cluster.health
      }
    return Read(items(namespace, status, written, now), state, groups.size, groups.count { it.health != "Unhealthy" && !it.backoff })
  }

  /** The nodes of [groups] and the sum of their maximums; null when a group has no maximum or they sum to none. */
  fun capacity(groups: List<CaGroup>): Pair<Int, Int>? {
    if (groups.isEmpty() || groups.any { it.max == null }) return null
    val max = groups.sumOf { it.max!! }.takeIf { it > 0 } ?: return null
    return groups.sumOf { it.counts.registered } to max
  }

  /** The state of an autoscaler whose status is not written any more. */
  const val SILENT_STATE = "Silent"

  /**
   * What the tile of Cluster Autoscaler shows: its node groups healthy and not in backoff of all,
   * else, with no group, its state in the words of its page.
   */
  fun tile(state: String?, groups: Int?, groupsOk: Int?): Txt? =
    when {
      groups != null && groupsOk != null && groups > 0 -> raw("$groupsOk/$groups")
      state == SILENT_STATE -> txt(R.string.ca_state_silent)
      state == "Healthy" -> txt(R.string.state_healthy)
      state == "Unhealthy" -> txt(R.string.ca_state_unhealthy)
      state == "Initializing" -> txt(R.string.ca_state_initializing)
      else -> null
    }

  /** What needs a person in [status], written at [written]: Cluster Autoscaler silent or unhealthy, and each node group that backs off. */
  fun items(namespace: String, status: CaStatus?, written: Instant?, now: Instant): List<AttentionItem> {
    if (written != null && Duration.between(written, now) > SILENT) return listOf(AttentionItem.ClusterAutoscaler(namespace, SILENT_STATE, null, written.toString()))
    status ?: return emptyList()
    val unhealthy = status.cluster.health == "Unhealthy"
    return listOfNotNull(
      AttentionItem.ClusterAutoscaler(namespace, "Unhealthy", nodesLine(status.cluster.counts), status.cluster.healthSince?.toString()).takeIf { unhealthy }
    ) + status.groups.filter { it.backoff }.map { AttentionItem.NodeGroupBackoff(namespace, it.name, it.backoffCode, it.backoffMessage) }
  }

  /** The nodes of [c] that are not ready, as data: what an item keeps of them. */
  private fun nodesLine(c: CaCounts): String =
    listOfNotNull("ready=${c.ready}/${c.registered}", "unready=${c.unready}".takeIf { c.unready > 0 }, "notStarted=${c.notStarted}".takeIf { c.notStarted > 0 }, "longUnregistered=${c.longUnregistered}".takeIf { c.longUnregistered > 0 }).joinToString(" ")

  // Reading JSON

  private fun YamlNode.json(): JsonElement =
    when (this) {
      is YamlMap -> JsonObject(entries.entries.associate { (k, v) -> k.content to v.json() })
      is YamlList -> kotlinx.serialization.json.JsonArray(items.map { it.json() })
      is YamlScalar -> JsonPrimitive(content)
      else -> JsonNull
    }

  private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull

  private fun JsonElement?.int(): Int = str()?.toIntOrNull() ?: 0

  private fun JsonElement.at(vararg keys: String): JsonElement? {
    var current: JsonElement = this
    for (k in keys) current = (current as? JsonObject)?.get(k) ?: return null
    return current
  }
}

/**
 * The namespaces whose ConfigMaps hold a Cluster Autoscaler status, by the name it writes it
 * under: listed across the cluster (one small object per match), else looked for in kube-system,
 * its default, where that list is refused.
 */
suspend fun KubeClient.autoscalerStatuses(): List<String> {
  val name = ClusterAutoscaler.STATUS
  return try {
    val list = raw("/api/v1/configmaps?fieldSelector=" + java.net.URLEncoder.encode("metadata.name=$name", "UTF-8"))
    (list["items"] as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { ((it as? JsonObject)?.get("metadata") as? JsonObject)?.get("namespace")?.let { n -> (n as? JsonPrimitive)?.contentOrNull } }.sorted()
  } catch (e: KubeApiException) {
    if (e.code != 403) throw e
    try {
      raw("/api/v1/namespaces/kube-system/configmaps/$name")
      listOf("kube-system")
    } catch (missing: KubeApiException) {
      if (missing.code == 403 || missing.code == 404) emptyList() else throw missing
    }
  }
}
