package casa.nerds.lookout.kube

import casa.nerds.lookout.integrations.IntegrationModules

/** The addresses in the messages of conditions and events, which tell a request that failed with all it was asked. */
internal object SaidAddresses {

  /** An address up to its host, and what follows: to the closing quote in one that is quoted. */
  private const val HOST = """(https?://)(?:[^/\s"?#@]*@)?([^/\s"?#@]+)"""
  private val QUOTED = Regex("\"" + HOST + """([/?#\s][^"]*)?""" + "\"")
  private val BARE = Regex("""$HOST([/?#][^\s"]*)?""")

  /** [message] without the user of an address and what follows its host: either may hold a credential. */
  fun toHost(message: String): String {
    fun host(found: MatchResult) = found.groupValues[1] + found.groupValues[2] + if (found.groupValues[3].length > 1) "/…" else ""
    return message.replace(QUOTED) { "\"${host(it)}\"" }.replace(BARE) { host(it) }
  }

  /** The [message] about an object of [kind]: [toHost] for a kind that may hold a credential in clear, else as it is. */
  fun of(kind: String?, message: String): String = if ("://" in message && kind in IntegrationModules.sensitive) toHost(message) else message
}
