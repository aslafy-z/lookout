package casa.nerds.lookout.integrations

import casa.nerds.lookout.R
import casa.nerds.lookout.kube.Entry
import casa.nerds.lookout.kube.KindPage
import casa.nerds.lookout.kube.KindPages
import casa.nerds.lookout.kube.KnownVersions
import casa.nerds.lookout.kube.KubePod
import casa.nerds.lookout.kube.NodeUsageParse
import casa.nerds.lookout.kube.Ref
import casa.nerds.lookout.kube.ResourceTypes
import casa.nerds.lookout.kube.at
import casa.nerds.lookout.kube.list
import casa.nerds.lookout.kube.row
import casa.nerds.lookout.kube.text
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plus
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant
import java.util.Locale
import kotlin.math.max
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * A container of a workload killed for memory within [Vpas.OOM_WINDOW] whose memory limit
 * ([limit] true) or else request, [below], is under the [target] of the VerticalPodAutoscaler
 * [vpa] that sizes the workload ([kind] [workload]): the VPA asks for more than it got.
 * [killedAt] is when it was killed last.
 */
data class OomKill(val namespace: String, val kind: String, val workload: String, val container: String, val vpa: String, val target: String, val below: String, val limit: Boolean, val killedAt: String)

/** One resource of one container: what its pods request now against what a VPA targets, in cores or bytes. */
data class VpaGap(val container: String, val resource: String, val request: Double?, val target: Double) {
  /** How far apart the two are, as a factor either way; a resource with no request is the farthest. */
  val factor: Double
    get() = request?.takeIf { it > 0 }?.let { max(it / target, target / it) } ?: Double.MAX_VALUE
}

/**
 * The VerticalPodAutoscaler (autoscaling.k8s.io): its designed page, the row it gets on the page
 * of the workload it targets, whether it fights an HPA, and the containers it would have spared
 * an OOM kill. Written for the versions [KnownVersions] gives it: an object of another version
 * gets no page here, so a field a new version adds or renames cannot break it. Fields this code
 * does not know are left alone and a value it does not know (an update mode) is shown as written.
 */
object Vpas {
  const val GROUP = "autoscaling.k8s.io"
  const val KIND = "VerticalPodAutoscaler"
  const val PLURAL = "verticalpodautoscalers"

  /** An OOM kill older than this says nothing of the requests the pod runs with now. */
  val OOM_WINDOW: Duration = Duration.ofHours(1)

  /** The update modes that change the requests of pods that run: these fight an HPA on the same resource. */
  private val APPLYING = setOf("Auto", "Recreate", "InPlaceOrRecreate", "InPlace")

  /** What a container policy controls when it does not say. */
  private val DEFAULT_RESOURCES = listOf("cpu", "memory")

  /** Whether [obj] is in a version the designed page knows, by its apiVersion. */
  fun known(obj: JsonObject): Boolean {
    val apiVersion = obj.at("apiVersion")?.text() ?: return false
    return apiVersion.substringBefore('/') == GROUP && KnownVersions.pick(GROUP, KIND, listOf(apiVersion.substringAfter('/'))) != null
  }

  /** The path that lists the VPAs of [namespace] at [version]. */
  fun listPath(namespace: String, version: String): String = "/apis/$GROUP/$version/namespaces/$namespace/$PLURAL"

  /** The update mode as written; a VPA that does not say updates as Auto. */
  fun mode(vpa: JsonObject): String = vpa.at("spec", "updatePolicy", "updateMode")?.text() ?: "Auto"

  /** The workload [vpa] sizes, in its namespace; null when its spec names none. */
  fun target(vpa: JsonObject): Ref? {
    val ref = vpa.at("spec", "targetRef") ?: return null
    val kind = ref.at("kind")?.text() ?: return null
    val name = ref.at("name")?.text() ?: return null
    val group = ref.at("apiVersion")?.text()?.substringBefore('/', "")?.ifEmpty { null }
    // The workloads Lookout knows by kind alone keep a null group, as their links do elsewhere.
    return Ref(kind, vpa.at("metadata", "namespace")?.text(), name, group.takeUnless { ResourceTypes.forKind(kind)?.group == it })
  }

  /** The first of [vpas] in a known version that targets the workload [kind]/[name]. */
  fun targeting(vpas: List<JsonObject>, kind: String, name: String): JsonObject? =
    vpas.filter(::known).firstOrNull { v -> target(v)?.let { it.kind == kind && it.name == name } == true }

  /** One container's recommendation, each bound by resource name, quantities as written. */
  data class Recommendation(
    val container: String,
    val lower: Map<String, String>,
    val target: Map<String, String>,
    val upper: Map<String, String>,
    val uncapped: Map<String, String>,
  )

  fun recommendations(vpa: JsonObject): List<Recommendation> =
    vpa.list("status", "recommendation", "containerRecommendations").mapNotNull { c ->
      val name = c.at("containerName")?.text() ?: return@mapNotNull null
      Recommendation(name, c.quantities("lowerBound"), c.quantities("target"), c.quantities("upperBound"), c.quantities("uncappedTarget"))
    }

  /** One container policy: its container (`*` for every other one), whether it is off, its bounds and what it controls. */
  data class Policy(
    val container: String,
    val off: Boolean,
    val min: Map<String, String>,
    val max: Map<String, String>,
    val resources: List<String>,
    val requestsOnly: Boolean,
  )

  fun policies(vpa: JsonObject): List<Policy> =
    vpa.list("spec", "resourcePolicy", "containerPolicies").mapNotNull { p ->
      val name = p.at("containerName")?.text() ?: return@mapNotNull null
      Policy(
        name,
        off = p.at("mode")?.text() == "Off",
        min = p.quantities("minAllowed"),
        max = p.quantities("maxAllowed"),
        resources = (p.at("controlledResources") as? JsonArray)?.mapNotNull { it.text() } ?: DEFAULT_RESOURCES,
        requestsOnly = p.at("controlledValues")?.text() == "RequestsOnly",
      )
    }

  /** The policy that holds for [container]: its own, else the one for every container. */
  private fun policyOf(policies: List<Policy>, container: String): Policy? = policies.firstOrNull { it.container == container } ?: policies.firstOrNull { it.container == "*" }

  /**
   * The requests of [container] in the running [pods], the first pod that has it: a VPA sets them
   * on each pod, so the pods tell what runs now, which the workload's template may not.
   */
  fun requests(pods: List<KubePod>, container: String): Map<String, String>? =
    pods
      .filter { it.metadata.deletionTimestamp == null && it.status.phase == "Running" }
      .firstNotNullOfOrNull { p -> (p.spec.containers + p.spec.initContainers).firstOrNull { it.name == container } }
      ?.resources
      ?.requests

  /** Each container's resources where a target and the pods are known, the farthest apart first. */
  fun gaps(vpa: JsonObject, pods: List<KubePod>): List<VpaGap> {
    val policies = policies(vpa)
    return recommendations(vpa)
      .filter { policyOf(policies, it.container)?.off != true }
      .flatMap { r ->
        val requests = requests(pods, r.container) ?: return@flatMap emptyList()
        r.target.mapNotNull { (resource, q) -> amount(resource, q)?.takeIf { it > 0 }?.let { VpaGap(r.container, resource, requests[resource]?.let { v -> amount(resource, v) }, it) } }
      }
      .sortedByDescending { it.factor }
  }

  /** A gap in plain words: "memory requests 64 MiB, VPA targets 410 MiB". */
  fun said(gap: VpaGap): Txt {
    val what = resourceWord(gap.resource)
    val target = shown(gap.resource, gap.target)
    return gap.request?.let { txt(R.string.vpa_gap, what, shown(gap.resource, it), target) } ?: txt(R.string.vpa_gap_unset, what, target)
  }

  /** [said] where the figures are next to it: "memory request below the target". */
  private fun short(gap: VpaGap): Txt =
    txt(if (gap.request == null) R.string.vpa_gap_none else if (gap.request < gap.target) R.string.vpa_gap_below else R.string.vpa_gap_above, resourceWord(gap.resource))

  /**
   * The HPAs of [hpas] that fight [vpa]: they scale its target on a resource it sets the requests
   * of while it applies them to running pods. Each with the resources they share. [containers]
   * are the target's containers when known, for a policy that turns some of them off.
   */
  fun fights(vpa: JsonObject, hpas: List<JsonObject>, containers: List<String>? = null): List<Pair<String, List<String>>> {
    if (mode(vpa) !in APPLYING) return emptyList()
    val target = target(vpa) ?: return emptyList()
    val controlled = controlled(vpa, containers)
    if (controlled.isEmpty()) return emptyList()
    return hpas.mapNotNull { h ->
      val ref = h.at("spec", "scaleTargetRef")
      if (ref?.at("kind")?.text() != target.kind || ref.at("name")?.text() != target.name) return@mapNotNull null
      val on =
        h.list("spec", "metrics").mapNotNull { m ->
          when (m.at("type")?.text()) {
            "Resource" -> m.at("resource", "name")?.text()
            "ContainerResource" -> m.at("containerResource", "name")?.text()
            else -> null
          }
        }
      val shared = on.filter { it in controlled }.distinct()
      if (shared.isEmpty()) null else (h.at("metadata", "name")?.text().orEmpty() to shared)
    }
  }

  /** The resources [vpa] sets on some container: each container's policy, else the one for every container, else both. */
  private fun controlled(vpa: JsonObject, containers: List<String>?): Set<String> {
    val policies = policies(vpa)
    fun of(policy: Policy?) = if (policy?.off == true) emptyList() else policy?.resources ?: DEFAULT_RESOURCES
    if (containers != null) return containers.flatMap { of(policyOf(policies, it)) }.toSet()
    // Without the containers, any policy that is on may hold for one of them.
    val star = policies.firstOrNull { it.container == "*" }
    return (policies.filter { it.container != "*" }.flatMap { of(it) } + of(star)).toSet()
  }

  /** "HPA api scales on CPU too: they fight", for each of [fights]. */
  private fun fightSaid(fights: List<Pair<String, List<String>>>): Txt =
    fights.map { (hpa, resources) -> txt(R.string.vpa_fights, hpa, resources.map(::resourceWord).joined(", ")) }.joined("\n")

  /**
   * The row of [vpa] on the page of its workload: its name, its mode and the biggest gap between
   * what the [pods] request and what it targets. One that fights an HPA of [hpas] needs a look;
   * one with no recommendation yet has no verdict.
   */
  fun row(vpa: JsonObject, pods: List<KubePod>, hpas: List<JsonObject>): Entry {
    val name = vpa.at("metadata", "name")?.text().orEmpty()
    val gap = gaps(vpa, pods).firstOrNull()
    val waits = recommendations(vpa).isEmpty()
    val state =
      when {
        gap != null -> said(gap)
        waits -> txt(R.string.vpa_row_waiting)
        else -> null
      }
    val fights = fights(vpa, hpas, pods.firstOrNull()?.spec?.containers?.map { it.name })
    return Entry(
      name,
      detail = txt(R.string.guard_row, txt(R.string.guard_vpa), state?.let { txt(R.string.vpa_row, mode(vpa), it) } ?: raw(mode(vpa))),
      ok = true.takeUnless { waits || fights.isNotEmpty() },
      target = Ref(KIND, vpa.at("metadata", "namespace")?.text(), name, GROUP),
      facts = if (fights.isEmpty()) emptyList() else listOf(txt(R.string.label_hpa) to fightSaid(fights)),
      look = fights.isNotEmpty(),
    )
  }

  /**
   * The page of [vpa]: the workload it sizes (its link), how it updates its pods, its conditions in plain
   * words, and each container's recommendation next to what the [pods] of the target request
   * now. Null for a version the page does not know.
   */
  fun page(vpa: JsonObject, pods: List<KubePod>, hpas: List<JsonObject>): KindPage? {
    if (!known(vpa)) return null
    val spec = vpa.at("spec")
    val mode = mode(vpa)
    val target = target(vpa)
    val conditions = vpa.list("status", "conditions").associateBy { it.at("type")?.text() }
    fun on(type: String) = conditions[type]?.at("status")?.text() == "True"
    val provided = on("RecommendationProvided")
    val unsupported = conditions["ConfigUnsupported"]?.takeIf { on("ConfigUnsupported") }
    val noPods = conditions["NoPodsMatched"]?.takeIf { on("NoPodsMatched") }
    val recommendations = recommendations(vpa)
    val fights = fights(vpa, hpas, pods.firstOrNull()?.spec?.containers?.map { it.name })
    val headline =
      when {
        unsupported != null -> txt(R.string.vpa_state_unsupported)
        noPods != null -> txt(R.string.vpa_state_no_pods)
        fights.isNotEmpty() -> txt(R.string.vpa_state_fights)
        !provided && recommendations.isEmpty() -> txt(R.string.vpa_state_waiting)
        else -> state(mode)
      }
    val problem = (unsupported ?: noPods)?.let { why(it) }?.let(::raw) ?: fights.takeIf { unsupported == null && noPods == null && it.isNotEmpty() }?.let(::fightSaid)
    val rows =
      listOfNotNull(
        row(R.string.label_updates, modeSaid(mode)),
        // A recommendation is the containers below.
        row(R.string.label_recommendation, txt(R.string.vpa_not_yet)).takeUnless { provided || recommendations.isNotEmpty() },
        if (on("LowConfidence")) row(R.string.label_confidence, txt(R.string.vpa_low_confidence)) else null,
        noPods?.let { row(R.string.label_pods_matched, txt(R.string.vpa_none_matched)) },
        unsupported?.let { row(R.string.label_config, txt(R.string.vpa_unsupported)) },
        spec?.at("updatePolicy", "minReplicas")?.text()?.let { row(R.string.label_min_replicas, it) },
        spec.list("recommenders").mapNotNull { it.at("name")?.text() }.takeIf { it.isNotEmpty() }?.let { row(R.string.label_recommenders, it.joinToString()) },
        // Told by the card unless a worse trouble is.
        fights.takeIf { it.isNotEmpty() && (unsupported != null || noPods != null) }?.let { row(R.string.label_hpa, fightSaid(it)) },
      )
    return KindPage(
      rows = rows,
      listTitle = txt(R.string.list_containers),
      entries = containers(vpa, pods),
      headline = headline,
      problem = problem,
      links = listOfNotNull(target?.let { raw(it.kind.lowercase()) to it }),
      health = PageHealth.WARN.takeIf { fights.isNotEmpty() },
    )
  }

  /**
   * A row per container the VPA recommends for or has a policy for: its biggest gap, then per
   * resource the target and the range it keeps to, next to the request of the pods. What it may
   * not go past and what it controls fold under it.
   */
  private fun containers(vpa: JsonObject, pods: List<KubePod>): List<Entry> {
    val policies = policies(vpa)
    val recommended = recommendations(vpa)
    val named = recommended.map { it.container } + policies.map { it.container }.filter { it != "*" && recommended.none { r -> r.container == it } }
    val gaps = gaps(vpa, pods)
    val rows =
      named.map { container ->
        val r = recommended.firstOrNull { it.container == container }
        val policy = policyOf(policies, container)
        val requests = requests(pods, container)
        val detail =
          when {
            policy?.off == true -> txt(R.string.vpa_container_off)
            r == null -> txt(R.string.vpa_state_waiting)
            else -> gaps.firstOrNull { it.container == container }?.let(::short)
          }
        val facts =
          if (r == null || policy?.off == true) emptyList()
          else
            RESOURCES.mapNotNull { (resource, label) ->
              val t = r.target[resource] ?: return@mapNotNull null
              val range = txt(R.string.vpa_range, shown(resource, t), shown(resource, r.lower[resource]), shown(resource, r.upper[resource]))
              val request = requests?.let { req -> req[resource]?.let { txt(R.string.vpa_requests, shown(resource, it)) } ?: txt(R.string.vpa_no_request) }
              txt(label) to listOfNotNull(range, request).joined(" · ")
            }
        Entry(container, detail = detail, facts = facts, more = folded(r, policy))
      }
    // The policy for every other container stands as its own row when it says something.
    val star = policies.firstOrNull { it.container == "*" }?.let { p -> Entry("*", detail = txt(if (p.off) R.string.vpa_every_container_off else R.string.vpa_every_container), more = folded(null, p)) }
    return rows + listOfNotNull(star)
  }

  /** What folds under a container: the target before the bounds, the bounds, and what it controls. */
  private fun folded(r: Recommendation?, policy: Policy?): List<Pair<Txt, Txt>> =
    listOfNotNull(
      r?.uncapped?.takeIf { it.isNotEmpty() && it != r.target }?.let { txt(R.string.label_uncapped) to amounts(it) },
      policy?.let { p ->
        RESOURCES.mapNotNull { (resource, _) ->
          val min = p.min[resource]
          val max = p.max[resource]
          when {
            min != null && max != null -> txt(R.string.vpa_allowed_between, resourceWord(resource), shown(resource, min), shown(resource, max))
            min != null -> txt(R.string.vpa_allowed_from, resourceWord(resource), shown(resource, min))
            max != null -> txt(R.string.vpa_allowed_up_to, resourceWord(resource), shown(resource, max))
            else -> null
          }
        }.takeIf { it.isNotEmpty() }?.let { txt(R.string.label_allowed) to it.joined(" · ") }
      },
      policy?.takeIf { !it.off }?.let { p -> txt(R.string.label_controls) to listOf(raw(p.resources.joinToString()), txt(if (p.requestsOnly) R.string.vpa_requests_only else R.string.vpa_requests_and_limits)).joined(" · ") },
    )

  /** "CPU 143m · memory 410 MiB". */
  private fun amounts(by: Map<String, String>): Txt = by.map { (resource, q) -> resourceWord(resource) + " " + shown(resource, q) }.joined(" · ")

  /**
   * The containers of [pods] killed for memory within [OOM_WINDOW] of [now] whose memory limit, or
   * else request, is below the target of the VPA of [vpas] that sizes their workload: one item per
   * workload, on the container killed last. A workload with no VPA has none.
   */
  fun oomKilled(vpas: List<JsonObject>, pods: List<KubePod>, now: Instant): List<OomKill> {
    val byTarget = vpas.filter(::known).mapNotNull { v -> target(v)?.let { (it.namespace.orEmpty() to it.kind + "/" + it.name) to v } }.toMap()
    if (byTarget.isEmpty()) return emptyList()
    return pods
      .flatMap { pod ->
        val w = pod.workload
        val vpa = byTarget[w.namespace to w.kind + "/" + w.name] ?: return@flatMap emptyList()
        val policies = policies(vpa)
        val recommended = recommendations(vpa)
        (pod.status.containerStatuses + pod.status.initContainerStatuses).mapNotNull { s ->
          val killed = listOfNotNull(s.state.terminated, s.lastState.terminated).filter { it.reason == "OOMKilled" }.mapNotNull { t -> t.finishedAt?.let { runCatching { Instant.parse(it) }.getOrNull() } }.maxOrNull()
          if (killed == null || Duration.between(killed, now) > OOM_WINDOW) return@mapNotNull null
          if (policyOf(policies, s.name)?.off == true) return@mapNotNull null
          val targetQ = recommended.firstOrNull { it.container == s.name }?.target?.get("memory") ?: return@mapNotNull null
          val target = amount("memory", targetQ) ?: return@mapNotNull null
          val spec = (pod.spec.containers + pod.spec.initContainers).firstOrNull { it.name == s.name } ?: return@mapNotNull null
          val limit = spec.resources.limits["memory"]?.let { amount("memory", it) }?.takeIf { it < target }
          val request = spec.resources.requests["memory"]?.let { amount("memory", it) }?.takeIf { it < target }
          // A container with neither is not held back by what the VPA would set.
          val below = limit ?: request ?: return@mapNotNull null
          OomKill(w.namespace, w.kind, w.name, s.name, vpa.at("metadata", "name")?.text().orEmpty(), memory(target), memory(below), limit != null, killed.toString())
        }
      }
      .groupBy { Triple(it.namespace, it.kind, it.workload) }
      .map { (_, same) -> same.maxBy { it.killedAt } }
      .sortedWith(compareBy({ it.namespace }, { it.workload }))
  }

  /** The headline of a VPA at work, by its mode; a mode this code does not know is shown as written. */
  private fun state(mode: String): Txt =
    when (mode) {
      "Off" -> txt(R.string.vpa_state_off)
      "Initial" -> txt(R.string.vpa_state_initial)
      "Recreate", "Auto" -> txt(R.string.vpa_state_recreate)
      "InPlaceOrRecreate" -> txt(R.string.vpa_state_in_place_or_recreate)
      "InPlace" -> txt(R.string.vpa_state_in_place)
      else -> raw(mode)
    }

  /** What a mode does to pods, in plain words. */
  fun modeSaid(mode: String): Txt =
    when (mode) {
      "Off" -> txt(R.string.vpa_mode_off)
      "Initial" -> txt(R.string.vpa_mode_initial)
      "Recreate" -> txt(R.string.vpa_mode_recreate)
      "Auto" -> txt(R.string.vpa_mode_auto)
      "InPlaceOrRecreate" -> txt(R.string.vpa_mode_in_place_or_recreate)
      "InPlace" -> txt(R.string.vpa_mode_in_place)
      else -> raw(mode)
    }

  private val RESOURCES = listOf("cpu" to R.string.label_cpu, "memory" to R.string.label_memory)

  private fun resourceWord(resource: String): Txt =
    when (resource) {
      "cpu" -> txt(R.string.vpa_cpu)
      "memory" -> txt(R.string.vpa_memory)
      else -> raw(resource)
    }

  /** A quantity in cores for CPU, in bytes for memory and the rest; null when it does not read. */
  private fun amount(resource: String, q: String): Double? = if (resource == "cpu") NodeUsageParse.cores(q) else NodeUsageParse.bytes(q)

  /** A quantity as people read it: CPU in millicores or cores, memory in MiB or GiB; one that does not read as written. */
  private fun shown(resource: String, q: String?): Txt = q?.let { amount(resource, it)?.let { n -> shown(resource, n) } ?: raw(it) } ?: raw("?")

  private fun shown(resource: String, n: Double): Txt =
    when (resource) {
      "cpu" -> if (n < 1) raw("${Math.round(n * 1000)}m") else KindPages.cores("%.3f".format(Locale.ROOT, n))
      "memory" -> raw(memory(n))
      else -> raw("%.0f".format(Locale.ROOT, n))
    }

  private fun memory(bytes: Double): String = KindPages.bytes(bytes.toLong().toString())

  /** The CPU and memory of a map of quantities: the only resources a VPA sizes. */
  private fun JsonElement.quantities(key: String): Map<String, String> =
    (at(key) as? JsonObject).orEmpty().filterKeys { it in SIZED }.mapNotNull { (k, v) -> v.text()?.let { k to it } }.toMap()

  private val SIZED = setOf("cpu", "memory")

  private fun why(condition: JsonElement): String? =
    listOfNotNull(condition.at("reason")?.text(), condition.at("message")?.text()).filter { it.isNotEmpty() }.distinct().joinToString(": ").ifEmpty { null }
}
