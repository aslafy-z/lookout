package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.ComingUp
import casa.nerds.lookout.kube.Kept
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.Known
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.ModuleDelete
import casa.nerds.lookout.kube.ModuleWrite
import casa.nerds.lookout.kube.Reason
import casa.nerds.lookout.kube.ReasonClass
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.kube.SavedFrom
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.io.IOException
import java.net.URLEncoder
import java.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject

/** The PostgreSQL [clusters], what plans their backups, and what is [declared] inside them, by kind. */
data class Databases(val clusters: List<JsonObject>, val schedules: List<JsonObject> = emptyList(), val declared: Map<String, List<JsonObject>> = emptyMap())

/** The PostgreSQL clusters without a primary, short of instances, or whose archiving or backups fail or stopped, and what the operator could not apply inside them. */
object CloudNativePgModule : IntegrationModule<Databases> {
  private const val CLUSTER = "Cluster"
  private const val PLURAL = "clusters"

  /** The trouble of a database, a publication or a subscription that is not in PostgreSQL as it is declared. */
  private const val NOT_APPLIED = "not-applied"

  /**
   * What the operator adds to the name of [cluster] to name the Secrets it writes for it: the users,
   * then the certificates. One the spec names in its place is a person's to make, the superuser has
   * one only when asked for, and a replica takes its users from its source.
   */
  private fun secrets(cluster: JsonObject): List<String> {
    val spec = cluster.at("spec")
    val (method, start) = (spec.at("bootstrap") as? JsonObject)?.entries?.firstOrNull()?.toPair() ?: (null to null)
    val makesUser = start.text("database") != null && start.text("owner") != null && start.text("secret", "name") == null && (method == "initdb" || spec.text("replica", "enabled") != "true")
    fun own(certificate: String) = spec.text("certificates", certificate) == null
    return listOfNotNull(
      "-app".takeIf { makesUser },
      "-superuser".takeIf { spec.text("enableSuperuserAccess") == "true" && spec.text("superuserSecret", "name") == null },
      "-ca".takeIf { own("serverCASecret") || own("clientCASecret") },
      "-server".takeIf { own("serverTLSSecret") },
      "-replication".takeIf { own("replicationTLSSecret") },
    )
  }

  /** A primary that does not answer within this is not waited for: the page says the rest. */
  private const val LAG_WAIT = 4_000L

  override val kind = IntegrationKind.CLOUDNATIVE_PG

  override val known = Known.each(CloudNativePgPages.GROUP, listOf("v1"), CLUSTER, "Backup", CloudNativePgBackups.SCHEDULE, *CloudNativePgPages.DECLARED.keys.toTypedArray())

  override val searched = listOf(ResourceType(CLUSTER, CloudNativePgPages.GROUP, "v1", PLURAL, namespaced = true))

  override val lists = (listOf(PLURAL, CloudNativePgBackups.SCHEDULES) + CloudNativePgPages.DECLARED.values).map { Listed(CloudNativePgPages.GROUP, it) }.toSet()

  override val watched = mapOf(CloudNativePgPages.GROUP to CloudNativePgPages.DECLARED.keys + CLUSTER)

  override val reasonClass = ReasonClass.DATABASE

  /** A failover is over within minutes. */
  override val pace = ReadPace.PODS

  /** Several projects have a kind called Cluster. */
  override fun named(kind: String): Txt = if (kind == CLUSTER) txt(R.string.now_where_database) else raw("PostgreSQL $kind")

  /**
   * The Backups themselves are left to the page of a Cluster: they pile up, and the Cluster says
   * how the last one went.
   */
  override suspend fun read(kube: KubeClient, versionOf: VersionOf): Databases = coroutineScope {
    val clusters = async { IntegrationReads.listed(kube, versionOf, CloudNativePgPages.GROUP, CLUSTER, PLURAL) }
    fun kept(kind: String, plural: String) = async { IntegrationReads.kept(IntegrationReads.Kinds(), kube, versionOf, CloudNativePgPages.GROUP, kind, plural) }
    val schedules = kept(CloudNativePgBackups.SCHEDULE, CloudNativePgBackups.SCHEDULES)
    val declared = CloudNativePgPages.DECLARED.mapValues { (kind, plural) -> kept(kind, plural) }
    Databases(clusters.await(), schedules.await(), declared.mapValues { it.value.await() })
  }

  override fun unread(read: Databases): Int = Kept.unread(read.clusters)

  /** The clusters, failing first, then what is declared inside them. */
  override fun problems(read: Databases, now: Instant): List<AttentionItem.OfModule> =
    Attention.troubled(read.clusters) { CloudNativePgPages.databaseTrouble(it, now, CloudNativePgBackups.schedulesOf(it, read.schedules)) }.map { (namespace, name, t) -> item(namespace, name, t.message, t.failing) } +
      read.declared.flatMap { (kind, objects) ->
        Attention.troubled(objects) { CloudNativePgPages.declaredTrouble(it, now) }.map { (namespace, name, t) -> AttentionItem.OfModule(this.kind, kind, CloudNativePgPages.GROUP, namespace, name, t.message, t.failing, NOT_APPLIED) }
      }

  override fun runsAhead(read: Databases, now: Instant): List<ComingUp.Run> = CloudNativePgBackups.runsAhead(read.schedules, now)

  internal fun item(namespace: String, name: String, message: Txt, failing: Boolean) =
    AttentionItem.OfModule(kind, CLUSTER, CloudNativePgPages.GROUP, namespace, name, message, failing, if (failing) Reason.FAILING else Reason.DEGRADED)

  /** The Cluster that is to write a Secret the cluster lacks, such as the one an app waits for to log in. */
  override fun makers(kind: String, namespace: String, name: String, read: Databases?): List<ModuleLink> =
    if (kind != "Secret") emptyList()
    else
      read?.clusters.orEmpty()
        .filter { c -> Attention.named(c).let { (ns, database) -> ns == namespace && secrets(c).any { database + it == name } } }
        .map { c -> Attention.named(c).second }
        .map { database -> ModuleLink(txt(R.string.now_where_database), database, ObjectKey(CLUSTER, namespace, database, CloudNativePgPages.GROUP)) }

  override fun actions(group: String, kind: String, obj: JsonObject, path: String): List<ModuleWrite> =
    when {
      group != CloudNativePgPages.GROUP -> emptyList()
      kind == CLUSTER -> CloudNativePgWrites.actions(obj, path)
      kind == CloudNativePgBackups.SCHEDULE -> CloudNativePgWrites.scheduleActions(obj, path)
      else -> emptyList()
    }

  override fun deletes(kind: String, group: String?): ModuleDelete? = CloudNativePgDeletes.unread(kind, group)

  override suspend fun deleted(kube: KubeClient, kind: String, group: String?, uid: String, path: String): ModuleDelete? = CloudNativePgDeletes.read(kube, kind, path)

  /** What they hold is in a PostgreSQL of their namespace: only the delete of their kind leaves it running without them. */
  override val reaching: List<Reaching> =
    CloudNativePgPages.DECLARED.keys.map { kind -> Reaching.each(CloudNativePgPages.GROUP, kind, null) { obj, _ -> CloudNativePgDeletes.of(kind, obj).warning != null } }

  override fun page(group: String, kind: String, obj: JsonObject, now: Instant): KindPage? =
    when {
      group != CloudNativePgPages.GROUP -> null
      kind == "Cluster" -> CloudNativePgPages.database(obj, now)
      kind == "Backup" -> CloudNativePgPages.databaseBackup(obj, now)
      kind == CloudNativePgBackups.SCHEDULE -> CloudNativePgBackups.schedule(obj, backups = null, now)
      kind in CloudNativePgPages.DECLARED -> CloudNativePgPages.declared(obj)
      else -> null
    }

  override suspend fun page(of: PageObject, kube: KubeClient, versionOf: VersionOf): KindPage? = coroutineScope {
    val namespace = of.namespace
    if (of.group != CloudNativePgPages.GROUP || namespace == null) return@coroutineScope null
    if (of.kind == "Backup") return@coroutineScope backup(of.json(), namespace, kube, versionOf)
    if (of.kind == CloudNativePgBackups.SCHEDULE) return@coroutineScope CloudNativePgBackups.schedule(of.json(), labelled(kube, versionOf, CloudNativePgBackups.SCHEDULE_LABEL, of.name, namespace), Instant.now())
    if (of.kind != CLUSTER) return@coroutineScope null
    val schedules = async { beside(kube, versionOf, CloudNativePgBackups.SCHEDULE, CloudNativePgBackups.SCHEDULES, namespace, "") }
    val backups = async { labelled(kube, versionOf, CloudNativePgBackups.CLUSTER_LABEL, of.name, namespace) }
    val obj = of.json()
    val primary = obj.text("status", "currentPrimary")
    val lags = if (primary.isNullOrEmpty() || obj.list("status", "instanceNames").size < 2) null else withTimeoutOrNull(LAG_WAIT) { CloudNativePgReplication.read(namespace, primary) { kube.raw(it) } }
    CloudNativePgPages.database(obj, Instant.now(), CloudNativePgPages.Beside(schedules.await()?.let { CloudNativePgBackups.schedulesOf(obj, it) }, backups.await(), lags))
  }

  /** The page of the Backup [obj], with the Cluster that would recover it, written as the one it was taken from is now. */
  private suspend fun backup(obj: JsonObject, namespace: String, kube: KubeClient, versionOf: VersionOf): KindPage {
    val page = CloudNativePgPages.databaseBackup(obj)
    val cluster = obj.text("spec", "cluster", "name")
    if (cluster == null || obj.text("status", "phase") != "completed") return page
    val version = versionOf(CloudNativePgPages.GROUP, CLUSTER)
    val from = if (version == null) SavedFrom(null) else SavedFrom.read(kube, KubeClient.collection("/apis/${CloudNativePgPages.GROUP}/$version", PLURAL, namespace) + "/$cluster")
    return page.copy(next = CloudNativePgRecovery.cluster(obj, from))
  }

  /** The Backups of [namespace] whose [label] is [value]. */
  private suspend fun labelled(kube: KubeClient, versionOf: VersionOf, label: String, value: String, namespace: String): List<JsonObject>? =
    beside(kube, versionOf, "Backup", CloudNativePgBackups.BACKUPS, namespace, "?labelSelector=" + URLEncoder.encode("$label=$value", "UTF-8"))

  /** The objects of [kind] in [namespace], for the page of their Cluster; null when they cannot be read, which is not to have none. */
  private suspend fun beside(kube: KubeClient, versionOf: VersionOf, kind: String, plural: String, namespace: String, query: String): List<JsonObject>? =
    try {
      versionOf(CloudNativePgPages.GROUP, kind)?.let { version -> IntegrationReads.items(kube.raw(KubeClient.collection("/apis/${CloudNativePgPages.GROUP}/$version", plural, namespace) + query)) }
    } catch (_: IOException) {
      null
    }

  override fun groupTitle(trouble: String): Int =
    when (trouble) {
      Reason.FAILING -> R.string.now_group_databases_failing
      NOT_APPLIED -> R.string.now_group_databases_not_applied
      else -> R.string.now_group_databases_degraded
    }
}
