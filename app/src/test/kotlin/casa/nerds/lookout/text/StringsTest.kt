package casa.nerds.lookout.text

import org.junit.Assert.assertEquals
import org.junit.Test

/** `strings.xml` and the code name the same strings: none is asked for and missing, none is left unused, and the copy says "device". */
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

  /** Strings that name a real phone apart from the device Lookout runs on (docs/ui.md, Words); none does yet. */
  private val phoneAllowed = emptySet<String>()

  @Test
  fun copySaysDeviceNotPhone() {
    val texts = Regex("""<(string|plurals)\s+name="(\w+)"[^>]*>(.*?)</\1>""", RegexOption.DOT_MATCHES_ALL).findAll(MainSources.strings.readText()).map { it.groupValues[2] to it.groupValues[3] }
    val phone = Regex("""\bphones?\b""", RegexOption.IGNORE_CASE)
    assertEquals("Strings that say phone where they mean this device: say device", emptySet<String>(), texts.filter { (name, text) -> name !in phoneAllowed && phone.containsMatchIn(text) }.map { it.first }.toSet())
  }
}
