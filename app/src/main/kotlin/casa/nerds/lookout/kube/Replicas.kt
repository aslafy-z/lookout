package casa.nerds.lookout.kube

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * A Deployment, StatefulSet, DaemonSet or ReplicaSet of its own by how many pods it wants
 * ([desired]) and how many it has available, as the API's Table view prints them, with how many
 * are of its last template ([updated], a Deployment's only). [conditions] are those of its status, read
 * whole only for a Deployment that [wants] pods: its ReplicaSet's failure to create them shows there.
 */
data class ReplicaCount(val workload: WorkloadRef, val desired: Int, val available: Int, val conditions: List<WorkloadCondition> = emptyList(), val updated: Int? = null) {
  val short: Boolean
    get() = available < desired

  /** Short of pods, or with fewer of its last template than it wants: a rollout under way, or one that cannot make them while the old pods serve. */
  val wants: Boolean
    get() = short || (updated != null && updated < desired)
}

@Serializable
data class WorkloadCondition(val type: String = "", val status: String = "", val reason: String? = null, val message: String? = null, val lastTransitionTime: String? = null)

/** The conditions of a workload read whole, without the rest of it. */
@Serializable data class WorkloadConditions(val status: Status = Status()) {
  @Serializable data class Status(val conditions: List<WorkloadCondition> = emptyList())
}

/** The last warning event about a workload: what it says, and when its series began and last fired. */
data class WorkloadWarning(val message: String, val firstSeen: java.time.Instant?, val lastSeen: java.time.Instant?)

object Replicas {

  /** The kinds counted, by the plural their API path takes. */
  val PLURALS = mapOf("Deployment" to "deployments", "StatefulSet" to "statefulsets", "DaemonSet" to "daemonsets", "ReplicaSet" to "replicasets")

  /**
   * The rows of a Table answer for [kind]. A Deployment prints its wanted count in Ready
   * ("2/3") and what is available in Available, a StatefulSet only Ready, a DaemonSet Desired
   * and Available, a ReplicaSet Desired and Ready. A ReplicaSet a controller owns (a
   * Deployment's) is left out: its owner is counted, and says why it is short.
   */
  fun parse(kind: String, text: String): List<ReplicaCount> {
    val table = KubeClient.json.decodeFromString(Table.serializer(), text)
    val columns = table.columnDefinitions.map { it.name.orEmpty() }
    fun JsonElement?.number(): Int? = (this as? JsonPrimitive)?.let { it.intOrNull ?: it.contentOrNull?.toIntOrNull() }
    return table.rows.mapNotNull { row ->
      fun cell(name: String) = columns.indexOf(name).takeIf { it >= 0 }?.let { row.cells.getOrNull(it) }
      val name = row.source?.metadata?.name ?: (cell("Name") as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
      if (kind == "ReplicaSet" && row.source?.metadata?.ownerReferences.orEmpty().any { it.controller == true }) return@mapNotNull null
      val ready = (cell("Ready") as? JsonPrimitive)?.contentOrNull?.split('/')
      val desired = (if (kind == "DaemonSet" || kind == "ReplicaSet") cell("Desired").number() else ready?.getOrNull(1)?.toIntOrNull()) ?: return@mapNotNull null
      val available =
        when (kind) {
          "StatefulSet" -> ready?.getOrNull(0)?.toIntOrNull()
          "ReplicaSet" -> cell("Ready").number()
          else -> cell("Available").number()
        } ?: 0
      ReplicaCount(WorkloadRef(kind, row.source?.metadata?.namespace.orEmpty(), name), desired, available, updated = if (kind == "Deployment") cell("Up-to-date").number() else null)
    }
  }

  /** What [obj], a workload of [kind] read whole, wants and has, counted as the rows of its list are. */
  fun of(kind: String, obj: JsonObject): ReplicaCount {
    fun number(vararg path: String): Int? = (path.fold<String, JsonElement?>(obj) { at, key -> (at as? JsonObject)?.get(key) } as? JsonPrimitive)?.intOrNull
    val meta = obj["metadata"]?.let { KubeClient.json.decodeFromJsonElement(ObjectMeta.serializer(), it) } ?: ObjectMeta()
    val available =
      when (kind) {
        "Deployment" -> number("status", "availableReplicas")
        "DaemonSet" -> number("status", "numberAvailable")
        else -> number("status", "readyReplicas")
      }
    return ReplicaCount(
      WorkloadRef(kind, meta.namespace.orEmpty(), meta.name),
      if (kind == "DaemonSet") number("status", "desiredNumberScheduled") ?: 0 else number("spec", "replicas") ?: 1,
      available ?: 0,
      KubeClient.json.decodeFromJsonElement(WorkloadConditions.serializer(), obj).status.conditions,
      updated = if (kind == "Deployment") number("status", "updatedReplicas") ?: 0 else null,
    )
  }

  /**
   * What the cluster says keeps a workload short, in one sentence: the message of a condition or
   * an event without what only repeats its object ("Error creating:", `pods "web-6f9" is
   * forbidden:`), on one line. A claim that a StatefulSet may not make leads with its name, and a
   * refusal by Pod Security keeps its reasons ([PodSecurity.short]).
   */
  fun cause(message: String): String {
    var text = COMBINED.replace(message.trim().lineSequence().first().trim(), "")
    val claim = CLAIM.find(text)
    if (claim != null) {
      val (own, ofPod) = claim.destructured
      text = text.removeRange(claim.range)
      if (claim.value.contains('[')) text = text.removeSuffix("]")
      return "${own.ifEmpty { ofPod }}: ${CLAIM_FORBIDDEN.replace(text, "")}"
    }
    for (prefix in PREFIXES) text = prefix.replace(text, "")
    return PodSecurity.short(text.trim()).ifEmpty { message.trim() }
  }

  private val COMBINED = Regex("^\\(combined from similar events\\):\\s*")

  /** How the StatefulSet controller tells of a claim it could not make: in a warning about the claim, and in one about the pod it is for, in brackets when several failed. */
  private val CLAIM =
    Regex("^(?:create Claim (\\S+) for Pod \\S+ in StatefulSet \\S+ failed error:|(?:create|update) Pod \\S+ in StatefulSet \\S+ failed error: \\[?failed to create PVC (\\S+):)\\s*", RegexOption.IGNORE_CASE)

  private val CLAIM_FORBIDDEN = Regex("^persistentvolumeclaims \"[^\"]*\" is forbidden:\\s*")

  private val PREFIXES =
    listOf(
      Regex("^Error creating:\\s*"),
      Regex("^create Pod \\S+ in StatefulSet \\S+ failed error:\\s*", RegexOption.IGNORE_CASE),
      Regex("^pods? \"[^\"]*\" is forbidden:\\s*"),
    )

  @Serializable private class Table(val columnDefinitions: List<Column> = emptyList(), val rows: List<Row> = emptyList())

  @Serializable private class Column(val name: String? = null)

  @Serializable private class Row(val cells: List<JsonElement> = emptyList(), @SerialName("object") val source: RowObject? = null)

  @Serializable private class RowObject(val metadata: Meta = Meta())

  @Serializable private class Meta(val name: String? = null, val namespace: String? = null, val ownerReferences: List<Owner> = emptyList())

  @Serializable private class Owner(val controller: Boolean? = null)
}
