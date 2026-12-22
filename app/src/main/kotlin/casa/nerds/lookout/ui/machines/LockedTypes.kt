package casa.nerds.lookout.ui.machines

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import casa.nerds.lookout.navigation.LocalReopened
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.data.ReadFailure
import casa.nerds.lookout.talos.TalosType
import casa.nerds.lookout.text.Txt
import casa.nerds.lookout.text.txt
import casa.nerds.lookout.ui.components.Button
import casa.nerds.lookout.ui.components.ReadFailed
import casa.nerds.lookout.ui.components.SecureWindow
import casa.nerds.lookout.ui.components.UnlockException
import casa.nerds.lookout.ui.components.authenticate
import casa.nerds.lookout.ui.components.canUnlock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * The device unlock before a type that holds secrets is read, asked each time with a prompt that
 * names it and [where] it is read. A phone without a screen lock gets none.
 */
suspend fun unlockType(context: Context, type: TalosType, where: String) {
  if (!canUnlock(context)) throw UnlockException(txt(R.string.talos_locked_no_lock))
  if (!authenticate(context, context.getString(R.string.talos_unlock_show), "${type.name} · $where")) throw UnlockException(txt(R.string.files_unlock_not_confirmed))
}

/**
 * What one screen read of a type that holds secrets: nothing until the device unlock was given,
 * then [value], held here only and gone with the screen. [failure] says why the last try showed
 * nothing.
 */
@Stable
class LockedRead<T> internal constructor(
  /** Whether this phone and this cluster can open it at all: a screen lock, and not the demo. */
  val openable: Boolean,
) {
  var value: T? by mutableStateOf(null)
    internal set

  var failure: ReadFailure? by mutableStateOf(null)
    internal set

  var opening: Boolean by mutableStateOf(false)
    internal set

  internal var start: () -> Unit = {}

  /** Drops what is shown, asks the unlock again, and reads again. */
  fun open() = start()
}

/**
 * The read of [type] for one screen, [where] naming what it is read on in the prompt: [read] is
 * handed the unlock to ask before it sends anything. It runs when the screen opens, once, then at
 * each [LockedRead.open]. The window stays out of screenshots and of the recent apps while a
 * value shows. Nothing runs in the [demo] cluster or on a phone without a screen lock. [failure]
 * puts a failed read in its kind.
 */
@Composable
fun <T> rememberLockedRead(key: Any?, type: TalosType, where: String, demo: Boolean, failure: (Throwable) -> ReadFailure, read: suspend (unlock: suspend () -> Unit) -> T): LockedRead<T> {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()
  val openable = remember { !demo && canUnlock(context) }
  val state = remember(key, openable) { LockedRead<T>(openable) }
  val current by rememberUpdatedState(read)
  state.start = {
    if (state.openable && !state.opening) {
      state.opening = true
      state.value = null
      state.failure = null
      scope.launch {
        try {
          state.value = current { unlockType(context, type, where) }
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          state.failure = failure(e)
        } finally {
          state.opening = false
        }
      }
    }
  }
  // Opening the screen is asking to see it: the unlock comes at once, one time. A page reopened
  // after an update waits for a tap: the unlock never comes before the person is back.
  // Only the read the page opened on, until another is picked (a machine of the fleet): those ask at once.
  val opening = remember { key }
  val picked = remember { BooleanArray(1) }
  if (key != opening) picked[0] = true
  val reopened = LocalReopened.current && !picked[0]
  var asked by rememberSaveable(key) { mutableStateOf(reopened) }
  LaunchedEffect(state) {
    if (state.openable && !asked) {
      asked = true
      state.open()
    }
  }
  SecureWindow(state.value != null)
  return state
}

/**
 * A type that holds secrets, before it is read: the mark and what opening it takes, then why it
 * stays shut: the demo, a phone without a screen lock, or the last try. [showable] puts Show
 * here, for a screen whose action bar has no room for it.
 */
@Composable
fun LockedType(why: Txt, demo: Boolean, read: LockedRead<*>, modifier: Modifier = Modifier, showable: Boolean = false) {
  Column(modifier) {
    CredentialsMark(why)
    Note(stringResource(R.string.talos_locked_note), Modifier.padding(top = 4.dp))
    val failure = read.failure
    when {
      demo -> Text(stringResource(R.string.talos_locked_demo), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 12.dp))
      !read.openable -> Text(stringResource(R.string.talos_locked_no_lock), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 12.dp))
      failure != null -> ReadFailed(failure, Modifier.padding(top = 12.dp), other = R.string.files_not_shown)
    }
    if (showable && read.openable) Button(onClick = { read.open() }, enabled = !read.opening, modifier = Modifier.padding(top = 12.dp).heightIn(min = 48.dp)) { Text(stringResource(R.string.object_show)) }
  }
}
