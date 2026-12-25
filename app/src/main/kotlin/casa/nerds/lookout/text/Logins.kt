package casa.nerds.lookout.text

import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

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
  fun hidden(text: String): String = if ("://" in text && '@' in text) text.replace(LOGIN, HIDDEN) else text
}

/** A message of the cluster, read without the logins of its addresses: for a model whose words a screen draws as they are. */
object LoginsHidden : KSerializer<String> {
  override val descriptor: SerialDescriptor = String.serializer().descriptor

  override fun serialize(encoder: Encoder, value: String) = encoder.encodeString(value)

  override fun deserialize(decoder: Decoder): String = Logins.hidden(decoder.decodeString())
}
