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

  /** The switches of a spec that stop what the object is for. */
  private val SWITCHES = listOf("suspend", "suspended", "paused")

  /** Why an object is not ready on purpose, or as it is done. */
  private val AT_REST = Regex("Complete|Succeeded|Suspend|Paused|Stopped|Disabled|Terminated|Hibernat|ScaledToZero|Sleep")

  /** Of the [kinds] a cluster serves, those read: of a group that is not of Kubernetes, whose objects people make, and that no module tells of. */
  fun of(kinds: List<ApiKind>): List<ApiKind> = kinds.filter { ours(it.type.group) && it.creates && !IntegrationModules.tells(it) }.sortedWith(compareBy({ it.type.group }, { it.type.plural })).take(KINDS)

  /** Whether the group is one an operator brings. */
  private fun ours(group: String): Boolean = '.' in group && !group.endsWith(".k8s.io")

  /** Whether a change of an object of `group/plural` may change what is told here. */
  fun concerns(resource: String): Boolean = resource.substringBefore('/').let { group -> ours(group) && IntegrationModules.known.none { it.group == group } }

  /**
   * The objects not ready in the cluster of [kube], which serves the kinds of [catalog]. A kind the
   * credentials may not list whole tells nothing, and the others are not asked for when the first
   * ones are all refused. It fails when no kind answers.
   */
  suspend fun read(kube: KubeClient, catalog: ApiCatalog, now: Instant = Instant.now()): List<AttentionItem.NotReadyObject> {
    val found = ArrayList<AttentionItem.NotReadyObject>()
    var answered = false
    var failure: KubeApiException? = null
    for (some in of(catalog.kinds).chunked(AT_ONCE)) {
      val reads = coroutineScope { some.map { kind -> async { attempt { read(kube, kind.type, now) } } }.awaitAll() }
      reads.forEach { read -> read.onSuccess { found += it } }
      if (reads.any { it.isSuccess }) answered = true
      val failures = reads.mapNotNull { it.exceptionOrNull() as? KubeApiException }
      failures.firstOrNull { it.code != REFUSED }?.let { failure = it }
      if (!answered && failures.all { it.code == REFUSED }) return emptyList()
    }
    failure?.takeIf { !answered }?.let { throw it }
    return found.sortedWith(compareBy({ it.group }, { it.kind }, { it.namespace }, { it.name }))
  }

  /** What [read] gives, or the answer of the API server that turned it down; a lost connection is thrown. */
  private suspend fun <T> attempt(read: suspend () -> T): Result<T> =
    try {
      Result.success(read())
    } catch (e: KubeApiException) {
      Result.failure(e)
    }

  private suspend fun read(kube: KubeClient, type: ResourceType, now: Instant): List<AttentionItem.NotReadyObject> {
    val path = KubeClient.collection("/apis/${type.group}/${type.version}", type.plural, null)
    val found = ArrayList<AttentionItem.NotReadyObject>()
    var seen = 0
    var next: String? = null
    do {
      val page = kube.raw("$path?limit=" + if (next == null) "$FIRST" else "${CustomKinds.PAGE}&continue=" + URLEncoder.encode(next, "UTF-8"))
      page.list("items").forEach { item -> (item as? JsonObject)?.let { trouble(type, it, now) }?.let { found += it } }
      if (seen + (CustomKinds.count(page) ?: 0) > OBJECTS) return emptyList()
      seen += page.list("items").size
      next = page.text("metadata", "continue")?.takeIf { it.isNotEmpty() }
    } while (next != null && seen <= OBJECTS)
    return if (next == null) found else emptyList()
  }

  /**
   * [obj] when it says it is not ready, and has for [SETTLES]; null for any other. One another
   * object made is told by its maker, one on its way out by nobody, and one stopped or done has
   * nothing to be ready for.
   */
  fun trouble(type: ResourceType, obj: JsonObject, now: Instant): AttentionItem.NotReadyObject? {
    if (obj.text("metadata", "deletionTimestamp") != null || obj.list("metadata", "ownerReferences").isNotEmpty()) return null
    if (SWITCHES.any { obj.text("spec", it) == "true" }) return null
    val said = main(ObjectFacts.conditions(obj))?.takeIf { it.status == "False" } ?: return null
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
      ?: conditions.firstOrNull { it.type == "Available" || it.type == "Healthy" }
      ?: conditions.firstOrNull { it.type.endsWith("Ready") && !it.trouble && it.status == "False" }

  private const val REFUSED = 403
}
