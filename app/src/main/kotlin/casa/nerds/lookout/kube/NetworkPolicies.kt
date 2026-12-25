package casa.nerds.lookout.kube

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * One model of a network policy for the three families Lookout reads: Kubernetes
 * NetworkPolicy, Cilium CiliumNetworkPolicy and CiliumClusterwideNetworkPolicy, Calico
 * NetworkPolicy and GlobalNetworkPolicy. Each reader maps what its family says onto it, so the
 * page and the pod's row tell all three the same way. Fields a reader does not know are left
 * alone, and a missing optional field reads as its default.
 */
object NetworkPolicies {
  const val KUBERNETES = "networking.k8s.io"
  const val CILIUM = "cilium.io"
  const val CALICO = "projectcalico.org"
  const val CALICO_CRD = "crd.projectcalico.org"

  /** The kinds Lookout reads as policies, by group. */
  private val KINDS =
    mapOf(
      KUBERNETES to setOf("NetworkPolicy"),
      CILIUM to setOf("CiliumNetworkPolicy", "CiliumClusterwideNetworkPolicy"),
      CALICO to setOf("NetworkPolicy", "GlobalNetworkPolicy"),
      CALICO_CRD to setOf("NetworkPolicy", "GlobalNetworkPolicy"),
    )

  /** The policies of the administrators of a cluster, which come before or after the others: their kinds, which Lookout does not read. */
  const val ADMIN = "policy.networking.k8s.io"
  val ADMIN_KINDS = listOf("ClusterNetworkPolicy", "AdminNetworkPolicy", "BaselineAdminNetworkPolicy")

  fun isPolicy(group: String, kind: String): Boolean = KINDS[group]?.contains(kind) == true

  /** The kinds of policy a pod's page asks for, by group. */
  val POD_KINDS: List<Pair<String, String>> =
    listOf(
      KUBERNETES to "NetworkPolicy",
      CILIUM to "CiliumNetworkPolicy",
      CILIUM to "CiliumClusterwideNetworkPolicy",
      CALICO to "NetworkPolicy",
      CALICO to "GlobalNetworkPolicy",
      CALICO_CRD to "NetworkPolicy",
      CALICO_CRD to "GlobalNetworkPolicy",
    )

  /** [obj], an object of [kind] in [group], as a policy; null for a kind that is none. */
  fun read(group: String, kind: String, obj: JsonObject): Policy? =
    when {
      !isPolicy(group, kind) -> null
      group == KUBERNETES -> kubernetes(obj)
      group == CILIUM -> cilium(obj, kind)
      else -> calico(obj, kind, group)
    }

  // Kubernetes

  private fun kubernetes(obj: JsonObject): Policy {
    val ns = obj.namespace()
    val spec = obj.at("spec")
    val ingress = spec.list("ingress")
    val egress = spec.list("egress")
    // Without policyTypes, a policy governs ingress, and egress when it has egress rules.
    val types = spec.list("policyTypes").mapNotNull { it.text() }
    val governs = if (types.isNotEmpty()) types.mapNotNull(::direction).toSet() else setOfNotNull(TrafficDirection.INGRESS, TrafficDirection.EGRESS.takeIf { egress.isNotEmpty() })
    fun rules(list: List<JsonElement>, d: TrafficDirection, peersKey: String) =
      list.map { r ->
        val peers = r.list(peersKey).mapNotNull { kubernetesPeer(it, ns) }
        PolicyRule(d, PolicyAction.ALLOW, peers, r.list("ports").map { p -> PolicyPort(p.at("protocol")?.text() ?: "TCP", p.at("port")?.text(), p.at("endPort")?.text()?.toIntOrNull()) })
      }
    val selects = labelSelector(spec?.at("podSelector")) ?: PolicySelector.Match(emptyList())
    return Policy(
      PolicyFamily.KUBERNETES,
      "NetworkPolicy",
      KUBERNETES,
      ns,
      obj.name(),
      listOf(PolicySpec(selects, PolicyNamespaces.Own(ns.orEmpty()), governs, rules(ingress, TrafficDirection.INGRESS, "from").takeIf { TrafficDirection.INGRESS in governs }.orEmpty() + rules(egress, TrafficDirection.EGRESS, "to").takeIf { TrafficDirection.EGRESS in governs }.orEmpty())),
    )
  }

  private fun kubernetesPeer(p: JsonElement, ns: String?): PolicyPeer? {
    p.at("ipBlock")?.let { b -> return PolicyPeer.Cidr(b.at("cidr")?.text() ?: return null, b.list("except").mapNotNull { it.text() }) }
    val pods = p.at("podSelector")
    val namespaces = p.at("namespaceSelector")
    if (pods == null && namespaces == null) return null
    val selector = labelSelector(pods) ?: PolicySelector.Match(emptyList())
    val scope = if (namespaces == null) PolicyNamespaces.Own(ns.orEmpty()) else namespacesOf(labelSelector(namespaces) ?: PolicySelector.Match(emptyList()), NAMESPACE_NAME)
    return PolicyPeer.Pods(selector, scope)
  }

  /** A Kubernetes label selector; null when absent, all when empty. */
  fun labelSelector(e: JsonElement?): PolicySelector? {
    val obj = e as? JsonObject ?: return null
    val labels = (obj["matchLabels"] as? JsonObject).orEmpty().map { (k, v) -> SelectorRequirement(k, SelectorOp.IN, listOf(v.text().orEmpty())) }
    val expressions =
      obj.list("matchExpressions").map { x ->
        val key = x.at("key")?.text() ?: return PolicySelector.Written(compact(obj))
        val values = x.list("values").mapNotNull { it.text() }
        when (x.at("operator")?.text()) {
          "In" -> SelectorRequirement(key, SelectorOp.IN, values)
          "NotIn" -> SelectorRequirement(key, SelectorOp.NOT_IN, values)
          "Exists" -> SelectorRequirement(key, SelectorOp.EXISTS)
          "DoesNotExist" -> SelectorRequirement(key, SelectorOp.NOT_EXISTS)
          else -> return PolicySelector.Written(compact(obj))
        }
      }
    return PolicySelector.Match(labels + expressions)
  }

  // Cilium

  private fun cilium(obj: JsonObject, kind: String): Policy {
    val ns = obj.namespace().takeIf { kind == "CiliumNetworkPolicy" }
    val specs = (listOfNotNull(obj.at("spec")) + obj.list("specs")).map { ciliumSpec(it, ns) }
    val valid = obj.list("status", "conditions").firstOrNull { it.at("type")?.text() == "Valid" }
    val refused = if (valid.at("status")?.text() == "False") valid.at("message")?.text().orEmpty() else null
    return Policy(PolicyFamily.CILIUM, kind, CILIUM, ns, obj.name(), specs, refused = refused)
  }

  private fun ciliumSpec(s: JsonElement, ns: String?): PolicySpec {
    // A rule with a nodeSelector applies to nodes, not to pods.
    val nodes = s.at("nodeSelector") != null
    val raw = labelSelector(s.at("endpointSelector")) ?: PolicySelector.Match(emptyList())
    val own = ns?.let { PolicyNamespaces.Own(it) } ?: PolicyNamespaces.Any
    val (selects, reached) = ciliumEndpoints(raw, own)
    // A namespaced policy selects in its own namespace whatever its selector says.
    val scope = if (ns != null) own else reached
    val sections = mapOf(TrafficDirection.INGRESS to listOf("ingress" to PolicyAction.ALLOW, "ingressDeny" to PolicyAction.DENY), TrafficDirection.EGRESS to listOf("egress" to PolicyAction.ALLOW, "egressDeny" to PolicyAction.DENY))
    val defaults = s.at("enableDefaultDeny")
    val governs =
      sections.filter { (d, keys) ->
        // A list with no rule in it turns no default deny on.
        val present = keys.any { (k, _) -> s.list(k).isNotEmpty() }
        val off = defaults?.at(if (d == TrafficDirection.INGRESS) "ingress" else "egress")?.text() == "false"
        present && !off
      }.keys
    val rules =
      sections.flatMap { (d, keys) ->
        keys.flatMap { (k, action) -> s.list(k).flatMap { ciliumRules(it, d, action, ns) } }
      }
    return PolicySpec(if (nodes) PolicySelector.Written(compact(s.at("nodeSelector")!!)) else selects, scope, governs, rules, nodes = nodes, description = s.at("description")?.text())
  }

  /**
   * What a Cilium endpoint selector picks: the pods, and their namespaces, taken from the labels Cilium gives each pod
   * for its namespace (its name, and its labels). A selector that asks nothing of the namespace, by no operator, reaches [default].
   */
  private fun ciliumEndpoints(sel: PolicySelector, default: PolicyNamespaces): Pair<PolicySelector, PolicyNamespaces> {
    if (sel !is PolicySelector.Match) return sel to default
    val reqs = sel.requirements.map { it.copy(key = ciliumKey(it.key)) }
    val names = reqs.filter { it.key == CILIUM_NAMESPACE }
    val labels = reqs.filter { it.key.startsWith(CILIUM_NAMESPACE_LABELS) }
    val pods = PolicySelector.Match(reqs - names.toSet() - labels.toSet())
    if (names.isEmpty() && labels.isEmpty()) return pods to default
    // Every pod has a namespace: that it exists asks nothing more, and is how "from every namespace" is written.
    val asked = names.filter { it.op != SelectorOp.EXISTS }.map { it.copy(key = NAMESPACE_NAME) } + labels.map { it.copy(key = it.key.removePrefix(CILIUM_NAMESPACE_LABELS)) }
    return pods to namespacesOf(PolicySelector.Match(asked), NAMESPACE_NAME)
  }

  /** [r] as one rule, or several when some of its lists of ports let some requests through only: each narrows its own ports. */
  private fun ciliumRules(r: JsonElement, d: TrafficDirection, action: PolicyAction, ns: String?): List<PolicyRule> {
    val from = d == TrafficDirection.INGRESS
    val pre = if (from) "from" else "to"
    val peers = mutableListOf<PolicyPeer>()
    r.list(pre + "Endpoints").forEach { e ->
      // A rule of a namespaced policy reaches its own namespace unless its selector says something of the namespace.
      val (pods, scope) = ciliumEndpoints(labelSelector(e) ?: PolicySelector.Match(emptyList()), ns?.let { PolicyNamespaces.Own(it) } ?: PolicyNamespaces.Any)
      peers += PolicyPeer.Pods(pods, scope)
    }
    r.list(pre + "CIDR").mapNotNull { it.text() }.forEach { peers += PolicyPeer.Cidr(it, emptyList()) }
    r.list(pre + "CIDRSet").forEach { c ->
      val cidr = c.at("cidr")?.text()
      peers += if (cidr != null) PolicyPeer.Cidr(cidr, c.list("except").mapNotNull { it.text() }) else PolicyPeer.Written(c.at("cidrGroupRef")?.text()?.let { "cidrGroupRef: $it" } ?: compact(c))
    }
    r.list(pre + "Entities").mapNotNull { it.text() }.forEach { peers += PolicyPeer.Entity(it) }
    r.list(pre + "Nodes").forEach { peers += PolicyPeer.Written("nodes " + text(labelSelector(it) ?: PolicySelector.Match(emptyList()))) }
    r.list(pre + "Groups").forEach { peers += PolicyPeer.Written(compact(it)) }
    r.list("toFQDNs").forEach { f -> (f.at("matchName")?.text()?.let { PolicyPeer.Fqdn(it, pattern = false) } ?: f.at("matchPattern")?.text()?.let { PolicyPeer.Fqdn(it, pattern = true) })?.let { peers += it } }
    r.list("toServices").forEach { s ->
      s.at("k8sService")?.let { k -> peers += PolicyPeer.Service(k.at("namespace")?.text() ?: ns, k.at("serviceName")?.text(), null) }
      s.at("k8sServiceSelector")?.let { k -> peers += PolicyPeer.Service(k.at("namespace")?.text() ?: ns, null, labelSelector(k.at("selector"))) }
    }
    val ports = mutableListOf<PolicyPort>()
    val narrowed = mutableListOf<PolicyRule>()
    r.list("toPorts").forEach { tp ->
      val l7 = mutableListOf<L7>()
      val of = tp.list("ports").map { p -> PolicyPort(p.at("protocol")?.text()?.takeIf { it != "ANY" }, p.at("port")?.text()?.takeIf { it != "0" }, p.at("endPort")?.text()?.toIntOrNull()) }
      val rules = tp.at("rules")
      rules.list("http").forEach { h -> l7 += L7.Http(h.at("method")?.text(), h.at("path")?.text(), h.at("host")?.text(), h.list("headers").mapNotNull { it.text() }) }
      rules.list("dns").forEach { n -> (n.at("matchName")?.text() ?: n.at("matchPattern")?.text())?.let { l7 += L7.Dns(it) } }
      (rules as? JsonObject)?.filterKeys { it != "http" && it != "dns" }?.forEach { (k, v) -> (v as? JsonArray)?.forEach { l7 += L7.Other(k, compact(it)) } }
      if (l7.isEmpty()) ports += of else narrowed += PolicyRule(d, action, peers, of, l7)
    }
    r.list("icmps").flatMap { it.list("fields") }.forEach { f -> ports += PolicyPort(if (f.at("family")?.text() == "IPv6") "ICMPv6" else "ICMP", f.at("type")?.text()?.let { "type $it" }, null) }
    // An empty rule allows nothing: it only turns the default deny on, which the spec already says.
    if (peers.isEmpty() && ports.isEmpty() && narrowed.isEmpty()) return emptyList()
    return if (ports.isEmpty() && narrowed.isNotEmpty()) narrowed else listOf(PolicyRule(d, action, peers, ports)) + narrowed
  }

  /** A label key of Cilium without its source (`k8s:app` is `app`); a reserved label keeps it. */
  private fun ciliumKey(key: String): String = if (key.startsWith("k8s:") || key.startsWith("any:")) key.substringAfter(':') else key

  const val CILIUM_NAMESPACE = "io.kubernetes.pod.namespace"
  const val CILIUM_NAMESPACE_LABELS = "io.cilium.k8s.namespace.labels."
  const val CILIUM_SERVICE_ACCOUNT = "io.cilium.k8s.policy.serviceaccount"

  /** The name Cilium gives the cluster of a pod, which is in its own configuration: nothing Lookout reads of a pod tells it. */
  const val CILIUM_CLUSTER = "io.cilium.k8s.policy.cluster"

  // Calico

  private fun calico(obj: JsonObject, kind: String, group: String): Policy {
    val global = kind == "GlobalNetworkPolicy"
    val ns = obj.namespace().takeIf { !global }
    val spec = obj.at("spec")
    val ingress = spec.list("ingress")
    val egress = spec.list("egress")
    val types = spec.list("types").mapNotNull { it.text() }
    // Without types, Calico governs the directions that have rules, and ingress when none has: unlike Kubernetes, egress
    // rules alone leave ingress open.
    val governs = if (types.isNotEmpty()) types.mapNotNull(::direction).toSet() else setOfNotNull(TrafficDirection.INGRESS.takeIf { ingress.isNotEmpty() || egress.isEmpty() }, TrafficDirection.EGRESS.takeIf { egress.isNotEmpty() })
    val selector = spec?.at("selector")?.text()?.let(CalicoSelectors::parse) ?: PolicySelector.Match(emptyList())
    val (selects, fromSelector) = calicoNamespaces(selector)
    val scope =
      when {
        ns != null -> PolicyNamespaces.Own(ns)
        fromSelector != null -> fromSelector
        else -> spec?.at("namespaceSelector")?.text()?.let { calicoNamespaceSelector(it) } ?: PolicyNamespaces.Any
      }
    val rules = ingress.map { calicoRule(it, TrafficDirection.INGRESS, ns, global) } + egress.map { calicoRule(it, TrafficDirection.EGRESS, ns, global) }
    return Policy(
      PolicyFamily.CALICO,
      kind,
      group,
      ns,
      obj.name(),
      listOf(PolicySpec(selects, scope, governs, rules.filter { it.direction in governs })),
      order = spec?.at("order")?.text(),
      tier = spec?.at("tier")?.text(),
    )
  }

  private fun calicoRule(r: JsonElement, d: TrafficDirection, ns: String?, global: Boolean): PolicyRule {
    val action =
      when (r.at("action")?.text()) {
        "Deny" -> PolicyAction.DENY
        "Log" -> PolicyAction.LOG
        "Pass" -> PolicyAction.PASS
        else -> PolicyAction.ALLOW
      }
    val peerSide = r.at(if (d == TrafficDirection.INGRESS) "source" else "destination")
    val dest = r.at("destination")
    val protocol = r.at("protocol")?.text()
    val peers = mutableListOf<PolicyPeer>()
    peerSide?.let { side ->
      side.list("nets").mapNotNull { it.text() }.forEach { peers += PolicyPeer.Cidr(it, emptyList()) }
      val nsSel = side.at("namespaceSelector")?.text()
      val sel = side.at("selector")?.text()
      if (sel != null || nsSel != null) {
        val (pods, fromSel) = calicoNamespaces(sel?.let(CalicoSelectors::parse) ?: PolicySelector.Match(emptyList()))
        val scope =
          when {
            nsSel != null -> calicoNamespaceSelector(nsSel)
            fromSel != null -> fromSel
            // A selector of a namespaced policy reaches its namespace; a global one's, every namespace.
            global || ns == null -> PolicyNamespaces.Any
            else -> PolicyNamespaces.Own(ns)
          }
        peers += if (scope == null) PolicyPeer.Written("namespaceSelector: $nsSel") else PolicyPeer.Pods(pods, scope)
      }
      side.at("serviceAccounts")?.let { sa -> peers += PolicyPeer.Written("serviceAccounts " + compact(sa)) }
      side.at("services")?.let { s -> peers += PolicyPeer.Service(s.at("namespace")?.text() ?: ns, s.at("name")?.text(), null) }
      side.list("notNets").mapNotNull { it.text() }.forEach { peers += PolicyPeer.Written("not $it") }
      side.at("notSelector")?.text()?.let { peers += PolicyPeer.Written("not $it") }
    }
    val ports = dest.list("ports").mapNotNull { p -> p.text()?.let { calicoPort(protocol, it) } }.toMutableList()
    if (ports.isEmpty() && protocol != null) ports += PolicyPort(protocol, null, null)
    r.at("icmp")?.let { i -> ports.removeAll { it.port == null }; ports += PolicyPort(protocol ?: "ICMP", listOfNotNull(i.at("type")?.text()?.let { "type $it" }, i.at("code")?.text()?.let { "code $it" }).joinToString(" ").ifEmpty { null }, null) }
    val l7 = r.at("http")?.let { h -> listOf(L7.Http(h.list("methods").mapNotNull { it.text() }.joinToString(",").ifEmpty { null }, h.list("paths").joinToString(", ") { p -> (p as? JsonObject)?.entries?.joinToString { (k, v) -> "$k ${v.text()}" }.orEmpty() }.ifEmpty { null }, null, emptyList())) }.orEmpty()
    return PolicyRule(d, action, peers, ports, l7)
  }

  /** A port of a Calico rule: a number, a range `8000:8100`, or a name. */
  private fun calicoPort(protocol: String?, text: String): PolicyPort {
    val (from, to) = if (':' in text) text.substringBefore(':') to text.substringAfter(':').toIntOrNull() else text to null
    return PolicyPort(protocol, from, to)
  }

  /** The namespace part of a Calico selector (`projectcalico.org/namespace`, `pcns.` labels) taken out of the rest. */
  private fun calicoNamespaces(sel: PolicySelector): Pair<PolicySelector, PolicyNamespaces?> {
    if (sel !is PolicySelector.Match) return sel to null
    val named = sel.requirements.firstOrNull { it.key == CALICO_NAMESPACE && it.op == SelectorOp.IN && it.values.size == 1 }
    val labels = sel.requirements.filter { it.key.startsWith(CALICO_NAMESPACE_LABELS) }.map { it.copy(key = it.key.removePrefix(CALICO_NAMESPACE_LABELS)) }
    val rest = sel.requirements.filter { it !== named && !it.key.startsWith(CALICO_NAMESPACE_LABELS) }
    val scope = named?.let { PolicyNamespaces.Named(it.values.single()) } ?: labels.takeIf { it.isNotEmpty() }?.let { namespacesOf(PolicySelector.Match(it), CALICO_NAMESPACE_NAME) }
    return PolicySelector.Match(rest) to scope
  }

  /** A Calico namespaceSelector; null for `global()`, which picks what no namespace holds. */
  private fun calicoNamespaceSelector(text: String): PolicyNamespaces? {
    if (text.trim() == "global()") return null
    return namespacesOf(CalicoSelectors.parse(text), CALICO_NAMESPACE_NAME)
  }

  const val CALICO_NAMESPACE = "projectcalico.org/namespace"
  const val CALICO_NAMESPACE_LABELS = "pcns."
  const val CALICO_SERVICE_ACCOUNT = "projectcalico.org/serviceaccount"
  private const val CALICO_NAMESPACE_NAME = "projectcalico.org/name"
  const val NAMESPACE_NAME = "kubernetes.io/metadata.name"

  /** A namespace selector that names one namespace by its name label is that namespace. */
  private fun namespacesOf(sel: PolicySelector, nameKey: String): PolicyNamespaces {
    if (sel is PolicySelector.Match) {
      if (sel.requirements.isEmpty()) return PolicyNamespaces.Any
      val only = sel.requirements.singleOrNull()
      if (only != null && (only.key == nameKey || only.key == NAMESPACE_NAME) && only.op == SelectorOp.IN && only.values.size == 1) return PolicyNamespaces.Named(only.values.single())
    }
    return PolicyNamespaces.Matching(sel)
  }

  // Shared

  private fun direction(type: String): TrafficDirection? =
    when (type) {
      "Ingress" -> TrafficDirection.INGRESS
      "Egress" -> TrafficDirection.EGRESS
      else -> null
    }

  /** A selector in the words of kubectl: `app=web,tier in (a,b),debug,!canary`. Empty for one that picks all. */
  fun text(sel: PolicySelector): String =
    when (sel) {
      is PolicySelector.Written -> sel.text
      is PolicySelector.Match ->
        sel.requirements.joinToString(",") { r ->
          when (r.op) {
            SelectorOp.IN -> if (r.values.size == 1) "${r.key}=${r.values[0]}" else "${r.key} in (${r.values.joinToString(",")})"
            SelectorOp.NOT_IN -> if (r.values.size == 1) "${r.key}!=${r.values[0]}" else "${r.key} notin (${r.values.joinToString(",")})"
            SelectorOp.EXISTS -> r.key
            SelectorOp.NOT_EXISTS -> "!${r.key}"
          }
        }
    }

  private fun compact(e: JsonElement): String =
    when (e) {
      is JsonPrimitive -> e.contentOrNull.orEmpty()
      is JsonArray -> e.joinToString(", ", "[", "]") { compact(it) }
      is JsonObject -> e.entries.joinToString(", ", "{", "}") { (k, v) -> "$k: ${compact(v)}" }
    }

  private fun JsonObject.namespace(): String? = at("metadata", "namespace")?.text()

  private fun JsonObject.name(): String = at("metadata", "name")?.text().orEmpty()
}

enum class PolicyFamily {
  KUBERNETES,
  CILIUM,
  CALICO,
}

enum class TrafficDirection {
  INGRESS,
  EGRESS,
}

/** What a rule does with the traffic it matches; Pass hands it to Calico's next tier. */
enum class PolicyAction {
  ALLOW,
  DENY,
  LOG,
  PASS,
}

enum class SelectorOp {
  IN,
  NOT_IN,
  EXISTS,
  NOT_EXISTS,
}

/** One requirement of a selector on a label; equality is [SelectorOp.IN] of one value. */
data class SelectorRequirement(val key: String, val op: SelectorOp, val values: List<String> = emptyList()) {
  fun holds(labels: Map<String, String>): Boolean {
    val v = labels[key]
    return when (op) {
      SelectorOp.IN -> v != null && v in values
      SelectorOp.NOT_IN -> v == null || v !in values
      SelectorOp.EXISTS -> v != null
      SelectorOp.NOT_EXISTS -> v == null
    }
  }
}

/** Which labels a selector picks: all of [Match]'s requirements (none picks all), or a selector kept as it was written. */
sealed interface PolicySelector {
  data class Match(val requirements: List<SelectorRequirement>) : PolicySelector

  /** A selector Lookout does not read (a Calico expression with `||`, say): shown as written, matched by nothing. */
  data class Written(val text: String) : PolicySelector

  /** Whether [labels] are picked; null when that cannot be told: the selector is [Written], or asks for the name of a cluster. */
  fun matches(labels: Map<String, String>): Boolean? =
    when (this) {
      is Match -> {
        val (cluster, asked) = requirements.partition { it.key == NetworkPolicies.CILIUM_CLUSTER }
        if (asked.any { !it.holds(labels) }) false else if (cluster.isEmpty()) true else null
      }
      is Written -> null
    }

  val all: Boolean
    get() = this is Match && requirements.isEmpty()
}

/** The namespaces a selection reaches. */
sealed interface PolicyNamespaces {
  /** The policy's own namespace. */
  data class Own(val name: String) : PolicyNamespaces

  /** One namespace, named by its selector. */
  data class Named(val name: String) : PolicyNamespaces

  data class Matching(val selector: PolicySelector) : PolicyNamespaces

  data object Any : PolicyNamespaces
}

/** The other end of a rule. */
sealed interface PolicyPeer {
  data class Pods(val pods: PolicySelector, val namespaces: PolicyNamespaces) : PolicyPeer

  data class Cidr(val cidr: String, val except: List<String>) : PolicyPeer

  /** A Cilium entity: `world`, `cluster`, `host`, ... */
  data class Entity(val name: String) : PolicyPeer

  /** A DNS name, or a pattern with `*` when [pattern]. */
  data class Fqdn(val name: String, val pattern: Boolean) : PolicyPeer

  /** A Service by [name], or the Services [selector] picks, in [namespace]. */
  data class Service(val namespace: String?, val name: String?, val selector: PolicySelector?) : PolicyPeer

  /** A peer Lookout does not put in words, as the policy writes it. */
  data class Written(val text: String) : PolicyPeer
}

/** A port: [port] is a number, a name, or for ICMP its type; null with [protocol] for all of that protocol. */
data class PolicyPort(val protocol: String?, val port: String?, val endPort: Int?)

/** A layer 7 rule of Cilium or Calico. */
sealed interface L7 {
  data class Http(val method: String?, val path: String?, val host: String?, val headers: List<String>) : L7

  data class Dns(val pattern: String) : L7

  data class Other(val protocol: String, val text: String) : L7
}

/**
 * One rule: [action] on the traffic of [direction] with any of [peers] (none: any peer) on any of
 * [ports] (none: all), narrowed to [l7] when given.
 */
data class PolicyRule(val direction: TrafficDirection, val action: PolicyAction, val peers: List<PolicyPeer>, val ports: List<PolicyPort>, val l7: List<L7> = emptyList())

/**
 * The endpoints one policy, or one of the specs of a Cilium policy, picks ([selects] in [scope]),
 * the directions it isolates ([governs]: what its rules do not allow there is denied), and its
 * rules. [nodes] says a Cilium spec applies to nodes, not pods.
 */
data class PolicySpec(val selects: PolicySelector, val scope: PolicyNamespaces, val governs: Set<TrafficDirection>, val rules: List<PolicyRule>, val nodes: Boolean = false, val description: String? = null)

data class Policy(
  val family: PolicyFamily,
  val kind: String,
  val group: String,
  val namespace: String?,
  val name: String,
  val specs: List<PolicySpec>,
  /** Calico: the order of the policy within its tier, as written. */
  val order: String? = null,
  val tier: String? = null,
  /** Why Cilium refused the policy as it is written, empty when it does not say; null when it did not. Each agent keeps the version it took before, when it had one. */
  val refused: String? = null,
) {
  val governs: Set<TrafficDirection>
    get() = specs.flatMapTo(HashSet()) { it.governs }

  val rules: List<PolicyRule>
    get() = specs.flatMap { it.rules }

  /** What [direction] becomes for what the policy picks: open when it does not isolate it, closed when it allows nothing there. */
  fun stance(direction: TrafficDirection): Stance =
    when {
      direction !in governs -> Stance.OPEN
      rules.none { it.direction == direction && (it.action == PolicyAction.ALLOW || it.action == PolicyAction.PASS) } -> Stance.CLOSED
      else -> Stance.RESTRICTED
    }

  /** Whether the policy picks the pod with [labels] in [namespace] (namespace labels [nsLabels], service account [serviceAccount]); null when it cannot be told. */
  fun selects(namespace: String, labels: Map<String, String>, nsLabels: Map<String, String>, serviceAccount: String?): Boolean? {
    var unknown = false
    for (s in specs) {
      if (s.nodes) continue
      val inScope = PolicyEndpoints.inScope(s.scope, namespace, nsLabels) ?: run { unknown = true; false }
      if (!inScope) continue
      when (s.selects.matches(PolicyEndpoints.labels(family, namespace, labels, nsLabels, serviceAccount))) {
        true -> return true
        null -> unknown = true
        false -> Unit
      }
    }
    return if (unknown) null else false
  }
}

/** How a policy leaves a direction: not isolated, isolated with rules that allow some, or isolated with none. */
enum class Stance {
  OPEN,
  RESTRICTED,
  CLOSED,
}

/** How the families see a pod: its labels and the ones the family adds of its own. */
object PolicyEndpoints {
  /** The labels a selector of [family] matches on a pod: its own, and those Cilium and Calico give it from its namespace and service account. */
  fun labels(family: PolicyFamily, namespace: String, labels: Map<String, String>, nsLabels: Map<String, String>, serviceAccount: String?): Map<String, String> =
    when (family) {
      PolicyFamily.KUBERNETES -> labels
      PolicyFamily.CILIUM ->
        labels + (NetworkPolicies.CILIUM_NAMESPACE to namespace) + nsLabels.mapKeys { NetworkPolicies.CILIUM_NAMESPACE_LABELS + it.key } +
          listOfNotNull(serviceAccount?.let { NetworkPolicies.CILIUM_SERVICE_ACCOUNT to it })
      PolicyFamily.CALICO ->
        labels + (NetworkPolicies.CALICO_NAMESPACE to namespace) + nsLabels.mapKeys { NetworkPolicies.CALICO_NAMESPACE_LABELS + it.key } +
          listOfNotNull(serviceAccount?.let { NetworkPolicies.CALICO_SERVICE_ACCOUNT to it })
    }

  /** Whether [namespace], with [nsLabels], is within [scope]; null when that cannot be told. */
  fun inScope(scope: PolicyNamespaces, namespace: String, nsLabels: Map<String, String>): Boolean? =
    when (scope) {
      is PolicyNamespaces.Own -> scope.name == namespace
      is PolicyNamespaces.Named -> scope.name == namespace
      is PolicyNamespaces.Matching -> scope.selector.matches(nsLabels + (NetworkPolicies.NAMESPACE_NAME to namespace) + ("projectcalico.org/name" to namespace))
      PolicyNamespaces.Any -> true
    }
}

/**
 * Calico's selector expressions, for the forms policies use: `all()`, `k == 'v'`, `k != 'v'`,
 * `has(k)`, `!has(k)`, `k in {'a', 'b'}`, `k not in {...}`, joined by `&&`. Anything else (`||`,
 * parentheses, `contains`, `starts with`) is kept as written.
 */
object CalicoSelectors {
  fun parse(text: String): PolicySelector {
    val trimmed = text.trim()
    if (trimmed.isEmpty() || trimmed == "all()") return PolicySelector.Match(emptyList())
    if ("||" in trimmed || '(' in trimmed.replace("has(", "").replace("all()", "")) return PolicySelector.Written(trimmed)
    val reqs = trimmed.split("&&").map { term -> term(term.trim()) ?: return PolicySelector.Written(trimmed) }
    return PolicySelector.Match(reqs.flatten())
  }

  private val KEY = "[A-Za-z0-9_./-]+"
  private val VALUE = "'([^']*)'|\"([^\"]*)\""
  private val EQ = Regex("^($KEY)\\s*(==|!=)\\s*(?:$VALUE)$")
  private val HAS = Regex("^(!?)\\s*has\\(\\s*($KEY)\\s*\\)$")
  private val IN = Regex("^($KEY)\\s+(not\\s+in|in)\\s*\\{([^}]*)\\}$")
  private val LITERAL = Regex(VALUE)

  /** One term as its requirements (none for `all()`), or null for a term this code cannot read. */
  private fun term(t: String): List<SelectorRequirement>? {
    if (t == "all()") return emptyList()
    EQ.matchEntire(t)?.let { m ->
      val v = m.groupValues[3].ifEmpty { m.groupValues[4] }
      return listOf(SelectorRequirement(m.groupValues[1], if (m.groupValues[2] == "==") SelectorOp.IN else SelectorOp.NOT_IN, listOf(v)))
    }
    HAS.matchEntire(t)?.let { m -> return listOf(SelectorRequirement(m.groupValues[2], if (m.groupValues[1] == "!") SelectorOp.NOT_EXISTS else SelectorOp.EXISTS)) }
    IN.matchEntire(t)?.let { m ->
      val values = LITERAL.findAll(m.groupValues[3]).map { it.groupValues[1].ifEmpty { it.groupValues[2] } }.toList()
      return listOf(SelectorRequirement(m.groupValues[1], if (m.groupValues[2] == "in") SelectorOp.IN else SelectorOp.NOT_IN, values))
    }
    return null
  }
}
