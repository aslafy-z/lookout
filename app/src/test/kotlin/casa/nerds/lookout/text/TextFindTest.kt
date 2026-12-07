package casa.nerds.lookout.text

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TextFindTest {

  private fun starts(text: String, query: String) = TextFind.find(text, query).starts.toList()

  @Test
  fun everyOccurrenceIsFoundInOrder() {
    val yaml = "kind: Pod\nmetadata:\n  name: pod-a\nspec:\n  nodeName: pod-host\n"
    assertEquals(listOf(6, 28, 52), starts(yaml, "pod"))
    assertEquals(3, TextFind.find(yaml, "pod").length)
  }

  @Test
  fun theCaseOfTheTextAndOfTheQueryDoNotMatter() {
    assertEquals(listOf(0, 4, 8), starts("Pod pod POD", "pOd"))
    assertEquals(listOf(0), starts("ÉTÉ", "été"))
  }

  @Test
  fun occurrencesDoNotOverlap() {
    assertEquals(listOf(0, 2), starts("aaaaa", "aa"))
  }

  @Test
  fun aQueryCanRunAcrossWordsAndPunctuation() {
    assertEquals(listOf(3), starts("a: b: c\n", "b: c"))
  }

  @Test
  fun nothingIsFoundForAnEmptyQueryOrATextWithoutIt() {
    assertEquals(0, TextFind.find("kind: Pod", "").size)
    assertEquals(0, TextFind.find("kind: Pod", "service").size)
    assertEquals(0, TextFind.find("", "pod").size)
    assertEquals(-1, Found.NONE.from(0))
    assertEquals(-1, Found.NONE.next(-1))
    assertEquals(-1, Found.NONE.previous(-1))
    assertTrue(Found.NONE.within(0, 100).isEmpty())
  }

  @Test
  fun steppingWrapsAroundBothEnds() {
    val found = TextFind.find("a b a b a", "a")
    assertEquals(listOf(1, 2, 0), listOf(0, 1, 2).map { found.next(it) })
    assertEquals(listOf(2, 0, 1), listOf(0, 1, 2).map { found.previous(it) })
  }

  @Test
  fun theSearchStartsFromAnOffset() {
    val found = TextFind.find("pod..pod..pod", "pod")
    assertEquals(0, found.from(0))
    assertEquals(1, found.from(1))
    assertEquals(1, found.from(5))
    assertEquals(2, found.from(6))
    // Past the last one, it starts again from the first.
    assertEquals(0, found.from(11))
  }

  @Test
  fun theOccurrencesOfARangeAreThoseWithACharacterInIt() {
    val found = TextFind.find("pod..pod..pod", "pod")
    assertEquals(0..2, found.within(0, 13))
    assertEquals(1..1, found.within(5, 8))
    // One that starts before the range and ends in it, one that starts in it and ends after.
    assertEquals(0..1, found.within(2, 6))
    assertTrue(found.within(3, 5).isEmpty())
    assertTrue(found.within(8, 10).isEmpty())
  }

  @Test
  fun occurrencesThatStartInAPartLeftOutAreNotCounted() {
    val found = TextFind.find("pod..pod..pod..pod", "pod")
    assertEquals(listOf(0, 5, 10, 15), found.without(emptyList()).starts.toList())
    assertEquals(listOf(0, 15), found.without(listOf(4..12)).starts.toList())
    // One that starts before the part and runs into it stays; one that starts on its last character goes.
    assertEquals(listOf(0, 5), found.without(listOf(6..10, 15..15)).starts.toList())
    assertEquals(3, found.without(listOf(4..7)).length)
    assertEquals(0, found.without(listOf(0..17)).size)
  }

  @Test
  fun aTextOfThousandsOfLinesIsSearchedWhole() {
    val text = (1..20_000).joinToString("\n") { "  key$it: value of line $it" }
    val found = TextFind.find(text, "VALUE")
    assertEquals(20_000, found.size)
    assertEquals(text.lastIndexOf("value"), found.starts.last())
  }
}
