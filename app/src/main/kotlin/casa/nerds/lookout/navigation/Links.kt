package casa.nerds.lookout.navigation

import androidx.navigation3.runtime.NavKey
import casa.nerds.lookout.kube.ResourceTypes
import casa.nerds.lookout.store.StoredCluster
import java.io.ByteArrayOutputStream
import java.net.URI
import java.net.URISyntaxException

/** The page a `lookout://` link names. */
sealed interface LinkTarget {
  data object Now : LinkTarget

  data object Alerts : LinkTarget

  data object Machines : LinkTarget

  data object Events : LinkTarget

  /** The search on [query], as typed in its field; ready to type when it is empty. */
  data class Search(val query: String = "") : LinkTarget

  /** [name] and [about], the object it was on, are what is told of an alert that is over by the time of the tap. */
  data class Alert(val fingerprint: String, val name: String? = null, val about: Object? = null) : LinkTarget

  /** [namespace] is null for a cluster-scoped kind; [group] tells kinds of the same name apart. */
  data class Object(val kind: String, val namespace: String?, val name: String, val group: String? = null) : LinkTarget

  data class Logs(val namespace: String, val pod: String) : LinkTarget

  data class Machine(val node: String) : LinkTarget

  /** Every object of a kind; [group] as for [Object]. */
  data class Kind(val kind: String, val group: String? = null) : LinkTarget

  /** The schema of a kind, built-in or not, at [version] or the one the cluster prefers, with [field] (a path) unfolded; [group] as for [Object]. */
  data class Explain(val kind: String, val group: String? = null, val version: String? = null, val field: String? = null) : LinkTarget
}

/** A parsed link: its page, and the cluster it asks for (a context name or a server address) when it names one, with the address of its [server] when it tells it apart. */
data class DeepLink(val target: LinkTarget, val cluster: String? = null, val server: String? = null)

/** The tab a linked page belongs to, and the screens to put over it, the linked page last; [typing] opens the keyboard on the search of Browse. */
data class LinkRoute(val tab: TopLevel, val stack: List<NavKey>, val typing: Boolean = false)

/** What to do with a link that came in. */
sealed interface LinkPlan {
  data class Open(val route: LinkRoute) : LinkPlan

  /** The link names [cluster], which is stored and not the one in use: switching is the owner's call. */
  data class Ask(val cluster: StoredCluster, val route: LinkRoute) : LinkPlan

  /** Not a link Lookout reads; [link] is cut short for showing. */
  data class Unknown(val link: String) : LinkPlan

  /** The link names a cluster that is not stored on the phone. */
  data class NoCluster(val name: String) : LinkPlan
}

/**
 * The `lookout://` links: `lookout://<page>/<names…>?cluster=<context or server>`, with `&server=`
 * where two clusters share a context name. A link names a
 * page and nothing else: no link carries an action, so following one only ever navigates.
 */
object Links {
  const val SCHEME = "lookout"

  private const val MAX_LENGTH = 2048
  private const val SHOWN_LENGTH = 120
  private const val NOT_IN_A_NAME = "/%?#\\"

  /** The parameters that only tell more of an alert: one that does not read is left out. */
  private val TOLD = setOf("name", "object")

  /** The parameters a search takes. */
  private val SEARCH = setOf("q", "cluster", "server")

  /** The link [text] holds, or null when it is not one Lookout reads. */
  fun parse(text: String): DeepLink? {
    val trimmed = text.trim()
    if (trimmed.length > MAX_LENGTH) return null
    // A template writes the name of an alert as it is, spaces and all: what follows the page is read apart.
    val uri =
      try {
        URI(trimmed.substringBefore('?'))
      } catch (_: URISyntaxException) {
        return null
      }
    if (!uri.scheme.equals(SCHEME, ignoreCase = true)) return null
    val page = uri.rawAuthority?.lowercase() ?: return null
    val path = uri.rawPath.orEmpty().removePrefix("/").removeSuffix("/")
    val names = if (path.isEmpty()) emptyList() else path.split('/').map { name(it) ?: return null }
    val asked = query(trimmed.substringAfter('?', ""))
    val query = asked.mapNotNull { (key, value) -> decode(value)?.let { key to it } }.toMap()
    // Without the cluster it names, a link would open in the one in use.
    if (asked.keys.any { it !in query && it !in TOLD }) return null
    val target =
      when (page) {
        "now" -> if (names.isEmpty()) LinkTarget.Now else null
        "alerts" -> if (names.isEmpty()) LinkTarget.Alerts else null
        "machines" -> if (names.isEmpty()) LinkTarget.Machines else null
        "events" -> if (names.isEmpty()) LinkTarget.Events else null
        // A bare "&" of the words ends them: a search cut short would list more than was asked.
        "search" -> if (names.isEmpty() && query.keys.all { it in SEARCH }) LinkTarget.Search(query["q"].orEmpty().trim()) else null
        "alert" -> if (names.size == 1) LinkTarget.Alert(names[0], query["name"]?.takeIf { it.isNotBlank() }?.let(::shown), query["object"]?.let { objectAt(it.split('/').map { part -> name(part) ?: return@let null }) }) else null
        "object" -> objectAt(names)
        "logs" -> if (names.size == 2) LinkTarget.Logs(names[0], names[1]) else null
        "machine" -> if (names.size == 1) LinkTarget.Machine(names[0]) else null
        // The page of a kind lists custom kinds only: a built-in kind is Search's to list.
        "kind" -> if (names.size == 1) kindOf(names[0]).let { (kind, group) -> named(kind, group).let { (k, g) -> if (g == null && ResourceTypes.forWord(k) != null) null else LinkTarget.Kind(k, g) } } else null
        "explain" -> if (names.size in 1..2) kindOf(names[0]).let { (kind, group) -> named(kind, group).let { (k, g) -> LinkTarget.Explain(k, g, names.getOrNull(1), query["field"]?.takeIf { it.isNotBlank() }) } } else null
        else -> null
      } ?: return null
    return DeepLink(target, query["cluster"]?.takeIf { it.isNotBlank() }, query["server"]?.takeIf { it.isNotBlank() })
  }

  /** The link to [target] in the cluster stored as [cluster], at [server] when that name is not enough, as [parse] reads it back. */
  fun text(target: LinkTarget, cluster: String? = null, server: String? = null): String {
    val path =
      when (target) {
        LinkTarget.Now -> "now"
        LinkTarget.Alerts -> "alerts"
        LinkTarget.Machines -> "machines"
        LinkTarget.Events -> "events"
        is LinkTarget.Search -> "search"
        is LinkTarget.Alert -> "alert/" + encode(target.fingerprint)
        // The group goes after the kind, as kubectl writes it: CephBlockPool.ceph.rook.io.
        is LinkTarget.Object -> "object/" + path(target)
        is LinkTarget.Logs -> "logs/" + encode(target.namespace) + "/" + encode(target.pod)
        is LinkTarget.Machine -> "machine/" + encode(target.node)
        is LinkTarget.Kind -> "kind/" + encode(target.kind + (target.group?.takeIf { it.isNotEmpty() }?.let { ".$it" } ?: ""))
        is LinkTarget.Explain -> listOfNotNull("explain", target.kind + (target.group?.takeIf { it.isNotEmpty() }?.let { ".$it" } ?: ""), target.version).joinToString("/") { encode(it) }
      }
    val alert = target as? LinkTarget.Alert
    val words = (target as? LinkTarget.Search)?.query?.ifEmpty { null }
    val query = listOfNotNull(words?.let { "q=" + encode(it) }, (target as? LinkTarget.Explain)?.field?.let { "field=" + encode(it) }, alert?.name?.let { "name=" + encode(it) }, alert?.about?.let { "object=" + path(it) }, cluster?.let { "cluster=" + encode(it) }, server?.let { "server=" + encode(it) })
    return "$SCHEME://$path" + if (query.isEmpty()) "" else query.joinToString("&", prefix = "?")
  }

  /** The link to the object [key] names. */
  fun text(key: ObjectKey, cluster: String?): String = text(LinkTarget.Object(key.kind, key.namespace, key.name, key.group), cluster)

  /**
   * Where [target] opens. An object of an integration opens on the integration's screen, like
   * anywhere else in the app, and a Node on the page of its machine, which a machine link names
   * too.
   * A log opens over its pod's page, so Back from it lands there before anything is read; the
   * page of the pod's workload takes that place once the pod is read ([ownerUnder]).
   */
  fun route(target: LinkTarget): LinkRoute =
    when (target) {
      LinkTarget.Now -> LinkRoute(TopLevel.NOW, emptyList())
      LinkTarget.Alerts -> LinkRoute(TopLevel.NOW, listOf(AlertsKey))
      LinkTarget.Machines -> LinkRoute(TopLevel.ORBIT, emptyList())
      LinkTarget.Events -> LinkRoute(TopLevel.EVENTS, emptyList())
      // The last word is whole: the space after it says so, and offers nothing to complete it.
      is LinkTarget.Search -> if (target.query.isEmpty()) LinkRoute(TopLevel.SEARCH, emptyList(), typing = true) else LinkRoute(TopLevel.SEARCH, listOf(SearchKey(target.query + " ")))
      is LinkTarget.Alert -> LinkRoute(TopLevel.NOW, listOf(AlertLinkKey(target.fingerprint, target.name, target.about?.let { ObjectKey(it.kind, it.namespace, it.name, it.group) })))
      is LinkTarget.Object -> {
        val key = ObjectKey(target.kind, target.namespace, target.name, target.group)
        val screen = integrationScreen(key)
        val machine = machineScreen(key)
        when {
          screen != null -> LinkRoute(TopLevel.NOW, listOf(screen))
          machine != null -> LinkRoute(TopLevel.ORBIT, listOf(machine))
          else -> LinkRoute(TopLevel.SEARCH, listOf(key))
        }
      }
      is LinkTarget.Logs -> LinkRoute(TopLevel.SEARCH, listOf(ObjectKey("Pod", target.namespace, target.pod), LogsKey(target.namespace, target.pod)))
      is LinkTarget.Machine -> LinkRoute(TopLevel.ORBIT, listOf(MachineKey(null, target.node)))
      is LinkTarget.Kind -> LinkRoute(TopLevel.SEARCH, listOf(KindKey(target.kind, target.group)))
      is LinkTarget.Explain -> LinkRoute(TopLevel.SEARCH, listOf(ExplainKey(target.kind, target.group, target.version, target.field)))
    }

  /**
   * The stored cluster [wanted] names: by its context, else by its server address (with or
   * without `https://`), the one of its kubeconfig or the one it was given here. With [at], a server address, one at another server is not the one
   * named. When several match, the one in use wins, so no switch is asked for.
   */
  fun cluster(wanted: String, clusters: List<StoredCluster>, selected: StoredCluster?, at: String? = null): StoredCluster? {
    val named = clusters.filter { it.context == wanted }.ifEmpty { clusters.filter { isAt(it, wanted) } }
    val matches = named.filter { at == null || isAt(it, at) }
    return matches.firstOrNull { it.key == selected?.key } ?: matches.firstOrNull()
  }

  private fun isAt(cluster: StoredCluster, address: String): Boolean = listOfNotNull(cluster.server, cluster.address).any { server(it) == server(address) }

  /** What to do with the link [text], given the stored [clusters] and the one in use. */
  fun plan(text: String, clusters: List<StoredCluster>, selected: StoredCluster?): LinkPlan {
    val link = parse(text) ?: return LinkPlan.Unknown(shown(text))
    val route = route(link.target)
    val named = link.cluster?.let { cluster(it, clusters, selected, link.server) ?: return LinkPlan.NoCluster(shown(listOfNotNull(it, link.server).joinToString(" · "))) }
    return when {
      named != null && named.key != selected?.key -> LinkPlan.Ask(named, route)
      // Without a cluster in use every page is empty: Now says how to add one.
      selected == null -> LinkPlan.Open(route(LinkTarget.Now))
      else -> LinkPlan.Open(route)
    }
  }

  /** A built-in kind is taken in any case and in the plural (`pod`, `pods`); any other kind as written. */
  /** The kind and API group of a link's kind segment, written as kubectl does (`Certificate.cert-manager.io`; a kind has no dot). */
  private fun kindOf(segment: String): Pair<String, String?> {
    val dot = segment.indexOf('.')
    return if (dot > 0) segment.substring(0, dot) to segment.substring(dot + 1) else segment to null
  }

  /** The object [names] spell: its kind, its namespace when it lives in one, its name. */
  private fun objectAt(names: List<String>): LinkTarget.Object? =
    when (names.size) {
      2 -> kindOf(names[0]).let { (kind, group) -> objectOf(kind, null, names[1], group) }
      3 -> kindOf(names[0]).let { (kind, group) -> objectOf(kind, names[1], names[2], group) }
      else -> null
    }

  /** [target] as [objectAt] reads it back. */
  private fun path(target: LinkTarget.Object): String =
    listOfNotNull(target.kind + (target.group?.takeIf { it.isNotEmpty() }?.let { ".$it" } ?: ""), target.namespace, target.name).joinToString("/") { encode(it) }

  private fun objectOf(kind: String, namespace: String?, name: String, group: String?): LinkTarget.Object = named(kind, group).let { (k, g) -> LinkTarget.Object(k, namespace, name, g) }

  /** A built-in kind as Lookout names it, without its group; any other kind as written, with its group. */
  private fun named(kind: String, group: String?): Pair<String, String?> {
    val wanted = group?.takeIf { it.isNotBlank() }
    val builtIn = ResourceTypes.forWord(kind)?.takeIf { wanted == null || wanted == it.group }
    return if (builtIn != null) builtIn.kind to null else kind to wanted
  }

  /** The parameters of [raw] as written, the first of each name; the `+` a template encodes a space of `name` or `q` as is one. */
  private fun query(raw: String): Map<String, String> =
    raw.split('&').filter { it.isNotEmpty() }.reversed().associate { pair ->
      val key = pair.substringBefore('=').lowercase()
      key to pair.substringAfter('=', "").let { if (key == "name" || key == "q") it.replace('+', ' ') else it }
    }

  /**
   * One name of a link's path, or null when it cannot be a name: empty, with a control character,
   * or one that would mean something else in the path of a request, which Kubernetes takes for no name either.
   */
  private fun name(raw: String): String? = decode(raw)?.takeIf { text -> text.isNotBlank() && text != "." && text != ".." && text.none { it in NOT_IN_A_NAME } }

  private fun decode(raw: String): String? {
    val bytes = ByteArrayOutputStream()
    var i = 0
    while (i < raw.length) {
      val c = raw[i]
      if (c == '%') {
        val byte = raw.substring(i + 1, minOf(i + 3, raw.length)).takeIf { it.length == 2 }?.toIntOrNull(16) ?: return null
        bytes.write(byte)
        i += 3
      } else {
        bytes.write(c.toString().toByteArray())
        i++
      }
    }
    return bytes.toByteArray().decodeToString().takeIf { text -> text.none { it.isISOControl() || it == '�' } }
  }

  private fun encode(text: String): String =
    text.toByteArray().joinToString("") { b ->
      val c = b.toInt().toChar()
      if (b >= 0 && (c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in "-._~@:")) c.toString() else "%%%02X".format(b.toInt() and 0xFF)
    }

  private fun server(address: String): String = address.trim().lowercase().removePrefix("https://").trimEnd('/')

  private fun shown(text: String): String = text.trim().filterNot { it.isISOControl() }.let { if (it.length > SHOWN_LENGTH) it.take(SHOWN_LENGTH) + "…" else it }
}
