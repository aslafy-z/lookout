package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.ComingUp
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.EntryList
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.KindPages
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.LabelSelectors
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.kube.QuietNow
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.ResourceTypes
import casa.nerds.lookout.kube.WorkloadRef
import casa.nerds.lookout.kube.WriteEnd
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.row
import casa.nerds.lookout.kube.failedStat
import casa.nerds.lookout.kube.countStat
import casa.nerds.lookout.kube.failedCountStat
import casa.nerds.lookout.kube.startedRow
import casa.nerds.lookout.kube.stat
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.clockOf
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.plus
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Designed pages for the kinds of Kopiur (`kopiur.home-operations.com`), the Kopia backup
 * operator, and what of them needs a person. Each reads one object's JSON, with the objects
 * around it a page lists: the Snapshots of a SnapshotSchedule, a SnapshotPolicy or a repository,
 * and whether the mover Job of a Snapshot or a Restore is still there.
 */
object KopiurPages {
  const val GROUP = "kopiur.home-operations.com"

  /** Kopiur labels a Snapshot with the SnapshotPolicy it runs (`config`), the schedule that made it and how it was made. */
  const val POLICY_LABEL = "$GROUP/config"
  const val SCHEDULE_LABEL = "$GROUP/schedule"
  const val ORIGIN_LABEL = "$GROUP/origin"
  const val REPLICATION_LABEL = "$GROUP/snapshot-replication"

  /** A failed snapshot older than this is told by its schedule's page, not on Now. */
  val FAILED_RECENT: Duration = Duration.ofDays(1)

  /** A restore that runs longer than this is held by something. */
  val RESTORE_STUCK: Duration = Duration.ofHours(6)

  /** A schedule whose next run is past by this much does not fire. */
  val LATE: Duration = Duration.ofMinutes(30)

  /** A snapshot, a restore or a repository waits this long for something Kopiur names before it needs a person. */
  val WAIT_GRACE: Duration = Duration.ofMinutes(15)

  /** The phases of a Snapshot that ended well: Unchanged is a run that found nothing new to save. */
  private val SNAPSHOT_OK = setOf("Succeeded", "Unchanged", "Discovered")

  /** The phases of a Snapshot that has a kopia snapshot in its repository: an Unchanged run owns none, its predecessor holds the data. */
  private val SNAPSHOT_HELD = setOf("Succeeded", "Discovered")

  /**
   * What a page lists beside the object. [job] is whether the mover Job of a Snapshot or a Restore
   * is still there, [uses] what mounts the claim a Restore wrote. [held] are the Snapshots that name a Repository or a ClusterRepository
   * ([heldBy]), from every namespace read; null when they could not be read. [policyGone] is
   * whether the SnapshotPolicy a SnapshotSchedule names does not exist.
   */
  data class Related(val snapshots: List<JsonObject>? = emptyList(), val job: Boolean = false, val held: List<JsonObject>? = null, val uses: Uses? = null, val policyGone: Boolean = false)

  /** The claim a Restore wrote in [namespace], and beside it the one its snapshot was taken from, where it is known. */
  data class Written(val namespace: String, val claim: String, val source: String?)

  /** What mounts the claim a Restore wrote ([now]), and what mounts [source], the claim its snapshot was taken from ([before]). */
  data class Uses(val now: List<WorkloadRef>, val source: String?, val before: List<WorkloadRef>)

  /** The page of [kind], or null when Lookout has none for it. */
  fun of(kind: String, obj: JsonObject, now: Instant, related: Related = Related()): KindPage? =
    when (kind) {
      "SnapshotSchedule" -> schedule(obj, related.snapshots.orEmpty(), now, related.policyGone)
      "SnapshotPolicy" -> policy(obj, related.snapshots, now)
      "Snapshot" -> snapshot(obj, now, related.job)
      "Restore" -> restore(obj, now, related.job, related.uses)
      "Repository", "ClusterRepository" -> repository(kind, obj, now, related.held)
      "Maintenance" -> maintenance(obj, now)
      "RepositoryReplication", "SnapshotReplication" -> replication(kind, obj, now, related.snapshots.orEmpty())
      else -> null
    }

  /** The label selector of the Snapshots a page of [kind] named [name] lists, or null for a kind that lists none. */
  fun snapshotsOf(kind: String, name: String): String? =
    when (kind) {
      "SnapshotSchedule" -> "$SCHEDULE_LABEL=$name"
      "SnapshotPolicy" -> "$POLICY_LABEL=$name"
      "SnapshotReplication" -> "$REPLICATION_LABEL=$name"
      else -> null
    }

  /**
   * The repository a Snapshot goes to, as Kopiur resolves it: the one its run froze, the one it
   * pins (a copy of a SnapshotReplication, a child of a policy of several repositories), the
   * repository whose catalog made it (a discovered snapshot, owned by it), else the one of its
   * policy in [policies], for a snapshot that has not run yet.
   */
  fun repositoryOf(snapshot: JsonObject, policies: List<JsonObject>): Ref? {
    val ns = snapshot.namespace()
    repositoryRef(snapshot.at("status", "resolved", "repository") ?: snapshot.at("spec", "repository"), ns)?.let { return it }
    snapshot.list("metadata", "ownerReferences").firstOrNull { o -> o.text("apiVersion")?.startsWith("$GROUP/") == true && o.text("kind").let { it == "Repository" || it == "ClusterRepository" } }?.let { o ->
      return Ref(o.text("kind")!!, if (o.text("kind") == "ClusterRepository") null else ns, o.text("name").orEmpty(), GROUP)
    }
    val policy = policyBehind(snapshot) ?: return null
    val recipe = policies.firstOrNull { it.namespace() == policy.namespace && it.text("metadata", "name") == policy.name } ?: return null
    return repositoryRef(recipe.at("spec", "repository"), policy.namespace)
  }

  /** The Snapshots of [snapshots] that go to the Repository or ClusterRepository [repository]: see [repositoryOf]. */
  fun heldBy(kind: String, repository: JsonObject, snapshots: List<JsonObject>, policies: List<JsonObject>): List<JsonObject> {
    val me = Ref(kind, if (kind == "ClusterRepository") null else repository.namespace(), repository.text("metadata", "name").orEmpty(), GROUP)
    return snapshots.filter { repositoryOf(it, policies) == me }
  }

  /**
   * The namespaces whose Snapshots a repository's page reads where the whole cluster cannot be
   * listed: a Repository's own, the ones a ClusterRepository allows by name.
   */
  fun namespacesOf(kind: String, repository: JsonObject): List<String> =
    if (kind == "ClusterRepository") repository.list("spec", "allowedNamespaces", "list").mapNotNull { it.text() } else listOfNotNull(repository.namespace())

  /** The mover Job of a Snapshot or a Restore: Kopiur names it after the object, in [Ref.namespace] where it ran. */
  fun job(kind: String, obj: JsonObject): Ref? {
    if (kind != "Snapshot" && kind != "Restore") return null
    val name = obj.text("status", "job", "name") ?: obj.text("metadata", "name") ?: return null
    val ns = obj.text("status", "job", "namespace") ?: obj.text("status", "execution", "namespace") ?: obj.namespace() ?: return null
    return Ref("Job", ns, name)
  }

  /** What the Restore [obj] wrote; null until it completed. Kopiur saves the claim `data` under the path `/pvc/data` unless told another. */
  fun written(obj: JsonObject): Written? {
    if (obj.text("status", "phase") != "Completed") return null
    val target = obj.at("spec", "target")
    val into = target?.at("pvcRef") ?: obj.at("status", "target", "pvcRef")
    val claim = target?.at("pvc").text("name") ?: into.text("name") ?: return null
    val source = obj.text("status", "resolved", "identity", "sourcePath")?.takeIf { it.startsWith(CLAIM_PATH) }?.removePrefix(CLAIM_PATH)
    return Written(into.text("namespace") ?: obj.namespace() ?: return null, claim, source?.takeIf { it.isNotEmpty() && '/' !in it && it != claim })
  }

  /** What mounts the claims of [written] among [pods], those of its namespace: the movers of Kopiur and the pods that ended are left out. */
  fun uses(written: Written, pods: List<KubePod>): Uses {
    val lasting = pods.filter { p -> p.metadata.deletionTimestamp == null && p.status.phase !in ENDED && p.metadata.labels.keys.none { it.startsWith(GROUP) } }
    fun of(claim: String) = lasting.filter { p -> p.spec.volumes.any { it.persistentVolumeClaim?.claimName == claim } }.map { it.workload }.distinct()
    return Uses(of(written.claim), written.source, written.source?.let(::of).orEmpty())
  }

  private const val CLAIM_PATH = "/pvc/"
  private val ENDED = setOf("Succeeded", "Failed")

  // Schedules

  /** The SnapshotPolicy a SnapshotSchedule or a Snapshot names, in its own namespace unless it says another; null for a schedule that picks its policies by label. */
  fun policyOf(obj: JsonObject): Ref? {
    val ref = obj.at("spec", "policyRef")
    return ref.text("name")?.let { Ref("SnapshotPolicy", ref.text("namespace") ?: obj.namespace(), it, GROUP) }
  }

  /** The policy [snapshot] was made from: the one it names, else that of its label. */
  private fun policyBehind(snapshot: JsonObject): Ref? = policyOf(snapshot) ?: snapshot.text("metadata", "labels", POLICY_LABEL)?.let { Ref("SnapshotPolicy", snapshot.namespace(), it, GROUP) }

  /** When a SnapshotSchedule runs next, as Kopiur worked it out; null for a suspended one. */
  fun nextRun(obj: JsonObject): Instant? = if (obj.text("spec", "schedule", "suspend") == "true") null else time(obj.at("status", "nextSchedule", "at"))

  /**
   * The next snapshot of each SnapshotSchedule of a list answer within [within] of [now], the
   * soonest first, for "Coming up". A run that is due already is not told.
   */
  fun runsAhead(schedules: List<JsonObject>, now: Instant, within: Duration = QuietNow.RUN_AHEAD): List<ComingUp.Run> =
    schedules
      .mapNotNull { s ->
        val at = nextRun(s)?.takeIf { it.isAfter(now) && !it.isAfter(now.plus(within)) } ?: return@mapNotNull null
        ComingUp.Run("SnapshotSchedule", s.namespace().orEmpty(), s.text("metadata", "name").orEmpty(), at, GROUP)
      }
      .sortedWith(compareBy({ it.at }, { it.namespace }, { it.name }))

  /** A cron in words where it has a common shape, in its time zone; Kopiur's `H` (a minute or hour picked per schedule) is shown as written. */
  private fun cronWords(cron: String, zone: String?): Txt? = VeleroCron.parse(if (zone.isNullOrEmpty()) cron else "CRON_TZ=$zone $cron")?.words()

  /** A SnapshotSchedule: its cron in words, when it runs next, its last run and how it went, its policy, and the snapshots it made, the worst first. [policyGone]: that policy does not exist. */
  fun schedule(obj: JsonObject, snapshots: List<JsonObject> = emptyList(), now: Instant = Instant.now(), policyGone: Boolean = false): KindPage {
    val ns = obj.namespace()
    val spec = obj.at("spec")
    val plan = spec?.at("schedule")
    val status = obj.at("status")
    val cron = plan.text("cron").orEmpty()
    val zone = plan.text("timezone") ?: status?.at("nextSchedule").text("timezone")
    val suspended = plan.text("suspend") == "true"
    val next = nextRun(obj)
    val last = time(status?.at("lastSchedule", "at"))
    val lastName = status?.at("lastSchedule", "snapshotRef").text("name")
    val lastSnapshot = snapshots.firstOrNull { it.text("metadata", "name") == lastName }
    val lastOk = time(status?.at("lastSuccessfulSchedule", "at"))
    val failures = status.int("consecutiveFailures") ?: 0
    val policy = policyOf(obj)
    val stalled = condition(obj, "Stalled")?.takeIf { it.text("status") == "True" }
    val trouble = scheduleTrouble(obj, now, policyGone) ?: failedSnapshots(snapshots, now).firstOrNull()?.let { f -> KopiurTrouble.Found(failedLine(f, now), true, KopiurTrouble.SNAPSHOT_FAILED) }
    val stats =
      listOfNotNull(
        when {
          suspended -> stat(txt(R.string.kopiur_suspended), R.string.stat_velero_next_run)
          next != null -> stat(if (next.isAfter(now)) raw(ObjectFacts.age(Duration.between(now, next))) else txt(R.string.time_now), R.string.stat_velero_next_run)
          else -> null
        },
        stat(last?.let { ObjectFacts.ago(it, now) } ?: txt(R.string.word_never), R.string.stat_kopiur_last_run, trouble != null),
        countStat(snapshots.size, R.plurals.stat_kopiur_snapshots),
        // Kopiur counts the fires that failed, not the snapshots: a zero beside failed snapshots would contradict them.
        failures.takeIf { it > 0 }?.let { failedStat(it, R.string.stat_kopiur_failures) },
      )
    val rows =
      listOfNotNull(
        // Kopiur's Ready message, unless the problem line tells why it stalled.
        notReady(obj)?.takeIf { stalled == null },
        row(R.string.label_velero_cron, listOfNotNull(raw(cron), cronWords(cron, zone)).joined(" · ")),
        zone?.let { row(R.string.label_kopiur_timezone, it) },
        plan.text("jitter")?.let { row(R.string.label_kopiur_jitter, it) },
        next?.let { row(R.string.label_velero_next_run, listOfNotNull(txt(R.string.velero_due).takeIf { _ -> !it.isAfter(now) }, clockOf(it, now)).joined(" · ")) },
        last?.let { at -> row(R.string.label_kopiur_last_run, listOfNotNull(clockOf(at, now), lastSnapshot?.let { snapshotPhase(it.text("status", "phase")) }).joined(" · ")) },
        lastOk?.let { row(R.string.label_kopiur_last_success, ObjectFacts.moment(it, now)) },
        policy?.let { row(R.string.label_kopiur_policy, it.name) },
        LabelSelectors.text(spec?.at("policySelector"))?.let { row(R.string.label_kopiur_policies, it) },
        plan.text("concurrencyPolicy")?.let { row(R.string.label_kopiur_concurrency, it) },
        plan.text("runOnCreate")?.takeIf { it == "true" }?.let { row(R.string.label_kopiur_run_on_create, txt(R.string.word_on)) },
        plan.text("startingDeadlineSeconds")?.toLongOrNull()?.let { row(R.string.label_kopiur_deadline, ObjectFacts.age(Duration.ofSeconds(it))) },
        spec.text("failedJobsHistoryLimit")?.let { row(R.string.label_kopiur_failed_kept, it) },
      )
    val entries = snapshotEntries(snapshots, now)
    return KindPage(
      stats,
      rows,
      txt(R.string.list_kopiur_snapshots).takeIf { entries.isNotEmpty() },
      entries,
      headline =
        txt(
          when {
            suspended -> R.string.kopiur_schedule_suspended
            trouble?.trouble == KopiurTrouble.SCHEDULE_BLOCKED -> R.string.kopiur_schedule_blocked
            trouble != null -> R.string.velero_schedule_needs_look
            else -> R.string.kopiur_schedule_active
          }
        ),
      problem = stalled?.text("message")?.let(::raw) ?: trouble?.message,
      links =
        listOfNotNull(
          policy?.takeUnless { policyGone }?.let { txt(R.string.link_kopiur_policy) to it },
          lastName?.let { txt(R.string.link_kopiur_last_snapshot) to Ref("Snapshot", ns, it, GROUP) },
        ),
      health = PageHealth.WARN.takeIf { trouble != null && !trouble.failing },
      stopped = txt(R.string.state_suspended).takeIf { suspended },
    )
  }

  // Policies

  /** A SnapshotPolicy: what it backs up, into which repository, how long it keeps, its last snapshot and verification, and its snapshots, not counted when they could not be [read] (null). */
  fun policy(obj: JsonObject, read: List<JsonObject>? = emptyList(), now: Instant = Instant.now()): KindPage {
    val snapshots = read.orEmpty()
    val ns = obj.namespace()
    val spec = obj.at("spec")
    val status = obj.at("status")
    val suspended = spec.text("suspend") == "true"
    val lastOk = time(status?.at("lastSuccessfulSnapshot"))
    val verified = time(status?.at("lastVerified"))
    val repositories = (listOfNotNull(spec?.at("repository")) + spec.list("repositories")).mapNotNull { repositoryRef(it, ns) }.distinct()
    val claims = spec.list("sources").mapNotNull { it.at("pvc").text("name") }
    val resolved = status.list("resolved", "sources").mapNotNull { it.text("pvc") }
    val retention = spec?.at("retention")
    val keep =
      listOf("keepLatest" to R.string.kopiur_keep_latest, "keepHourly" to R.string.kopiur_keep_hourly, "keepDaily" to R.string.kopiur_keep_daily, "keepWeekly" to R.string.kopiur_keep_weekly, "keepMonthly" to R.string.kopiur_keep_monthly, "keepAnnual" to R.string.kopiur_keep_annual)
        .mapNotNull { (key, id) -> retention.int(key)?.let { txt(id, it) } }
    val identity = status?.at("resolved", "identity")
    val failed = failedSnapshots(snapshots, now).firstOrNull()
    val ready = condition(obj, "Ready")
    val notReady = ready?.text("status") == "False"
    val stats =
      listOfNotNull(
        stat(lastOk?.let { ObjectFacts.ago(it, now) } ?: txt(R.string.word_never), R.string.stat_kopiur_last_snapshot, failed != null),
        stat(verified?.let { ObjectFacts.ago(it, now) } ?: txt(R.string.word_never), R.string.stat_kopiur_verified),
        (status?.at("retention").int("activeSnapshotCount") ?: read?.count { it.text("status", "phase") in SNAPSHOT_OK })?.let { stat("$it", R.string.stat_kopiur_kept) },
      )
    val rows =
      listOfNotNull(
        row(R.string.label_kopiur_repository, (status.text("repositorySummary") ?: repositories.joinToString { it.name })),
        (resolved.ifEmpty { claims }).takeIf { it.isNotEmpty() }?.let { row(R.string.label_kopiur_sources, it.joinToString("\n")) },
        spec.list("sources").mapNotNull { LabelSelectors.text(it.at("pvcSelector")) }.takeIf { it.isNotEmpty() }?.let { row(R.string.label_kopiur_selector, it.joinToString("\n")) },
        spec.list("sources").mapNotNull { it.at("nfs")?.let { n -> listOfNotNull(n.text("server"), n.text("path")).joinToString(":") } }.takeIf { it.isNotEmpty() }?.let { row(R.string.label_kopiur_nfs, it.joinToString("\n")) },
        spec.text("copyMethod")?.let { row(R.string.label_kopiur_copy_method, it) },
        keep.takeIf { it.isNotEmpty() }?.let { row(R.string.label_kopiur_retention, it.joined(" · ")) },
        identity?.text("username")?.let { u -> row(R.string.label_kopiur_identity, "$u@${identity.text("hostname").orEmpty()}") },
        spec.text("defaultDeletionPolicy")?.let { row(R.string.label_kopiur_deletion_policy, it) },
        spec?.at("compression").text("compressor")?.let { row(R.string.label_kopiur_compression, it) },
        spec?.at("verification")?.let { v -> listOfNotNull(v.at("quick")?.let { txt(R.string.kopiur_verify_quick) }, v.at("deep")?.let { txt(R.string.kopiur_verify_deep) }).takeIf { it.isNotEmpty() }?.let { row(R.string.label_kopiur_verification, it.joined(", ")) } },
        (spec.list("hooks", "beforeSnapshot").size + spec.list("hooks", "afterSnapshot").size).takeIf { it > 0 }?.let { row(R.string.label_kopiur_hooks, "$it") },
      )
    val entries = snapshotEntries(snapshots, now)
    return KindPage(
      stats,
      rows,
      txt(R.string.list_kopiur_snapshots).takeIf { entries.isNotEmpty() },
      entries,
      headline =
        txt(
          when {
            suspended -> R.string.kopiur_policy_suspended
            notReady -> R.string.state_not_ready
            failed != null -> R.string.velero_schedule_needs_look
            else -> R.string.state_ready
          }
        ),
      problem = if (notReady) ready.text("message")?.let(::raw) else failed?.let { failedLine(it, now) },
      links =
        repositories.map { txt(R.string.link_kopiur_repository) to it } +
          (resolved.mapNotNull { claim -> claim.split('/').takeIf { it.size == 2 } }.map { (n, c) -> txt(R.string.link_velero_claim) to Ref("PersistentVolumeClaim", n, c) }
            .ifEmpty { claims.map { txt(R.string.link_velero_claim) to Ref("PersistentVolumeClaim", ns, it) } }),
      health = PageHealth.WARN.takeIf { !notReady && failed != null },
      stopped = txt(R.string.state_suspended).takeIf { suspended },
    )
  }

  // Snapshots

  /** The phase of a Snapshot in words. */
  fun snapshotPhase(phase: String?): Txt =
    txt(
      when (phase) {
        null, "", "Pending" -> R.string.velero_phase_new
        "Running" -> R.string.velero_phase_backing_up
        "Succeeded" -> R.string.velero_phase_completed
        "Unchanged" -> R.string.kopiur_phase_unchanged
        "Failed" -> R.string.velero_phase_failed
        "Deleting" -> R.string.velero_phase_deleting
        "Discovered" -> R.string.kopiur_phase_discovered
        else -> return raw(phase)
      }
    )

  /** A Snapshot: how it went in words, how much it saved, from which claim, into which repository, why it failed, and the tail of its log. */
  fun snapshot(obj: JsonObject, now: Instant = Instant.now(), job: Boolean = false): KindPage {
    val ns = obj.namespace()
    val spec = obj.at("spec")
    val status = obj.at("status")
    val phase = status.text("phase")
    val stats = status?.at("stats")
    val started = time(status?.at("timing", "startTime"))
    val ended = time(status?.at("timing", "endTime"))
    val labels = obj.at("metadata", "labels")
    val schedule = labels.text(SCHEDULE_LABEL)
    val policy = policyBehind(obj)
    val repository = repositoryRef(status?.at("resolved", "repository") ?: spec?.at("repository"), ns)
    val copiedFrom = repositoryRef(status?.at("copiedFrom", "repository"), ns)
    val replication = labels.text(REPLICATION_LABEL)
    val sources = status.list("resolved", "sources").mapNotNull { it.text("pvc") }
    val identity = status?.at("snapshot", "identity")
    val failure = status?.at("failure")
    val files = listOf("filesNew", "filesModified", "filesUnchanged").mapNotNull { stats.long(it) }.takeIf { it.isNotEmpty() }?.sum()
    val tags = (spec?.at("tags") as? JsonObject).orEmpty().map { (k, v) -> "$k=${v.text().orEmpty()}" }
    val waiting = waiting(obj, now)
    return KindPage(
      listOfNotNull(
        stats.long("sizeBytes")?.let { stat(KindPages.bytes(it.toString()), R.string.stat_kopiur_size) },
        stats.long("bytesNew")?.let { stat(KindPages.bytes(it.toString()), R.string.stat_kopiur_new) },
        files?.let { countStat(it, R.plurals.stat_kopiur_files, (stats.long("filesFailed") ?: 0) > 0) },
        started?.let { stat(ObjectFacts.age(Duration.between(it, ended ?: now)), if (ended != null) R.string.stat_took else R.string.stat_running_for) },
      ),
      listOfNotNull(
        failure?.let { f -> row(R.string.label_velero_failure, listOfNotNull(f.text("kopiaErrorClass"), f.text("op")).joinToString(" · ").ifEmpty { phase.orEmpty() }) },
        failure.text("stderrTail")?.let { row(R.string.label_kopiur_stderr, it) },
        status.text("origin")?.let { row(R.string.label_kopiur_origin, origin(it)) },
        status?.at("snapshot").text("kopiaSnapshotID")?.let { row(R.string.label_kopiur_kopia_id, it) },
        identity?.text("username")?.let { u -> row(R.string.label_kopiur_identity, "$u@${identity.text("hostname").orEmpty()}:${identity.text("sourcePath").orEmpty()}") },
        sources.takeIf { it.isNotEmpty() }?.let { row(R.string.label_kopiur_sources, it.joinToString("\n")) },
        repository?.let { row(R.string.label_kopiur_repository, listOfNotNull(it.namespace, it.name).joinToString("/")) },
        copiedFrom?.let { row(R.string.label_kopiur_copied_from, listOfNotNull(it.namespace, it.name).joinToString("/")) },
        stats.long("filesFailed")?.takeIf { it > 0 }?.let { row(R.string.label_kopiur_files_failed, "$it") },
        startedRow(started, ended, now),
        ended?.let { row(R.string.label_velero_completed, ObjectFacts.moment(it, now)) },
        (spec.text("description") ?: status?.at("snapshot").text("description"))?.let { row(R.string.label_kopiur_description, it) },
        tags.takeIf { it.isNotEmpty() }?.let { row(R.string.label_kopiur_tags, it.joinToString("\n")) },
        spec.text("deletionPolicy")?.let { row(R.string.label_kopiur_deletion_policy, it) },
        (spec.text("pin") ?: status.text("pinned"))?.takeIf { it == "true" }?.let { row(R.string.label_kopiur_pinned, txt(R.string.word_yes)) },
        status?.at("job").int("attempts")?.takeIf { it > 1 }?.let { row(R.string.label_kopiur_attempts, "$it") },
        status.text("logTail")?.let { row(R.string.label_kopiur_log_tail, it) },
      ),
      headline = snapshotPhase(phase),
      phaseTold = true,
      problem =
        when {
          phase == "Failed" -> why(obj)?.let(::raw) ?: txt(R.string.velero_backup_failed)
          else -> waiting?.message
        },
      links =
        listOfNotNull(
          schedule?.let { txt(R.string.link_velero_schedule) to Ref("SnapshotSchedule", ns, it, GROUP) },
          policy?.let { txt(R.string.link_kopiur_policy) to it },
          repository?.let { txt(R.string.link_kopiur_repository) to it },
          copiedFrom?.let { txt(R.string.link_kopiur_copied_from) to it },
          replication?.let { txt(R.string.link_kopiur_replication) to Ref("SnapshotReplication", ns, it, GROUP) },
        ) +
          sources.mapNotNull { it.split('/').takeIf { p -> p.size == 2 } }.map { (n, c) -> txt(R.string.link_velero_claim) to Ref("PersistentVolumeClaim", n, c) } +
          listOfNotNull(job("Snapshot", obj)?.takeIf { job }?.let { txt(R.string.link_kopiur_job) to it }),
      health = PageHealth.WARN.takeIf { waiting != null },
    )
  }

  /** How a Snapshot was made, in words. */
  private fun origin(value: String): Txt =
    when (value) {
      "scheduled" -> txt(R.string.kopiur_origin_scheduled)
      "manual" -> txt(R.string.kopiur_origin_manual)
      "discovered" -> txt(R.string.kopiur_origin_discovered)
      "adopted" -> txt(R.string.kopiur_origin_adopted)
      "replicated" -> txt(R.string.kopiur_origin_replicated)
      else -> raw(value)
    }

  /**
   * The bytes a repository's snapshots keep under management, as Kopiur counts them in
   * `storageStats.totalSizeBytes`: the size of the newest snapshot of each source (kopia identity),
   * summed. Null when none tells its size.
   */
  private fun underManagement(saved: List<JsonObject>): Long? =
    saved
      .filter { it.at("status", "stats").long("sizeBytes") != null }
      .groupBy { s -> s.at("status", "snapshot", "identity")?.let { i -> listOf("username", "hostname", "sourcePath").map { i.text(it) } } ?: listOf(s.namespace(), s.text("metadata", "name")) }
      .values
      .takeIf { it.isNotEmpty() }
      ?.sumOf { group -> group.maxBy { ended(it) ?: Instant.MIN }.at("status", "stats").long("sizeBytes")!! }

  /** The failed snapshots first, then the ones under way, then the newest. */
  private fun snapshotEntries(snapshots: List<JsonObject>, now: Instant): List<Entry> =
    snapshots
      .sortedWith(
        compareBy<JsonObject> {
            when (it.text("status", "phase")) {
              "Failed" -> 0
              in SNAPSHOT_OK -> 2
              else -> 1
            }
          }
          .thenByDescending { started(it) ?: Instant.MIN }
      )
      .map { s ->
        val phase = s.text("status", "phase")
        val size = s.at("status", "stats").long("sizeBytes")
        Entry(
          s.text("metadata", "name").orEmpty(),
          listOfNotNull(snapshotPhase(phase), ended(s)?.let { ObjectFacts.ago(it, now) }, size?.let { raw(KindPages.bytes(it.toString())) }).joined(" · "),
          ok =
            when (phase) {
              in SNAPSHOT_OK -> true
              "Failed" -> false
              else -> null
            },
          target = Ref("Snapshot", s.namespace(), s.text("metadata", "name").orEmpty(), GROUP),
        )
      }

  // Restores

  /** The phase of a Restore in words. */
  fun restorePhase(phase: String?): Txt =
    txt(
      when (phase) {
        null, "", "Pending" -> R.string.velero_phase_new
        "Resolving" -> R.string.kopiur_phase_resolving
        "Restoring" -> R.string.velero_phase_restoring
        "Completed" -> R.string.velero_phase_completed
        "Failed" -> R.string.velero_phase_failed
        else -> return raw(phase)
      }
    )

  /**
   * A Restore: from which snapshot, into which claim, how much it wrote, why it failed, and the tail
   * of its log. Of one that completed, what mounts the claim it wrote, or that nothing does and
   * what is still on the old one.
   */
  fun restore(obj: JsonObject, now: Instant = Instant.now(), job: Boolean = false, uses: Uses? = null): KindPage {
    val ns = obj.namespace()
    val spec = obj.at("spec")
    val status = obj.at("status")
    val phase = status.text("phase")
    val source = spec?.at("source")
    val snapshotRef = source?.at("snapshotRef") ?: status?.at("resolved", "snapshotRef")
    val snapshot = snapshotRef.text("name")
    val fromPolicy = source?.at("fromPolicy")
    val identity = status?.at("resolved", "identity") ?: source?.at("identity")
    val target = spec?.at("target")
    val claim = target?.at("pvc").text("name") ?: target?.at("pvcRef").text("name") ?: status?.at("target", "pvcRef").text("name")
    val claimNs = target?.at("pvcRef").text("namespace") ?: status?.at("target", "pvcRef").text("namespace") ?: ns
    val repository = repositoryRef(status?.at("resolved", "repository") ?: spec?.at("repository"), ns)
    val started = time(status?.at("timing", "startTime"))
    val ended = time(status?.at("timing", "endTime"))
    val failure = status?.at("failure")
    val retry = status?.at("retry")
    val trouble = restoreTrouble(obj, now)
    return KindPage(
      listOfNotNull(
        status?.at("progress").long("bytesRestored")?.let { stat(KindPages.bytes(it.toString()), R.string.stat_kopiur_restored) },
        status?.at("progress").long("filesRestored")?.let { countStat(it, R.plurals.stat_kopiur_files) },
        started?.let { stat(ObjectFacts.age(Duration.between(it, ended ?: now)), if (ended != null) R.string.stat_took else R.string.stat_running_for, ended == null && Duration.between(it, now) > RESTORE_STUCK) },
      ),
      listOfNotNull(
        failure?.let { f -> row(R.string.label_velero_failure, listOfNotNull(f.text("kopiaErrorClass"), f.text("op")).joinToString(" · ").ifEmpty { phase.orEmpty() }) },
        failure.text("stderrTail")?.let { row(R.string.label_kopiur_stderr, it) },
        uses?.let { row(R.string.list_used_by, used(it)) },
        snapshot?.let { row(R.string.label_velero_snapshot, it) },
        fromPolicy?.text("name")?.let { p -> row(R.string.label_kopiur_from_policy, listOfNotNull(raw(p), fromPolicy.text("asOf")?.let(::raw), fromPolicy.text("offset")?.let { txt(R.string.kopiur_offset, it) }).joined(" · ")) },
        status.text("sourceKind")?.let { row(R.string.label_kopiur_source_kind, it) },
        (status?.at("resolved").text("kopiaSnapshotID") ?: source?.at("identity").text("snapshotID"))?.let { row(R.string.label_kopiur_kopia_id, it) },
        identity?.text("username")?.let { u -> row(R.string.label_kopiur_identity, "$u@${identity.text("hostname").orEmpty()}:${identity.text("sourcePath").orEmpty()}") },
        claim?.let { row(R.string.label_velero_claim, listOfNotNull(claimNs, it).joinToString("/") + (target?.at("pvc").text("capacity")?.let { c -> " · $c" } ?: "")) },
        target?.at("populator")?.let { row(R.string.label_kopiur_target, txt(R.string.kopiur_target_populator)) },
        repository?.let { row(R.string.label_kopiur_repository, listOfNotNull(it.namespace, it.name).joinToString("/")) },
        spec.list("selection", "paths").mapNotNull { it.text() }.takeIf { it.isNotEmpty() }?.let { row(R.string.label_kopiur_paths, it.joinToString("\n")) },
        spec?.at("options").text("enableFileDeletion")?.takeIf { it == "true" }?.let { row(R.string.label_kopiur_mirror, txt(R.string.word_on)) },
        startedRow(started, ended, now),
        ended?.let { row(R.string.label_velero_completed, ObjectFacts.moment(it, now)) },
        retry.int("attempts")?.takeIf { it > 0 }?.let { n -> row(R.string.label_kopiur_attempts, listOfNotNull(raw("$n"), time(retry?.at("nextAttemptAt"))?.let { txt(R.string.kopiur_next_attempt, ObjectFacts.age(Duration.between(now, it).coerceAtLeast(Duration.ZERO))) }).joined(" · ")) },
        status.text("logTail")?.let { row(R.string.label_kopiur_log_tail, it) },
      ),
      headline = restorePhase(phase),
      phaseTold = true,
      problem =
        when (phase) {
          "Failed" -> why(obj)?.let(::raw) ?: txt(R.string.velero_restore_failed)
          else -> trouble?.message
        },
      links =
        listOfNotNull(
          snapshot?.let { txt(R.string.link_kopiur_snapshot) to Ref("Snapshot", snapshotRef.text("namespace") ?: ns, it, GROUP) },
          fromPolicy?.text("name")?.let { txt(R.string.link_kopiur_policy) to Ref("SnapshotPolicy", fromPolicy.text("namespace") ?: ns, it, GROUP) },
          claim?.let { txt(R.string.link_velero_claim) to Ref("PersistentVolumeClaim", claimNs, it) },
          repository?.let { txt(R.string.link_kopiur_repository) to it },
          job("Restore", obj)?.takeIf { job }?.let { txt(R.string.link_kopiur_job) to it },
        ) + uses?.let { it.now.ifEmpty { it.before } }.orEmpty().filter { ResourceTypes.forKind(it.kind) != null }.map { raw(it.kind.lowercase()) to Ref(it.kind, it.namespace, it.name) },
      health = PageHealth.WARN.takeIf { trouble != null && !trouble.failing },
    )
  }

  /** How far the Restore [obj] is. */
  fun restoreWay(obj: JsonObject): Txt {
    val phase = restorePhase(obj.text("status", "phase"))
    val bytes = obj.at("status", "progress").long("bytesRestored")?.takeIf { it > 0 } ?: return phase
    return txt(R.string.kopiur_restore_way, phase, KindPages.bytes(bytes.toString()))
  }

  /** How the Restore [obj] ended; null while it runs. */
  fun restoreEnd(obj: JsonObject): WriteEnd? =
    when (obj.text("status", "phase")) {
      "Completed" -> WriteEnd(written(obj)?.let { txt(R.string.kopiur_restored, it.claim) } ?: txt(R.string.velero_restored))
      "Failed" -> WriteEnd(why(obj)?.let(::raw) ?: txt(R.string.velero_restore_failed), trouble = true)
      else -> null
    }

  private fun used(uses: Uses): Txt {
    fun said(workloads: List<WorkloadRef>) = workloads.joinToString { "${it.kind} ${it.name}" }
    if (uses.now.isNotEmpty()) return raw(said(uses.now))
    return if (uses.source == null || uses.before.isEmpty()) txt(R.string.kopiur_claim_unused) else txt(R.string.kopiur_claim_unused_old, said(uses.before), uses.source)
  }

  // Repositories

  /** The phase of a Repository or a ClusterRepository in words. */
  private fun repositoryPhase(phase: String?): Txt =
    txt(
      when (phase) {
        null, "", "Pending" -> R.string.velero_phase_new
        "Initializing" -> R.string.kopiur_phase_connecting
        "Ready" -> R.string.state_ready
        "Degraded" -> R.string.kopiur_phase_degraded
        "Failed" -> R.string.velero_phase_failed
        else -> return raw(phase)
      }
    )

  /** The conditions of a repository that answer but ask for a look, when they say so: the backend probe, the index, maintenance, the mass-deletion breaker. */
  private val REPOSITORY_ADVISORIES = listOf("BackendReachable" to "False", "MassDeletionHeld" to "True", "IndexBlobHealth" to "False", "MaintenanceConfigured" to "False")

  /**
   * A Repository or a ClusterRepository: whether Kopiur can use it and why not, where it is, the
   * Snapshots that go to it ([held], see [heldBy]) by namespace, and its maintenance.
   *
   * The snapshots it holds and their size are counted from [held]: Kopiur writes
   * `status.storageStats.snapshotCount` and `totalSizeBytes` only when its catalog scans the
   * repository (once at bootstrap, then on a spec change, on request, or with
   * `catalog.periodicRefresh`), so they stay at what that scan saw. They are told as such, with
   * the time of the scan.
   */
  fun repository(kind: String, obj: JsonObject, now: Instant = Instant.now(), held: List<JsonObject>? = null): KindPage {
    val ns = obj.namespace()
    val spec = obj.at("spec")
    val status = obj.at("status")
    val phase = status.text("phase")
    val storage = status?.at("storageStats")
    val health = status?.at("health")
    val backend = (spec?.at("backend") as? JsonObject)?.entries?.firstOrNull()
    val where =
      backend?.value?.let { b ->
        listOfNotNull(b.text("endpoint"), listOfNotNull(b.text("bucket") ?: b.text("container"), b.text("prefix")).joinToString("/").ifEmpty { null }, b.text("path"), b.text("host"), b.text("url"), b.text("remotePath"))
          .joinToString(" · ")
          .ifEmpty { null }
      }
    val secret = backend?.value?.at("auth", "secretRef") ?: spec?.at("encryption", "passwordSecretRef")
    val failures = health.int("consecutiveProbeFailures") ?: 0
    val advisory = REPOSITORY_ADVISORIES.firstNotNullOfOrNull { (type, bad) -> condition(obj, type)?.takeIf { it.text("status") == bad } }
    val trouble = repositoryTrouble(obj, now)
    val maintained = condition(obj, "MaintenanceConfigured")?.text("status") == "True"
    val maintenanceNs = if (kind == "Repository") ns else spec?.at("maintenance").text("namespace")
    val allowed = spec?.at("allowedNamespaces")
    val saved = held?.filter { it.text("status", "phase") in SNAPSHOT_HELD }
    val catalog = status?.at("catalog")
    val byNamespace = held.orEmpty().groupBy { it.namespace().orEmpty() }.toSortedMap()
    // A Repository whose snapshots are all in its own namespace lists them under one title; otherwise each namespace has its own.
    val ownOnly = kind == "Repository" && byNamespace.keys.all { it == ns }
    return KindPage(
      listOfNotNull(
        saved?.let { countStat(it.size, R.plurals.stat_kopiur_snapshots) },
        saved?.let(::underManagement)?.let { stat(KindPages.bytes(it.toString()), R.string.stat_kopiur_size) },
        storage.long("indexBlobCount")?.let { countStat(it, R.plurals.stat_kopiur_index_blobs, condition(obj, "IndexBlobHealth")?.text("status") == "False") },
        time(health?.at("lastHealthyAt"))?.let { stat(ObjectFacts.ago(it, now), R.string.stat_kopiur_healthy, failures > 0) },
      ),
      listOfNotNull(
        // A repository that is not up yet says why here; one that needs a person says it in the problem line.
        notReady(obj)?.takeIf { phase != "Ready" && trouble == null },
        row(R.string.label_kopiur_backend, listOfNotNull(status.text("backend") ?: backend?.key, where).joinToString(" · ")),
        spec.text("mode")?.let { row(R.string.label_kopiur_mode, it) },
        spec.text("suspend")?.takeIf { it == "true" }?.let { row(R.string.label_kopiur_suspended, txt(R.string.word_yes)) },
        // A list names the namespaces; a selector or `all` says how many it resolves to, as Kopiur counts them.
        allowed?.let { a ->
          a.list("list").mapNotNull { it.text() }.joinToString().ifEmpty { null }?.let { row(R.string.label_kopiur_allowed, it) }
            ?: (LabelSelectors.text(a.at("selector")) ?: a.text("all")?.let { "*" })?.let { rule ->
              row(R.string.label_kopiur_allowed, listOfNotNull(raw(rule), status.int("allowedNamespaceCount")?.let { plural(R.plurals.kopiur_namespace_count, it, it) }).joined(" · "))
            }
        },
        spec?.at("maintenance")?.let { m ->
          if (m.text("enabled") == "false") row(R.string.label_kopiur_maintenance, txt(R.string.word_off))
          else listOfNotNull(m.at("schedule", "quick").text("cron")?.let { txt(R.string.kopiur_quick_at, it) }, m.at("schedule", "full").text("cron")?.let { txt(R.string.kopiur_full_at, it) }).takeIf { it.isNotEmpty() }?.let { row(R.string.label_kopiur_maintenance, it.joined(" · ")) }
        },
        failures.takeIf { it > 0 }?.let { n -> row(R.string.label_kopiur_probe_failures, listOfNotNull(raw("$n"), time(health?.at("firstFailureAt"))?.let { ObjectFacts.ago(it, now) }).joined(" · ")) },
        time(health?.at("lastProbeAt"))?.let { row(R.string.label_kopiur_last_probe, ObjectFacts.moment(it, now)) },
        storage.long("snapshotCount")?.let { n ->
          row(
            R.string.label_kopiur_last_scan,
            listOfNotNull(
              plural(R.plurals.kopiur_snapshot_count, n.toInt(), n.toInt()),
              storage.long("totalSizeBytes")?.let { raw(KindPages.bytes(it.toString())) },
              catalog.int("discoveredBackupCount")?.takeIf { it > 0 }?.let { plural(R.plurals.kopiur_imported, it, it) },
              catalog.text("coverage")?.takeIf { it != "Complete" }?.let(::raw),
              time(catalog?.at("lastRefreshAt"))?.let { ObjectFacts.ago(it, now) },
            ).joined(" · "),
          )
        },
        status?.at("server").text("endpoint")?.let { row(R.string.label_kopiur_server, it) },
        secret?.text("name")?.let { row(R.string.label_velero_credential, listOfNotNull(secret.text("namespace"), it).joinToString("/")) },
      ),
      listTitle = txt(R.string.list_kopiur_snapshots).takeIf { ownOnly && held.orEmpty().isNotEmpty() },
      entries = if (ownOnly) snapshotEntries(held.orEmpty(), now) else emptyList(),
      lists = if (ownOnly) emptyList() else byNamespace.map { (n, snapshots) -> EntryList("ns-$n", txt(R.string.list_kopiur_snapshots_in, n), snapshotEntries(snapshots, now)) },
      headline = repositoryPhase(phase),
      phaseTold = true,
      problem = trouble?.message ?: advisory?.text("message")?.let(::raw),
      links =
        listOfNotNull(
          secret?.text("name")?.let { txt(R.string.link_secret) to Ref("Secret", secret.text("namespace") ?: ns, it) },
          maintenanceNs?.takeIf { maintained }?.let { m -> txt(R.string.link_kopiur_maintenance) to Ref("Maintenance", m, obj.text("metadata", "name").orEmpty(), GROUP) },
        ),
      health = PageHealth.WARN.takeIf { trouble?.failing != true && (trouble != null || advisory != null) },
      stopped = txt(R.string.state_suspended).takeIf { spec.text("suspend") == "true" },
    )
  }

  // Maintenance

  /** A Maintenance: when its quick and full passes last ran and run next, what they reclaimed, and the run asked by hand. */
  fun maintenance(obj: JsonObject, now: Instant = Instant.now()): KindPage {
    val ns = obj.namespace()
    val spec = obj.at("spec")
    val status = obj.at("status")
    val quick = status?.at("quick")
    val full = status?.at("full")
    val manual = status?.at("manualRun")
    val repository = repositoryRef(spec?.at("repository"), ns)
    val failures = maxOf(quick.int("consecutiveFailures") ?: 0, full.int("consecutiveFailures") ?: 0)
    val trouble = maintenanceTrouble(obj)
    fun pass(p: JsonElement?): Txt? =
      listOfNotNull(
        time(p?.at("lastRunAt"))?.let { ObjectFacts.ago(it, now) },
        time(p?.at("nextScheduledAt"))?.let { if (it.isAfter(now)) txt(R.string.kopiur_next_in, ObjectFacts.age(Duration.between(now, it))) else txt(R.string.velero_due) },
        p.long("lastContentReclaimedBytes")?.takeIf { it > 0 }?.let { txt(R.string.kopiur_reclaimed, KindPages.bytes(it.toString())) },
        p.int("consecutiveFailures")?.takeIf { it > 0 }?.let { plural(R.plurals.kopiur_failed_in_a_row, it, it) },
      ).takeIf { it.isNotEmpty() }?.joined(" · ")
    return KindPage(
      listOfNotNull(
        stat(time(quick?.at("lastRunAt"))?.let { ObjectFacts.ago(it, now) } ?: txt(R.string.word_never), R.string.stat_kopiur_quick),
        stat(time(full?.at("lastRunAt"))?.let { ObjectFacts.ago(it, now) } ?: txt(R.string.word_never), R.string.stat_kopiur_full),
        failedStat(failures, R.string.stat_kopiur_failures),
      ),
      listOfNotNull(
        repository?.let { row(R.string.label_kopiur_repository, listOfNotNull(it.namespace, it.name).joinToString("/")) },
        pass(quick)?.let { row(R.string.label_kopiur_quick, it) },
        pass(full)?.let { row(R.string.label_kopiur_full, it) },
        spec?.at("schedule", "quick").text("cron")?.let { row(R.string.label_kopiur_quick_cron, it) },
        spec?.at("schedule", "full").text("cron")?.let { row(R.string.label_kopiur_full_cron, it) },
        manual?.let { m -> row(R.string.label_kopiur_manual_run, listOfNotNull(m.text("mode")?.let(::raw), m.text("phase")?.let(::raw), (time(m.at("completedAt")) ?: time(m.at("requestedAt")))?.let { ObjectFacts.ago(it, now) }).joined(" · ")) },
        status?.at("ownership").text("owner")?.let { row(R.string.label_kopiur_owner, it) },
        status?.at("observedIndexBlobs").int("count")?.let { row(R.string.label_kopiur_index_blobs, "$it") },
      ),
      headline =
        txt(
          when {
            manual?.text("phase") == "Running" -> R.string.kopiur_maintenance_running
            trouble != null -> R.string.kopiur_maintenance_failing
            else -> R.string.kopiur_maintenance_scheduled
          }
        ),
      problem = trouble?.message,
      links = listOfNotNull(repository?.let { txt(R.string.link_kopiur_repository) to it }),
    )
  }

  // Replication

  /** A RepositoryReplication or a SnapshotReplication: from which repository to which, when it last copied, how much, when it runs next, and the snapshots a SnapshotReplication copied. */
  fun replication(kind: String, obj: JsonObject, now: Instant = Instant.now(), snapshots: List<JsonObject> = emptyList()): KindPage {
    val ns = obj.namespace()
    val spec = obj.at("spec")
    val status = obj.at("status")
    val phase = status.text("phase")
    val last = time(status?.at("lastReplicated"))
    val next = time(status?.at("nextScheduledAt"))
    val run = status?.at("lastRun")
    val source = repositoryRef(spec?.at("sourceRef"), ns)
    val destination = repositoryRef(spec?.at("destinationRef"), ns)
    val cron = spec?.at("schedule").text("cron")
    val manual = status?.at("manualRun")
    return KindPage(
      listOfNotNull(
        stat(last?.let { ObjectFacts.ago(it, now) } ?: txt(R.string.word_never), R.string.stat_kopiur_last_copy, phase == "Failed"),
        next?.let { stat(if (it.isAfter(now)) raw(ObjectFacts.age(Duration.between(now, it))) else txt(R.string.time_now), R.string.stat_velero_next_run) },
        status.long("lastReplicatedBytes")?.let { stat(KindPages.bytes(it.toString()), R.string.stat_kopiur_copied) },
        run.int("snapshotsCopied")?.let { countStat(it, R.plurals.stat_kopiur_snapshots_copied) },
        run.int("failed")?.takeIf { it > 0 }?.let { failedCountStat(it, R.plurals.stat_kopiur_copies_failed) },
      ),
      listOfNotNull(
        source?.let { row(R.string.label_kopiur_source, listOfNotNull(it.namespace, it.name).joinToString("/")) },
        (destination?.let { listOfNotNull(it.namespace, it.name).joinToString("/") } ?: status.text("destinationBackend"))?.let { row(R.string.label_kopiur_destination, it) },
        cron?.let { row(R.string.label_velero_cron, listOfNotNull(raw(it), cronWords(it, spec?.at("schedule").text("timezone"))).joined(" · ")) },
        status.long("lastReplicatedBlobs")?.let { row(R.string.label_kopiur_blobs, "$it") },
        run?.let { r -> listOfNotNull(r.int("identitiesSelected")?.let { txt(R.string.kopiur_selected, it) }, r.int("alreadyPresent")?.let { txt(R.string.kopiur_present, it) }, r.int("pruned")?.let { txt(R.string.kopiur_pruned, it) }).takeIf { it.isNotEmpty() }?.let { row(R.string.label_kopiur_last_run, it.joined(" · ")) } },
        manual?.let { m -> row(R.string.label_kopiur_manual_run, listOfNotNull(m.text("phase")?.let(::raw), (time(m.at("completedAt")) ?: time(m.at("requestedAt")))?.let { ObjectFacts.ago(it, now) }).joined(" · ")) },
      ),
      txt(R.string.list_kopiur_copies).takeIf { snapshots.isNotEmpty() },
      snapshotEntries(snapshots, now),
      headline =
        when (phase) {
          "Replicating" -> txt(R.string.kopiur_phase_replicating)
          "Succeeded" -> txt(R.string.velero_phase_completed)
          "Failed" -> txt(R.string.velero_phase_failed)
          "Suspended" -> txt(R.string.kopiur_suspended_word)
          null, "", "Pending" -> txt(R.string.velero_phase_new)
          else -> raw(phase)
        },
      phaseTold = true,
      problem = if (phase == "Failed") condition(obj, "Ready")?.text("message")?.let(::raw) ?: txt(R.string.kopiur_replication_failed) else null,
      stopped = txt(R.string.state_suspended).takeIf { phase == "Suspended" },
      links = listOfNotNull(source?.let { txt(R.string.link_kopiur_source) to it }, destination?.let { txt(R.string.link_kopiur_destination) to it }),
    )
  }

  // What needs a person

  /**
   * Why a Snapshot needs a person while it waits: it has been pending for over [WAIT_GRACE] and
   * Kopiur says why (a missing claim or credentials, a repository it cannot reach). A failed one
   * is told by [failedSnapshots].
   */
  fun waiting(obj: JsonObject, now: Instant): KopiurTrouble.Found? {
    if (obj.text("status", "phase").let { it != null && it != "Pending" }) return null
    val since = time(obj.at("metadata", "creationTimestamp")) ?: return null
    if (Duration.between(since, now) <= WAIT_GRACE) return null
    val ready = condition(obj, "Ready")?.takeIf { it.text("status") == "False" } ?: return null
    val message = ready.text("message") ?: ready.text("reason") ?: return null
    return KopiurTrouble.Found(raw(message), failing = false, KopiurTrouble.SNAPSHOT_WAITING)
  }

  /** Why a Repository or a ClusterRepository needs a person: it failed, it is degraded, or it has not come up within [WAIT_GRACE]. A suspended one is stopped on purpose. */
  fun repositoryTrouble(obj: JsonObject, now: Instant): KopiurTrouble.Found? {
    if (obj.text("spec", "suspend") == "true") return null
    val phase = obj.text("status", "phase")
    val message = condition(obj, "Ready")?.takeIf { it.text("status") != "True" }?.text("message")
    return when (phase) {
      "Ready" -> null
      "Failed" -> KopiurTrouble.Found(message?.let(::raw) ?: repositoryPhase(phase), failing = true, KopiurTrouble.REPOSITORY)
      "Degraded" -> KopiurTrouble.Found(message?.let(::raw) ?: repositoryPhase(phase), failing = false, KopiurTrouble.REPOSITORY)
      else -> {
        val since = time(obj.at("metadata", "creationTimestamp")) ?: return null
        if (Duration.between(since, now) <= WAIT_GRACE) null else KopiurTrouble.Found(message?.let(::raw) ?: repositoryPhase(phase), failing = false, KopiurTrouble.REPOSITORY)
      }
    }
  }

  /**
   * Why a SnapshotSchedule needs a person: Kopiur stalled it, the policy it names does not exist
   * ([policyGone]; told once the schedule is older than [WAIT_GRACE], as both may be applied
   * together), or its next run is past by over [LATE]. Kopiur keeps a schedule without its policy
   * Ready. A suspended one is stopped on purpose.
   */
  fun scheduleTrouble(obj: JsonObject, now: Instant, policyGone: Boolean = false): KopiurTrouble.Found? {
    if (obj.text("spec", "schedule", "suspend") == "true") return null
    condition(obj, "Stalled")?.takeIf { it.text("status") == "True" }?.let { c ->
      return KopiurTrouble.Found(c.text("message")?.let(::raw) ?: txt(R.string.kopiur_schedule_blocked), failing = true, KopiurTrouble.SCHEDULE_BLOCKED)
    }
    val created = time(obj.at("metadata", "creationTimestamp"))
    if (policyGone && (created == null || Duration.between(created, now) > WAIT_GRACE)) {
      policyOf(obj)?.let { return KopiurTrouble.Found(txt(R.string.kopiur_schedule_no_policy, it.name), failing = true, KopiurTrouble.SCHEDULE_BLOCKED) }
    }
    val next = nextRun(obj) ?: return null
    if (Duration.between(next, now) <= LATE) return null
    return KopiurTrouble.Found(txt(R.string.kopiur_schedule_late, ObjectFacts.age(Duration.between(next, now))), failing = false, KopiurTrouble.SCHEDULE_LATE)
  }

  /** Why a Restore needs a person: it failed within [FAILED_RECENT], it waits over [WAIT_GRACE] on something Kopiur names, or it has run for over [RESTORE_STUCK]. */
  fun restoreTrouble(obj: JsonObject, now: Instant): KopiurTrouble.Found? {
    val status = obj.at("status")
    val phase = status.text("phase")
    if (phase == "Completed") return null
    if (phase == "Failed") {
      val at = time(status?.at("timing", "endTime")) ?: condition(obj, "Ready")?.at("lastTransitionTime")?.let(::time) ?: time(obj.at("metadata", "creationTimestamp")) ?: return null
      if (Duration.between(at, now) > FAILED_RECENT) return null
      return KopiurTrouble.Found(status?.at("failure").text("message")?.let(::raw) ?: restorePhase(phase), failing = true, KopiurTrouble.RESTORE_FAILED)
    }
    val started = time(status?.at("timing", "startTime")) ?: time(obj.at("metadata", "creationTimestamp")) ?: return null
    val ready = condition(obj, "Ready")?.takeIf { it.text("status") == "False" }
    if ((phase == null || phase == "Pending") && ready != null && Duration.between(started, now) > WAIT_GRACE) {
      return KopiurTrouble.Found(raw(ready.text("message") ?: ready.text("reason").orEmpty()), failing = false, KopiurTrouble.RESTORE_STUCK)
    }
    if (Duration.between(started, now) <= RESTORE_STUCK) return null
    return KopiurTrouble.Found(txt(R.string.velero_restore_stuck, restorePhase(phase), ObjectFacts.age(Duration.between(started, now))), failing = false, KopiurTrouble.RESTORE_STUCK)
  }

  /** Why a Maintenance needs a person: its quick or full pass failed on its last runs. */
  fun maintenanceTrouble(obj: JsonObject): KopiurTrouble.Found? {
    val full = obj.at("status", "full").int("consecutiveFailures") ?: 0
    val quick = obj.at("status", "quick").int("consecutiveFailures") ?: 0
    return when {
      full > 0 -> KopiurTrouble.Found(plural(R.plurals.kopiur_maintenance_full_failed, full, full), failing = false, KopiurTrouble.MAINTENANCE)
      quick > 0 -> KopiurTrouble.Found(plural(R.plurals.kopiur_maintenance_quick_failed, quick, quick), failing = false, KopiurTrouble.MAINTENANCE)
      else -> null
    }
  }

  /**
   * The snapshots that failed within [FAILED_RECENT], by the schedule that made them, or by
   * policy for the ones made by hand: a group a later snapshot of it ended well since has healed
   * and is left out.
   */
  fun failedSnapshots(snapshots: List<JsonObject>, now: Instant): List<FailedSnapshots> =
    snapshots
      .groupBy { s -> Triple(s.namespace().orEmpty(), s.text("metadata", "labels", SCHEDULE_LABEL), s.text("metadata", "labels", POLICY_LABEL) ?: s.text("spec", "policyRef", "name")) }
      .mapNotNull { (key, group) ->
        val recent = group.filter { s -> s.text("status", "phase") == "Failed" && ended(s)?.let { Duration.between(it, now) <= FAILED_RECENT } == true }
        val newest = recent.maxByOrNull { ended(it)!! } ?: return@mapNotNull null
        val healed = group.any { s -> s.text("status", "phase") in SNAPSHOT_OK && ended(s)?.isAfter(ended(newest)) == true }
        if (healed) return@mapNotNull null
        FailedSnapshots(key.first, key.second, key.third, newest.text("metadata", "name").orEmpty(), recent.size, ended(newest)!!, why(newest))
      }

  /** Snapshots of one schedule, or of one policy made by hand, that failed lately: see [failedSnapshots]. */
  data class FailedSnapshots(val namespace: String, val schedule: String?, val policy: String?, val newest: String, val failed: Int, val at: Instant, val reason: String?)

  /** "2 snapshots failed, the last 3 h ago". */
  fun failedLine(f: FailedSnapshots, now: Instant): Txt = plural(R.plurals.kopiur_snapshots_failed, f.failed, f.failed, ObjectFacts.ago(f.at, now))

  /** Why a Snapshot or a Restore failed, in Kopiur's words: its failure, else the condition that says what went wrong (a hook), else its Ready condition. */
  private fun why(obj: JsonObject): String? =
    obj.at("status", "failure").text("message")
      ?: obj.list("status", "conditions").firstOrNull { it.text("type") !in GENERIC_CONDITIONS && it.text("status") == "False" && it.text("message") != null }?.text("message")
      ?: condition(obj, "Ready")?.text("message")

  /** The conditions every Kopiur object carries, which say how it is, not what went wrong. */
  private val GENERIC_CONDITIONS = setOf("Ready", "Reconciling", "Stalled")

  // Reading JSON

  /** The row that tells why an object is not ready, in Kopiur's words, when its Ready condition is False. */
  private fun notReady(obj: JsonObject): Pair<Txt, Txt>? = condition(obj, "Ready")?.takeIf { it.text("status") == "False" }?.text("message")?.let { row(R.string.label_kopiur_why, it) }

  private fun condition(obj: JsonObject, type: String): JsonElement? = obj.list("status", "conditions").firstOrNull { it.text("type") == type }

  /** A reference to a Repository or a ClusterRepository (`kind`, `name`, `namespace`), as a [Ref]; a Repository sits in [ns] when it names none. */
  private fun repositoryRef(ref: JsonElement?, ns: String?): Ref? {
    val name = ref.text("name") ?: return null
    val kind = ref.text("kind") ?: "Repository"
    return Ref(kind, if (kind == "ClusterRepository") null else ref.text("namespace") ?: ns, name, GROUP)
  }

  /** Whether the [snapshot] has in its repository the files of [claim], as `namespace/name`. */
  fun holds(snapshot: JsonObject, claim: String): Boolean =
    snapshot.text("status", "phase") in SNAPSHOT_HELD && snapshot.at("metadata", "deletionTimestamp") == null && snapshot.list("status", "resolved", "sources").any { it.text("pvc") == claim }

  /** The [snapshot] as a backup of what it took; null when nothing dates it. */
  fun cover(snapshot: JsonObject): Cover? =
    ended(snapshot)?.let { Cover(Ref("Snapshot", snapshot.namespace(), snapshot.text("metadata", "name").orEmpty(), GROUP), IntegrationKind.KOPIUR, it) }

  private fun started(o: JsonObject): Instant? = time(o.at("status", "timing", "startTime")) ?: time(o.at("metadata", "creationTimestamp"))

  private fun ended(o: JsonObject): Instant? = time(o.at("status", "timing", "endTime")) ?: time(o.at("status", "timing", "startTime")) ?: time(o.at("metadata", "creationTimestamp"))

  /** A time as Kopiur writes it: RFC 3339 with an offset and nanoseconds, or with a Z. */
  fun time(e: JsonElement?): Instant? =
    (e as? JsonPrimitive)?.contentOrNull?.let { s -> runCatching { Instant.parse(s) }.getOrNull() ?: runCatching { OffsetDateTime.parse(s).toInstant() }.getOrNull() }

  private fun JsonObject.namespace(): String? = text("metadata", "namespace")

  private fun JsonElement?.int(key: String): Int? = this.text(key)?.toIntOrNull()

  private fun JsonElement?.long(key: String): Long? = this.text(key)?.toLongOrNull()
}

/** What of Kopiur needs a person, as Now groups its items: the trouble of its items. */
object KopiurTrouble {
  const val SNAPSHOT_FAILED = "kopiur-snapshot-failed"
  const val SNAPSHOT_WAITING = "kopiur-snapshot-waiting"
  const val REPOSITORY = "kopiur-repository"
  const val SCHEDULE_BLOCKED = "kopiur-schedule-blocked"
  const val SCHEDULE_LATE = "kopiur-schedule-late"
  const val RESTORE_FAILED = "kopiur-restore-failed"
  const val RESTORE_STUCK = "kopiur-restore-stuck"
  const val MAINTENANCE = "kopiur-maintenance"

  /** What is wrong in words, whether it already fails, and which [trouble] it is. */
  data class Found(val message: Txt, val failing: Boolean, val trouble: String)
}
