package casa.nerds.lookout.ui.components

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test

class NoteWordsTest {
  private val first = Color(0xFF16191C)

  @Test
  fun aSentenceAloneIsTheTitle() {
    val words = noteWords("No events right now.", null, first)
    assertEquals("No events right now.", words.text)
    assertEquals(listOf(0 to words.text.length), words.spanStyles.map { it.start to it.end })
    assertEquals(first, words.spanStyles.single().item.color)
  }

  @Test
  fun theActionFollowsTheSentenceInTheSecondColor() {
    val words = noteWords("No events match these filters.", "Clear filters", first)
    assertEquals("No events match these filters. Clear filters", words.text)
    // Only the sentence takes the first color; the rest keeps the note's own, the second.
    assertEquals(listOf(0 to "No events match these filters.".length), words.spanStyles.map { it.start to it.end })
  }

  @Test
  fun aTitleWithoutAPeriodGetsOneBeforeWhatFollows() {
    assertEquals("Nothing here. Show 3 older", noteWords("Nothing here", "Show 3 older", first).text)
  }
}
