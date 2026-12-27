package casa.nerds.lookout.navigation

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortcutsTest {
  private val heard = mutableListOf<String>()
  private val shortcuts = Shortcuts().apply { rest = { heard += "app $it" } }

  @Test
  fun eachKeyAsksOneThing() {
    assertEquals(Shortcut.entries.size, Shortcut.entries.map { it.key }.toSet().size)
    assertEquals(Shortcut.FIND, Shortcut.of(KeyEvent.KEYCODE_F))
    assertNull(Shortcut.of(KeyEvent.KEYCODE_C))
    assertEquals(TopLevel.entries, Shortcut.entries.mapNotNull { it.tab })
  }

  @Test
  fun theLastPageOpenedAnswersBeforeTheOthersAndTheApp() {
    assertTrue(shortcuts.press(Shortcut.FIND))
    val list = shortcuts.take(Shortcut.FIND) { heard += "list" }
    val page = shortcuts.take(Shortcut.FIND) { heard += "page" }
    shortcuts.press(Shortcut.FIND)
    page()
    shortcuts.press(Shortcut.FIND)
    list()
    shortcuts.press(Shortcut.FIND)
    assertEquals(listOf("app FIND", "page", "list", "app FIND"), heard)
  }

  @Test
  fun aRefreshIsForEveryPageThatShows() {
    val list = shortcuts.take(Shortcut.REFRESH) { heard += "list" }
    shortcuts.take(Shortcut.REFRESH) { heard += "page" }
    shortcuts.press(Shortcut.REFRESH)
    list()
    shortcuts.press(Shortcut.REFRESH)
    assertEquals(listOf("list", "page", "page"), heard)
  }

  @Test
  fun nothingAnswersBehindTheLock() {
    shortcuts.take(Shortcut.REFRESH) { heard += "page" }
    shortcuts.rest = null
    assertFalse(shortcuts.press(Shortcut.REFRESH))
    assertFalse(shortcuts.press(Shortcut.NOW))
    assertEquals(emptyList<String>(), heard)
  }
}
