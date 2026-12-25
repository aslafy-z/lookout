package casa.nerds.lookout.kube

import casa.nerds.lookout.integrations.IntegrationModules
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
  /** IPs it answers on (a pod's IP, a node's addresses, those of a Service), so a pasted address finds it. */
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
  /** Every word typed, when [kind] was read from a bare one of them (`node exporter`), which may be a part of a name instead; null otherwise. */
  val words: String? = null,
) {
  val isEmpty: Boolean
    get() = text.isEmpty() && namespace == null && kind == null && labels.isEmpty() && node == null && !failing && talos == null && !kubernetes && owner == null && uses == null && pool == null
}

/**
 * [matched] and [inNamespace] are the places of the name and of the namespace each word typed was
 * found at. [via] is the address, the host or the image that matched, when the name did not. [close] is a name near what
 * was typed, not one that holds it ([Typos]).
 */
data class SearchHit(val obj: IndexedObject, val score: Int, val matched: List<IntRange> = emptyList(), val via: String? = null, val close: Boolean = false, val inNamespace: List<IntRange> = emptyList())

/** What a word of a query was read as, and where it is in the text. */
data class ReadWord(val range: IntRange, val role: Role) {
  enum class Role {
    /** It narrows the search: a filter, or a part of one. */
    FILTER,
    /** Looked for in the names, or not read as anything yet. */
    TEXT,
    /** Left out: the search is the same without it. */
    IGNORED,
  }
}

object Search {

  private val WHITESPACE = Regex("\\s+")
  private val WORD = Regex("\\S+")

  /** Short names people type, mapped to kinds; those of the integrations are in [IntegrationModules.words]. */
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
    )

  fun kindFor(alias: String): String? = alias.lowercase().let { aliases[it] ?: IntegrationModules.words[it] }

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

  /** The query of what [o] holds, ready for more: the pods on a machine, the objects of a namespace; null for any other object. */
  fun within(o: IndexedObject): String? =
    when {
      o.group != null -> null
      o.kind == "Node" -> "on:${o.name} "
      o.kind == "Namespace" -> "ns:${o.name} "
      else -> null
    }

  /** [input] with its last word replaced by [token] and a space to keep typing. */
  fun complete(input: String, token: String): String = input.substringBeforeLast(' ', "").let { if (it.isEmpty()) "$token " else "$it $token " }

  /**
   * Reads `ns:media`, `kind:deploy` or `deploy/name`, `app=x` and free text. A pasted kubectl
   * line works too ([pasted]): its verb and its flags are left out, `-n media`, `-l app=web` and
   * `pod/x` are understood, and the word after the verb is the kind.
   * `on:jupiter` keeps pods on that machine, `is:failing` keeps what is failing. `of:deploy/web`
   * keeps what that object owns, at any depth, and `uses:cm/web-config` the pods that read that
   * ConfigMap, Secret or claim. `pool:batch` keeps the nodes of that pool. `is:talos` asks for the
   * Talos resource types instead of objects: the `kind:` beside it, or its first word, names one,
   * and the words left are for its rows. `talos:links` is read as `is:talos kind:links`.
   * `is:kubernetes` keeps the objects. A URL is read as its host ([Carriers.bare]).
   */
  fun parse(input: String): SearchQuery = read(input).first

  /** What each word of [input] was read as. A word that is both a kind and a part of a name (`node exporter`) is text. */
  fun words(input: String): List<ReadWord> = read(input).second

  private fun read(input: String): Pair<SearchQuery, List<ReadWord>> {
    var namespace: String? = null
    var kind: String? = null
    var node: String? = null
    var failing = false
    var talos: String? = null
    var ofTalos = false
    var kubernetes = false
    // The kind as typed: a Talos type goes by its own names, not by those of the objects.
    var typed: String? = null
    // The kind word written beside other words, which may be a part of a name.
    var beside: String? = null
    var owner: KindName? = null
    var uses: KindName? = null
    var pool: String? = null
    val labels = mutableMapOf<String, String>()
    val words = mutableListOf<String>()
    val places = WORD.findAll(input).toList()
    val prompt = places.takeWhile { it.value == "$" }.size
    val typedTokens = places.drop(prompt).map { it.value }
    val pasted = pasted(typedTokens)
    val command = if (pasted) command(typedTokens) else typedTokens.withIndex().toList()
    val tokens = command.map { it.value }
    // What is not read below is left out.
    val roles = Array(places.size) { ReadWord.Role.IGNORED }
    fun mark(i: Int, role: ReadWord.Role) {
      command.getOrNull(i)?.let { roles[prompt + it.index] = role }
    }
    // The words of each filter that takes one value: the last given is the one used.
    val used = mutableMapOf<String, List<Int>>()
    fun filter(name: String, vararg at: Int) {
      // The name after a kind (`deploy/web`) is looked for whatever kind comes next.
      used.put(name, at.toList())?.forEach { mark(it, if (name == "kind" && !tokens[it].startsWith("kind:")) ReadWord.Role.TEXT else ReadWord.Role.IGNORED) }
      at.forEach { mark(it, ReadWord.Role.FILTER) }
    }
    fun plain(i: Int) = mark(i, ReadWord.Role.TEXT)
    fun labels(asking: String, vararg at: Int) {
      val asked = selector(asking)
      labels += asked
      if (asked.isEmpty()) return
      if (asked.values.any(String::isEmpty)) at.forEach { mark(it, ReadWord.Role.TEXT) }
      else filter("label " + asked.keys.joinToString(","), *at)
    }
    // A kind given as such: a bare word is then one of the text.
    val given = tokens.any { it.startsWith("kind:") || ('/' in it && kindOf(it.substringBefore('/')) != null) }
    var next = if (pasted) Next.VERB else Next.WORD
    var i = 0
    while (i < tokens.size) {
      val t = tokens[i]
      when {
        // What follows is a command to run in a container.
        t == "--" && pasted -> i = tokens.size
        t == "-n" || t == "--namespace" -> {
          namespace = tokens.getOrNull(++i)
          if (namespace == null) plain(i - 1) else filter("ns", i - 1, i)
        }
        t.startsWith("--namespace=") || t.startsWith("-n=") -> {
          namespace = t.substringAfter('=')
          filter("ns", i)
        }
        // A value may be glued to its flag: `-nshop`.
        t.startsWith("-n") && t.length > 2 -> {
          namespace = t.drop(2)
          filter("ns", i)
        }
        t == "-l" || t == "--selector" -> {
          i++
          labels(tokens.getOrNull(i).orEmpty(), i - 1, i)
        }
        t.startsWith("--selector=") || t.startsWith("-l=") -> labels(t.substringAfter('='), i)
        t.startsWith("-l") && '=' in t -> labels(t.drop(2), i)
        t in VALUE_FLAGS -> i++
        t.startsWith("-") -> Unit
        t.startsWith("ns:") -> {
          namespace = t.removePrefix("ns:").ifEmpty { null }
          if (namespace == null) plain(i) else filter("ns", i)
        }
        t.startsWith("on:") -> {
          node = t.removePrefix("on:").ifEmpty { null }
          if (node == null) plain(i) else filter("on", i)
        }
        t.startsWith("pool:") -> {
          pool = t.removePrefix("pool:").ifEmpty { null }
          if (pool == null) plain(i) else filter("pool", i)
        }
        t == "is:failing" || t == "is:broken" -> {
          failing = true
          filter(t, i)
        }
        t.equals(TALOS, ignoreCase = true) -> {
          ofTalos = true
          filter(TALOS, i)
        }
        t.equals(KUBERNETES, ignoreCase = true) -> {
          kubernetes = true
          filter(KUBERNETES, i)
        }
        t.startsWith("talos:") -> {
          talos = t.removePrefix("talos:")
          if (talos.isEmpty()) plain(i) else filter("talos", i)
        }
        t.startsWith("of:") -> {
          owner = named(t.removePrefix("of:"))
          if (owner == null) plain(i) else filter("of", i)
        }
        t.startsWith("uses:") -> {
          uses = named(t.removePrefix("uses:"))
          if (uses == null) plain(i) else filter("uses", i)
        }
        t.startsWith("kind:") -> {
          typed = t.removePrefix("kind:")
          kind = kindOf(typed) ?: typed
          if (typed.isEmpty()) plain(i) else filter("kind", i)
        }
        "://" in t -> {
          Carriers.bare(t).takeIf { it.isNotEmpty() }?.let(words::add)
          plain(i)
        }
        '/' in t && (kindOf(t.substringBefore('/')) != null || (pasted && !t.startsWith("/"))) -> {
          kind = t.substringBefore('/').let { kindOf(it) ?: it }
          t.substringAfter('/').takeIf { it.isNotEmpty() }?.let(words::add)
          filter("kind", i)
          next = Next.WORD
        }
        '=' in t -> labels(t, i)
        next == Next.VERB && (t == "kubectl" || t == "k" || t == "rollout") -> Unit
        next == Next.VERB && t in VERBS -> next = if (t in KIND_VERBS) Next.KIND else Next.WORD
        next == Next.KIND -> {
          // `all` and a list of kinds name no single one: the line's other filters stay.
          if (!given && t != "all" && ',' !in t) {
            typed = t
            kind = kindOf(t) ?: t
            filter("kind", i)
          }
          next = Next.WORD
        }
        // The ports of a port-forward.
        pasted && PORTS.matches(t) -> Unit
        !given && !pasted && kindFor(t) != null && kind == null && i < tokens.lastIndex -> {
          typed = t
          kind = kindFor(t)
          beside = t
          words += t
          plain(i)
        }
        else -> {
          words += t
          plain(i)
          next = Next.WORD
        }
      }
      i++
    }
    val whole = words.joinToString(" ").lowercase()
    beside?.let(words::remove)
    if (ofTalos && talos == null) talos = typed ?: words.removeFirstOrNull().orEmpty()
    val text = words.joinToString(" ").lowercase()
    val query = SearchQuery(text, namespace, kind.takeIf { talos == null }, labels, node, failing, talos, kubernetes && talos == null, owner, uses, pool, words = whole.takeIf { beside != null && talos == null && text.isNotEmpty() })
    return query to places.mapIndexed { i, place -> ReadWord(place.range, roles[i]) }
  }

  /**
   * The kubectl line [input] in the words of a query (`kind:pod ns:shop app=web`), ready for more.
   * What would have changed the answer and is not read (`--context prod`) ends it, so it is seen as
   * left out. Null for what is no such line, or when the words would not ask the same.
   */
  fun rewritten(input: String): String? {
    val tokens = input.trim().split(WHITESPACE).dropWhile { it == "$" }
    if (!pasted(tokens)) return null
    val command = command(tokens).map { it.value }
    val q = parse(input)
    val left = command.withIndex().mapNotNull { (i, t) ->
      val next = command.getOrNull(i + 1).orEmpty()
      when {
        t in ELSEWHERE -> "$t $next"
        t.substringBefore('=') in ELSEWHERE -> t
        t == "-l" || t == "--selector" -> unread(next)
        t.startsWith("--selector=") || t.startsWith("-l") -> unread(t.removePrefix("--selector").removePrefix("-l").removePrefix("="))
        else -> null
      }
    }
    val filters = listOfNotNull(q.kind?.let { withKind("", it).trim() }, q.namespace?.let { "ns:$it" }) + q.labels.map { (k, v) -> "$k=$v" }
    val text = (filters + q.text + left).filter { it.isNotEmpty() }.joinToString(" ")
    return "$text ".takeIf { text.isNotEmpty() && parse(text) == q }
  }

  /** What the next word of a kubectl line is: its verb, the kind most verbs take, or a name. */
  private enum class Next {
    VERB,
    KIND,
    WORD,
  }

  /**
   * Whether [tokens] are a kubectl line: they start with `kubectl`, or `k` before a verb, or a verb
   * with a flag or a `kind/name` after it, or flags before a verb that something follows
   * (`-n media logs pod/x`). A verb among other words is a word (`edit`, `logs`).
   */
  private fun pasted(tokens: List<String>): Boolean {
    var start = 0
    while (tokens.getOrNull(start)?.startsWith("-") == true) start += if (tokens[start] in NEXT_FLAGS || tokens[start] in VALUE_FLAGS) 2 else 1
    val first = tokens.getOrNull(start) ?: return false
    val rest = tokens.drop(start + 1)
    if (start > 0 && rest.isNotEmpty() && (first in VERBS || first == "rollout")) return true
    return first == "kubectl" ||
      (first == "k" && rest.firstOrNull()?.let { it in VERBS || it == "rollout" || it.startsWith("-") } == true) ||
      ((first in VERBS || first == "rollout") && rest.any { it.startsWith("-") || ('/' in it && kindOf(it.substringBefore('/')) != null) })
  }

  /**
   * The kubectl command that starts the pasted line [tokens], without what the shell does next
   * (a pipe, another command, a file). A `grep` over a list of names keeps its pattern, as text.
   */
  private fun command(tokens: List<String>): List<IndexedValue<String>> {
    val all = tokens.withIndex().toList()
    val end = tokens.indices.firstOrNull { i -> tokens[i] == "--" || SHELL.any { tokens[i].startsWith(it) } || tokens[i].endsWith(";") } ?: return all
    val command = all.take(end) + listOfNotNull(tokens[end].takeIf { it != ";" && it.endsWith(";") }?.let { IndexedValue(end, it.trimEnd(';')) })
    val lists = command.firstOrNull { it.value in VERBS }?.value == "get" && command.none { it.value.startsWith("-o") || it.value.startsWith("--output") }
    if (!lists || tokens[end] != "|" || tokens.getOrNull(end + 1) != "grep") return command
    val after = all.drop(end + 2)
    val pattern = after.firstOrNull { !it.value.startsWith("-") }?.let { IndexedValue(it.index, it.value.trim('\'', '"')) }?.takeIf { p -> after.none { it.value.startsWith("-") && 'v' in it.value } && NAME.matches(p.value) }
    return command + listOfNotNull(pattern)
  }

  /** The labels a selector asks a value of (`app=web,tier==front`); a requirement of another form narrows nothing. */
  private fun selector(text: String): Map<String, String> =
    text
      .trim('\'', '"')
      .split(',')
      .filter { '=' in it && "!=" !in it }
      .associate { it.substringBefore('=') to it.substringAfter('=').removePrefix("=") }

  /** The requirements of a selector that [selector] does not read (`env!=dev`), as a flag; null when it reads them all. */
  private fun unread(text: String): String? = text.trim('\'', '"').split(',').filter { it.isNotEmpty() && ('=' !in it || "!=" in it) }.joinToString(",").ifEmpty { null }?.let { "-l $it" }

  /** The kind [word] names: by its short name, else by its name or its plural. */
  private fun kindOf(word: String): String? = kindFor(word) ?: ResourceTypes.forWord(word)?.kind

  /** `deploy/web` as a kind and a name, by the short or the full name of the kind; `web` alone names any kind. */
  fun named(word: String): KindName? {
    if (word.isEmpty()) return null
    if ('/' !in word) return KindName(null, word)
    val (k, name) = word.substringBefore('/') to word.substringAfter('/')
    if (name.isEmpty()) return null
    return KindName(kindOf(k) ?: k, name)
  }

  /** How a query names [o] after `of:` or `uses:`. */
  fun token(o: IndexedObject): String = short(o.kind) + "/" + o.name

  /**
   * The index of a cluster: its pods with their machine, address and problem, then [others] (the
   * metadata of every other indexed kind) with workloads marked failing through their pods and
   * nodes carrying their addresses from [nodeAddresses] and their pool from [nodePools]. A workload short of pods with no pod to
   * blame, as Now lists it from [replicas] and [workloadWarnings] at [now], is failing too; a pod of a Job of [jobsOver]
   * ([JobHistory.over]) is not. The [failedJobs] ([JobHistory.failed]) and their CronJobs are, with or without a pod left.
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
    failedJobs: List<JobRun> = emptyList(),
  ): List<IndexedObject> {
    val kubePods = pods.map { it.asPod() }
    val short = Attention.shortWorkloads(replicas, kubePods, workloadWarnings, now).filterIsInstance<AttentionItem.ShortWorkload>().associateBy { it.workload }
    return withProblems(kubePods, others.map { if (it.kind == "Node") it.copy(addresses = nodeAddresses[it.name].orEmpty(), pool = nodePools[it.name]) else it }, short, jobsOver, failedJobs)
  }

  /** Pods with their machine and problem, and workloads marked failing through their pods, as [short] of them or among [failedJobs]. */
  private fun withProblems(pods: List<KubePod>, others: List<IndexedObject>, short: Map<WorkloadRef, AttentionItem.ShortWorkload>, jobsOver: Set<Pair<String, String>>, failedJobs: List<JobRun>): List<IndexedObject> {
    val troubles = pods.filterNot { Attention.ofJobOver(it, jobsOver) }.mapNotNull { p -> (p.problem ?: if (p.isUnschedulable) "Unschedulable" else null)?.let { p to it } }
    val byWorkload = troubles.groupBy({ it.first.workload }, { it.second })
    val failed = failedJobs.flatMap { j -> listOfNotNull(WorkloadRef("Job", j.namespace, j.name), j.cronJob?.let { WorkloadRef("CronJob", j.namespace, it) }) }.toSet()
    val workloads =
      others.map { o ->
        val ref = o.namespace?.let { WorkloadRef(o.kind, it, o.name) }
        val reasons = ref?.let { byWorkload[it] }
        val shortOf = ref?.let { short[it] }
        when {
          reasons != null -> o.copy(problem = "${reasons.size} pod${if (reasons.size > 1) "s" else ""} ${reasons.first()}")
          shortOf != null -> o.copy(problem = "${shortOf.available}/${shortOf.desired} ${shortOf.cause}")
          ref != null && ref in failed -> o.copy(problem = Jobs.FAILED)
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
  fun search(index: List<IndexedObject>, query: SearchQuery, users: Set<String>? = null, used: (IndexedObject) -> Double = { 0.0 }): List<SearchHit> {
    val owned = query.owner?.let { descendants(index, owners(index, query)) }
    val asked =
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
    val found =
      asked
        .mapNotNull { o -> listOfNotNull(score(o, query.text), byAddress(o, query.text)).maxByOrNull { it.score } }
        .toList()
    // A mistake is looked for only when nothing holds the text itself, so a search that finds something costs nothing more.
    val hits = if (found.any { it.score >= SUBSTRING }) found else close(asked, query.text).let { near -> near + found.filter { f -> near.none { it.obj === f.obj } }.map { it.copy(matched = letters(it.obj.name, query.text)) } }
    // Letters-in-order matches only help when nothing contains the text itself.
    val kept = if (hits.any { it.score >= SUBSTRING }) hits.filter { it.score >= SUBSTRING } else hits
    if (query.text.isEmpty()) return kept.sortedWith(compareBy<SearchHit> { it.obj.namespace.orEmpty() }.thenBy { it.obj.kind }.thenBy { it.obj.name })
    // What is used comes first among names that hold the text the same way, never before one that holds it better.
    val several = ' ' in query.text
    return kept
      .map { Ranked(it, if (several) it.score else tier(it.score), used(it.obj)) }
      .sortedWith(compareByDescending<Ranked> { it.tier }.thenByDescending { it.used }.thenByDescending { it.hit.score }.thenBy { it.hit.obj.name.length }.thenBy { it.hit.obj.name })
      .map { it.hit }
  }

  private class Ranked(val hit: SearchHit, val tier: Int, val used: Double)

  /** How a name holds the text, from its [score]: it is the text, starts with it, holds it, or only has its letters. */
  private fun tier(score: Int): Int = if (score >= WHOLE) 3 else if (score >= START) 2 else if (score >= SUBSTRING) 1 else 0

  /** The objects of [asked] whose name, or namespace for a word among several, is near every word of [text]. */
  private fun close(asked: Sequence<IndexedObject>, text: String): List<SearchHit> {
    val words = text.split(' ').filter { it.isNotEmpty() }.map { it to Typos(it) }
    if (words.none { it.second.allowed > 0 }) return emptyList()
    return asked
      .mapNotNull { o ->
        val name = o.name.lowercase()
        var edits = 0
        val marks = mutableListOf<IntRange>()
        val inNamespace = mutableListOf<IntRange>()
        var whole = true
        for ((word, typos) in words) {
          val at = name.indexOf(word)
          if (at >= 0) {
            marks += at until at + word.length
            continue
          }
          val namespace = if (words.size > 1) o.namespace?.lowercase().orEmpty() else ""
          val within = namespace.indexOf(word)
          if (within >= 0) {
            inNamespace += within until within + word.length
            continue
          }
          val near = typos.find(name)
          if (near == null) {
            val there = typos.find(namespace) ?: return@mapNotNull null
            edits += there.edits
            inNamespace += there.range
            continue
          }
          edits += near.edits
          whole = whole && near.whole
          marks += near.range
        }
        SearchHit(o, (CLOSE - 20 * edits + (if (whole) 10 else 0)).coerceAtLeast(LETTERS + 1) + (KIND_WEIGHT[o.kind] ?: 0), marks, close = true, inNamespace = inNamespace)
      }
      .toList()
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
  private fun scoreWords(o: IndexedObject, words: List<String>): SearchHit? {
    score(o, words.joinToString("-"))?.takeIf { it.score >= SUBSTRING }?.let { return it }
    val namespace = o.namespace.orEmpty().lowercase()
    var total = 0
    val marks = mutableListOf<IntRange>()
    val inNamespace = mutableListOf<IntRange>()
    for (w in words) {
      val byName = score(o, w)?.takeIf { it.score >= SUBSTRING }
      total +=
        when {
          byName != null -> byName.score.also { marks += byName.matched }
          w in namespace -> (SUBSTRING / 2).also { inNamespace += namespace.indexOf(w).let { at -> at until at + w.length } }
          else -> return null
        }
    }
    return SearchHit(o, (total / words.size).coerceAtMost(SUBSTRING + 299).coerceAtLeast(SUBSTRING), marks, inNamespace = inNamespace)
  }

  /** Higher is better: exact, then prefix, then substring, then letters in order. */
  private fun score(o: IndexedObject, text: String): SearchHit? {
    if (text.isEmpty()) return SearchHit(o, 1)
    if (' ' in text) return scoreWords(o, text.split(' '))
    val name = o.name.lowercase()
    val kindBonus = KIND_WEIGHT[o.kind] ?: 0
    if (name == text) return SearchHit(o, WHOLE + kindBonus, listOf(name.indices))
    if (name.startsWith(text)) return SearchHit(o, START + kindBonus, listOf(0 until text.length))
    val at = name.indexOf(text)
    if (at >= 0) return SearchHit(o, (600 + kindBonus - at).coerceAtLeast(SUBSTRING), listOf(at until at + text.length))
    var j = 0
    for (c in name) if (j < text.length && c == text[j]) j++
    return if (j == text.length) SearchHit(o, LETTERS + kindBonus) else null
  }

  /** Where the letters of [text], one after the other, are in [name]: letters side by side are one place. */
  private fun letters(name: String, text: String): List<IntRange> {
    val places = mutableListOf<IntRange>()
    var j = 0
    for (i in name.indices) {
      if (j == text.length) break
      if (name[i].lowercaseChar() != text[j]) continue
      j++
      if (places.lastOrNull()?.last == i - 1) places[places.lastIndex] = places.last().first..i else places += i..i
    }
    return if (j == text.length) places else emptyList()
  }

  /** An exact address ranks with an exact name; the start of one with a name's prefix. A port after it is left out. */
  private fun byAddress(o: IndexedObject, typed: String): SearchHit? {
    if (typed.isEmpty() || o.addresses.isEmpty()) return null
    val address = IpRange.plain(typed)
    val text = WITH_PORT.matchEntire(address)?.groupValues?.drop(1)?.first { it.isNotEmpty() } ?: address
    val kindBonus = KIND_WEIGHT[o.kind] ?: 0
    o.addresses.firstOrNull { IpRange.same(it, text) }?.let { return SearchHit(o, WHOLE + kindBonus, via = it) }
    return o.addresses.firstOrNull { it.startsWith(text) }?.let { SearchHit(o, START + kindBonus, via = it) }
  }

  /** An address as a log writes it, with its port: `10.0.0.7:8080`, `[fd00::5]:8080`. */
  private val WITH_PORT = Regex("""((?:\d{1,3}\.){3}\d{1,3}):\d*|\[([0-9a-f:.]+)](?::\d*)?""")

  /** Workloads rank above the pods, services and configs that share their name. */
  private val KIND_WEIGHT = mapOf("Deployment" to 30, "StatefulSet" to 30, "DaemonSet" to 30, "Service" to 10, "Pod" to 5, "Node" to 25, "Namespace" to 20)

  private const val WHOLE = 1000
  private const val START = 800
  private const val SUBSTRING = 300

  /** A name near the text ranks under one that holds it, and over one that only has its letters in order. */
  private const val CLOSE = 255
  private const val LETTERS = 200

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

  /** The verbs of kubectl, and those of its `rollout`, that a kind follows. */
  private val KIND_VERBS =
    setOf("get", "describe", "edit", "delete", "top", "scale", "patch", "label", "annotate", "explain", "expose", "autoscale", "restart", "status", "history", "undo", "pause", "resume")

  private val VERBS = KIND_VERBS + setOf("logs", "exec", "port-forward", "attach", "debug", "cordon", "uncordon", "drain")

  /** The flags read from a line, with their value in the next word. */
  private val NEXT_FLAGS = setOf("-n", "--namespace", "-l", "--selector")

  /** The flags that ask another cluster or fewer objects, which no word of a query says. */
  private val ELSEWHERE = setOf("--context", "--cluster", "--kubeconfig", "-s", "--server", "--field-selector")

  /** Where a shell ends one command, at the start of a word. */
  private val SHELL = listOf("|", "&", ";", ">", "2>", "<")

  /** A piece of a name, and no regular expression. */
  private val NAME = Regex("[A-Za-z0-9][A-Za-z0-9-]*")

  /** The flags of kubectl whose value is the next word, but for the namespace and the selector. */
  private val VALUE_FLAGS =
    setOf(
      "-o", "--output", "-c", "--container", "--context", "--cluster", "--user", "--kubeconfig", "-s", "--server", "--token", "--as", "--as-group", "--request-timeout", "--field-selector", "--sort-by", "-L", "--label-columns",
      "--tail", "--since", "--since-time", "--max-log-requests", "--limit-bytes", "--grace-period", "--timeout", "--replicas", "--type", "--patch", "--image", "--target", "--address", "--to-revision", "--revision", "--subresource", "--template",
    )

  /** `8080:80` and `:80`, as a port-forward takes them. */
  private val PORTS = Regex("\\d*:\\d+")
}
