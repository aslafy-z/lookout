package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * A HorizontalPodAutoscaler [name] that sets the replica count of a workload, between [min] and
 * [max]. [floor] is the least its minimum may be: 0 for one that scales on something other than its
 * pods, which Kubernetes takes since 1.37. [made] says that an operator (KEDA) made it, and wakes
 * the workload from 0 by itself.
 */
data class AutoscalerHold(val name: String, val min: Int, val max: Int, val floor: Int = 1, val made: Boolean = false) {
  /** Whether it stops once its workload is set to [count] by hand: at 0 it waits for somebody to raise it. */
  fun stopsAt(count: Int): Boolean = count == 0 && !made
}

/**
 * One metric an autoscaler scales on: its [name] as the cluster names it, where it is read
 * ([of]: per pod, a container, another object, outside the cluster; null for the pods' share of
 * a resource), its [target], and its [current] value, null while it is not read. [over] says the
 * current value is past the target, which asks for more replicas.
 */
data class AutoscalerMetric(val name: String, val of: Txt?, val current: String?, val target: String, val over: Boolean)

/** HorizontalPodAutoscalers: their page, and which one sets the replicas of a workload. */
object Autoscalers {

  /** The autoscaler of [hpas], the ones of a namespace, whose target is the [kind] named [name]. */
  fun targeting(hpas: List<JsonObject>, kind: String, name: String): JsonObject? =
    hpas.firstOrNull { it.at("spec", "scaleTargetRef", "kind")?.text() == kind && it.at("spec", "scaleTargetRef", "name")?.text() == name }

  fun hold(hpa: JsonObject): AutoscalerHold =
    AutoscalerHold(
      hpa.at("metadata", "name")?.text().orEmpty(),
      hpa.at("spec").int("minReplicas", 1),
      hpa.at("spec").int("maxReplicas", 1),
      floor = if (hpa.list("spec", "metrics").any { it.text("type") in WITHOUT_PODS }) 0 else 1,
      made = ObjectFacts.controller(hpa) != null,
    )

  /** The types of a metric that is there while no pod runs. */
  private val WITHOUT_PODS = setOf("Object", "External")

  /** The workload [hpa] scales, to open it; null when it names none. A built-in kind is named without its group, as every page names it. */
  fun target(hpa: JsonObject): Ref? {
    val ref = hpa.at("spec", "scaleTargetRef") ?: return null
    val kind = ref.at("kind")?.text() ?: return null
    val group = ref.at("apiVersion")?.text()?.takeIf { '/' in it }?.substringBefore('/')?.takeIf { it != ResourceTypes.forKind(kind)?.group }
    return Ref(kind, hpa.at("metadata", "namespace")?.text(), ref.at("name")?.text() ?: return null, group)
  }

  /**
   * The metrics of [hpa], each with its current value. The status lists them in the order of
   * the spec, with an empty entry for one it could not read; one is matched by its kind and name
   * when the order does not hold.
   */
  fun metrics(hpa: JsonObject): List<AutoscalerMetric> {
    val read = (hpa.at("status", "currentMetrics") as? JsonArray).orEmpty()
    return (hpa.at("spec", "metrics") as? JsonArray).orEmpty().mapIndexedNotNull { i, m ->
      val type = m.at("type")?.text() ?: return@mapIndexedNotNull null
      val field = FIELDS[type] ?: return@mapIndexedNotNull null
      val body = m.at(field) ?: return@mapIndexedNotNull null
      val name = nameOf(body, type) ?: return@mapIndexedNotNull null
      val target = body.at("target")
      val kind = target?.at("type")?.text()
      val current = (read.getOrNull(i)?.takeIf { same(it, type, field, name) } ?: read.firstOrNull { same(it, type, field, name) })?.at(field, "current")
      val (want, now) =
        when (kind) {
          "Utilization" -> target.at("averageUtilization")?.text()?.let { "$it %" } to current?.at("averageUtilization")?.text()?.let { "$it %" }
          "AverageValue" -> target.at("averageValue")?.text() to current?.at("averageValue")?.text()
          else -> target?.at("value")?.text() to current?.at("value")?.text()
        }
      val of =
        when (type) {
          "Pods" -> txt(R.string.hpa_metric_per_pod)
          "ContainerResource" -> body.at("container")?.text()?.let { txt(R.string.hpa_metric_container, it) }
          "Object" -> body.at("describedObject")?.let { o -> raw(listOfNotNull(o.at("kind")?.text(), o.at("name")?.text()).joinToString(" ")) }
          "External" -> txt(R.string.hpa_metric_external)
          else -> null
        }
      val wanted = want ?: return@mapIndexedNotNull null
      val over = now != null && (quantity(now.removeSuffix(" %")) ?: 0.0) > (quantity(wanted.removeSuffix(" %")) ?: Double.MAX_VALUE)
      AutoscalerMetric(name, of, now, wanted, over)
    }
  }

  /**
   * The page of [hpa]: how many replicas it holds, its range, its metrics against their targets,
   * whether it is held at an end of its range, its last scale and how it may move. The [events]
   * about it tell when it goes back and forth. At its maximum
   * while it asks for more ([held]) the headline needs a look, as do the metrics that ask: it cannot
   * add the replicas it wants.
   */
  fun page(hpa: JsonObject, now: Instant = Instant.now(), events: List<KubeEvent> = emptyList()): KindPage {
    val spec = hpa.at("spec")
    val status = hpa.at("status")
    val min = spec.int("minReplicas", 1)
    val max = spec.int("maxReplicas", 1)
    val current = status.int("currentReplicas")
    val conditions = (status?.at("conditions") as? JsonArray).orEmpty().associateBy { it.at("type")?.text() }
    val active = conditions["ScalingActive"]
    val limited = conditions["ScalingLimited"]
    val metrics = metrics(hpa)
    val state = state(hpa, metrics)
    val stats =
      listOfNotNull(
        // Any other headline says the count.
        stat("$current", R.string.stat_current).takeIf { stop(hpa)?.unread == false },
        stat("$min", R.string.stat_min),
        stat("$max", R.string.stat_max, state.held),
      )
    val rows =
      listOfNotNull(
        // The headline says that it cannot scale, that its metrics are not read or that it is at its maximum.
        row(R.string.label_metrics, txt(R.string.word_pending)).takeIf { active == null },
        limited?.takeIf { it.at("status")?.text() == "True" && current < max }?.let {
          row(R.string.label_range, txt(if (it.at("reason")?.text() == "TooFewReplicas") R.string.hpa_held_at_min else R.string.hpa_held_at_max))
        },
        status?.at("lastScaleTime")?.text()?.let { t -> runCatching { Instant.parse(t) }.getOrNull()?.let { row(R.string.label_last_scale, ObjectFacts.ago(it, now)) } },
        backAndForth(events, now)?.let { row(R.string.label_hpa_moves, it) },
        behavior(spec?.at("behavior", "scaleUp"))?.let { row(R.string.label_scale_up, it) },
        behavior(spec?.at("behavior", "scaleDown"), waits = true)?.let { row(R.string.label_scale_down, it) },
      )
    val entries = metrics.map { m -> Entry(m.name, joined(" · ", txt(R.string.hpa_metric_of, m.current?.let(::raw) ?: txt(R.string.hpa_metric_unknown), m.target), m.of), look = state.held && m.over) }
    val said = stop(hpa)?.let { words(it.condition) }
    val links = listOfNotNull(target(hpa)?.let { raw(it.kind.lowercase()) to it }) + said?.let { AutoscalerWords.links(it, hpa.text("metadata", "namespace"), hpa.text("metadata", "name").orEmpty()) }.orEmpty()
    return KindPage(stats, rows, txt(R.string.list_metrics), entries, state.headline, state.problem, links, health = PageHealth.WARN.takeIf { state.held }, found = state.why)
  }

  /**
   * What [hpa] says of itself, the one place its words are decided: its page's headline and
   * problem line, what that comes to in plain words ([why], null when Lookout does not know it),
   * and the line of its row on the page of the workload it scales, which adds the
   * range and the metric its own page shows under its headline. [trouble]: it
   * cannot scale, its metrics are not read, or it is held at its maximum while it asks for more;
   * [held] is the last alone, the look of its page (the other two have a problem line). [off]: it
   * waits for its workload to leave 0 replicas.
   */
  data class State(val headline: Txt, val problem: Txt?, val trouble: Boolean, val held: Boolean, val line: Txt, val why: Txt? = null, val off: Boolean = false)

  /** The row of [hpa] on the page of the workload it scales: its state in a line, amber when in [State.trouble], opening its page. */
  fun row(hpa: JsonObject): Entry {
    val name = hpa.at("metadata", "name")?.text().orEmpty()
    val state = state(hpa)
    return Entry(name, txt(R.string.guard_row, txt(R.string.guard_autoscaler), state.line), ok = true.takeUnless { state.trouble }, look = state.trouble, target = Ref("HorizontalPodAutoscaler", hpa.at("metadata", "namespace")?.text(), name))
  }

  fun state(hpa: JsonObject, metrics: List<AutoscalerMetric> = metrics(hpa)): State {
    val status = hpa.at("status")
    val min = hpa.at("spec").int("minReplicas", 1)
    val max = hpa.at("spec").int("maxReplicas", 1)
    val current = status.int("currentReplicas")
    val desired = status.int("desiredReplicas")
    val stop = stop(hpa)
    val off = condition(hpa, "ScalingActive")?.text("reason") == DISABLED
    val held = held(hpa)
    val headline =
      when {
        stop?.unread == false -> txt(R.string.hpa_cannot_scale)
        off -> txt(R.string.hpa_off)
        stop != null -> plural(R.plurals.hpa_metrics_unread, current, current)
        // A wish of 0 counts where the range allows it: a status without one reads as 0 too.
        desired != current && (desired > 0 || min == 0) -> txt(R.string.hpa_scaling, current, desired)
        current >= max -> txt(R.string.hpa_at_its_max)
        else -> plural(R.plurals.hpa_steady, current, current)
      }
    val trouble = stop != null || held
    val said = stop?.let { words(it.condition) }
    val why = said?.let(AutoscalerWords::of)
    val line =
      when {
        stop != null || off -> listOfNotNull(headline, why).joined(" · ")
        held -> metrics.firstOrNull { it.over }?.let { txt(R.string.hpa_at_max_over, current, max, shortName(it.name), it.current.orEmpty(), it.target) } ?: txt(R.string.hpa_at_max, current, max)
        else -> plural(R.plurals.hpa_row_sets, current, current, min, max)
      }
    return State(headline, said?.let(::raw), trouble, held, line, why, off)
  }

  private val NEW_SIZE = Regex("New size: ([0-9]{1,6})")

  /** Fewer changes of the count than this are an autoscaler at work. */
  private const val MANY_SCALES = 6

  /**
   * How often, over how long and between which counts the [events] about an autoscaler say that it
   * scaled, when it goes back and forth: [MANY_SCALES] times or more, four an hour at least, and
   * over twice as often as there are counts it set: a load that rises then falls sets each one
   * twice. Null when it follows its load, or stopped an hour ago.
   */
  private fun backAndForth(events: List<KubeEvent>, now: Instant): Txt? {
    val scales = events.filter { it.reason == "SuccessfulRescale" }.mapNotNull { e -> NEW_SIZE.find(e.message.orEmpty())?.let { it.groupValues[1].toInt() to e } }
    val sizes = scales.mapTo(sortedSetOf()) { it.first }
    val times = scales.sumOf { it.second.occurrences }
    val first = scales.mapNotNull { it.second.firstSeen }.minOrNull() ?: return null
    val last = scales.mapNotNull { it.second.lastSeen }.maxOrNull() ?: return null
    val over = Duration.between(first, last)
    if (times < MANY_SCALES || sizes.size < 2 || times <= 2 * sizes.size || over > Duration.ofMinutes(15L * times) || Duration.between(last, now) > Duration.ofHours(1)) return null
    return plural(R.plurals.hpa_moves, times, times, ObjectFacts.age(over), sizes.first(), sizes.last())
  }

  /**
   * How one direction of a behavior lets the count move: how long it waits on a lower or higher
   * wish, then how much it moves per period, the most or the least of several policies. One that
   * [waits] by default says when it is set not to.
   */
  private fun behavior(rules: JsonElement?, waits: Boolean = false): Txt? {
    if (rules !is JsonObject) return null
    val select = rules.at("selectPolicy")?.text()
    if (select == "Disabled") return txt(R.string.hpa_behavior_off)
    val window =
      rules.at("stabilizationWindowSeconds")?.text()?.toLongOrNull()?.let {
        if (it > 0) txt(R.string.hpa_behavior_window, ObjectFacts.age(Duration.ofSeconds(it))) else txt(R.string.hpa_behavior_at_once).takeIf { waits }
      }
    val policies =
      (rules.at("policies") as? JsonArray).orEmpty().mapNotNull { p ->
        val value = p.at("value")?.text()?.toIntOrNull() ?: return@mapNotNull null
        val period = ObjectFacts.age(Duration.ofSeconds(p.at("periodSeconds")?.text()?.toLongOrNull() ?: return@mapNotNull null))
        if (p.at("type")?.text() == "Percent") txt(R.string.hpa_policy_percent, value, period) else plural(R.plurals.hpa_policy_pods, value, value, period)
      }
    val moves =
      when {
        policies.isEmpty() -> null
        policies.size == 1 -> policies.single()
        else -> txt(if (select == "Min") R.string.hpa_policy_least else R.string.hpa_policy_most, policies.joined(", "))
      }
    return joined(" · ", window, moves)
  }

  /** Why ScalingActive is False while the workload is at 0 replicas: the autoscaler waits for a count above it. */
  const val DISABLED = "ScalingDisabled"

  /** Why an autoscaler sets no replicas: the [condition] that says so, and whether its metrics are not read ([unread]) or it cannot scale. */
  class Stop(val condition: JsonElement, val unread: Boolean)

  /** What stops [hpa]; null while it works, and while its workload is at 0 replicas, as that is asked for. */
  fun stop(hpa: JsonObject): Stop? =
    condition(hpa, "AbleToScale")?.takeIf { it.text("status") == "False" }?.let { Stop(it, unread = false) }
      ?: condition(hpa, "ScalingActive")?.takeIf { it.text("status") == "False" && it.text("reason") != DISABLED }?.let { Stop(it, unread = true) }

  /**
   * Whether [hpa] is at its maximum and asks for more. The controller's word counts, not the metric: it
   * lets one go some way past its target (a tenth by default) before it asks for a replica.
   */
  fun held(hpa: JsonObject): Boolean =
    stop(hpa) == null &&
      hpa.at("status").int("currentReplicas") >= hpa.at("spec").int("maxReplicas", 1) &&
      condition(hpa, "ScalingLimited").let { it.text("status") == "True" && it.text("reason") == "TooManyReplicas" }

  /**
   * Since when [hpa] is [held]; null while it is not. The condition keeps its time when only its reason
   * changes, as from its minimum to its maximum in one peak: the scale that reached the maximum is then later.
   */
  fun heldSince(hpa: JsonObject): Instant? =
    if (!held(hpa)) null
    else listOfNotNull(condition(hpa, "ScalingLimited").text("lastTransitionTime"), hpa.text("status", "lastScaleTime")).mapNotNull { runCatching { Instant.parse(it) }.getOrNull() }.maxOrNull()

  /** The metric of [hpa] past its target, as "CPU 92 % / 70 %"; null when none is. */
  fun asking(hpa: JsonObject): String? = metrics(hpa).firstOrNull { it.over }?.let { "${shortName(it.name)} ${it.current} / ${it.target}" }

  /** What [condition] says, "Reason: message"; null when it says nothing. */
  fun words(condition: JsonElement): String? = listOfNotNull(condition.text("reason"), condition.text("message")?.ifEmpty { null }).joinToString(": ").ifEmpty { null }

  private fun condition(hpa: JsonObject, type: String): JsonElement? = hpa.list("status", "conditions").lastOrNull { it.text("type") == type }

  /** A resource as people write it in a sentence: CPU in capitals, any other name as it is. */
  internal fun shortName(name: String): String = if (name == "cpu") "CPU" else name

  private fun nameOf(body: JsonElement, type: String): String? = (if (type == "Resource" || type == "ContainerResource") body.at("name") else body.at("metric", "name"))?.text()

  private fun same(read: JsonElement, type: String, field: String, name: String): Boolean = read.at("type")?.text() == type && read.at(field)?.let { nameOf(it, type) } == name

  private val FIELDS = mapOf("Resource" to "resource", "ContainerResource" to "containerResource", "Pods" to "pods", "Object" to "object", "External" to "external")
}

/**
 * The pod [p] in a list of a page: its phase or its problem, green once all its containers are
 * ready or it ended well, amber when no node takes it, and with no verdict while it starts or stops.
 */
internal fun podEntry(p: KubePod): Entry {
  val statuses = p.status.containerStatuses
  val ok =
    when {
      p.problem != null -> false
      p.status.phase == "Succeeded" -> true
      p.status.phase == "Running" && p.metadata.deletionTimestamp == null && statuses.isNotEmpty() && statuses.all { it.ready || it.completed } && !p.heldOut -> true
      else -> null
    }
  return Entry(p.metadata.name, raw(p.problem ?: p.status.phase.orEmpty()), ok = ok, target = Ref("Pod", p.metadata.namespace, p.metadata.name), look = p.isUnschedulable)
}

/** PodDisruptionBudgets: their page, and which ones cover the pods of a workload. */
object Budgets {

  /** The budgets of [pdbs], the ones of a namespace, whose selector picks pods with [podLabels]. */
  fun covering(pdbs: List<JsonObject>, podLabels: Map<String, String>): List<JsonObject> = pdbs.filter { podLabels.isNotEmpty() && LabelSelectors.matches(it.at("spec", "selector"), podLabels) }

  /** Whether [pdb] lets no pod go now while it covers some: a drain or an eviction of them waits. */
  fun blocks(pdb: JsonObject): Boolean = pdb.at("status").int("expectedPods") > 0 && pdb.at("status").int("disruptionsAllowed") == 0

  /**
   * How [pdb] keeps every pod it covers, so that none may go even with all of them healthy; null when one may. Null
   * too for a budget an operator made: it changes it, or moves what it covers, while a node drains.
   */
  fun keeps(pdb: JsonObject): BudgetKeeps? {
    val status = pdb.at("status")
    val covered = status.int("expectedPods")
    val made = (pdb.at("metadata", "ownerReferences") as? JsonArray).orEmpty().isNotEmpty()
    if (made || covered == 0 || status.int("desiredHealthy") < covered) return null
    val least = pdb.at("spec", "minAvailable")?.text()
    return if (least == null || least == "100%") BudgetKeeps.ALWAYS else BudgetKeeps.UNTIL_MORE
  }

  /** The row of [pdb] on the page of a workload whose pods it covers: its headline in a line, amber when it [blocks], opening its page. */
  fun row(pdb: JsonObject): Entry {
    val name = pdb.at("metadata", "name")?.text().orEmpty()
    val blocked = blocks(pdb)
    return Entry(name, txt(R.string.guard_row, txt(R.string.guard_budget), headline(pdb)), ok = true.takeUnless { blocked }, look = blocked, target = Ref("PodDisruptionBudget", pdb.at("metadata", "namespace")?.text(), name))
  }

  /** The rows of the budgets [covering] the pods of a workload; when there are several, each says what that comes to: the API server evicts no pod that more than one covers. */
  fun rows(covering: List<JsonObject>): List<Entry> =
    if (covering.size < 2) covering.map { row(it) }
    else covering.map { row(it).copy(detail = txt(R.string.guard_row, txt(R.string.guard_budget), txt(R.string.pdb_overlap)), ok = null, look = true) }

  /** What [pdb] says of itself, the one place its words are decided: its page's headline and the line of its row on a workload's page. */
  fun headline(pdb: JsonObject): Txt {
    val allowed = pdb.at("status").int("disruptionsAllowed")
    return when {
      pdb.at("status").int("expectedPods") == 0 -> txt(R.string.pdb_no_pod)
      blocks(pdb) -> txt(R.string.pdb_blocked)
      else -> plural(R.plurals.pdb_allowed, allowed, allowed)
    }
  }

  /**
   * The page of [pdb] and the [pods] its selector picks: how many may go now, how many are
   * healthy of how many must stay, and the pods themselves, the failing first. When none may go,
   * the headline needs a look and says a drain waits; a budget that wants every pod it covers
   * healthy says until when it lets none go ([keeps]).
   */
  fun page(pdb: JsonObject, pods: List<KubePod>): KindPage {
    val spec = pdb.at("spec")
    val status = pdb.at("status")
    val healthy = status.int("currentHealthy")
    val needed = status.int("desiredHealthy")
    val expected = status.int("expectedPods")
    val blocked = blocks(pdb)
    val headline = headline(pdb)
    val stats =
      listOf(
        stat("$healthy", R.string.stat_healthy, healthy < needed),
        stat("$needed", R.string.stat_must_stay_healthy),
        countStat(expected, R.plurals.stat_pods_covered),
      )
    val why =
      when {
        !blocked -> null
        needed >= expected -> txt(keeps(pdb)?.words ?: R.string.pdb_why_every_pod)
        else -> txt(R.string.pdb_why_unhealthy, healthy, needed)
      }
    val rows =
      listOfNotNull(
        spec?.at("minAvailable")?.text()?.let { row(R.string.label_min_available, it) },
        spec?.at("maxUnavailable")?.text()?.let { row(R.string.label_max_unavailable, it) },
        why?.let { row(R.string.label_evictions, it) },
        row(R.string.label_selector, LabelSelectors.query(spec?.at("selector"))?.let(::raw) ?: txt(if (spec?.at("selector") is JsonObject) R.string.pdb_every_pod else R.string.pdb_no_selector)),
        spec?.at("unhealthyPodEvictionPolicy")?.text()?.let { row(R.string.label_unhealthy_pods, it) },
      )
    return KindPage(stats, rows, txt(R.string.list_pods_covered), pods.sortedBy { it.metadata.name }.map(::podEntry), headline, health = PageHealth.WARN.takeIf { blocked })
  }
}

/** What is used of one resource a ResourceQuota caps: [used] of [hard], in the unit of the cap, and as a [fraction] (0 to 1, null when the two cannot be compared). [shares] are the workloads that take the most of it, when that is known. */
data class QuotaUse(val quota: String, val resource: String, val used: String, val hard: String, val fraction: Float?, val shares: List<QuotaShare> = emptyList()) {
  /** So near its cap that the API server is about to refuse what asks for more. */
  val full: Boolean
    get() = (fraction ?: 0f) >= FULL

  companion object {
    /** The share from which a quota is told as full, with a red glyph. */
    const val FULL = 0.95f

    /** What [used] is of [hard], two quantities as Kubernetes writes them, for the [resource] that [quota] caps. */
    fun of(quota: String, resource: String, used: String, hard: String): QuotaUse {
      val cap = quantity(hard)
      val fraction = quantity(used)?.let { n -> if (cap == null) null else if (cap <= 0.0) (if (n > 0) 1f else 0f) else (n / cap).toFloat() }
      return QuotaUse(quota, resource, ContainerResources.inUnitOf(hard, used), hard, fraction)
    }
  }
}

/** A [kind] a namespace holds: [count] objects, [failing] of them with a problem; [search] lists them in Search. */
data class HeldKind(val kind: String, val count: Int, val failing: Int, val search: String)

/**
 * What a namespace holds, kind to count, pods left out, and how many of each have a problem ([failing]); [unread] are the kinds
 * whose list could not be read (null: none could), [refused] those the credentials may not list.
 */
data class HeldKinds(val counts: Map<String, Int> = emptyMap(), val failing: Map<String, Int> = emptyMap(), val unread: List<String>? = emptyList(), val refused: List<String> = emptyList())

/** Namespaces: their page, from the namespace, its pods, what Search's index holds of it, its quotas and its limit ranges. */
object Namespaces {

  /**
   * The page of [ns]: its pods ready of those that have not ended and how many fail, what it holds by kind
   * and how many of each have a problem ([held], from Search's index), each opening Search on it, the level of
   * Pod Security it asks of its pods, and its limit ranges summed up. The kinds [held] misses are named, and
   * the count of objects is then a least one ("12+"). A namespace being deleted lists what is left in it as its
   * controller counts it, says what holds it ([NamespaceHold]), and needs a look. [pods] is null when the credentials may not list them: the figures that
   * count them are left out, not shown as none.
   */
  fun page(ns: JsonObject, pods: List<KubePod>?, held: HeldKinds, limitRanges: List<JsonObject>): KindPage {
    val name = ns.at("metadata", "name")?.text().orEmpty()
    val terminating = ns.at("status", "phase")?.text() == "Terminating"
    val hold = if (terminating) NamespaceHold.of(ns) else NamespaceHold()
    // The controller counts every kind there is, but those of an API that does not answer.
    val counted = hold.left.isNotEmpty()
    val gaps = if (counted) null else gaps(held)
    val stats =
      pods?.let {
        val live = it.filter { p -> p.status.phase != "Succeeded" && p.status.phase != "Failed" }
        // A pod that runs a crashing container is not ready: it counts among the failing, not here.
        val ready = live.count { p -> p.status.phase == "Running" && p.status.containerStatuses.isNotEmpty() && !p.unready }
        listOf(
          stat("$ready/${live.size}", R.string.stat_pods_ready, ready < live.size),
          (if (counted) hold.left.values.sum() else held.counts.values.sum() + it.size).let { all -> countStat(all, R.plurals.stat_objects, value = if (gaps == null && hold.silent.isEmpty()) "$all" else "$all+") },
        )
      }.orEmpty()
    val rows = listOfNotNull(gaps?.let { txt(R.string.delete_fate_not_counted) to it }, PodSecurity.levels(ns)?.let { txt(R.string.label_pod_security) to it }) + limitRanges.flatMap(::limits)
    val counts = (held.counts + ("Pod" to pods.orEmpty().size)).filterValues { it > 0 }
    val failing = held.failing + ("Pod" to pods.orEmpty().count { it.problem != null })
    val holds =
      if (counted) hold.held(name, failing)
      else counts.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).map { (kind, n) ->
        HeldKind(kind, n, failing[kind] ?: 0, "ns:$name kind:${Search.short(kind)} ")
      }
    return KindPage(
      stats,
      rows,
      holds = holds,
      headline = raw(ns.at("status", "phase")?.text() ?: "Active"),
      problem = hold.why,
      links = hold.apis.map { raw("api") to it },
      health = PageHealth.WARN.takeIf { terminating },
    )
  }

  /** The kinds [held] does not count, and why; null when it counts them all. */
  private fun gaps(held: HeldKinds): Txt? {
    val unread = if (held.unread == null) txt(R.string.ns_gap_all) else held.unread.takeIf { it.isNotEmpty() }?.let { raw(it.joinToString()) }
    val refused = held.refused.takeIf { it.isNotEmpty() }?.let { raw(it.joinToString()) }
    return listOfNotNull(unread?.let { listOf(it, txt(R.string.delete_gap_unread)).joined(" ") }, refused?.let { listOf(it, txt(R.string.delete_gap_denied)).joined(" ") })
      .takeIf { it.isNotEmpty() }
      ?.joined(" · ")
  }

  /** What is used of each resource [quotas] cap, the fullest first within each quota, and which workloads of [pods] or which of [claims], those of the namespace, take the most of it. */
  fun quotas(quotas: List<JsonObject>, pods: List<KubePod>? = null, claims: List<JsonObject> = emptyList()): List<QuotaUse> =
    quotas.sortedBy { it.at("metadata", "name")?.text() }.flatMap { q ->
      val name = q.at("metadata", "name")?.text().orEmpty()
      val some = scoped(q)
      val counted = pods.takeUnless { some }.orEmpty()
      val capped = claims.takeUnless { some }.orEmpty()
      caps(q).map { (resource, used, hard) -> QuotaUse.of(name, resource, used, hard).copy(shares = QuotaShares.of(resource, hard, counted) + QuotaShares.claims(resource, hard, capped, pods)) }.sortedByDescending { it.fraction ?: 0f }
    }

  /** Whether [quota] has scopes: it counts some of the pods alone, and which ones is the API server's to say. */
  internal fun scoped(quota: JsonObject): Boolean = quota.at("spec", "scopes") != null || quota.at("spec", "scopeSelector") != null

  /** Each resource [quota] caps, with what is used of it and its cap, as the quota writes them. */
  internal fun caps(quota: JsonObject): List<Triple<String, String, String>> {
    val hard = (quota.at("status", "hard") as? JsonObject ?: quota.at("spec", "hard") as? JsonObject).orEmpty()
    val used = (quota.at("status", "used") as? JsonObject).orEmpty()
    return hard.mapNotNull { (resource, cap) -> cap.text()?.let { Triple(resource, used[resource]?.text() ?: "0", it) } }
  }

  /** One row per kind a LimitRange holds rules for: its defaults, its bounds, as Kubernetes writes their quantities. */
  fun limits(range: JsonObject): List<Pair<Txt, Txt>> =
    (range.at("spec", "limits") as? JsonArray).orEmpty().mapNotNull { item ->
      val type = item.at("type")?.text() ?: return@mapNotNull null
      val parts =
        LIMIT_PARTS.mapNotNull { (field, label) ->
          val values = (item.at(field) as? JsonObject)?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
          txt(label, values.entries.joinToString(", ") { (k, v) -> "$k ${v.text()}" })
        }
      if (parts.isEmpty()) null else txt(R.string.label_limits_for, type) to parts.joined(" · ")
    }

  private val LIMIT_PARTS =
    listOf("default" to R.string.limit_default, "defaultRequest" to R.string.limit_default_request, "min" to R.string.limit_min, "max" to R.string.limit_max, "maxLimitRequestRatio" to R.string.limit_ratio)
}

/** A quantity of Kubernetes as a number: `500m` is 0.5, `2Gi` and `2k` their bytes or units, a plain count itself. */
internal fun quantity(q: String): Double? = ContainerResources.quantity(q)

private fun JsonElement?.int(key: String, default: Int = 0): Int = (this?.at(key) as? JsonPrimitive)?.contentOrNull?.toIntOrNull() ?: default
