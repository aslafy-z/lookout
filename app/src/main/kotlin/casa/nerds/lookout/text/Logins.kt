package casa.nerds.lookout.text

import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/** A login of an address, `web:s3cret`, and the [place] it is for ([Logins.place]). */
data class Login(val value: String, val place: String?)

/** The logins that addresses hold in a text, `postgres://web:s3cret@db`: a fetch that failed repeats the one it was given. */
object Logins {
  /** What stands for a credential wherever Lookout shows that there is one. */
  const val HIDDEN = "<hidden>"

  /**
   * A user with a password, or the token that stands for both: a user's name is shorter. The bucket of
   * a store, `s3://backups@eu-west-1/`, is neither. It ends at the last `@` before the path, and a quote ends its address.
   * A password written as dots is hidden already.
   */
  private val LOGIN = Regex("""(?<=://)(?:[^/\s"'@]*:(?!•+@)[^/\s"']+|(?<!\b(?:s3|azblob)://)[^/\s"'@:]{20,})(?=@)""")

  /** [text] with [HIDDEN] in place of the login of each address. */
  fun hidden(text: String): String = replaced(text) { HIDDEN }

  /** [text] with what [word] gives in place of the login of each address. */
  fun replaced(text: String, word: (login: String) -> String): String = if (mayHold(text)) LOGIN.replace(text) { word(it.value) } else text

  /** The login of each address in [text]. */
  fun all(text: String): List<Login> = if (mayHold(text)) LOGIN.findAll(text).map { Login(it.value, place(text, it.range)) }.toList() else emptyList()

  /**
   * Where the address whose login is at [login] in [text] sends it: its scheme and its host, with its
   * port. All the hosts of an address that names several, `mongodb://web:s3cret@first,second/web`, up
   * to the next address of a list. Null where no address is written around it.
   */
  fun place(text: String, login: IntRange): String? {
    if (!text.startsWith("://", login.first - 3) || text.getOrNull(login.last + 1) != '@') return null
    val scheme = text.take(login.first - 3).takeLastWhile { it.isLetterOrDigit() || it in "+-." }
    val hosts = text.drop(login.last + 2).takeWhile { it !in "/?#\"'" && !it.isWhitespace() }
    return "$scheme://" + if (hosts.endsWith(':')) hosts.substringBeforeLast(',') else hosts
  }

  /** Whether an address in [text] holds a login. */
  fun isIn(text: String): Boolean = mayHold(text) && LOGIN.containsMatchIn(text)

  private fun mayHold(text: String): Boolean = "://" in text && '@' in text
}

/** A message of the cluster, read without the logins of its addresses: for a model whose words a screen draws as they are. */
object LoginsHidden : KSerializer<String> {
  override val descriptor: SerialDescriptor = String.serializer().descriptor

  override fun serialize(encoder: Encoder, value: String) = encoder.encodeString(value)

  override fun deserialize(decoder: Decoder): String = Logins.hidden(decoder.decodeString())
}
