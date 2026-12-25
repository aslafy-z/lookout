package casa.nerds.lookout.kube

import casa.nerds.lookout.text.Logins
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/**
 * The commands that the messages of a cluster repeat: the kubelet tells a probe or a hook that failed
 * with what it ran, and the runtime a command it did not find. Each is read as in the object it is
 * from ([CommandLines]); the rest of a message is prose. The words of a command are joined by blanks
 * there, so a value that has one, and no quotes, ends at it.
 */
internal object SaidCommands {
  /** A command of a message, from [start] to [end]; one that is [quoted] has the escapes of a text between double quotes. */
  private class Said(val start: Int, val end: Int, val quoted: Boolean)

  /** Whether the string at [path] of an object is a message: one of its status, or that of an event. */
  fun isOne(path: List<String>): Boolean = path.lastOrNull() == MESSAGE && (path.size == 1 || path.first() == "status") || path.singleOrNull() == NOTE

  /** The credentials of the commands [message] repeats, each command as [read] reads it. */
  fun spots(message: String, read: (command: String) -> List<ChartSpot>): List<ChartSpot> {
    if (SIGNS.none { it in message }) return emptyList()
    val all = mutableListOf<ChartSpot>()
    var past = 0
    for (one in (quoted(message) + PLAIN.flatMap { (before, after) -> plain(message, before, after) }).sortedBy { it.start }) {
      if (one.start < past) continue
      past = one.end
      val written = message.substring(one.start, one.end)
      val said = if (one.quoted) QuotedText(written, '"') else null
      all += read(said?.text ?: written).map { spot -> (if (said == null) spot else spot.asWritten(said, written, '"')).moved(one.start) }
    }
    return all
  }

  /** Those between double quotes, and the same command again where the runtime looked it up as a path. */
  private fun quoted(message: String): List<Said> =
    QUOTED.findAll(message).toList().flatMap { match ->
      val start = match.range.first + match.value.indexOf('"') + 1
      val end = match.range.last
      val name = QuotedText(message.substring(start, end), '"').text
      val again = end + "\": $STAT".length
      listOfNotNull(Said(start, end, quoted = true), Said(again, again + name.length, quoted = false).takeIf { message.startsWith("\": $STAT$name: ", end) })
    }

  /** Those that stand as they are between [before] and [after]. */
  private fun plain(message: String, before: String, after: Regex): List<Said> {
    val all = mutableListOf<Said>()
    var from = 0
    while (true) {
      val at = message.indexOf(before, from)
      if (at < 0) return all
      val close = after.find(message, at + before.length) ?: return all
      all += Said(at + before.length, close.range.first, quoted = false)
      from = close.range.last + 1
    }
  }

  private const val MESSAGE = "message"

  /** What `events.k8s.io` names the message of an event. */
  private const val NOTE = "note"
  private const val STAT = "stat "

  /** What a message that repeats a command has. */
  private val SIGNS = listOf("command ", "Exec lifecycle hook ([", "exec: \"", "executable file `")

  /** A probe that takes too long, `command timed out: "…" timed out after 1s`, and a command that is not found, `exec: "…": executable file not found in $PATH`. */
  private val QUOTED = Regex("""\b(?:command (?:timed out: )?|exec: )"[^"\\]*+(?:\\.[^"\\]*+)*+"(?= timed out|: )""", RegexOption.DOT_MATCHES_ALL)

  /** A hook that fails, the command of it that did, and one that crun does not find. */
  private val PLAIN =
    listOf(
      "Exec lifecycle hook ([" to Regex("""\]\) for Container """),
      "command '" to Regex("""' exited with \d+: """),
      "executable file `" to Regex("` not found"),
    )
}

/** A message of the cluster, read without the credentials of the commands it repeats and the logins of its addresses: for a model whose words a screen draws as they are. */
object SaidMessage : KSerializer<String> {
  override val descriptor: SerialDescriptor = String.serializer().descriptor

  override fun serialize(encoder: Encoder, value: String) = encoder.encodeString(value)

  override fun deserialize(decoder: Decoder): String = Logins.hidden(ChartValues.hiddenInMessage(decoder.decodeString()))
}
