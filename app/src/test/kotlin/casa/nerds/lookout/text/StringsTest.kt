package casa.nerds.lookout.text

import org.junit.Assert.assertEquals
import org.junit.Test

/** `strings.xml` and the code name the same strings: none is asked for and missing, none is left unused, each gets the arguments it shows, and the copy says "device". */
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

  /** A tile reads as its count and what it counts, "1 backend": a label with a plural word is a plural, unless its value is a part of a whole ("3/3 nodes ready") or a size. */
  @Test
  fun theLabelOfATileFollowsItsCount() {
    val parts = setOf("stat_listeners_ready", "stat_instances_ready", "stat_gateways_ok", "stat_pods_ready", "stat_nodes_ready", "stat_velero_items", "stat_velero_bytes", "stat_lh_copies")
    val labels = Regex("""<string name="((?:mon_)?stat_\w+)">([^<]*)</string>""").findAll(MainSources.strings.readText()).associate { it.groupValues[1] to it.groupValues[2] }
    // "status" and "access" are not plurals.
    assertEquals("Labels of tiles that say \"1 backends\": make them plurals", emptyMap<String, String>(), labels.filter { (name, text) -> name !in parts && Regex("""[^su\W]s\b""").containsMatchIn(text) })
  }

  /** How many arguments each string or plural of [tag] shows. */
  private fun shows(tag: String): Map<String, Int> =
    Regex("""<$tag\s+name="(\w+)"[^>]*>(.*?)</$tag>""", RegexOption.DOT_MATCHES_ALL).findAll(MainSources.strings.readText()).associate { m ->
      // The items of a plural show the same ones: the most of one counts.
      m.groupValues[1] to m.groupValues[2].split("</item>").maxOf { item -> PLACEHOLDER.findAll(item).map { it.groupValues[1] }.toList().let { all -> maxOf(all.count(String::isEmpty), all.maxOfOrNull { it.toIntOrNull() ?: 0 } ?: 0) } }
    }

  /** One that gets fewer than it shows ends the app where it is drawn, and one that gets more was meant to show them. */
  @Test
  fun everyStringGetsTheArgumentsItShows() {
    val shown = mapOf("string" to shows("string"), "plurals" to shows("plurals"))
    val plurals = setOf("plural", "pluralStringResource", "getQuantityString")
    val wrong =
      TxtScan(MainSources.kotlin).calls(plurals + setOf("txt", "stringResource", "getString")).flatMap { call ->
        // The string, and the count of a plural, come first. A list spread into the arguments is not counted.
        val given = call.arguments.drop(if (call.name in plurals) 2 else 1)
        if (call.arguments.isEmpty() || given.any { it.startsWith("*") }) emptyList()
        else NAMED.findAll(call.arguments.first()).mapNotNull { m ->
          val (type, name) = m.destructured
          shown.getValue(type)[name]?.takeIf { it != given.size }?.let { "${call.file}:${call.line}: $name shows $it and gets ${given.size}" }
        }.toList()
      }
    assertEquals("Strings given other arguments than they show", emptyList<String>(), wrong)
  }

  private companion object {
    /** `%1$s`, `%1$,d`, `%d`; `%%` and a percent sign before a space are text. */
    val PLACEHOLDER = Regex("""%(?:(\d+)\$)?[-#+0,(]*(?:\.\d+)?[a-zA-Z]""")
    val NAMED = Regex("""\bR\.(string|plurals)\.(\w+)""")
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
