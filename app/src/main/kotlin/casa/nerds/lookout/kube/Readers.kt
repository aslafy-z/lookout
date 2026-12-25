package casa.nerds.lookout.kube

import androidx.annotation.StringRes
import casa.nerds.lookout.R
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Instant
import kotlinx.serialization.json.JsonObject

/**
 * The workloads whose pods read a ConfigMap or a Secret, and whether a change of it has reached
 * them. The kubelet writes a change in the volumes of a pod that runs and nowhere else: a
 * variable, or a file mounted alone by its `subPath`, keeps what it held as its container started.
 */
object Readers {
  /** The key of the list on the page. */
  const val KEY = "readers"

  /** How a container reads the object. [atStart] is whether it does so only as it starts. */
  private enum class By(@StringRes val word: Int, val atStart: Boolean) {
    ENVIRONMENT(R.string.reader_environment, true),
    FILE(R.string.reader_file, true),
    VOLUME(R.string.reader_volume, false),
    PULL(R.string.reader_pull, false),
  }

  /** A pod that reads the object, [behind] when one of its containers started before the last change of what it read then. */
  private class Reader(val pod: KubePod, val by: Set<By>, val behind: Boolean)

  /** The [items] of a pod list as the cluster wrote them, or why they are not known. */
  class Pods(val items: List<JsonObject>?, val refused: ReadFailure?)

  /** What [list] reads: a [KubePod] leaves out what its containers read. */
  suspend fun pods(list: suspend () -> List<JsonObject>): Pods {
    var items: List<JsonObject>? = null
    val read =
      WorkloadPods.readOrFailure {
        items = list()
        emptyList()
      }
    return Pods(items, read.refused)
  }

  /**
   * The workloads of [pods], those of its namespace, that read [obj] (a ConfigMap or a Secret, its [kind]),
   * those behind its last change first. Null for what is not there for a pod to read, or that every pod reads.
   */
  fun list(obj: JsonObject, kind: String, pods: List<JsonObject>): EntryList? {
    val name = obj.text("metadata", "name").orEmpty()
    if (kind == "ConfigMap" && name == TemplateRefs.ROOT_CA) return null
    val ref = Ref(kind, obj.text("metadata", "namespace"), name)
    val changed = changed(obj, kind)
    val entries = pods.mapNotNull { reader(it, ref, changed) }.groupBy { it.pod.workload }.map { (workload, readers) -> entry(workload, readers) }.sortedWith(compareBy({ !it.look }, { it.title }))
    if (entries.isEmpty() && kind == "Secret" && obj.text("type").let { it != null && it != OPAQUE }) return null
    return EntryList(KEY, txt(R.string.list_read_by), entries, txt(R.string.reader_nobody))
  }

  /** [list], which holds no pod, with the workloads that name the object ([found]) in place, or the word that none does. */
  fun unread(list: EntryList, found: NamedBy.Found): EntryList =
    if (found.nobody) list.copy(empty = txt(R.string.reader_nobody_named)) else (if (found.entries.isEmpty()) list else list.copy(title = txt(R.string.list_named_by), entries = found.entries)).copy(unread = found.unread)

  /** Whether [obj] is a Secret that something else than a pod most often reads, an Ingress or the kubelet, and that a workload may name all the same. */
  fun aside(obj: JsonObject, kind: String): Boolean = kind == "Secret" && obj.text("type") in ASIDE

  /** The workloads that name such a Secret, which no pod reads now; null when none does, as that says nothing of who reads it. */
  fun named(found: NamedBy.Found): EntryList? = if (found.nobody) null else EntryList(KEY, txt(R.string.list_named_by), found.entries, unread = found.unread)

  private fun entry(workload: WorkloadRef, readers: List<Reader>): Entry {
    val behind = readers.count { it.behind }
    val how = By.entries.filter { by -> readers.any { by in it.by } }.map { txt(it.word) }.joined(", ")
    val pods = if (behind > 0) plural(R.plurals.reader_behind, readers.size, behind, readers.size) else plural(R.plurals.fleet_pods, readers.size, readers.size)
    return Entry(workload.name, listOf(raw(workload.kind), how, pods).joined(" · "), target = Ref(workload.kind, workload.namespace, workload.name), look = behind > 0)
  }

  private fun reader(item: JsonObject, ref: Ref, changed: Instant?): Reader? {
    val pod = KubeClient.json.decodeFromJsonElement(KubePod.serializer(), item)
    val spec = TemplateRefs.podSpec(item, "Pod")
    if (spec == null || pod.status.phase in ENDED) return null
    val containers = ways(spec, ref)
    val pulls = ref.kind == "Secret" && spec.list("imagePullSecrets").any { it.text("name") == ref.name }
    val by = containers.values.flatten().toSet() + setOfNotNull(By.PULL.takeIf { pulls })
    if (by.isEmpty()) return null
    val started = (pod.status.initContainerStatuses + pod.status.containerStatuses).associate { it.name to instant(it.state.running?.startedAt) }
    val behind = changed != null && containers.any { (name, how) -> how.any { it.atStart } && started[name]?.isBefore(changed) == true }
    return Reader(pod, by, behind)
  }

  /** When the data of [obj], a ConfigMap or a Secret, last changed, as its managed fields tell. */
  internal fun changed(obj: JsonObject, kind: String): Instant? =
    (if (kind == "ConfigMap") listOf("data", "binaryData") else listOf("data")).mapNotNull { instant(ManagedFields.last(obj.at("metadata", "managedFields"), it)) }.maxOrNull()

  /** The containers of [spec], a pod spec, that read [ref] only as they start. */
  internal fun atStart(spec: JsonObject, ref: Ref): Set<String> = ways(spec, ref).filterValues { how -> how.any { it.atStart } }.keys

  /** How each container of [spec] reads [ref], by its name. */
  private fun ways(spec: JsonObject, ref: Ref): Map<String, Set<By>> {
    val volumes = spec.list("volumes").filter { TemplateRefs.volumeReads(it, ref) }.mapNotNull { it.text("name") }.toSet()
    return (spec.list("initContainers") + spec.list("containers")).associate { c ->
      val mounts = c.list("volumeMounts").filter { it.text("name") in volumes }.map { if (it.text("subPath") == null && it.text("subPathExpr") == null) By.VOLUME else By.FILE }
      c.text("name").orEmpty() to (mounts + listOfNotNull(By.ENVIRONMENT.takeIf { TemplateRefs.environmentReads(c, ref) })).toSet()
    }
  }

  internal fun instant(time: String?): Instant? = time?.let { runCatching { Instant.parse(it) }.getOrNull() }

  private val ENDED = setOf("Succeeded", "Failed")

  /** The type of a Secret made for pods to read, which is also that of one that names none. */
  private const val OPAQUE = "Opaque"

  private val ASIDE = setOf("kubernetes.io/tls", "kubernetes.io/dockerconfigjson", "kubernetes.io/dockercfg", "kubernetes.io/basic-auth", "kubernetes.io/ssh-auth")
}
