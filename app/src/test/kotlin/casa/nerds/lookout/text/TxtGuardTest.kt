package casa.nerds.lookout.text

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The sources of the app, read as text by the tests that hold them to the rules on words. */
object MainSources {
  private val module = listOf("src/main", "app/src/main").map(::File).first { it.exists() }

  val strings = File(module, "res/values/strings.xml")

  /** Every Kotlin file of the app by its path from the source root. */
  val kotlin: Map<String, String> by lazy {
    val root = File(module, "kotlin")
    root.walkTopDown().filter { it.extension == "kt" }.associate { it.relativeTo(root).path to it.readText() }
  }

  /** The manifest and the resources that may name a string. */
  val xml: List<String> by lazy { (listOf(File(module, "AndroidManifest.xml")) + File(module, "res").walkTopDown().filter { it.extension == "xml" && it != strings }).map { it.readText() } }
}

class TxtGuardTest {
  private companion object {
    /** Where the data of a [Txt] is what is wanted: [Words.say] without resources, in a unit test. */
    val MEANT = setOf("casa/nerds/lookout/text/Txt.kt" to "txt.toString()")
  }

  private val declarations =
    """
    package sample
    data class Down(val reason: Txt, val store: String)
    fun txt(id: Int, vararg args: Any): Txt = Txt.Res(id, args.toList())
    fun worded(id: Int): Txt = txt(id)
    object Pages {
      fun trouble(code: Int): Txt? = null
    }
    """
      .trimIndent()

  private fun found(body: String): List<String> = TxtScan(mapOf("Declarations.kt" to declarations, "Sample.kt" to body)).findings().map { it.toString() }

  @Test
  fun aTxtInAStringIsFound() {
    assertEquals(listOf("Sample.kt:1: \${title} in a string template"), found("""fun f(title: Txt) = "Open ${'$'}title""""))
    assertEquals(listOf("Sample.kt:2: \${worded(3)} in a string template"), found("fun f() =\n  \"Open \${worded(3)}\""))
    assertEquals(listOf("Sample.kt:1: \${down.reason} in a string template"), found("""fun f(down: Down) = "Down: ${'$'}{down.reason}""""))
    assertEquals(listOf("Sample.kt:1: title passed to stringResource"), found("@Composable fun f(title: Txt) = stringResource(R.string.open, title)"))
    assertEquals(listOf("Sample.kt:1: down.reason passed to pluralStringResource"), found("@Composable fun f(down: Down) = pluralStringResource(R.plurals.n, 2, 2, down.reason)"))
    assertEquals(listOf("Sample.kt:1: Pages.trouble(4) passed to getString"), found("fun f(c: Context) = c.getString(R.string.open, Pages.trouble(4))"))
    assertEquals(listOf("Sample.kt:1: title passed to format"), found("""fun f(title: Txt) = "%s!".format(title)"""))
    assertEquals(listOf("Sample.kt:1: title added to a string"), found("""fun f(title: Txt) = "Open " + title"""))
    assertEquals(listOf("Sample.kt:1: title added to a string"), found("fun f(title: Txt, n: String) = n + \": \" + title"))
    assertEquals(listOf("Sample.kt:1: down.reason.toString()"), found("fun f(down: Down) = down.reason.toString()"))
    assertEquals(listOf("Sample.kt:3: \${why} in a string template"), found("fun f(): String {\n  val why = worded(3)\n  return \"Because \$why\"\n}"))
    assertEquals(listOf("Sample.kt:1: title passed to stringResource"), found("""@Composable fun f(title: Txt) = "a ${'$'}{stringResource(R.string.open, title)}""""))
  }

  @Test
  fun aTxtPutInWordsIsNot() {
    assertEquals(emptyList<String>(), found("""@Composable fun f(title: Txt) = "Open ${'$'}{title.text()}""""))
    assertEquals(emptyList<String>(), found("@Composable fun f(down: Down) = stringResource(R.string.open, down.reason.text(), down.store)"))
    assertEquals(emptyList<String>(), found("fun f(title: Txt): Txt = txt(R.string.open, title) + \": \" + worded(3)"))
    assertEquals(emptyList<String>(), found("fun f(title: String, r: Resources) = \"Open \$title \${worded(3).resolve(r)}\""))
    assertEquals(emptyList<String>(), found("// \"\$title\" in a comment\nfun f(title: Txt) = title"))
  }

  /** A name that is a [Txt] in one place and a String in another is not judged. */
  @Test
  fun anAmbiguousNameIsLeftAlone() {
    assertEquals(emptyList<String>(), found("fun f(title: Txt) = title\nfun g(title: String) = \"Open \$title\""))
    assertEquals(emptyList<String>(), found("class Other(val reason: String)\nfun g(o: Other) = \"Why: \${o.reason}\""))
  }

  @Test
  fun noSourcePrintsATxtAsData() {
    assertTrue("No Kotlin source found", MainSources.kotlin.size > 100)
    val found = TxtScan(MainSources.kotlin).findings().filter { it.file to it.what !in MEANT }
    assertTrue("A Txt put into a string prints its data, not its words. Use text(), resolve() or pass it to txt():\n" + found.joinToString("\n"), found.isEmpty())
  }
}
