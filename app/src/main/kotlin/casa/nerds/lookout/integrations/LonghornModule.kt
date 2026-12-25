package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.Conditions.SETUP_GRACE
import casa.nerds.lookout.integrations.Conditions.time
import casa.nerds.lookout.integrations.IntegrationReads.kept
import casa.nerds.lookout.integrations.Longhorn.BACKUP
import casa.nerds.lookout.integrations.Longhorn.BACKUP_VOLUME
import casa.nerds.lookout.integrations.Longhorn.ENGINE
import casa.nerds.lookout.integrations.Longhorn.GROUP
import casa.nerds.lookout.integrations.Longhorn.JOB
import casa.nerds.lookout.integrations.Longhorn.NODE
import casa.nerds.lookout.integrations.Longhorn.REPLICA
import casa.nerds.lookout.integrations.Longhorn.TARGET
import casa.nerds.lookout.integrations.Longhorn.VOLUME
import casa.nerds.lookout.integrations.Longhorn.VOLUMES
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.EntryList
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.Known
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.ModuleDelete
import casa.nerds.lookout.kube.ModuleEvent
import casa.nerds.lookout.kube.Reason
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.net.URLEncoder
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject

/** What Now reads of Longhorn: its volumes, the machines whose disks it uses, and where backups go. */
data class LonghornLists(val volumes: List<JsonObject>, val nodes: List<JsonObject> = emptyList(), val targets: List<JsonObject> = emptyList())

/** The volumes whose data cannot be read or lacks a copy, the disks Longhorn cannot use, and a backup store that does not answer. */
object LonghornModule : IntegrationModule<LonghornLists> {
  override val kind = IntegrationKind.LONGHORN

  override val known = Known.each(GROUP, listOf("v1beta2"), VOLUME, REPLICA, ENGINE, NODE, TARGET, BACKUP, BACKUP_VOLUME, JOB)

  override val lists = setOf(Listed(GROUP, VOLUMES), Listed(GROUP, Longhorn.NODES), Listed(GROUP, Longhorn.TARGETS))

  override val watched = mapOf(GROUP to setOf(VOLUME, NODE, TARGET))

  override val pace = ReadPace.WORKLOADS

  override val reasonClass = "storage"

  override suspend fun read(kube: KubeClient, versionOf: VersionOf): LonghornLists = coroutineScope {
    val kinds = IntegrationReads.Kinds()
    val nodes = async { kept(kinds, kube, versionOf, GROUP, NODE, Longhorn.NODES) }
    val targets = async { kept(kinds, kube, versionOf, GROUP, TARGET, Longhorn.TARGETS) }
    LonghornLists(kept(kinds, kube, versionOf, GROUP, VOLUME, VOLUMES), nodes.await(), targets.await()).also { kinds.check() }
  }

  override fun problems(read: LonghornLists, now: Instant): List<AttentionItem.OfModule> =
    (read.volumes.mapNotNull { volume(it, now) } + read.nodes.mapNotNull { node(it, now) } + read.targets.mapNotNull { target(it, now) }).sortedWith(
      compareBy({ !it.failing }, { it.kind }, { it.name })
    )

  private fun item(kind: String, obj: JsonObject, message: Txt, trouble: String): AttentionItem.OfModule {
    val (namespace, name) = Attention.named(obj)
    return AttentionItem.OfModule(this.kind, kind, GROUP, namespace, name, message, failing = trouble == Reason.FAILING, trouble)
  }

  /** A volume goes by its claim: its own name is the uid of that. */
  private fun volume(obj: JsonObject, now: Instant): AttentionItem.OfModule? {
    if (obj.text("metadata", "deletionTimestamp") != null) return null
    val at = Longhorn.standing(obj, now)
    val trouble = at.trouble ?: return null
    return item(VOLUME, obj, listOfNotNull(at.said, at.why).joined("\n"), trouble)
      .copy(title = Longhorn.claim(obj)?.let { (namespace, name) -> raw("$namespace/$name") }, event = at.since?.let { ModuleEvent(txt(R.string.now_lh_degraded), it.toString()) })
  }

  private fun node(obj: JsonObject, now: Instant): AttentionItem.OfModule? {
    val broken = Longhorn.broken(obj, now, SETUP_GRACE).ifEmpty { return null }
    return item(NODE, obj, broken.map { (path, why) -> if (why == null) txt(R.string.now_lh_disk, path) else txt(R.string.now_lh_disk_why, path, why) }.joined("\n"), Reason.DISK)
  }

  private fun target(obj: JsonObject, now: Instant): AttentionItem.OfModule? {
    val unreached = Longhorn.unreached(obj) ?: return null
    val since = time(unreached.at("lastTransitionTime"))
    if (since != null && Duration.between(since, now) < SETUP_GRACE) return null
    return item(TARGET, obj, unreached.text("message")?.ifEmpty { null }?.let(::raw) ?: txt(R.string.state_no_answer), Reason.STORE).copy(title = txt(R.string.now_lh_store, obj.text("metadata", "name").orEmpty()))
  }

  /** The volume of Longhorn under a claim it made, or under a PersistentVolume of its driver. */
  override suspend fun about(of: PageObject, kube: KubeClient, versionOf: VersionOf): EntryList? {
    if (of.group.isNotEmpty() || of.found.none { it.kind == kind && !it.unread }) return null
    val name =
      when (of.kind) {
        "PersistentVolumeClaim" -> of.json().takeIf { it.text("metadata", "annotations", PROVISIONER) == Longhorn.DRIVER }.text("spec", "volumeName")
        "PersistentVolume" -> of.json().at("spec", "csi").takeIf { it.text("driver") == Longhorn.DRIVER }.text("volumeHandle")
        else -> null
      }?.ifEmpty { null } ?: return null
    val title = txt(R.string.list_lh_volume)
    return try {
      named(kube, versionOf, name)?.let { EntryList("longhorn", title, listOf(Longhorn.under(it, Instant.now()))) }
    } catch (e: Exception) {
      if (e is CancellationException) throw e
      EntryList("longhorn", title, emptyList(), unread = listOf(VOLUME))
    }
  }

  /** The annotation by which a claim names the driver that made its volume. */
  private const val PROVISIONER = "volume.kubernetes.io/storage-provisioner"

  /** The volume [name], in whichever namespace Longhorn runs; null when it is not there. */
  private suspend fun named(kube: KubeClient, versionOf: VersionOf, name: String): JsonObject? =
    versionOf(GROUP, VOLUME)?.let { version ->
      val path = KubeClient.collection("/apis/$GROUP/$version", VOLUMES, null) + "?fieldSelector=" + URLEncoder.encode("metadata.name=$name", "UTF-8")
      IntegrationReads.items(kube.raw(path)).firstOrNull { it.text("metadata", "name") == name }
    }

  override suspend fun page(of: PageObject, kube: KubeClient, versionOf: VersionOf): KindPage? = coroutineScope {
    if (of.group != GROUP) return@coroutineScope null
    if (of.kind == JOB) return@coroutineScope Longhorn.job(of.json(), Instant.now(), IntegrationReads.within(kube, versionOf, GROUP, VOLUME, VOLUMES, of.namespace))
    if (of.kind != VOLUME) return@coroutineScope null
    val jobs = async { IntegrationReads.within(kube, versionOf, GROUP, JOB, Longhorn.JOBS, of.namespace) }
    val selector = "${Longhorn.OF_VOLUME}=${of.name}"
    val replicas = async { IntegrationReads.within(kube, versionOf, GROUP, REPLICA, Longhorn.REPLICAS, of.namespace, selector) }
    val engines = async { IntegrationReads.labelled(kube, versionOf, GROUP, ENGINE, Longhorn.ENGINES, of.namespace, selector) }
    // A volume that moves to another machine has two for a moment: the one it is served by is active.
    val engine = engines.await().let { all -> all.firstOrNull { it.text("spec", "active") == "true" } ?: all.firstOrNull() }
    Longhorn.volume(of.json(), Instant.now(), replicas.await(), engine, jobs.await())
  }

  override fun page(group: String, kind: String, obj: JsonObject, now: Instant): KindPage? =
    if (group != GROUP) null
    else
      when (kind) {
        VOLUME -> Longhorn.volume(obj, now)
        NODE -> Longhorn.node(obj)
        TARGET -> Longhorn.target(obj, now)
        BACKUP -> Longhorn.backup(obj, now)
        JOB -> Longhorn.job(obj, now)
        else -> null
      }

  /** A Volume is the data itself, whatever its PersistentVolume is told to keep; a backup goes from the store with its object. */
  override fun deletes(kind: String, group: String?): ModuleDelete? =
    if (group != GROUP) null
    else
      when (kind) {
        VOLUME -> ModuleDelete(warning = txt(R.string.delete_lh_volume), typed = true)
        BACKUP -> ModuleDelete(warning = txt(R.string.delete_lh_backup), typed = true)
        BACKUP_VOLUME -> ModuleDelete(warning = txt(R.string.delete_lh_backups), typed = true)
        JOB -> ModuleDelete(note = txt(R.string.delete_lh_job))
        else -> null
      }

  override suspend fun deleted(kube: KubeClient, kind: String, group: String?, uid: String, path: String): ModuleDelete? {
    val said = deletes(kind, group)
    if (said == null || kind != BACKUP && kind != BACKUP_VOLUME) return said
    return if (staysInStore(kube.raw(path))) ModuleDelete(note = txt(R.string.delete_lh_kept)) else said
  }

  private fun staysInStore(backup: JsonObject): Boolean = backup.at("metadata", "labels", Longhorn.KEPT_IN_STORE) != null

  /** The data of its volumes is on the disks of the machines, and that of its backups in a store. */
  override val reaching: List<Reaching> =
    listOf(
      Reaching.each(GROUP, VOLUME, VOLUMES) { _, _ -> true },
      Reaching.each(GROUP, BACKUP, Longhorn.BACKUPS) { backup, _ -> !staysInStore(backup) },
      Reaching.each(GROUP, BACKUP_VOLUME, Longhorn.BACKUP_VOLUMES) { volume, _ -> !staysInStore(volume) },
    )

  override fun groupTitle(trouble: String): Int =
    when (trouble) {
      Reason.FAILING -> R.string.now_group_lh_lost
      Reason.DISK -> R.string.now_group_lh_disks
      Reason.STORE -> R.string.now_group_lh_stores
      else -> R.string.now_group_lh_short
    }
}
