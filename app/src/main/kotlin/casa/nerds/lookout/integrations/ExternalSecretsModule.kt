package casa.nerds.lookout.integrations

import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.R
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.integrations.ExternalSecretsPages.CLUSTER_STORE
import casa.nerds.lookout.integrations.ExternalSecretsPages.GROUP
import casa.nerds.lookout.integrations.ExternalSecretsPages.SECRET
import casa.nerds.lookout.integrations.ExternalSecretsPages.SECRETS
import casa.nerds.lookout.integrations.ExternalSecretsPages.STORE
import casa.nerds.lookout.integrations.IntegrationReads.kept
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.FormCustom
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.Known
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.KubeEvent
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.ModuleWrite
import casa.nerds.lookout.kube.Named
import casa.nerds.lookout.kube.Naming
import casa.nerds.lookout.kube.Reason
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.kube.Subject
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject

/** The lists of External Secrets Now reads: the [secrets], by kind the [stores] they read from, and the [causes] the events tell of those in trouble. */
data class ExternalSecretsLists(val secrets: List<JsonObject>, val stores: List<Pair<String, List<JsonObject>>> = emptyList(), val causes: Map<Subject, String> = emptyMap())

/** The stores that do not answer, and the ExternalSecrets that made no Secret or no longer refresh it. */
object ExternalSecretsModule : IntegrationModule<ExternalSecretsLists> {
  override val kind = IntegrationKind.EXTERNAL_SECRETS

  override val known = Known.each(GROUP, listOf("v1", "v1beta1"), SECRET, STORE, CLUSTER_STORE)

  override val searched = listOf(ResourceType(SECRET, GROUP, "v1", SECRETS, namespaced = true))

  override val lists = setOf(Listed(GROUP, SECRETS), Listed(GROUP, "secretstores"), Listed(GROUP, "clustersecretstores", namespaced = false))

  override val watched = mapOf(GROUP to setOf(SECRET, STORE, CLUSTER_STORE))

  /** The stores of the cluster are offered for what an ExternalSecret reads from, each with its kind. */
  private val stored = listOf(CLUSTER_STORE, STORE).map { Named(it, GROUP, sets = mapOf("kind" to it)) }.let { Naming("secretStoreRef.name" to it, "storeRef.name" to it) }

  override fun form(group: String, kind: String): FormCustom? = stored.takeIf { group == GROUP && kind == SECRET }

  /** Each kind is read on its own: credentials of one namespace may not list the ClusterSecretStores. */
  override suspend fun read(kube: KubeClient, versionOf: VersionOf): ExternalSecretsLists = coroutineScope {
    val kinds = IntegrationReads.Kinds()
    val secrets = async { kept(kinds, kube, versionOf, GROUP, SECRET, SECRETS) }
    val stores =
      listOf(
        async { STORE to kept(kinds, kube, versionOf, GROUP, STORE, "secretstores") },
        async { CLUSTER_STORE to kept(kinds, kube, versionOf, GROUP, CLUSTER_STORE, "clustersecretstores", namespaced = false) },
      )
    val now = Instant.now()
    val read = ExternalSecretsLists(secrets.await(), stores.awaitAll()).also { kinds.check() }
    val failing =
      listOfNotNull(SECRET.takeIf { read.secrets.any { ExternalSecretsPages.secretTrouble(it, now) != null } }) +
        read.stores.filter { (_, items) -> items.any { ExternalSecretsPages.storeTrouble(it, now) != null } }.map { it.first }
    read.copy(causes = failing.map { async { causes(kube, it) } }.awaitAll().flatMap { it.entries }.associate { it.key to it.value })
  }

  /** What the last warning about each object of [kind] says; none when the events cannot be read, the objects then say what they know. */
  private suspend fun causes(kube: KubeClient, kind: String): Map<Subject, String> =
    try {
      kube.listEvents(kind = kind).items.groupBy { Subject(kind, it.involvedObject.namespace.orEmpty(), it.involvedObject.name.orEmpty()) }.mapNotNull { (of, events) -> last(events)?.let { of to it } }.toMap()
    } catch (e: Exception) {
      if (e is CancellationException) throw e
      emptyMap()
    }

  private fun last(events: List<KubeEvent>): String? = events.filter { it.isWarning }.maxByOrNull { it.lastSeen ?: Instant.MIN }?.message?.trim()?.ifEmpty { null }

  /**
   * Failing first. A store that is listed stands for the ExternalSecrets that got no value from
   * it, and holds back every one that reads from it: none is refreshed until it answers.
   */
  override fun problems(read: ExternalSecretsLists, now: Instant): List<AttentionItem.OfModule> {
    fun subject(o: JsonObject) = Attention.named(o).let { (namespace, name) -> Subject(SECRET, namespace, name) }
    val readers = read.secrets.flatMap { o -> ExternalSecretsPages.storesOf(o).map { it to o } }.groupBy({ it.first }, { it.second })
    val stores =
      read.stores.flatMap { (kind, items) ->
        Attention.troubled(items) { o -> ExternalSecretsPages.storeTrouble(o, now, Attention.named(o).let { (namespace, name) -> read.causes[Subject(kind, namespace, name)] }) }
          .map { (namespace, name, t) ->
            val held = readers[Subject(kind, namespace, name)].orEmpty()
            item(kind, namespace, name, t.message, failing = true, Reason.STORE).copy(holds = held.size, standsFor = held.filter(ExternalSecretsPages::waitsForStore).map(::subject))
          }
      }
    val told = stores.flatMapTo(HashSet()) { it.standsFor }
    val secrets =
      Attention.troubled(read.secrets.filter { subject(it) !in told }) { ExternalSecretsPages.secretTrouble(it, now, read.causes[subject(it)]) }
        .map { (namespace, name, t) -> item(SECRET, namespace, name, t.message, t.failing, if (t.failing) Reason.FAILING else Reason.STALE) }
    return (stores + secrets).sortedBy { it.severity }
  }

  private fun item(kind: String, namespace: String, name: String, message: Txt, failing: Boolean, trouble: String) =
    AttentionItem.OfModule(this.kind, kind, GROUP, namespace, name, message, failing, trouble)

  override fun actions(group: String, kind: String, obj: JsonObject, path: String): List<ModuleWrite> = if (group == GROUP && kind == SECRET) ExternalSecretsWrites.actions(obj, path) else emptyList()

  /** The ExternalSecrets that fill the Secret [name] of [namespace]. */
  private fun fill(namespace: String, name: String, read: ExternalSecretsLists?): List<ModuleLink> =
    read?.secrets.orEmpty()
      .filter { it.text("metadata", "namespace") == namespace && ExternalSecretsPages.secretOf(it) == name }
      .map { o -> Attention.named(o).second.let { ModuleLink(txt(R.string.link_es_secret), it, ObjectKey(SECRET, namespace, it, GROUP)) } }

  /** Behind a Secret, the ExternalSecret that fills it without owning it: an owner is told as one already. */
  override fun marked(obj: MarkedObject, group: String, on: (IntegrationKind) -> Boolean, read: ExternalSecretsLists?): List<ModuleLink> {
    val namespace = obj.namespace ?: return emptyList()
    if (group.isNotEmpty() || obj.kind != "Secret" || !on(kind)) return emptyList()
    return if (obj.raw.list("metadata", "ownerReferences").any { it.text("kind") == SECRET }) emptyList() else fill(namespace, obj.name, read)
  }

  /** The ExternalSecrets that are to fill a Secret the cluster lacks: their page says what they wait for. */
  override fun makers(kind: String, namespace: String, name: String, read: ExternalSecretsLists?): List<ModuleLink> = if (kind == "Secret") fill(namespace, name, read) else emptyList()

  override fun holds(target: NavKey, read: ExternalSecretsLists?): Boolean = target is ObjectKey && read?.secrets.orEmpty().any { Attention.named(it) == (target.namespace to target.name) }

  /** One in trouble is told with the last warning about it, and a store with what reads from it. */
  override suspend fun page(of: PageObject, kube: KubeClient, versionOf: VersionOf): KindPage? = coroutineScope {
    if (of.group != GROUP || of.kind !in setOf(SECRET, STORE, CLUSTER_STORE)) return@coroutineScope null
    val obj = of.json()
    val now = Instant.now()
    val asked = if (of.kind == SECRET) null else async { readers(of, kube, versionOf) }
    val unexplained = if (of.kind == SECRET) ExternalSecretsPages.secretTrouble(obj, now) != null else ExternalSecretsPages.storeTrouble(obj, now) != null || ExternalSecretsPages.unanswered(obj)
    val cause = if (unexplained) cause(of, kube) else null
    if (asked == null) ExternalSecretsPages.secret(obj, now, cause) else ExternalSecretsPages.store(obj, now, cause, asked.await())
  }

  private suspend fun cause(of: PageObject, kube: KubeClient): String? =
    try {
      last(kube.eventsAbout(of.namespace, of.kind, of.name).items)
    } catch (e: Exception) {
      if (e is CancellationException) throw e
      null
    }

  /** The ExternalSecrets that read from the store [of], of its namespace or, for a ClusterSecretStore, of every one. */
  private suspend fun readers(of: PageObject, kube: KubeClient, versionOf: VersionOf): ExternalSecretsPages.Readers =
    try {
      val all =
        if (of.namespace == null) IntegrationReads.listed(kube, versionOf, GROUP, SECRET, SECRETS)
        else versionOf(GROUP, SECRET)?.let { IntegrationReads.items(kube.raw(KubeClient.collection("/apis/$GROUP/$it", SECRETS, of.namespace))) }.orEmpty()
      val store = Subject(of.kind, of.namespace.orEmpty(), of.name)
      ExternalSecretsPages.Readers(all.filter { store in ExternalSecretsPages.storesOf(it) })
    } catch (e: Exception) {
      if (e is CancellationException) throw e
      ExternalSecretsPages.Readers(failed = ReadFailure.of(e))
    }

  override fun page(group: String, kind: String, obj: JsonObject, now: Instant): KindPage? =
    when {
      group != GROUP -> null
      kind == SECRET -> ExternalSecretsPages.secret(obj, now)
      kind == STORE || kind == CLUSTER_STORE -> ExternalSecretsPages.store(obj, now)
      else -> null
    }

  override fun groupTitle(trouble: String): Int =
    when (trouble) {
      Reason.STORE -> R.string.now_group_es_stores
      Reason.STALE -> R.string.now_group_es_stale
      else -> R.string.now_group_es_failing
    }
}
