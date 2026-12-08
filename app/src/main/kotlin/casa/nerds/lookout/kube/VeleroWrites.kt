package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.checkTxt
import casa.nerds.lookout.text.txt
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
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

  /** What a person can do to the Velero object of [kind] served at [path], given its state. */
  fun actions(kind: String, obj: JsonObject, path: String): List<WriteAction> {
    val namespace = obj.text("metadata", "namespace") ?: return emptyList()
    val name = obj.text("metadata", "name") ?: return emptyList()
    val phase = obj.text("status", "phase")
    return when (kind) {
      "Schedule" -> {
        val paused = obj.text("spec", "paused") == "true"
        listOfNotNull(
          // A schedule Velero cannot read has no template it would back up from either.
          if (phase == "FailedValidation") null else WriteAction.VeleroBackupNow(namespace, name, backup = ""),
          WriteAction.VeleroPause(path, namespace, name, pause = !paused),
        )
      }
      "Backup" -> {
        // A backup that ran has its log and its results in the storage location; one Velero refused never ran.
        val ran = phase == "Completed" || phase == "PartiallyFailed" || phase == "Failed"
        val told = (obj.text("status", "errors")?.toIntOrNull() ?: 0) + (obj.text("status", "warnings")?.toIntOrNull() ?: 0) > 0
        listOfNotNull(
          if (ran) WriteAction.VeleroDownload(namespace, name, kind, listOf(VeleroFiles.BACKUP_LOG), request = "") else null,
          if (ran && told) WriteAction.VeleroDownload(namespace, name, kind, listOf(VeleroFiles.BACKUP_RESULTS), request = "") else null,
          if (phase == "Completed" || phase == "PartiallyFailed") WriteAction.VeleroDownload(namespace, name, kind, listOf(VeleroFiles.BACKUP_RESOURCE_LIST, VeleroFiles.BACKUP_VOLUME_INFOS), request = "") else null,
          // Velero restores only a backup that ended with its files written.
          if (phase == "Completed" || phase == "PartiallyFailed") WriteAction.VeleroRestore(namespace, name, restore = "") else null,
          if (phase == "Deleting") null else WriteAction.VeleroDeleteBackup(namespace, name, obj.text("metadata", "uid").orEmpty()),
        )
      }
      "Restore" -> {
        val ran = phase == "Completed" || phase == "PartiallyFailed" || phase == "Failed"
        if (!ran) emptyList()
        else listOf(WriteAction.VeleroDownload(namespace, name, kind, listOf(VeleroFiles.RESTORE_LOG), request = ""), WriteAction.VeleroDownload(namespace, name, kind, listOf(VeleroFiles.RESTORE_RESULTS), request = ""))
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
   * The Restore [name] of the whole Backup [backup] of [namespace] at [version], into the
   * namespaces it was taken from: what `velero restore create --from-backup` sends without a
   * filter. Velero fills in what it leaves out, and keeps what exists already as it is.
   */
  fun restore(namespace: String, backup: String, name: String, version: String): String {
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
        putJsonArray("includedNamespaces") { add(JsonPrimitive("*")) }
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

  private fun JsonElement.at(vararg keys: String): JsonElement? {
    var current: JsonElement = this
    for (k in keys) current = (current as? JsonObject)?.get(k) ?: return null
    return current
  }

  private fun JsonElement.text(vararg keys: String): String? = (at(*keys) as? JsonPrimitive)?.contentOrNull
}
