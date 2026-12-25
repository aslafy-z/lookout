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
import casa.nerds.lookout.kube.ModuleDelete
import casa.nerds.lookout.kube.ModuleWrite
import casa.nerds.lookout.kube.Named
import casa.nerds.lookout.kube.NamedBy
import casa.nerds.lookout.kube.Naming
import casa.nerds.lookout.kube.Reason
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.kube.Subject
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.kube.at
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

/** The lists of External Secrets Now reads: the [secrets], by kind the [stores] they read from, the [causes] the events tell of those in trouble, the [pushes], which write to the stores, and by kind the [spreads], which make either in many namespaces. */
data class ExternalSecretsLists(
  val secrets: List<JsonObject>,
  val stores: List<Pair<String, List<JsonObject>>> = emptyList(),
  val causes: Map<Subject, String> = emptyMap(),
  val pushes: List<JsonObject> = emptyList(),
  val spreads: List<Pair<String, List<JsonObject>>> = emptyList(),
)

/** The stores that do not answer, the ExternalSecrets that made no Secret or no longer refresh it, the PushSecrets that do not reach their stores, and what makes them in every namespace when it failed in one. */
object ExternalSecretsModule : IntegrationModule<ExternalSecretsLists> {
  override val kind = IntegrationKind.EXTERNAL_SECRETS

  private val SECRETS_OF_KUBERNETES = ResourceType("Secret", "", "v1", "secrets", namespaced = true)

  /** What [groupTitle] tells the PushSecrets by: never pushed, and pushed before. */
  private const val NOT_PUSHED = "not-pushed"
  private const val PUSH_STALE = "push-stale"

  /** The same of what makes one in every namespace, when a namespace does without. */
  private const val NOT_EVERYWHERE = "not-everywhere"

  override val known = Known.each(GROUP, listOf("v1", "v1beta1"), SECRET, STORE, CLUSTER_STORE, SecretSpreads.SECRETS) + Known.each(GROUP, listOf("v1alpha1"), PushSecrets.KIND, SecretSpreads.PUSHES)

  override val searched = listOf(ResourceType(SECRET, GROUP, "v1", SECRETS, namespaced = true))

  override val lists =
    setOf(Listed(GROUP, SECRETS), Listed(GROUP, "secretstores"), Listed(GROUP, "clustersecretstores", namespaced = false), Listed(GROUP, PushSecrets.PLURAL)) +
      SecretSpreads.PLURALS.values.map { Listed(GROUP, it, namespaced = false) }

  override val watched = mapOf(GROUP to setOf(SECRET, STORE, CLUSTER_STORE, PushSecrets.KIND) + SecretSpreads.PLURALS.keys)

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
    val pushes = async { kept(kinds, kube, versionOf, GROUP, PushSecrets.KIND, PushSecrets.PLURAL) }
    val spreads = SecretSpreads.PLURALS.map { (kind, plural) -> async { kind to kept(kinds, kube, versionOf, GROUP, kind, plural, namespaced = false) } }
    val now = Instant.now()
    val read = ExternalSecretsLists(secrets.await(), stores.awaitAll(), pushes = pushes.await(), spreads = spreads.awaitAll()).also { kinds.check() }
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
   * it and the PushSecrets that did not reach it, and holds back every one that reads from it or
   * writes to it: none is refreshed until it answers.
   */
  override fun problems(read: ExternalSecretsLists, now: Instant): List<AttentionItem.OfModule> {
    fun subject(o: JsonObject, kind: String = SECRET) = Attention.named(o).let { (namespace, name) -> Subject(kind, namespace, name) }
    val readers = read.secrets.flatMap { o -> ExternalSecretsPages.storesOf(o).map { it to o } }.groupBy({ it.first }, { it.second })
    val writers = read.pushes.flatMap { o -> PushSecrets.storesOf(o).map { it to o } }.groupBy({ it.first }, { it.second })
    val stores =
      read.stores.flatMap { (kind, items) ->
        Attention.troubled(items) { o -> ExternalSecretsPages.storeTrouble(o, now, Attention.named(o).let { (namespace, name) -> read.causes[Subject(kind, namespace, name)] }) }
          .map { (namespace, name, t) ->
            val held = readers[Subject(kind, namespace, name)].orEmpty()
            val pushed = writers[Subject(kind, namespace, name)].orEmpty()
            val waiting = held.filter(ExternalSecretsPages::waitsForStore).map { subject(it) } + pushed.filter { PushSecrets.trouble(it, now) != null && !PushSecrets.sourceGone(it) }.map { subject(it, PushSecrets.KIND) }
            item(kind, namespace, name, t.message, failing = true, Reason.STORE).copy(holds = held.size + pushed.size, standsFor = waiting)
          }
      }
    val told = stores.flatMapTo(HashSet()) { it.standsFor }
    val secrets =
      Attention.troubled(read.secrets.filter { subject(it) !in told }) { ExternalSecretsPages.secretTrouble(it, now, read.causes[subject(it)]) }
        .map { (namespace, name, t) -> item(SECRET, namespace, name, t.message, t.failing, if (t.failing) Reason.FAILING else Reason.STALE) }
    val pushes =
      Attention.troubled(read.pushes.filter { subject(it, PushSecrets.KIND) !in told }) { PushSecrets.trouble(it, now) }
        .map { (namespace, name, t) -> item(PushSecrets.KIND, namespace, name, t.message, t.failing, if (t.failing) NOT_PUSHED else PUSH_STALE) }
    val spreads =
      read.spreads.flatMap { (kind, items) -> Attention.troubled(items) { SecretSpreads.trouble(it, kind, now) }.map { (namespace, name, t) -> item(kind, namespace, name, t.message, t.failing, NOT_EVERYWHERE) } }
    return (stores + secrets + pushes + spreads).sortedBy { it.severity }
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

  /** Behind a Secret, the PushSecrets that copy it into a store. */
  override suspend fun needing(of: PageObject, kube: KubeClient, versionOf: VersionOf): NamedBy.Found {
    val namespace = of.namespace ?: return NamedBy.Found()
    return of.among(kind, GROUP, listOf(PushSecrets.KIND), versionOf) {
      val read = IntegrationReads.within(kube, versionOf, GROUP, PushSecrets.KIND, PushSecrets.PLURAL, namespace) ?: return@among NamedBy.Found(unread = listOf(PushSecrets.KIND))
      if (read.isEmpty()) return@among NamedBy.Found()
      val labels = labels(of.json())
      NamedBy.Found(read.filter { PushSecrets.pushes(it, of.name, labels) }.map(PushSecrets::line))
    }
  }

  private fun labels(obj: JsonObject): Map<String, String> = (obj.at("metadata", "labels") as? JsonObject).orEmpty().mapValues { (_, v) -> v.text().orEmpty() }

  /** A PushSecret may erase from its stores what it pushed from a Secret that is gone. */
  override suspend fun followed(of: Ref, kube: KubeClient, versionOf: VersionOf): ModuleDelete? {
    val namespace = of.namespace?.takeIf { of.kind == "Secret" && of.group.isNullOrEmpty() } ?: return null
    val read = runCatching { IntegrationReads.within(kube, versionOf, GROUP, PushSecrets.KIND, PushSecrets.PLURAL, namespace) }.getOrNull()
    if (read == null) return ModuleDelete(unread = listOf(PushSecrets.KIND))
    // The labels of the Secrets are read only for one that picks by them.
    val secrets = if (read.none(PushSecrets::picks)) emptyMap() else runCatching { kube.listMetadata(SECRETS_OF_KUBERNETES, namespace).associate { it.name to it.labels } }.getOrNull()
    val told = PushSecrets.followed(read, of.name, secrets.orEmpty())
    return if (secrets == null) (told ?: ModuleDelete()).copy(unread = listOf("Secret")) else told
  }

  override fun deletes(kind: String, group: String?): ModuleDelete? = ModuleDelete(typed = true).takeIf { kind in setOf(PushSecrets.KIND, SecretSpreads.PUSHES) && (group == null || group == GROUP) }

  override suspend fun deleted(kube: KubeClient, kind: String, group: String?, uid: String, path: String): ModuleDelete? =
    kube.raw(path).takeIf { it.text("apiVersion")?.substringBefore('/') == GROUP }?.let { if (kind == SecretSpreads.PUSHES) SecretSpreads.deleted(it) else PushSecrets.deleted(it) }

  override val reaching: List<Reaching> =
    listOf(
      Reaching.each(GROUP, PushSecrets.KIND, PushSecrets.PLURAL) { obj, _ -> PushSecrets.erases(obj) },
      Reaching.each(GROUP, SecretSpreads.PUSHES, plural = null) { obj, _ -> SecretSpreads.erases(obj) },
    )

  /** One in trouble is told with the last warning about it, and a store with what reads from it and what writes to it. */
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

  /** The ExternalSecrets that read from the store [of] and the PushSecrets that write to it, of its namespace or, for a ClusterSecretStore, of every one. */
  private suspend fun readers(of: PageObject, kube: KubeClient, versionOf: VersionOf): ExternalSecretsPages.Readers = coroutineScope {
    val store = Subject(of.kind, of.namespace.orEmpty(), of.name)
    val pushes =
      async {
        try {
          all(of, kube, versionOf, PushSecrets.KIND, PushSecrets.PLURAL).filter { store in PushSecrets.storesOf(it) }
        } catch (e: Exception) {
          if (e is CancellationException) throw e
          null
        }
      }
    try {
      ExternalSecretsPages.Readers(all(of, kube, versionOf, SECRET, SECRETS).filter { store in ExternalSecretsPages.storesOf(it) }, pushes = pushes.await())
    } catch (e: Exception) {
      if (e is CancellationException) throw e
      ExternalSecretsPages.Readers(failed = ReadFailure.of(e), pushes = pushes.await())
    }
  }

  /** The objects of [kind] that may name the store [of]. */
  private suspend fun all(of: PageObject, kube: KubeClient, versionOf: VersionOf, kind: String, plural: String): List<JsonObject> =
    if (of.namespace == null) IntegrationReads.listed(kube, versionOf, GROUP, kind, plural)
    else versionOf(GROUP, kind)?.let { IntegrationReads.items(kube.raw(KubeClient.collection("/apis/$GROUP/$it", plural, of.namespace))) }.orEmpty()

  override fun page(group: String, kind: String, obj: JsonObject, now: Instant): KindPage? =
    when {
      group != GROUP -> null
      kind == SECRET -> ExternalSecretsPages.secret(obj, now)
      kind == STORE || kind == CLUSTER_STORE -> ExternalSecretsPages.store(obj, now)
      kind == PushSecrets.KIND -> PushSecrets.page(obj, now)
      kind in SecretSpreads.PLURALS -> SecretSpreads.page(obj, kind, now)
      else -> null
    }

  override fun groupTitle(trouble: String): Int =
    when (trouble) {
      Reason.STORE -> R.string.now_group_es_stores
      Reason.STALE -> R.string.now_group_es_stale
      NOT_PUSHED -> R.string.now_group_ps_failing
      PUSH_STALE -> R.string.now_group_ps_stale
      NOT_EVERYWHERE -> R.string.now_group_ess
      else -> R.string.now_group_es_failing
    }
}
