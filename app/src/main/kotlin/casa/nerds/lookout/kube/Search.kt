package casa.nerds.lookout.kube

import casa.nerds.lookout.integrations.Helm

/**
 * One searchable object: just enough to name it and open it. Pods also carry their machine, and
 * pods and workloads carry why they are failing, when they are.
 */
data class IndexedObject(
  val kind: String,
  val namespace: String?,
  val name: String,
  val labels: Map<String, String> = emptyMap(),
  val node: String? = null,
  val problem: String? = null,
  /** The API group of a custom kind; null for the built-in ones. */
  val group: String? = null,
  /** IPs it answers on (a pod's IP, a node's addresses), so a pasted address finds it. */
  val addresses: List<String> = emptyList(),
)

data class SearchQuery(
  val text: String,
  val namespace: String?,
  val kind: String?,
  val labels: Map<String, String>,
  val node: String? = null,
  val failing: Boolean = false,
  /** What follows `talos:`: the query asks for Talos resource types, not for objects. */
  val talos: String? = null,
) {
  val isEmpty: Boolean
    get() = text.isEmpty() && namespace == null && kind == null && labels.isEmpty() && node == null && !failing && talos == null
}

/** [via] is the address that matched, when the name did not. */
data class SearchHit(val obj: IndexedObject, val score: Int, val matched: IntRange?, val via: String? = null)

object Search {

  private val WHITESPACE = Regex("\\s+")

  /** Short names people type, mapped to kinds. */
  private val aliases =
    mapOf(
      "po" to "Pod", "pod" to "Pod", "pods" to "Pod",
      "deploy" to "Deployment", "deployment" to "Deployment", "deployments" to "Deployment",
      "sts" to "StatefulSet", "statefulset" to "StatefulSet",
      "ds" to "DaemonSet", "daemonset" to "DaemonSet",
      "svc" to "Service", "service" to "Service",
      "cm" to "ConfigMap", "configmap" to "ConfigMap",
      "secret" to "Secret", "secrets" to "Secret",
      "pvc" to "PersistentVolumeClaim",
      "job" to "Job", "cj" to "CronJob", "cronjob" to "CronJob",
      "ing" to "Ingress", "ingress" to "Ingress",
      "route" to "HTTPRoute", "httproute" to "HTTPRoute",
      "no" to "Node", "node" to "Node",
      "ns" to "Namespace", "namespace" to "Namespace",
      "helm" to Helm.KIND, "release" to Helm.KIND, "releases" to Helm.KIND,
    )

  fun kindFor(alias: String): String? = aliases[alias.lowercase()]

  /** The short name a kind is shown and typed as: `deploy`, `svc`, `pvc`. */
  fun short(kind: String): String = SHORT[kind] ?: kind.lowercase()

  /**
   * [input] with its `kind:` set to [kind], written short when the short name reads back as it,
   * or taken out when [kind] is null. Ends with a space, ready for more, unless nothing is left.
   */
  fun withKind(input: String, kind: String?): String {
    val rest = input.trim().split(WHITESPACE).filter { it.isNotEmpty() && !it.startsWith("kind:") }
    val token = kind?.let { k -> "kind:" + (short(k).takeIf { kindFor(it) == k } ?: k) }
    return (rest + listOfNotNull(token)).joinToString(" ").let { if (it.isEmpty()) it else "$it " }
  }

  /**
   * When the last word is an unfinished `ns:`, `on:`, `kind:` or `talos:`, the prefix and what
   * was typed after it, so the screen can offer the namespaces, machines, kinds or Talos types
   * that complete it.
   */
  fun completing(input: String): Pair<String, String>? {
    if (input.endsWith(" ")) return null
    val last = input.substringAfterLast(' ')
    return COMPLETABLE.firstOrNull { last.startsWith(it) }?.let { it to last.removePrefix(it) }
  }

  /** [input] with its last word replaced by [token] and a space to keep typing. */
  fun complete(input: String, token: String): String = input.substringBeforeLast(' ', "").let { if (it.isEmpty()) "$token " else "$it $token " }

  /**
   * Reads `ns:media`, `kind:deploy` or `deploy/name`, `app=x` and free text. A pasted kubectl
   * line works too: `-n media` and `pod/x` are understood, other words are ignored.
   * `on:jupiter` keeps pods on that machine, `is:failing` keeps what is failing. `talos:links`
   * asks for the Talos resource types instead of objects.
   */
  fun parse(input: String): SearchQuery {
    var namespace: String? = null
    var kind: String? = null
    var node: String? = null
    var failing = false
    var talos: String? = null
    val labels = mutableMapOf<String, String>()
    val words = mutableListOf<String>()
    val tokens = input.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    var i = 0
    while (i < tokens.size) {
      val t = tokens[i]
      when {
        t == "-n" || t == "--namespace" -> namespace = tokens.getOrNull(++i)
        t.startsWith("--namespace=") -> namespace = t.substringAfter('=')
        t.startsWith("ns:") -> namespace = t.removePrefix("ns:").ifEmpty { null }
        t.startsWith("on:") -> node = t.removePrefix("on:").ifEmpty { null }
        t == "is:failing" || t == "is:broken" -> failing = true
        t.startsWith("talos:") -> talos = t.removePrefix("talos:")
        t.startsWith("kind:") -> kind = kindFor(t.removePrefix("kind:")) ?: t.removePrefix("kind:")
        '/' in t && kindFor(t.substringBefore('/')) != null -> {
          kind = kindFor(t.substringBefore('/'))
          t.substringAfter('/').takeIf { it.isNotEmpty() }?.let(words::add)
        }
        '=' in t && !t.startsWith("-") -> labels[t.substringBefore('=')] = t.substringAfter('=')
        t == "kubectl" || t.startsWith("-") || t in KUBECTL_VERBS -> Unit
        kindFor(t) != null && kind == null && i < tokens.lastIndex -> kind = kindFor(t)
        else -> words += t
      }
      i++
    }
    return SearchQuery(words.joinToString(" ").lowercase(), namespace, kind, labels, node, failing, talos)
  }

  /**
   * The index of a cluster: its pods with their machine, address and problem, then [others] (the
   * metadata of every other indexed kind) with workloads marked failing through their pods and
   * nodes carrying their addresses from [nodeAddresses].
   */
  fun index(pods: List<PodSummary>, others: List<IndexedObject>, nodeAddresses: Map<String, List<String>>): List<IndexedObject> =
    withProblems(pods.map { it.asPod() }, others.map { if (it.kind == "Node") it.copy(addresses = nodeAddresses[it.name].orEmpty()) else it })

  /** Pods with their machine and problem, and workloads marked failing through their pods. */
  private fun withProblems(pods: List<KubePod>, others: List<IndexedObject>): List<IndexedObject> {
    val troubles = pods.mapNotNull { p -> (p.problem ?: if (p.isUnschedulable) "Unschedulable" else null)?.let { p to it } }
    val byWorkload = troubles.groupBy({ it.first.workload }, { it.second })
    val workloads =
      others.map { o ->
        val reasons = o.namespace?.let { byWorkload[WorkloadRef(o.kind, it, o.name)] }
        if (reasons == null) o else o.copy(problem = "${reasons.size} pod${if (reasons.size > 1) "s" else ""} ${reasons.first()}")
      }
    val problems = troubles.associate { it.first.metadata.uid to it.second }
    return pods.map { p ->
      IndexedObject("Pod", p.metadata.namespace, p.metadata.name, p.metadata.labels, p.spec.nodeName, problems[p.metadata.uid], addresses = listOfNotNull(p.status.podIP))
    } + workloads
  }

  /** Every match, best first. With no text, the order is by namespace, then kind, then name, for browsing. */
  fun search(index: List<IndexedObject>, query: SearchQuery): List<SearchHit> {
    val hits =
      index
        .asSequence()
        .filter { query.namespace == null || it.namespace == query.namespace }
        .filter { query.kind == null || it.kind == query.kind }
        .filter { o -> query.labels.all { (k, v) -> o.labels[k] == v } }
        .filter { query.node == null || it.node == query.node }
        .filter { !query.failing || it.problem != null }
        .mapNotNull { o -> listOfNotNull(score(o, query.text)?.let { (s, r) -> SearchHit(o, s, r) }, byAddress(o, query.text)).maxByOrNull { it.score } }
        .toList()
    // Letters-in-order matches only help when nothing contains the text itself.
    val kept = if (hits.any { it.score >= SUBSTRING }) hits.filter { it.score >= SUBSTRING } else hits
    if (query.text.isEmpty()) return kept.sortedWith(compareBy<SearchHit> { it.obj.namespace.orEmpty() }.thenBy { it.obj.kind }.thenBy { it.obj.name })
    return kept.sortedWith(compareByDescending<SearchHit> { it.score }.thenBy { it.obj.name.length }.thenBy { it.obj.name })
  }

  /**
   * Several words: the name the words make with dashes (`rook ceph` is `rook-ceph`) ranks as one
   * word would; otherwise each word has to be in the name or the namespace, and the name counts more.
   */
  private fun scoreWords(o: IndexedObject, words: List<String>): Pair<Int, IntRange?>? {
    score(o, words.joinToString("-"))?.takeIf { it.first >= SUBSTRING }?.let { return it }
    val namespace = o.namespace.orEmpty().lowercase()
    var total = 0
    var range: IntRange? = null
    for (w in words) {
      val byName = score(o, w)?.takeIf { it.first >= SUBSTRING }
      total +=
        when {
          byName != null -> byName.first.also { if (range == null) range = byName.second }
          w in namespace -> SUBSTRING / 2
          else -> return null
        }
    }
    return (total / words.size).coerceAtMost(SUBSTRING + 299).coerceAtLeast(SUBSTRING) to range
  }

  /** Higher is better: exact, then prefix, then substring, then letters in order. */
  private fun score(o: IndexedObject, text: String): Pair<Int, IntRange?>? {
    if (text.isEmpty()) return 1 to null
    if (' ' in text) return scoreWords(o, text.split(' '))
    val name = o.name.lowercase()
    val kindBonus = KIND_WEIGHT[o.kind] ?: 0
    if (name == text) return 1000 + kindBonus to name.indices
    if (name.startsWith(text)) return 800 + kindBonus to (0 until text.length)
    val at = name.indexOf(text)
    if (at >= 0) return (600 + kindBonus - at).coerceAtLeast(SUBSTRING) to (at until at + text.length)
    var j = 0
    for (c in name) if (j < text.length && c == text[j]) j++
    return if (j == text.length) 200 + kindBonus to null else null
  }

  /** An exact address ranks with an exact name; the start of one with a name's prefix. */
  private fun byAddress(o: IndexedObject, text: String): SearchHit? {
    if (text.isEmpty()) return null
    val kindBonus = KIND_WEIGHT[o.kind] ?: 0
    o.addresses.firstOrNull { it == text }?.let { return SearchHit(o, 1000 + kindBonus, null, it) }
    return o.addresses.firstOrNull { it.startsWith(text) }?.let { SearchHit(o, 800 + kindBonus, null, it) }
  }

  /** Workloads rank above the pods, services and configs that share their name. */
  private val KIND_WEIGHT = mapOf("Deployment" to 30, "StatefulSet" to 30, "DaemonSet" to 30, "Service" to 10, "Pod" to 5, "Node" to 25, "Namespace" to 20)

  private const val SUBSTRING = 300

  private val COMPLETABLE = listOf("ns:", "on:", "kind:", "talos:")

  private val SHORT =
    mapOf(
      "Namespace" to "ns", "Deployment" to "deploy", "StatefulSet" to "sts", "DaemonSet" to "ds", "Service" to "svc", "ConfigMap" to "cm",
      "PersistentVolumeClaim" to "pvc", "HTTPRoute" to "route", "CronJob" to "cronjob",
    )

  private val KUBECTL_VERBS = setOf("get", "describe", "logs", "edit", "delete", "exec", "rollout", "restart", "top", "port-forward")
}
