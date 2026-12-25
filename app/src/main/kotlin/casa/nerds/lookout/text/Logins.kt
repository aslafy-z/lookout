package casa.nerds.lookout.text

import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/** A login of an address, `web:s3cret`, and the host it is for. */
data class Login(val value: String, val host: String)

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
  fun all(text: String): List<Login> = if (mayHold(text)) LOGIN.findAll(text).map { Login(it.value, host(text, it.range.last + 2)) }.toList() else emptyList()

  /**
   * The host, with its port, that starts at [from] in [text], after the `@`: all of them in an
   * address that names several, `mongodb://web:s3cret@first,second/web`, up to the next address of a list.
   */
  fun host(text: String, from: Int): String =
    text.drop(from).takeWhile { it !in "/?#\"'" && !it.isWhitespace() }.let { if (it.endsWith(':')) it.substringBeforeLast(',') else it }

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
