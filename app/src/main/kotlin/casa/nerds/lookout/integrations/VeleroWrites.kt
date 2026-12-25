package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.AdmissionOp
import casa.nerds.lookout.kube.Command
import casa.nerds.lookout.kube.Fetch
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Made
import casa.nerds.lookout.kube.ModuleWrite
import casa.nerds.lookout.kube.Sent
import casa.nerds.lookout.kube.WriteApi
import casa.nerds.lookout.kube.WriteFollow
import casa.nerds.lookout.kube.WritePart
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.kube.version
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.VeleroFileKey
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.text.checkTxt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * The changes Lookout asks of Velero, each as the velero command line makes it: a backup from a
 * schedule (`velero backup create --from-schedule`), a schedule paused or unpaused (`velero
 * schedule pause`), a restore of a whole backup (`velero restore create --from-backup`), and a
 * backup deleted through a DeleteBackupRequest (`velero backup delete`), the only way Velero
 * removes its files and snapshots with it. Bodies are built here, apart from the sending, so they
 * can be read and tested.
 */
object VeleroWrites {
  /** Every namespace, as Velero writes it. */
  const val ALL = "*"

  /**
   * The kinds a restore of their own brings back empty or not at all: the files of a claim come
   * back with its volume, or through the pod that mounts it, depending on how they were copied.
   */
  private val WITH_FILES = setOf("PersistentVolumeClaim", "PersistentVolume", "Pod", "VolumeSnapshot", "VolumeSnapshotContent")

  /** Whether the objects of [kind] come back whole without the others of their namespace. */
  fun standsAlone(kind: String): Boolean = kind !in WITH_FILES

  /** Makes the Backup [backup] now from the Schedule [name]'s template; the name is set when the person asks, see [timestamped]. */
  data class BackupNow(override val namespace: String, override val name: String, val backup: String) : ModuleWrite {
    override val module
      get() = IntegrationKind.VELERO

    override val label
      get() = R.string.write_velero_backup_now

    override val title
      get() = R.string.write_velero_backup_now_title

    override val done
      get() = R.string.write_velero_backup_now_done

    override val effect
      get() = R.string.write_velero_backup_now_effect

    override val parts
      get() = listOf(WritePart.Names(txt(R.string.write_velero_backup_name, backup)))

    override val made
      get() = Made(ObjectKey("Backup", namespace, backup, VeleroPages.GROUP), R.string.write_velero_backup_created, R.string.write_open_backup)

    override fun askedAt(now: Instant) = copy(backup = timestamped(name, now))

    override suspend fun send(api: WriteApi): Sent {
      val schedule = api.get(collection(api.version(VeleroPages.GROUP, "Schedule"), "schedules", namespace) + "/" + name)
      val version = api.version(VeleroPages.GROUP, "Backup")
      return api.create(collection(version, "backups", namespace), backupFromSchedule(schedule, backup, version))
    }
  }

  /** Pauses the Schedule at [path], or unpauses it. */
  data class Pause(val path: String, override val namespace: String, override val name: String, val pause: Boolean) : ModuleWrite {
    override val module
      get() = IntegrationKind.VELERO

    override val label
      get() = if (pause) R.string.write_velero_pause else R.string.write_velero_unpause

    override val title
      get() = if (pause) R.string.write_pause_title else R.string.write_velero_unpause_title

    override val done
      get() = if (pause) R.string.write_pause_done else R.string.write_velero_unpause_done

    override val effect
      get() = if (pause) R.string.write_velero_pause_effect else R.string.write_velero_unpause_effect

    override val heldInGit
      get() = true

    override val admission
      get() = AdmissionOp("UPDATE")

    override suspend fun send(api: WriteApi): Sent = api.patch(path, VeleroWrites.pause(pause))
  }

  /**
   * Restores the Backup [name] into the namespaces it was taken from, as the Restore [restore],
   * named when the person asks: all it holds, or what it holds of the namespace [only], and there
   * of one [resource] alone. [namespaces] are those a backup of several names, for the person to
   * pick one of, or [ALL].
   */
  data class Restore(override val namespace: String, override val name: String, val restore: String, val namespaces: List<String> = emptyList(), val only: String? = null, val resource: String? = null) : ModuleWrite {
    override val module
      get() = IntegrationKind.VELERO

    override val label
      get() = R.string.write_velero_restore

    override val title
      get() = R.string.write_velero_restore_title

    override val done
      get() = R.string.write_velero_restore_done

    override val effect
      get() =
        when {
          resource != null -> R.string.write_velero_restore_kind_effect
          asks != null || only != null && only != ALL -> R.string.write_velero_restore_namespace_effect
          else -> R.string.write_velero_restore_effect
        }

    override val detail
      get() = if (only == null || only == ALL) R.string.write_velero_restore_detail else R.string.write_velero_restore_part_detail

    override val asks
      get() = if (namespaces.isNotEmpty() && only == null) txt(R.string.write_velero_restore_asks) else null

    override val parts
      get() =
        listOfNotNull(
          if (namespaces.isEmpty()) null else WritePart.Pick(txt(R.string.write_velero_restore_pick), namespaces + ALL, only.orEmpty()) { copy(only = it) },
          if (namespaces.isNotEmpty() || only == null) null else WritePart.Names(raw(listOfNotNull(only, resource).joinToString(" · "))),
          WritePart.Names(txt(R.string.write_velero_restore_name, restore)),
        )

    override val made
      get() = Made(ObjectKey("Restore", namespace, restore, VeleroPages.GROUP), R.string.write_velero_restore_created, R.string.write_open_restore)

    override val follow: WriteFollow
      get() = RestoreFollow(txt(R.string.write_velero_restore_created, restore), txt(R.string.write_restore_late, "Velero"), "New", VeleroPages::restoreWay, VeleroPages::restoreEnd)

    override fun askedAt(now: Instant) = copy(restore = timestamped(name, now))

    override suspend fun send(api: WriteApi): Sent {
      asks?.let { throw TxtException(it) }
      val version = api.version(VeleroPages.GROUP, "Restore")
      return api.create(collection(version, "restores", namespace), VeleroWrites.restore(namespace, name, restore, version, only ?: ALL, resource))
    }
  }

  /** Asks Velero to delete the Backup [name], [uid], with its files and snapshots, through a DeleteBackupRequest. */
  data class DeleteBackup(override val namespace: String, override val name: String, val uid: String) : ModuleWrite {
    override val module
      get() = IntegrationKind.VELERO

    override val label
      get() = R.string.delete

    override val title
      get() = R.string.write_velero_delete_title

    override val done
      get() = R.string.write_velero_delete_done

    override val effect
      get() = R.string.write_velero_delete_effect

    override val parts
      get() = listOf(WritePart.Risk(R.string.write_velero_delete_risk))

    override val destructive
      get() = true

    override val seldom
      get() = true

    override suspend fun send(api: WriteApi): Sent {
      val version = api.version(VeleroPages.GROUP, "DeleteBackupRequest")
      return api.create(collection(version, "deletebackuprequests", namespace), deleteRequest(namespace, name, uid, version))
    }
  }

  /**
   * Asks Velero for the files [targets] (a log, a resource list, results) of the backup or
   * restore [name], of kind [ownerKind], through DownloadRequests, the first named [request] when
   * the person asks ([VeleroFiles.requestName]). What is sent is the first request; the data
   * layer then waits for its link, reads the file and deletes the requests it made.
   */
  data class Download(override val namespace: String, override val name: String, val ownerKind: String, val targets: List<String>, val request: String) : ModuleWrite {
    override val module
      get() = IntegrationKind.VELERO

    /** The word on its button, by the file. */
    override val label
      get() =
        when (targets.first()) {
          VeleroFiles.BACKUP_LOG, VeleroFiles.RESTORE_LOG -> R.string.now_logs
          VeleroFiles.BACKUP_RESOURCE_LIST -> R.string.write_velero_contents
          else -> R.string.write_velero_results
        }

    override val title
      get() =
        when (targets.first()) {
          VeleroFiles.BACKUP_LOG, VeleroFiles.RESTORE_LOG -> R.string.write_velero_logs_title
          VeleroFiles.BACKUP_RESOURCE_LIST -> R.string.write_velero_contents_title
          else -> R.string.write_velero_results_title
        }

    override val effect
      get() = R.string.write_velero_download_effect

    override val detail
      get() = R.string.write_velero_download_detail

    override val parts
      get() = listOf(WritePart.Names(txt(R.string.write_velero_download_name, request)))

    // A backup or a restore is opened to know how it went: its log comes first.
    override val leads
      get() = targets.first() in VeleroFiles.LOGS

    override val fetch
      get() =
        VeleroFile(namespace, name, ownerKind, targets.first()).let {
          Fetch(VeleroFileKey(it), Command(R.string.velero_command_title, R.string.velero_command_read_only, VeleroFiles.command(it)))
        }

    override fun askedAt(now: Instant) = copy(request = VeleroFiles.requestName(name, UUID.randomUUID().toString()))

    override suspend fun send(api: WriteApi): Sent {
      val version = api.version(VeleroPages.GROUP, "DownloadRequest")
      return api.create(collection(version, "downloadrequests", namespace), VeleroFiles.request(namespace, request, targets.first(), name, version))
    }
  }

  /** What a person can do to the Velero object of [kind] served at [path], given its state. */
  fun actions(kind: String, obj: JsonObject, path: String): List<ModuleWrite> {
    val namespace = obj.text("metadata", "namespace") ?: return emptyList()
    val name = obj.text("metadata", "name") ?: return emptyList()
    val phase = obj.text("status", "phase")
    return when (kind) {
      "Schedule" -> {
        val paused = obj.text("spec", "paused") == "true"
        listOfNotNull(
          // A schedule Velero cannot read has no template it would back up from either.
          if (phase == "FailedValidation") null else BackupNow(namespace, name, backup = ""),
          Pause(path, namespace, name, pause = !paused),
        )
      }
      "Backup" -> {
        // A backup that ran has its log and its results in the storage location; one Velero refused never ran.
        val ran = phase == "Completed" || phase == "PartiallyFailed" || phase == "Failed"
        val told = (obj.text("status", "errors")?.toIntOrNull() ?: 0) + (obj.text("status", "warnings")?.toIntOrNull() ?: 0) > 0
        listOfNotNull(
          if (ran) Download(namespace, name, kind, listOf(VeleroFiles.BACKUP_LOG), request = "") else null,
          if (ran && told) Download(namespace, name, kind, listOf(VeleroFiles.BACKUP_RESULTS), request = "") else null,
          if (phase == "Completed" || phase == "PartiallyFailed") Download(namespace, name, kind, listOf(VeleroFiles.BACKUP_RESOURCE_LIST, VeleroFiles.BACKUP_VOLUME_INFOS), request = "") else null,
          // Velero restores only a backup that ended with its files written.
          if (phase == "Completed" || phase == "PartiallyFailed") Restore(namespace, name, restore = "", namespaces = VeleroScope.namespaces(obj)) else null,
          if (phase == "Deleting") null else DeleteBackup(namespace, name, obj.text("metadata", "uid").orEmpty()),
        )
      }
      "Restore" -> {
        val ran = phase == "Completed" || phase == "PartiallyFailed" || phase == "Failed"
        if (!ran) emptyList()
        else listOf(Download(namespace, name, kind, listOf(VeleroFiles.RESTORE_LOG), request = ""), Download(namespace, name, kind, listOf(VeleroFiles.RESTORE_RESULTS), request = ""))
      }
      else -> emptyList()
    }
  }

  /** The name the velero command line gives what it makes from [from]: `<from>-<UTC time to the second>`. */
  fun timestamped(from: String, now: Instant): String = from + "-" + STAMP.format(now)

  private val STAMP = DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC)

  /**
   * The Backup [name] made from [schedule] at [version], as Velero makes one at a scheduled run:
   * the schedule's template as its spec, the template's labels (else the schedule's) with
   * `velero.io/schedule-name`, its annotations (else the schedule's, but what kubectl kept of
   * its own last apply), and the schedule as owner when it asks for it.
   */
  fun backupFromSchedule(schedule: JsonObject, name: String, version: String): String {
    checkTxt(name.isNotEmpty()) { txt(R.string.write_velero_no_name) }
    val scheduleName = schedule.text("metadata", "name").orEmpty()
    val template = schedule.at("spec", "template") as? JsonObject ?: JsonObject(emptyMap())
    val labels = (template.at("metadata", "labels") as? JsonObject ?: schedule.at("metadata", "labels") as? JsonObject).orEmpty() + (VeleroPages.SCHEDULE_LABEL to JsonPrimitive(scheduleName))
    val annotations = (template.at("metadata", "annotations") as? JsonObject ?: schedule.at("metadata", "annotations") as? JsonObject).orEmpty() - LAST_APPLIED
    return buildJsonObject {
      put("apiVersion", "${VeleroPages.GROUP}/$version")
      put("kind", "Backup")
      putJsonObject("metadata") {
        put("name", name)
        schedule.text("metadata", "namespace")?.let { put("namespace", it) }
        put("labels", JsonObject(labels))
        if (annotations.isNotEmpty()) put("annotations", JsonObject(annotations))
        if (schedule.text("spec", "useOwnerReferencesInBackup") == "true") {
          putJsonArray("ownerReferences") {
            add(
              buildJsonObject {
                put("apiVersion", "${VeleroPages.GROUP}/${schedule.text("apiVersion")?.substringAfter('/') ?: version}")
                put("kind", "Schedule")
                put("name", scheduleName)
                put("uid", schedule.text("metadata", "uid").orEmpty())
                put("controller", true)
              }
            )
          }
        }
      }
      put("spec", template)
    }.toString()
  }

  /** What `velero schedule pause` and `velero schedule unpause` change. */
  fun pause(pause: Boolean): String = buildJsonObject { putJsonObject("spec") { put("paused", pause) } }.toString()

  /**
   * The Restore [name] of the Backup [backup] of [namespace] at [version], into the namespaces it
   * was taken from: what `velero restore create --from-backup` sends without a filter, or with
   * `--include-namespaces` [only] and `--include-resources` [resource]. Velero fills in what it
   * leaves out, and keeps what exists already as it is.
   */
  fun restore(namespace: String, backup: String, name: String, version: String, only: String = ALL, resource: String? = null): String {
    checkTxt(name.isNotEmpty()) { txt(R.string.write_velero_no_name) }
    return buildJsonObject {
      put("apiVersion", "${VeleroPages.GROUP}/$version")
      put("kind", "Restore")
      putJsonObject("metadata") {
        put("name", name)
        put("namespace", namespace)
      }
      putJsonObject("spec") {
        put("backupName", backup)
        putJsonArray("includedNamespaces") { add(JsonPrimitive(only)) }
        resource?.let { putJsonArray("includedResources") { add(JsonPrimitive(it)) } }
      }
    }.toString()
  }

  /**
   * The DeleteBackupRequest of the Backup [backup] of [namespace], [uid], at [version], as
   * `velero backup delete` makes it: named after the backup by the API server, labelled with its
   * name and uid, so Velero deletes that backup and no other one that took its name since.
   */
  fun deleteRequest(namespace: String, backup: String, uid: String, version: String): String {
    checkTxt(uid.isNotEmpty()) { txt(R.string.write_velero_no_uid) }
    return buildJsonObject {
      put("apiVersion", "${VeleroPages.GROUP}/$version")
      put("kind", "DeleteBackupRequest")
      putJsonObject("metadata") {
        put("generateName", "$backup-")
        put("namespace", namespace)
        putJsonObject("labels") {
          put(VeleroPages.BACKUP_LABEL, VeleroPages.labelValue(backup))
          put(VeleroPages.BACKUP_UID_LABEL, uid)
        }
      }
      putJsonObject("spec") { put("backupName", backup) }
    }.toString()
  }

  /** A collection of Velero's at [version]. */
  fun collection(version: String, plural: String, namespace: String): String = KubeClient.collection("/apis/${VeleroPages.GROUP}/$version", plural, namespace)

  private const val LAST_APPLIED = "kubectl.kubernetes.io/last-applied-configuration"
}
