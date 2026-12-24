package casa.nerds.lookout.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import casa.nerds.lookout.R
import casa.nerds.lookout.ui.theme.LookoutTheme
import casa.nerds.lookout.ui.theme.Mono
import kotlin.math.roundToInt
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
  // What each key shows: a word on Esc, Tab, Ctrl and Paste, a character or an arrow on the others.
  val labels =
    TerminalKeys.ROW.map { key ->
      when (key) {
        TerminalKeys.ESCAPE -> stringResource(R.string.shell_key_esc)
        TerminalKeys.TAB -> stringResource(R.string.shell_key_tab)
        is ExtraKey.Send -> key.text
        is ExtraKey.Cursor -> ARROWS.getValue(key.arrow)
        ExtraKey.Ctrl -> stringResource(R.string.shell_key_ctrl)
        ExtraKey.Paste -> stringResource(R.string.shell_key_paste)
      }
    }
  val style = MaterialTheme.typography.labelMedium.copy(fontFamily = Mono)
  val measurer = rememberTextMeasurer()
  Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    BoxWithConstraints(Modifier.padding(horizontal = 2.dp)) {
      val density = LocalDensity.current
      // A word wider than its share of the row (a large font, a narrow window) widens its key before it is cut.
      val needed = remember(labels, style, density) { labels.map { measurer.measure(it, style, maxLines = 1, softWrap = false).size.width.toFloat() + with(density) { (KEY_GAP / 2).roundToPx() * 2 } } }
      val widths =
        remember(labels, needed, density, maxWidth) {
          val total = with(density) { maxWidth.roundToPx() }
          // Whole pixels that add up to the row, so the last key is not squeezed by rounding.
          val ends = TerminalKeys.widths(total.toFloat(), labels.map { if (it.length > 1) WIDE else 1f }, needed).runningReduce(Float::plus).map { it.roundToInt() }
          ends.mapIndexed { i, end -> with(density) { (end - (ends.getOrNull(i - 1) ?: 0)).toDp() } }
        }
      Row {
        TerminalKeys.ROW.forEachIndexed { i, key ->
          val width = widths[i]
          when (key) {
            is ExtraKey.Send -> {
              val name = labels[i]
              val tab = key == TerminalKeys.TAB
              val hold: (() -> Unit)? =
                key.held?.let { held ->
                  {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    send(held)
                  }
                }
              Key(
                name,
                name,
                width,
                hint = if (tab) stringResource(R.string.shell_key_backtab) else key.held,
                holdName = if (tab) stringResource(R.string.shell_key_backtab_name) else key.held,
                hold = hold,
                press = { send(key.text) },
              ) {
                detectTapGestures(onTap = { send(key.text) }, onLongPress = hold?.let { { _ -> it() } })
              }
            }
            is ExtraKey.Cursor -> {
              val name =
                when (key.arrow) {
                  Arrow.LEFT -> stringResource(R.string.shell_key_left)
                  Arrow.DOWN -> stringResource(R.string.shell_key_down)
                  Arrow.UP -> stringResource(R.string.shell_key_up)
                  Arrow.RIGHT -> stringResource(R.string.shell_key_right)
                }
              Key(labels[i], name, width, hint = null, press = { cursor(key.arrow) }) {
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
            ExtraKey.Ctrl -> Key(labels[i], labels[i], width, hint = null, armed = ctrl, press = { toggleCtrl() }) { detectTapGestures(onTap = { toggleCtrl() }) }
            ExtraKey.Paste -> Key(labels[i], labels[i], width, hint = null, press = { paste() }) { detectTapGestures(onTap = { paste() }) }
          }
        }
      }
    }
  }
}

/**
 * One key, [width] wide, showing [label] and in its corner [hint], what a long press sends. A
 * label that cannot fit even so shrinks. [gestures] decides what touches do; a screen reader gets
 * one stop with [name], whether a key that stays down is [armed], [press], and [hold] as an action
 * called [holdName].
 */
@Composable
private fun Key(label: String, name: String, width: Dp, hint: String?, armed: Boolean? = null, holdName: String? = null, hold: (() -> Unit)? = null, press: () -> Unit, gestures: suspend PointerInputScope.() -> Unit) {
  val down = armed == true
  Box(
    Modifier.width(width)
      .height(48.dp)
      .padding(horizontal = KEY_GAP / 2, vertical = 4.dp)
      .clip(Corners.inset)
      .background(if (down) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest)
      .clearAndSetSemantics {
        role = Role.Button
        contentDescription = name
        armed?.let { toggleableState = ToggleableState(it) }
        onClick {
          press()
          true
        }
        hold?.let {
          onLongClick(holdName) {
            it()
            true
          }
        }
      }
      .pointerInput(Unit, gestures),
    contentAlignment = Alignment.Center,
  ) {
    val style = MaterialTheme.typography.labelMedium.copy(fontFamily = Mono, color = if (down) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
    BasicText(label, style = style, maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(minFontSize = style.fontSize * LEAST_LABEL, maxFontSize = style.fontSize))
    if (hint != null) {
      Text(hint, fontFamily = Mono, style = MaterialTheme.typography.labelSmall.copy(fontSize = style.fontSize * HINT_SHARE), color = LookoutTheme.colors.textTertiary, modifier = Modifier.align(Alignment.TopEnd).padding(end = 4.dp))
    }
  }
}

/** How much wider a key with a word on it is than a key with one character, while every label fits. */
private const val WIDE = 1.35f

/** The gap between two keys: each key keeps half of it on each side. */
private val KEY_GAP = 2.dp

/** The size of a key's second meaning, of its slot: small in its corner, as on a keyboard, clear of the label. */
private const val HINT_SHARE = 0.75f

/** The smallest a label shrinks to, of its size, where the row cannot hold every label whole. */
private const val LEAST_LABEL = 0.5f

private val ARROWS = mapOf(Arrow.LEFT to "←", Arrow.DOWN to "↓", Arrow.UP to "↑", Arrow.RIGHT to "→")
private const val REPEAT_AFTER_MS = 400L
private const val REPEAT_EVERY_MS = 60L
