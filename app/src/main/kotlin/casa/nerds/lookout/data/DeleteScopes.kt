package casa.nerds.lookout.data

import casa.nerds.lookout.kube.DeleteScope
import casa.nerds.lookout.kube.Deletes
import casa.nerds.lookout.kube.IndexedObject
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.KnownVersions
import casa.nerds.lookout.kube.PodSummary
import casa.nerds.lookout.kube.ResourceTypes
import casa.nerds.lookout.kube.Search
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
 * minutes old), what a Namespace holds, the objects of a CustomResourceDefinition's kind, and
 * for a claim the pods that mount it and its volume's reclaim policy, for an Argo CD Application
 * what it deployed and whether Argo CD deletes it too, for an ApplicationSet the same of each app it made. A part that cannot be read is left out.
 */
suspend fun ClusterData.deleteScope(kind: String, group: String?, namespace: String?, name: String, uid: String, path: String): DeleteScope = coroutineScope {
  val builtIn = group.isNullOrEmpty()
  val claim =
    async {
      if (!(kind == "PersistentVolumeClaim" && builtIn && namespace != null)) return@async null
      runCatching {
          call(Priority.USER) { kube ->
            val volume = ((kube.raw(path)["spec"] as? JsonObject)?.get("volumeName") as? JsonPrimitive)?.contentOrNull?.ifEmpty { null }
            val policy = volume?.let { runCatching { ((kube.raw("/api/v1/persistentvolumes/$it")["spec"] as? JsonObject)?.get("persistentVolumeReclaimPolicy") as? JsonPrimitive)?.contentOrNull }.getOrNull() }
            ClaimScope(volume, policy, claimUsers(name) { kube.listPods(namespace).items })
          }
        }
        .getOrNull()
    }
  val custom =
    async {
      if (!(kind == "CustomResourceDefinition" && group in setOf(null, Deletes.CRD_GROUP))) return@async null
      runCatching {
          call(Priority.USER) { kube ->
            val crd = kube.raw(path)
            Deletes.customKind(crd) to Deletes.customPath(crd)?.let { Deletes.customCount(kube.raw(it)) }
          }
        }
        .getOrNull()
    }
  // An Argo CD Application read as it is now: its resources finalizer decides whether what it deployed goes with it.
  val argo =
    async {
      if (!Deletes.argoApplication(kind, group)) return@async null
      runCatching {
          call(Priority.USER) { kube ->
            kube.raw(path).takeIf { (it["apiVersion"] as? JsonPrimitive)?.contentOrNull?.startsWith(KnownVersions.ARGO + "/") == true }?.let(Deletes::argoScope)
          }
        }
        .getOrNull()
    }
  // The Applications of an ApplicationSet, none of which the index has: what each deployed goes with it as its own finalizer says.
  val argoSet =
    async {
      val apps = Deletes.argoSetApps(path).takeIf { Deletes.argoSet(kind, group) } ?: return@async null
      runCatching { call(Priority.USER) { kube -> Deletes.argoSetScope(kube.raw(apps), uid) } }.getOrNull()
    }
  refresh(pods, metadata)
  val index = withContext(Dispatchers.Default) { deleteIndex(pods.state.value, metadata.state.value) }
  val namespace = kind == "Namespace" && builtIn
  val unlisted = countable(namespace, deleteUnlisted(pods.state.value, metadata.state.value))
  val read = claim.await()
  val (customKind, count) = custom.await() ?: (null to null)
  DeleteScope(
    owned = index?.let { Deletes.owned(it, uid) }.orEmpty(),
    held = if (kind == "Namespace" && builtIn) index?.let { Deletes.held(it, name) } else null,
    custom = count?.first,
    customKind = customKind,
    customExact = count?.second ?: true,
    mountedBy = read?.users?.pods,
    mountedByRefused = read?.users?.refused,
    volume = read?.volume,
    reclaimPolicy = read?.policy,
    argoResources = argo.await()?.second ?: argoSet.await()?.argoResources,
    argoCascade = argo.await()?.first ?: argoSet.await()?.argoCascade ?: false,
    argoApps = argoSet.await()?.argoApps,
    argoKept = argoSet.await()?.argoKept.orEmpty(),
    unlisted = unlisted.takeIf { index != null }.orEmpty(),
    unread = countable(namespace, metadata.state.value.value?.unread.orEmpty().sorted()).takeIf { index != null }.orEmpty(),
    uncounted = if (index == null) deleteUncounted(pods.state.value, metadata.state.value) else null,
  )
}

/** What the sheet of a claim's delete says of it: its volume, the volume's reclaim policy, and the pods that mount it. */
private data class ClaimScope(val volume: String?, val policy: String?, val users: ClaimUsers)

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

/** Of [kinds] the index lacks, those this delete could take with it: any namespaced kind for a [namespace], else a kind objects own. */
internal fun countable(namespace: Boolean, kinds: List<String>): List<String> =
  kinds.filter { if (namespace) ResourceTypes.forKind(it)?.namespaced != false else it in OWNED_KINDS }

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
