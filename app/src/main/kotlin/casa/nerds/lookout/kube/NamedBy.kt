package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The workloads whose template names a claim, a ConfigMap or a Secret. Asked for one that no pod
 * uses now: a workload scaled to 0, or a CronJob between two runs, still needs it.
 */
object NamedBy {
  /** What names an object, an entry each, a workload with why it may have no pod now; [unread] are the kinds that may name it too and could not be read. */
  data class Found(val entries: List<Entry> = emptyList(), val unread: List<String> = emptyList()) {
    /** Whether every kind was read and none names the object. */
    val nobody: Boolean
      get() = entries.isEmpty() && unread.isEmpty()

    operator fun plus(other: Found) = Found(entries + other.entries, unread + other.unread)
  }

  /** What is known when no workload could be asked for. */
  val NOT_READ: Found by lazy { Found(unread = LISTS.map { it.first }) }

  /** What names [ref], an object of a namespace, among the workloads of that namespace. */
  suspend fun read(client: KubeClient, ref: Ref): Found {
    val lists = workloads(client, ref.namespace)
    return of(lists.filterNotNull().flatten(), ref).copy(unread = LISTS.indices.filter { lists[it] == null }.map { LISTS[it].first })
  }

  /** The workloads of [namespace] with the kind of each, one list per kind; null for a kind that could not be read. */
  suspend fun workloads(client: KubeClient, namespace: String?): List<List<Pair<String, JsonObject>>?> = coroutineScope {
    LISTS.map { (kind, prefix, plural) ->
        async { runCatching { client.raw(KubeClient.collection(prefix, plural, namespace) + "?resourceVersion=0").list("items").mapNotNull { it as? JsonObject }.map { kind to it } }.getOrNull() }
      }
      .awaitAll()
  }

  /** Those of [workloads], each with its kind, that name [ref]. */
  fun of(workloads: List<Pair<String, JsonObject>>, ref: Ref): Found = Found(workloads.filter { (kind, obj) -> names(kind, obj, ref) }.map { (kind, obj) -> entry(kind, obj) }.sortedBy { it.title })

  private fun names(kind: String, obj: JsonObject, ref: Ref): Boolean =
    ref in TemplateRefs.of(TemplateRefs.podSpec(obj, kind), ref.namespace.orEmpty()) || (kind == "StatefulSet" && ref.kind == "PersistentVolumeClaim" && ofSet(obj, ref.name))

  /** Whether [claim] is one the StatefulSet [set] made for a replica: the name of its template, of the set and a number. */
  private fun ofSet(set: JsonObject, claim: String): Boolean =
    set.list("spec", "volumeClaimTemplates").any { template ->
      val made = "${template.text("metadata", "name")}-${set.text("metadata", "name")}-"
      claim.startsWith(made) && claim.removePrefix(made).let { n -> n.isNotEmpty() && n.all(Char::isDigit) }
    }

  private fun entry(kind: String, obj: JsonObject): Entry {
    val replicas = obj.text("spec", "replicas")?.toIntOrNull() ?: 1
    // Its pods, which are of an older template or, for a claim a StatefulSet made, other replicas.
    val run = obj.text("status", if (kind == "DaemonSet") "currentNumberScheduled" else "replicas")?.toIntOrNull() ?: 0
    val why =
      when {
        kind == "CronJob" -> txt(if (obj.at("spec", "suspend") == JsonPrimitive(true)) R.string.stat_suspended else R.string.named_between_runs)
        run > 0 -> plural(R.plurals.named_not_used, run, run)
        kind != "DaemonSet" && replicas == 0 -> plural(R.plurals.intg_replicas, 0, 0)
        else -> txt(R.string.named_no_pod)
      }
    val name = obj.text("metadata", "name").orEmpty()
    return Entry(name, listOf(raw(kind), why).joined(" · "), target = Ref(kind, obj.text("metadata", "namespace"), name))
  }

  /** The kinds Kubernetes makes pods from again and again, and where each is listed. A Job makes its pods once. */
  private val LISTS =
    listOf(
      Triple("Deployment", "/apis/apps/v1", "deployments"),
      Triple("StatefulSet", "/apis/apps/v1", "statefulsets"),
      Triple("DaemonSet", "/apis/apps/v1", "daemonsets"),
      Triple("CronJob", "/apis/batch/v1", "cronjobs"),
    )
}
