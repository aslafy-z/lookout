package casa.nerds.lookout.kube

import casa.nerds.lookout.integrations.IntegrationModules
import java.net.URLEncoder
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject

/**
 * The objects of the kinds no module tells of, those of an operator Lookout does not know, that
 * say themselves that they are not ready: a tunnel, an identity realm, a cluster of machines.
 */
object OtherKinds {
  /** How long an object is not ready before it is told: its controller works on it first. */
  private val SETTLES: Duration = Duration.ofMinutes(10)

  /** The kinds read at most, in the order of their groups. */
  const val KINDS = 80

  /** A kind with more objects than this is made by a controller, and is not read. */
  const val OBJECTS = 500

  /** The objects of the first page of a kind: most have fewer, and how many there are is known before the rest is read. */
  private const val FIRST = 10
  private const val AT_ONCE = 3

  /** What a spec holds, by its field, when a person stopped what the object is for: a schedule suspended, a machine shut down, a workload at 0. */
  private val STOPPED = mapOf("suspend" to "true", "suspended" to "true", "paused" to "true", "stopped" to "true", "running" to "false", "runStrategy" to "Halted", "replicas" to "0")

  /** The conditions that say, true, that an object is stopped or has nothing to act on. */
  private val SET_ASIDE = setOf("Paused", "Suspended", "Stopped", "Ignored")

  /** Why an object is not ready on purpose, as it is done, or while its data is copied (TransferRunning, of a KubeVirt disk). */
  private val AT_REST = Regex("Complete|Succeeded|Suspend|Paused|Stopped|Disabled|Terminated|Hibernat|ScaledToZero|Sleep|TransferRunning")

  /** The phases of a KubeVirt disk that waits for the first machine to use it. */
  private val UNUSED = setOf("WaitForFirstConsumer", "PendingPopulation")

  /** The kinds whose objects wait for what may never come: the boot images KubeVirt offers, imported or not. */
  private val OFFERS = setOf("datasources.cdi.kubevirt.io")

  /**
   * Of the kinds of [catalog], those read: of a group that is not of Kubernetes, whose objects
   * people make and a controller writes the status of, and that no module tells of, but those of
   * [OFFERS]. Reports (of vulnerabilities, of policies), which weigh the most, have no status.
   */
  fun of(catalog: ApiCatalog): List<ApiKind> =
    catalog.kinds.filter { ours(it.type.group) && it.creates && it.status && it.fullName !in catalog.quiet && it.fullName !in OFFERS && !IntegrationModules.tells(it) }.sortedWith(compareBy({ it.type.group }, { it.type.plural })).take(KINDS)

  /** Whether the group is one an operator brings. */
  private fun ours(group: String): Boolean = '.' in group && !group.endsWith(".k8s.io")

  /** Whether a change of an object of `group/plural` may change what is told here. */
  fun concerns(resource: String): Boolean = resource.substringBefore('/').let { group -> ours(group) && IntegrationModules.known.none { it.group == group } }

  /**
   * The objects not ready in the cluster of [kube], which serves the kinds of [catalog]. A kind
   * whose list fails keeps what it told [before]: its operator may be what is down. One the
   * credentials may not list whole, one with too many objects and one whose objects say nothing
   * of themselves are left alone until the next catalog. It fails when no kind answers.
   */
  suspend fun read(kube: KubeClient, catalog: ApiCatalog, before: List<AttentionItem> = emptyList(), now: Instant = Instant.now()): List<AttentionItem.NotReadyObject> {
    val told = before.filterIsInstance<AttentionItem.NotReadyObject>()
    val found = ArrayList<AttentionItem.NotReadyObject>()
    var answered = false
    var failure: KubeApiException? = null
    for (some in of(catalog).chunked(AT_ONCE)) {
      val reads = coroutineScope { some.map { kind -> async { attempt(kube, kind, now) } }.awaitAll() }
      some.zip(reads).forEach { (kind, read) ->
        when (read) {
          is Read.Told -> {
            answered = true
            found += read.items
          }
          Read.Nothing -> {
            answered = true
            catalog.quiet += kind.fullName
          }
          is Read.Failed -> {
            failure = read.why
            found += told.filter { it.kind == kind.kind && it.group == kind.type.group }
          }
        }
      }
    }
    failure?.takeIf { !answered }?.let { throw it }
    return found.sortedWith(compareBy({ it.group }, { it.kind }, { it.namespace }, { it.name }))
  }

  /** How the read of a kind went. */
  private sealed interface Read {
    class Told(val items: List<AttentionItem.NotReadyObject>) : Read

    /** There is nothing to read of the kind. */
    data object Nothing : Read

    class Failed(val why: KubeApiException) : Read
  }

  /** The read of [kind], with the answer of the API server that turned it down; a lost connection is thrown. */
  private suspend fun attempt(kube: KubeClient, kind: ApiKind, now: Instant): Read =
    try {
      read(kube, kind.type, now)?.let(Read::Told) ?: Read.Nothing
    } catch (e: KubeApiException) {
      if (e.code in GONE) Read.Nothing else Read.Failed(e)
    }

  /** The objects of [type] that are not ready; null when it has too many, or when its first ones have no condition. */
  private suspend fun read(kube: KubeClient, type: ResourceType, now: Instant): List<AttentionItem.NotReadyObject>? {
    val path = KubeClient.collection("/apis/${type.group}/${type.version}", type.plural, null)
    val found = ArrayList<AttentionItem.NotReadyObject>()
    var seen = 0
    var next: String? = null
    do {
      val page = kube.raw("$path?limit=" + if (next == null) "$FIRST" else "${CustomKinds.PAGE}&continue=" + URLEncoder.encode(next, "UTF-8"))
      val items = page.list("items").mapNotNull { it as? JsonObject }
      if (next == null && items.isNotEmpty() && items.all { it.list("status", "conditions").isEmpty() }) return null
      if (seen + (CustomKinds.count(page) ?: 0) > OBJECTS) return null
      items.mapNotNullTo(found) { trouble(type, it, now) }
      seen += items.size
      next = page.text("metadata", "continue")?.takeIf { it.isNotEmpty() }
    } while (next != null && seen <= OBJECTS)
    return found.takeIf { next == null }
  }

  /**
   * [obj] when it says it is not ready, and has for [SETTLES]; null for any other. One another
   * object made is told by its maker, one on its way out by nobody, and one stopped or done has
   * nothing to be ready for.
   */
  fun trouble(type: ResourceType, obj: JsonObject, now: Instant): AttentionItem.NotReadyObject? {
    if (obj.text("metadata", "deletionTimestamp") != null || obj.list("metadata", "ownerReferences").isNotEmpty()) return null
    if (STOPPED.any { (field, value) -> obj.text("spec", field) == value }) return null
    val conditions = ObjectFacts.conditions(obj)
    if (conditions.any { c -> c.status == "True" && SET_ASIDE.any { c.type.endsWith(it) } } || obj.text("status", "phase") in UNUSED) return null
    val said = main(conditions)?.takeIf { it.status == "False" } ?: return null
    // A KubeVirt machine that is not there is shut down, unless its spec has it always run.
    if (said.reason == "VMINotExists" && obj.text("spec", "runStrategy") != "Always" && obj.text("spec", "running") != "true") return null
    if (said.reason?.let(AT_REST::containsMatchIn) == true || ConditionReadings.read(said).verdict == Verdict.FINE) return null
    if (CustomKinds.instance(obj).health.let { it != InstanceHealth.FAIL && it != InstanceHealth.LOOK }) return null
    val since = said.since ?: obj.text("metadata", "creationTimestamp")?.let { made -> runCatching { Instant.parse(made) }.getOrNull() } ?: return null
    if (Duration.between(since, now) < SETTLES) return null
    val why = said.message?.takeIf { it.isNotBlank() } ?: said.reason?.takeIf { it.isNotBlank() }
    return AttentionItem.NotReadyObject(type.kind, type.group, obj.text("metadata", "namespace").orEmpty(), obj.text("metadata", "name").orEmpty(), said.since?.toString(), why)
  }

  /** The condition that says whether an object is ready: the one named so, else one that says it serves, else one that is false of those named after what is ready (ConnectorReady). */
  private fun main(conditions: List<Condition>): Condition? =
    conditions.firstOrNull { it.type == "Ready" }
      ?: conditions.firstOrNull { it.type == "Available" }
      ?: conditions.firstOrNull { it.type == "Healthy" }
      ?: conditions.firstOrNull { it.type.endsWith("Ready") && !it.trouble && it.status == "False" }

  /** The answers for a list that is not there, or not for these credentials. */
  private val GONE = setOf(403, 404, 405)
}
