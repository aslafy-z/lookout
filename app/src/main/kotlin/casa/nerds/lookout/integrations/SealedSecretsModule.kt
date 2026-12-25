package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.integrations.IntegrationReads.kept
import casa.nerds.lookout.integrations.SealedSecrets.GROUP
import casa.nerds.lookout.integrations.SealedSecrets.KIND
import casa.nerds.lookout.integrations.SealedSecrets.PLURAL
import casa.nerds.lookout.kube.Attention
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.IndexedObject
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.Known
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.ModuleDelete
import casa.nerds.lookout.kube.Reason
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.ResourceType
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.txt
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject

/** The SealedSecrets, and the Secrets there are, by namespace and name, where some are in trouble; null when none is, or when they could not be listed. */
data class SealedLists(val items: List<JsonObject>, val secrets: Set<Pair<String, String>>? = null)

/** The SealedSecrets whose controller could not make their Secret. */
object SealedSecretsModule : IntegrationModule<SealedLists> {
  override val kind = IntegrationKind.SEALED_SECRETS

  private val SECRETS_OF_KUBERNETES = ResourceType("Secret", "", "v1", "secrets", namespaced = true)

  override val known = Known.each(GROUP, listOf("v1alpha1"), KIND)

  override val searched = listOf(ResourceType(KIND, GROUP, "v1alpha1", PLURAL, namespaced = true))

  override val lists = setOf(Listed(GROUP, PLURAL))

  override val watched = mapOf(GROUP to setOf(KIND))

  override val reasonClass = "sealed"

  override suspend fun read(kube: KubeClient, versionOf: VersionOf): SealedLists {
    val kinds = IntegrationReads.Kinds()
    val items = kept(kinds, kube, versionOf, GROUP, KIND, PLURAL)
    kinds.check()
    val places = items.filter { SealedSecrets.trouble(it) != null }.map { Attention.named(it).first }.distinct()
    return SealedLists(items, if (places.isEmpty()) null else secrets(kube, places.singleOrNull())?.mapTo(HashSet()) { it.namespace.orEmpty() to it.name })
  }

  /** The Secrets of [namespace], or of every one, without what they hold; null when they could not be listed. */
  private suspend fun secrets(kube: KubeClient, namespace: String?): List<IndexedObject>? =
    try {
      kube.listMetadata(SECRETS_OF_KUBERNETES, namespace)
    } catch (e: Exception) {
      if (e is CancellationException) throw e
      null
    }

  override fun problems(read: SealedLists, now: Instant): List<AttentionItem.OfModule> =
    read.items
      .filter { it.text("metadata", "deletionTimestamp") == null }
      .mapNotNull { obj ->
        val (namespace, name) = Attention.named(obj)
        val there = read.secrets?.contains(namespace to name)
        val trouble = SealedSecrets.trouble(obj, there) ?: return@mapNotNull null
        val said = listOfNotNull(trouble.message, SealedSecrets.kept(obj, there)).joined("\n")
        AttentionItem.OfModule(kind, KIND, GROUP, namespace, name, said, trouble.failing, if (trouble.failing) Reason.FAILING else Reason.STALE)
      }
      .sortedWith(compareBy({ !it.failing }, { it.namespace }, { it.name }))

  /** One in trouble is told with whether its Secret is there from before. */
  override suspend fun page(of: PageObject, kube: KubeClient, versionOf: VersionOf): KindPage? {
    val namespace = of.namespace
    if (of.group != GROUP || of.kind != KIND || namespace == null) return null
    val obj = of.json()
    val there = if (SealedSecrets.trouble(obj) == null) null else secrets(kube, namespace)?.any { it.name == of.name }
    return SealedSecrets.page(obj, there = there)
  }

  override fun page(group: String, kind: String, obj: JsonObject, now: Instant): KindPage? = if (group == GROUP && kind == KIND) SealedSecrets.page(obj, now) else null

  private fun fill(namespace: String, name: String, read: SealedLists?): List<ModuleLink> =
    if (read?.items.orEmpty().none { Attention.named(it) == (namespace to name) }) emptyList() else listOf(ModuleLink(txt(R.string.link_es_secret), name, ObjectKey(KIND, namespace, name, GROUP)))

  /** Behind a Secret, the SealedSecret that fills it without owning it: an owner is told as one already. */
  override fun marked(obj: MarkedObject, group: String, on: (IntegrationKind) -> Boolean, read: SealedLists?): List<ModuleLink> {
    val namespace = obj.namespace ?: return emptyList()
    if (group.isNotEmpty() || obj.kind != "Secret" || !on(kind)) return emptyList()
    return if (obj.raw.list("metadata", "ownerReferences").any { it.text("kind") == KIND }) emptyList() else fill(namespace, obj.name, read)
  }

  /** The SealedSecret that is to make a Secret the cluster lacks: its page says why it did not. */
  override fun makers(kind: String, namespace: String, name: String, read: SealedLists?): List<ModuleLink> = if (kind == "Secret") fill(namespace, name, read) else emptyList()

  override fun deletes(kind: String, group: String?): ModuleDelete? = ModuleDelete().takeIf { kind == KIND && (group == null || group == GROUP) }

  override suspend fun deleted(kube: KubeClient, kind: String, group: String?, uid: String, path: String): ModuleDelete? =
    kube.raw(path).takeIf { it.text("apiVersion")?.substringBefore('/') == GROUP }?.let(SealedSecrets::deleted)

  /** A key of the controller opens every SealedSecret sealed with it, in any namespace. */
  override suspend fun followed(of: Ref, kube: KubeClient, versionOf: VersionOf): ModuleDelete? {
    val namespace = of.namespace?.takeIf { of.kind == "Secret" && of.group.isNullOrEmpty() } ?: return null
    if (versionOf(GROUP, KIND) == null) return null
    val secret = (secrets(kube, namespace) ?: return ModuleDelete(unread = listOf("Secret"))).firstOrNull { it.name == of.name }
    return if (secret?.labels?.get(SealedSecrets.KEY_LABEL) == SealedSecrets.KEY_ACTIVE) ModuleDelete(warning = txt(R.string.delete_ss_key), typed = true) else null
  }

  override fun groupTitle(trouble: String): Int = if (trouble == Reason.FAILING) R.string.now_group_ss_failing else R.string.now_group_ss_stale
}
