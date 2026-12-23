package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.IntegrationPages
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.Known
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.ModuleWrite
import casa.nerds.lookout.kube.Reason
import casa.nerds.lookout.kube.ReasonClass
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import java.time.Instant
import kotlinx.serialization.json.JsonObject

/** The PostgreSQL clusters without a primary, short of instances, or whose archiving or backups fail. */
object CloudNativePgModule : IntegrationModule<List<JsonObject>> {
  private const val CLUSTER = "Cluster"
  private const val PLURAL = "clusters"

  override val kind = IntegrationKind.CLOUDNATIVE_PG

  override val known = Known.each(IntegrationPages.CNPG, listOf("v1"), CLUSTER, "Backup")

  override val searched = listOf(ResourceType(CLUSTER, IntegrationPages.CNPG, "v1", PLURAL, namespaced = true))

  override val lists = setOf(Listed(IntegrationPages.CNPG, PLURAL))

  override val watched = mapOf(IntegrationPages.CNPG to setOf(CLUSTER))

  override val reasonClass = ReasonClass.DATABASE

  /** A failover is over within minutes. */
  override val pace = ReadPace.PODS

  /** Several projects have a kind called Cluster. */
  override fun named(kind: String): Txt = txt(R.string.now_where_database)

  override suspend fun read(kube: KubeClient, versionOf: VersionOf): List<JsonObject> = IntegrationReads.listed(kube, versionOf, IntegrationPages.CNPG, CLUSTER, PLURAL)

  /** Failing first. */
  override fun problems(read: List<JsonObject>, now: Instant): List<AttentionItem.OfModule> =
    Attention.troubled(read) { IntegrationPages.databaseTrouble(it, now) }.map { (namespace, name, t) -> item(namespace, name, t.message, t.failing) }

  internal fun item(namespace: String, name: String, message: Txt, failing: Boolean) =
    AttentionItem.OfModule(kind, CLUSTER, IntegrationPages.CNPG, namespace, name, message, failing, if (failing) Reason.FAILING else Reason.DEGRADED)

  override fun actions(group: String, kind: String, obj: JsonObject, path: String): List<ModuleWrite> = if (group == IntegrationPages.CNPG && kind == "Cluster") CloudNativePgWrites.actions(obj, path) else emptyList()

  override fun page(group: String, kind: String, obj: JsonObject, now: Instant): KindPage? =
    when {
      group != IntegrationPages.CNPG -> null
      kind == "Cluster" -> IntegrationPages.database(obj, now)
      kind == "Backup" -> IntegrationPages.databaseBackup(obj, now)
      else -> null
    }

  override fun groupTitle(trouble: String): Int = if (trouble == Reason.FAILING) R.string.now_group_databases_failing else R.string.now_group_databases_degraded
}
