package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.Conditions.condition
import casa.nerds.lookout.integrations.Conditions.int
import casa.nerds.lookout.integrations.Conditions.isTrue
import casa.nerds.lookout.integrations.Conditions.namespace
import casa.nerds.lookout.integrations.Conditions.settingUp
import casa.nerds.lookout.integrations.Conditions.time
import casa.nerds.lookout.integrations.Conditions.why
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.ObjectFacts
import casa.nerds.lookout.kube.PlainFields
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.Trouble
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.row
import casa.nerds.lookout.kube.startedRow
import casa.nerds.lookout.kube.stat
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.clockOf
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plus
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** The pages of CloudNativePG's Cluster and Backup, of what is declared inside a database, and what is wrong with either, each read from one object's JSON. */
object CloudNativePgPages {
  const val GROUP = "postgresql.cnpg.io"

  /** The phase of a Cluster that runs as asked: the headline of its page says it. */
  private const val HEALTHY = "Cluster in healthy state"

  /** The phase of a Cluster nothing brings back by itself. */
  private const val LOST = "Cluster is unrecoverable and needs manual intervention"

  /** The phases in which the operator does nothing more for a Cluster until their cause is mended, though its instances may run. */
  private val STOPPED =
    setOf(
      LOST,
      "Cluster cannot proceed to reconciliation due to an unknown plugin being required",
      "Cluster cannot proceed to reconciliation due to an error while interacting with plugins",
      "Cluster has incomplete or invalid image catalog",
      "Cluster cannot execute instance online upgrade due to missing architecture binary",
      "Unable to create required cluster objects",
      "Invalid cluster definition",
    )

  /** The phase of a Cluster whose `primaryUpdateStrategy` is `supervised`, once only its primary is left to update. */
  private const val AWAITED = "Waiting for user action"

  /** The condition of a Cluster of which every instance that answers diverged from the primary. */
  private const val NO_REPLACEMENT = "NoPromotableInstance"

  /** A phase of [STOPPED] this short may be a plugin that restarts. */
  val STOPPED_GRACE: Duration = Duration.ofMinutes(2)

  /** WAL that could not be archived for less than this may be one failed upload. */
  val ARCHIVING_GRACE: Duration = Duration.ofMinutes(10)

  /** The annotation a person fences instances with: a JSON list of their names, or of a star for all. */
  internal const val FENCED = "cnpg.io/fencedInstances"

  /**
   * Why a CloudNativePG Cluster needs a person: it has no primary, a failover is under way,
   * its primary is fenced (no failover follows), some of its replicas diverged from it or are
   * fenced, fewer instances are ready than asked for, its operator is [held], its WAL has not been
   * archived for over [ARCHIVING_GRACE] (no recovery to a point in time, and the volume fills), or
   * its backups fail or are not made, given its [schedules] ([CloudNativePgBackups.trouble]). A
   * hibernated cluster is stopped on purpose.
   */
  fun databaseTrouble(obj: JsonObject, now: Instant, schedules: List<JsonObject> = emptyList()): Trouble? {
    if (hibernated(obj) || settingUp(obj, now)) return null
    val status = obj.at("status")
    val phase = status?.at("phase")?.text()
    val primary = status?.at("currentPrimary")?.text().orEmpty()
    if (primary.isEmpty()) return Trouble(txt(R.string.state_no_primary) + phase?.let { ": $it" }.orEmpty(), failing = true)
    // With no replica to promote the operator starts no failover: the target stays the primary that is lost.
    if (obj.condition(NO_REPLACEMENT).isTrue()) return Trouble(txt(R.string.intg_primary_lost_diverged, primary), failing = true)
    val target = status?.at("targetPrimary")?.text().orEmpty()
    // The operator writes "pending" as the target while it picks the replica to promote.
    if (target == "pending") return Trouble(txt(R.string.intg_primary_lost, primary), failing = true)
    if (target.isNotEmpty() && target != primary) return Trouble(txt(R.string.intg_primary_moving, primary, target), failing = false)
    val diverged = diverged(obj)
    val fenced = fencedByHand(obj)
    if (primary in fenced) return Trouble(txt(R.string.intg_primary_fenced, primary), failing = true)
    val want = obj.at("spec").int("instances") ?: status.int("instances") ?: 0
    val ready = status.int("readyInstances") ?: 0
    val out = listOfNotNull(diverged.takeIf { it.isNotEmpty() }?.let { txt(R.string.intg_diverged, it.joinToString()) }, fenced.takeIf { it.isNotEmpty() }?.let { txt(R.string.intg_fenced, it.joinToString()) })
    if (out.isNotEmpty() && ready >= want - fenced.size - diverged.size) return Trouble(out.joined(" · "), failing = false)
    if (ready < want) return Trouble(txt(R.string.intg_instances_ready, ready, want) + phase?.let { ": $it" }.orEmpty(), failing = ready == 0)
    held(obj, now)?.let { return it }
    val archiving = obj.condition("ContinuousArchiving")
    if (archiving?.at("status")?.text() == "False" && time(archiving.at("lastTransitionTime"))?.let { Duration.between(it, now) < ARCHIVING_GRACE } != true) return Trouble(notArchiving(archiving), failing = false)
    return CloudNativePgBackups.trouble(obj, schedules, now)
  }

  /** Why the operator goes no further with a Cluster: a cause to mend, for over [STOPPED_GRACE] (its Ready condition follows the phase), or a person it waits for. */
  private fun held(obj: JsonObject, now: Instant): Trouble? {
    val phase = obj.text("status", "phase")
    if (phase == AWAITED) return Trouble(txt(R.string.intg_primary_awaited), failing = false)
    if (phase !in STOPPED || time(obj.condition("Ready")?.at("lastTransitionTime"))?.let { Duration.between(it, now) < STOPPED_GRACE } == true) return null
    return Trouble(txt(R.string.intg_operator_stopped, obj.text("status", "phaseReason")?.ifBlank { null } ?: phase.orEmpty()), failing = phase == LOST)
  }

  private fun notArchiving(condition: JsonElement): Txt = txt(R.string.intg_wal_archiving_failing) + why(condition)?.let { ": $it" }.orEmpty()

  /**
   * What the page of a Cluster shows beside it: the [schedules] of its backups, the [backups] kept,
   * and how far each replica is behind ([lags]). Each is null when it cannot be read.
   */
  class Beside(val schedules: List<JsonObject>?, val backups: List<JsonObject>?, val lags: Map<String, CloudNativePgReplication.Lag>? = null)

  /** A CloudNativePG Cluster: its primary, how many instances are ready, its last backup, each instance, and the backups kept [beside] it. */
  fun database(obj: JsonObject, now: Instant = Instant.now(), beside: Beside? = null): KindPage {
    val ns = obj.namespace()
    val spec = obj.at("spec")
    val status = obj.at("status")
    val primary = status?.at("currentPrimary")?.text()?.ifEmpty { null }
    val target = status?.at("targetPrimary")?.text()?.ifEmpty { null }
    val want = spec.int("instances") ?: status.int("instances") ?: 0
    val ready = status.int("readyInstances") ?: 0
    val schedules = beside?.schedules
    val backups = beside?.backups
    val trouble = databaseTrouble(obj, now, schedules.orEmpty())
    val asleep = hibernated(obj)
    val backup = listOfNotNull(time(status?.at("lastSuccessfulBackup")), backups?.let(CloudNativePgBackups::succeeded)).maxOrNull()
    val failedBackup = time(status?.at("lastFailedBackup"))
    val archiving = obj.condition("ContinuousArchiving")
    val archivingFails = archiving?.takeIf { !it.isTrue() }?.let { notArchiving(it) }
    val stats =
      listOfNotNull(
        stat("$ready/$want", R.string.stat_instances_ready, ready < want && !asleep),
        stat(primary?.let(::raw) ?: txt(R.string.word_none), R.string.stat_primary, primary == null && !asleep),
        when {
          backup != null -> stat(ObjectFacts.ago(backup, now), R.string.stat_last_backup, failedBackup != null && failedBackup.isAfter(backup))
          // The status only tells about backups to an object store set in the cluster itself, the Backups about the others.
          spec?.at("backup", "barmanObjectStore") != null || (!schedules.isNullOrEmpty() && backups != null) -> stat(txt(R.string.word_never), R.string.stat_last_backup, true)
          else -> null
        },
      )
    val fenced = fencedByHand(obj)
    val diverged = diverged(obj)
    val states = (status?.at("instancesStatus") as? JsonObject).orEmpty().flatMap { (state, names) -> (names as? JsonArray).orEmpty().mapNotNull { it.text() }.map { it to state } }.toMap()
    // Without a primary that runs, the volume of a diverged replica may hold the only data left.
    val replaceable = primary != null && target == primary && primary !in fenced && states[primary] == "healthy" && !obj.condition(NO_REPLACEMENT).isTrue()
    val storage = listOfNotNull(spec?.at("storage", "size")?.text(), spec?.at("storage", "storageClass")?.text()).joinToString(" · ")
    val rows =
      listOfNotNull(
        status?.at("phase")?.text()?.takeUnless { it == HEALTHY && trouble == null && archivingFails == null }?.let { p -> row(R.string.label_phase, p + status.at("phaseReason")?.text()?.takeUnless { trouble != null && trouble == held(obj, now) }?.let { " · $it" }.orEmpty()) },
        if (diverged.isEmpty() || !replaceable) null
        else row(R.string.label_rebuild, txt(R.string.intg_rebuild_deletes) + diverged.joinToString("") { "\nkubectl cnpg destroy -n $ns ${obj.text("metadata", "name").orEmpty()} $it" }),
        if (fenced.isEmpty()) null else row(R.string.label_fence, txt(R.string.intg_fence_ends, FENCED)),
        time(status?.at("currentPrimaryTimestamp"))?.takeIf { primary != null }?.let { row(R.string.label_primary_since, ObjectFacts.ago(it, now)) },
        target?.takeIf { it != primary }?.let { row(R.string.label_target_primary, it) },
        schedules?.let { row(R.string.label_backups_planned, CloudNativePgBackups.planned(it)) },
        backup?.let { row(R.string.label_last_successful_backup, clockOf(it, now)) },
        failedBackup?.let { row(R.string.label_last_failed_backup, ObjectFacts.moment(it, now)) },
        time(status?.at("firstRecoverabilityPoint"))?.let { row(R.string.label_recoverable_from, ObjectFacts.moment(it, now)) },
        archiving?.let { c -> row(R.string.label_wal_archiving, if (c.isTrue()) txt(R.string.intg_working) else txt(R.string.intg_failing) + why(c)?.let { " · $it" }.orEmpty()) },
        (status?.at("image")?.text() ?: spec?.at("imageName")?.text())?.let { row(R.string.label_image, it) },
        storage.takeIf { it.isNotEmpty() }?.let { row(R.string.label_storage, it) },
        status?.at("timelineID")?.text()?.let { row(R.string.label_timeline, it) },
      )
    val instances = instances(obj).ifEmpty { states.keys.sorted() }
    val entries =
      instances.map { name ->
        val stopped = name in fenced || name in diverged
        val state = states[name].takeUnless { stopped }
        // One that starts, fails, diverged or is fenced says so: it does not stream.
        val behind = beside?.lags?.takeIf { name != primary && state == "healthy" }?.let { CloudNativePgReplication.line(name, it) }
        Entry(
          name,
          listOfNotNull(txt(if (name == primary) R.string.stat_primary else R.string.intg_replica), if (stopped) txt(if (name in diverged) R.string.intg_diverged_word else R.string.intg_fenced_word) else state?.let(::raw), behind?.first).joined(" · "),
          ok = when (state) {
            "healthy" -> true
            "failed" -> false
            else -> null
          },
          target = Ref("Pod", ns, name),
          look = stopped || behind?.second == true,
        )
      }
    return KindPage(
      stats,
      rows,
      txt(R.string.list_instances),
      entries,
      headline =
        txt(
          when {
            asleep -> R.string.state_hibernated
            primary == null && trouble != null -> R.string.state_no_primary
            trouble != null || archivingFails != null -> R.string.state_degraded
            primary == null -> R.string.state_setting_up
            else -> R.string.state_healthy
          }
        ),
      problem = trouble?.message ?: archivingFails,
      health = trouble?.health ?: PageHealth.WARN.takeIf { archivingFails != null },
      stopped = txt(R.string.state_hibernated).takeIf { asleep },
      links =
        listOfNotNull(
          status?.at("writeService")?.text()?.let { txt(R.string.link_read_write) to Ref("Service", ns, it) },
          status?.at("readService")?.text()?.let { txt(R.string.link_read_only) to Ref("Service", ns, it) },
        ) + schedules.orEmpty().map { txt(R.string.link_backup_schedule) to Ref(CloudNativePgBackups.SCHEDULE, ns, it.at("metadata", "name")?.text().orEmpty(), GROUP) },
      phaseTold = true,
      lists = listOfNotNull(beside?.backups?.takeIf { it.isNotEmpty() }?.let { CloudNativePgBackups.kept(it, now) }),
    )
  }

  /** A CloudNativePG Backup: how it went, when, how long it took, and where it was written. */
  fun databaseBackup(obj: JsonObject, now: Instant = Instant.now()): KindPage {
    val ns = obj.namespace()
    val status = obj.at("status")
    val phase = status?.at("phase")?.text()
    val failed = phase == "failed" || phase == "walArchivingFailing"
    val started = time(status?.at("startedAt"))
    val stopped = time(status?.at("stoppedAt"))
    val cluster = obj.at("spec", "cluster", "name")?.text()
    val pod = status?.at("instanceID", "podName")?.text()
    val wal = listOfNotNull(status?.at("beginWal")?.text(), status?.at("endWal")?.text()).joinToString(" → ")
    val stats =
      listOfNotNull(
        started?.let { stat(ObjectFacts.age(Duration.between(it, stopped ?: now)), if (stopped != null) R.string.stat_took else R.string.stat_running_for) },
        (status?.at("method")?.text() ?: obj.at("spec", "method")?.text())?.let { stat(it, R.string.stat_method) },
      )
    val rows =
      listOfNotNull(
        cluster?.let { row(R.string.label_cluster, it) },
        startedRow(started, stopped, now),
        stopped?.let { row(R.string.label_stopped, ObjectFacts.moment(it, now)) },
        status?.at("destinationPath")?.text()?.let { row(R.string.label_destination, it) },
        (status?.at("backupId")?.text() ?: status?.at("backupName")?.text())?.let { row(R.string.label_backup_id, it) },
        wal.takeIf { it.isNotEmpty() }?.let { row(R.string.label_wal, it) },
        pod?.let { row(R.string.label_taken_from, it) },
        obj.at("spec", "target")?.text()?.let { row(R.string.label_target, it) },
      )
    return KindPage(
      stats,
      rows,
      headline = phase?.replaceFirstChar { it.uppercase() }?.let(::raw) ?: txt(R.string.state_pending),
      problem = if (failed) status.at("error")?.text()?.let(::raw) ?: txt(R.string.intg_backup_failed) else null,
      links = listOfNotNull(cluster?.let { txt(R.string.link_cluster) to Ref("Cluster", ns, it, GROUP) }, pod?.let { txt(R.string.link_pod) to Ref("Pod", ns, it) }),
      phaseTold = true,
    )
  }

  /** The kinds a person declares for what is inside PostgreSQL, with their plurals: the operator makes it, and says in the status whether it could. */
  internal val DECLARED = mapOf("Database" to "databases", "Publication" to "publications", "Subscription" to "subscriptions", ROLE to "databaseroles")

  /** The kind of a role of PostgreSQL that is an object of its own, from CloudNativePG 1.30. */
  internal const val ROLE = "DatabaseRole"

  /** Why an object of [DECLARED] needs a person: the operator could not apply it. One just created may wait for its cluster or its owner. */
  fun declaredTrouble(obj: JsonObject, now: Instant): Trouble? {
    val page = declared(obj)
    if (page.health != PageHealth.FAIL || settingUp(obj, now)) return null
    return joined(": ", page.headline, page.problem)?.let { Trouble(it, failing = true) }
  }

  /**
   * An object of [DECLARED]: whether the operator applied it as it is written now (it dates only what it applied, a
   * refusal has no generation), why it could not, the parts of a
   * Database it refused (an extension its image has not), what it says of the password and the client certificate it
   * makes for a role, and what the object asks for, field by field.
   */
  fun declared(obj: JsonObject): KindPage {
    val status = obj.at("status")
    val applied = status?.at("applied")?.text()?.toBooleanStrictOrNull().takeIf { it == false || obj.text("metadata", "generation").let { g -> g == null || g == obj.text("status", "observedGeneration") } }
    val parts =
      PARTS.flatMap { (field, part) ->
        obj.list("status", field).filter { it.at("applied")?.text() == "false" }.map { raw(listOfNotNull("$part ${it.at("name")?.text().orEmpty()}", it.at("message")?.text()).joinToString(": ")) }
      }
    val refused = if (applied == true) emptyList<Txt>() else listOfNotNull(status?.at("message")?.text()?.ifEmpty { null }?.let(::raw)) + parts
    val made = MADE.mapNotNull { (field, part) -> obj.text("status", field, "message")?.ifEmpty { null }?.let { raw("$part: $it") } }
    val secrets =
      listOfNotNull(
        (obj.text("status", "password", "secretName") ?: obj.text("spec", "password", "secret") ?: obj.text("spec", "passwordSecret", "name"))?.let { txt(R.string.link_secret) to it },
        obj.text("metadata", "name")?.takeIf { obj.text("status", "clientCertificate", "expiration") != null }?.let { txt(R.string.link_certificate) to "$it-client-cert" },
      )
    val fields = PlainFields.page(obj) ?: KindPage()
    return fields.copy(
      headline = txt(if (applied == null) R.string.cnpg_not_applied_yet else if (applied) R.string.cnpg_applied else R.string.cnpg_not_applied),
      problem = (refused + made).takeIf { it.isNotEmpty() }?.joined("\n"),
      health = if (applied == null) PageHealth.PENDING else if (!applied) PageHealth.FAIL else PageHealth.WARN.takeIf { made.isNotEmpty() },
      links = listOfNotNull(obj.text("spec", "cluster", "name")?.let { txt(R.string.link_cluster) to Ref("Cluster", obj.namespace(), it, GROUP) }) + secrets.map { (label, name) -> label to Ref("Secret", obj.namespace(), name) },
    )
  }

  /** What the operator makes for a role, whose status says why it did not. */
  private val MADE = listOf("password" to "password", "clientCertificate" to "client certificate")

  /** The parts of a Database its status tells one by one. */
  private val PARTS = listOf("extensions" to "extension", "schemas" to "schema", "fdws" to "foreign data wrapper", "servers" to "foreign server")

  private fun instances(obj: JsonObject): List<String> = obj.list("status", "instanceNames").mapNotNull { it.text() }

  /**
   * The replicas that wrote what their primary never had, so that they can never follow it again
   * (CloudNativePG 1.31): the operator fences each, and keeps it so until its volume is made anew.
   */
  internal fun diverged(obj: JsonObject): Set<String> = (obj.at("status", "divergedInstances") as? JsonObject).orEmpty().keys.toSortedSet()

  /** The instances a person fenced: those the operator did not fence itself, for having [diverged]. */
  internal fun fencedByHand(obj: JsonObject): List<String> = fenced(obj) - diverged(obj)

  /** The instances of the cluster that are fenced: PostgreSQL is stopped on them while their pods run. */
  internal fun fenced(obj: JsonObject): List<String> {
    val written = obj.at("metadata", "annotations", FENCED)?.text() ?: return emptyList()
    val names = (runCatching { Json.parseToJsonElement(written) }.getOrNull() as? JsonArray).orEmpty().mapNotNull { it.text() }
    return instances(obj).filter { it in names || "*" in names }
  }

  private fun hibernated(obj: JsonObject) = obj.at("metadata", "annotations", "cnpg.io/hibernation")?.text() == "on"
}
