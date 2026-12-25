package casa.nerds.lookout.kube

import casa.nerds.lookout.integrations.IntegrationModules
import casa.nerds.lookout.text.Logins
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The addresses in the messages of a status and of events, which tell a request that failed with all it was asked. */
internal object SaidAddresses {

  /** An address up to its host, and what follows: to the closing quote in one that is quoted. Its user ends at the last `@` before the path. */
  private const val HOST = """(https?://)(?:[^/\s"?#]*@)?([^/\s"?#@]+)"""
  private val QUOTED = Regex("\"" + HOST + """([/?#\s][^"]*)?""" + "\"")
  private val BARE = Regex("""$HOST([/?#][^\s"]*)?""")

  /** An address with a user or a query. */
  private val ASKED = Regex("""(?s)://.*[?@]""")

  /** [message] without the user of an address and what follows its host: either may hold a credential. */
  fun toHost(message: String): String {
    fun host(found: MatchResult) = found.groupValues[1] + found.groupValues[2] + if (found.groupValues[3].length > 1) "/…" else ""
    return message.replace(QUOTED) { "\"${host(it)}\"" }.replace(BARE) { host(it) }
  }

  /** The [message] about an object of [kind], the commands it repeats read as those of a container ([SaidCommands]): [toHost] for a kind that may hold a credential in clear, else without the logins of its addresses. */
  fun of(kind: String?, message: String): String {
    val said = ChartValues.hiddenInMessage(message)
    return if ("://" in said && kind in IntegrationModules.sensitive) toHost(said) else Logins.hidden(said)
  }

  /** The paths of the texts under [value], at [path], that name an address with what it was asked. */
  fun paths(value: JsonElement?, path: List<String>): List<List<String>> =
    when (value) {
      is JsonArray -> value.flatMapIndexed { i, inner -> paths(inner, path + "$i") }
      is JsonObject -> value.flatMap { (key, inner) -> paths(inner, path + key) }
      is JsonPrimitive -> if (value.isString && ASKED.containsMatchIn(value.content)) listOf(path) else emptyList()
      null -> emptyList()
    }
}
