package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.TxtIOException
import casa.nerds.lookout.text.txt
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** A list the app reads: [resource] of the API [group], in every namespace when [namespaced], else one list for the cluster. */
data class Listed(val group: String, val resource: String, val namespaced: Boolean = true) {
  constructor(type: ResourceType) : this(type.group, type.plural, type.namespaced)

  companion object {
    val PODS = Listed("", "pods")
    val EVENTS = Listed("", "events")
    val SERVICES = Listed("", "services")
    val CLAIMS = Listed("", "persistentvolumeclaims")
    val JOBS = Listed("batch", "jobs")
    val NODES = Listed("", "nodes", namespaced = false)
    val NAMESPACES = Listed("", "namespaces", namespaced = false)

    /** The lists asked about when a connection opens: what every tab reads first. */
    val ASKED_FIRST = listOf(PODS, EVENTS, NODES, NAMESPACES)
  }
}

/** A list the credentials may not read: refused across the cluster and in every namespace tried, or a list without namespaces refused. */
class ListRefusedException(val what: Listed, cause: Throwable? = null) : TxtIOException(txt(R.string.read_list_refused, what.resource), cause)

/** Nothing has told yet what the credentials may read: no access review answered and no list reached the API server. */
class AccessUnknownException : TxtIOException(txt(R.string.read_access_unknown))

/** What the credentials may do in one namespace, as a SelfSubjectRulesReview answers. */
data class NamespaceRules(
  /** The API server could not tell every rule (a webhook authorizer, say): a list not found here may still be allowed. */
  val incomplete: Boolean,
  val rules: List<ResourceRule>,
) {
  /** Whether [what] may be listed in the namespace; what the rules leave open is tried. */
  fun mayList(what: Listed): Boolean = incomplete || rules.any { it.lists(what) }

  /** Whether any list of the namespace may be read; true when the rules are not all told. Rights on the kinds without a namespace, given in every one, tell nothing of it. */
  val mayRead: Boolean
    get() = incomplete || rules.any { it.listsInside }

  /** Whether [right] is given, or may be: true when the rules are not all told. */
  fun allows(right: Right): Boolean = incomplete || rules.any { it.allows(right) }

  /** Whether anything may be changed in the namespace, be it one kind or one object; true when the rules are not all told. */
  val mayWrite: Boolean
    get() = incomplete || rules.any { it.writes }

  companion object {
    /** Nothing known: every list is tried. */
    val UNKNOWN = NamespaceRules(incomplete = true, rules = emptyList())

    /** The answer of the API server to a SelfSubjectRulesReview, a JSON object. */
    fun parse(body: String): NamespaceRules {
      val status = KubeClient.json.decodeFromString(RulesReview.serializer(), body).status
      return NamespaceRules(status.incomplete, status.resourceRules)
    }
  }
}

@Serializable
data class ResourceRule(
  val verbs: List<String> = emptyList(),
  val apiGroups: List<String> = emptyList(),
  val resources: List<String> = emptyList(),
  val resourceNames: List<String> = emptyList(),
) {
  /** A rule held to named objects does not allow a list of them all. */
  fun lists(what: Listed): Boolean =
    resourceNames.isEmpty() && ("list" in verbs || "*" in verbs) && (what.group in apiGroups || "*" in apiGroups) && (what.resource in resources || "*" in resources)

  /** Whether it lets list a kind that has namespaces, as far as the kind is known. */
  val listsInside: Boolean
    get() = resourceNames.isEmpty() && ("list" in verbs || "*" in verbs) && apiGroups.any { it !in REVIEWS } && resources.any { ResourceTypes.forWord(it)?.namespaced != false }

  /** Whether it gives [right]; one held to named objects does when the object is not picked yet. `*` holds the subresources too. */
  fun allows(right: Right): Boolean =
    (right.verb in verbs || "*" in verbs) &&
      (right.group in apiGroups || "*" in apiGroups) &&
      (right.resource in resources || "*" in resources || (right.resource.contains('/') && "*/" + right.resource.substringAfter('/') in resources)) &&
      (resourceNames.isEmpty() || right.name == null || right.name in resourceNames)

  /** Whether it allows more than reading, on whatever it names. */
  val writes: Boolean
    get() = verbs.any { it !in READS } && apiGroups.any { it !in REVIEWS }
}

/** The groups every account may post to, to ask about itself: that changes nothing. */
private val REVIEWS = setOf("authorization.k8s.io", "authentication.k8s.io")

private val READS = setOf("get", "list", "watch")

@Serializable private data class RulesReview(val status: RulesStatus = RulesStatus())

@Serializable private data class RulesStatus(val incomplete: Boolean = false, val resourceRules: List<ResourceRule> = emptyList())

/** What the cluster page and the Machines tab tell of the access of a connection. */
data class AccessView(
  /** Pods can be listed across the cluster: nothing is narrowed to namespaces. */
  val everyNamespace: Boolean,
  /** The namespaces read in place of the cluster: the one of the kubeconfig context first, or `default` when it names none ([byDefault]), then those the person added. */
  val namespaces: List<String>,
  /** Nodes can be listed. */
  val nodes: Boolean,
  /** The lists refused across the cluster so far: read in the namespaces instead, or not at all. */
  val refused: Set<Listed> = emptySet(),
  /** Those of [refused] that at least one of [namespaces] refuses too. */
  val inPart: Set<Listed> = emptySet(),
  /** `default` is among [namespaces] because the kubeconfig context names no namespace. */
  val byDefault: Boolean = false,
  /** Those of [namespaces] that let nothing be read of what the cluster refuses: naming them gave nothing. */
  val closed: Set<String> = emptySet(),
  /** The one of [closed] the kubeconfig context names, while another of [namespaces] is read: what it refuses is no part missing. */
  val aside: String? = null,
) {
  /** Whether [what] is not read whole even where Lookout looks: refused across the cluster, and not made up for by every one of [namespaces]. */
  fun missing(what: Listed): Boolean = what in refused && (!what.namespaced || namespaces.isEmpty() || what in inPart)

  /** Some list was refused across the cluster: what Lookout shows of it may not be all there is. */
  val limited: Boolean
    get() = !everyNamespace || !nodes || refused.isNotEmpty()
}

/**
 * What the credentials of one connection may list, learned as the lists are read and kept with
 * it. A list the cluster refuses as a whole (403, or a SelfSubjectAccessReview that says so) is
 * read in each of [namespaces] in its place; a list that has no namespaces (nodes), or that no
 * namespace lets read, is refused ([ListRefusedException]): never an empty list.
 *
 * A refusal is not for good: an API server that starts refuses for a moment what it allows, and a
 * person may be given a role meanwhile. The list is asked across the cluster again after
 * [ASK_AGAIN_FIRST], then after twice as long each time, [ASK_AGAIN_MOST] at most.
 *
 * [home] is the namespace kubectl reads, read before those the person added ([namespaces]): the
 * one the kubeconfig context names, or `default` when it names none ([named] false), then only
 * while it lets be listed what the cluster refuses.
 */
class Access(private val server: String, private val http: OkHttpClient, private val clock: () -> Long = { System.nanoTime() / 1_000_000 }, private val home: String? = null, private val named: Boolean = true, private val namespaces: suspend () -> List<String>) {
  /** The refusal of a list at [at], which holds for [holds] ms: until then the list is not asked across the cluster. */
  private class Refusal(val at: Long, val holds: Long)

  /** The lists refused across the cluster. */
  private val refused = ConcurrentHashMap<Listed, Refusal>()

  /** The lists one of the namespaces read in place of the cluster refused, when they were last read. */
  private val inPart: MutableSet<Listed> = ConcurrentHashMap.newKeySet()

  /** The API server's first 403 for each list refused across the cluster, the cause of a later refusal. */
  private val refusals = ConcurrentHashMap<Listed, KubeApiException>()

  /** The rules of each namespace and when they were asked. */
  private val rules = ConcurrentHashMap<String, Pair<Long, NamespaceRules>>()
  private val learning = Mutex()

  /** Whether the pods of a namespace may be listed, and when that was asked: by one caller at a time for each ([asking]). */
  private val podsOf = ConcurrentHashMap<String, Pair<Long, Boolean>>()
  private val asking = ConcurrentHashMap<String, Mutex>()

  /** The namespaces that answered a list. */
  private val answered: MutableSet<String> = ConcurrentHashMap.newKeySet()
  private val who = Mutex()
  private var whoAsked = false
  private var user: String? = null
  @Volatile private var asked = false

  /** Whether the API server told anything: an access review answered, or a list was answered or refused. */
  @Volatile private var learned = false

  /**
   * [read] across the cluster (null), or once per namespace when the cluster refuses that: the
   * answers by namespace. A namespace that refuses the list is left out. A list without
   * namespaces, or one no namespace answers, throws [ListRefusedException]; any other failure is
   * thrown as it came.
   */
  suspend fun <T> perScope(what: Listed, read: suspend (namespace: String?) -> T): Map<String?, T> {
    askOnce()
    val before = refused[what]
    if (before == null || clock() - before.at >= before.holds) {
      try {
        return mapOf<String?, T>(null to read(null)).also {
          learned = true
          refused -= what
          refusals -= what
          inPart -= what
        }
      } catch (e: KubeApiException) {
        if (e.code != FORBIDDEN) throw e
        learned = true
        refusals.putIfAbsent(what, e)
        refused[what] = Refusal(clock(), before?.let { minOf(it.holds * 2, ASK_AGAIN_MOST) } ?: ASK_AGAIN_FIRST)
      }
    }
    val said = refusals[what]
    if (!what.namespaced) throw ListRefusedException(what, said)
    // A namespace's 403 tells why when an access review kept the list from being asked across the cluster (no credentials reached the server, say).
    val inNamespace = AtomicReference<KubeApiException?>()
    val asked = inPlace()
    val answers: Map<String?, T> = coroutineScope {
      asked
        .map { namespace ->
          async {
            if (!rulesOf(namespace).mayList(what)) return@async null
            try {
              (namespace to read(namespace)).also {
                learned = true
                answered += namespace
              }
            } catch (e: KubeApiException) {
              if (e.code != FORBIDDEN) throw e
              learned = true
              inNamespace.compareAndSet(null, e)
              null
            }
          }
        }
        .awaitAll()
        .filterNotNull()
        .toMap()
    }
    val left = asked.filter { it !in answers }
    val spared = if (left.isEmpty()) null else aside(asked)
    if (left.any { it != spared }) inPart += what else inPart -= what
    if (answers.isEmpty()) throw ListRefusedException(what, said ?: inNamespace.get())
    return answers
  }

  /** The items of [what] the credentials may read: the whole list, or those of each namespace one after the other. */
  suspend fun <T> list(what: Listed, read: suspend (namespace: String?) -> List<T>): List<T> = perScope(what, read).values.let { Kept.of(it.flatten(), it.toList()) }

  /** Whether the last list of [what] left out a namespace the credentials may not read. */
  fun leftOut(what: Listed): Boolean = what in inPart

  /**
   * What is known of the access by now, asking the API server first when nothing was asked yet.
   * Fails ([AccessUnknownException]) while the API server told nothing: offline, a full access
   * would be claimed from no answer at all.
   */
  suspend fun view(): AccessView {
    askOnce()
    if (!learned) throw AccessUnknownException()
    val added = namespaces()
    val read = if (refused.isEmpty()) (listOfNotNull(home.takeIf { named }) + added).distinct() else inPlace()
    val everyNamespace = !refused.containsKey(Listed.PODS)
    return AccessView(
      everyNamespace = everyNamespace,
      namespaces = read,
      nodes = !refused.containsKey(Listed.NODES),
      refused = refused.keys.toSet(),
      inPart = inPart.toSet(),
      byDefault = !named && home in read && home !in added,
      closed = if (everyNamespace) emptySet() else coroutineScope { read.map { namespace -> async { namespace.takeIf { closed(it) } } }.awaitAll().filterNotNull().toSet() },
      aside = if (everyNamespace) null else aside(read),
    )
  }

  /** The namespaces read in place of the cluster. */
  private suspend fun inPlace(): List<String> = (listOfNotNull(home?.takeIf { named || opens(it) }) + namespaces()).distinct()

  /**
   * Whether [namespace] lets be listed something the cluster refuses. Rules that are not all told
   * leave it open: its pods are then asked about.
   */
  private suspend fun opens(namespace: String): Boolean {
    val known = rulesOf(namespace)
    return known.listARefused() || (known.incomplete && refused.containsKey(Listed.PODS) && mayListPods(namespace) == true)
  }

  /** Whether [namespace] lets nothing be listed of what the cluster refuses, as far as it is told. */
  private suspend fun closed(namespace: String): Boolean {
    if (namespace in answered) return false
    val known = rulesOf(namespace)
    return !known.listARefused() && (!known.incomplete || mayListPods(namespace) == false)
  }

  /** Whether they let a list the cluster refuses be read: the rules of a namespace hold the rights given across the cluster too, which bring nothing more there. */
  private fun NamespaceRules.listARefused(): Boolean = refused.keys.any { list -> list.namespaced && rules.any { it.lists(list) } }

  /** [home], when it is closed and another of [read] is not: the kubeconfig names it, and the person reads elsewhere. */
  private suspend fun aside(read: List<String>): String? = home?.takeIf { it in read && read.size > 1 && closed(it) && read.any { other -> other != it && !closed(other) } }

  /** Whether the pods of [namespace] may be listed, asked every [ASK_AGAIN_MOST] at most; null when the API server does not say. */
  private suspend fun mayListPods(namespace: String): Boolean? =
    asking.getOrPut(namespace) { Mutex() }.withLock {
      podsOf[namespace]?.takeIf { (at, _) -> clock() - at < ASK_AGAIN_MOST }?.second ?: runCatching { mayList(Listed.PODS, namespace) }.getOrNull()?.also { podsOf[namespace] = clock() to it }
    }

  /**
   * What the credentials may do in [namespace]; [NamespaceRules.UNKNOWN] when the API server does
   * not say. Null for the objects without a namespace: the rules of any namespace hold those given
   * across the cluster too, so those of the first one read are used.
   */
  suspend fun rules(namespace: String?): NamespaceRules = rulesOf(namespace ?: home ?: namespaces().firstOrNull() ?: DEFAULT)

  /** Whether any list of [namespace] may be read ([NamespaceRules.mayRead]), asked now: a role may just have been given. */
  suspend fun mayRead(namespace: String): Boolean {
    rules -= namespace
    return rulesOf(namespace).mayRead
  }

  /**
   * One SelfSubjectAccessReview per list of [Listed.ASKED_FIRST], once: a list refused there is
   * read by namespace at once. A review that fails teaches nothing, and the list is tried.
   */
  private suspend fun askOnce() {
    if (asked) return
    learning.withLock {
      if (asked) return
      coroutineScope {
        Listed.ASKED_FIRST.map { what ->
            async {
              val allowed = runCatching { mayList(what) }.getOrNull() ?: return@async
              learned = true
              if (!allowed) refused[what] = Refusal(clock(), ASK_AGAIN_FIRST)
            }
          }
          .awaitAll()
      }
      asked = true
    }
  }

  /**
   * The user the API server takes these credentials for, themselves and not whom they act as;
   * null when it does not say (before Kubernetes 1.28). Asked once, and again after an answer
   * that says nothing of who it is: too many requests, or a server that fails. Fails when it
   * cannot be reached.
   */
  suspend fun user(): String? =
    who.withLock {
      if (!whoAsked) {
        val review = buildJsonObject {
          put("apiVersion", "$AUTHENTICATION/v1")
          put("kind", "SelfSubjectReview")
        }
        try {
          user = KubeClient.json.parseToJsonElement(post("selfsubjectreviews", review.toString(), AUTHENTICATION, unmasked = true)).at("status", "userInfo", "username")?.text()?.ifBlank { null }
          whoAsked = true
        } catch (e: KubeApiException) {
          whoAsked = e.code != TOO_MANY && e.code < SERVER_ERROR
        }
      }
      user
    }

  private suspend fun rulesOf(namespace: String): NamespaceRules {
    rules[namespace]?.let { (at, known) -> if (clock() - at < ASK_AGAIN_MOST) return known }
    return (runCatching { reviewRules(namespace) }.getOrNull() ?: NamespaceRules.UNKNOWN).also { rules[namespace] = clock() to it }
  }

  /** Whether [what] may be listed in [namespace], or across the cluster without one. */
  private suspend fun mayList(what: Listed, namespace: String? = null): Boolean {
    val review = buildJsonObject {
      put("apiVersion", "authorization.k8s.io/v1")
      put("kind", "SelfSubjectAccessReview")
      putJsonObject("spec") {
        putJsonObject("resourceAttributes") {
          put("verb", "list")
          put("group", what.group)
          put("resource", what.resource)
          namespace?.let { put("namespace", it) }
        }
      }
    }
    return KubeClient.json.decodeFromString(AccessReview.serializer(), post("selfsubjectaccessreviews", review.toString())).status.allowed
  }

  private suspend fun reviewRules(namespace: String): NamespaceRules {
    val review = buildJsonObject {
      put("apiVersion", "authorization.k8s.io/v1")
      put("kind", "SelfSubjectRulesReview")
      putJsonObject("spec") { put("namespace", namespace) }
    }
    return NamespaceRules.parse(post("selfsubjectrulesreviews", review.toString()))
  }

  /** What the API server answers to a review; [unmasked], of the credentials themselves when they act as another. */
  private suspend fun post(resource: String, body: String, group: String = AUTHORIZATION, unmasked: Boolean = false): String =
    withContext(Dispatchers.IO) {
      val request = Request.Builder().url(ApiPath.url(server, "/apis/$group/v1/$resource")).header("Accept", "application/json").post(body.toRequestBody("application/json".toMediaType())).apply { if (unmasked) tag(Impersonation.Unmasked::class.java, Impersonation.Unmasked) }.build()
      http.newCall(request).execute().use { response ->
        if (!response.isSuccessful) throw KubeApiException.from(response)
        response.body.string()
      }
    }

  companion object {
    /** The namespace kubectl reads when the context names none. */
    const val DEFAULT = "default"
    private const val FORBIDDEN = 403
    private const val TOO_MANY = 429
    private const val SERVER_ERROR = 500
    private const val AUTHORIZATION = "authorization.k8s.io"
    private const val AUTHENTICATION = "authentication.k8s.io"

    /** How long a first refusal across the cluster holds: about one poll, so what an API server refuses as it starts is read whole soon after. */
    const val ASK_AGAIN_FIRST = 25_000L

    /** How long a refusal holds at most, and the rules of a namespace. */
    const val ASK_AGAIN_MOST = 5 * 60_000L

    /** A namespace name as the API server takes one: a DNS label. */
    fun isNamespaceName(name: String): Boolean = name.length <= 63 && Regex("[a-z0-9]([-a-z0-9]*[a-z0-9])?").matches(name)
  }
}
