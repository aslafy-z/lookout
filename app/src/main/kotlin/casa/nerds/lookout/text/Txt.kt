package casa.nerds.lookout.text

import android.content.res.Resources
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/**
 * Text a person reads, as data: code outside the UI says which string of `strings.xml` and with
 * which arguments, and the UI puts it in words. An argument may be a [Txt] itself. What the
 * cluster says (a reason, a kind, a name, a quantity) is [Raw] and shown as it came, but for the
 * login of an address ([Logins]). Put into a string by mistake, it is its words ([Words.say]), in
 * the language of that moment.
 */
@Serializable(with = TxtSerializer::class)
sealed interface Txt {
  /** Words that are not Lookout's: shown as they are in every language. */
  data class Raw(val value: String) : Txt {
    override fun toString(): String = value
  }

  data class Res(@param:StringRes val id: Int, val args: List<Any> = emptyList()) : Txt {
    override fun toString(): String = Words.say(this)
  }

  /** [count] picks the form; it is also among [args] when the string shows it. */
  data class Plural(@param:PluralsRes val id: Int, val count: Int, val args: List<Any> = emptyList()) : Txt {
    override fun toString(): String = Words.say(this)
  }

  /** [parts] one after the other with [separator] between them, itself not words (" · ", ": "). */
  data class Join(val parts: List<Txt>, val separator: String = "") : Txt {
    override fun toString(): String = Words.say(this)
  }
}

fun txt(@StringRes id: Int, vararg args: Any): Txt = Txt.Res(id, args.map(::shown))

fun plural(@PluralsRes id: Int, count: Int, vararg args: Any): Txt = Txt.Plural(id, count, args.map(::shown))

fun raw(value: String): Txt = Txt.Raw(Logins.hidden(value))

private fun shown(arg: Any): Any = if (arg is String) Logins.hidden(arg) else arg

/** The parts that are there, joined; null when none is. */
fun joined(separator: String, vararg parts: Txt?): Txt? = parts.filterNotNull().takeIf { it.isNotEmpty() }?.joined(separator)

fun List<Txt>.joined(separator: String): Txt = if (size == 1) this[0] else Txt.Join(this, separator)

operator fun Txt.plus(next: Txt): Txt = Txt.Join(listOf(this, next))

operator fun Txt.plus(next: String): Txt = if (next.isEmpty()) this else Txt.Join(listOf(this, raw(next)))

/** The text in the language of [resources]. */
fun Txt.resolve(resources: Resources): String =
  when (this) {
    is Txt.Raw -> value
    is Txt.Res -> if (args.isEmpty()) resources.getString(id) else resources.getString(id, *args.resolved(resources))
    is Txt.Plural -> resources.getQuantityString(id, count, *args.resolved(resources))
    is Txt.Join -> parts.joinToString(separator) { it.resolve(resources) }
  }

private fun List<Any>.resolved(resources: Resources): Array<Any> = map { (it as? Txt)?.resolve(resources) ?: it }.toTypedArray()

/**
 * Puts a [Txt] in words where no screen is at hand to do it: the message of a [TxtException],
 * and a snapshot written to disk. The application sets [resources] when it starts; without them
 * (a unit test) a text that is not [Txt.Raw] is its data.
 */
object Words {
  @Volatile var resources: Resources? = null

  fun say(txt: Txt): String = resources?.let(txt::resolve) ?: data(txt)

  private fun data(txt: Txt): String =
    when (txt) {
      is Txt.Raw -> txt.value
      is Txt.Res -> "Res(id=${txt.id}, args=${txt.args})"
      is Txt.Plural -> "Plural(id=${txt.id}, count=${txt.count}, args=${txt.args})"
      is Txt.Join -> txt.parts.joinToString(txt.separator, transform = ::data)
    }
}

/**
 * A failure in Lookout's own words: [message] is [txt] in the language of the app, so every
 * place that shows the message of an exception shows it translated.
 */
open class TxtException(val txt: Txt, cause: Throwable? = null) : IllegalStateException(null, cause) {
  override val message: String
    get() = Words.say(txt)
}

/** Throws a [TxtException] that says [txt]. */
fun refuse(txt: Txt): Nothing = throw TxtException(txt)

/** Throws a [TxtException] that says [txt] unless [condition] holds. */
inline fun checkTxt(condition: Boolean, txt: () -> Txt) {
  if (!condition) throw TxtException(txt())
}

/** A [TxtException] for what callers handle as an I/O failure. */
open class TxtIOException(val txt: Txt, cause: Throwable? = null) : java.io.IOException(null, cause) {
  override val message: String
    get() = Words.say(txt)
}

/** What [this] says, as [Txt]: its own when it has one, else its message as it came. */
fun Throwable.txt(): Txt = (this as? TxtException)?.txt ?: (this as? TxtIOException)?.txt ?: raw(message ?: this::class.simpleName.orEmpty())

/**
 * Written as the words it stands for at that time, and read back as [Txt.Raw]: resource ids
 * change from one build to the next, so they are never stored.
 */
object TxtSerializer : KSerializer<Txt> {
  override val descriptor: SerialDescriptor = String.serializer().descriptor

  override fun serialize(encoder: Encoder, value: Txt) = encoder.encodeString(Words.say(value))

  override fun deserialize(decoder: Decoder): Txt = Txt.Raw(decoder.decodeString())
}
