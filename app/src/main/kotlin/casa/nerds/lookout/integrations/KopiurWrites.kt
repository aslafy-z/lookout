package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.AdmissionOp
import casa.nerds.lookout.kube.ClusterPages
import casa.nerds.lookout.kube.ContainerResources
import casa.nerds.lookout.kube.KindPages
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Made
import casa.nerds.lookout.kube.ModuleWrite
import casa.nerds.lookout.kube.ResourceTypes
import casa.nerds.lookout.kube.Sent
import casa.nerds.lookout.kube.WriteApi
import casa.nerds.lookout.kube.WriteFollow
import casa.nerds.lookout.kube.WritePart
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.kube.version
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.text.checkTxt
import casa.nerds.lookout.text.txt
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * The changes Lookout asks of Kopiur, each as its kubectl plugin makes it: a snapshot now from a
 * policy (`kubectl kopiur snapshot now`), a kind suspended or resumed (`suspend`, `resume`), a
 * maintenance or replication run asked now (`maintenance run`, `replication run`, the
 * `run-requested` annotation), and a snapshot restored into a new claim (`restore
 * --from-snapshot --create-pvc`). Bodies are built here, apart from the sending, so they can be
 * read and tested.
 */
object KopiurWrites {

  /**
   * Makes the Snapshot [snapshot] now from the SnapshotPolicy [name]; the name is set when the
   * person asks, see [manualName]. Kopiur looks for the claims to save in the [namespace] of the
   * Snapshot, which is that of the schedule when its policy is in another one ([policyNamespace]).
   */
  data class BackupNow(override val namespace: String, override val name: String, val snapshot: String, val policyNamespace: String = namespace) : ModuleWrite {
    override val module
      get() = IntegrationKind.KOPIUR

    override val label
      get() = R.string.write_velero_backup_now

    override val title
      get() = R.string.write_velero_backup_now_title

    override val done
      get() = R.string.write_velero_backup_now_done

    override val effect
      get() = R.string.write_kopiur_backup_now_effect

    override val parts
      get() = listOf(WritePart.Names(txt(R.string.write_kopiur_snapshot_name, snapshot)))

    override val made
      get() = Made(ObjectKey("Snapshot", namespace, snapshot, KopiurPages.GROUP), R.string.write_kopiur_snapshot_created, R.string.write_open_snapshot)

    override fun askedAt(now: Instant) = copy(snapshot = manualName(name, now))

    override suspend fun send(api: WriteApi): Sent {
      val version = api.version(KopiurPages.GROUP, "Snapshot")
      return api.create(collection(version, "snapshots", namespace), backupNow(namespace, name, snapshot, version, policyNamespace))
    }
  }

  /** Suspends the object of [kind] at [path], or resumes it. */
  data class Suspend(val path: String, override val namespace: String, override val name: String, val kind: String, val suspend: Boolean) : ModuleWrite {
    override val module
      get() = IntegrationKind.KOPIUR

    override val label
      get() = if (suspend) R.string.write_flux_suspend else R.string.write_flux_resume

    override val title
      get() = if (suspend) R.string.write_suspend_title else R.string.write_resume_title

    override val done
      get() = if (suspend) R.string.write_suspend_done else R.string.write_resume_done

    /** As the plugin tells it. */
    override val effect
      get() =
        when (kind) {
          "SnapshotSchedule" -> if (suspend) R.string.write_kopiur_suspend_schedule_effect else R.string.write_kopiur_resume_schedule_effect
          "SnapshotPolicy" -> if (suspend) R.string.write_kopiur_suspend_policy_effect else R.string.write_kopiur_resume_policy_effect
          "Repository", "ClusterRepository" -> if (suspend) R.string.write_kopiur_suspend_repository_effect else R.string.write_kopiur_resume_repository_effect
          else -> if (suspend) R.string.write_kopiur_suspend_replication_effect else R.string.write_kopiur_resume_replication_effect
        }

    override val heldInGit
      get() = true

    override val admission
      get() = AdmissionOp("UPDATE")

    override suspend fun send(api: WriteApi): Sent = api.patch(path, KopiurWrites.suspend(kind, suspend))
  }

  /** Asks the Maintenance or replication of [kind] at [path] to run now, stamped [at] when the person asks; [full] picks the full pass of a Maintenance. */
  data class Run(val path: String, override val namespace: String, override val name: String, val kind: String, val full: Boolean, val at: String) : ModuleWrite {
    override val module
      get() = IntegrationKind.KOPIUR

    override val label
      get() = R.string.write_run_now

    override val title
      get() = if (kind == "Maintenance") R.string.write_kopiur_maintenance_title else R.string.write_kopiur_replication_title

    override val done
      get() = if (kind == "Maintenance") R.string.write_kopiur_maintenance_done else R.string.write_kopiur_replication_done

    override val effect
      get() = if (kind != "Maintenance") R.string.write_kopiur_replication_effect else if (full) R.string.write_kopiur_full_effect else R.string.write_kopiur_quick_effect

    override val parts
      get() = if (kind == "Maintenance") listOf(WritePart.Options(listOf(WritePart.Option(R.string.write_kopiur_full, full, copy(full = !full))))) else emptyList()

    override val admission
      get() = AdmissionOp("UPDATE")

    override fun askedAt(now: Instant) = copy(at = runAt(now))

    override suspend fun send(api: WriteApi): Sent = api.patch(path, KopiurWrites.run(kind, at, full))
  }

  /**
   * Restores the Snapshot [name], which holds [bytes], taken from the claim [claim], into the new
   * claim [target], as the Restore [restore]; both named when the person asks. When that claim is
   * gone it is made again under its own name, as [lost] says: nothing tells what it was any more.
   */
  data class Restore(override val namespace: String, override val name: String, val restore: String, val claim: String, val target: String, val bytes: Long? = null, val lost: Lost? = null) : ModuleWrite {
    override val module
      get() = IntegrationKind.KOPIUR

    override val label
      get() = R.string.write_velero_restore

    override val title
      get() = if (lost == null) R.string.write_kopiur_restore_title else R.string.write_kopiur_restore_lost_title

    override val done
      get() = R.string.write_velero_restore_done

    override val effect
      get() = if (lost == null) R.string.write_kopiur_restore_effect else R.string.write_kopiur_restore_lost_effect

    override val detail
      get() = R.string.write_kopiur_restore_detail

    override val parts
      get() =
        listOfNotNull(
          WritePart.Names(txt(R.string.write_kopiur_restore_names, restore, if (lost == null) target else claim)),
          lost?.let { l ->
            val held = bytes?.let { txt(R.string.write_kopiur_size_held, KindPages.bytes(it.toString())) } ?: txt(R.string.write_kopiur_size)
            WritePart.Pick(held, sizes(bytes), l.size.orEmpty()) { copy(lost = l.copy(size = it)) }
          },
          lost?.let { l -> WritePart.Pick(txt(R.string.write_kopiur_mode), MODES, l.mode) { copy(lost = l.copy(mode = it)) } },
          lost?.let { l -> l.storageClass?.takeIf { l.classes.size > 1 }?.let { picked -> WritePart.Pick(txt(R.string.write_kopiur_class), l.classes, picked) { copy(lost = l.copy(storageClass = it)) } } },
        )

    override val asks
      get() = if (lost != null && lost.size == null) txt(R.string.write_kopiur_size_asks) else null

    override val made
      get() = Made(ObjectKey("Restore", namespace, restore, KopiurPages.GROUP), R.string.write_velero_restore_created, R.string.write_open_restore)

    override val follow: WriteFollow
      get() = RestoreFollow(txt(R.string.write_velero_restore_created, restore), txt(R.string.write_restore_late, "Kopiur"), "Pending", KopiurPages::restoreWay, KopiurPages::restoreEnd)

    override fun askedAt(now: Instant) = copy(restore = restoreName(name, now), target = restoredClaim(claim, now))

    override suspend fun send(api: WriteApi): Sent {
      asks?.let { throw TxtException(it) }
      val source =
        try {
          api.get(ResourceTypes.forKind("PersistentVolumeClaim")!!.path(namespace, claim))
        } catch (e: KubeApiException) {
          if (e.code != NOT_FOUND) throw e
          null
        }
      if ((source == null) != (lost != null)) throw ClaimMoved(claim, if (source == null) classes(api) else null)
      val made = if (source != null) like(source, target) else NewClaim(claim, lost!!.size.orEmpty(), listOf(lost.mode), lost.storageClass)
      val version = api.version(KopiurPages.GROUP, "Restore")
      return api.create(collection(version, "restores", namespace), KopiurWrites.restore(namespace, name, restore, made, version))
    }

    override fun instead(e: Throwable): ModuleWrite? = if (e is ClaimMoved) copy(lost = e.classes?.let { Lost(it, bytes?.let(::sizes)?.first(), it.firstOrNull()) }) else null

    /** The StorageClasses a claim can be made of, the default one first; none when these credentials cannot list them. */
    private suspend fun classes(api: WriteApi): List<String> =
      try {
        api.get("/apis/storage.k8s.io/v1/storageclasses").list("items").filterIsInstance<JsonObject>().sortedByDescending(ClusterPages::isDefaultClass).mapNotNull { it.text("metadata", "name") }
      } catch (_: KubeApiException) {
        emptyList()
      }
  }

  /**
   * What a claim that is gone is made again with: a [size], null until one is picked, the access
   * [mode], and one of the [classes] ([storageClass]), null for the one the cluster gives.
   */
  data class Lost(val classes: List<String>, val size: String?, val storageClass: String?, val mode: String = MODES.first())

  /** The access modes a claim that is written into can have. */
  private val MODES = listOf("ReadWriteOnce", "ReadWriteMany", "ReadWriteOncePod")

  /** The claim [claim] is gone, of which one of [classes] can be made, or it is there again ([classes] null). */
  private class ClaimMoved(claim: String, val classes: List<String>?) : TxtException(txt(if (classes != null) R.string.write_kopiur_claim_gone else R.string.write_kopiur_claim_back, claim))

  /** The sizes offered to a claim for a snapshot that holds [bytes]: those with half as much again, as what it holds may be told compressed. Up to 1Ti when that is not told. */
  fun sizes(bytes: Long?): List<String> =
    if (bytes == null) SIZES.takeWhile { it != "2Ti" } else SIZES.filter { (ContainerResources.quantity(it) ?: 0.0) >= bytes * 1.5 }.take(5).ifEmpty { listOf(SIZES.last()) }

  private val SIZES = listOf("1Gi", "2Gi", "5Gi", "10Gi", "20Gi", "50Gi", "100Gi", "200Gi", "500Gi", "1Ti", "2Ti", "5Ti", "10Ti", "20Ti", "50Ti")

  private const val NOT_FOUND = 404

  const val RUN_REQUESTED = "${KopiurPages.GROUP}/run-requested"
  const val RUN_MODE = "${KopiurPages.GROUP}/run-mode"

  /** The kinds the plugin suspends and resumes. */
  private val SUSPENDABLE = setOf("SnapshotSchedule", "SnapshotPolicy", "Repository", "ClusterRepository", "RepositoryReplication", "SnapshotReplication")

  /** What a person can do to the Kopiur object of [kind] served at [path], given its state. */
  fun actions(kind: String, obj: JsonObject, path: String): List<ModuleWrite> {
    val namespace = obj.text("metadata", "namespace").orEmpty()
    val name = obj.text("metadata", "name") ?: return emptyList()
    val suspended = (if (kind == "SnapshotSchedule") obj.text("spec", "schedule", "suspend") else obj.text("spec", "suspend")) == "true"
    val suspend = if (kind in SUSPENDABLE) Suspend(path, namespace, name, kind, suspend = !suspended) else null
    return when (kind) {
      // A schedule that picks its policies by labels runs several: the plugin runs one policy.
      "SnapshotSchedule" -> listOfNotNull(KopiurPages.policyOf(obj)?.let { BackupNow(namespace, it.name, snapshot = "", policyNamespace = it.namespace ?: namespace) }, suspend)
      "SnapshotPolicy" -> listOfNotNull(BackupNow(namespace, name, snapshot = ""), suspend)
      "Snapshot" -> listOfNotNull(restorable(obj)?.let { claim -> Restore(namespace, name, restore = "", claim = claim, target = "", bytes = obj.text("status", "stats", "sizeBytes")?.toLongOrNull()) })
      "Maintenance" -> if (obj.text("status", "manualRun", "phase") == "Running") emptyList() else listOf(Run(path, namespace, name, kind, full = false, at = ""))
      "RepositoryReplication", "SnapshotReplication" -> listOfNotNull(Run(path, namespace, name, kind, full = false, at = "").takeIf { obj.text("status", "manualRun", "phase") != "Running" }, suspend)
      "Repository", "ClusterRepository" -> listOfNotNull(suspend)
      else -> emptyList()
    }
  }

  /** The claim a Snapshot that saved one claim of its own namespace was taken from, which a restore sizes its new claim after; null for any other. */
  fun restorable(obj: JsonObject): String? {
    if (obj.text("status", "phase") != "Succeeded" || obj.text("status", "snapshot", "kopiaSnapshotID") == null) return null
    val sources = (obj.at("status", "resolved", "sources") as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let { s -> (s["pvc"] as? JsonPrimitive)?.contentOrNull } }
    val (ns, claim) = sources.singleOrNull()?.split('/')?.takeIf { it.size == 2 } ?: return null
    return claim.takeIf { ns == obj.text("metadata", "namespace") }
  }

  private val STAMP = DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC)

  /** The name the plugin gives a snapshot made now from [policy]: `<policy>-manual-<UTC time to the second>`. */
  fun manualName(policy: String, now: Instant): String = "$policy-manual-${STAMP.format(now)}"

  /** The name the plugin gives a restore of [snapshot]: `restore-<snapshot>-<UTC time to the second>`. */
  fun restoreName(snapshot: String, now: Instant): String = "restore-$snapshot-${STAMP.format(now)}"

  /** The new claim a restore of [claim] writes into, named so it sorts beside it: `<claim>-restored-<UTC time to the second>`, cut to fit a name. */
  fun restoredClaim(claim: String, now: Instant): String {
    val suffix = "-restored-${STAMP.format(now)}"
    return claim.take(MAX_NAME - suffix.length).trimEnd('-', '.') + suffix
  }

  /** The longest name of a claim that its pods' labels can still hold. */
  private const val MAX_NAME = 63

  /**
   * The Snapshot [name] of [policy] in [namespace] at [version], as `kubectl kopiur snapshot now`
   * makes it: a Snapshot that names the policy, labelled with the policy and as made by hand.
   * A policy of another namespace ([policyNamespace]) is named with it, as a schedule does.
   */
  fun backupNow(namespace: String, policy: String, name: String, version: String, policyNamespace: String = namespace): String {
    checkTxt(name.isNotEmpty()) { txt(R.string.write_velero_no_name) }
    return buildJsonObject {
      put("apiVersion", "${KopiurPages.GROUP}/$version")
      put("kind", "Snapshot")
      putJsonObject("metadata") {
        put("name", name)
        put("namespace", namespace)
        putJsonObject("labels") {
          put(KopiurPages.ORIGIN_LABEL, "manual")
          put(KopiurPages.POLICY_LABEL, policy)
        }
      }
      putJsonObject("spec") {
        putJsonObject("policyRef") {
          put("name", policy)
          if (policyNamespace != namespace) put("namespace", policyNamespace)
        }
      }
    }.toString()
  }

  /** What `kubectl kopiur suspend` and `resume` change: a schedule's `spec.schedule.suspend`, any other kind's `spec.suspend`. */
  fun suspend(kind: String, suspend: Boolean): String =
    buildJsonObject {
        putJsonObject("spec") {
          if (kind == "SnapshotSchedule") putJsonObject("schedule") { put("suspend", suspend) } else put("suspend", suspend)
        }
      }
      .toString()

  /**
   * What `kubectl kopiur maintenance run` and `replication run` change: the `run-requested`
   * annotation at [at], a new value being a new request, and for a Maintenance the mode of the
   * pass, always set so a full pass asked earlier does not stay.
   */
  fun run(kind: String, at: String, full: Boolean): String {
    checkTxt(at.isNotEmpty()) { txt(R.string.write_velero_no_name) }
    return buildJsonObject {
        putJsonObject("metadata") {
          putJsonObject("annotations") {
            put(RUN_REQUESTED, at)
            if (kind == "Maintenance") put(RUN_MODE, if (full) "full" else "quick")
          }
        }
      }
      .toString()
  }

  /** The time a run is asked at, as the plugin writes it: RFC 3339 in UTC, to the second. */
  fun runAt(now: Instant): String = DateTimeFormatter.ISO_INSTANT.format(now.truncatedTo(java.time.temporal.ChronoUnit.SECONDS))

  /** A claim Kopiur makes for a restore. */
  data class NewClaim(val name: String, val size: String, val modes: List<String>, val storageClass: String?)

  /** The new claim [target], sized, made and stored like the claim [source]. */
  private fun like(source: JsonObject, target: String): NewClaim {
    val size = source.text("status", "capacity", "storage") ?: source.text("spec", "resources", "requests", "storage")
    checkTxt(size != null) { txt(R.string.write_kopiur_no_capacity) }
    return NewClaim(target, size.orEmpty(), source.list("spec", "accessModes").mapNotNull { it.text() }, source.text("spec", "storageClassName"))
  }

  /**
   * The Restore [name] of the Snapshot [snapshot] of [namespace] at [version] into the new claim
   * [made]: what `kubectl kopiur restore --from-snapshot --create-pvc` sends. Kopiur makes the
   * claim and leaves it when the Restore is deleted; nothing that exists is written over.
   */
  fun restore(namespace: String, snapshot: String, name: String, made: NewClaim, version: String): String {
    checkTxt(name.isNotEmpty() && made.name.isNotEmpty()) { txt(R.string.write_velero_no_name) }
    return buildJsonObject {
      put("apiVersion", "${KopiurPages.GROUP}/$version")
      put("kind", "Restore")
      putJsonObject("metadata") {
        put("name", name)
        put("namespace", namespace)
      }
      putJsonObject("spec") {
        putJsonObject("source") { putJsonObject("snapshotRef") { put("name", snapshot) } }
        putJsonObject("target") {
          putJsonObject("pvc") {
            put("name", made.name)
            put("capacity", made.size)
            if (made.modes.isNotEmpty()) putJsonArray("accessModes") { made.modes.forEach { add(JsonPrimitive(it)) } }
            made.storageClass?.let { put("storageClassName", it) }
          }
        }
      }
    }.toString()
  }

  /** A collection of Kopiur's at [version]. */
  fun collection(version: String, plural: String, namespace: String): String = KubeClient.collection("/apis/${KopiurPages.GROUP}/$version", plural, namespace)
}
