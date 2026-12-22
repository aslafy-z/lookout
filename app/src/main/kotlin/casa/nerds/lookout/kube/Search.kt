package casa.nerds.lookout.kube

import casa.nerds.lookout.integrations.Helm
import java.time.Instant
import kotlinx.serialization.Serializable

/**
 * One searchable object: just enough to name it and open it. Pods also carry their machine, and
 * pods and workloads carry why they are failing, when they are.
 */
@Serializable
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
  val uid: String = "",
  /** The uids of its owners, from its ownerReferences, which `of:` follows. */
  val owners: List<String> = emptyList(),
  /** The pool of a node, as the Machines tab groups it ([NodePools]), which `pool:` keeps. */
  val pool: String? = null,
)

/** An object named in a query as `deploy/web`; [kind] is null when only the name was written. */
data class KindName(val kind: String?, val name: String) {
  /** As a query writes it. */
  val text: String
    get() = kind?.let { Search.short(it) + "/" + name } ?: name
}

data class SearchQuery(
  val text: String,
  val namespace: String?,
  val kind: String?,
  val labels: Map<String, String>,
  val node: String? = null,
  val failing: Boolean = false,
  /** The word that names a type in a query of Talos resource types (`is:talos`), empty for all of them; null when the query is of objects. */
  val talos: String? = null,
  /** `is:kubernetes`: objects only, no Talos type beside them. */
  val kubernetes: Boolean = false,
  /** What follows `of:`: the objects it owns, through ownerReferences, at any depth. */
  val owner: KindName? = null,
  /** What follows `uses:`: the pods that read this ConfigMap, Secret or claim. */
  val uses: KindName? = null,
  /** What follows `pool:`: the nodes of that pool. */
  val pool: String? = null,
) {
  val isEmpty: Boolean
    get() = text.isEmpty() && namespace == null && kind == null && labels.isEmpty() && node == null && !failing && talos == null && !kubernetes && owner == null && uses == null && pool == null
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
      "rs" to "ReplicaSet", "replicaset" to "ReplicaSet",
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
      "hpa" to "HorizontalPodAutoscaler", "pdb" to "PodDisruptionBudget",
      "helm" to Helm.KIND, "release" to Helm.KIND, "releases" to Helm.KIND,
      "backup" to "Backup", "backups" to "Backup", "restore" to "Restore", "restores" to "Restore",
      "schedule" to "Schedule", "schedules" to "Schedule", "bsl" to "BackupStorageLocation", "backupstoragelocation" to "BackupStorageLocation",
      "snapshot" to "Snapshot", "snapshots" to "Snapshot", "kopiasnap" to "Snapshot",
      "snapshotpolicy" to "SnapshotPolicy", "kopiasp" to "SnapshotPolicy", "snapshotschedule" to "SnapshotSchedule", "kopiasched" to "SnapshotSchedule",
      "repository" to "Repository", "repo" to "Repository", "kopiarepo" to "Repository", "clusterrepository" to "ClusterRepository", "kopiacrepo" to "ClusterRepository", "kopiarestore" to "Restore",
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
   * When the last word is an unfinished `ns:`, `on:`, `pool:`, `kind:`, `talos:`, `of:` or `uses:`,
   * the prefix and what was typed after it, so the screen can offer the namespaces, machines,
   * pools, kinds, Talos types or objects that complete it.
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
   * `on:jupiter` keeps pods on that machine, `is:failing` keeps what is failing. `of:deploy/web`
   * keeps what that object owns, at any depth, and `uses:cm/web-config` the pods that read that
   * ConfigMap, Secret or claim. `pool:batch` keeps the nodes of that pool. `is:talos` asks for the
   * Talos resource types instead of objects: the `kind:` beside it, or its first word, names one,
   * and the words left are for its rows. `talos:links` is read as `is:talos kind:links`.
   * `is:kubernetes` keeps the objects.
   */
  fun parse(input: String): SearchQuery {
    var namespace: String? = null
    var kind: String? = null
    var node: String? = null
    var failing = false
    var talos: String? = null
    var ofTalos = false
    var kubernetes = false
    // The kind as typed: a Talos type goes by its own names, not by those of the objects.
    var typed: String? = null
    var owner: KindName? = null
    var uses: KindName? = null
    var pool: String? = null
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
        t.startsWith("pool:") -> pool = t.removePrefix("pool:").ifEmpty { null }
        t == "is:failing" || t == "is:broken" -> failing = true
        t.equals(TALOS, ignoreCase = true) -> ofTalos = true
        t.equals(KUBERNETES, ignoreCase = true) -> kubernetes = true
        t.startsWith("talos:") -> talos = t.removePrefix("talos:")
        t.startsWith("of:") -> owner = named(t.removePrefix("of:"))
        t.startsWith("uses:") -> uses = named(t.removePrefix("uses:"))
        t.startsWith("kind:") -> {
          typed = t.removePrefix("kind:")
          kind = kindFor(typed) ?: typed
        }
        '/' in t && kindFor(t.substringBefore('/')) != null -> {
          kind = kindFor(t.substringBefore('/'))
          t.substringAfter('/').takeIf { it.isNotEmpty() }?.let(words::add)
        }
        '=' in t && !t.startsWith("-") -> labels[t.substringBefore('=')] = t.substringAfter('=')
        t == "kubectl" || t.startsWith("-") || t in KUBECTL_VERBS -> Unit
        kindFor(t) != null && kind == null && i < tokens.lastIndex -> {
          typed = t
          kind = kindFor(t)
        }
        else -> words += t
      }
      i++
    }
    if (ofTalos && talos == null) talos = typed ?: words.removeFirstOrNull().orEmpty()
    return SearchQuery(words.joinToString(" ").lowercase(), namespace, kind.takeIf { talos == null }, labels, node, failing, talos, kubernetes && talos == null, owner, uses, pool)
  }

  /** `deploy/web` as a kind and a name, by the short or the full name of the kind; `web` alone names any kind. */
  fun named(word: String): KindName? {
    if (word.isEmpty()) return null
    if ('/' !in word) return KindName(null, word)
    val (k, name) = word.substringBefore('/') to word.substringAfter('/')
    if (name.isEmpty()) return null
    return KindName(kindFor(k) ?: ResourceTypes.forWord(k)?.kind ?: k, name)
  }

  /** How a query names [o] after `of:` or `uses:`. */
  fun token(o: IndexedObject): String = short(o.kind) + "/" + o.name

  /**
   * The index of a cluster: its pods with their machine, address and problem, then [others] (the
   * metadata of every other indexed kind) with workloads marked failing through their pods and
   * nodes carrying their addresses from [nodeAddresses] and their pool from [nodePools]. A workload short of pods with no pod to
   * blame, as Now lists it from [replicas] and [workloadWarnings] at [now], is failing too; a pod of a Job of [jobsOver]
   * ([JobHistory.over]) is not.
   */
  fun index(
    pods: List<PodSummary>,
    others: List<IndexedObject>,
    nodeAddresses: Map<String, List<String>>,
    replicas: List<ReplicaCount> = emptyList(),
    workloadWarnings: Map<WorkloadRef, WorkloadWarning> = emptyMap(),
    now: Instant = Instant.now(),
    nodePools: Map<String, String> = emptyMap(),
    jobsOver: Set<Pair<String, String>> = emptySet(),
  ): List<IndexedObject> {
    val kubePods = pods.map { it.asPod() }
    val short = Attention.shortWorkloads(replicas, kubePods, workloadWarnings, now).filterIsInstance<AttentionItem.ShortWorkload>().associateBy { it.workload }
    return withProblems(kubePods, others.map { if (it.kind == "Node") it.copy(addresses = nodeAddresses[it.name].orEmpty(), pool = nodePools[it.name]) else it }, short, jobsOver)
  }

  /** Pods with their machine and problem, and workloads marked failing through their pods or as [short] of them. */
  private fun withProblems(pods: List<KubePod>, others: List<IndexedObject>, short: Map<WorkloadRef, AttentionItem.ShortWorkload>, jobsOver: Set<Pair<String, String>>): List<IndexedObject> {
    val troubles = pods.filterNot { Attention.ofJobOver(it, jobsOver) }.mapNotNull { p -> (p.problem ?: if (p.isUnschedulable) "Unschedulable" else null)?.let { p to it } }
    val byWorkload = troubles.groupBy({ it.first.workload }, { it.second })
    val workloads =
      others.map { o ->
        val ref = o.namespace?.let { WorkloadRef(o.kind, it, o.name) }
        val reasons = ref?.let { byWorkload[it] }
        val shortOf = ref?.let { short[it] }
        when {
          reasons != null -> o.copy(problem = "${reasons.size} pod${if (reasons.size > 1) "s" else ""} ${reasons.first()}")
          shortOf != null -> o.copy(problem = "${shortOf.available}/${shortOf.desired} ${shortOf.cause}")
          else -> o
        }
      }
    val problems = troubles.associate { it.first.metadata.uid to it.second }
    return pods.map { p ->
      IndexedObject("Pod", p.metadata.namespace, p.metadata.name, p.metadata.labels, p.spec.nodeName, problems[p.metadata.uid], addresses = listOfNotNull(p.status.podIP), uid = p.metadata.uid, owners = p.metadata.ownerReferences.map { it.uid })
    } + workloads
  }

  /**
   * Every match, best first. With no text, the order is by namespace, then kind, then name, for
   * browsing. [users] holds the pods (`namespace/name`) that read what `uses:` names, null while
   * they are read: nothing matches meanwhile. ReplicaSets are in the index for `of:` and show only
   * where a query asks for them, by `of:` or by their kind, or with `is:failing` for one that is
   * (one of its own, a Deployment's is never marked).
   */
  fun search(index: List<IndexedObject>, query: SearchQuery, users: Set<String>? = null): List<SearchHit> {
    val owned = query.owner?.let { descendants(index, owners(index, query)) }
    val hits =
      index
        .asSequence()
        .filter { it.kind != "ReplicaSet" || query.kind == "ReplicaSet" || query.owner != null || (query.failing && it.problem != null) }
        .filter { owned == null || it.uid in owned }
        .filter { query.uses == null || (it.kind == "Pod" && users != null && "${it.namespace}/${it.name}" in users) }
        .filter { query.namespace == null || it.namespace == query.namespace }
        .filter { query.kind == null || it.kind == query.kind }
        .filter { o -> query.labels.all { (k, v) -> o.labels[k] == v } }
        .filter { query.node == null || it.node == query.node }
        .filter { query.pool == null || it.pool == query.pool }
        .filter { !query.failing || it.problem != null }
        .mapNotNull { o -> listOfNotNull(score(o, query.text)?.let { (s, r) -> SearchHit(o, s, r) }, byAddress(o, query.text)).maxByOrNull { it.score } }
        .toList()
    // Letters-in-order matches only help when nothing contains the text itself.
    val kept = if (hits.any { it.score >= SUBSTRING }) hits.filter { it.score >= SUBSTRING } else hits
    if (query.text.isEmpty()) return kept.sortedWith(compareBy<SearchHit> { it.obj.namespace.orEmpty() }.thenBy { it.obj.kind }.thenBy { it.obj.name })
    return kept.sortedWith(compareByDescending<SearchHit> { it.score }.thenBy { it.obj.name.length }.thenBy { it.obj.name })
  }

  /** The objects `of:` names: in the namespace of `ns:` when the query has one, else in every namespace. */
  private fun owners(index: List<IndexedObject>, query: SearchQuery): List<IndexedObject> = query.owner?.let { named(index, it, query.namespace).filter { o -> o.uid.isNotEmpty() } }.orEmpty()

  private fun named(index: List<IndexedObject>, n: KindName, namespace: String?): List<IndexedObject> =
    index.filter { o -> o.name == n.name && (n.kind == null || o.kind == n.kind) && (namespace == null || o.namespace == null || o.namespace == namespace) }

  /** The uids of everything [roots] own, their children's children included. */
  private fun descendants(index: List<IndexedObject>, roots: List<IndexedObject>): Set<String> {
    if (roots.isEmpty()) return emptySet()
    val children = HashMap<String, MutableList<IndexedObject>>()
    index.forEach { o -> o.owners.forEach { children.getOrPut(it) { mutableListOf() } += o } }
    val seen = HashSet<String>()
    val next = ArrayDeque(roots.map { it.uid })
    while (next.isNotEmpty()) children[next.removeFirst()]?.forEach { c -> if (c.uid.isNotEmpty() && seen.add(c.uid)) next += c.uid }
    return seen
  }

  /** What `of:` or `uses:` names when no object of the index is it, as the query wrote it; null when it is found. */
  fun missing(index: List<IndexedObject>, query: SearchQuery): String? =
    query.owner?.takeIf { owners(index, query).isEmpty() }?.text ?: query.uses?.takeIf { named(index, it, query.namespace).isEmpty() }?.text

  /** The namespaces whose pods `uses:` reads: the one of `ns:`, else those of the objects it names. */
  fun usesNamespaces(index: List<IndexedObject>, query: SearchQuery): List<String> {
    val uses = query.uses ?: return emptyList()
    return query.namespace?.let(::listOf) ?: named(index, uses, null).mapNotNull { it.namespace }.distinct().sorted()
  }

  /** The pods (`namespace/name`) of [refs], by namespace then by pod, that read what [uses] names. */
  fun users(refs: Map<String, Map<String, List<Ref>>>, uses: KindName): Set<String> =
    refs.flatMap { (ns, pods) -> pods.filter { (_, r) -> r.any { it.name == uses.name && (uses.kind == null || it.kind == uses.kind) } }.map { "$ns/${it.key}" } }.toSet()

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

  /** Keeps the Talos resource types, or the objects of Kubernetes. */
  const val TALOS = "is:talos"
  const val KUBERNETES = "is:kubernetes"

  /** The query that lists the Talos types [word] starts, all of them when it is empty, ready for more. */
  fun talosTypes(word: String = ""): String = if (word.isEmpty()) "$TALOS " else "$TALOS kind:$word"

  private val COMPLETABLE = listOf("ns:", "on:", "pool:", "kind:", "talos:", "of:", "uses:")

  private val SHORT =
    mapOf(
      "Namespace" to "ns", "Deployment" to "deploy", "StatefulSet" to "sts", "DaemonSet" to "ds", "Service" to "svc", "ConfigMap" to "cm",
      "PersistentVolumeClaim" to "pvc", "HTTPRoute" to "route", "BackupStorageLocation" to "bsl", "CronJob" to "cronjob", "ReplicaSet" to "rs",
      "HorizontalPodAutoscaler" to "hpa", "PodDisruptionBudget" to "pdb",
    )

  private val KUBECTL_VERBS = setOf("get", "describe", "logs", "edit", "delete", "exec", "rollout", "restart", "top", "port-forward")
}
