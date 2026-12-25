package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.integrations.Conditions.condition
import casa.nerds.lookout.integrations.Conditions.int
import casa.nerds.lookout.integrations.Conditions.namespace
import casa.nerds.lookout.integrations.Conditions.time
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.EntryList
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.KindPages
import casa.nerds.lookout.kube.LabelSelectors
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.ResourceTypes
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.durationSaid
import casa.nerds.lookout.kube.goDuration
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.row
import casa.nerds.lookout.kube.startedRow
import casa.nerds.lookout.kube.stat
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Argo Rollouts: a Rollout takes the place of a Deployment and gives its new version the traffic
 * step by step (canary), or once it is seen well beside the old one (blue-green). It keeps the
 * version before, its stable one, until the update is done, and goes back to it when an analysis
 * fails. An AnalysisRun measures a version, by the metrics an AnalysisTemplate lists.
 */
object ArgoRollouts {
  const val GROUP = Argo.GROUP
  const val ROLLOUT = "Rollout"
  const val ROLLOUTS = "rollouts"
  const val RUN = "AnalysisRun"
  const val TEMPLATE = "AnalysisTemplate"
  const val CLUSTER_TEMPLATE = "ClusterAnalysisTemplate"
  const val EXPERIMENT = "Experiment"

  /** The label by which a ReplicaSet of a Rollout and its pods say the version they are of. */
  const val HASH = "rollouts-pod-template-hash"

  private const val REVISION = "rollout.argoproj.io/revision"

  /** The generation of the workload a Rollout takes its pods from. */
  private const val WORKLOAD = "rollout.argoproj.io/workload-generation"

  /** What stands before the reason in the message of an update that was aborted. */
  private val ABORT = Regex("^Rollout aborted update to revision \\d+(: )?")

  /** What stands before the reason in the message of a spec the controller refuses. */
  private val REFUSAL = Regex("^The Rollout \"[^\"]*\" is invalid: ")

  /** An address in a message, up to its host, and what follows: to the closing quote in one that is quoted. */
  private const val HOST = """(https?://)(?:[^/\s"?#@]*@)?([^/\s"?#@]+)"""
  private val QUOTED = Regex("\"" + HOST + """([/?#\s][^"]*)?""" + "\"")
  private val BARE = Regex("""$HOST([/?#][^\s"]*)?""")

  /** The settings of a traffic routing that name no router. */
  private val NO_ROUTER = setOf("managedRoutes", "maxTrafficWeight")

  /** Where a Rollout is, the first that holds. */
  enum class Phase {
    /** Its controller refuses its spec and changes nothing. */
    REFUSED,
    /** Its update was stopped, by an analysis or a person: the stable version serves. */
    ABORTED,
    /** Its new version made no progress within its deadline. */
    FAILED,
    /** A person paused it in its spec. */
    STOPPED,
    /** Its update goes on once a person promotes it. */
    WAITS,
    /** Its update goes on by itself later. */
    PAUSED,
    MOVING,
    DONE,
  }

  /** The [phase] of a Rollout, [why] in the words of its controller, [since] when, and [until] when a pause lasts. */
  data class Standing(val phase: Phase, val why: Txt? = null, val since: Instant? = null, val until: Instant? = null)

  fun standing(obj: JsonObject): Standing {
    val status = obj.at("status")
    val refused = obj.condition("InvalidSpec")
    val progress = obj.condition("Progressing")
    val reason = progress.text("reason")
    val changed = time(progress.at("lastTransitionTime"))
    return when {
      !observed(obj) -> Standing(Phase.MOVING)
      refused != null -> Standing(Phase.REFUSED, said(refused.text("message")?.replace(REFUSAL, "")), time(refused.at("lastTransitionTime")))
      reason == "RolloutAborted" || status.text("abort") == "true" ->
        Standing(Phase.ABORTED, said(progress.text("message")?.takeIf { reason == "RolloutAborted" }?.replace(ABORT, "")), time(status.at("abortedAt")) ?: changed.takeIf { reason == "RolloutAborted" })
      reason == "ProgressDeadlineExceeded" -> Standing(Phase.FAILED, said(progress.text("message")), changed)
      obj.text("spec", "paused") == "true" -> Standing(Phase.STOPPED)
      else -> paused(obj) ?: if (done(obj)) Standing(Phase.DONE) else Standing(Phase.MOVING, said(status.text("message")))
    }
  }

  /** [message] without what follows the host of an address: a request that failed is told with its query, which may hold a credential. */
  private fun said(message: String?): Txt? {
    fun host(found: MatchResult) = found.groupValues[1] + found.groupValues[2] + if (found.groupValues[3].length > 1) "/…" else ""
    return message?.ifBlank { null }?.replace(QUOTED) { "\"${host(it)}\"" }?.replace(BARE) { host(it) }?.let(::raw)
  }

  /**
   * Whether the status of [obj] is about the spec it has now, that of the workload it takes its pods
   * from included, and about its pauses: its controller clears a pause before it goes on. A
   * controller before 0.10 kept a hash as the generation it had seen, which tells nothing.
   */
  private fun observed(obj: JsonObject): Boolean {
    val status = obj.at("status")
    fun seen(field: String, now: String?): Boolean = (status.text(field)?.toLongOrNull() ?: return true) >= (now?.toLongOrNull() ?: return true)
    return seen("observedGeneration", obj.text("metadata", "generation")) && seen("workloadObservedGeneration", obj.text("metadata", "annotations", WORKLOAD)) &&
      (status.text("controllerPause") != "true" || status.list("pauseConditions").isNotEmpty())
  }

  /** What holds the update of [obj], and whether it takes a person to go on; null when nothing does. */
  private fun paused(obj: JsonObject): Standing? {
    val pauses = obj.list("status", "pauseConditions")
    val pause = pauses.firstOrNull { it.text("reason").orEmpty().startsWith("Inconclusive") } ?: pauses.firstOrNull() ?: return Standing(Phase.PAUSED).takeIf { obj.text("status", "phase") == "Paused" }
    val since = time(pause.at("startTime"))
    fun lasting(span: Duration?) = if (span == null) Standing(Phase.WAITS, since = since) else Standing(Phase.PAUSED, since = since, until = since?.plus(span))
    val green = obj.at("spec", "strategy", "blueGreen")
    return when (pause.text("reason")) {
      "CanaryPauseStep" -> lasting(goDuration(length(steps(obj).getOrNull(reached(obj)).at("pause"))))
      "BlueGreenPause" -> lasting(if (green.text("autoPromotionEnabled") == "false") null else Duration.ofSeconds((green.int("autoPromotionSeconds") ?: 0).toLong()))
      "InconclusiveAnalysisRun",
      "InconclusiveExperiment" -> Standing(Phase.WAITS, txt(R.string.rollouts_inconclusive), since)
      else -> Standing(Phase.PAUSED, since = since)
    }
  }

  /** The length of a pause as Go writes a duration: its spec may also give a number of seconds. */
  private fun length(pause: JsonElement?): String? = pause.text("duration")?.ifEmpty { null }?.let { if (it.toLongOrNull() != null) "${it}s" else it }

  /** Whether every pod runs the version [obj] asks for; a controller before 1.0 does not say so itself. */
  private fun done(obj: JsonObject): Boolean {
    val status = obj.at("status")
    val phase = status.text("phase")?.ifEmpty { null }
    if (phase != null) return phase == "Healthy"
    val updated = status.int("updatedReplicas") ?: 0
    return status.text("currentPodHash")?.ifEmpty { null }.let { it != null && it == status.text("stableRS") } && updated >= wanted(obj) && (status.int("availableReplicas") ?: 0) >= updated
  }

  private fun wanted(obj: JsonObject): Int = obj.at("spec").int("replicas") ?: 1

  /** Whether [obj] is on its way from one version to another, not only making or scaling the one it has. */
  fun updating(obj: JsonObject): Boolean {
    val stable = obj.text("status", "stableRS")?.ifEmpty { null } ?: return false
    return obj.text("status", "currentPodHash")?.ifEmpty { null }.let { it != null && it != stable }
  }

  private fun steps(obj: JsonObject): List<JsonElement> = obj.list("spec", "strategy", "canary", "steps")

  /** The place, from 0, of the step [obj] is at; past the last one once they are all done. */
  private fun reached(obj: JsonObject): Int = (obj.at("status").int("currentStepIndex") ?: 0).coerceIn(0, steps(obj).size)

  /** What stands for the whole traffic in the weights of [obj]. */
  private fun whole(obj: JsonObject): Int = obj.at("spec", "strategy", "canary", "trafficRouting").int("maxTrafficWeight")?.takeIf { it > 0 } ?: 100

  /** How much of the traffic the new version of [obj] is to get, in percent: as its router says, else as its steps ask, all of it past the last one. */
  private fun weight(obj: JsonObject): String? {
    val all = steps(obj)
    val now = reached(obj)
    val asked = if (all.isEmpty()) null else if (now == all.size) whole(obj) else all.take(now + 1).mapNotNull { it.int("setWeight") }.lastOrNull() ?: 0
    return (obj.at("status", "canary", "weights", "canary").int("weight") ?: asked)?.let { percent(it, whole(obj)) }
  }

  private fun percent(weight: Int, whole: Int): String =
    BigDecimal(weight).multiply(BigDecimal(100)).divide(BigDecimal(whole), 2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()

  /** How far the update of [obj] is: its step, and what its new version gets; null for one without steps. */
  fun place(obj: JsonObject): Txt? {
    val all = steps(obj).size
    if (all == 0 || !updating(obj)) return null
    return listOfNotNull(txt(R.string.argo_set_step_of, (reached(obj) + 1).coerceAtMost(all), all), weight(obj)?.let { txt(R.string.rollouts_weight, it) }).joined(" · ")
  }

  /** The phase of [where] in a few words. */
  fun headline(where: Standing, obj: JsonObject): Txt =
    when (where.phase) {
      Phase.REFUSED -> txt(R.string.rollouts_refused)
      Phase.ABORTED -> txt(R.string.rollouts_aborted)
      Phase.FAILED -> txt(R.string.rollout_failed)
      Phase.WAITS -> txt(R.string.rollouts_waits)
      Phase.STOPPED,
      Phase.PAUSED -> txt(R.string.rollout_paused)
      Phase.MOVING -> if (updating(obj)) txt(R.string.rollout_running) else raw("Progressing")
      Phase.DONE -> txt(R.string.state_healthy)
    }

  /** Whether no pod of [obj] serves, though it asks for some. */
  fun down(obj: JsonObject): Boolean = wanted(obj) > 0 && (obj.at("status").int("availableReplicas") ?: 0) == 0

  private fun health(where: Standing, obj: JsonObject): PageHealth? =
    when (where.phase) {
      Phase.REFUSED,
      Phase.ABORTED,
      Phase.FAILED -> if (down(obj)) PageHealth.FAIL else PageHealth.WARN
      Phase.WAITS -> PageHealth.WARN
      Phase.PAUSED,
      Phase.MOVING -> PageHealth.PENDING
      Phase.STOPPED,
      Phase.DONE -> null
    }

  /** The labels that pick the pods of [obj] and the ReplicaSets it made; null while it does not say. */
  fun selector(obj: JsonObject): String? = (obj.text("status", "selector")?.ifEmpty { null } ?: LabelSelectors.query(obj.at("spec", "selector")))?.let { "$it,$HASH" }

  /** What a Rollout is at, the versions that run ([sets], its ReplicaSets, or [unread] why they are not known), its steps and what measures it. */
  fun rollout(obj: JsonObject, now: Instant, sets: List<JsonObject>? = null, unread: ReadFailure? = null): KindPage {
    val where = standing(obj)
    val moves = updating(obj) && where.phase != Phase.ABORTED
    val ready = obj.at("status").int("readyReplicas") ?: 0
    val asked = wanted(obj)
    val all = steps(obj)
    val read = sets != null || unread != null
    return KindPage(
      listOfNotNull(
        stat("${(reached(obj) + 1).coerceAtMost(all.size)}/${all.size}", R.string.stat_rollouts_step).takeIf { moves && all.isNotEmpty() },
        weight(obj)?.takeIf { moves }?.let { stat("$it%", R.string.stat_rollouts_weight) },
        stat("$ready/$asked", R.string.stat_pods_ready, ready < asked),
      ),
      listOfNotNull(
        where.until?.takeIf { it.isAfter(now) }?.let { row(R.string.label_rollouts_until, ObjectFacts.moment(it, now)) },
        command(where, obj)?.let { (label, line) -> row(label, line) },
        obj.text("metadata", "annotations", REVISION)?.let { row(R.string.label_revision, it) },
      ),
      txt(R.string.list_rollouts_versions).takeIf { read },
      versions(obj, sets.orEmpty(), where),
      headline = headline(where, obj),
      problem = where.why,
      links = links(obj),
      lists =
        listOfNotNull(
          EntryList("steps", txt(R.string.argo_set_steps), all.mapIndexed { i, one -> told(one, whole(obj), i, reached(obj), where, now) }).takeIf { moves && it.entries.isNotEmpty() },
          EntryList("analyses", txt(R.string.list_rollouts_analyses), analyses(obj)).takeIf { it.entries.isNotEmpty() },
          EntryList("containers", txt(R.string.list_containers), KindPages.containers(obj.at("spec", "template", "spec"))).takeIf { it.entries.isNotEmpty() },
        ),
      health = health(where, obj),
      empty = txt(R.string.rollouts_no_version).takeIf { sets != null && unread == null },
      failed = unread,
      phaseTold = true,
      details = listOfNotNull(strategy(obj)?.let { row(R.string.label_strategy, it) }),
      stopped = txt(R.string.rollout_paused).takeIf { where.phase == Phase.STOPPED },
    )
  }

  /**
   * What to run for an update that waits for a person, with the plugin of kubectl that Argo Rollouts
   * comes with. Its `promote` also takes a Rollout paused in its spec out of the step it is at, so
   * that one is only told to go on.
   */
  private fun command(where: Standing, obj: JsonObject): Pair<Int, String>? {
    val name = obj.text("metadata", "name") ?: return null
    val of = name + obj.namespace()?.let { " -n $it" }.orEmpty()
    return when (where.phase) {
      Phase.WAITS -> R.string.label_rollouts_promote to "kubectl argo rollouts promote $of"
      Phase.STOPPED -> R.string.label_rollouts_promote to "kubectl patch rollout $of --type merge -p '{\"spec\":{\"paused\":false}}'"
      Phase.ABORTED -> R.string.label_rollouts_retry to "kubectl argo rollouts retry rollout $of"
      else -> null
    }
  }

  private fun links(obj: JsonObject): List<Pair<Txt, Ref>> {
    val namespace = obj.namespace()
    val from = obj.at("spec", "workloadRef")
    val kind = from.text("kind")?.ifEmpty { null }
    val name = from.text("name")?.ifEmpty { null }
    val group = from.text("apiVersion").orEmpty().substringBefore('/', "")
    val template = if (kind == null || name == null) null else raw(kind.lowercase()) to Ref(kind, namespace, name, group.takeUnless { ResourceTypes.forKind(kind)?.group == it })
    fun service(strategy: String, field: String, label: Int) = obj.text("spec", "strategy", strategy, field)?.ifEmpty { null }?.let { txt(label) to Ref("Service", namespace, it) }
    return listOfNotNull(
      template,
      service("canary", "stableService", R.string.link_rollouts_stable),
      service("canary", "canaryService", R.string.link_rollouts_canary),
      service("blueGreen", "activeService", R.string.link_rollouts_active),
      service("blueGreen", "previewService", R.string.link_rollouts_preview),
    )
  }

  /** How [obj] brings a new version: by which strategy, and what splits the traffic. */
  private fun strategy(obj: JsonObject): Txt? {
    val strategy = obj.at("spec", "strategy") as? JsonObject ?: return null
    val green = strategy.at("blueGreen")
    if (green != null) {
      val switched =
        if (green.text("autoPromotionEnabled") == "false") txt(R.string.rollouts_switch_person)
        else green.text("autoPromotionSeconds")?.takeIf { it != "0" }?.let { txt(R.string.rollouts_switch_after, durationSaid("${it}s")) } ?: txt(R.string.rollouts_switch_ready)
      return listOf(raw("blue-green"), switched).joined(" · ")
    }
    val canary = strategy.at("canary") ?: return null
    val routing = canary.at("trafficRouting") as? JsonObject
    val routers = routing.orEmpty().keys.filter { it !in NO_ROUTER }.flatMap { if (it == "plugins") (routing.at(it) as? JsonObject)?.keys.orEmpty() else listOf(it) }
    return listOfNotNull(raw("canary"), steps(obj).size.takeIf { it > 0 }?.let { plural(R.plurals.rollouts_steps, it, it) }, routers.takeIf { it.isNotEmpty() }?.let { raw(it.joinToString()) }).joined(" · ")
  }

  /** The versions of [obj] among its ReplicaSets [sets]: the new one, the stable one, then any other that still has pods. */
  private fun versions(obj: JsonObject, sets: List<JsonObject>, where: Standing): List<Entry> {
    val new = obj.text("status", "currentPodHash")
    val stable = obj.text("status", "stableRS")
    fun hash(set: JsonObject) = set.text("metadata", "labels", HASH)
    fun revision(set: JsonObject) = set.text("metadata", "annotations", REVISION)?.toLongOrNull() ?: 0L
    return sets
      .filter { s -> hash(s) == new || hash(s) == stable || (s.at("spec").int("replicas") ?: 0) > 0 }
      .sortedWith(compareBy<JsonObject>({ hash(it) != new }, { hash(it) != stable }).thenByDescending(::revision))
      .mapNotNull { set ->
        val name = set.text("metadata", "name") ?: return@mapNotNull null
        val asked = set.at("spec").int("replicas") ?: 0
        val ready = set.at("status").int("readyReplicas") ?: 0
        val role =
          when (hash(set)) {
            null -> null
            stable -> R.string.rollouts_stable
            new -> R.string.rollouts_new
            else -> R.string.rollouts_old
          }
        val short = ready < asked
        Entry(
          name,
          listOfNotNull(role?.let { txt(it) }, revision(set).takeIf { it > 0 }?.let { txt(R.string.rollouts_revision, "$it") }, if (asked == 0) txt(R.string.rollouts_no_pod) else txt(R.string.rollouts_ready, ready, asked)).joined(" · "),
          ok = if (asked == 0) null else if (!short) true else false.takeIf { where.phase == Phase.FAILED && hash(set) == new },
          target = Ref("ReplicaSet", obj.namespace(), name),
          lines = images(set)?.let(::raw),
        )
      }
  }

  /** The images a ReplicaSet runs, which tell its version. */
  private fun images(set: JsonObject): String? =
    set.list("spec", "template", "spec", "containers").mapNotNull { it.text("image")?.ifEmpty { null } }.distinct().joinToString("\n", transform = KindPages::shortImage).ifEmpty { null }

  /** The [step] at [index] in the words of the spec, and whether it is done, under way or to come. */
  private fun told(step: JsonElement, whole: Int, index: Int, current: Int, where: Standing, now: Instant): Entry {
    val state =
      when {
        index < current -> txt(R.string.rollouts_step_done)
        index > current -> null
        else -> listOfNotNull(txt(R.string.rollouts_step_now), where.since?.takeIf { where.phase == Phase.WAITS || where.phase == Phase.PAUSED }?.let { ObjectFacts.ago(it, now) }).joined(" · ")
      }
    return Entry("${index + 1}. ${named(step, whole)}", state)
  }

  /** A step as its spec has it: the one field it sets, and what to, a weight as its share of the [whole]. */
  private fun named(step: JsonElement, whole: Int): String {
    val field = (step as? JsonObject)?.keys?.firstOrNull() ?: return "?"
    val of = step.at(field)
    val said =
      when (field) {
        "setWeight" -> step.int(field)?.let { "${percent(it, whole)}%" }
        "pause" -> length(of)?.let(::durationSaid)
        "analysis" -> of.list("templates").mapNotNull { it.text("templateName") }.joinToString()
        "setCanaryScale" -> of.text("replicas") ?: of.text("weight")?.let { "$it%" }
        "setHeaderRoute",
        "setMirrorRoute",
        "plugin" -> of.text("name")
        else -> null
      }
    return listOfNotNull(field, said?.ifEmpty { null }).joinToString(" ")
  }

  /** The AnalysisRuns the status of [obj] names, each with what it measures for. */
  private fun analyses(obj: JsonObject): List<Entry> =
    listOf(
        Triple("canary", "currentStepAnalysisRunStatus", R.string.rollouts_run_step),
        Triple("canary", "currentBackgroundAnalysisRunStatus", R.string.rollouts_run_background),
        Triple("blueGreen", "prePromotionAnalysisRunStatus", R.string.rollouts_run_before),
        Triple("blueGreen", "postPromotionAnalysisRunStatus", R.string.rollouts_run_after),
      )
      .mapNotNull { (strategy, field, role) ->
        val run = obj.at("status", strategy, field)
        val name = run.text("name")?.ifEmpty { null } ?: return@mapNotNull null
        val phase = run.text("status")
        Entry(name, listOfNotNull(phase?.ifEmpty { null }?.let(::raw), txt(role)).joined(" · "), ok = good(phase), target = Ref(RUN, obj.namespace(), name, GROUP), lines = said(run.text("message")), look = phase == "Inconclusive")
      }

  /** Whether a measure in [phase] went well; null when it has not ended, or proved nothing. */
  private fun good(phase: String?): Boolean? =
    when (phase) {
      "Successful" -> true
      "Failed",
      "Error" -> false
      else -> null
    }

  /** What an AnalysisRun measured. */
  fun analysis(obj: JsonObject, now: Instant): KindPage {
    val status = obj.at("status")
    val phase = status.text("phase")?.ifEmpty { null }
    val end = time(status.at("completedAt"))
    val went = good(phase)
    return KindPage(
      rows = listOfNotNull(startedRow(time(status.at("startedAt")), end, now), end?.let { row(R.string.label_finished, ObjectFacts.moment(it, now)) }, arguments(obj)),
      listTitle = txt(R.string.list_metrics),
      entries = metrics(obj),
      headline = phase?.let(::raw),
      problem = said(status.text("message")),
      health = if (went == false) PageHealth.FAIL else if (phase == "Inconclusive") PageHealth.WARN else PageHealth.PENDING.takeIf { went == null },
      phaseTold = true,
    )
  }

  /** What an AnalysisTemplate, or one of the whole cluster, has an AnalysisRun measure. */
  fun template(obj: JsonObject): KindPage =
    KindPage(
      rows = listOfNotNull(arguments(obj)),
      listTitle = txt(R.string.list_metrics),
      entries = metrics(obj),
      links =
        obj.list("spec", "templates").mapNotNull { t ->
          val name = t.text("templateName")?.ifEmpty { null } ?: return@mapNotNull null
          val wide = t.text("clusterScope") == "true"
          txt(R.string.link_rollouts_template) to Ref(if (wide) CLUSTER_TEMPLATE else TEMPLATE, obj.namespace().takeUnless { wide }, name, GROUP)
        },
    )

  /** What an analysis is given, by name: a value may be a credential. */
  private fun arguments(obj: JsonObject): Pair<Txt, Txt>? = obj.list("spec", "args").mapNotNull { it.text("name") }.takeIf { it.isNotEmpty() }?.let { row(R.string.label_rollouts_args, it.joinToString()) }

  /** A row per metric of [obj]: how it went, when it was measured, and what it is held to. */
  private fun metrics(obj: JsonObject): List<Entry> {
    val results = obj.list("status", "metricResults").associateBy { it.text("name") }
    val hidden = AnalysisCredentials.paths(obj)
    return obj.list("spec", "metrics").mapIndexedNotNull { i, metric ->
      val name = metric.text("name") ?: return@mapIndexedNotNull null
      val result = results[name]
      val phase = result.text("phase")?.ifEmpty { null }
      val last = result.list("measurements").lastOrNull()
      val provider = (metric.at("provider") as? JsonObject)?.keys?.firstOrNull()
      val counts = result.text("dryRun") != "true"
      Entry(
        name,
        listOfNotNull(
            phase?.let(::raw) ?: provider?.let(::raw),
            txt(R.string.rollouts_dry_run).takeUnless { counts },
            count(result, "successful", R.string.rollouts_good),
            count(result, "failed", R.string.rollouts_failed),
            count(result, "inconclusive", R.string.rollouts_unproved),
            count(result, "error", R.string.rollouts_errors),
          )
          .takeIf { it.isNotEmpty() }
          ?.joined(" · "),
        ok = good(phase).takeIf { counts || it == true },
        lines = said(result.text("message")) ?: said(last.text("message")),
        more =
          listOfNotNull(
            last.text("value")?.ifEmpty { null }?.let { row(R.string.label_rollouts_value, it) },
            metric.text("successCondition")?.ifEmpty { null }?.let { row(R.string.label_rollouts_success, it) },
            metric.text("failureCondition")?.ifEmpty { null }?.let { row(R.string.label_rollouts_failure, it) },
            metric.text("interval")?.ifEmpty { null }?.let { row(R.string.label_rollouts_interval, durationSaid(it)) },
            provider?.takeIf { phase != null }?.let { row(R.string.label_velero_provider, it) },
            provider?.takeIf { listOf("spec", "metrics", "$i", "provider", it, "query") !in hidden }?.let { metric.text("provider", it, "query") }?.ifBlank { null }?.let { row(R.string.label_keda_query, it.trim()) },
          ),
        look = phase == "Inconclusive" && counts,
      )
    }
  }

  private fun count(result: JsonElement?, field: String, words: Int): Txt? = result.int(field)?.takeIf { it > 0 }?.let { txt(words, it) }
}
