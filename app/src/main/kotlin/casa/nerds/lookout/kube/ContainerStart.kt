package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Logins
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.plus
import casa.nerds.lookout.text.raw
import casa.nerds.lookout.text.txt
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** What a container is started with, by the spec of its pod: its command and its environment. */
object ContainerStart {
  /** The most variables listed, and the most characters of a value or of a command: the YAML has them whole. */
  private const val VARIABLES = 30
  private const val VALUE = 120
  private const val COMMAND = 400

  /** A name whose value is a credential, unless it says where that one is or how long it lasts. */
  private const val SECRET_WORD = """(?:PASS(?:WORD|WD|PHRASE)?|PWD|SECRET|TOKEN|CREDENTIALS?)(?![A-Z])"""
  private val CREDENTIAL = Regex("""$SECRET_WORD|KEY$|ERLANG[_.-]?COOKIE""", RegexOption.IGNORE_CASE)
  private val PLACE = Regex("""[_.-](FILE|PATH|DIR|NAME|REF|TTL|SECONDS|MINUTES|HOURS|DAYS|EXPIRY|EXPIRATION|LENGTH)$|EXISTING[_.-]?SECRET""", RegexOption.IGNORE_CASE)

  /** The value of another variable, `$(DB_PASSWORD)`. */
  private val REFERENCE = Regex("""\$\([\w.-]+\)""")

  /** Such a name and its value inside a text: `password=x`, `"token": "x"`. */
  private val ASSIGNED = Regex("""([\w.-]*(?:$SECRET_WORD[\w.-]*|KEY))(["']?\s*[=:]\s*)("[^"]*"?|'[^']*'?|[^\s,;]+)""", RegexOption.IGNORE_CASE)

  /** What an `Authorization` header says after its scheme, as a header is given to a flag or a variable, and what follows a scheme alone; a `$(VARIABLE)` names where it is. */
  private const val AUTHORIZATION = """(?i:authorization)["']?\s*[=:]\s*["']?"""
  private const val SCHEMES = """(?i:(?:basic|bearer|digest|token)(?:\s+|%20))"""
  private val HEADER = Regex("""($AUTHORIZATION$SCHEMES?+)(?!\$)[^\s,;"']+""")

  /** One of a scheme not known here, `ApiKey abc`: both words, as the first may be the credential; neither a flag, an address nor a setting is the second. */
  private val OTHER_HEADER = Regex("""($AUTHORIZATION)(?!\$|$SCHEMES)[^\s,;"']+\s+(?![-$]|\w+://|\w+=[^=\s])[^\s,;"']+""")
  private val SCHEME = Regex("""(\b(?i:basic|bearer)(?:\s+|%20))(?!\$)(?=[^\s,;"']*[A-Z0-9=])[^\s,;"']{6,}""")

  /** What the [container] of a pod spec sets, a row each; what it leaves to its image has none. */
  fun rows(container: JsonElement?): List<Pair<Txt, Txt>> =
    listOfNotNull(command(container)?.let { row(R.string.label_command, it) }, environment(container)?.let { row(R.string.label_environment, it) })

  /** The command in place of the image's own, or the arguments alone, said so as the image's command takes them. */
  private fun command(container: JsonElement?): Txt? {
    val command = container.words("command")
    val args = container.words("args")
    val words = (command + args).takeIf { it.isNotEmpty() } ?: return null
    val line = raw(command(words, COMMAND))
    return if (command.isEmpty()) txt(R.string.command_of_image, line) else line
  }

  /** The [words] of a command on one line of [most] characters, without the credentials they hold. */
  fun command(words: List<String>, most: Int): String = shown(shown(words).joinToString(" "), most)

  /** The [arguments] of a process, as its machine gives them on one line, without the credentials they hold. */
  fun arguments(arguments: String): String = command(arguments.split(' '), Int.MAX_VALUE)

  /** [words] without the one after a flag that asks for a credential: `--password x`. */
  private fun shown(words: List<String>): List<String> =
    words.mapIndexed { i, word -> if (i > 0 && !word.startsWith("-") && words[i - 1].let { it.startsWith("-") && '=' !in it && secret(it) }) HIDDEN else word }

  /**
   * A line for each variable: "LOG_LEVEL=info", or where it comes from: "DB_HOST: cm/web · host". The objects read whole
   * come first, as a variable set by its name wins over theirs. A name set twice has its last value.
   */
  private fun environment(container: JsonElement?): Txt? {
    val whole =
      container.list("envFrom").mapNotNull { from ->
        val source = from.text("configMapRef", "name")?.let { KindName("ConfigMap", it) } ?: from.text("secretRef", "name")?.let { KindName("Secret", it) } ?: return@mapNotNull null
        val prefix = from.text("prefix")?.ifEmpty { null }
        if (prefix == null) txt(R.string.env_all_of, source.text) else txt(R.string.env_all_of_as, source.text, prefix)
      }
    val named = container.list("env").filter { it.text("name") != null }.associateBy { it.text("name").orEmpty() }.map { (name, variable) -> line(name, variable) }
    val more = (named.size - VARIABLES).takeIf { it > 0 }?.let { txt(R.string.events_more, it) }
    return (whole + named.take(VARIABLES) + listOfNotNull(more)).takeIf { it.isNotEmpty() }?.joined("\n")
  }

  private fun line(name: String, variable: JsonElement): Txt {
    val from = variable.at("valueFrom") as? JsonObject
    if (from == null) {
      val value = variable.text("value").orEmpty()
      return raw("$name=" + if (hides(name, value)) HIDDEN else shown(value, VALUE))
    }
    fun key(kind: String, ref: String) = from.text(ref, "name")?.let { listOf(raw(KindName(kind, it).text), raw(from.text(ref, "key").orEmpty())).joined(" · ") }
    val source =
      key("ConfigMap", "configMapKeyRef")
        ?: key("Secret", "secretKeyRef")
        ?: raw(from.text("fieldRef", "fieldPath") ?: from.text("resourceFieldRef", "resource") ?: from.keys.firstOrNull().orEmpty())
    return raw("$name: ") + source
  }

  /** Whether the [value] set under [name] is a credential: by its name, unless it is a switch or only names another variable. */
  fun hides(name: String, value: String): Boolean = secret(name) && isOwn(value)

  /** Whether [value] is one of its own: something, neither a switch nor the name of another variable. */
  internal fun isOwn(value: String): Boolean = value.isNotEmpty() && value.toBooleanStrictOrNull() == null && !REFERENCE.matches(value)

  /** Whether [name] is that of a credential, not of where one is or of how long it lasts. */
  internal fun secret(name: String): Boolean = CREDENTIAL.containsMatchIn(name) && !isPlace(name)

  /** Whether [name] says where something is or how long it lasts, `TOKEN_FILE`. */
  internal fun isPlace(name: String): Boolean = PLACE.containsMatchIn(name)

  /** [text] on one line of [most] characters, without the credentials it holds. An address is read whole, as its password ends at the `@`. */
  private fun shown(text: String, most: Int): String {
    val line = Logins.hidden(text.replace('\n', ' '))
    val cut = if (line.length > most) line.take(most) + "…" else line
    val named = ASSIGNED.replace(cut) { if (secret(it.groupValues[1])) it.groupValues[1] + it.groupValues[2] + HIDDEN else it.value }
    return listOf(OTHER_HEADER, HEADER, SCHEME).fold(named) { said, header -> header.replace(said) { it.groupValues[1] + HIDDEN } }
  }

  private fun JsonElement?.words(key: String): List<String> = list(key).mapNotNull { (it as? JsonPrimitive)?.contentOrNull }

  private const val HIDDEN = YamlView.HIDDEN
}
