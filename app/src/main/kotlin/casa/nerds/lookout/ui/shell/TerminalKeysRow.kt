package casa.nerds.lookout.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import casa.nerds.lookout.ui.theme.Corners

/**
 * The keys a phone keyboard lacks, in one row meant to sit on top of it. A key with a second
 * meaning shows it small in its corner and sends it on a long press; cursor keys repeat while
 * held; [ctrl] shows Ctrl as armed for the next key.
 */
@Composable
internal fun TerminalKeysRow(ctrl: Boolean, onCtrl: () -> Unit, onSend: (String) -> Unit, onCursor: (Arrow) -> Unit, onPaste: () -> Unit) {
  val haptics = LocalHapticFeedback.current
  val scope = rememberCoroutineScope()
  // Gesture detectors start once per key and outlive recompositions: they call through these.
  val toggleCtrl by rememberUpdatedState(onCtrl)
  val send by rememberUpdatedState(onSend)
  val cursor by rememberUpdatedState(onCursor)
  val paste by rememberUpdatedState(onPaste)
  Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    Row(Modifier.padding(horizontal = 2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
      TerminalKeys.ROW.forEach { key ->
        when (key) {
          is ExtraKey.Send -> {
            val name =
              when (key) {
                TerminalKeys.ESCAPE -> stringResource(R.string.shell_key_esc)
                TerminalKeys.TAB -> stringResource(R.string.shell_key_tab)
                else -> key.text
              }
            val held = key.held
            Key(name, name, hint = if (key == TerminalKeys.TAB) stringResource(R.string.shell_key_backtab) else held, wide = name.length > 1, press = { send(key.text) }) {
              detectTapGestures(
                onTap = { send(key.text) },
                onLongPress =
                  if (held == null) {
                    null
                  } else {
                    { _ ->
                      haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                      send(held)
                    }
                  },
              )
            }
          }
          is ExtraKey.Cursor -> {
            val (glyph, name) =
              when (key.arrow) {
                Arrow.LEFT -> "←" to stringResource(R.string.shell_key_left)
                Arrow.DOWN -> "↓" to stringResource(R.string.shell_key_down)
                Arrow.UP -> "↑" to stringResource(R.string.shell_key_up)
                Arrow.RIGHT -> "→" to stringResource(R.string.shell_key_right)
              }
            Key(glyph, name, hint = null, wide = false, press = { cursor(key.arrow) }) {
              awaitEachGesture {
                awaitFirstDown()
                val repeating =
                  scope.launch {
                    cursor(key.arrow)
                    delay(REPEAT_AFTER_MS)
                    while (true) {
                      cursor(key.arrow)
                      delay(REPEAT_EVERY_MS)
                    }
                  }
                waitForUpOrCancellation()
                repeating.cancel()
              }
            }
          }
          ExtraKey.Ctrl -> {
            val name = stringResource(R.string.shell_key_ctrl)
            Key(name, name, hint = null, wide = true, armed = ctrl, press = { toggleCtrl() }) { detectTapGestures(onTap = { toggleCtrl() }) }
          }
          ExtraKey.Paste -> {
            val name = stringResource(R.string.shell_key_paste)
            Key(name, name, hint = null, wide = true, press = { paste() }) { detectTapGestures(onTap = { paste() }) }
          }
        }
      }
    }
  }
}

/**
 * One key, as wide as its share of the row, showing [label] and in its corner [hint], what a
 * long press sends. [gestures] decides what touches do; a screen reader gets [name] and
 * [press].
 */
@Composable
private fun RowScope.Key(label: String, name: String, hint: String?, wide: Boolean, armed: Boolean = false, press: () -> Unit, gestures: suspend PointerInputScope.() -> Unit) {
  Box(
    Modifier.weight(if (wide) WIDE else 1f)
      .height(48.dp)
      .padding(vertical = 4.dp)
      .clip(Corners.inset)
      .background(if (armed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest)
      .semantics {
        role = Role.Button
        contentDescription = name
        onClick {
          press()
          true
        }
      }
      .pointerInput(Unit, gestures),
    contentAlignment = Alignment.Center,
  ) {
    Text(label, fontFamily = Mono, style = MaterialTheme.typography.labelMedium, color = if (armed) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface, maxLines = 1, softWrap = false)
    if (hint != null) {
      Text(hint, fontFamily = Mono, style = MaterialTheme.typography.labelSmall, color = LookoutTheme.colors.textTertiary, modifier = Modifier.align(Alignment.TopEnd).padding(end = 4.dp))
    }
  }
}

/** How much wider a key with a word on it is than a key with one character. */
private const val WIDE = 1.35f
private const val REPEAT_AFTER_MS = 400L
private const val REPEAT_EVERY_MS = 60L
