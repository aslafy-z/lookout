package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/**
 * What a page says of its object at a glance: its [headline], what is wrong ([problem]) and its [health]. It [waits]
 * when the problem is that no machine takes a pod. When it is a container that fails again and again and runs in
 * between, [crashed] is the run whose log tells why.
 */
data class ObjectState(val headline: Txt?, val problem: Txt?, val health: PageHealth?, val waits: Boolean = false, val crashed: CrashedRun? = null)

/**
 * The states of objects whose page would otherwise judge them apart from the lists that show
 * them: an object is broken, asks for a look or is under way in one way, on Now, in the list of
 * its kind and on its page.
 */
object ObjectStates {
  /**
   * An object of a kind without a page of its own, as the list of its kind reads it
   * ([CustomKinds.instance]): headed by the condition or the phase that decides its health, with
   * the words of that condition, or the message beside that phase, when it is not as expected. No headline when its status says nothing.
   */
  fun custom(obj: JsonObject): ObjectState {
    val health = CustomKinds.instance(obj).health
    val told = CustomKinds.deciding(ObjectFacts.conditions(obj))
    val headline =
      told?.let { c -> if (c.status == "True") raw(c.type) else txt(R.string.object_not_condition, c.type.lowercase()) }
        ?: (obj.text("status", "health", "status") ?: obj.text("status", "phase"))?.takeIf { it.isNotEmpty() }?.let(::raw)
        ?: CustomKinds.word(obj)?.let { raw(it.replaceFirstChar(Char::uppercase)) }
    // An object being deleted says so in its headline, which the page writes.
    if (obj.text("metadata", "deletionTimestamp") != null) return ObjectState(headline, null, PageHealth.PENDING)
    if (headline == null) (VolumeSnapshots.state(obj) ?: VolumeAttachments.state(obj))?.let { return it }
    // The worst condition heads an object that tells its state in conditions alone, as in the list of its kind.
    if (headline == null)
      ConditionReadings.of(ObjectFacts.conditions(obj)).firstOrNull()?.takeIf { it.verdict != Verdict.FINE }?.let { c ->
        val why = listOfNotNull(c.reason, c.message).joinToString(": ").ifEmpty { null }?.let(::raw)
        return ObjectState(c.short, why, if (c.verdict == Verdict.BROKEN) PageHealth.FAIL else if (c.verdict == Verdict.LOOK) PageHealth.WARN else PageHealth.PENDING)
      }
    val said = told?.let { c -> listOfNotNull(c.reason, c.message).joinToString(": ").ifEmpty { null } } ?: listOf(listOf("health", "message"), listOf("message"), listOf("reason")).firstNotNullOfOrNull { obj.text("status", *it.toTypedArray())?.ifEmpty { null } }
    return when (health) {
      InstanceHealth.FAIL -> ObjectState(headline, said?.let(::raw), PageHealth.FAIL)
      InstanceHealth.LOOK -> ObjectState(headline, said?.let(::raw), PageHealth.WARN)
      InstanceHealth.PENDING -> ObjectState(headline, said?.let(::raw), PageHealth.PENDING)
      InstanceHealth.OK, null -> ObjectState(headline, null, null)
    }
  }

  /**
   * The state of an object that reads as [own], as any kind does, once Lookout has a [page] for its kind: the page's
   * own reading replaces it, and what is under way stays so unless the page says more, or that it is stopped on purpose.
   */
  fun designed(own: ObjectState, page: KindPage): ObjectState {
    val headline = page.headline ?: return own.copy(health = page.health ?: own.health)
    return ObjectState(headline, page.problem, page.health ?: own.health.takeIf { it == PageHealth.PENDING && page.stopped == null })
  }

  /** A CronJob: whether it runs now, or when it runs next; broken while the last of its [jobs] that ended failed, or one that has not ended has a failing pod among [pods], and in need of a look when it missed a run or its runs do not end, as Now lists it. */
  fun cronJob(obj: JsonObject, jobs: List<JsonObject>, now: Instant, pods: List<KubePod> = emptyList()): ObjectState {
    val next = obj.text("spec", "schedule")?.let { CronSchedule.parse(it, obj.text("spec", "timeZone")) }?.next(now, RUN_WITHIN)
    val headline =
      when {
        obj.text("spec", "suspend") == "true" -> txt(R.string.state_suspended)
        !(obj.at("status", "active") as? JsonArray).isNullOrEmpty() -> txt(R.string.object_job_running)
        next != null -> txt(R.string.object_cron_next, ObjectFacts.age(Duration.between(now, next)))
        else -> null
      }
    val problem = if (failingNow(jobs, pods) != null) txt(R.string.object_cron_failing) else txt(R.string.object_cron_failed).takeIf { lastFailed(jobs) != null }
    if (problem != null) return ObjectState(headline, problem, PageHealth.FAIL)
    val look = MissedRuns.of(obj, now)?.let { MissedRuns.words(it, now) } ?: EndlessRuns.of(obj, now)?.let { EndlessRuns.words(it, now) }
    return ObjectState(headline, look, PageHealth.WARN.takeIf { look != null })
  }

  /** Why the last of [jobs] that ended failed, when it did: all there is to tell once no pod of it is left ([cronJobBlames]). */
  fun cronJobWhy(jobs: List<JsonObject>): Txt? = lastFailed(jobs)?.let(Jobs::why)

  /**
   * The pod of [pods] that tells why a CronJob is broken as [cronJob] says it: the failing one of its run under way,
   * else that of the last run, which failed. A run leaves a pod for each try: the last one tells. Null once it is gone.
   */
  fun cronJobBlames(jobs: List<JsonObject>, pods: List<KubePod>): KubePod? =
    failingNow(jobs, pods) ?: lastFailed(jobs)?.let(::refOf)?.let { run -> lastFailing(pods) { it == run } }

  private fun failingNow(jobs: List<JsonObject>, pods: List<KubePod>): KubePod? {
    val underWay = jobs.filter { Jobs.ended(it) == null }.mapTo(HashSet(), ::refOf)
    return lastFailing(pods) { it in underWay }
  }

  /** The newest of [pods] that fails, among those of a run that is [asked]. */
  private fun lastFailing(pods: List<KubePod>, asked: (WorkloadRef) -> Boolean): KubePod? =
    pods.filter { it.problem != null && asked(it.workload) }.maxByOrNull { it.metadata.creationTimestamp.orEmpty() }

  /** The last of [jobs] that ended, when it failed. */
  private fun lastFailed(jobs: List<JsonObject>): JsonObject? =
    jobs.filter { Jobs.ended(it) != null }.maxByOrNull { it.text("metadata", "creationTimestamp").orEmpty() }?.takeIf { Jobs.ended(it)?.text("type") == Jobs.FAILED }

  private fun refOf(job: JsonObject) = WorkloadRef("Job", job.text("metadata", "namespace").orEmpty(), job.text("metadata", "name").orEmpty())

  /**
   * A workload with a pod of [pods] no node takes, and why ([Scheduling]): under way at first,
   * then a look, as Now lists it past [Attention.PENDING_GRACE]. One whose pods are only held before
   * that ([PodTrouble.gated]) stays under way: a queue may take its time. Null when every pod has its node.
   */
  fun unscheduled(pods: List<KubePod>, now: Instant): ObjectState? {
    val waiting = pods.filter { it.isUnschedulable }
    val said = waiting.firstNotNullOfOrNull(PodTrouble::noNode) ?: return pods.firstNotNullOfOrNull(PodTrouble::gated)?.let { ObjectState(null, it, PageHealth.PENDING) }
    val long = waiting.any { p -> p.startedAt?.let { Duration.between(it, now) > Attention.PENDING_GRACE } != false }
    return ObjectState(null, said, if (long) PageHealth.WARN else PageHealth.PENDING, waits = true)
  }

  /** Whether that no machine takes some of [pods] is all that lasts about them: a node on its way then ends it. */
  fun onlyWaits(pods: List<KubePod>, events: Collection<KubeEvent>, now: Instant): Boolean = lasting(pods.filterNot { it.isUnschedulable }, null, events, now) == null

  /**
   * What lasts about [pods] and the workload they are of, past the graces of Now and with its
   * severity ([Attention.items]): the worst of it. [count] is what that workload has and wants,
   * null on the page of a pod, and [events] are those about the object of the page. Null while
   * nothing lasts, and for a pod that fails, whose reason the page tells itself.
   */
  fun lasting(pods: List<KubePod>, count: ReplicaCount?, events: Collection<KubeEvent>, now: Instant): ObjectState? {
    val items = Attention.items(pods, emptyList(), now, warnings = EventFold.lastPodWarnings(events), replicas = listOfNotNull(count), workloadWarnings = EventFold.lastWorkloadWarnings(events))
    val worst = items.minByOrNull { it.severity } ?: return null
    fun since(text: Int, at: String, said: Txt?) = listOfNotNull(txt(text, ObjectFacts.age(Duration.between(Instant.parse(at), now))), said).joined("\n")
    val said =
      when (worst) {
        is AttentionItem.Unschedulable -> worst.why
        is AttentionItem.StuckStarting -> PodTrouble.atInit(pods.filter { it.metadata.name in worst.pods }, now) ?: since(R.string.object_starting_for, worst.since, worst.warning?.let(::raw))
        is AttentionItem.NotReadyWorkload -> since(R.string.object_not_ready_for, worst.since, worst.gate?.let(PodTrouble::gate) ?: worst.warning?.let(::raw))
        is AttentionItem.StuckDeletion -> since(R.string.object_terminating_for, worst.since, null)
        is AttentionItem.ShortWorkload -> raw(worst.cause)
        is AttentionItem.EvictedAgain -> Evictions.said(pods.filter { it.workload == worst.workload }, now)
        is AttentionItem.RestartsAgain -> RepeatedFailures.said(worst, now)
        else -> return null
      }
    val crashed = if (worst is AttentionItem.RestartsAgain) RepeatedFailures.crashed(pods.filter { it.workload == worst.workload }, now) else null
    return ObjectState(null, said, if (worst.severity == Severity.FAIL) PageHealth.FAIL else PageHealth.WARN, waits = worst is AttentionItem.Unschedulable, crashed = crashed)
  }

  /**
   * A pod, as its page and each row that lists it among what an object is made of tell it: broken
   * when a container fails or when it was stopped for good, else as [lasting] says, else under way
   * while it goes, waits for a node, starts or is not ready. Its headline says what it is at; a pod
   * as expected has none, nor has one that was replaced. [events] are those about it.
   */
  fun pod(pod: KubePod, events: Collection<KubeEvent>, now: Instant): ObjectState {
    val failing = pod.problem?.takeIf { !pod.lost }?.let(::raw) ?: if (pod.replaced || pod.metadata.deletionTimestamp != null) null else PodTrouble.stopped(pod)
    if (failing != null) return ObjectState(null, failing, PageHealth.FAIL)
    // One being deleted says in its headline for how long, and what holds it: under it stands only why its kubelet does not stop it.
    lasting(listOf(pod), null, events, now)?.let { return it.copy(headline = stage(pod, now), problem = if (pod.metadata.deletionTimestamp == null) it.problem else PodDeletion.refused(pod, events)) }
    return if (PageHealth.underWay(pod, now)) ObjectState(stage(pod, now), null, PageHealth.PENDING) else ObjectState(null, null, null)
  }

  /** What a pod that is not settled is at: going, what holds it, why no node has it, what it starts with, the gate that keeps it out, or how many of its containers are ready. */
  private fun stage(pod: KubePod, now: Instant): Txt =
    PodDeletion.said(pod, now)
      ?: PodTrouble.gated(pod)
      ?: (pod.status.conditions.firstOrNull { it.type == "PodScheduled" && it.status == "False" }?.reason ?: pod.starting ?: "Pending".takeIf { pod.status.phase == it })?.let(::raw)
      ?: pod.closedGate?.let(PodTrouble::gate)
      ?: containersReady(pod)

  /** How many of a pod's containers are ready, its sidecars counted as Kubernetes counts them. */
  fun containersReady(pod: KubePod): Txt = pod.readyContainers.let { (ready, of) -> txt(R.string.object_containers_ready, ready, of) }

  /**
   * A [claim] without its volume: that no class makes it, else the last warning of [events], those
   * about it (why its provisioner makes none), else what it waits for ([wait]). Pending, it is as
   * [pending] says; one that lost its volume is broken.
   */
  fun unbound(claim: Claim, events: Collection<KubeEvent>, listed: List<AttentionItem>?, now: Instant, wait: ClaimWait? = null): ObjectState {
    val silent = if (claim.status.phase == "Lost") R.string.object_claim_lost else R.string.object_claim_not_bound
    val warned = EventFold.lastClaimWarnings(events).values.firstOrNull()?.let(::raw)
    val classless = if (wait?.noClass == true) wait.words else null
    return ObjectState(null, classless ?: warned ?: wait?.words ?: txt(silent), if (claim.status.phase == "Pending") pending(claim, listed, now) else PageHealth.FAIL)
  }

  /** A claim still Pending: under way, then a look once Now lists it, from its own reads ([listed], null before) or from what [claim] says alone. */
  fun pending(claim: Claim, listed: List<AttentionItem>?, now: Instant): PageHealth {
    val told = (listed.orEmpty() + Attention.claims(listOf(claim), null, now)).any { it is AttentionItem.PendingClaim && it.namespace == claim.metadata.namespace && it.name == claim.metadata.name }
    return if (told) PageHealth.WARN else PageHealth.PENDING
  }

  /** A claim by how full its volume is, as Now lists it ([Attention.volumes]); null while it has room, or when that is not known. */
  fun filling(fill: ClaimFill?): ObjectState? =
    fill?.let { Attention.volumes(VolumeUse(mapOf("" to it))) }?.firstNotNullOfOrNull { it as? AttentionItem.VolumeFilling }?.let { v ->
      val inodes = v.inodePercent ?: 0
      val said = if (inodes > v.percent) txt(R.string.object_claim_inodes, inodes) else txt(R.string.object_claim_filling, v.percent)
      ObjectState(null, said, if (v.severity == Severity.FAIL) PageHealth.FAIL else PageHealth.WARN)
    }

  /**
   * A bound claim, by its [growth] and by how full its volume is ([filling]): one that grows says
   * from what to what, and why it does not get there by the last of its [events]. A volume that
   * fills stays as Now lists it until it has grown. [mounted] is whether a pod mounts it, which
   * the filesystem waits for; null when that is not known.
   */
  fun bound(growth: ClaimGrowth?, mounted: Boolean?, filling: ObjectState?, events: Collection<KubeEvent>): ObjectState? {
    if (growth == null) return filling
    val said = if (growth.onNode && mounted == false) txt(R.string.object_claim_grows_mounted, growth.to) else txt(R.string.object_claim_growing, growth.from, growth.to)
    val failure = EventFold.lastClaimWarnings(events.filter { it.reason in ClaimGrowth.FAILURES }).values.firstOrNull()
    val health =
      when {
        growth.refused || filling?.health == PageHealth.FAIL -> PageHealth.FAIL
        failure != null || filling != null -> PageHealth.WARN
        else -> PageHealth.PENDING
      }
    return ObjectState(said, failure?.let(::raw) ?: txt(R.string.object_claim_growth_refused).takeIf { growth.refused } ?: filling?.problem, health)
  }

  /** What happens to the data of a claim that goes, by the reclaim [policy] of its volume; null when that is not known. */
  fun fate(policy: String?): Txt? =
    when (policy) {
      "Delete" -> txt(R.string.claim_data_goes)
      "Retain" -> txt(R.string.claim_data_stays)
      else -> null
    }

  /** How far ahead a CronJob's next run is looked for. */
  private val RUN_WITHIN: Duration = Duration.ofDays(31)
}
