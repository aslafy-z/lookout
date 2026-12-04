package casa.nerds.lookout.kube

/** One searchable object: just enough to name it and open it. */
data class IndexedObject(val kind: String, val namespace: String?, val name: String, val labels: Map<String, String> = emptyMap())

data class SearchQuery(val text: String, val namespace: String?, val kind: String?, val labels: Map<String, String>) {
  val isEmpty: Boolean
    get() = text.isEmpty() && namespace == null && kind == null && labels.isEmpty()
}

data class SearchHit(val obj: IndexedObject, val score: Int, val matched: IntRange?)

object Search {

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
    )

  fun kindFor(alias: String): String? = aliases[alias.lowercase()]

  /**
   * Reads `ns:media`, `kind:deploy` or `deploy/name`, `app=x` and free text. A pasted kubectl
   * line works too: `-n media` and `pod/x` are understood, other words are ignored.
   */
  fun parse(input: String): SearchQuery {
    var namespace: String? = null
    var kind: String? = null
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
    return SearchQuery(words.joinToString(" ").lowercase(), namespace, kind, labels)
  }

  fun search(index: List<IndexedObject>, query: SearchQuery, limit: Int = 50): List<SearchHit> {
    val hits =
      index
        .asSequence()
        .filter { query.namespace == null || it.namespace == query.namespace }
        .filter { query.kind == null || it.kind == query.kind }
        .filter { o -> query.labels.all { (k, v) -> o.labels[k] == v } }
        .mapNotNull { o -> score(o, query.text)?.let { (s, r) -> SearchHit(o, s, r) } }
        .toList()
    // Letters-in-order matches only help when nothing contains the text itself.
    val kept = if (hits.any { it.score >= SUBSTRING }) hits.filter { it.score >= SUBSTRING } else hits
    return kept.sortedWith(compareByDescending<SearchHit> { it.score }.thenBy { it.obj.name.length }.thenBy { it.obj.name }).take(limit)
  }

  /** Higher is better: exact, then prefix, then substring, then letters in order. */
  private fun score(o: IndexedObject, text: String): Pair<Int, IntRange?>? {
    if (text.isEmpty()) return 1 to null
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

  /** Workloads rank above the pods, services and configs that share their name. */
  private val KIND_WEIGHT = mapOf("Deployment" to 30, "StatefulSet" to 30, "DaemonSet" to 30, "Service" to 10, "Pod" to 5, "Node" to 25, "Namespace" to 20)

  private const val SUBSTRING = 300

  private val KUBECTL_VERBS = setOf("get", "describe", "logs", "edit", "delete", "exec", "rollout", "restart", "top", "port-forward")
}
