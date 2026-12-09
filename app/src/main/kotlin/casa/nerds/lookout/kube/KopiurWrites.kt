package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.checkTxt
import casa.nerds.lookout.text.txt
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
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
  const val RUN_REQUESTED = "${KopiurPages.GROUP}/run-requested"
  const val RUN_MODE = "${KopiurPages.GROUP}/run-mode"

  /** The kinds the plugin suspends and resumes. */
  private val SUSPENDABLE = setOf("SnapshotSchedule", "SnapshotPolicy", "Repository", "ClusterRepository", "RepositoryReplication", "SnapshotReplication")

  /** What a person can do to the Kopiur object of [kind] served at [path], given its state. */
  fun actions(kind: String, obj: JsonObject, path: String): List<WriteAction> {
    val namespace = obj.text("metadata", "namespace").orEmpty()
    val name = obj.text("metadata", "name") ?: return emptyList()
    val suspended = (if (kind == "SnapshotSchedule") obj.text("spec", "schedule", "suspend") else obj.text("spec", "suspend")) == "true"
    val suspend = if (kind in SUSPENDABLE) WriteAction.KopiurSuspend(path, namespace, name, kind, suspend = !suspended) else null
    return when (kind) {
      // A schedule that picks its policies by labels runs several: the plugin runs one policy.
      "SnapshotSchedule" -> listOfNotNull(obj.text("spec", "policyRef", "name")?.let { WriteAction.KopiurBackupNow(namespace, it, snapshot = "") }, suspend)
      "SnapshotPolicy" -> listOfNotNull(WriteAction.KopiurBackupNow(namespace, name, snapshot = ""), suspend)
      "Snapshot" -> listOfNotNull(restorable(obj)?.let { claim -> WriteAction.KopiurRestore(namespace, name, restore = "", claim = claim, target = "") })
      "Maintenance" -> if (obj.text("status", "manualRun", "phase") == "Running") emptyList() else listOf(WriteAction.KopiurRun(path, namespace, name, kind, full = false, at = ""))
      "RepositoryReplication", "SnapshotReplication" -> listOfNotNull(WriteAction.KopiurRun(path, namespace, name, kind, full = false, at = "").takeIf { obj.text("status", "manualRun", "phase") != "Running" }, suspend)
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
   */
  fun backupNow(namespace: String, policy: String, name: String, version: String): String {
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
      putJsonObject("spec") { putJsonObject("policyRef") { put("name", policy) } }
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

  /**
   * The Restore [name] of the Snapshot [snapshot] of [namespace] at [version] into the new claim
   * [target], sized, made and stored like the claim [source] it was taken from: what `kubectl
   * kopiur restore --from-snapshot --create-pvc` sends. Kopiur makes the claim and leaves it when
   * the Restore is deleted; nothing that exists is written over.
   */
  fun restore(namespace: String, snapshot: String, name: String, target: String, source: JsonObject, version: String): String {
    checkTxt(name.isNotEmpty() && target.isNotEmpty()) { txt(R.string.write_velero_no_name) }
    val capacity = source.text("status", "capacity", "storage") ?: source.text("spec", "resources", "requests", "storage")
    checkTxt(capacity != null) { txt(R.string.write_kopiur_no_capacity) }
    val modes = (source.at("spec", "accessModes") as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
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
            put("name", target)
            put("capacity", capacity)
            if (modes.isNotEmpty()) putJsonArray("accessModes") { modes.forEach { add(JsonPrimitive(it)) } }
            source.text("spec", "storageClassName")?.let { put("storageClassName", it) }
          }
        }
      }
    }.toString()
  }

  /** A collection of Kopiur's at [version]. */
  fun collection(version: String, plural: String, namespace: String): String = KubeClient.collection("/apis/${KopiurPages.GROUP}/$version", plural, namespace)

  private fun JsonElement.at(vararg keys: String): JsonElement? {
    var current: JsonElement = this
    for (k in keys) current = (current as? JsonObject)?.get(k) ?: return null
    return current
  }

  private fun JsonElement.text(vararg keys: String): String? = (at(*keys) as? JsonPrimitive)?.contentOrNull
}
