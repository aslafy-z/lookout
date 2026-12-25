package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.data.FailureKind
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.page.PageHealth
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** What a policy page needs of a pod: where it is, its labels, its service account and its named ports. */
data class PodInfo(val namespace: String, val name: String, val labels: Map<String, String>, val serviceAccount: String?, val ports: Map<String, List<Int>>) {
  companion object {
    /** The pods of a list answer (`/api/v1/pods` or a namespace's). */
    fun of(list: JsonObject?): List<PodInfo> = (list?.get("items") as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let(::one) }

    fun one(p: JsonObject): PodInfo? {
      val meta = p["metadata"] as? JsonObject ?: return null
      val spec = p["spec"] as? JsonObject
      val ports = HashMap<String, MutableList<Int>>()
      (spec?.get("containers") as? JsonArray).orEmpty().forEach { c ->
        ((c as? JsonObject)?.get("ports") as? JsonArray).orEmpty().forEach { port ->
          val o = port as? JsonObject ?: return@forEach
          val name = o.str("name") ?: return@forEach
          val number = o.str("containerPort")?.toIntOrNull() ?: return@forEach
          ports.getOrPut(name) { mutableListOf() }.let { if (number !in it) it += number }
        }
      }
      return PodInfo(
        meta.str("namespace") ?: return null,
        meta.str("name") ?: return null,
        (meta["labels"] as? JsonObject).orEmpty().mapValues { (it.value as? JsonPrimitive)?.contentOrNull.orEmpty() },
        spec?.str("serviceAccountName"),
        ports,
      )
    }

    private fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull
  }
}

/** A policy that picks a pod, as the pod's page lists it, and what it makes of each direction. */
data class PodPolicy(val policy: Policy, val ingress: Stance, val egress: Stance)

/**
 * The policies that pick one pod: [policies], and what they make of its traffic together. A
 * direction no policy isolates is open; one they isolate without any rule that lets traffic
 * through is closed; otherwise only what their rules allow passes. Most network plugins apply none
 * of them to a pod on the network of its machine ([onHost]).
 */
data class PodPolicies(val policies: List<PodPolicy>, val onHost: Boolean = false) {
  fun stance(direction: TrafficDirection): Stance {
    val isolating = policies.map { if (direction == TrafficDirection.INGRESS) it.ingress else it.egress }.filter { it != Stance.OPEN }
    return when {
      isolating.isEmpty() -> Stance.OPEN
      isolating.all { it == Stance.CLOSED } -> Stance.CLOSED
      else -> Stance.RESTRICTED
    }
  }
}

/** The designed page of a network policy of any family, and the row of the policies of a pod. */
object NetworkPolicyPages {

  /** The labels of each namespace, by name, from a list of namespaces. */
  fun namespaceLabels(list: JsonObject?): Map<String, Map<String, String>> =
    (list?.get("items") as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.associate { n ->
      val meta = n["metadata"] as? JsonObject
      ((meta?.get("name") as? JsonPrimitive)?.contentOrNull.orEmpty()) to (meta?.get("labels") as? JsonObject).orEmpty().mapValues { (it.value as? JsonPrimitive)?.contentOrNull.orEmpty() }
    }

  /** The pods of [pods] that [policy] picks; one it may pick but cannot be told is left out. */
  fun selected(policy: Policy, pods: List<PodInfo>, namespaces: Map<String, Map<String, String>>): List<PodInfo> =
    pods.filter { p -> policy.selects(p.namespace, p.labels, namespaces[p.namespace].orEmpty(), p.serviceAccount) == true }.sortedWith(compareBy({ it.namespace }, { it.name }))

  /**
   * Whether the page needs every pod of the cluster, not only those of the policy's namespace:
   * it picks or reaches pods of other namespaces.
   */
  fun needsAllPods(policy: Policy): Boolean =
    policy.namespace == null || policy.specs.any { s -> s.scope !is PolicyNamespaces.Own } || policy.rules.any { r -> r.peers.any { it is PolicyPeer.Pods && it.namespaces !is PolicyNamespaces.Own } }

  /** Whether the page needs the labels of namespaces: a selection or a peer picks namespaces by label. */
  fun needsNamespaces(policy: Policy): Boolean = policy.family != PolicyFamily.KUBERNETES || needsAllPods(policy)

  /**
   * The page of [policy]: what it makes of incoming and outgoing traffic as the headline, the
   * pods it picks among [read] (each namespace's labels in [namespaces]; a failure when the pods
   * could not be read, told in place of the list), and each rule in words, one line per peer. A
   * named port of an incoming rule is read on the picked pods.
   */
  fun page(policy: Policy, read: Result<List<PodInfo>>, namespaces: Map<String, Map<String, String>>): KindPage {
    val pods = read.getOrNull().orEmpty()
    val picked = selected(policy, pods, namespaces)
    val named = HashMap<String, MutableSet<Int>>()
    picked.forEach { p -> p.ports.forEach { (k, v) -> named.getOrPut(k) { LinkedHashSet() }.addAll(v) } }
    val ingress = policy.rules.filter { it.direction == TrafficDirection.INGRESS }
    val egress = policy.rules.filter { it.direction == TrafficDirection.EGRESS }
    val spec = policy.specs.singleOrNull()
    val stats =
      listOfNotNull(
        read.getOrNull()?.let { countStat(picked.size, R.plurals.stat_pods_selected) },
        countStat(ingress.size, R.plurals.stat_incoming_rules),
        countStat(egress.size, R.plurals.stat_outgoing_rules),
        policy.order?.let { stat(it, R.string.stat_order) },
      )
    val rows =
      listOfNotNull(
        spec?.let { row(R.string.label_selects, selection(it)) },
        spec?.scope?.takeIf { policy.namespace == null }?.let { row(R.string.label_namespaces, scopeText(it)) },
        policy.tier?.takeIf { it != "default" }?.let { row(R.string.label_tier, it) },
      ) + policy.specs.mapNotNull { s -> s.description?.let { row(R.string.label_description, it) } }
    val links = LinkedHashMap<Ref, Txt>()
    fun lines(rules: List<PolicyRule>, ports: Map<String, Set<Int>>) =
      rules.flatMap { r ->
        (r.peers.ifEmpty { listOf(null) }).map { peer ->
          val matched = (peer as? PolicyPeer.Pods)?.let { p -> pods.filter { reaches(p, it, policy.family, namespaces) } }
          val target = target(peer, matched)
          peerLinks(peer).forEach { links.putIfAbsent(it, txt(R.string.link_ns)) }
          Entry(
            portsTitle(r.ports, ports),
            sentence(r, peer, policy.family),
            target = target,
            facts = l7(r.l7) + listOfNotNull(matched?.takeIf { target == null && it.isNotEmpty() }?.let { row(R.string.label_matches, names(it, policy.namespace)) }),
          )
        }
      }
    val lists =
      listOfNotNull(
        EntryList("incoming", txt(R.string.list_incoming), lines(ingress, named), empty = txt(R.string.netpol_no_incoming_rule)).takeIf { TrafficDirection.INGRESS in policy.governs || ingress.isNotEmpty() },
        EntryList("outgoing", txt(R.string.list_outgoing), lines(egress, emptyMap()), empty = txt(R.string.netpol_no_outgoing_rule)).takeIf { TrafficDirection.EGRESS in policy.governs || egress.isNotEmpty() },
      )
    return KindPage(
      stats,
      rows,
      txt(R.string.list_selected_pods),
      picked.map { Entry(it.name, if (policy.namespace == null) raw(it.namespace) else null, target = Ref("Pod", it.namespace, it.name)) },
      headline = headline(policy),
      problem = policy.refused?.ifEmpty { null }?.let(::raw),
      health = PageHealth.WARN.takeIf { policy.refused != null },
      links = links.map { (ref, label) -> label to ref },
      search = search(policy),
      lists = lists,
      empty = txt(R.string.netpol_selects_no_pod).takeIf { read.isSuccess },
      failed = read.exceptionOrNull()?.let { refusal(policy, ReadFailure.of(it)) },
    )
  }

  /**
   * [failure], the read of the pods of [policy]'s page, worded as the object pages word pods the
   * credentials may not list (`object_pods_not_allowed`), the namespace or the cluster as it read.
   */
  private fun refusal(policy: Policy, failure: ReadFailure): ReadFailure {
    if (failure.kind != FailureKind.FORBIDDEN) return failure
    val namespace = policy.namespace?.takeIf { !needsAllPods(policy) }
    return failure.copy(sentence = if (namespace != null) txt(R.string.object_pods_not_allowed, namespace) else txt(R.string.netpol_pods_not_allowed_cluster))
  }

  /** What [policy] makes of incoming and outgoing traffic, in a few words. */
  fun headline(policy: Policy): Txt {
    if (policy.refused != null) return txt(R.string.netpol_refused)
    val parts =
      listOfNotNull(
        when (policy.stance(TrafficDirection.INGRESS)) {
          Stance.CLOSED -> txt(R.string.netpol_in_closed)
          Stance.RESTRICTED -> txt(R.string.netpol_in_restricted)
          Stance.OPEN -> null
        },
        when (policy.stance(TrafficDirection.EGRESS)) {
          Stance.CLOSED -> txt(R.string.netpol_out_closed)
          Stance.RESTRICTED -> txt(R.string.netpol_out_restricted)
          Stance.OPEN -> null
        },
      )
    return if (parts.isEmpty()) txt(R.string.netpol_isolates_nothing) else parts.joined(" · ")
  }

  /** The policies of [policies] that pick the pod [pod], in its namespace labelled [nsLabels]. */
  fun forPod(policies: List<Policy>, pod: PodInfo, nsLabels: Map<String, String>): PodPolicies =
    PodPolicies(
      policies
        .filter { it.selects(pod.namespace, pod.labels, nsLabels, pod.serviceAccount) == true }
        .sortedWith(compareBy({ it.family }, { it.namespace == null }, { it.name }))
        .map { PodPolicy(it, it.stance(TrafficDirection.INGRESS), it.stance(TrafficDirection.EGRESS)) }
    )

  /** The rows of a pod's page for [p]: what each direction becomes, in one when it is the same, then each policy, opening its page. The line of the only one says it all; with one that Cilium refused, whose former version may hold, their sum cannot be told. */
  fun podRows(p: PodPolicies): Pair<List<Pair<Txt, Txt>>, List<Entry>> {
    fun said(s: Stance) =
      when (s) {
        Stance.CLOSED -> txt(R.string.netpol_pod_closed)
        Stance.RESTRICTED -> txt(R.string.netpol_pod_restricted)
        Stance.OPEN -> txt(R.string.netpol_pod_open)
      }
    val incoming = p.stance(TrafficDirection.INGRESS)
    val outgoing = p.stance(TrafficDirection.EGRESS)
    val refused = p.policies.map { it.policy }.filter { it.refused != null }
    val rows =
      when {
        p.onHost && p.policies.isNotEmpty() -> listOf(row(R.string.label_both_ways, txt(R.string.netpol_pod_on_host)))
        p.policies.size < 2 -> emptyList()
        refused.isNotEmpty() -> listOf(row(R.string.label_both_ways, txt(R.string.netpath_refused, refused.joinToString(", ") { it.name })))
        incoming == outgoing -> listOf(row(R.string.label_both_ways, said(incoming)))
        else -> listOf(row(R.string.label_incoming, said(incoming)), row(R.string.label_outgoing, said(outgoing)))
      }
    val entries = p.policies.map { pp -> Entry(listOfNotNull(pp.policy.namespace, pp.policy.name).joinToString("/"), txt(R.string.netpol_policy_line, pp.policy.kind, headline(pp.policy)), target = Ref(pp.policy.kind, pp.policy.namespace, pp.policy.name, pp.policy.group)) }
    return rows to entries
  }

  /**
   * The list of a namespace's page for [policies], those of the namespace: one row per policy,
   * Kubernetes, then Cilium, then Calico, by name, with what it makes of the traffic, opening its
   * page. Null when the namespace has none.
   */
  fun namespaceList(policies: List<Policy>): EntryList? =
    policies.takeIf { it.isNotEmpty() }?.let { list ->
      EntryList(
        key = "policies",
        title = txt(R.string.list_network_policies),
        entries = list.sortedWith(compareBy({ it.family }, { it.name })).map { p -> Entry(p.name, txt(R.string.netpol_policy_line, p.kind, headline(p)), target = Ref(p.kind, p.namespace, p.name, p.group)) },
      )
    }

  private fun selection(s: PolicySpec): Txt =
    when {
      s.nodes -> txt(R.string.netpol_nodes, NetworkPolicies.text(s.selects))
      s.selects.all -> txt(R.string.netpol_every_pod)
      else -> raw(NetworkPolicies.text(s.selects))
    }

  private fun scopeText(n: PolicyNamespaces): Txt =
    when (n) {
      is PolicyNamespaces.Own -> raw(n.name)
      is PolicyNamespaces.Named -> raw(n.name)
      is PolicyNamespaces.Matching -> raw(NetworkPolicies.text(n.selector))
      PolicyNamespaces.Any -> txt(R.string.netpol_every_namespace)
    }

  /** The Search query that lists the pods a policy picks, where Search can say it: one namespace, labels equal to values. */
  private fun search(policy: Policy): String? {
    val s = policy.specs.singleOrNull()?.takeIf { !it.nodes } ?: return null
    val sel = s.selects as? PolicySelector.Match ?: return null
    if (sel.requirements.any { it.op != SelectorOp.IN || it.values.size != 1 || it.key.startsWith("io.") || it.key.startsWith("projectcalico.org/") || it.key.startsWith("pcns.") || ' ' in it.values[0] }) return null
    val ns =
      when (val scope = s.scope) {
        is PolicyNamespaces.Own -> "ns:" + scope.name
        is PolicyNamespaces.Named -> "ns:" + scope.name
        PolicyNamespaces.Any -> null
        is PolicyNamespaces.Matching -> return null
      }
    return (listOfNotNull("kind:pod", ns) + sel.requirements.map { "${it.key}=${it.values[0]}" }).joinToString(" ", postfix = " ")
  }

  /** Whether [pod] is among what the peer [p] picks. */
  private fun reaches(p: PolicyPeer.Pods, pod: PodInfo, family: PolicyFamily, namespaces: Map<String, Map<String, String>>): Boolean {
    val nsLabels = namespaces[pod.namespace].orEmpty()
    return PolicyEndpoints.inScope(p.namespaces, pod.namespace, nsLabels) == true && p.pods.matches(PolicyEndpoints.labels(family, pod.namespace, pod.labels, nsLabels, pod.serviceAccount)) == true
  }

  /** The one object a peer names, opened from its line: a Service, the only pod it picks, or the namespace it picks whole. */
  private fun target(peer: PolicyPeer?, matched: List<PodInfo>?): Ref? =
    when (peer) {
      is PolicyPeer.Service -> peer.name?.let { Ref("Service", peer.namespace, it) }
      is PolicyPeer.Pods ->
        when {
          matched?.size == 1 -> matched.single().let { Ref("Pod", it.namespace, it.name) }
          peer.pods.all && peer.namespaces is PolicyNamespaces.Named -> Ref("Namespace", null, peer.namespaces.name)
          else -> null
        }
      else -> null
    }

  /** The namespaces a peer names, as links of the page. */
  private fun peerLinks(peer: PolicyPeer?): List<Ref> =
    when (peer) {
      is PolicyPeer.Pods -> (peer.namespaces as? PolicyNamespaces.Named)?.let { listOf(Ref("Namespace", null, it.name)) }.orEmpty()
      is PolicyPeer.Service -> peer.namespace?.let { listOf(Ref("Namespace", null, it)) }.orEmpty()
      else -> emptyList()
    }

  private fun names(pods: List<PodInfo>, ns: String?): Txt {
    val shown = pods.take(NAMES).joinToString(", ") { if (ns == it.namespace) it.name else "${it.namespace}/${it.name}" }
    return if (pods.size > NAMES) txt(R.string.netpol_and_more, shown, pods.size - NAMES) else raw(shown)
  }

  private const val NAMES = 3

  /** The ports of a rule as the title of its lines: `TCP 8080`, a name with the number it stands for, `*` for all. */
  private fun portsTitle(ports: List<PolicyPort>, named: Map<String, Set<Int>>): String =
    if (ports.isEmpty()) "*"
    else
      ports.joinToString(", ") { p ->
        val number = p.port?.let { n -> if (n.toIntOrNull() == null && !n.startsWith("type")) named[n]?.takeIf { it.isNotEmpty() }?.let { "$n (${it.joinToString("/")})" } ?: n else n }
        val range = p.endPort?.let { "-$it" }.orEmpty()
        listOfNotNull(p.protocol ?: if (number == null) "*" else null, number?.plus(range)).joinToString(" ")
      }

  /** The line under the ports of a rule: with whom, and what it does when that is not to let it through. */
  private fun sentence(r: PolicyRule, peer: PolicyPeer?, family: PolicyFamily): Txt {
    val who = peer?.let { peerText(it, family) } ?: txt(R.string.netpol_anywhere)
    val from = r.direction == TrafficDirection.INGRESS
    val id =
      when (r.action) {
        PolicyAction.ALLOW -> if (from) R.string.netpol_allows_from else R.string.netpol_allows_to
        PolicyAction.DENY -> if (from) R.string.netpol_denies_from else R.string.netpol_denies_to
        PolicyAction.LOG -> if (from) R.string.netpol_logs_from else R.string.netpol_logs_to
        PolicyAction.PASS -> if (from) R.string.netpol_passes_from else R.string.netpol_passes_to
      }
    val line = txt(id, who)
    return if (r.ports.all { it.port == null && it.protocol == null }) txt(R.string.netpol_any_port, line) else line
  }

  /** The other end of a rule in words, its names and addresses as data. */
  fun peerText(p: PolicyPeer, family: PolicyFamily): Txt =
    when (p) {
      is PolicyPeer.Pods -> {
        val sel = NetworkPolicies.text(p.pods)
        when (val n = p.namespaces) {
          is PolicyNamespaces.Own -> if (p.pods.all) txt(R.string.netpol_all_pods_in, n.name) else txt(R.string.netpol_pods_in, sel, n.name)
          is PolicyNamespaces.Named -> if (p.pods.all) txt(R.string.netpol_all_pods_in, n.name) else txt(R.string.netpol_pods_in, sel, n.name)
          is PolicyNamespaces.Matching -> if (p.pods.all) txt(R.string.netpol_all_pods_in_matching, NetworkPolicies.text(n.selector)) else txt(R.string.netpol_pods_in_matching, sel, NetworkPolicies.text(n.selector))
          PolicyNamespaces.Any -> if (p.pods.all) txt(R.string.netpol_all_pods) else txt(R.string.netpol_pods_anywhere, sel)
        }
      }
      is PolicyPeer.Cidr -> if (p.except.isEmpty()) raw(p.cidr) else txt(R.string.netpol_cidr_except, p.cidr, p.except.joinToString(", "))
      is PolicyPeer.Entity -> ENTITIES[p.name]?.let { txt(it, p.name) } ?: txt(R.string.netpol_entity, p.name)
      is PolicyPeer.Fqdn -> if (p.pattern) txt(R.string.netpol_fqdn_pattern, p.name) else raw(p.name)
      is PolicyPeer.Service ->
        when {
          p.name != null -> txt(R.string.netpol_service, listOfNotNull(p.namespace, p.name).joinToString("/"))
          else -> txt(R.string.netpol_services, NetworkPolicies.text(p.selector ?: PolicySelector.Match(emptyList())))
        }
      is PolicyPeer.Written -> raw(p.text)
    }

  /** Cilium's entities in words, the entity's own name kept after them. */
  private val ENTITIES =
    mapOf(
      "world" to R.string.netpol_entity_world,
      "cluster" to R.string.netpol_entity_cluster,
      "host" to R.string.netpol_entity_host,
      "remote-node" to R.string.netpol_entity_remote_node,
      "kube-apiserver" to R.string.netpol_entity_apiserver,
      "all" to R.string.netpol_entity_all,
    )

  private fun l7(rules: List<L7>): List<Pair<Txt, Txt>> =
    rules.map { r ->
      when (r) {
        is L7.Http -> raw("HTTP") to raw(listOfNotNull(r.method ?: "*", r.path ?: "/", r.host?.let { "host $it" }, r.headers.takeIf { it.isNotEmpty() }?.joinToString(", ")).joinToString(" "))
        is L7.Dns -> raw("DNS") to raw(r.pattern)
        is L7.Other -> raw(r.protocol) to raw(r.text)
      }
    }
}
