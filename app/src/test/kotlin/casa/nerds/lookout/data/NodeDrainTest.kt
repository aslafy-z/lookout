package casa.nerds.lookout.data

import casa.nerds.lookout.kube.BudgetKeeps
import casa.nerds.lookout.kube.DrainFate
import casa.nerds.lookout.kube.DrainPlan
import casa.nerds.lookout.kube.DrainPod
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.NoRoom
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.Sent
import casa.nerds.lookout.kube.WriteAction
import casa.nerds.lookout.text.en
import java.io.IOException
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NodeDrainTest {

  private val web = DrainPod("shop", "web-1", "u-web", "ReplicaSet web", DrainFate.EVICT)
  private val api = DrainPod("shop", "api-1", "u-api", "ReplicaSet api", DrainFate.EVICT, blockedBy = listOf("api-pdb"))
  private val lonely = DrainPod("shop", "lonely", "u-lonely", null, DrainFate.BARE)
  private val proxy = DrainPod("kube-system", "proxy", "u-proxy", "DaemonSet proxy", DrainFate.DAEMON_SET)

  /** What the read of the room on the other nodes answers, and how often it was made. */
  private var noRoom: () -> NoRoom? = { null }
  private var roomReads = 0

  private var plan = DrainPlan("n1", cordoned = false, listOf(web, api, lonely, proxy))
  private var readOnly = false

  /** Every request as it left: the action, and whether it was a dry run. */
  private val sent = mutableListOf<Pair<WriteAction, Boolean>>()

  /** What the API server answers to the eviction of a pod, by UID: an HTTP code other than 201; a 429 names a budget. */
  private val refuse = mutableMapOf<String, Int>()

  /** The pods whose eviction a busy API server turns away: a 429 that names no budget. */
  private val busy = mutableSetOf<String>()

  /** The pods whose eviction gets no answer. */
  private val offline = mutableSetOf<String>()
  private var cordonRefused = false

  /** The pods still on the node at each re-read. */
  private var there = ArrayDeque<Set<String>>()
  private var rereads = 0
  private val gate = WriteGate { readOnly }

  /** [patience]: none by default, so that a held pod ends the run at once. */
  private fun drain(patience: Int = 0, now: () -> Instant = Instant::now, pause: suspend (Long) -> Unit = {}) =
    NodeDrain(
      "n1",
      readPlan = { plan },
      readRoom = {
        roomReads++
        noRoom()
      },
      podsThere = {
        rereads++
        if (there.size > 1) there.removeFirst() else there.firstOrNull() ?: emptySet()
      },
      write = { action, dryRun, proof ->
        gate.write(dryRun, proof) {
          sent += action to dryRun
          if (action is WriteAction.Cordon && cordonRefused) throw KubeApiException(403, "nodes \"n1\" is forbidden")
          if (action is WriteAction.Evict && action.uid in offline) throw IOException("no network")
          if (action is WriteAction.Evict && action.uid in busy) throw KubeApiException(429, "HTTP 429: Too many requests, please try again later.")
          if (action is WriteAction.Evict) refuse[action.uid]?.let { throw KubeApiException(it, if (it == 429) "Cannot evict pod as it would violate the pod's disruption budget." else "refused", budget = it == 429) }
          Sent("X", "/x", null)
        }
      },
      confirm = { proof, operation -> gate.confirmed(proof) { operation(it) } },
      patience = patience,
      pause = pause,
      now = now,
    )

  private fun evictions(real: Boolean) = sent.filter { it.first is WriteAction.Evict && it.second != real }.map { it.first.name }

  @Test
  fun theCheckDryRunsTheCordonAndEachEvictionAndNothingElse() = runTest {
    refuse["u-api"] = 429
    val d = drain()
    d.check(withBare = false)
    assertTrue(sent.all { it.second })
    assertEquals(listOf(WriteAction.Cordon("n1", cordon = true)), sent.map { it.first }.filterIsInstance<WriteAction.Cordon>())
    assertEquals(setOf("web-1", "api-1"), evictions(real = false).toSet())
    val s = d.state.value
    assertTrue(s.checked)
    assertEquals(DrainCheck(ok = true), s.checks["u-web"])
    assertTrue(s.checks.getValue("u-api").blocked)
    assertTrue(s.mayRun(withBare = false))
    assertFalse(s.cordoned)
  }

  @Test
  fun tickingTheBarePodsChecksOnlyTheNewOnes() = runTest {
    val d = drain()
    d.check(withBare = false)
    sent.clear()
    d.check(withBare = true)
    assertEquals(listOf(WriteAction.Evict("shop", "lonely", "u-lonely") to true), sent.toList())
  }

  @Test
  fun whatWasRefusedIsAskedAgainByTheNextCheck() = runTest {
    // The sign-in ended once the plan was read: the cordon and the evictions are refused.
    cordonRefused = true
    refuse["u-web"] = 401
    refuse["u-api"] = 429
    val d = drain()
    d.check(withBare = false)
    assertFalse(d.state.value.mayRun(withBare = false))
    cordonRefused = false
    refuse -= "u-web"
    sent.clear()
    d.check(withBare = false)
    // The one a budget holds has its answer already.
    assertEquals(listOf(WriteAction.Cordon("n1", cordon = true), WriteAction.Evict("shop", "web-1", "u-web")), sent.map { it.first })
    assertTrue(d.state.value.mayRun(withBare = false))
    assertEquals(DrainCheck(ok = true), d.state.value.checks["u-web"])
  }

  @Test
  fun aRefusedCordonForbidsTheRun() = runTest {
    cordonRefused = true
    val d = drain()
    d.check(withBare = false)
    assertEquals("nodes \"n1\" is forbidden", d.state.value.cordonRefused)
    assertFalse(d.state.value.mayRun(withBare = false))
  }

  @Test
  fun everyEvictionRefusedOutrightForbidsTheRunButAHeldOneDoesNot() = runTest {
    refuse["u-web"] = 403
    refuse["u-api"] = 403
    val d = drain()
    d.check(withBare = false)
    assertFalse(d.state.value.mayRun(withBare = false))
    refuse["u-api"] = 429
    val again = drain()
    again.check(withBare = false)
    assertTrue(again.state.value.mayRun(withBare = false))
  }

  @Test
  fun aNodeWithNothingToEvictCanStillBeCordoned() = runTest {
    plan = DrainPlan("n1", cordoned = false, listOf(proxy))
    val d = drain()
    d.check(withBare = false)
    assertTrue(d.state.value.mayRun(withBare = false))
    d.run(withBare = false, freshProof())
    assertEquals(listOf<Pair<WriteAction, Boolean>>(WriteAction.Cordon("n1", cordon = true) to false), sent.filter { !it.second })
    assertTrue(d.state.value.complete(withBare = false))
  }

  @Test
  fun aPodThatLandedAfterThePlanIsCheckedAndEvictedToo() = runTest {
    val late = DrainPod("shop", "web-2", "u-late", "ReplicaSet web", DrainFate.EVICT)
    val d = drain()
    d.plan()
    // Scheduled on the node between the sheet's plan and the cordon: the plan is read again once the node is cordoned.
    plan = plan.copy(pods = plan.pods + late)
    d.run(withBare = false, freshProof())
    assertEquals(listOf("web-1", "api-1", "web-2"), evictions(real = true))
    // Like every pod of the plan, its eviction passed a dry run first.
    assertEquals(listOf("web-2"), evictions(real = false))
    assertEquals(DrainStep.GONE, d.state.value.step(late))
    assertTrue(d.state.value.complete(withBare = false))
  }

  @Test
  fun aLatePodTheSheetWouldHaveWarnedAboutStays() = runTest {
    val bare = DrainPod("shop", "debug", "u-bare", null, DrainFate.BARE)
    val scratch = DrainPod("shop", "cache-2", "u-scratch", "ReplicaSet cache", DrainFate.EVICT, emptyDirs = listOf("tmp"))
    val d = drain()
    d.plan()
    plan = plan.copy(pods = plan.pods + bare + scratch)
    d.run(withBare = true, freshProof())
    // A pod without a controller or with an emptyDir the person never saw is not evicted unasked.
    assertEquals(listOf("web-1", "api-1", "lonely"), evictions(real = true))
  }

  @Test
  fun aFailedReReadIsTriedAgainByTheNextRun() = runTest {
    val late = DrainPod("shop", "web-2", "u-late", "ReplicaSet web", DrainFate.EVICT)
    var fail = true
    var reads = 0
    val d =
      NodeDrain(
        "n1",
        // The sheet's own read answers; the drain's after the cordon fails until told otherwise.
        readPlan = { if (reads++ > 0 && fail) error("timeout") else plan },
        podsThere = { emptySet() },
        write = { action, dryRun, proof -> gate.write(dryRun, proof) { sent += action to dryRun; Sent("X", "/x", null) } },
        confirm = { proof, operation -> gate.confirmed(proof) { operation(it) } },
        pause = {},
      )
    d.plan()
    plan = plan.copy(pods = plan.pods + late)
    d.run(withBare = false, freshProof())
    assertEquals(listOf("web-1", "api-1"), evictions(real = true))
    fail = false
    d.run(withBare = false, freshProof())
    assertEquals(listOf("web-1", "api-1", "web-2"), evictions(real = true))
    // Read once it answered: a third run reads no more, and the node is cordoned once.
    val answered = reads
    d.run(withBare = false, freshProof())
    assertEquals(answered, reads)
    assertEquals(1, sent.count { it.first == WriteAction.Cordon("n1", cordon = true) })
  }

  @Test
  fun aNodeCordonedBeforeTheDrainIsNotReadAgain() = runTest {
    plan = plan.copy(cordoned = true)
    var reads = 0
    val d =
      NodeDrain(
        "n1",
        readPlan = { reads++; plan },
        podsThere = { emptySet() },
        write = { action, dryRun, proof -> gate.write(dryRun, proof) { sent += action to dryRun; Sent("X", "/x", null) } },
        confirm = { proof, operation -> gate.confirmed(proof) { operation(it) } },
        pause = {},
      )
    d.plan()
    d.run(withBare = false, freshProof())
    assertEquals(1, reads)
  }

  @Test
  fun theRunCordonsThenEvictsInOrderAndWaitsForThePodsToGo() = runTest {
    there = ArrayDeque(listOf(setOf("u-web", "u-api", "u-lonely", "u-proxy"), setOf("u-api", "u-lonely", "u-proxy"), setOf("u-lonely", "u-proxy")))
    val d = drain()
    d.plan()
    d.run(withBare = false, freshProof())
    assertEquals(
      listOf(WriteAction.Cordon("n1", cordon = true), WriteAction.Evict("shop", "web-1", "u-web"), WriteAction.Evict("shop", "api-1", "u-api")),
      sent.map { it.first },
    )
    assertTrue(sent.none { it.second })
    assertEquals(3, rereads)
    val s = d.state.value
    assertEquals(DrainStep.GONE, s.step(web))
    assertEquals(DrainStep.GONE, s.step(api))
    assertEquals(DrainStep.WAITING, s.step(lonely))
    assertTrue(s.complete(withBare = false))
    assertFalse(s.complete(withBare = true))
  }

  @Test
  fun barePodsAreEvictedOnlyWhenAsked() = runTest {
    val d = drain()
    d.plan()
    d.run(withBare = true, freshProof())
    assertEquals(listOf("web-1", "api-1", "lonely"), evictions(real = true))
    assertTrue(sent.none { it.first.name == "proxy" })
  }

  @Test
  fun aCordonedNodeIsNotCordonedAgain() = runTest {
    plan = plan.copy(cordoned = true)
    val d = drain()
    d.check(withBare = false)
    d.run(withBare = false, freshProof())
    assertTrue(sent.none { it.first is WriteAction.Cordon })
    assertNull(d.state.value.cordonRequest)
  }

  @Test
  fun aHeldPodIsBlockedTheOthersGoOnAndARetryAsksAgain() = runTest {
    refuse["u-api"] = 429
    val d = drain()
    d.plan()
    d.run(withBare = false, freshProof())
    assertEquals(DrainStep.GONE, d.state.value.step(web))
    assertEquals(PodDrain(DrainStep.BLOCKED, "Cannot evict pod as it would violate the pod's disruption budget."), d.state.value.pods["u-api"])
    assertFalse(d.state.value.complete(withBare = false))

    refuse.clear()
    sent.clear()
    d.retry("u-api")
    d.run(withBare = false, freshProof())
    assertEquals(listOf<WriteAction>(WriteAction.Evict("shop", "api-1", "u-api")), sent.map { it.first })
    assertTrue(d.state.value.complete(withBare = false))
  }

  @Test
  fun aHeldPodIsAskedAgainWithinTheRunUntilItsBudgetLetsItGo() = runTest {
    refuse["u-api"] = 429
    busy += "u-web"
    var pauses = 0
    val shown = mutableListOf<DrainStep>()
    lateinit var d: NodeDrain
    d =
      drain(patience = 30) {
        shown += d.state.value.step(api)
        if (++pauses == 2 * NodeDrain.HELD_EVERY) {
          refuse.clear()
          busy.clear()
        }
      }
    d.plan()
    d.run(withBare = false, freshProof())
    assertTrue(d.state.value.complete(withBare = false))
    // Once at first, then every HELD_EVERY looks at the node, and never while it waits in between.
    assertEquals(3, evictions(real = true).count { it == api.name })
    assertEquals(List(2 * NodeDrain.HELD_EVERY) { DrainStep.BLOCKED }, shown.take(2 * NodeDrain.HELD_EVERY))
  }

  @Test
  fun aTryThatGotNoAnswerLeavesAHeldPodToTheNext() = runTest {
    refuse["u-api"] = 429
    busy += "u-web"
    val seen = mutableListOf<PodDrain?>()
    var pauses = 0
    lateinit var d: NodeDrain
    d =
      drain(patience = 30) {
        when (++pauses) {
          // The first try after the one that was held meets a server that cannot answer, the second no network.
          1 -> {
            busy.clear()
            refuse["u-web"] = 503
            offline += "u-api"
          }
          NodeDrain.HELD_EVERY + 1 -> seen += listOf(d.state.value.pods["u-web"], d.state.value.pods["u-api"])
          2 * NodeDrain.HELD_EVERY -> {
            refuse.clear()
            offline.clear()
          }
        }
      }
    d.plan()
    d.run(withBare = false, freshProof())
    assertEquals(listOf(DrainStep.BUSY, DrainStep.BLOCKED), seen.map { it?.step })
    assertTrue(d.state.value.complete(withBare = false))
  }

  @Test
  fun aLookThatFailsIsTriedAgainForAWhile() = runTest {
    var looks = 0
    fun failing(most: Int, code: Int? = null) =
      NodeDrain("n1", { plan }, { if (++looks <= most) throw (code?.let { KubeApiException(it, "refused") } ?: IOException("no network")) else emptySet() }, { _, _, _ -> Sent("X", "/x", null) }, { proof, operation -> gate.confirmed(proof) { operation(it) } }, pause = {})
    val passed = failing(NodeDrain.UNREAD_MOST - 1).also { it.plan() }
    passed.run(withBare = false, freshProof())
    assertTrue(passed.state.value.complete(withBare = false))
    looks = 0
    val busy = failing(2, 429).also { it.plan() }
    busy.run(withBare = false, freshProof())
    assertTrue(busy.state.value.complete(withBare = false))
    looks = 0
    val lost = failing(Int.MAX_VALUE).also { it.plan() }
    assertEquals("no network", runCatching { lost.run(withBare = false, freshProof()) }.exceptionOrNull()?.message)
    assertEquals(NodeDrain.UNREAD_MOST, looks)
    // A refusal says the same at every look.
    looks = 0
    val refused = failing(Int.MAX_VALUE, 403).also { it.plan() }
    assertEquals("refused", runCatching { refused.run(withBare = false, freshProof()) }.exceptionOrNull()?.message)
    assertEquals(1, looks)
  }

  @Test
  fun aRunLeavesWhatIsHeldOnceNoPodMovesForLongEnough() = runTest {
    refuse["u-api"] = 429
    val d = drain(patience = 2 * NodeDrain.HELD_EVERY)
    d.plan()
    d.run(withBare = false, freshProof())
    assertEquals(DrainStep.BLOCKED, d.state.value.step(api))
    assertEquals(DrainOutcome.Kind.HELD, d.state.value.outcome(withBare = false, said = null).kind)
    assertEquals(3, evictions(real = true).count { it == api.name })
  }

  @Test
  fun aRunStoppedWhileItAsksAgainKeepsWhatHeldThePod() = runTest {
    refuse["u-api"] = 429
    var pauses = 0
    val d = drain(patience = 30) { if (++pauses == NodeDrain.HELD_EVERY + 1) throw CancellationException("stopped") }
    d.plan()
    launch { d.run(withBare = false, freshProof()) }.join()
    assertEquals(DrainStep.BLOCKED, d.state.value.step(api))
  }

  @Test
  fun aPodAlreadyGoneOrReplacedCountsAsGoneAndAnotherFailureIsKept() = runTest {
    refuse["u-web"] = 404
    refuse["u-api"] = 409
    refuse["u-lonely"] = 500
    val d = drain()
    d.plan()
    d.run(withBare = true, freshProof())
    assertEquals(DrainStep.GONE, d.state.value.step(web))
    assertEquals(DrainStep.GONE, d.state.value.step(api))
    assertEquals(PodDrain(DrainStep.FAILED, "refused"), d.state.value.pods["u-lonely"])
  }

  @Test
  fun aPodStillOnTheNodeKeepsTheRunWaitingAndStoppingKeepsWhatWasDone() = runTest {
    there = ArrayDeque(listOf(setOf("u-web")))
    var passes = 0
    val d =
      NodeDrain("n1", { plan }, { there.first() }, { action, _, _ -> Sent("X", "/x", null).also { sent += action to false } }, { proof, operation -> gate.confirmed(proof) { operation(it) } }) {
        // Stopped by the person at the third look.
        if (++passes == 3) throw CancellationException("stopped")
      }
    d.plan()
    val job = launch { d.run(withBare = false, freshProof()) }
    job.join()
    assertTrue(job.isCancelled)
    assertEquals(DrainStep.LEAVING, d.state.value.step(web))
    assertEquals(DrainStep.GONE, d.state.value.step(api))
    assertTrue(d.state.value.cordoned)
  }

  @Test
  fun aReadOnlyClusterStopsTheRunBeforeAnythingIsSent() = runTest {
    val d = drain()
    d.plan()
    readOnly = true
    val e = runCatching { d.run(withBare = false, freshProof()) }.exceptionOrNull()
    assertTrue(e is ReadOnlyException)
    assertTrue(sent.isEmpty())
    assertFalse(d.state.value.cordoned)
  }

  @Test
  fun turningReadOnlyMidwayStopsTheEvictionsAndLeavesThePodToBeAskedAgain() = runTest {
    val d =
      NodeDrain(
        "n1",
        { plan },
        { emptySet() },
        { action, dryRun, proof ->
          gate.write(dryRun, proof) {
            sent += action to false
            if (action is WriteAction.Evict && action.uid == "u-web") readOnly = true
            Sent("X", "/x", null)
          }
        },
        { proof, operation -> gate.confirmed(proof) { operation(it) } },
        patience = 0,
        pause = {},
      )
    d.plan()
    assertTrue(runCatching { d.run(withBare = false, freshProof()) }.exceptionOrNull() is ReadOnlyException)
    assertEquals(listOf("n1", "web-1"), sent.map { it.first.name })
    assertEquals(DrainStep.WAITING, d.state.value.step(api))
  }

  @Test
  fun aRunWithoutAProofSendsNothing() = runTest {
    val d = drain()
    d.plan()
    assertTrue(runCatching { d.run(withBare = false, null) }.exceptionOrNull() is NotUnlockedException)
    assertTrue(sent.isEmpty())
    assertFalse(d.state.value.cordoned)
  }

  @Test
  fun oneProofCoversTheCordonAndEveryEvictionOfOneRunAndNoOtherRun() = runTest {
    there = ArrayDeque(listOf(emptySet()))
    val d = drain()
    d.plan()
    val proof = freshProof()
    d.run(withBare = false, proof)
    assertEquals(listOf("n1", "web-1", "api-1"), sent.filter { !it.second }.map { it.first.name })
    // The same proof again, for the pod asked again: refused, nothing more is sent.
    d.retry("u-web")
    assertTrue(runCatching { d.run(withBare = false, proof) }.exceptionOrNull() is NotUnlockedException)
    assertEquals(3, sent.count { !it.second })
    assertEquals(DrainStep.WAITING, d.state.value.step(web))
  }

  @Test
  fun anOperationThatEndedLetsNoEvictionThrough() = runTest {
    val d = drain()
    d.plan()
    var kept: Confirmed? = null
    gate.confirmed(freshProof()) { kept = it }
    assertTrue(runCatching { d.run(withBare = false, kept) }.exceptionOrNull() is NotUnlockedException)
    assertTrue(sent.isEmpty())
  }

  @Test
  fun onlyADrainWithEveryPodGoneIsDone() = runTest {
    val d = drain()
    d.plan()
    d.run(withBare = false, freshProof())
    val outcome = d.state.value.outcome(withBare = false, said = null)
    assertEquals(DrainOutcome.Kind.DONE, outcome.kind)
    assertEquals("Drained n1; it stays cordoned", outcome.notice.title.en())
    assertEquals(Cause.SUCCESS, outcome.notice.cause)
  }

  @Test
  fun aDrainLeftOnlyWithPodsABudgetHoldsIsTurnedDownNotFailed() = runTest {
    refuse["u-api"] = 429
    val d = drain()
    d.plan()
    d.run(withBare = false, freshProof())
    val outcome = d.state.value.outcome(withBare = false, said = null)
    assertEquals(DrainOutcome.Kind.HELD, outcome.kind)
    val n = outcome.notice
    assertEquals(Cause.REJECTED, n.cause)
    assertEquals(Tone.CAUTION, n.tone)
    assertEquals(Recovery.RETRY, n.recovery)
    assertEquals("Drain held by a PodDisruptionBudget", n.title.en())
    assertEquals("n1 stays cordoned; 1 pod could not be evicted: PodDisruptionBudget api-pdb allows no disruption now. Drain again once it allows a disruption, when more replicas are ready or the budget is looser.", n.body?.en())
    assertEquals("Cannot evict pod as it would violate the pod's disruption budget.", n.detail?.en())
    // Drain again, or open the one budget that holds it.
    assertEquals(listOf(Fix.RETRY, Fix.OPEN), n.fixes)
    assertEquals("api-pdb", n.source?.name?.en())
    assertEquals(Ref("PodDisruptionBudget", "shop", "api-pdb", "policy"), outcome.budget)
  }

  @Test
  fun aBudgetThatNeverLetsAPodGoIsNotWaitedFor() = runTest {
    suspend fun held(kept: BudgetKeeps, rebootNotSent: Boolean = false): String {
      plan = DrainPlan("n1", cordoned = false, listOf(api.copy(kept = kept)))
      refuse["u-api"] = 429
      val d = drain()
      d.plan()
      assertEquals("Held by PodDisruptionBudget api-pdb: " + if (kept == BudgetKeeps.ALWAYS) ALL else MORE, d.state.value.heldBy(d.state.value.plan!!.pods.single(), started = false)!!.en())
      d.run(withBare = false, freshProof())
      return d.state.value.outcome(withBare = false, said = null, rebootNotSent = rebootNotSent).notice.body!!.en()
    }
    val kept = "n1 stays cordoned; 1 pod could not be evicted: PodDisruptionBudget api-pdb keeps every pod it covers. "
    assertEquals(kept + "Drain again once there are more replicas or the budget is looser.", held(BudgetKeeps.UNTIL_MORE))
    assertEquals(kept + "Drain again once the budget is looser: more replicas would not help.", held(BudgetKeeps.ALWAYS))
    assertEquals(kept + "Reboot with the drain again once there are more replicas or the budget is looser.", held(BudgetKeeps.UNTIL_MORE, rebootNotSent = true))
    assertEquals(kept + "Reboot with the drain again once the budget is looser: more replicas would not help.", held(BudgetKeeps.ALWAYS, rebootNotSent = true))
  }

  @Test
  fun theRoomOnTheOtherNodesIsReadOnceAndNeverHoldsTheDrain() = runTest {
    val d = drain()
    d.plan()
    noRoom = {
      assertEquals("the button does not wait for it", true, d.state.value.checked)
      NoRoom(2, listOf("cpu", "memory"))
    }
    d.check(withBare = false)
    assertEquals("2 pods may not fit on the other nodes, short of cpu, memory. They stay Pending unless an autoscaler adds a node.", d.state.value.noRoom?.words?.en())
    d.check(withBare = true)
    assertEquals(1, roomReads)

    val refused = drain()
    refused.plan()
    assertEquals("1 pod may not fit on the other nodes, short of pod slots. It stays Pending unless an autoscaler adds a node.", NoRoom(1, listOf("pods")).words.en())
    noRoom = { throw KubeApiException(403, "pods is forbidden") }
    refused.check(withBare = false)
    assertEquals("what cannot be read is not said", null, refused.state.value.noRoom)
    assertEquals(true, refused.state.value.checked)
  }

  @Test
  fun theRoomReadWhilePodsAlreadyLeaveIsNotTold() = runTest {
    val d = drain()
    d.plan()
    noRoom = { NoRoom(1, listOf("cpu")).also { d.retry("u-web") } }
    d.check(withBare = false)
    assertEquals(null, d.state.value.noRoom)
    assertEquals(1, roomReads)
  }

  @Test
  fun thePodsThatWaitForSomethingComeFirstAndThoseGoneLeaveTheList() {
    val pods = listOf("a", "b", "c", "d", "e", "f").map { DrainPod("shop", it, "u-$it", "ReplicaSet $it", DrainFate.EVICT) }
    val steps = listOf(DrainStep.GONE, DrainStep.LEAVING, DrainStep.WAITING, DrainStep.BLOCKED, DrainStep.FAILED, DrainStep.BUSY)
    val s = DrainState(DrainPlan("n1", cordoned = true, pods), pods = pods.zip(steps).associate { (p, step) -> p.uid to PodDrain(step) })
    val rows = s.rows(pods, started = true)
    assertEquals(listOf("d", "e", "f", "b", "c"), rows.here.map { it.name })
    assertEquals(listOf("a"), rows.gone.map { it.name })
    assertEquals("the plan keeps its order", DrainRows(pods, emptyList()), DrainState(DrainPlan("n1", cordoned = false, pods)).rows(pods, started = false))
    assertEquals("1 of 6 pods gone, 2 held", s.progress(withBare = false).words.en())
    assertEquals("0 of 6 pods gone", DrainState(s.plan).progress(withBare = false).words.en())
  }

  @Test
  fun aPodThatTakesItsTimeToStopSaysHowLongAndWhenItIsPastIt() = runTest {
    val t = Instant.parse("2026-12-24T20:00:00Z")
    val quick = web.copy(grace = Duration.ofSeconds(30))
    val slow = api.copy(grace = Duration.ofMinutes(30), blockedBy = emptyList())
    plan = DrainPlan("n1", cordoned = false, listOf(quick, slow))
    there = ArrayDeque(listOf(setOf("u-web", "u-api"), emptySet()))
    lateinit var d: NodeDrain
    val told = mutableListOf<List<String>>()
    d =
      drain(now = { t }) {
        val s = d.state.value
        if (told.isEmpty()) for (after in listOf(0L, 50L, 90L, 1900L)) told += listOf(quick, slow).map { p -> s.stopping(p, t.plusSeconds(after)).en() }
      }
    d.plan()
    d.run(withBare = false, freshProof())
    val stopping = "Evicted; stopping…"
    val long = "Evicted; stopping, which may take 30 min"
    assertEquals(listOf(stopping, long), told[0])
    assertEquals("a few seconds late is not late", listOf(stopping, long), told[1])
    assertEquals(listOf("Still stopping after 1 min; it was given 30 s", long), told[2])
    assertEquals(listOf("Still stopping after 31 min; it was given 30 s", "Still stopping after 31 min; it was given 30 min"), told[3])
    assertEquals("not known since when", stopping, DrainState(plan, pods = mapOf("u-api" to PodDrain(DrainStep.LEAVING))).stopping(slow, t).en())
  }

  @Test
  fun aPodIsHeldInWordsOnlyWhileABudgetHoldsIt() = runTest {
    refuse["u-api"] = 429
    val d = drain()
    d.plan()
    fun words(started: Boolean) = d.state.value.heldBy(api, started)?.en()
    assertEquals("Held by PodDisruptionBudget api-pdb: it allows no disruption now", words(started = false))
    refuse.clear()
    d.check(withBare = false)
    assertNull("its dry run just passed", words(started = false))
    there = ArrayDeque(listOf(emptySet()))
    d.run(withBare = false, freshProof())
    assertNull("it is gone", words(started = true))
  }

  @Test
  fun aDrainHeldBeforeAnyPodLeftIsTurnedDownToo() = runTest {
    refuse["u-web"] = 429
    refuse["u-api"] = 429
    val d = drain()
    d.plan()
    d.run(withBare = false, freshProof())
    val outcome = d.state.value.outcome(withBare = false, said = null)
    assertEquals(DrainOutcome.Kind.HELD, outcome.kind)
    // web-1 is held by a budget the plan did not see: no name to give, nothing to open.
    assertEquals("n1 stays cordoned; 2 pods could not be evicted: their PodDisruptionBudgets allow no disruption now (among them shop/api-pdb). Drain again once they allow a disruption, when more replicas are ready or the budgets are looser.", outcome.notice.body?.en())
    assertEquals(listOf(Fix.RETRY), outcome.notice.fixes)
    assertNull(outcome.budget)
  }

  @Test
  fun aBudgetThatAllowedOneDisruptionIsNamedOnceItHoldsTheNext() = runTest {
    // web-pdb allowed one eviction at plan time: it is not in blockedBy, yet it is what holds web-2 after web-1 went.
    val web2 = DrainPod("shop", "web-2", "u-web2", "ReplicaSet web", DrainFate.EVICT, budgets = listOf("web-pdb"))
    plan = DrainPlan("n1", cordoned = false, listOf(web.copy(budgets = listOf("web-pdb")), web2))
    refuse["u-web2"] = 429
    val d = drain()
    d.plan()
    d.run(withBare = false, freshProof())
    val outcome = d.state.value.outcome(withBare = false, said = null)
    assertEquals(DrainOutcome.Kind.HELD, outcome.kind)
    assertEquals(Ref("PodDisruptionBudget", "shop", "web-pdb", "policy"), outcome.budget)
  }

  @Test
  fun budgetsOfOneNameInTwoNamespacesAreTwo() = runTest {
    val shop = DrainPod("shop", "a", "u-a", "ReplicaSet a", DrainFate.EVICT, blockedBy = listOf("pdb"))
    val blog = DrainPod("blog", "b", "u-b", "ReplicaSet b", DrainFate.EVICT, blockedBy = listOf("pdb"))
    plan = DrainPlan("n1", cordoned = false, listOf(shop, blog))
    refuse["u-a"] = 429
    refuse["u-b"] = 429
    val d = drain()
    d.plan()
    d.run(withBare = false, freshProof())
    val outcome = d.state.value.outcome(withBare = false, said = null)
    assertEquals(DrainOutcome.Kind.HELD, outcome.kind)
    // Neither is opened for the other, and each is named by its namespace.
    assertNull(outcome.budget)
    assertEquals(listOf(Fix.RETRY), outcome.notice.fixes)
    assertTrue(outcome.notice.body!!.en().contains("(among them shop/pdb, blog/pdb)"))
    assertTrue(d.state.value.outcome(withBare = false, said = null, rebootNotSent = true).notice.body!!.en().endsWith("Reboot with the drain again once they allow a disruption, when more replicas are ready or the budgets are looser."))
  }

  @Test
  fun aHeldDrainBeforeARebootSaysTheRebootWasNotSentAndOffersNoDrainAlone() = runTest {
    refuse["u-api"] = 429
    val d = drain()
    d.plan()
    d.run(withBare = false, freshProof())
    val n = d.state.value.outcome(withBare = false, said = null, rebootNotSent = true).notice
    assertEquals("Drain held, reboot not sent", n.title.en())
    assertTrue(n.body!!.en().endsWith("Reboot with the drain again once it allows a disruption, when more replicas are ready or the budget is looser."))
    assertEquals(listOf(Fix.OPEN), n.fixes)
  }

  @Test
  fun heldPodsWithAFailureThatStoppedTheRunOrPodsStillStoppingAreNotATurnDown() = runTest {
    refuse["u-api"] = 429
    val d = drain()
    d.plan()
    d.run(withBare = false, freshProof())
    assertEquals(DrainOutcome.Kind.PARTIAL, d.state.value.outcome(withBare = false, said = "connection reset").kind)
    val stopping = d.state.value.copy(pods = d.state.value.pods + ("u-web" to PodDrain(DrainStep.LEAVING)))
    assertEquals(DrainOutcome.Kind.PARTIAL, stopping.outcome(withBare = false, said = null).kind)
  }

  @Test
  fun aDrainStoppedWhilePodsStopAndOthersWaitIsPartial() = runTest {
    refuse["u-lonely"] = 500
    val d = drain()
    d.plan()
    d.run(withBare = true, freshProof())
    val s = d.state.value.copy(pods = d.state.value.pods + ("u-web" to PodDrain(DrainStep.LEAVING)) + ("u-api" to PodDrain()))
    val outcome = s.outcome(withBare = true, said = null)
    assertEquals(DrainOutcome.Kind.PARTIAL, outcome.kind)
    assertEquals("Drain of n1 not finished, 3 pods left: 1 refused, 1 still stopping, 1 not evicted. It stays cordoned", outcome.notice.body?.en())
  }

  @Test
  fun aDrainThatEvictedNothingFailed() = runTest {
    refuse["u-web"] = 429
    refuse["u-api"] = 500
    val d = drain()
    d.plan()
    d.run(withBare = false, freshProof())
    val outcome = d.state.value.outcome(withBare = false, said = null)
    assertEquals(DrainOutcome.Kind.FAILED, outcome.kind)
    // A refusal broke it: a held pod beside it does not make it a turn-down.
    assertEquals(Tone.CRITICAL, outcome.notice.tone)
    assertEquals("Drain of n1 failed, 2 pods left: 1 held by a PodDisruptionBudget, 1 refused. It stays cordoned", outcome.notice.body?.en())
  }

  @Test
  fun aDrainRefusedBeforeTheCordonFailedInTheServersWords() = runTest {
    cordonRefused = true
    val d = drain()
    d.plan()
    val said = runCatching { d.run(withBare = false, freshProof()) }.exceptionOrNull()?.message
    assertTrue(evictions(real = true).isEmpty())
    val outcome = d.state.value.outcome(withBare = false, said = said)
    assertEquals(DrainOutcome.Kind.FAILED, outcome.kind)
    assertEquals("Drain of n1 failed: nodes \"n1\" is forbidden", outcome.notice.body?.en())
  }

  @Test
  fun aRunStoppedByAFailureAfterTheCordonSaysWhat() = runTest {
    val d = drain()
    d.plan()
    d.run(withBare = false, freshProof())
    val s = d.state.value.copy(pods = d.state.value.pods + ("u-api" to PodDrain(DrainStep.LEAVING)))
    val outcome = s.outcome(withBare = false, said = "connection reset")
    assertEquals(DrainOutcome.Kind.PARTIAL, outcome.kind)
    assertEquals("Drain of n1 not finished, 1 pod left: 1 still stopping, stopped by: connection reset. It stays cordoned", outcome.notice.body?.en())
  }

  @Test
  fun aCordonedNodeWithNothingToEvictIsDrained() = runTest {
    plan = DrainPlan("n1", cordoned = true, listOf(proxy))
    val d = drain()
    d.plan()
    d.run(withBare = false, freshProof())
    assertEquals(DrainOutcome.Kind.DONE, d.state.value.outcome(withBare = false, said = null).kind)
  }

  @Test
  fun podsAskedAgainAreResetOnlyOnceTheRunHasItsProof() = runTest {
    refuse["u-api"] = 429
    val d = drain()
    d.plan()
    d.run(withBare = false, freshProof())
    val held = d.state.value.pods.getValue("u-api")
    assertEquals(DrainStep.BLOCKED, held.step)
    // The unlock turned down: the pod is not asked again and still tells what held it.
    refuse.clear()
    sent.clear()
    assertTrue(runCatching { d.run(withBare = false, null, again = listOf("u-api")) }.exceptionOrNull() is NotUnlockedException)
    assertEquals(held, d.state.value.pods["u-api"])
    assertEquals(DrainOutcome.Kind.HELD, d.state.value.outcome(withBare = false, said = null).kind)
    // A read-only cluster refuses before the proof is taken: the same.
    readOnly = true
    assertTrue(runCatching { d.run(withBare = false, freshProof(), again = listOf("u-api")) }.exceptionOrNull() is ReadOnlyException)
    assertEquals(held, d.state.value.pods["u-api"])
    readOnly = false
    d.run(withBare = false, freshProof(), again = listOf("u-api"))
    assertEquals(listOf<WriteAction>(WriteAction.Evict("shop", "api-1", "u-api")), sent.map { it.first })
    assertTrue(d.state.value.complete(withBare = false))
  }

  @Test
  fun aBusyApiServerIsNotABudget() = runTest {
    busy += "u-api"
    val d = drain()
    d.check(withBare = false)
    val check = d.state.value.checks.getValue("u-api")
    assertTrue(check.busy)
    assertFalse(check.blocked)
    assertTrue(d.state.value.mayRun(withBare = false))
    d.run(withBare = false, freshProof())
    assertEquals(DrainStep.BUSY, d.state.value.step(api))
    val outcome = d.state.value.outcome(withBare = false, said = null)
    assertEquals(DrainOutcome.Kind.PARTIAL, outcome.kind)
    assertEquals("Drain of n1 not finished, 1 pod left: 1 turned away by a busy API server. It stays cordoned", outcome.notice.body?.en())
    // Asked again once the API server has room, it goes.
    busy.clear()
    d.run(withBare = false, freshProof(), again = listOf("u-api"))
    assertTrue(d.state.value.complete(withBare = false))
  }

  @Test
  fun aDrainEveryPodOfWhichWasTurnedAwayIsNotAFailure() = runTest {
    busy += setOf("u-web", "u-api")
    val d = drain()
    d.plan()
    d.run(withBare = false, freshProof())
    val outcome = d.state.value.outcome(withBare = false, said = null)
    assertEquals(DrainOutcome.Kind.PARTIAL, outcome.kind)
    assertEquals(Tone.CAUTION, outcome.notice.tone)
    assertEquals("Drain of n1 not finished, 2 pods left: 2 turned away by a busy API server. It stays cordoned", outcome.notice.body?.en())
    // Draining again is the way on, unless a reboot was not sent: drain again from its sheet would not send it.
    assertEquals(listOf(Fix.RETRY), outcome.notice.fixes)
    assertEquals(Recovery.RETRY, outcome.notice.recovery)
    assertEquals(emptyList<Fix>(), d.state.value.outcome(withBare = false, said = null, rebootNotSent = true).notice.fixes)
  }

  @Test
  fun anUnfinishedDrainBeforeARebootSaysTheMachineWasNotRebootedAndHowOn() = runTest {
    busy += setOf("u-web", "u-api")
    val d = drain()
    d.plan()
    d.run(withBare = false, freshProof())
    val outcome = d.state.value.outcome(withBare = false, said = null, rebootNotSent = true)
    assertEquals(DrainOutcome.Kind.PARTIAL, outcome.kind)
    assertEquals(Tone.CAUTION, outcome.notice.tone)
    assertEquals("Drain not finished, reboot not sent", outcome.notice.title.en())
    assertEquals(
      "Drain of n1 not finished, 2 pods left: 2 turned away by a busy API server. It stays cordoned. The machine was not rebooted: reboot again with the drain to finish it, or without the drain.",
      outcome.notice.body?.en(),
    )
  }

  @Test
  fun wordsThatStoppedARunEndOnOnePeriodInOurSentences() = runTest {
    val said = "The cluster is read-only in Lookout."
    val d = drain()
    d.plan()
    // Stopped before the cordon.
    assertEquals(
      "Drain of n1 failed: The cluster is read-only in Lookout. The machine was not rebooted: reboot again with the drain to finish it, or without the drain.",
      d.state.value.outcome(withBare = false, said = said, rebootNotSent = true).notice.body?.en(),
    )
    // Stopped after it.
    d.run(withBare = false, freshProof())
    val s = d.state.value.copy(pods = d.state.value.pods + ("u-api" to PodDrain(DrainStep.LEAVING)))
    assertEquals("Drain of n1 not finished, 1 pod left: 1 still stopping, stopped by: The cluster is read-only in Lookout. It stays cordoned", s.outcome(withBare = false, said = said).notice.body?.en())
  }

  @Test
  fun aFailedDrainBeforeARebootSaysTheMachineWasNotRebootedAndHowOn() = runTest {
    refuse["u-web"] = 429
    refuse["u-api"] = 500
    val d = drain()
    d.plan()
    d.run(withBare = false, freshProof())
    val outcome = d.state.value.outcome(withBare = false, said = null, rebootNotSent = true)
    assertEquals(DrainOutcome.Kind.FAILED, outcome.kind)
    assertEquals(Tone.CRITICAL, outcome.notice.tone)
    assertEquals("Drain failed, reboot not sent", outcome.notice.title.en())
    // Drain again from the page would not reboot.
    assertEquals(emptyList<Fix>(), outcome.notice.fixes)
    assertEquals(Recovery.NONE, outcome.notice.recovery)
    assertEquals(
      "Drain of n1 failed, 2 pods left: 1 held by a PodDisruptionBudget, 1 refused. It stays cordoned. The machine was not rebooted: reboot again with the drain to finish it, or without the drain.",
      outcome.notice.body?.en(),
    )
  }

  @Test
  fun aBudgetAndABusyServerTogetherAreNotTurnedDownAsHeld() = runTest {
    refuse["u-api"] = 429
    busy += "u-web"
    val d = drain()
    d.plan()
    d.run(withBare = false, freshProof())
    val outcome = d.state.value.outcome(withBare = false, said = null)
    assertEquals(DrainOutcome.Kind.PARTIAL, outcome.kind)
    assertEquals("Drain of n1 not finished, 2 pods left: 1 held by a PodDisruptionBudget, 1 turned away by a busy API server. It stays cordoned", outcome.notice.body?.en())
    assertEquals(listOf(Fix.RETRY), outcome.notice.fixes)
  }

  @Test
  fun aBusyServerAndARefusalWithNothingGoneIsAFailure() = runTest {
    refuse["u-api"] = 500
    busy += "u-web"
    val d = drain()
    d.plan()
    d.run(withBare = false, freshProof())
    val outcome = d.state.value.outcome(withBare = false, said = null)
    assertEquals(DrainOutcome.Kind.FAILED, outcome.kind)
    assertEquals(Tone.CRITICAL, outcome.notice.tone)
    assertEquals(emptyList<Fix>(), outcome.notice.fixes)
  }

  @Test
  fun aDrainStoppedBeforeAnyPodMovedIsStoppedNotFailed() = runTest {
    val d = drain()
    d.plan()
    // Stopped once cordoned, before the first eviction left.
    val s = d.state.value.copy(cordoned = true)
    assertEquals(DrainOutcome.Kind.FAILED, s.outcome(withBare = false, said = null).kind)
    val outcome = s.outcome(withBare = false, said = null, stopped = true)
    assertEquals(DrainOutcome.Kind.STOPPED, outcome.kind)
    assertEquals(Tone.CAUTION, outcome.notice.tone)
    assertEquals("Drain stopped", outcome.notice.title.en())
    assertEquals("Drain of n1 stopped, 2 pods left: 2 not evicted. It stays cordoned", outcome.notice.body?.en())
    assertEquals(Recovery.NONE, outcome.notice.recovery)
    assertEquals(emptyList<Fix>(), outcome.notice.fixes)
  }

  @Test
  fun aDrainStoppedBeforeItsCordonWasAnsweredSaysTheNodeMayBeCordoned() = runTest {
    val d = drain()
    d.plan()
    val outcome = d.state.value.outcome(withBare = false, said = null, stopped = true)
    assertEquals(DrainOutcome.Kind.STOPPED, outcome.kind)
    assertEquals(Tone.CAUTION, outcome.notice.tone)
    assertEquals("Drain of n1 stopped before its cordon was answered: no pod was evicted, and the node may be cordoned", outcome.notice.body?.en())
  }

  @Test
  fun aDrainStoppedAfterSomePodsLeftIsStoppedToo() = runTest {
    val d = drain()
    d.plan()
    d.run(withBare = false, freshProof())
    val s = d.state.value.copy(pods = d.state.value.pods + ("u-api" to PodDrain(DrainStep.LEAVING)))
    val outcome = s.outcome(withBare = false, said = null, stopped = true)
    assertEquals(DrainOutcome.Kind.STOPPED, outcome.kind)
    assertEquals("Drain of n1 stopped, 1 pod left: 1 still stopping. It stays cordoned", outcome.notice.body?.en())
  }

  @Test
  fun aDrainStoppedBeforeARebootSaysTheRebootWasNotSent() = runTest {
    val d = drain()
    d.plan()
    val outcome = d.state.value.copy(cordoned = true).outcome(withBare = false, said = null, rebootNotSent = true, stopped = true)
    assertEquals(DrainOutcome.Kind.STOPPED, outcome.kind)
    assertEquals(Tone.CAUTION, outcome.notice.tone)
    assertEquals("Drain stopped, reboot not sent", outcome.notice.title.en())
    assertEquals(
      "Drain of n1 stopped, 2 pods left: 2 not evicted. It stays cordoned. The machine was not rebooted: reboot again with the drain to finish it, or without the drain.",
      outcome.notice.body?.en(),
    )
    assertEquals(emptyList<Fix>(), outcome.notice.fixes)
  }

  @Test
  fun aRebootStoppedOnceTheNodeWasDrainedSaysItWasNotSent() = runTest {
    val d = drain()
    d.plan()
    d.run(withBare = false, freshProof())
    // Stopped while etcd was counted again, after the drain and before the reboot.
    val outcome = d.state.value.outcome(withBare = false, said = null, rebootNotSent = true, stopped = true)
    assertEquals(DrainOutcome.Kind.STOPPED, outcome.kind)
    assertEquals(Tone.CAUTION, outcome.notice.tone)
    assertEquals("Stopped, reboot not sent", outcome.notice.title.en())
    assertEquals("Drained n1; it stays cordoned. The machine was not rebooted: reboot again, with or without the drain.", outcome.notice.body?.en())
  }

  @Test
  fun aDrainStoppedOnceEveryPodWasGoneIsDone() = runTest {
    val d = drain()
    d.plan()
    d.run(withBare = false, freshProof())
    assertEquals(DrainOutcome.Kind.DONE, d.state.value.outcome(withBare = false, said = null, stopped = true).kind)
  }

  @Test
  fun aDrainStoppedBeforeItsCordonBeforeARebootSaysBoth() = runTest {
    val d = drain()
    d.plan()
    val outcome = d.state.value.outcome(withBare = false, said = null, rebootNotSent = true, stopped = true)
    assertEquals("Drain stopped, reboot not sent", outcome.notice.title.en())
    assertEquals(
      "Drain of n1 stopped before its cordon was answered: no pod was evicted, and the node may be cordoned. The machine was not rebooted: reboot again with the drain to finish it, or without the drain.",
      outcome.notice.body?.en(),
    )
  }

  @Test
  fun beforeARebootAStopAfterACompleteDrainIsNotTheDrainAlone() = runTest {
    val d = drain()
    d.plan()
    d.run(withBare = false, freshProof())
    assertEquals(DrainOutcome.Kind.STOPPED, d.state.value.beforeReboot(withBare = false, failure = null, error = null, stopped = true).kind)
    // The reboot kept back by an error, after a complete drain: red, in its words.
    val kept = d.state.value.beforeReboot(withBare = false, failure = null, error = "etcd would lose its quorum", stopped = false)
    assertEquals(DrainOutcome.Kind.FAILED, kept.kind)
    assertEquals("Drained n1; it stays cordoned. The reboot was not sent: etcd would lose its quorum", kept.notice.body?.en())
    // The machine answered nothing and nothing kept the reboot back: only the drain ran.
    assertEquals(DrainOutcome.Kind.DONE, d.state.value.beforeReboot(withBare = false, failure = null, error = null, stopped = false).kind)
  }

  @Test
  fun beforeARebootAStopMidDrainIsStoppedAndAnErrorIsNot() = runTest {
    val d = drain()
    d.plan()
    val s = d.state.value.copy(cordoned = true)
    val stopped = s.beforeReboot(withBare = false, failure = null, error = null, stopped = true)
    assertEquals(DrainOutcome.Kind.STOPPED, stopped.kind)
    assertEquals("Drain stopped, reboot not sent", stopped.notice.title.en())
    val failed = s.beforeReboot(withBare = false, failure = "connection reset", error = "connection reset", stopped = false)
    assertEquals(DrainOutcome.Kind.FAILED, failed.kind)
    assertEquals("Drain failed, reboot not sent", failed.notice.title.en())
  }

  private companion object {
    const val MORE = "it keeps every pod it covers, until there are more replicas or the budget is looser"
    const val ALL = "it keeps every pod it covers, however many there are, until the budget is looser"
  }
}
