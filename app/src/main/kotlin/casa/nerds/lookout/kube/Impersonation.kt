package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.data.SaysNextStep
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.TxtIOException
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Who Lookout acts as on a cluster, as `kubectl --as`, `--as-group`, `--as-uid` and
 * `--as-user-extra` do: the API server authorizes each call as [user] in [groups], once it allowed
 * the credentials to impersonate them. Empty, the credentials act as themselves.
 */
@Serializable
data class Impersonation(val user: String? = null, val groups: List<String> = emptyList(), val uid: String? = null, val extra: Map<String, List<String>> = emptyMap()) {
  val empty: Boolean
    get() = user.isNullOrBlank() && groups.isEmpty() && uid.isNullOrBlank() && extra.isEmpty()

  /**
   * What keeps the API server from taking it: groups, a uid or extra fields without a user
   * (`requested ... without impersonating a user`). Null when it may be sent.
   */
  val problem: Txt?
    get() = if (user.isNullOrBlank() && !empty) txt(R.string.act_as_needs_user) else null

  /** The headers of every call, as client-go writes them: one `Impersonate-Group` per group, one `Impersonate-Extra-<key>` per value. */
  fun headers(): List<Pair<String, String>> = buildList {
    user?.takeIf { it.isNotBlank() }?.let { add(USER to it) }
    groups.forEach { add(GROUP to it) }
    uid?.takeIf { it.isNotBlank() }?.let { add(UID to it) }
    extra.forEach { (key, values) -> values.forEach { add(EXTRA + escapeKey(key) to it) } }
  }

  /** Trimmed, blank entries dropped: what is kept and sent. */
  fun cleaned(): Impersonation =
    Impersonation(
      user = user?.trim()?.takeIf { it.isNotEmpty() },
      groups = groups.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
      uid = uid?.trim()?.takeIf { it.isNotEmpty() },
      extra = extra.mapKeys { it.key.trim() }.filterKeys { it.isNotEmpty() }.mapValues { (_, v) -> v.map { it.trim() }.filter { it.isNotEmpty() } }.filterValues { it.isNotEmpty() },
    )

  /** The groups as they are typed: separated by commas. */
  val groupsText: String
    get() = groups.joinToString(", ")

  /** The extra fields as they are typed: one `key=value` a line, as `kubectl --as-user-extra` takes them. */
  val extraText: String
    get() = extra.flatMap { (k, vs) -> vs.map { "$k=$it" } }.joinToString("\n")

  companion object {
    val NONE = Impersonation()

    /**
     * What a person typed: [groups] separated by commas (or lines), [extra] one `key=value` a
     * line, a key named again adding a value; a line without `=` is left out.
     */
    fun typed(user: String, groups: String, uid: String, extra: String): Impersonation {
      val fields = linkedMapOf<String, MutableList<String>>()
      extra.lines().forEach { line ->
        val at = line.indexOf('=')
        if (at > 0) fields.getOrPut(line.substring(0, at).trim()) { mutableListOf() } += line.substring(at + 1)
      }
      return Impersonation(user, groups.split(',', '\n'), uid, fields).cleaned()
    }

    const val USER = "Impersonate-User"
    const val GROUP = "Impersonate-Group"
    const val UID = "Impersonate-Uid"
    const val EXTRA = "Impersonate-Extra-"

    /**
     * An extra key as a header name, as client-go escapes it: the token characters of RFC 7230
     * stay, `%` and every other byte become `%XX`, which the API server reads back.
     */
    fun escapeKey(key: String): String =
      buildString {
        key.encodeToByteArray().forEach { b ->
          val c = (b.toInt() and 0xff).toChar()
          if (c != '%' && (c.isLetterOrDigit() && c.code < 128 || c in TOKEN)) append(c) else append('%').append("%02X".format(b.toInt() and 0xff))
        }
      }

    private const val TOKEN = "!#$&'*+-.^_`|~"

    /**
     * Sends [impersonation]'s headers on every call to [server], and to no other host. An
     * application interceptor, as WebSockets (exec, port-forward) skip network interceptors.
     */
    fun interceptor(server: String, impersonation: Impersonation): Interceptor? {
      if (impersonation.empty) return null
      val home = server.toHttpUrlOrNull() ?: return null
      val headers = impersonation.headers()
      return Interceptor { chain ->
        val request = chain.request()
        if (!sameOrigin(request.url, home)) return@Interceptor chain.proceed(request)
        chain.proceed(request.newBuilder().apply { headers.forEach { (name, value) -> addHeader(name, value) } }.build())
      }
    }

    /** Takes the headers off a hop to another host than [server]: a redirect keeps the headers of the call it follows. */
    fun stripElsewhere(server: String, impersonation: Impersonation): Interceptor? {
      if (impersonation.empty) return null
      val home = server.toHttpUrlOrNull() ?: return null
      return Interceptor { chain ->
        val request = chain.request()
        if (sameOrigin(request.url, home) || request.headers.names().none { it.startsWith("Impersonate-", ignoreCase = true) }) return@Interceptor chain.proceed(request)
        val stripped = request.newBuilder()
        request.headers.names().filter { it.startsWith("Impersonate-", ignoreCase = true) }.forEach { stripped.removeHeader(it) }
        chain.proceed(stripped.build())
      }
    }

    /**
     * Turns the API server's refusal of the impersonation itself (a 403 whose Status says the
     * credentials "cannot impersonate") into [ImpersonationRefusedException]: every call of the
     * cluster fails with it, one failure told once, never a list refused or a 403 of a page.
     */
    fun refusal(impersonation: Impersonation): Interceptor? {
      if (impersonation.empty) return null
      return Interceptor { chain ->
        val response = chain.proceed(chain.request())
        if (response.code != FORBIDDEN) return@Interceptor response
        val refused = ImpersonationRefusal.of(response) ?: return@Interceptor response
        response.close()
        throw ImpersonationRefusedException(impersonation, refused)
      }
    }

    private fun sameOrigin(a: HttpUrl, b: HttpUrl) = a.scheme == b.scheme && a.host == b.host && a.port == b.port

    private const val FORBIDDEN = 403
  }
}

/**
 * What the API server refused to let the credentials impersonate, from its Status message:
 * `users "alice" is forbidden: User "bob" cannot impersonate resource "users" in API group ""
 * at the cluster scope`. [resource] is `users`, `groups`, `serviceaccounts`, `uids` or
 * `userextras/<key>`; [namespace] is the service account's.
 */
data class ImpersonationRefusal(val actor: String, val resource: String, val name: String, val group: String, val namespace: String?, val message: String) {
  /** The object the role has to allow `impersonate` on, as kubectl names it: `users "alice"`, `uids.authentication.k8s.io "42"`. */
  val target: String
    get() = (if (group.isEmpty()) resource else "$resource.$group") + " \"" + name + "\""

  companion object {
    private val MESSAGE =
      Regex("""^\S+ "([^"]*)" is forbidden: User "([^"]*)" cannot impersonate resource "([^"]+)" in API group "([^"]*)"(?: in the namespace "([^"]*)"| at the cluster scope)""")

    /** The refusal [message] tells, or null for any other 403. */
    fun parse(message: String): ImpersonationRefusal? {
      val m = MESSAGE.find(message.trim()) ?: return null
      val (name, actor, resource, group) = m.destructured
      return ImpersonationRefusal(actor, resource, name, group, m.groupValues[5].takeIf { it.isNotEmpty() }, message.trim())
    }

    /** The refusal a 403 answer tells, its body left for the next reader. */
    fun of(response: Response): ImpersonationRefusal? {
      val body = runCatching { response.peekBody(PEEK).string() }.getOrNull() ?: return null
      val message = runCatching { KubeClient.json.decodeFromString(StatusMessage.serializer(), body).message }.getOrNull() ?: return null
      return parse(message)
    }

    private const val PEEK = 64L * 1024

    @Serializable private data class StatusMessage(val message: String? = null)
  }
}

/**
 * The API server refused to let the credentials act as [impersonation]: what to allow is in its
 * words. Every call of the cluster fails with it until the role or the Act as setting changes.
 */
class ImpersonationRefusedException(val impersonation: Impersonation, val refusal: ImpersonationRefusal) : TxtIOException(words(impersonation, refusal)), SaysNextStep {
  private companion object {
    fun words(impersonation: Impersonation, refusal: ImpersonationRefusal): Txt {
      val target = refusal.namespace?.let { txt(R.string.read_impersonation_target_namespace, raw(refusal.target), raw(it)) } ?: raw(refusal.target)
      return txt(R.string.read_impersonation_refused, raw(refusal.actor), raw(impersonation.user.orEmpty()), target)
    }
  }
}
