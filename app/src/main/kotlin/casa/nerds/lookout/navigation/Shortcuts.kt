package casa.nerds.lookout.navigation

import android.view.KeyEvent
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.focus.FocusRequester
import casa.nerds.lookout.R

/**
 * What a hardware keyboard asks of the app: [key], held with Ctrl as in a browser. [label] names it
 * in the list of shortcuts Android shows (Meta and /), and [tab] is the tab it opens.
 */
enum class Shortcut(val key: Int, @param:StringRes val label: Int, val tab: TopLevel? = null) {
  NOW(KeyEvent.KEYCODE_1, R.string.tab_now, TopLevel.NOW),
  MACHINES(KeyEvent.KEYCODE_2, R.string.tab_orbit, TopLevel.ORBIT),
  EVENTS(KeyEvent.KEYCODE_3, R.string.tab_events, TopLevel.EVENTS),
  BROWSE(KeyEvent.KEYCODE_4, R.string.tab_browse, TopLevel.SEARCH),
  SEARCH(KeyEvent.KEYCODE_K, R.string.search_open),
  FIND(KeyEvent.KEYCODE_F, R.string.key_find),
  REFRESH(KeyEvent.KEYCODE_R, R.string.key_refresh),
  SETTINGS(KeyEvent.KEYCODE_COMMA, R.string.settings_title);

  companion object {
    /** What [key] asks while Ctrl is held; null for a key that asks nothing. */
    fun of(key: Int): Shortcut? = entries.firstOrNull { it.key == key }
  }
}

/** Brings a [Shortcut] to what answers it: a page that shows, else the app. Keys and pages are both of the main thread. */
class Shortcuts {
  private class Taker(val shortcut: Shortcut, val act: () -> Unit)

  private val takers = mutableListOf<Taker>()

  /** What the app does of a key no page takes; null while no page may answer (the lock, the introduction). */
  var rest: ((Shortcut) -> Unit)? = null

  /** [act] answers [shortcut] until what this returns is called. */
  fun take(shortcut: Shortcut, act: () -> Unit): () -> Unit {
    val taker = Taker(shortcut, act)
    takers += taker
    return { takers -= taker }
  }

  /** Whether [asked] was heard. A refresh reads every page that shows again; anything else is for the last page opened. */
  fun press(asked: Shortcut): Boolean {
    val app = rest ?: return false
    val taking = takers.filter { it.shortcut == asked }
    if (asked == Shortcut.REFRESH) taking.forEach { it.act() } else taking.lastOrNull()?.act?.invoke() ?: app(asked)
    return true
  }
}

/** The keys that reach the page; null in a tab of the pager that is not the one in view. */
val LocalShortcuts = compositionLocalOf<Shortcuts?> { null }

/** Answers [shortcut] with [act] while this is on the page. */
@Composable
fun OnShortcut(shortcut: Shortcut, act: () -> Unit) {
  val shortcuts = LocalShortcuts.current ?: return
  val now by rememberUpdatedState(act)
  DisposableEffect(shortcuts, shortcut) {
    val leave = shortcuts.take(shortcut) { now() }
    onDispose { leave() }
  }
}

/** The focus of a field that narrows or finds in its page: [Shortcut.FIND] goes to it. */
@Composable
fun rememberFindFocus(): FocusRequester {
  val focus = remember { FocusRequester() }
  OnShortcut(Shortcut.FIND) { focus.requestFocus() }
  return focus
}
