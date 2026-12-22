package casa.nerds.lookout.ui.components

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import org.junit.Assert.assertEquals
import org.junit.Test

class FieldTextTest {
  private val told = ArrayList<String>()
  private val field = FieldText("")

  private fun type(text: String) {
    field.state.setTextAndPlaceCursorAtEnd(text)
    field.tell()
  }

  private fun give(value: String) = field.take(value) { told += it }

  private val shown get() = field.state.text.toString()

  @Test
  fun whatIsTypedIsToldOnce() {
    give("")
    type("a")
    field.tell()
    give("a")
    type("ab")
    assertEquals(listOf("a", "ab"), told)
    assertEquals("ab", shown)
  }

  @Test
  fun aCallerThatGivesItBackLateDoesNotTakeTheFieldBack() {
    give("")
    type("a")
    type("ab")
    type("abc")
    give("a")
    assertEquals("abc", shown)
    // The one in between never came: values are conflated on their way.
    give("abc")
    assertEquals("abc", shown)
  }

  @Test
  fun whatTheCallerSetsReplacesTheText() {
    give("")
    type("abc")
    give("abc")
    give("")
    assertEquals("", shown)
    // Set by the caller: it knows it.
    field.tell()
    assertEquals(listOf("abc"), told)
    type("abc")
    assertEquals(listOf("abc", "abc"), told)
  }
}
