package casa.nerds.lookout.text

import org.junit.Assert.assertEquals
import org.junit.Test

/** `strings.xml` and the code name the same strings: none is asked for and missing, none is left unused. */
class StringsTest {
  private fun declared(tag: String): Set<String> = Regex("""<$tag\s+name="(\w+)"""").findAll(MainSources.strings.readText()).map { it.groupValues[1] }.toSet()

  private fun inCode(type: String): Set<String> = MainSources.kotlin.values.flatMap { source -> Regex("""\bR\.$type\.(\w+)""").findAll(source).map { it.groupValues[1] } }.toSet()

  private fun inXml(type: String): Set<String> = MainSources.xml.flatMap { xml -> Regex("""@$type/(\w+)""").findAll(xml).map { it.groupValues[1] } }.toSet()

  @Test
  fun everyStringAskedForExists() {
    assertEquals("Strings the code names that strings.xml lacks", emptySet<String>(), (inCode("string") + inXml("string")) - declared("string"))
    assertEquals("Plurals the code names that strings.xml lacks", emptySet<String>(), (inCode("plurals") + inXml("plurals")) - declared("plurals"))
  }

  @Test
  fun everyStringIsUsed() {
    assertEquals("Strings of strings.xml that nothing names: delete them", emptySet<String>(), declared("string") - inCode("string") - inXml("string"))
    assertEquals("Plurals of strings.xml that nothing names: delete them", emptySet<String>(), declared("plurals") - inCode("plurals") - inXml("plurals"))
  }
}
