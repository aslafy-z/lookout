package casa.nerds.lookout.text

import casa.nerds.lookout.R
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/**
 * `res/values/strings.xml` read on the JVM, so a test compares what a [Txt] says in English:
 * that holds the wording and catches a string given the wrong arguments.
 */
object English {
  private val file = listOf("src/main/res/values/strings.xml", "app/src/main/res/values/strings.xml").map(::File).first { it.exists() }
  private val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement

  private val strings: Map<String, String> = elements("string").associate { it.getAttribute("name") to unescape(it.textContent) }

  private val plurals: Map<String, Map<String, String>> =
    elements("plurals").associate { p ->
      val items = p.getElementsByTagName("item")
      p.getAttribute("name") to (0 until items.length).map { items.item(it) as Element }.associate { it.getAttribute("quantity") to unescape(it.textContent) }
    }

  private val stringNames = names(R.string::class.java)
  private val pluralNames = names(R.plurals::class.java)

  fun of(txt: Txt): String =
    when (txt) {
      is Txt.Raw -> txt.value
      is Txt.Res -> strings.getValue(stringNames.getValue(txt.id)).let { if (txt.args.isEmpty()) it else it.format(Locale.ROOT, *args(txt.args)) }
      is Txt.Plural -> plurals.getValue(pluralNames.getValue(txt.id)).let { it[if (txt.count == 1) "one" else "other"] ?: it.getValue("other") }.format(Locale.ROOT, *args(txt.args))
      is Txt.Join -> txt.parts.joinToString(txt.separator, transform = ::of)
    }

  private fun args(args: List<Any>): Array<Any> = args.map { (it as? Txt)?.let(::of) ?: it }.toTypedArray()

  private fun elements(tag: String): List<Element> = root.getElementsByTagName(tag).let { l -> (0 until l.length).map { l.item(it) as Element } }

  private fun names(r: Class<*>): Map<Int, String> = r.fields.associate { it.getInt(null) to it.name }

  /** The escapes Android reads in a string resource. */
  private fun unescape(s: String): String = s.replace("\\'", "'").replace("\\\"", "\"").replace("\\n", "\n").replace("\\@", "@").replace("\\?", "?")
}

fun Txt.en(): String = English.of(this)

/** The message of a failure in English, whoever worded it. */
fun Throwable.en(): String = txt().en()
