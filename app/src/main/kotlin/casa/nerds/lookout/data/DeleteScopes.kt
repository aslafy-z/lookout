package casa.nerds.lookout.data

import casa.nerds.lookout.integrations.IntegrationModules
import casa.nerds.lookout.integrations.Reaches
import casa.nerds.lookout.kube.ClaimReads
import casa.nerds.lookout.kube.DeleteScope
import casa.nerds.lookout.kube.Deletes
import casa.nerds.lookout.kube.IndexedObject
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.ModuleDelete
import casa.nerds.lookout.kube.NamedBy
import casa.nerds.lookout.kube.PodSummary
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.ResourceTypes
import casa.nerds.lookout.kube.Search
import casa.nerds.lookout.kube.SetClaims
import casa.nerds.lookout.kube.VolumeSnapshots
import casa.nerds.lookout.kube.VolumesGone
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * What a delete of the object [name] of [kind] ([uid], at [path]) takes with it, for its sheet:
 * what it owns, from the index Search follows `of:` through (read again first, it may be
 * minutes old), what a Namespace holds, the objects of a CustomResourceDefinition's kind, the
 * volumes of the claims that go and the claims a StatefulSet leaves, for a claim the pods that
 * mount it and its volume's reclaim policy, for a ConfigMap or a Secret the workloads that name
 * it with the [users] its page tells, and what an integration says goes with an object of
 * its own ([told] by the page when the integration knows it by its shape alone), after a Secret
 * or with the objects of a Namespace or of a CustomResourceDefinition's kind. A part that
 * cannot be read is left out, but for the kinds that may name the object and for a claim,
 * whose data may go with it: these are told.
 */
suspend fun ClusterData.deleteScope(kind: String, group: String?, namespace: String?, name: String, uid: String, path: String, told: ModuleDelete? = null, users: NamedBy.Found = NamedBy.Found()): DeleteScope = coroutineScope {
  val builtIn = group.isNullOrEmpty()
  val naming =
    async {
      if (!(builtIn && kind in READ_BY_PODS && namespace != null)) return@async NamedBy.Found()
      runCatching { call(Priority.USER) { kube -> NamedBy.read(kube, Ref(kind, namespace, name)) } }.getOrDefault(NamedBy.NOT_READ)
    }
  val claim =
    async {
      if (!(kind == "PersistentVolumeClaim" && builtIn && namespace != null)) return@async null
      runCatching {
          call(Priority.USER) { kube ->
            val made = kube.raw(path)
            val volume = ((made["spec"] as? JsonObject)?.get("volumeName") as? JsonPrimitive)?.contentOrNull?.ifEmpty { null }
            val users = claimUsers(name) { kube.listPods(namespace).items }
            val unused = users.pods?.isEmpty() == true
            val named = if (unused) NamedBy.read(kube, Ref("PersistentVolumeClaim", namespace, name)) else NamedBy.Found()
            val owners = if (unused) made.list("metadata", "ownerReferences").map { "${it.text("kind")?.lowercase()}/${it.text("name")}" } else emptyList()
            ClaimScope(volume, ClaimReads.policy(kube, volume), users, named, owners)
          }
        }
    }
  val custom =
    async {
      if (!(kind == "CustomResourceDefinition" && group in setOf(null, Deletes.CRD_GROUP))) return@async null
      runCatching {
          call(Priority.USER) { kube ->
            val crd = kube.raw(path)
            val made = Deletes.customKind(crd)
            val objects = Deletes.customPath(crd)?.let { kube.raw(it) }
            val items = objects?.list("items").orEmpty().filterIsInstance<JsonObject>()
            val count = objects?.let(Deletes::customCount)
            val first = count != null && (count.first > items.size || !count.second)
            KindScope(made, count, items.mapNotNull { it.text("metadata", "uid") }.toSet(), Reaches.ofKind(kube, crd.text("spec", "group").orEmpty(), made.orEmpty(), items, first))
          }
        }
        .getOrNull()
    }
  // Read as it is now. A read that fails leaves what the integration says of an object not read: its name stays to be typed.
  val module =
    async {
      if (kind == "Namespace" && builtIn) return@async runCatching { call(Priority.USER) { kube -> Reaches.ofNamespace(kube, { of, served -> versionOf(of, served) }, kindsServed(), name) } }.getOrDefault(Reaches.notRead)
      if (kind == "Secret" && builtIn) return@async runCatching { call(Priority.USER) { kube -> IntegrationModules.followed(Ref(kind, namespace, name), kube) { of, served -> versionOf(of, served) } } }.getOrNull()
      if (VolumeSnapshots.deletes(kind, group)) return@async runCatching { call(Priority.USER) { kube -> VolumeSnapshots.deleted(kube, kind, path) } }.getOrNull()
      val known = IntegrationModules.deletes(kind, group)
      val unread = known ?: told ?: return@async null
      runCatching { call(Priority.USER) { kube -> if (known != null) IntegrationModules.deleted(kube, kind, group, uid, path) else IntegrationModules.deletes(kube.raw(path)) } }.getOrDefault(unread)
    }
  val set =
    async {
      if (kind != "StatefulSet" || group !in setOf(null, "apps")) return@async null
      runCatching { call(Priority.USER) { kube -> kube.raw(path) } }.getOrNull()
    }
  refresh(pods, metadata)
  val index = withContext(Dispatchers.Default) { deleteIndex(pods.state.value, metadata.state.value) }
  val whole = kind == "Namespace" && builtIn
  val defined = custom.await()
  val roots = defined?.uids ?: setOf(uid)
  val any = whole || defined != null
  val unlisted = countable(any, deleteUnlisted(pods.state.value, metadata.state.value))
  val claimRead = claim.await()
  val read = claimRead?.getOrNull()
  val going = index?.let { withContext(Dispatchers.Default) { Deletes.claims(it, roots, held = name.takeIf { whole }) } }.orEmpty()
  // Volumes these credentials may not list are told as such: their data may be lost.
  val volumes = if (going.isEmpty()) null else runCatching { call(Priority.USER) { kube -> kube.raw("/api/v1/persistentvolumes?resourceVersion=0") } }.fold({ Deletes.volumes(it, going) }, { VolumesGone(unread = true) })
  val left = set.await()?.let { made -> SetClaims.namesOf(made, index.orEmpty().filter { it.kind == "PersistentVolumeClaim" && it.namespace == made.text("metadata", "namespace") && (it.namespace.orEmpty() to it.name) !in going }.map { it.name }) }
  val named = read?.named ?: (users + naming.await())
  DeleteScope(
    owned = index?.let { Deletes.owned(it, roots) }.orEmpty(),
    held = if (whole) index?.let { Deletes.held(it, name) } else null,
    custom = defined?.count?.first,
    customKind = defined?.kind,
    customExact = defined?.count?.second ?: true,
    mountedBy = read?.users?.pods,
    mountedByRefused = read?.users?.refused,
    claimUnread = claimRead?.exceptionOrNull()?.let { failure(it) },
    namespace = namespace,
    namedBy = named.entries.mapNotNull { it.target }.distinct(),
    namedUnread = named.unread.distinct(),
    owners = read?.owners.orEmpty(),
    volume = read?.volume,
    reclaimPolicy = read?.policy,
    module = module.await() ?: defined?.reach,
    volumes = volumes,
    left = left?.size ?: 0,
    unlisted = unlisted.takeIf { index != null }.orEmpty(),
    unread = countable(any, metadata.state.value.value?.unread.orEmpty().sorted()).takeIf { index != null }.orEmpty(),
    uncounted = if (index == null) deleteUncounted(pods.state.value, metadata.state.value) else null,
  )
}

/** The kinds pods read as they start, by name. */
private val READ_BY_PODS = setOf("ConfigMap", "Secret")

/** What the sheet of a CustomResourceDefinition's delete says of its [kind]: how many objects it has and whether that is all of them, their [uids], and what these take with them. */
private data class KindScope(val kind: String?, val count: Pair<Int, Boolean>?, val uids: Set<String>, val reach: ModuleDelete?)

/** What the sheet of a claim's delete says of it: its volume, the volume's reclaim policy, the pods that mount it, and without any the workloads that name it and its owners. */
private data class ClaimScope(val volume: String?, val policy: String?, val users: ClaimUsers, val named: NamedBy.Found, val owners: List<String>)

/** The names of the pods that mount a claim and are not being deleted, or why they are not known: [refused] when the credentials may not list them. */
internal data class ClaimUsers(val pods: List<String>?, val refused: ReadFailure?)

/**
 * The pods of [list] that mount the claim [claim] and are not being deleted, or the refusal of the list: the sheet
 * still tells the claim's volume and says the pods are not known. Any other failure fails it.
 */
internal suspend fun claimUsers(claim: String, list: suspend () -> List<KubePod>): ClaimUsers =
  try {
    ClaimUsers(list().filter { p -> p.metadata.deletionTimestamp == null && p.spec.volumes.any { it.persistentVolumeClaim?.claimName == claim } }.map { it.metadata.name }, null)
  } catch (e: CancellationException) {
    throw e
  } catch (e: Exception) {
    val failure = ReadFailure.of(e)
    if (failure.kind == FailureKind.FORBIDDEN) ClaimUsers(null, failure) else throw e
  }

/** The kinds objects own (a workload's pods, ReplicaSets, Jobs): what a delete other than a Namespace's can take with it. */
private val OWNED_KINDS = setOf("Pod", "ReplicaSet", "Job")

/** Of [kinds] the index lacks, those this delete could take with it: [any] namespaced kind for a Namespace or a custom kind, else a kind objects own. */
internal fun countable(any: Boolean, kinds: List<String>): List<String> =
  kinds.filter { if (any) ResourceTypes.forKind(it)?.namespaced != false else it in OWNED_KINDS }

/** The kinds a delete's sheet could not count because the credentials may not list them. */
internal fun deleteUnlisted(pods: Loaded<List<PodSummary>>, metadata: Loaded<MetadataIndex>): List<String> =
  (listOfNotNull("Pod".takeIf { pods.refused }) + metadata.value?.refused.orEmpty()).distinct().sorted()

/** Why [deleteIndex] knows nothing: the failure of the list that was never read. */
internal fun deleteUncounted(pods: Loaded<List<PodSummary>>, metadata: Loaded<MetadataIndex>): ReadFailure =
  listOf<Loaded<*>>(pods, metadata).firstNotNullOfOrNull { l -> l.error?.takeIf { l.value == null && !l.refused } } ?: ReadFailure.of(IllegalStateException())

/**
 * The index a delete's sheet finds what goes with an object in; null while a list is unknown. A
 * list the credentials may not read counts as none, as in Search: the other tells what it can.
 */
internal fun deleteIndex(pods: Loaded<List<PodSummary>>, metadata: Loaded<MetadataIndex>): List<IndexedObject>? {
  val podList = pods.value ?: emptyList<PodSummary>().takeIf { pods.refused }
  val others = metadata.value?.objects ?: emptyList<IndexedObject>().takeIf { metadata.refused }
  return if (podList != null && others != null) Search.index(podList, others, emptyMap()) else null
}
