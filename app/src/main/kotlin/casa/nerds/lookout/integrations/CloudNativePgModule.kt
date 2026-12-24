package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.Kept
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.Known
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.ModuleWrite
import casa.nerds.lookout.kube.Reason
import casa.nerds.lookout.kube.ReasonClass
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.kube.SavedFrom
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import java.io.IOException
import java.net.URLEncoder
import java.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject

/** The PostgreSQL [clusters] and what plans their backups. */
data class Databases(val clusters: List<JsonObject>, val schedules: List<JsonObject> = emptyList())

/** The PostgreSQL clusters without a primary, short of instances, or whose archiving or backups fail or stopped. */
object CloudNativePgModule : IntegrationModule<Databases> {
  private const val CLUSTER = "Cluster"
  private const val PLURAL = "clusters"

  /** A primary that does not answer within this is not waited for: the page says the rest. */
  private const val LAG_WAIT = 4_000L

  override val kind = IntegrationKind.CLOUDNATIVE_PG

  override val known = Known.each(CloudNativePgPages.GROUP, listOf("v1"), CLUSTER, "Backup", CloudNativePgBackups.SCHEDULE, *CloudNativePgPages.DECLARED.toTypedArray())

  override val searched = listOf(ResourceType(CLUSTER, CloudNativePgPages.GROUP, "v1", PLURAL, namespaced = true))

  override val lists = setOf(Listed(CloudNativePgPages.GROUP, PLURAL), Listed(CloudNativePgPages.GROUP, CloudNativePgBackups.SCHEDULES))

  override val watched = mapOf(CloudNativePgPages.GROUP to setOf(CLUSTER))

  override val reasonClass = ReasonClass.DATABASE

  /** A failover is over within minutes. */
  override val pace = ReadPace.PODS

  /** Several projects have a kind called Cluster. */
  override fun named(kind: String): Txt = txt(R.string.now_where_database)

  /**
   * The Backups themselves are left to the page of a Cluster: they pile up, and the Cluster says
   * how the last one went.
   */
  override suspend fun read(kube: KubeClient, versionOf: VersionOf): Databases = coroutineScope {
    val clusters = async { IntegrationReads.listed(kube, versionOf, CloudNativePgPages.GROUP, CLUSTER, PLURAL) }
    val schedules = async { IntegrationReads.kept(IntegrationReads.Kinds(), kube, versionOf, CloudNativePgPages.GROUP, CloudNativePgBackups.SCHEDULE, CloudNativePgBackups.SCHEDULES) }
    Databases(clusters.await(), schedules.await())
  }

  override fun unread(read: Databases): Int = Kept.unread(read.clusters)

  /** Failing first. */
  override fun problems(read: Databases, now: Instant): List<AttentionItem.OfModule> =
    Attention.troubled(read.clusters) { CloudNativePgPages.databaseTrouble(it, now, CloudNativePgBackups.schedulesOf(it, read.schedules)) }.map { (namespace, name, t) -> item(namespace, name, t.message, t.failing) }

  internal fun item(namespace: String, name: String, message: Txt, failing: Boolean) =
    AttentionItem.OfModule(kind, CLUSTER, CloudNativePgPages.GROUP, namespace, name, message, failing, if (failing) Reason.FAILING else Reason.DEGRADED)

  override fun actions(group: String, kind: String, obj: JsonObject, path: String): List<ModuleWrite> = if (group == CloudNativePgPages.GROUP && kind == "Cluster") CloudNativePgWrites.actions(obj, path) else emptyList()

  override fun page(group: String, kind: String, obj: JsonObject, now: Instant): KindPage? =
    when {
      group != CloudNativePgPages.GROUP -> null
      kind == "Cluster" -> CloudNativePgPages.database(obj, now)
      kind == "Backup" -> CloudNativePgPages.databaseBackup(obj, now)
      kind in CloudNativePgPages.DECLARED -> CloudNativePgPages.declared(obj)
      else -> null
    }

  override suspend fun page(of: PageObject, kube: KubeClient, versionOf: VersionOf): KindPage? = coroutineScope {
    val namespace = of.namespace
    if (of.group != CloudNativePgPages.GROUP || namespace == null) return@coroutineScope null
    if (of.kind == "Backup") return@coroutineScope backup(of.json(), namespace, kube, versionOf)
    if (of.kind != CLUSTER) return@coroutineScope null
    val schedules = async { beside(kube, versionOf, CloudNativePgBackups.SCHEDULE, CloudNativePgBackups.SCHEDULES, namespace, "") }
    val backups = async { beside(kube, versionOf, "Backup", CloudNativePgBackups.BACKUPS, namespace, "?labelSelector=" + URLEncoder.encode("${CloudNativePgBackups.CLUSTER_LABEL}=${of.name}", "UTF-8")) }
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

  /** The objects of [kind] in [namespace], for the page of their Cluster; null when they cannot be read, which is not to have none. */
  private suspend fun beside(kube: KubeClient, versionOf: VersionOf, kind: String, plural: String, namespace: String, query: String): List<JsonObject>? =
    try {
      versionOf(CloudNativePgPages.GROUP, kind)?.let { version -> IntegrationReads.items(kube.raw(KubeClient.collection("/apis/${CloudNativePgPages.GROUP}/$version", plural, namespace) + query)) }
    } catch (_: IOException) {
      null
    }

  override fun groupTitle(trouble: String): Int = if (trouble == Reason.FAILING) R.string.now_group_databases_failing else R.string.now_group_databases_degraded
}
