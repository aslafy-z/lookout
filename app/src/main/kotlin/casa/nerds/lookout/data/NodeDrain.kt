package casa.nerds.lookout.data

import androidx.annotation.StringRes
import casa.nerds.lookout.kube.BudgetKeeps
import casa.nerds.lookout.kube.DrainFate
import casa.nerds.lookout.kube.DrainPlan
import casa.nerds.lookout.kube.DrainPod
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.NoRoom
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.Sent
import casa.nerds.lookout.kube.WriteAction
import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.io.IOException
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** How far the eviction of one pod is. */
enum class DrainStep {
  /** Not asked yet, or to be asked again. */
  WAITING,

  /** The eviction is being sent. */
  EVICTING,

  /** The API server accepted the eviction; the pod is still on the node, stopping. */
  LEAVING,

  /** A re-read of the node no longer finds the pod. */
  GONE,

  /** The API server answered 429 naming a PodDisruptionBudget: it allows no eviction now. */
  BLOCKED,

  /** The API server answered 429 without a budget: it turned the request away while busy, asked again it may pass. */
  BUSY,

  /** The eviction failed for another reason. */
  FAILED,
}

/** Where one pod of a drain is, with the API server's words when it refused, or [since] when it has been stopping. */
data class PodDrain(val step: DrainStep = DrainStep.WAITING, val said: String? = null, val since: Instant? = null)

/** Pods of a drain as its sheet lists them: those still [here], and the ones [gone] from the node. */
data class DrainRows(val here: List<DrainPod>, val gone: List<DrainPod>)

/**
 * What a dry run said of one eviction: accepted, held by a budget ([blocked]), turned away by a
 * busy API server ([busy]), or refused, with the API server's words.
 */
data class DrainCheck(val ok: Boolean, val blocked: Boolean = false, val busy: Boolean = false, val said: String? = null) {
  /** Whether it tells what the drain will meet, as opposed to a refusal that stops it. */
  val told: Boolean
    get() = ok || blocked || busy
}

/**
 * A drain as its sheet shows it. [checks] and [pods] are keyed by pod UID. [cordonRefused] holds
 * the API server's words when the dry run of the cordon failed; [cordoned] turns true once the
 * node is unschedulable, by this drain or before it.
 */
data class DrainState(
  val plan: DrainPlan? = null,
  val cordonRequest: Sent? = null,
  val cordonRefused: String? = null,
  val checks: Map<String, DrainCheck> = emptyMap(),
  val checked: Boolean = false,
  val cordoned: Boolean = false,
  val pods: Map<String, PodDrain> = emptyMap(),
  /** The node's pods were read again once this drain cordoned it ([plan] holds the ones that landed since). */
  val relisted: Boolean = false,
  /** The pods to evict that may find no room on the other nodes; null when each finds some, or while that is not known. */
  val noRoom: NoRoom? = null,
) {
  fun step(pod: DrainPod): DrainStep = pods[pod.uid]?.step ?: DrainStep.WAITING

  /** Whether every pod the drain was to evict is off the node. */
  fun complete(withBare: Boolean): Boolean = cordoned && plan?.targets(withBare)?.all { step(it) == DrainStep.GONE } == true

  /** Whether the dry run leaves something to do: the cordon passes, and not every eviction is refused outright. */
  fun mayRun(withBare: Boolean): Boolean {
    val targets = plan?.targets(withBare) ?: return false
    return checked && cordonRefused == null && (targets.isEmpty() || targets.any { checks[it.uid]?.told == true })
  }
}

/**
 * The pods [of] a section of the sheet, in the order of the plan. Once the drain [started] those
 * that were held, turned away or refused come first, and those gone from the node are set apart.
 */
fun DrainState.rows(of: List<DrainPod>, started: Boolean): DrainRows {
  if (!started) return DrainRows(of, emptyList())
  val (gone, here) = of.partition { step(it) == DrainStep.GONE }
  return DrainRows(here.sortedBy { step(it) !in TURNED_DOWN }, gone)
}

/**
 * What is said [now] of [pod], which the API server let go and which is still on the node: how
 * long it may take, when that is long, and that its time is over once it is.
 */
fun DrainState.stopping(pod: DrainPod, now: Instant): Txt {
  val since = pods[pod.uid]?.since
  if (pod.grace == null || since == null) return txt(R.string.drain_step_leaving)
  val lasted = Duration.between(since, now)
  val given = ObjectFacts.age(pod.grace)
  return when {
    lasted > pod.grace.plus(LATE) -> txt(R.string.drain_step_late, ObjectFacts.age(lasted), given)
    pod.grace > LONG -> txt(R.string.drain_step_leaving_long, given)
    else -> txt(R.string.drain_step_leaving)
  }
}

/** The steps of a pod that stays on the node until it is asked again. */
private val TURNED_DOWN = setOf(DrainStep.BLOCKED, DrainStep.BUSY, DrainStep.FAILED)

/** How long past its time a pod may still be there without it being told: the kubelet has to end it, and the API server to hear of it. */
private val LATE = Duration.ofSeconds(30)

/** From how long on the time a pod has to stop is told from the start. */
private val LONG = Duration.ofMinutes(1)

/** The budgets that hold [pod], in words, once its drain [started] or by its plan: null when none does. */
fun DrainState.heldBy(pod: DrainPod, started: Boolean): Txt? {
  val step = step(pod)
  // What held it at the time of the plan says nothing of a pod that has left, nor of one whose dry run just passed: the
  // API server's answer is the better one. Once held, any budget that selects it may be the one (one that allowed a
  // disruption may have given it to another pod).
  val holding = if (step == DrainStep.BLOCKED) pod.budgets else pod.blockedBy
  if (holding.isEmpty() || step == DrainStep.GONE || (!started && checks[pod.uid]?.ok == true)) return null
  val names = holding.joinToString()
  return pod.kept?.let { txt(R.string.drain_pod_kept, names, txt(it.words)) } ?: txt(R.string.drain_pod_budget, names)
}

/**
 * How a drain ended, and the [notice] that says it on the page it ran from; [budget] is the one
 * PodDisruptionBudget that holds what is left, when the plan named a single one.
 */
data class DrainOutcome(val kind: Kind, val notice: Notice, val budget: Ref? = null) {
  enum class Kind {
    /** Every pod the drain was to evict is off the node. */
    DONE,

    /** What is left on the node a PodDisruptionBudget holds: the cluster turned the rest down, nothing broke. */
    HELD,

    /** Some pods left the node, others are still there; or every pod left was turned away for now, by a budget or a busy API server. */
    PARTIAL,

    /** No pod left the node, or the run failed before the cordon. */
    FAILED,

    /** The person stopped the run before it ended: before every pod was off the node, or before the reboot it came before. */
    STOPPED,
  }
}

/**
 * How the drain ended, [said] the failure that stopped its run when one did. Only a drain with
 * every pod off the node is done. One whose pods left are all held by a PodDisruptionBudget
 * (429) is turned down, not failed: the budget allows no disruption now, and draining again
 * passes once it allows one. The others say how many pods are left and why, held, turned away
 * by a busy API server, refused, still stopping or not evicted, and what stopped the run: in
 * amber when some pods left or every pod left can pass when asked again, in red otherwise.
 * A run the person [stopped] is no failure: it says it was stopped and what is left, in amber,
 * as the node stays cordoned with the work half done. Before a reboot that was [rebootNotSent],
 * each of them also says the machine was not rebooted.
 */
fun DrainState.outcome(withBare: Boolean, said: String?, rebootNotSent: Boolean = false, stopped: Boolean = false): DrainOutcome {
  val node = plan?.node.orEmpty()
  if (complete(withBare)) {
    if (stopped && rebootNotSent) return DrainOutcome(DrainOutcome.Kind.STOPPED, ActionNotices.stopped(txt(R.string.drain_reboot_stopped), listOf(txt(R.string.drain_done_notice, node), txt(R.string.drain_reboot_stopped_next)).joined(". ")))
    return DrainOutcome(DrainOutcome.Kind.DONE, ActionNotices.done(txt(R.string.drain_done_notice, node)))
  }
  if (stopped) return DrainOutcome(DrainOutcome.Kind.STOPPED, ActionNotices.stopped(txt(R.string.drain_stopped_title), stoppedBody(node, withBare)).notSent(rebootNotSent, R.string.drain_stopped_reboot))
  if (!cordoned) return DrainOutcome(DrainOutcome.Kind.FAILED, ActionNotices.failed(txt(R.string.drain_failed_said, node, said?.let(::inSentence) ?: txt(R.string.drain_not_cordoned))).notSent(rebootNotSent, R.string.drain_failed_reboot))
  val targets = plan?.targets(withBare).orEmpty()
  val left = targets.filter { step(it) != DrainStep.GONE }
  if (said == null && left.all { step(it) == DrainStep.BLOCKED }) return held(node, left, rebootNotSent)
  val steps = targets.map(::step)
  val why = (leftBecause(targets) + listOfNotNull(said?.let { txt(R.string.drain_left_said, inSentence(it)) })).joined(", ")
  val pods = plural(R.plurals.drain_pods_left, left.size, left.size)
  val moved = steps.any { it == DrainStep.GONE || it == DrainStep.LEAVING }
  // Pods a budget or a busy API server turned away pass when asked again: nothing failed, and draining again is the way on.
  val turnedAway = said == null && left.all { step(it) == DrainStep.BLOCKED || step(it) == DrainStep.BUSY }
  val partial = ActionNotices.partial(txt(R.string.drain_partial_notice, node, pods, why)).let { if (turnedAway && !rebootNotSent) it.copy(recovery = Recovery.RETRY, fixes = listOf(Fix.RETRY)) else it }
  return if (moved || turnedAway) DrainOutcome(DrainOutcome.Kind.PARTIAL, partial.notSent(rebootNotSent, R.string.drain_partial_reboot))
  else DrainOutcome(DrainOutcome.Kind.FAILED, ActionNotices.failed(txt(R.string.drain_failed_notice, node, pods, why)).notSent(rebootNotSent, R.string.drain_failed_reboot))
}

/** Why the [targets] not yet off the node are left, by step: "1 refused", "2 not evicted". */
private fun DrainState.leftBecause(targets: List<DrainPod>): List<Txt> {
  val steps = targets.map(::step)
  fun count(vararg of: DrainStep) = steps.count { it in of }
  return listOf(
      R.string.drain_left_blocked to count(DrainStep.BLOCKED),
      R.string.drain_left_refused to count(DrainStep.FAILED),
      R.string.drain_left_busy to count(DrainStep.BUSY),
      R.string.drain_left_stopping to count(DrainStep.LEAVING),
      R.string.drain_left_waiting to count(DrainStep.WAITING, DrainStep.EVICTING),
    )
    .filter { it.second > 0 }
    .map { (id, n) -> txt(id, n) }
}

/**
 * What a drain the person stopped left: the pods still on the node and why, or, stopped before
 * the cordon was answered, that no pod was evicted and the node may be cordoned (the request
 * may have reached the API server).
 */
private fun DrainState.stoppedBody(node: String, withBare: Boolean): Txt {
  if (!cordoned) return txt(R.string.drain_stopped_uncordoned, node)
  val targets = plan?.targets(withBare).orEmpty()
  val left = targets.count { step(it) != DrainStep.GONE }
  return txt(R.string.drain_stopped_notice, node, plural(R.plurals.drain_pods_left, left, left), leftBecause(targets).joined(", "))
}

/**
 * How a drain before a reboot ended when the machine took no call: [error] is what kept the
 * reboot from being sent, [failure] the failure that stopped the attempt, [stopped] a Stop by
 * the person. A drain that ended whole but whose reboot an error kept back is not the change
 * asked for: red, with that error.
 */
fun DrainState.beforeReboot(withBare: Boolean, failure: String?, error: String?, stopped: Boolean): DrainOutcome {
  val o = outcome(withBare, failure, rebootNotSent = error != null || stopped, stopped = stopped)
  if (error == null || o.kind != DrainOutcome.Kind.DONE) return o
  return DrainOutcome(DrainOutcome.Kind.FAILED, ActionNotices.failed(txt(R.string.drain_reboot_not_sent, plan?.node.orEmpty(), raw(error))))
}

/** What stopped a run, as it said it, inside a sentence of ours: without its own closing period. */
private fun inSentence(said: String): Txt = raw(said.trimEnd().removeSuffix("."))

/**
 * This notice of a drain that ended short, before a reboot it kept from being sent when
 * [rebootNotSent]: [title] says so, and the body ends with the ways on, the reboot with the drain
 * or without it. Drain again from the page would not reboot, so it offers no Retry.
 */
private fun Notice.notSent(rebootNotSent: Boolean, @StringRes title: Int): Notice =
  if (!rebootNotSent) this else copy(title = txt(title), body = listOfNotNull(body, txt(R.string.drain_reboot_next)).joined(". "))

/**
 * The turn-down of a drain whose [left] pods are all held by PodDisruptionBudgets: which ones,
 * and when draining again passes (for a budget that never lets one go, what has to change first), with the API server's words as the details. A budget is named
 * by its namespace and name (budgets are namespaced); one no pod's plan names (made since the
 * plan) is not named. Before a reboot that was [rebootNotSent] it says so, without Retry:
 * draining alone would not reboot.
 */
private fun DrainState.held(node: String, left: List<DrainPod>, rebootNotSent: Boolean): DrainOutcome {
  val named = left.flatMap { p -> p.budgets.map { Ref("PodDisruptionBudget", p.namespace, it, "policy") } }.distinct()
  val budget = named.singleOrNull()?.takeIf { left.all { p -> p.budgets.isNotEmpty() } }
  val count = plural(R.plurals.drain_pods_held, left.size, left.size)
  val many = budget == null && named.isNotEmpty()
  val kept = if (budget != null) left.first().kept else null
  val why =
    when {
      budget != null && kept != null -> txt(R.string.drain_held_body_kept, node, count, budget.name)
      budget != null -> txt(R.string.drain_held_body_one, node, count, budget.name)
      named.isEmpty() -> txt(R.string.drain_held_body_unnamed, node, count)
      // Several may share a name across namespaces.
      else -> txt(R.string.drain_held_body_many, node, count, named.joinToString { "${it.namespace}/${it.name}" })
    }
  val next =
    when {
      kept == BudgetKeeps.UNTIL_MORE -> if (rebootNotSent) R.string.drain_held_reboot_next_more else R.string.drain_held_next_more
      kept == BudgetKeeps.ALWAYS -> if (rebootNotSent) R.string.drain_held_reboot_next_always else R.string.drain_held_next_always
      rebootNotSent -> if (many) R.string.drain_held_reboot_next_many else R.string.drain_held_reboot_next
      else -> if (many) R.string.drain_held_next_many else R.string.drain_held_next
    }
  val notice =
    Notice(
      Cause.REJECTED,
      txt(if (rebootNotSent) R.string.drain_held_reboot else R.string.drain_held),
      listOf(why, txt(next)).joined(" "),
      detail = left.firstNotNullOfOrNull { pods[it.uid]?.said }?.let(::raw),
      tone = Tone.CAUTION,
      recovery = Recovery.RETRY,
      scope = Scope.SECTION,
      source = budget?.let { Source("PodDisruptionBudget/${it.namespace}/${it.name}", raw(it.name)) },
      fixes = listOfNotNull(Fix.RETRY.takeUnless { rebootNotSent }, Fix.OPEN.takeIf { budget != null }),
    )
  return DrainOutcome(DrainOutcome.Kind.HELD, notice, budget)
}

/**
 * Drains one node as `kubectl drain` does: cordon, then one Eviction per pod, one after the
 * other, then re-reads of the node until the evicted pods are gone, what a budget or a busy API
 * server holds being asked again meanwhile. Every request goes through
 * [write], so the read-only gate applies to each. One [run] is one operation the owner
 * confirmed: [confirm] takes its proof once, and its cordon and evictions go with the
 * [Confirmed] operation. [run] can be cancelled at any point and called again with a new
 * proof: it goes on with what is left.
 */
class NodeDrain(
  private val node: String,
  private val readPlan: suspend () -> DrainPlan,
  /** The UIDs of the pods bound to the node now. */
  private val podsThere: suspend () -> Set<String>,
  private val write: suspend (WriteAction, dryRun: Boolean, Proof?) -> Sent,
  /** Runs one operation confirmed by a proof of the device unlock, as [WriteGate.confirmed]. */
  private val confirm: suspend (Proof?, suspend (Confirmed) -> Unit) -> Unit,
  /** How many re-reads of the node in a row may see no pod move before what is held is left. */
  private val patience: Int = PATIENCE,
  private val now: () -> Instant = Instant::now,
  private val readRoom: suspend (DrainPlan) -> NoRoom? = { null },
  /** The last parameter: the tests that stop a run at a look write it as a trailing block. */
  private val pause: suspend (Long) -> Unit = { delay(it) },
) {
  private val _state = MutableStateFlow(DrainState())
  val state: StateFlow<DrainState> = _state

  /** Reads the node, its pods and the budgets, and works out what a drain does with each pod. */
  suspend fun plan(): DrainPlan {
    val plan = readPlan()
    _state.value = DrainState(plan = plan, cordoned = plan.cordoned)
    return plan
  }

  /**
   * Has the API server check the cordon and each eviction with a dry run, a few at a time. A
   * pod checked before (the choice [withBare] changed) is not asked about again, unless it was
   * refused: a sign-in, say, may have come since.
   */
  suspend fun check(withBare: Boolean) {
    val plan = _state.value.plan ?: plan()
    _state.update { it.copy(checked = false, checks = it.checks.filterValues(DrainCheck::told)) }
    if (!plan.cordoned && _state.value.cordonRequest == null) {
      try {
        val sent = write(WriteAction.Cordon(node, cordon = true), true, null)
        _state.update { it.copy(cordonRequest = sent, cordonRefused = null) }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        _state.update { it.copy(cordonRefused = e.message ?: e::class.simpleName) }
      }
    }
    val limit = Semaphore(CHECKS_AT_ONCE)
    coroutineScope {
      plan.targets(withBare).filter { it.uid !in _state.value.checks }.map { pod ->
        async {
          val check = limit.withPermit { check(pod) }
          _state.update { it.copy(checks = it.checks + (pod.uid to check)) }
        }
      }.awaitAll()
    }
    _state.update { it.copy(checked = true) }
    if (!roomRead) tellRoom(plan)
  }

  private var roomRead = false

  /** Reads whether the pods of [plan] fit on the other nodes. Once some left this one they count on both, so nothing is told of them. */
  private suspend fun tellRoom(plan: DrainPlan) {
    val short =
      try {
        readRoom(plan)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        null
      }
    roomRead = true
    _state.update { if (it.pods.isEmpty()) it.copy(noRoom = short) else it }
  }

  /** Has the eviction of the pod [uid] asked again by the next [run], or by the one under way. */
  fun retry(uid: String) = _state.update { it.copy(pods = it.pods + (uid to PodDrain())) }

  /**
   * Cordons the node, evicts every pod still waiting, then watches the node until those the API
   * server let go have left it, all as one operation confirmed with [proof]. A pod held by a
   * budget or turned away is asked again every [HELD_EVERY] re-reads, as `kubectl drain` does,
   * until [patience] of them saw no pod move. Returns with pods still blocked, turned away or
   * failed left as they are: another call, with a new proof and those
   * pods [again], takes them up. They are asked again only once the proof is taken: a read-only
   * cluster or a missing proof leaves them as they were, so what held them is still told. A
   * refused cordon ends it at once too.
   */
  suspend fun run(withBare: Boolean, proof: Proof?, again: List<String> = emptyList()) =
    confirm(proof) { confirmed ->
      again.forEach(::retry)
      run(withBare, confirmed)
    }

  private suspend fun run(withBare: Boolean, confirmed: Confirmed) {
    var plan = _state.value.plan ?: plan()
    if (!_state.value.cordoned) {
      val _ = write(WriteAction.Cordon(node, cordon = true), false, confirmed)
      _state.update { it.copy(cordoned = true) }
    }
    // Read again once cordoned, when the scheduler places nothing more there: a pod scheduled since the sheet read its
    // plan goes too, as kubectl's drain lists the pods after its cordon. A read that failed or was stopped is tried
    // again by the next run.
    if (!plan.cordoned && !_state.value.relisted) plan = withLate(plan)
    val targets = plan.targets(withBare)
    fun at(vararg steps: DrainStep) = targets.filter { _state.value.step(it) in steps }
    var still = 0
    var unread = 0
    while (true) {
      // Also the pods asked again while the others were stopping.
      at(DrainStep.WAITING).forEach { evictNow(it, confirmed) }
      val leaving = at(DrainStep.LEAVING)
      if (leaving.isEmpty() && (at(DrainStep.BLOCKED, DrainStep.BUSY).isEmpty() || still >= patience)) return
      val gone = at(DrainStep.GONE).size
      pause(REREAD_MS)
      if (leaving.isNotEmpty()) {
        val there =
          try {
            podsThere().also { unread = 0 }
          } catch (e: IOException) {
            // The pods go on stopping while the phone changes network: the next look tells.
            if (!passing(e) || ++unread >= UNREAD_MOST) throw e
            null
          }
        if (there != null) _state.update { s -> s.copy(pods = s.pods.mapValues { (uid, p) -> if (p.step == DrainStep.LEAVING && uid !in there) PodDrain(DrainStep.GONE) else p }) }
      }
      if (still < patience && ++still % HELD_EVERY == 0) at(DrainStep.BLOCKED, DrainStep.BUSY).forEach { evictNow(it, confirmed) }
      if (at(DrainStep.GONE).size > gone || at(DrainStep.LEAVING).size > leaving.size) still = 0
    }
  }

  /**
   * [plan] with the pods the node holds now that it did not, each checked by a dry run as the
   * plan's were. Only a pod the sheet would have shown without a warning is added: one a
   * controller starts again, with no `emptyDir` data to lose. A read that fails leaves the plan.
   */
  private suspend fun withLate(plan: DrainPlan): DrainPlan {
    val known = plan.pods.map { it.uid }.toSet()
    val now =
      try {
        readPlan()
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        return plan
      }
    val late = now.pods.filter { it.uid !in known && it.fate == DrainFate.EVICT && it.emptyDirs.isEmpty() }
    for (pod in late) _state.update { it.copy(checks = it.checks + (pod.uid to check(pod))) }
    val grown = plan.copy(pods = plan.pods + late)
    _state.update { it.copy(plan = grown, relisted = true) }
    return grown
  }

  /** The dry run of the eviction of [pod]. */
  private suspend fun check(pod: DrainPod): DrainCheck =
    try {
      val _ = write(evict(pod), true, null)
      DrainCheck(ok = true)
    } catch (e: CancellationException) {
      throw e
    } catch (e: KubeApiException) {
      DrainCheck(ok = false, blocked = e.code == TOO_MANY_REQUESTS && e.budget, busy = e.code == TOO_MANY_REQUESTS && !e.budget, said = e.message)
    } catch (e: Exception) {
      DrainCheck(ok = false, said = e.message ?: e::class.simpleName)
    }

  /** Whether [e] says nothing of what was asked: the network, or an API server that could not answer or is too busy to. */
  private fun passing(e: Exception): Boolean = e is IOException && (e !is KubeApiException || e.code >= SERVER_ERROR || e.code == TOO_MANY_REQUESTS)

  /** What a try that failed on [e] leaves of a pod: held as it was [before] when nothing answered, for the next try, else failed. */
  private fun left(before: PodDrain, e: Exception): PodDrain =
    if (passing(e) && (before.step == DrainStep.BLOCKED || before.step == DrainStep.BUSY)) before else PodDrain(DrainStep.FAILED, e.message ?: e::class.simpleName)

  /** Asks for the eviction of [pod]. One held before keeps saying so until the answer: its line does not blink at each try. */
  private suspend fun evictNow(pod: DrainPod, confirmed: Confirmed) {
    val before = _state.value.pods[pod.uid] ?: PodDrain()
    if (before.step == DrainStep.WAITING) set(pod, PodDrain(DrainStep.EVICTING))
    val after =
      try {
        val _ = write(evict(pod), false, confirmed)
        PodDrain(DrainStep.LEAVING, since = now())
      } catch (e: CancellationException) {
        // Whether the request left is unknown: asked again, a pod that went answers 404.
        set(pod, before)
        throw e
      } catch (e: ReadOnlyException) {
        set(pod, before)
        throw e
      } catch (e: NotUnlockedException) {
        set(pod, before)
        throw e
      } catch (e: KubeApiException) {
        when (e.code) {
          TOO_MANY_REQUESTS -> PodDrain(if (e.budget) DrainStep.BLOCKED else DrainStep.BUSY, e.message)
          // The pod is gone, or another one took its name: the one of the plan is off the node either way.
          NOT_FOUND, CONFLICT -> PodDrain(DrainStep.GONE)
          else -> left(before, e)
        }
      } catch (e: Exception) {
        left(before, e)
      }
    set(pod, after)
  }

  private fun set(pod: DrainPod, to: PodDrain) = _state.update { it.copy(pods = it.pods + (pod.uid to to)) }

  private fun evict(pod: DrainPod) = WriteAction.Evict(pod.namespace, pod.name, pod.uid)

  companion object {
    /** How often the node is read again while evicted pods stop. */
    const val REREAD_MS = 2_000L

    /** What is held is asked again once in this many re-reads. */
    const val HELD_EVERY = 3

    /** Ten minutes without a pod that moves. */
    const val PATIENCE = 300

    /** Looks at the node in a row that may fail before the drain ends on what they said. */
    const val UNREAD_MOST = 30

    private const val CHECKS_AT_ONCE = 4
    private const val NOT_FOUND = 404
    private const val CONFLICT = 409
    private const val TOO_MANY_REQUESTS = 429
    private const val SERVER_ERROR = 500
  }
}
