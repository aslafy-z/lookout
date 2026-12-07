package casa.nerds.lookout.kube

import casa.nerds.lookout.R
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.TxtException
import casa.nerds.lookout.text.joined
import casa.nerds.lookout.text.txt
import com.charleskorn.kaml.EmptyYamlDocumentException
import com.charleskorn.kaml.MalformedYamlException
import com.charleskorn.kaml.MissingRequiredPropertyException
import com.charleskorn.kaml.Yaml
import com.charleskorn.kaml.YamlConfiguration
import com.charleskorn.kaml.YamlException
import com.charleskorn.kaml.YamlList
import com.charleskorn.kaml.YamlMap
import com.charleskorn.kaml.YamlNode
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
  private val yaml = Yaml(configuration = YamlConfiguration(strictMode = false))

  /** [text] decoded with [serializer], and the tree it was read from; a failure names the line. */
  fun <T> read(text: String, serializer: DeserializationStrategy<T>, failure: ConfigFailure): Pair<T, YamlNode> {
    YamlEdit.refused(text)?.let { (line, codePoint) -> throw failure(at(line, txt(R.string.config_character, "%04X".format(codePoint))), null, txt(R.string.config_fix_character), null) }
    return try {
      val node = yaml.parseToYamlNode(text)
      yaml.decodeFromYamlNode(serializer, node) to node
    } catch (e: EmptyYamlDocumentException) {
      throw failure(txt(R.string.config_empty), e, null, null)
    } catch (e: MalformedYamlException) {
      throw failure(txt(R.string.config_yaml_syntax, e.line, e.column), e, txt(R.string.config_fix_yaml), problem(e.message))
    } catch (e: YamlException) {
      // A missing field of an entry in a list comes wrapped in the failure of that entry.
      val missing = generateSequence<Throwable>(e) { it.cause }.filterIsInstance<MissingRequiredPropertyException>().firstOrNull()
      val what = if (missing != null) txt(R.string.config_field_missing, missing.propertyName) else txt(R.string.config_field_unreadable, e.path.toHumanReadableString())
      throw failure(at(e.line, what), e, null, problem((missing ?: e).message))
    } catch (e: IllegalArgumentException) {
      throw failure(txt(R.string.config_unreadable), e, null, e.message)
    } catch (e: StackOverflowError) {
      throw failure(txt(R.string.config_unreadable), e, null, null)
    } catch (e: Exception) {
      // What the parser throws past kaml: an unsupported %YAML version, a text over its size limit.
      throw failure(txt(R.string.config_unreadable), e, null, e.message?.lineSequence()?.first()?.trim()?.ifEmpty { null })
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
  fun entry(root: YamlNode?, section: String, name: String): YamlMap? =
    ((root as? YamlMap)?.get<YamlNode>(section) as? YamlList)?.items?.filterIsInstance<YamlMap>()?.firstOrNull { it.getScalar("name")?.content == name }

  /**
   * The line of the key at [keys] under [map]. When a key is not there, the line of the last one
   * that is, else of [map] itself: the place the missing field belongs.
   */
  fun line(map: YamlMap?, vararg keys: String): Int? {
    var at = map ?: return null
    var line = at.location.line
    for (key in keys) {
      line = at.getKey(key)?.location?.line ?: return line
      at = at.get<YamlNode>(key) as? YamlMap ?: return line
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
