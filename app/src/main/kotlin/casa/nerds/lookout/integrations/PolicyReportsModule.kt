package casa.nerds.lookout.integrations

import casa.nerds.lookout.kube.ApiPath
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.EntryList
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.Known
import casa.nerds.lookout.kube.KubeApiException
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.text.raw
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject

/** The policies an object does not follow, on its page. An audit is no incident: Now tells none, and nothing is read for it. */
object PolicyReportsModule : IntegrationModule<Unit> {
  private const val NOT_FOUND = 404

  override val kind = IntegrationKind.POLICY_REPORTS

  override val known = PolicyReports.KINDS.map { Known(it.group, it.name, listOf(it.version)) }

  override val lists = emptySet<Listed>()

  override val watched = emptyMap<String, Set<String>>()

  override suspend fun read(kube: KubeClient, versionOf: VersionOf) = Unit

  override fun problems(read: Unit, now: Instant): List<AttentionItem.OfModule> = emptyList()

  override fun groupTitle(trouble: String): Int? = null

  /** The reports on an object are asked for by its uid. Both groups are asked where the cluster serves both: two engines may each write to one. */
  override suspend fun about(of: PageObject, kube: KubeClient, versionOf: VersionOf): EntryList? = coroutineScope {
    if (of.found.none { it.kind == kind && !it.unread }) return@coroutineScope null
    val uid = of.json().text("metadata", "uid")?.ifEmpty { null } ?: return@coroutineScope null
    val reads = PolicyReports.KINDS.filter { it.namespaced == (of.namespace != null) }.map { async { it to report(kube, versionOf, it, of.namespace, uid) } }.awaitAll()
    PolicyReports.checks(reads.mapNotNull { it.second.getOrNull() }, Instant.now(), reads.filter { it.second.isFailure }.map { it.first.name })
  }

  /** The report of [kind] on the object of [uid]: null when there is none or the cluster does not serve the kind, a failure when it could not be read. */
  private suspend fun report(kube: KubeClient, versionOf: VersionOf, kind: PolicyReports.Kind, namespace: String?, uid: String): Result<JsonObject?> =
    try {
      Result.success(versionOf(kind.group, kind.name)?.let { version -> kube.raw(KubeClient.collection("/apis/${kind.group}/$version", kind.plural, namespace) + "/" + ApiPath.segment(uid)) })
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      if (e is KubeApiException && e.code == NOT_FOUND) Result.success(null) else Result.failure(e)
    }

  override fun page(group: String, kind: String, obj: JsonObject, now: Instant): KindPage? =
    if (PolicyReports.KINDS.none { it.group == group && it.name == kind }) null
    else KindPage(links = listOfNotNull(PolicyReports.about(obj)?.let { raw(it.kind) to it }), lists = listOfNotNull(PolicyReports.checks(listOf(obj), now)))
}
