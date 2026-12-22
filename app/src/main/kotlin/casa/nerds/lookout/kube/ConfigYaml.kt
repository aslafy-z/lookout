package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.txt
import java.util.Base64
import kotlinx.serialization.DeserializationStrategy

/**
 * Why a kubeconfig, a talosconfig or one of their contexts cannot be used: [what] is wrong, with
 * its line when it is known, and [fix] says what to do, in one sentence. [detail] is what the
 * YAML parser said, in its own words. The message says [what], then [fix].
 */
open class ConfigException(val what: Txt, cause: Throwable? = null, val fix: Txt? = null, val detail: String? = null) :
  TxtException(joined(". ", what, fix)!!, cause)

/** Makes the failure of one kind of config. */
typealias ConfigFailure = (what: Txt, cause: Throwable?, fix: Txt?, detail: String?) -> ConfigException

/** Reads kubeconfigs and talosconfigs through a tree of nodes, so a problem can name its line. */
object ConfigYaml {
  /** [text] decoded with [serializer], and the tree it was read from; a failure names the line. */
  fun <T> read(text: String, serializer: DeserializationStrategy<T>, failure: ConfigFailure): Pair<T, YamlTree> {
    YamlEdit.refused(text)?.let { (line, codePoint) -> throw failure(at(line, txt(R.string.config_character, "%04X".format(codePoint))), null, txt(R.string.config_fix_character), null) }
    return try {
      YamlTree.decode(text, serializer)
    } catch (e: YamlUnread) {
      throw when (e.reason) {
        YamlUnread.Reason.EMPTY -> failure(txt(R.string.config_empty), e, null, null)
        YamlUnread.Reason.SYNTAX -> failure(txt(R.string.config_yaml_syntax, e.line ?: 1, e.column ?: 1), e, txt(R.string.config_fix_yaml), problem(e.said))
        YamlUnread.Reason.MISSING -> failure(at(e.line, txt(R.string.config_field_missing, e.field.orEmpty())), e, null, problem(e.said))
        YamlUnread.Reason.FIELD -> failure(at(e.line, txt(R.string.config_field_unreadable, e.field.orEmpty())), e, null, problem(e.said))
        YamlUnread.Reason.OTHER -> failure(txt(R.string.config_unreadable), e, null, e.said.lineSequence().first().trim().ifEmpty { null })
      }
    } catch (e: StackOverflowError) {
      throw failure(txt(R.string.config_unreadable), e, null, null)
    }
  }

  /**
   * The parser's sentence for the problem, the last of its lines that is not indented: the
   * indented ones give positions and quote the file, keys and certificates included.
   */
  private fun problem(message: String): String? = message.lines().lastOrNull { it.isNotBlank() && !it.first().isWhitespace() }

  /** [what] after the [line] it is on, when that is known. */
  fun at(line: Int?, what: Txt): Txt = if (line == null) what else txt(R.string.config_line, line, what)

  /** The entry of the list [section] of [root] named [name], as kubeconfigs list clusters, users and contexts. */
  fun entry(root: YamlTree?, section: String, name: String): YamlTree.Mapping? =
    ((root as? YamlTree.Mapping)?.get(section) as? YamlTree.Sequence)?.items?.filterIsInstance<YamlTree.Mapping>()?.firstOrNull { it.text("name") == name }

  /**
   * The line of the key at [keys] under [map]. When a key is not there, the line of the last one
   * that is, else of [map] itself: the place the missing field belongs.
   */
  fun line(map: YamlTree.Mapping?, vararg keys: String): Int? {
    var at = map ?: return null
    var line = at.line
    for (key in keys) {
      line = at.key(key)?.line ?: return line
      at = at[key] as? YamlTree.Mapping ?: return line
    }
    return line
  }

  /** What `kubectl config view` writes in place of data it leaves out without `--flatten` or `--raw`. */
  private val OMITTED = setOf("DATA+OMITTED", "REDACTED")

  /** Whether [value] is what `kubectl config view` wrote in place of a secret it left out. */
  fun omitted(value: String): Boolean = value.trim() in OMITTED

  enum class Pem {
    CERTIFICATE,
    KEY,
  }

  /**
   * The PEM text the base64 [value] of [field] (of the entry [owner], at [line]) holds, or the
   * failure that says why it holds none. Line breaks and spaces inside it do not count, as for kubectl.
   */
  fun pem(value: String, field: String, owner: String, kind: Pem, line: Int?, failure: ConfigFailure): String {
    fun fail(what: Txt, fix: Txt, cause: Throwable? = null): Nothing = throw failure(at(line, what), cause, fix, null)
    val trimmed = value.trim()
    if (trimmed in OMITTED) fail(txt(R.string.kubeconfig_data_omitted, field, owner, trimmed), txt(R.string.kubeconfig_fix_keep))
    if ("-----BEGIN" in trimmed) fail(txt(R.string.config_data_pem_text, field, owner), txt(R.string.config_fix_encode))
    val decoded =
      try {
        Base64.getDecoder().decode(trimmed.filterNot(Char::isWhitespace)).decodeToString()
      } catch (e: IllegalArgumentException) {
        fail(txt(R.string.config_data_base64, field, owner), txt(R.string.config_fix_copy), e)
      }
    val fits =
      when (kind) {
        Pem.CERTIFICATE -> "-----BEGIN CERTIFICATE-----" in decoded
        Pem.KEY -> "-----BEGIN " in decoded && "PRIVATE KEY-----" in decoded
      }
    if (!fits) fail(txt(if (kind == Pem.CERTIFICATE) R.string.config_data_not_certificate else R.string.config_data_not_key, field, owner), txt(R.string.config_fix_twice))
    return decoded
  }
}
