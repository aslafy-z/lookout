package casa.nerds.lookout.update

import casa.nerds.lookout.update.WhatsNew.Sort
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What an update brings, from the pull requests its manifest lists. */
class WhatsNewTest {
  private val changes =
    listOf(
      ReleaseChange("aaaaaa5", "fix(now): count each pod once"),
      ReleaseChange("aaaaaa4", "test(walk): open the page of a Service"),
      ReleaseChange("aaaaaa3", "feat(logs): show the lines around one"),
      ReleaseChange("aaaaaa2", "perf(build)!: compile the app at the install"),
      ReleaseChange("aaaaaa1", "feat: read a List of objects"),
    )

  private fun between(from: String, to: String) = WhatsNew.between(changes, "edge-1-$from", "edge-9-$to")

  @Test
  fun anUpdateTellsWhatWasMergedAfterTheInstalledBuild() {
    val news = between("aaaaaa2", "aaaaaa5")!!
    assertEquals(mapOf(Sort.ADDED to listOf("Show the lines around one"), Sort.FIXED to listOf("Count each pod once")), news.sorts)
    assertEquals("a change of the tests is not told", 2, news.count)
    assertEquals(listOf("Show the lines around one"), news.first(1))
    assertFalse(news.older)
  }

  @Test
  fun aBuildOlderThanTheListSaysThatThereIsMore() {
    val news = between("0000000", "aaaaaa5")!!
    assertEquals(listOf(Sort.ADDED, Sort.FIXED, Sort.FASTER), news.sorts.keys.toList())
    assertEquals(listOf("Compile the app at the install"), news.sorts[Sort.FASTER])
    assertEquals(4, news.count)
    assertTrue(news.older)
  }

  @Test
  fun nothingIsToldOfABuildTheListDoesNotKnowNorOfTheSameOne() {
    assertNull(between("aaaaaa1", "ffffff0"))
    assertNull(between("aaaaaa5", "aaaaaa5"))
    assertNull("the installed build is the newer one", between("aaaaaa5", "aaaaaa1"))
    assertNull("only a change of the tests", between("aaaaaa3", "aaaaaa4"))
    assertNull("a stable release names no commit", WhatsNew.between(changes, "1.2.2", "1.2.3"))
  }

  @Test
  fun aListThatDoesNotReadIsEmpty() {
    fun list(text: String) = ReleaseChange.list(Json.parseToJsonElement(text))
    assertEquals(listOf(ReleaseChange("aaaaaa1", "feat: a")), list("""[{"commit":"aaaaaa1","title":"feat: a","author":"x"}]"""))
    for (text in listOf("""{"commit":"aaaaaa1"}""", """[{"commit":"aaaaaa1"}]""", """["feat: a"]""", "null", "3")) assertEquals(text, emptyList<ReleaseChange>(), list(text))
    assertEquals(emptyList<ReleaseChange>(), ReleaseChange.list(text = "[{"))
    assertEquals(emptyList<ReleaseChange>(), ReleaseChange.list(text = null))
  }
}
