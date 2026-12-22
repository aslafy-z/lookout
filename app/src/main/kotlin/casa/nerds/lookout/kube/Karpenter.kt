package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plural
import casa.nerds.lookout.text.plus
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import java.time.Duration
import java.time.Instant
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Karpenter's kinds (karpenter.sh/v1): the page of a NodePool and of a NodeClaim, the pages of
 * the NodeClasses of its AWS and Azure providers, and what Now takes from them. Each reads one
 * object's JSON as the API server serves it.
 */
object Karpenter {
  const val GROUP = "karpenter.sh"
  const val AWS = "karpenter.k8s.aws"
  const val AZURE = "karpenter.azure.com"

  /** The label Karpenter puts on the NodeClaims and the nodes of a NodePool. */
  const val NODEPOOL_LABEL = "karpenter.sh/nodepool"
  const val CAPACITY_TYPE = "karpenter.sh/capacity-type"
  const val INSTANCE_TYPE = "node.kubernetes.io/instance-type"
  const val ZONE = "topology.kubernetes.io/zone"

  /** The taint Karpenter puts on a node it disrupts, so nothing more lands there while it drains. */
  const val DISRUPTED_TAINT = "karpenter.sh/disrupted"

  /** A NodeClaim that failed to launch for less than this is retrying. */
  val LAUNCH_GRACE: Duration = Duration.ofMinutes(2)

  /** A node joins the cluster within this of its launch, or something keeps it out; Karpenter gives up at 15 min. */
  val REGISTRATION_GRACE: Duration = Duration.ofMinutes(10)

  /** A registered node is initialized (its startup taints gone, its resources registered) within this. */
  val INITIALIZATION_GRACE: Duration = Duration.ofMinutes(10)

  /** What Karpenter calls each consolidation policy, in words. */
  private val CONSOLIDATION =
    mapOf("WhenEmpty" to R.string.kp_consolidate_empty, "WhenEmptyOrUnderutilized" to R.string.kp_consolidate_underused, "Balanced" to R.string.kp_consolidate_balanced)

  /** The labels a requirement names, as words; any other label is shown as it is. */
  private val REQUIREMENTS =
    linkedMapOf(
      "karpenter.k8s.aws/instance-category" to R.string.kp_req_categories,
      "karpenter.k8s.aws/instance-family" to R.string.kp_req_families,
      "karpenter.azure.com/sku-family" to R.string.kp_req_families,
      "node.kubernetes.io/instance-type" to R.string.kp_req_types,
      "karpenter.k8s.aws/instance-size" to R.string.kp_req_sizes,
      "karpenter.k8s.aws/instance-generation" to R.string.kp_req_generations,
      "karpenter.azure.com/sku-version" to R.string.kp_req_generations,
      "karpenter.k8s.aws/instance-cpu" to R.string.kp_req_cpus,
      "karpenter.azure.com/sku-cpu" to R.string.kp_req_cpus,
      "karpenter.k8s.aws/instance-memory" to R.string.kp_req_memory,
      "karpenter.azure.com/sku-memory" to R.string.kp_req_memory,
      "karpenter.sh/capacity-type" to R.string.kp_req_capacity,
      "topology.kubernetes.io/zone" to R.string.kp_req_zones,
      "kubernetes.io/arch" to R.string.kp_req_arch,
      "kubernetes.io/os" to R.string.kp_req_os,
    )

  // NodePool

  /** What a NodePool uses of each resource its limits cap, from its status, the fullest first. */
  fun limits(pool: JsonObject): List<QuotaUse> {
    val name = pool.at("metadata", "name")?.text().orEmpty()
    val used = (pool.at("status", "resources") as? JsonObject).orEmpty()
    return (pool.at("spec", "limits") as? JsonObject).orEmpty().mapNotNull { (resource, cap) ->
      val h = cap.text() ?: return@mapNotNull null
      val u = used[resource]?.text() ?: "0"
      val of = quantity(h)
      val fraction = quantity(u)?.let { n -> if (of == null) null else if (of <= 0.0) (if (n > 0) 1f else 0f) else (n / of).toFloat() }
      QuotaUse(name, resource, u, h, fraction)
    }.sortedByDescending { it.fraction ?: 0f }
  }

  /** The limits of [pool] it is at, from [QuotaUse.FULL]: Karpenter launches no node there that would pass them. */
  fun atLimits(pool: JsonObject): List<QuotaUse> = limits(pool).filter { it.full }

  /** Why [pool] cannot launch nodes, in words: the first of its conditions that is false; null when it can. */
  fun poolBlocked(pool: JsonObject): Txt? {
    val conditions = pool.list("status", "conditions")
    val failed = POOL_CONDITIONS.firstNotNullOfOrNull { (type, words) -> conditions.firstOrNull { it.at("type")?.text() == type && it.at("status")?.text() == "False" }?.let { it to words } }
    if (failed != null) return txt(failed.second, why(failed.first) ?: failed.first.at("reason")?.text().orEmpty())
    val ready = conditions.firstOrNull { it.at("type")?.text() == "Ready" }
    return if (ready?.at("status")?.text() == "False") raw(why(ready) ?: "Ready False") else null
  }

  /** The conditions of a NodePool that stop it from launching, each with its words; Ready is false when one is. */
  private val POOL_CONDITIONS = listOf("ValidationSucceeded" to R.string.kp_pool_invalid, "NodeClassReady" to R.string.kp_pool_class_not_ready)

  /** That the nodes [pool] launched failed to register, in words: no part of Ready, as Karpenter goes on launching. */
  fun poolUnregistered(pool: JsonObject): Txt? =
    pool
      .list("status", "conditions")
      .firstOrNull { it.at("type")?.text() == "NodeRegistrationHealthy" && it.at("status")?.text() == "False" }
      ?.let { txt(R.string.kp_pool_registration, why(it) ?: it.at("reason")?.text().orEmpty()) }

  /**
   * The page of a NodePool: what it may launch in words, its limits against what it uses, how
   * and when it may disrupt its nodes, and its [claims] (the NodeClaims of its label), each with
   * its node. At its limits, the headline needs a look: it launches no more. So does a pool whose
   * nodes fail to register, which goes on launching.
   */
  fun nodePool(pool: JsonObject, claims: List<JsonObject>, now: Instant = Instant.now()): KindPage {
    val spec = pool.at("spec")
    val template = spec?.at("template", "spec")
    val status = pool.at("status")
    val blocked = poolBlocked(pool)
    val unregistered = poolUnregistered(pool)
    val limits = limits(pool)
    val full = limits.filter { it.full }
    val ready = pool.list("status", "conditions").firstOrNull { it.at("type")?.text() == "Ready" }?.at("status")?.text()
    val nodes = status?.at("nodes")?.text()?.toIntOrNull()
    val static = spec?.at("replicas")?.text()?.toIntOrNull()
    val stats =
      listOfNotNull(
        nodes?.let { n -> static?.let { stat("$n/$it", R.string.stat_nodes, n < it) } ?: stat("$n", R.string.stat_nodes) },
        stat("${claims.size}", R.string.stat_node_claims),
        // What a limit caps shows on its bar, not on a tile too.
        status?.at("resources", "cpu")?.text()?.takeIf { limits.none { q -> q.resource == "cpu" } }?.let { Stat(KindPages.cores(it), txt(R.string.stat_cpu)) },
        status?.at("resources", "memory")?.text()?.takeIf { limits.none { q -> q.resource == "memory" } }?.let { stat(KindPages.bytes(it), R.string.stat_memory) },
      )
    val disruption = spec?.at("disruption")
    val rows =
      requirements(template.list("requirements")) +
        listOfNotNull(
          spec?.at("weight")?.text()?.let { row(R.string.label_weight, it) },
          static?.let { row(R.string.label_static_nodes, plural(R.plurals.kp_nodes, it, it)) },
          consolidation(disruption),
          row(R.string.label_expire_after, expiry(template?.at("expireAfter")?.text() ?: "720h")),
          template?.at("terminationGracePeriod")?.text()?.let { row(R.string.label_drain_limit, it) },
        ) +
        budgets(disruption, now) +
        taints(template.list("taints"), R.string.label_taint) +
        taints(template.list("startupTaints"), R.string.label_startup_taint)
    val classRef = nodeClassRef(template?.at("nodeClassRef"))
    val headline =
      when {
        blocked != null -> txt(R.string.state_not_ready)
        full.isNotEmpty() -> txt(R.string.kp_state_at_limit)
        ready == "True" -> txt(R.string.state_ready)
        else -> txt(R.string.state_pending)
      }
    return KindPage(
      stats,
      rows,
      txt(R.string.list_node_claims),
      claims.sortedBy { it.at("metadata", "name")?.text() }.map { claimEntry(it, now) },
      headline = headline,
      // At its limits, the bars of the limits say which and that no node launches past them: no line repeats it.
      problem = blocked ?: unregistered,
      links = listOfNotNull(classRef?.let { txt(R.string.link_node_class) to it }),
      limits = limits,
      health = PageHealth.WARN.takeIf { blocked == null && (full.isNotEmpty() || unregistered != null) },
    )
  }

  /** The requirements of a NodePool or a NodeClaim, one row each, in words where Lookout knows the label. */
  fun requirements(requirements: List<JsonElement>): List<Pair<Txt, Txt>> =
    requirements
      .mapNotNull { r ->
        val key = r.at("key")?.text() ?: return@mapNotNull null
        val values = r.list("values").mapNotNull { it.text() }
        val said =
          when (r.at("operator")?.text()) {
            "In" -> raw(values.joinToString())
            "NotIn" -> txt(R.string.kp_op_not_in, values.joinToString())
            "Exists" -> txt(R.string.kp_op_any)
            "DoesNotExist" -> txt(R.string.kp_op_none)
            "Gt" -> raw("> ${values.firstOrNull().orEmpty()}")
            "Lt" -> raw("< ${values.firstOrNull().orEmpty()}")
            "Gte" -> raw("≥ ${values.firstOrNull().orEmpty()}")
            "Lte" -> raw("≤ ${values.firstOrNull().orEmpty()}")
            else -> raw("${r.at("operator")?.text().orEmpty()} ${values.joinToString()}".trim())
          }
        val min = r.at("minValues")?.text()?.let { txt(R.string.kp_min_values, it) }
        val label = REQUIREMENTS[key]?.let(::txt) ?: raw(key)
        Triple(REQUIREMENTS.keys.indexOf(key).let { if (it < 0) Int.MAX_VALUE else it }, label, listOfNotNull(said, min).joined(" · "))
      }
      .sortedBy { it.first }
      .map { it.second to it.third }

  /** How a NodePool consolidates: its policy in words, and after how long. */
  private fun consolidation(disruption: JsonElement?): Pair<Txt, Txt> {
    val policy = disruption?.at("consolidationPolicy")?.text() ?: "WhenEmptyOrUnderutilized"
    val after = disruption?.at("consolidateAfter")?.text() ?: "0s"
    val how = CONSOLIDATION[policy]?.let(::txt) ?: raw(policy)
    return row(R.string.label_consolidation, if (after == "Never") txt(R.string.kp_consolidate_never) else listOf(how, txt(R.string.kp_after, after)).joined(" · "))
  }

  /** When a node of the NodePool is replaced for its age: after [expireAfter], or never. */
  private fun expiry(expireAfter: String): Txt {
    if (expireAfter == "Never") return txt(R.string.word_never)
    val d = goDuration(expireAfter) ?: return raw(expireAfter)
    return txt(R.string.kp_after, "$expireAfter (${ObjectFacts.age(d)})")
  }

  /**
   * The disruption budgets of a NodePool, one row each: how many nodes may go at a time, for
   * which reasons, and for a scheduled one when it opens and whether it holds [now]. With none,
   * Karpenter lets 10 % go at a time.
   */
  fun budgets(disruption: JsonElement?, now: Instant): List<Pair<Txt, Txt>> {
    val budgets = disruption.list("budgets").ifEmpty { return listOf(row(R.string.label_budget, txt(R.string.kp_budget_nodes, "10%"))) }
    return budgets.map { b ->
      val nodes = b.at("nodes")?.text() ?: "10%"
      val how = if (nodes == "0" || nodes == "0%") txt(R.string.kp_budget_none) else txt(R.string.kp_budget_nodes, nodes)
      val reasons = b.list("reasons").mapNotNull { it.text() }.takeIf { it.isNotEmpty() }?.let { txt(R.string.kp_budget_for, it.joinToString()) }
      val schedule = b.at("schedule")?.text()
      val duration = b.at("duration")?.text()
      val window =
        schedule?.let { s ->
          // Karpenter reads a budget's schedule in UTC.
          val active = goDuration(duration)?.let { d -> CronSchedule.parse(s, "UTC")?.opened(now, d) }
          joined(" · ", txt(R.string.kp_budget_window, s, duration.orEmpty()), active?.let { txt(if (it) R.string.kp_budget_active else R.string.kp_budget_inactive) })
        }
      row(R.string.label_budget, listOfNotNull(how, reasons, window).joined(" · "))
    }
  }

  private fun taints(taints: List<JsonElement>, label: Int): List<Pair<Txt, Txt>> =
    taints.mapNotNull { t -> t.at("key")?.text()?.let { key -> row(label, "$key${t.at("value")?.text()?.let { "=$it" }.orEmpty()}:${t.at("effect")?.text().orEmpty()}") } }

  /** The NodeClass a NodePool or a NodeClaim launches with: an EC2NodeClass, an AKSNodeClass, another provider's kind. */
  private fun nodeClassRef(ref: JsonElement?): Ref? {
    val name = ref?.at("name")?.text() ?: return null
    return Ref(ref.at("kind")?.text() ?: return null, null, name, ref.at("group")?.text()?.ifEmpty { null })
  }

  // NodeClaim

  /** Where a NodeClaim stands in its life, the first step it has not passed; [failing] when it is stuck there past its grace. */
  data class ClaimState(val word: Int, val since: Instant?, val failing: Boolean, val message: String?, val stage: String?) {
    /** The state in a word or two; a disruption with its reason (Drifted, Underutilized). */
    val said: Txt
      get() = if (word == R.string.kp_state_disrupting) txt(word, message.orEmpty()) else txt(word)
  }

  /**
   * The state of [claim] from its conditions: Launched, then Registered, then Initialized, then
   * Ready. A step false or unknown past its grace (failing to launch, a node that does not join,
   * a node that does not finish starting) is trouble; within it, the claim is on its way.
   */
  fun claimState(claim: JsonObject, now: Instant): ClaimState {
    val conditions = claim.list("status", "conditions").associateBy { it.at("type")?.text() }
    fun status(type: String) = conditions[type]?.at("status")?.text()
    fun since(type: String) = time(conditions[type]?.at("lastTransitionTime"))
    val created = time(claim.at("metadata", "creationTimestamp"))
    val disrupting = conditions["DisruptionReason"]?.takeIf { it.at("status")?.text() == "True" }
    return when {
      disrupting != null -> ClaimState(R.string.kp_state_disrupting, since("DisruptionReason"), false, disrupting.at("reason")?.text(), null)
      status("Launched") != "True" -> {
        val at = since("Launched") ?: created
        val failed = status("Launched") == "False" && at != null && Duration.between(at, now) > LAUNCH_GRACE
        ClaimState(if (failed) R.string.kp_state_launch_failed else R.string.kp_state_launching, at, failed, why(conditions["Launched"]), "Launched")
      }
      status("Registered") != "True" -> {
        val at = since("Launched") ?: created
        val late = at != null && Duration.between(at, now) > REGISTRATION_GRACE
        ClaimState(if (late) R.string.kp_state_not_registered else R.string.kp_state_registering, at, late, why(conditions["Registered"]), "Registered")
      }
      status("Initialized") != "True" -> {
        val at = since("Registered")
        val late = at != null && Duration.between(at, now) > INITIALIZATION_GRACE
        ClaimState(if (late) R.string.kp_state_not_initialized else R.string.kp_state_initializing, at, late, why(conditions["Initialized"]), "Initialized")
      }
      status("Ready") == "False" -> ClaimState(R.string.state_not_ready, since("Ready"), false, why(conditions["Ready"]), null)
      else -> ClaimState(R.string.state_ready, since("Ready"), false, null, null)
    }
  }

  /** A NodeClaim as a row of its NodePool: its instance and node in a line, a glyph for its state, amber while it is replaced. */
  private fun claimEntry(claim: JsonObject, now: Instant): Entry {
    val name = claim.at("metadata", "name")?.text().orEmpty()
    val state = claimState(claim, now)
    val labels = claim.at("metadata", "labels")
    val node = claim.at("status", "nodeName")?.text()
    val drifted = condition(claim, "Drifted") == "True"
    val facts =
      listOfNotNull(
        labels?.at(INSTANCE_TYPE)?.text()?.let(::raw),
        labels?.at(CAPACITY_TYPE)?.text()?.let(::raw),
        labels?.at(ZONE)?.text()?.let(::raw),
        node?.let { txt(R.string.kp_on_node, it) },
      )
    val said = if (state.word == R.string.state_ready) (if (drifted) txt(R.string.kp_drifted) else null) else state.said
    return Entry(
      name,
      (listOfNotNull(said) + facts).joined(" · "),
      ok = when {
        state.failing -> false
        state.word == R.string.state_ready -> true
        else -> null
      },
      target = Ref("NodeClaim", null, name, GROUP),
      look = !state.failing && (drifted || state.word == R.string.kp_state_disrupting),
    )
  }

  /**
   * The page of a NodeClaim: where it stands (launched, registered, initialized), its instance,
   * capacity type and zone, its node, its age and when it expires, and whether Karpenter means
   * to replace it (drifted, consolidatable, being disrupted).
   */
  fun nodeClaim(claim: JsonObject, now: Instant = Instant.now()): KindPage {
    val labels = claim.at("metadata", "labels")
    val status = claim.at("status")
    val spec = claim.at("spec")
    val state = claimState(claim, now)
    val created = time(claim.at("metadata", "creationTimestamp"))
    val pool = labels?.at(NODEPOOL_LABEL)?.text()
    val node = status?.at("nodeName")?.text()?.ifEmpty { null }
    val expireAfter = spec?.at("expireAfter")?.text() ?: "720h"
    val expires = if (expireAfter == "Never") null else goDuration(expireAfter)?.let { d -> created?.plus(d) }
    val stats =
      listOfNotNull(
        labels?.at(INSTANCE_TYPE)?.text()?.let { stat(it, R.string.stat_instance_type) },
        labels?.at(CAPACITY_TYPE)?.text()?.let { stat(it, R.string.stat_capacity_type) },
        labels?.at(ZONE)?.text()?.let { stat(it, R.string.stat_zone) },
        created?.let { stat(ObjectFacts.age(Duration.between(it, now)), R.string.stat_age) },
      )
    val conditions = claim.list("status", "conditions").associateBy { it.at("type")?.text() }
    fun flagged(type: String, label: Int, words: Int): Pair<Txt, Txt>? =
      conditions[type]?.takeIf { it.at("status")?.text() == "True" }?.let { c ->
        // A reason that repeats the type (Consolidatable) says nothing more.
        val said = why(c)?.takeIf { it != type }?.let(::raw)
        row(label, listOfNotNull(txt(words), time(c.at("lastTransitionTime"))?.let { txt(R.string.intg_since, ObjectFacts.ago(it, now)) }, said).joined(" · "))
      }
    val rows =
      listOfNotNull(
        expires?.let { e -> row(R.string.label_expires, if (e.isAfter(now)) txt(R.string.kp_expires_in, ObjectFacts.age(Duration.between(now, e)), expireAfter) else txt(R.string.kp_expired, ObjectFacts.ago(e, now))) }
          ?: row(R.string.label_expires, txt(R.string.word_never)),
        flagged("Drifted", R.string.label_drifted, R.string.kp_drifted_words),
        flagged("Consolidatable", R.string.label_consolidatable, R.string.kp_consolidatable_words),
        conditions["DisruptionReason"]?.takeIf { it.at("status")?.text() == "True" }?.let { row(R.string.label_disruption, it.at("reason")?.text().orEmpty()) },
        status?.at("capacity")?.let { c -> resources(c)?.let { row(R.string.label_capacity, it) } },
        status?.at("allocatable")?.let { c -> resources(c)?.let { row(R.string.label_allocatable, it) } },
        spec?.at("resources", "requests")?.let { c -> resources(c)?.let { row(R.string.label_requested_for_pods, it) } },
        status?.at("providerID")?.text()?.let { row(R.string.label_provider_id, it) },
        status?.at("imageID")?.text()?.let { row(R.string.label_image, it) },
        spec?.at("terminationGracePeriod")?.text()?.let { row(R.string.label_drain_limit, it) },
      ) + taints(spec.list("taints"), R.string.label_taint) + taints(spec.list("startupTaints"), R.string.label_startup_taint)
    val links =
      listOfNotNull(
        pool?.let { txt(R.string.link_node_pool) to Ref("NodePool", null, it, GROUP) },
        node?.let { txt(R.string.link_node) to Ref("Node", null, it) },
        nodeClassRef(spec?.at("nodeClassRef"))?.let { txt(R.string.link_node_class) to it },
      )
    val problem =
      if (!state.failing) null
      else
        when (state.stage) {
          "Launched" -> txt(R.string.kp_launch_failed, state.message ?: "")
          "Registered" -> txt(R.string.kp_not_registered, ObjectFacts.age(Duration.between(state.since ?: now, now)), state.message ?: "")
          else -> txt(R.string.kp_not_initialized, ObjectFacts.age(Duration.between(state.since ?: now, now)), state.message ?: "")
        }
    return KindPage(stats, rows, headline = state.said, problem = problem, links = links, health = PageHealth.WARN.takeIf { state.word == R.string.kp_state_disrupting })
  }

  /** CPU, memory and pods of a resource list, in a line. */
  private fun resources(list: JsonElement): Txt? {
    val parts =
      listOfNotNull(
        list.at("cpu")?.text()?.let { KindPages.cores(it) },
        list.at("memory")?.text()?.let { raw(KindPages.bytes(it)) },
        list.at("pods")?.text()?.let { plural(R.plurals.kp_pods, it.toIntOrNull() ?: 2, it) },
      )
    return parts.takeIf { it.isNotEmpty() }?.joined(" · ")
  }

  /** The NodeClaim of the node [node] among [claims]: the one that names it, else the one with its provider id. */
  fun claimOf(node: JsonObject, claims: List<JsonObject>): JsonObject? {
    val name = node.at("metadata", "name")?.text() ?: return null
    val provider = node.at("spec", "providerID")?.text()
    return claims.firstOrNull { it.at("status", "nodeName")?.text() == name } ?: provider?.let { p -> claims.firstOrNull { it.at("status", "providerID")?.text() == p } }
  }

  // NodeClasses of the providers

  /** An EC2NodeClass or an AKSNodeClass: whether it is ready, and what it launches with. */
  fun nodeClass(group: String, obj: JsonObject): KindPage {
    val spec = obj.at("spec")
    val status = obj.at("status")
    val conditions = obj.list("status", "conditions")
    val ready = conditions.firstOrNull { it.at("type")?.text() == "Ready" }
    val unmet = conditions.firstOrNull { it.at("type")?.text() != "Ready" && it.at("status")?.text() == "False" } ?: ready?.takeIf { it.at("status")?.text() == "False" }
    val ok = ready?.at("status")?.text() == "True"
    val rows: List<Pair<Txt, Txt>>
    val entries: List<Entry>
    val listTitle: Txt?
    if (group == AWS) {
      rows =
        listOfNotNull(
          spec?.at("amiFamily")?.text()?.let { row(R.string.label_image_family, it) },
          spec.list("amiSelectorTerms").mapNotNull { t -> t.at("alias")?.text() ?: t.at("id")?.text() ?: t.at("name")?.text() ?: t.at("ssmParameter")?.text() }.takeIf { it.isNotEmpty() }?.let { row(R.string.label_images, it.joinToString()) },
          (spec?.at("role")?.text() ?: status?.at("instanceProfile")?.text() ?: spec?.at("instanceProfile")?.text())?.let { row(R.string.label_role, it) },
          obj.list("status", "subnets").mapNotNull { s -> s.at("id")?.text()?.let { id -> s.at("zone")?.text()?.let { "$id ($it)" } ?: id } }.takeIf { it.isNotEmpty() }?.let { row(R.string.label_subnets, it.joinToString("\n")) },
          obj.list("status", "securityGroups").mapNotNull { g -> g.at("id")?.text()?.let { id -> g.at("name")?.text()?.let { "$id ($it)" } ?: id } }.takeIf { it.isNotEmpty() }?.let { row(R.string.label_security_groups, it.joinToString("\n")) },
        )
      listTitle = txt(R.string.list_images)
      entries = obj.list("status", "amis").mapNotNull { a -> a.at("id")?.text()?.let { id -> Entry(id, listOfNotNull(a.at("name")?.text()?.let(::raw), if (a.at("deprecated")?.text() == "true") txt(R.string.kp_image_deprecated) else null).joined(" · ")) } }
    } else {
      rows =
        listOfNotNull(
          spec?.at("imageFamily")?.text()?.let { row(R.string.label_image_family, it) },
          (status?.at("kubernetesVersion")?.text() ?: spec?.at("versions", "kubernetesVersion")?.text())?.let { row(R.string.label_kubernetes_version, it) },
          spec?.at("osDiskSizeGB")?.text()?.let { row(R.string.label_os_disk, "$it GB") },
          spec?.at("vnetSubnetID")?.text()?.let { row(R.string.label_subnets, it) },
          spec?.at("maxPods")?.text()?.let { row(R.string.label_max_pods, it) },
        )
      listTitle = txt(R.string.list_images)
      entries = obj.list("status", "images").mapNotNull { i -> i.at("id")?.text()?.let { Entry(it.substringAfterLast("/images/").ifEmpty { it }) } }
    }
    return KindPage(
      listOf(stat(txt(if (ok) R.string.state_ready else R.string.state_not_ready), R.string.stat_status, !ok)),
      rows,
      listTitle,
      entries,
      headline = txt(if (ok) R.string.state_ready else if (ready == null) R.string.state_pending else R.string.state_not_ready),
      problem = if (ok) null else unmet?.let { c -> raw(listOfNotNull(c.at("type")?.text(), why(c)).joinToString(": ")) },
    )
  }

  // What Now reads

  /**
   * What Now reads of Karpenter: its [items], and for its tile the [pools] and how many of them
   * can launch ([poolsOk]: Ready and under their limits). [states] says in a word why each other
   * pool cannot, by its name: what its row in Search says after the name.
   */
  data class Read(val items: List<AttentionItem>, val pools: Int, val poolsOk: Int, val states: Map<String, Txt>)

  /** The [Read] of the NodePools and NodeClaims of a list answer each. */
  fun read(pools: List<JsonObject>, claims: List<JsonObject>, now: Instant): Read {
    val states =
      pools
        .mapNotNull { p ->
          val name = p.at("metadata", "name")?.text() ?: return@mapNotNull null
          when {
            poolBlocked(p) != null -> name to txt(R.string.state_not_ready)
            atLimits(p).isNotEmpty() -> name to txt(R.string.kp_state_at_limit)
            else -> null
          }
        }
        .toMap()
    return Read(poolItems(pools) + claimItems(claims, now), pools.size, pools.size - states.size, states)
  }

  /**
   * The NodePools [items] (Now's list) flag: a pool at its limits or blocked while pods wait, and
   * the pool of a stuck NodeClaim. The tile opens the one pool when there is exactly one.
   */
  fun flagged(items: List<AttentionItem>): Set<String> =
    items.mapNotNullTo(sortedSetOf()) {
      when (it) {
        is AttentionItem.NodePool -> it.name
        is AttentionItem.NodeClaim -> it.nodePool
        else -> null
      }
    }

  /**
   * The NodePools of a list answer at their limits or unable to launch, as items of Now. Each
   * stands only while pods wait for a node ([Attention.listed] drops them otherwise): a pool at its
   * limits with nothing waiting is working as planned.
   */
  fun poolItems(pools: List<JsonObject>): List<AttentionItem.NodePool> =
    pools
      .mapNotNull { p ->
        val name = p.at("metadata", "name")?.text() ?: return@mapNotNull null
        val full = atLimits(p).map { "${it.resource} ${it.used}/${it.hard}" }
        val blocked = poolBlocked(p)
        if (full.isEmpty() && blocked == null) null else AttentionItem.NodePool(name, full, blocked)
      }
      .sortedBy { it.name }

  /** The NodeClaims of a list answer stuck before they are ready: that fail to launch, whose node does not join or does not finish starting. */
  fun claimItems(claims: List<JsonObject>, now: Instant): List<AttentionItem.NodeClaim> =
    claims
      .mapNotNull { c ->
        val state = claimState(c, now)
        if (!state.failing || c.at("metadata", "deletionTimestamp") != null) return@mapNotNull null
        AttentionItem.NodeClaim(c.at("metadata", "name")?.text().orEmpty(), c.at("metadata", "labels", NODEPOOL_LABEL)?.text(), state.stage.orEmpty(), state.message, state.since?.toString())
      }
      .sortedWith(compareBy({ it.since }, { it.name }))

  /** A Go duration (`720h`, `1h30m`, `90s`), as Karpenter writes its durations; null for `Never` or what does not read. */
  fun goDuration(text: String?): Duration? {
    if (text.isNullOrBlank()) return null
    val parts = GO_DURATION.findAll(text).toList()
    if (parts.isEmpty() || parts.joinToString("") { it.value } != text) return null
    return parts.fold(Duration.ZERO) { total, p ->
      val n = p.groupValues[1].toDouble()
      total +
        when (p.groupValues[2]) {
          "h" -> Duration.ofSeconds((n * 3600).toLong())
          "m" -> Duration.ofSeconds((n * 60).toLong())
          "s" -> Duration.ofMillis((n * 1000).toLong())
          else -> Duration.ofMillis(n.toLong())
        }
    }
  }

  private val GO_DURATION = Regex("(\\d+(?:\\.\\d+)?)(h|ms|m|s)")

  // Reading JSON

  private fun condition(obj: JsonObject, type: String): String? = obj.list("status", "conditions").firstOrNull { it.at("type")?.text() == type }?.at("status")?.text()

  private fun time(e: JsonElement?): Instant? = e?.text()?.let { runCatching { Instant.parse(it) }.getOrNull() }

  /** A condition's reason and message, as one line. */
  private fun why(condition: JsonElement?): String? = listOfNotNull(condition?.at("reason")?.text(), condition?.at("message")?.text()).filter { it.isNotEmpty() }.joinToString(": ").ifEmpty { null }

  private fun JsonElement?.list(vararg keys: String): List<JsonElement> = (this?.at(*keys) as? JsonArray).orEmpty()

  private fun JsonElement.at(vararg keys: String): JsonElement? {
    var current: JsonElement = this
    for (k in keys) current = (current as? JsonObject)?.get(k) ?: return null
    return current
  }

  private fun JsonElement.text(): String? = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
}
