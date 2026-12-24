package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.Drafted
import casa.nerds.lookout.kube.SavedFrom
import casa.nerds.lookout.kube.VolumeSnapshots
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** The Cluster that recovers a Backup: CloudNativePG recovers into a new one, never in place. */
object CloudNativePgRecovery {
  private const val BARMAN = "barman-cloud.cloudnative-pg.io"

  /** The name the archive of the old Cluster has in the new one. */
  private const val ORIGIN = "origin"

  /**
   * What the new Cluster takes from the old one: what its data needs to be read, its size and its
   * place. Its backups are not among them, as two clusters that archive to one place mix their
   * WAL, nor its services and roles, which the old one still has.
   */
  private val KEPT =
    listOf(
      "instances", "imageName", "imageCatalogRef", "imagePullSecrets", "postgresUID", "postgresGID", "postgresql", "storage", "walStorage", "tablespaces",
      "resources", "affinity", "enableSuperuserAccess", "superuserSecret",
    )

  /** The ways a Cluster starts, each of which may name the database and the user of its app. */
  private val STARTS = listOf("initdb", "recovery", "pg_basebackup")

  private val APP = setOf("database", "owner", "secret")

  /** A new Cluster that starts from [backup], once it completed: as the Cluster it was taken [from], under its name when that one is gone. */
  fun cluster(backup: JsonObject, from: SavedFrom): Drafted? {
    if (backup.text("status", "phase") != "completed") return null
    val namespace = backup.text("metadata", "namespace") ?: return null
    val old = backup.text("spec", "cluster", "name") ?: return null
    val spec = from.obj?.at("spec") as? JsonObject
    val made = if (from.gone) old else "$old-recovered"
    val method = backup.text("status", "method") ?: backup.text("spec", "method")
    val bySnapshot = method == "volumeSnapshot"
    // One taken with PostgreSQL stopped is whole; any other starts only with the WAL of its time.
    val needsWal = method == "plugin" || bySnapshot && backup.text("status", "online") != "false"
    val origin = if (needsWal) origin(backup, spec, old) else null
    val app = STARTS.firstNotNullOfOrNull { spec.at("bootstrap", it) as? JsonObject }?.filterKeys { it in APP }.orEmpty()
    val saved = backup.list("status", "snapshotBackupStatus", "elements").groupBy { it.text("type") }
    val cluster = buildJsonObject {
      put("apiVersion", backup.text("apiVersion") ?: "${CloudNativePgPages.GROUP}/v1")
      put("kind", "Cluster")
      putJsonObject("metadata") {
        put("name", made)
        put("namespace", namespace)
      }
      putJsonObject("spec") {
        putJsonObject("bootstrap") {
          putJsonObject("recovery") {
            when {
              bySnapshot -> putJsonObject("volumeSnapshots") { snapshots(saved) }
              method == "plugin" -> Unit
              else -> putJsonObject("backup") { put("name", backup.text("metadata", "name").orEmpty()) }
            }
            if (origin != null) put("source", ORIGIN)
            if (method == "plugin") backup.text("status", "backupId")?.let { id -> putJsonObject("recoveryTarget") { put("backupID", id) } }
            app.forEach { (field, value) -> put(field, value) }
          }
        }
        if (origin != null) put("externalClusters", JsonArray(listOf(origin)))
        if (spec != null) KEPT.forEach { field -> spec[field]?.let { put(field, it) } }
        else {
          put("instances", 1)
          putJsonObject("storage") { put("size", "") }
          if ("PG_WAL" in saved) putJsonObject("walStorage") { put("size", "") }
        }
      }
    }
    val fill =
      listOfNotNull(
        if (needsWal && origin == null) txt(R.string.cnpg_recover_no_archive) else null,
        if (spec == null) txt(R.string.cnpg_recover_size) else null,
        if (origin.text("plugin", "parameters", "barmanObjectName") == "") txt(R.string.cnpg_recover_store) else null,
      )
    return Drafted(txt(R.string.cnpg_recover), cluster, notes(old, made, method, ownSecret = "secret" in app, origin), fill)
  }

  private fun notes(old: String, made: String, method: String?, ownSecret: Boolean, origin: JsonObject?): List<Txt> =
    listOfNotNull(
      when {
        made == old -> txt(R.string.cnpg_recover_back, old)
        ownSecret -> txt(R.string.cnpg_recover_new, old, made)
        else -> txt(R.string.cnpg_recover_new_secret, old, made)
      },
      txt(R.string.cnpg_recover_no_backups, old),
      if (origin != null) txt(R.string.cnpg_recover_target) else null,
      if (method != "plugin" && method != "volumeSnapshot" || origin?.get("barmanObjectStore") != null) txt(R.string.cnpg_recover_native) else null,
    )

  /** The archive of [old], a Cluster of [spec], as an external cluster: through the plugin that made [backup], else the one that archives its WAL. */
  private fun origin(backup: JsonObject, spec: JsonObject?, old: String): JsonObject? {
    val plugins = spec.list("plugins")
    val name = backup.text("spec", "pluginConfiguration", "name") ?: plugins.firstOrNull { it.text("isWALArchiver") == "true" && it.text("enabled") != "false" }?.text("name")
    val native = spec.at("backup", "barmanObjectStore") as? JsonObject
    if (name == null && native == null) return null
    return buildJsonObject {
      put("name", ORIGIN)
      if (name != null) {
        val set = plugins.firstOrNull { it.text("name") == name }.at("parameters") as? JsonObject
        putJsonObject("plugin") {
          put("name", name)
          putJsonObject("parameters") {
            set?.forEach { (key, value) -> put(key, value) }
            if (name == BARMAN) {
              if (set.text("barmanObjectName") == null) put("barmanObjectName", "")
              if (set.text("serverName") == null) put("serverName", old)
            }
          }
        }
      } else {
        putJsonObject("barmanObjectStore") {
          native?.forEach { (key, value) -> put(key, value) }
          if (native.text("serverName") == null) put("serverName", old)
        }
      }
    }
  }

  /** The VolumeSnapshots of a backup, [saved] by what each holds, as a recovery names them. */
  private fun JsonObjectBuilder.snapshots(saved: Map<String?, List<JsonElement>>) {
    saved["PG_DATA"]?.firstOrNull()?.let { put("storage", snapshot(it)) }
    saved["PG_WAL"]?.firstOrNull()?.let { put("walStorage", snapshot(it)) }
    saved["PG_TABLESPACE"]?.let { all -> putJsonObject("tablespaceStorage") { all.forEach { put(it.text("tablespaceName").orEmpty(), snapshot(it)) } } }
  }

  private fun snapshot(element: JsonElement): JsonObject = buildJsonObject {
    put("name", element.text("name").orEmpty())
    put("kind", "VolumeSnapshot")
    put("apiGroup", VolumeSnapshots.GROUP)
  }
}
