package casa.nerds.lookout.integrations

import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.R
import casa.nerds.lookout.data.Loaded
import casa.nerds.lookout.kube.ApiCatalog
import casa.nerds.lookout.kube.AttentionItem
import casa.nerds.lookout.kube.Change
import casa.nerds.lookout.kube.IndexedObject
import casa.nerds.lookout.kube.KubeClient
import casa.nerds.lookout.kube.Listed
import casa.nerds.lookout.kube.ModuleEvent
import casa.nerds.lookout.kube.ModuleTile
import casa.nerds.lookout.kube.QuietNow
import casa.nerds.lookout.kube.Reason
import casa.nerds.lookout.kube.VersionOf
import casa.nerds.lookout.kube.id
import casa.nerds.lookout.navigation.HelmReleaseKey
import casa.nerds.lookout.navigation.HelmReleasesKey
import casa.nerds.lookout.navigation.ObjectKey
import casa.nerds.lookout.navigation.Owner
import casa.nerds.lookout.navigation.objectKeyOf
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.transformLatest

/**
 * The Helm releases that failed or stopped half way, and the revisions deployed lately. A release
 * is no API object: it goes by the kind and group [Helm] gives it, which open its page.
 */
object HelmModule : IntegrationModule<HelmList> {
  /** How often a list with a pending release is looked at again between two reads. */
  private const val LOOK_AGAIN = 60_000L

  override val kind = IntegrationKind.HELM

  override val lists = HelmStorage.entries.mapTo(mutableSetOf()) { Listed("", it.plural) }

  override val watched = mapOf(Helm.GROUP to setOf(Helm.KIND))

  override fun named(kind: String): Txt = txt(R.string.now_where_helm)

  /** From the names and labels of the objects that store the releases: no payload is read. One revision is one object, so the list is read seldom. */
  override suspend fun read(kube: KubeClient, versionOf: VersionOf): HelmList = HelmReads.releases(kube)

  /** A pending release turns stuck with time alone, so the list is told again while it holds one. */
  @OptIn(ExperimentalCoroutinesApi::class)
  override fun live(read: Flow<Loaded<HelmList>>, objects: LiveObjects, stale: () -> Unit): Flow<Loaded<HelmList>> =
    read.transformLatest { loaded ->
      emit(loaded)
      val list = loaded.value ?: return@transformLatest
      while (list.releases.any { Helm.isPending(it.latest.status) }) {
        delay(LOOK_AGAIN)
        // Another list of the same releases: what it tells is worked out again.
        emit(loaded.copy(value = list.copy()))
      }
    }

  /** The releases that need a person, the failed first. */
  override fun problems(read: HelmList, now: Instant): List<AttentionItem.OfModule> =
    read.releases
      .mapNotNull { r ->
        val stuck = Helm.stuckSince(r, now)
        if (r.latest.status != Helm.FAILED && stuck == null) null else item(r.namespace, r.name, r.latest.status, r.latest.revision, stuck?.toString())
      }
      .sortedBy { it.severity }

  /**
   * A release whose latest [revision] failed, or has been in a pending [status] [since] longer
   * than [Helm.PENDING_GRACE]: Helm was interrupted.
   */
  internal fun item(namespace: String, name: String, status: String, revision: Int, since: String?) =
    AttentionItem.OfModule(
      kind,
      Helm.KIND,
      Helm.GROUP,
      namespace,
      name,
      message = if (since == null) txt(R.string.now_helm_failed, revision) else raw(""),
      failing = since == null,
      trouble = if (since == null) Reason.FAILING else Reason.PENDING,
      event = since?.let { ModuleEvent(raw(status), it, lasting = true) },
    )

  /** A failed upgrade of a HelmRelease of Flux fails its release too, and Flux says more about it. */
  override fun toldBy(item: AttentionItem.OfModule, others: List<AttentionItem>): Boolean =
    others.any { FluxModule.release(it) && it.id.namespace == item.namespace && it.id.name == item.name }

  override fun changes(read: HelmList, now: Instant): List<Change> = revised(read.releases, now)

  /** The releases whose latest revision is deployed and was written lately. */
  internal fun revised(releases: List<HelmRelease>, now: Instant): List<Change> =
    releases.mapNotNull { r ->
      val at = r.latest.modifiedAt?.takeIf { r.latest.status == Helm.DEPLOYED && QuietNow.recent(it, now) } ?: return@mapNotNull null
      Change(Helm.KIND, Helm.GROUP, r.namespace, r.name, txt(R.string.now_change_helm, r.namespace, r.latest.revision), at)
    }

  /** How many releases are deployed, of how many. */
  override fun tile(read: HelmList?): ModuleTile =
    ModuleTile(read?.releases?.let { all -> raw("${all.count { it.latest.status == Helm.DEPLOYED }}/${all.size}") }, plural(R.plurals.now_tile_helm, read?.releases?.size ?: 0))

  override val screen = HelmReleasesKey

  /**
   * A release its page, whichever way it was reached (Search, Events, a link). Only Lookout's own
   * group for a release tells it from a custom kind called Release: it is no API kind, so no
   * event names one.
   */
  override fun screenOf(key: ObjectKey): NavKey? =
    if (key.kind == Helm.KIND && key.group == Helm.GROUP) key.namespace?.let { HelmReleaseKey(it, key.name) } ?: HelmReleasesKey else null

  /** The page of a release reads the Secret that stores it; the list of releases reads their labels only. */
  override fun readsSecret(key: NavKey): Boolean = key is HelmReleaseKey

  override val stateSecret = Helm.SECRET_TYPE

  override val words = mapOf("helm" to Helm.KIND, "release" to Helm.KIND, "releases" to Helm.KIND)

  override val unserved = setOf(Helm.KIND)

  override fun indexed(read: HelmList): List<IndexedObject> = Helm.indexed(read.releases)

  /**
   * The release the annotations of [obj] name, checked: they outlive it. And the release whose
   * revision [obj] stores, which needs no check: the object is Helm's own record of it.
   */
  override fun marked(obj: MarkedObject, group: String, on: (IntegrationKind) -> Boolean, read: HelmList?): List<ModuleLink> {
    if (!on(kind)) return emptyList()
    return listOfNotNull(
      Helm.managing(obj.annotations)?.let { (namespace, name) -> ModuleLink(txt(R.string.link_helm_release), name, HelmReleaseKey(namespace, name), check = kind) },
      Helm.storedRevision(obj.raw, obj.kind, group)?.let { ModuleLink(txt(R.string.link_helm), Helm.storedName(it), HelmReleaseKey(it.namespace, it.name)) },
    )
  }

  override fun holds(target: NavKey, read: HelmList?): Boolean = target is HelmReleaseKey && Helm.stores(read, target.namespace, target.name)

  /** The release the annotations of [obj] name. Helm puts nothing back between two upgrades. */
  override suspend fun owner(obj: MarkedObject, reads: OwnerReads): Owner? =
    if (reads.on(kind)) Helm.managing(obj.annotations)?.let { (namespace, name) -> Owner(kind, name, txt(R.string.gitops_helm, name), HelmReleaseKey(namespace, name)) } else null

  override val settles = true

  /** Null for a release Helm does not store: the annotations outlive it. */
  override fun settled(owner: Owner, read: HelmList?): Owner? = owner.takeIf { o -> (o.target as? HelmReleaseKey)?.let { Helm.stores(read, it.namespace, it.name) } == true }

  override fun groupTitle(trouble: String): Int = if (trouble == Reason.FAILING) R.string.now_group_helm_failed else R.string.now_group_helm_pending
}

/**
 * The page of an object a Helm manifest names, when the cluster or Lookout knows its kind: from
 * [catalog], else among the built-in kinds. A namespaced object the manifest gives no namespace
 * is in [releaseNamespace], where Helm installed it.
 */
fun helmObjectKey(obj: HelmObject, releaseNamespace: String, catalog: ApiCatalog?): ObjectKey? = objectKeyOf(obj.group, obj.kind, obj.namespace ?: releaseNamespace, obj.name, catalog)
