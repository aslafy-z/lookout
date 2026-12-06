package casa.nerds.lookout.ui.shell

import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.sp
import androidx.core.content.res.ResourcesCompat
import casa.nerds.lookout.R
import casa.nerds.lookout.store.ShellSettings
import casa.nerds.lookout.ui.theme.LookoutColors
import casa.nerds.lookout.ui.theme.LookoutTheme
import org.connectbot.terminal.ModifierManager
import org.connectbot.terminal.SelectionController
import org.connectbot.terminal.TerminalEmulatorFactory
import org.connectbot.terminal.VTermKey
import org.connectbot.terminal.Terminal as TermlibScreen

/** [Terminal] on ConnectBot's termlib: libvterm reads the escape sequences, a Compose canvas draws the grid. */
internal class TermlibTerminal : Terminal {
  override var onInput: (ByteArray) -> Unit = {}
  override var onResize: (columns: Int, rows: Int) -> Unit = { _, _ -> }
  override var ctrl by mutableStateOf(false)

  private val emulator =
    TerminalEmulatorFactory.create(
      onKeyboardInput = { onInput(it) },
      onResize = {
        recolor()
        onResize(it.columns, it.rows)
      },
    )
  private var closed = false

  /** The colors of the theme on screen, as last applied: the 16 ANSI colors, the default foreground, the default background. */
  private var palette: Triple<IntArray, Int, Int>? = null

  /** The selection of the grid on screen; null while no screen shows it. */
  private var selection: SelectionController? = null

  private val modifiers =
    object : ModifierManager {
      override fun isCtrlActive() = ctrl

      override fun isAltActive() = false

      override fun isShiftActive() = false

      override fun clearTransients() {
        ctrl = false
      }
    }

  // The emulator refuses input once closed, and output may still be on its way in then.
  override fun feed(bytes: ByteArray) = synchronized(emulator) { if (!closed) emulator.writeInput(bytes) }

  override fun cursor(arrow: Arrow) {
    val key =
      when (arrow) {
        Arrow.UP -> VTermKey.UP
        Arrow.DOWN -> VTermKey.DOWN
        Arrow.LEFT -> VTermKey.LEFT
        Arrow.RIGHT -> VTermKey.RIGHT
      }
    emulator.dispatchKey(if (ctrl) MODIFIER_CTRL else 0, key)
    ctrl = false
  }

  override fun paste(text: String) = emulator.pasteText(text)

  override fun recolor() {
    val (ansi, foreground, background) = palette ?: return
    synchronized(emulator) { if (!closed) emulator.applyColorScheme(ansi, foreground, background) }
  }

  override fun copyAll(): String? =
    selection?.let {
      it.selectAll()
      it.copySelection()
    }

  override fun close() =
    synchronized(emulator) {
      closed = true
      emulator.close()
    }

  @Composable
  override fun Screen(fontSize: Int, typing: Boolean, modifier: Modifier) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val colors = LookoutTheme.colors
    LaunchedEffect(scheme, colors) {
      palette = Triple(ansiPalette(scheme, colors), scheme.onSurface.toArgb(), scheme.surfaceContainerLowest.toArgb())
      recolor()
    }
    val typeface = remember { ResourcesCompat.getFont(context, R.font.jetbrains_mono) ?: Typeface.MONOSPACE }
    // The keyboard opens when typing starts and on a tap; once the person closes it, it stays closed until they tap.
    var keyboard by remember { mutableStateOf(true) }
    var keyboardShown by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    // Each new session takes the keys: left where it was, the focus would sit on a button of
    // the screen, and Space or Enter from a hardware keyboard would press it.
    val softKeyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(typing) {
      if (typing) {
        keyboard = true
        focus.requestFocus()
      } else {
        // Nothing can be typed: the keyboard would only cover the scrollback and the button under it.
        softKeyboard?.hide()
      }
    }
    DisposableEffect(softKeyboard) {
      onDispose {
        selection = null
        // The keyboard leaves with the terminal: the page under it has nothing to type in.
        softKeyboard?.hide()
      }
    }
    TermlibScreen(
      terminalEmulator = emulator,
      modifier = modifier,
      typeface = typeface,
      initialFontSize = fontSize.sp,
      minFontSize = ShellSettings.MIN_FONT.sp,
      maxFontSize = ShellSettings.MAX_FONT.sp,
      backgroundColor = scheme.surfaceContainerLowest,
      foregroundColor = scheme.onSurface,
      selectionBackgroundColor = scheme.primaryContainer,
      selectionForegroundColor = scheme.onPrimaryContainer,
      keyboardEnabled = typing,
      showSoftKeyboard = keyboard,
      focusRequester = focus,
      onTerminalTap = { keyboard = true },
      onImeVisibilityChanged = { shown ->
        // A keyboard that closes while typing is on was closed by the person; one that closes with the session was not.
        if (typing && keyboardShown && !shown) keyboard = false
        keyboardShown = shown
      },
      modifierManager = modifiers,
      onSelectionControllerAvailable = { selection = it },
      onPasteRequest = { clipboardText(context)?.let(::paste) },
    )
  }

  companion object {
    /** The native library termlib loads, as `System.loadLibrary` names it. */
    const val LIBRARY = "jni_cb_term"

    /** Ctrl in the modifier mask of libvterm's key calls. */
    private const val MODIFIER_CTRL = 4
  }
}

/** The text on the clipboard now, if it holds any. Reading it shows Android's paste notice, so it is read on a tap only. */
internal fun clipboardText(context: Context): String? =
  context.getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()?.takeIf { it.isNotEmpty() }

/** Where the palettes keep their green among the series colors. */
private const val GREEN_SERIES = 4

/**
 * The 16 ANSI colors from the theme, so program output stays readable in light and dark: black
 * and white are the faintest and the plainest text, the hues are the ones the app already gives
 * a meaning (green is the green of the series colors), and the bright half repeats them with the
 * strongest text as bright white.
 */
private fun ansiPalette(scheme: ColorScheme, colors: LookoutColors): IntArray {
  val green = colors.series.getOrElse(GREEN_SERIES) { colors.healthOk }
  val hues = listOf(scheme.error, green, colors.healthWarn, scheme.primary, scheme.tertiary, colors.healthOk)
  val normal = listOf(scheme.outlineVariant) + hues + scheme.onSurfaceVariant
  val bright = listOf(scheme.outline) + hues + scheme.onSurface
  return (normal + bright).map { it.toArgb() }.toIntArray()
}
